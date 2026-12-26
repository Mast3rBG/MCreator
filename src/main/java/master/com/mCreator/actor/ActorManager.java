package master.com.mCreator.actor;

import master.com.mCreator.MCreator;
import master.com.mCreator.npc.PacketNPC;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Owns every actor, ticks them, and keeps a short event log for the AI. */
public final class ActorManager {

    private static final int LOG_SIZE = 200;

    private final MCreator plugin;
    private final Map<String, Actor> actors = new LinkedHashMap<>();
    private final Deque<String> log = new ArrayDeque<>();
    private final List<Consumer<ActorEvent>> listeners = new CopyOnWriteArrayList<>();
    private BukkitTask task;
    private long tick;

    public ActorManager(MCreator plugin) {
        this.plugin = plugin;
    }

    public void start() {
        cleanupOrphanBodies();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 1L, 1L);
    }

    public void shutdown() {
        if (task != null) {
            task.cancel();
        }
        removeAll();
    }

    private void tickAll() {
        tick++;
        for (Actor actor : new ArrayList<>(actors.values())) {
            try {
                actor.tick(tick);
            } catch (Throwable t) {
                plugin.getLogger().warning("Actor " + actor.name() + " errored and was removed: " + t);
                actor.remove();
            }
            if (actor.isRemoved()) {
                actors.remove(key(actor.name()));
            }
        }
    }

    /** Bodies are never saved, but a crash could still leave some behind. */
    public void cleanupOrphanBodies() {
        for (World world : Bukkit.getWorlds()) {
            for (Zombie z : world.getEntitiesByClass(Zombie.class)) {
                if (z.getPersistentDataContainer().has(MCreator.BODY_KEY, PersistentDataType.STRING)
                        && byBody(z) == null) {
                    z.remove();
                }
            }
        }
    }

    // ------------------------------------------------------------------ CRUD

    public Actor spawn(String name, String skin, Location at) {
        String clean = PacketNPC.sanitize(name);
        if (clean.isEmpty()) {
            throw new IllegalArgumentException("Actor name is empty");
        }
        if (Bukkit.getPlayerExact(clean) != null) {
            throw new IllegalArgumentException("A real player called " + clean + " is online; pick another name");
        }
        Actor existing = actors.get(key(clean));
        if (existing != null) {
            existing.remove();
            actors.remove(key(clean));
        }
        int max = plugin.getConfig().getInt("actors.max-actors", 30);
        if (actors.size() >= max) {
            throw new IllegalStateException("Actor limit reached (" + max + "). Remove some first.");
        }
        Actor actor = new Actor(plugin, this, clean, skin);
        actor.spawn(at);
        actors.put(key(clean), actor);
        log("spawned " + clean);
        return actor;
    }

    public boolean remove(String name) {
        Actor actor = actors.remove(key(name));
        if (actor == null) {
            return false;
        }
        actor.remove();
        log("removed " + actor.name());
        return true;
    }

    public int removeAll() {
        int n = actors.size();
        for (Actor actor : actors.values()) {
            actor.remove();
        }
        actors.clear();
        if (n > 0) {
            log("removed all actors (" + n + ")");
        }
        return n;
    }

    public Actor get(String name) {
        return name == null ? null : actors.get(key(name));
    }

    public Actor require(String name) {
        Actor a = get(name);
        if (a == null || a.isRemoved()) {
            throw new IllegalArgumentException("No actor named '" + name + "'. Existing: " + actors.keySet());
        }
        return a;
    }

    public Collection<Actor> all() {
        return List.copyOf(actors.values());
    }

    public Actor byBody(Entity entity) {
        if (!(entity instanceof Zombie z)) {
            return null;
        }
        String name = z.getPersistentDataContainer().get(MCreator.BODY_KEY, PersistentDataType.STRING);
        if (name == null) {
            return null;
        }
        Actor actor = actors.get(key(name));
        return actor != null && actor.body() == z ? actor : null;
    }

    /** An actor's body, or a real online player, by name. */
    public Entity resolveEntity(String name) {
        if (name == null) {
            return null;
        }
        Actor actor = get(name);
        if (actor != null && actor.isAlive()) {
            return actor.body();
        }
        if (actor != null) {
            return null;
        }
        Player player = Bukkit.getPlayerExact(name);
        if (player == null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().equalsIgnoreCase(name)) {
                    return p;
                }
            }
        }
        return player;
    }

    /** Re-checks who sees what right now (e.g. after the camera switched to spectator). */
    public void refreshVisibility() {
        for (Actor a : actors.values()) {
            if (a.isAlive()) {
                a.updateVisibility();
            }
        }
    }

    public void hideAllFrom(Player player) {
        for (Actor a : actors.values()) {
            a.hideFrom(player);
        }
    }

    // ------------------------------------------------------------ events/log

    public void addListener(Consumer<ActorEvent> listener) {
        listeners.add(listener);
    }

    public void removeListener(Consumer<ActorEvent> listener) {
        listeners.remove(listener);
    }

    void fire(ActorEvent event) {
        for (Consumer<ActorEvent> l : listeners) {
            try {
                l.accept(event);
            } catch (Throwable t) {
                plugin.getLogger().warning("Actor event listener failed: " + t);
            }
        }
    }

    public synchronized void log(String line) {
        log.addLast("[t" + tick + "] " + line);
        while (log.size() > LOG_SIZE) {
            log.removeFirst();
        }
    }

    public synchronized List<String> recentLog(int max) {
        List<String> all = new ArrayList<>(log);
        return all.subList(Math.max(0, all.size() - max), all.size());
    }

    public long currentTick() {
        return tick;
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
