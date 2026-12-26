package master.com.mCreator.record;

import master.com.mCreator.MCreator;
import master.com.mCreator.actor.Actor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Talks to the MCreator Companion client mod, which drives Flashback.
 *
 * <p>Protocol (UTF-8 text in a plugin message on {@value #CONTROL}):</p>
 * <pre>
 *   start                         -> /flashback start
 *   finish                        -> /flashback finish
 *   mark|&lt;color&gt;|&lt;description&gt;  -> /flashback mark &lt;color&gt; true &lt;description&gt;
 * </pre>
 * <p>The mod answers on {@value #STATUS} with short status lines, which go
 * into the actor log so the AI can see whether recording really started.</p>
 */
public final class RecordingService implements PluginMessageListener {

    public static final String CONTROL = "mcreator:control";
    public static final String STATUS = "mcreator:status";

    private final MCreator plugin;
    private final Map<UUID, Boolean> recording = new HashMap<>();
    private final Map<UUID, Follow> follows = new HashMap<>();
    private BukkitTask followTask;

    private record Follow(String actor, double distance, double height, double angle) {
    }

    public RecordingService(MCreator plugin) {
        this.plugin = plugin;
    }

    public void start() {
        Bukkit.getMessenger().registerOutgoingPluginChannel(plugin, CONTROL);
        Bukkit.getMessenger().registerIncomingPluginChannel(plugin, STATUS, this);
        followTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickFollow, 1L, 1L);
    }

    public void shutdown() {
        for (UUID id : Map.copyOf(recording).keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && Boolean.TRUE.equals(recording.get(id))) {
                send(p, "finish");
            }
        }
        if (followTask != null) {
            followTask.cancel();
        }
        Bukkit.getMessenger().unregisterOutgoingPluginChannel(plugin);
        Bukkit.getMessenger().unregisterIncomingPluginChannel(plugin);
    }

    // ----------------------------------------------------------------- mod

    public boolean hasMod(Player player) {
        return player.getListeningPluginChannels().contains(CONTROL);
    }

    public boolean isRecording(Player player) {
        return Boolean.TRUE.equals(recording.get(player.getUniqueId()));
    }

    public String startRecording(Player player) {
        requireMod(player);
        send(player, "start");
        recording.put(player.getUniqueId(), true);
        plugin.actors().log("recording started for " + player.getName());
        return "Told " + player.getName() + "'s Flashback to start recording.";
    }

    public String finishRecording(Player player) {
        requireMod(player);
        send(player, "finish");
        recording.put(player.getUniqueId(), false);
        plugin.actors().log("recording finished for " + player.getName());
        return "Told " + player.getName() + "'s Flashback to finish and save the replay.";
    }

    public String mark(Player player, String color, String description) {
        requireMod(player);
        String c = color == null || color.isBlank() ? "gold" : color.trim().toLowerCase(Locale.ROOT);
        String d = description == null ? "" : description.replace('|', '/').replace('\n', ' ');
        send(player, "mark|" + c + "|" + d);
        plugin.actors().log("marker '" + d + "' (" + c + ") for " + player.getName());
        return "Marker added: " + d;
    }

    private void requireMod(Player player) {
        if (!hasMod(player)) {
            throw new IllegalStateException(player.getName()
                    + " doesn't have the MCreator Companion mod (with Flashback) installed, or joined before it loaded.");
        }
    }

    private void send(Player player, String message) {
        player.sendPluginMessage(plugin, CONTROL, message.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!STATUS.equals(channel)) {
            return;
        }
        String text = new String(message, StandardCharsets.UTF_8);
        if (text.length() > 200) {
            text = text.substring(0, 200);
        }
        plugin.actors().log("[" + player.getName() + " client] " + text);
    }

    // -------------------------------------------------------------- camera

    /** Puts the camera player in spectator at a spot, optionally looking at a point. */
    public void place(Player player, Location at, Location lookAt) {
        follows.remove(player.getUniqueId());
        if (plugin.getConfig().getBoolean("recording.spectator-camera", true)) {
            player.setGameMode(GameMode.SPECTATOR);
            plugin.actors().refreshVisibility();
        }
        Location target = at.clone();
        if (lookAt != null) {
            Vector dir = lookAt.toVector().subtract(target.toVector());
            if (dir.lengthSquared() > 1.0E-4D) {
                target.setDirection(dir);
            }
        }
        player.teleport(target);
    }

    /** Keeps the camera player orbiting an actor at a fixed distance and height. */
    public void follow(Player player, String actor, double distance, double height, double angle) {
        if (plugin.getConfig().getBoolean("recording.spectator-camera", true)) {
            player.setGameMode(GameMode.SPECTATOR);
            plugin.actors().refreshVisibility();
        }
        follows.put(player.getUniqueId(), new Follow(actor, distance, height, angle));
    }

    public void stopFollow(Player player) {
        follows.remove(player.getUniqueId());
    }

    private void tickFollow() {
        if (follows.isEmpty()) {
            return;
        }
        for (Map.Entry<UUID, Follow> e : Map.copyOf(follows).entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            Follow f = e.getValue();
            Actor actor = plugin.actors().get(f.actor());
            if (p == null || actor == null || actor.isRemoved()) {
                follows.remove(e.getKey());
                continue;
            }
            Location focus = actor.location();
            if (focus == null) {
                continue;
            }
            double rad = Math.toRadians(f.angle());
            Location desired = focus.clone().add(Math.cos(rad) * f.distance(), f.height(), Math.sin(rad) * f.distance());
            Location current = p.getLocation();
            Location next;
            if (!current.getWorld().equals(desired.getWorld()) || current.distanceSquared(desired) > 400) {
                next = desired;
            } else {
                // Ease towards the target so the camera doesn't jitter.
                next = current.clone().add(desired.toVector().subtract(current.toVector()).multiply(0.2D));
            }
            Vector look = focus.clone().add(0, 1.2D, 0).toVector().subtract(next.toVector());
            if (look.lengthSquared() > 1.0E-4D) {
                next.setDirection(look);
            }
            p.teleport(next);
        }
    }
}
