package master.com.mCreator.npc;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import master.com.mCreator.MCreator;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Resolves player skins from Mojang and caches them on disk.
 *
 * <p>Lookups always happen off the main thread. Callers get their result back
 * on the main thread so they can touch the world safely.</p>
 */
public final class SkinCache {

    private static final String UUID_ENDPOINT =
            "https://api.mojang.com/users/profiles/minecraft/";
    private static final String PROFILE_ENDPOINT =
            "https://sessionserver.mojang.com/session/minecraft/profile/";

    private final MCreator plugin;
    private final File file;
    private final Map<String, Skin> cache = new ConcurrentHashMap<>();
    /** Names currently being fetched, so we never queue the same lookup twice. */
    private final Map<String, Boolean> inFlight = new ConcurrentHashMap<>();

    public SkinCache(MCreator plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "skins.yml");
        load();
    }

    // ------------------------------------------------------------------ lookup

    /** Returns a cached skin immediately, or null if we have never fetched it. */
    public Skin cached(String name) {
        return name == null ? null : cache.get(name.toLowerCase(Locale.ROOT));
    }

    /**
     * Resolves {@code name}, using the cache when the entry is still fresh.
     * {@code callback} runs on the main thread; it is not called at all if the
     * lookup fails and nothing usable is cached.
     */
    public void resolve(String name, Consumer<Skin> callback) {
        if (name == null || name.isEmpty()) {
            return;
        }
        String key = name.toLowerCase(Locale.ROOT);

        Skin existing = cache.get(key);
        long maxAge = plugin.getConfig().getLong("skins.cache-days", 7) * 86_400_000L;
        boolean fresh = existing != null && System.currentTimeMillis() - existing.fetchedAt() < maxAge;

        if (existing != null) {
            callback.accept(existing);
            if (fresh) {
                return;
            }
        }
        if (!plugin.getConfig().getBoolean("skins.fetch-from-mojang", true)) {
            return;
        }
        if (inFlight.putIfAbsent(key, Boolean.TRUE) != null) {
            return;
        }

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Skin fetched = null;
            try {
                fetched = fetch(name);
            } catch (Exception e) {
                plugin.getLogger().log(Level.FINE, "Skin lookup failed for " + name, e);
            } finally {
                inFlight.remove(key);
            }
            if (fetched == null) {
                return;
            }
            cache.put(key, fetched);
            save();
            Skin result = fetched;
            Bukkit.getScheduler().runTask(plugin, () -> callback.accept(result));
        });
    }

    private Skin fetch(String name) throws IOException {
        String uuid = readJson(UUID_ENDPOINT + name) instanceof JsonObject obj && obj.has("id")
                ? obj.get("id").getAsString()
                : null;
        if (uuid == null) {
            return null;
        }
        JsonElement profile = readJson(PROFILE_ENDPOINT + uuid + "?unsigned=false");
        if (!(profile instanceof JsonObject obj) || !obj.has("properties")) {
            return null;
        }
        for (JsonElement element : obj.getAsJsonArray("properties")) {
            JsonObject property = element.getAsJsonObject();
            if (!"textures".equals(property.get("name").getAsString())) {
                continue;
            }
            String value = property.get("value").getAsString();
            String signature = property.has("signature") ? property.get("signature").getAsString() : null;
            return new Skin(name, value, signature, System.currentTimeMillis());
        }
        return null;
    }

    private JsonElement readJson(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        connection.setRequestProperty("User-Agent", "MCreator");
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        try {
            if (connection.getResponseCode() != 200) {
                return null;
            }
            try (InputStreamReader reader =
                         new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader);
            }
        } finally {
            connection.disconnect();
        }
    }

    // ------------------------------------------------------------- persistence

    private void load() {
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        for (String key : yaml.getKeys(false)) {
            cache.put(key, new Skin(
                    yaml.getString(key + ".owner", key),
                    yaml.getString(key + ".value", ""),
                    yaml.getString(key + ".signature"),
                    yaml.getLong(key + ".fetched-at")));
        }
    }

    public synchronized void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        cache.forEach((key, skin) -> {
            yaml.set(key + ".owner", skin.owner());
            yaml.set(key + ".value", skin.value());
            yaml.set(key + ".signature", skin.signature());
            yaml.set(key + ".fetched-at", skin.fetchedAt());
        });
        try {
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not save skins.yml", e);
        }
    }
}
