package master.com.mCreator.scene;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import master.com.mCreator.MCreator;
import master.com.mCreator.actor.Actor;
import master.com.mCreator.actor.ActorEvent;
import master.com.mCreator.util.Args;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Runs one scripted scene at a time.
 *
 * <p>A scene is a list of steps. Normal steps run instantly (they give actors
 * goals); {@code wait} and {@code wait_for} pause the script. If the scene has
 * a {@code record} block, the camera player's Flashback starts before step one
 * and finishes after the last step plus a short post-roll.</p>
 *
 * <pre>
 * {
 *   "name": "noob_vs_pro",
 *   "record": {"player": "Kalo", "pre_roll": 20, "post_roll": 60,
 *              "camera": {"at": {"player": "Kalo"}}},
 *   "cleanup": true,
 *   "steps": [
 *     {"do": "spawn", "name": "Pro", "at": {"player": "Kalo", "forward": 6, "right": -2}, "equip": {"kit": "netherite"}},
 *     {"do": "spawn", "name": "Noob", "at": {"player": "Kalo", "forward": 6, "right": 2}, "equip": {"kit": "leather"}},
 *     {"do": "say", "name": "Noob", "message": "1v1 me bro"},
 *     {"do": "wait", "ticks": 30},
 *     {"do": "fight", "name": "Pro", "target": "Noob", "skill": 0.95, "target_skill": 0.2, "on_win": "crouch_spam"},
 *     {"do": "wait_for", "event": "dead", "name": "Noob", "timeout": 600},
 *     {"do": "marker", "color": "red", "text": "KO"},
 *     {"do": "wait", "ticks": 40}
 *   ]
 * }
 * </pre>
 */
public final class SceneManager {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final MCreator plugin;
    private final ActionExecutor executor;
    private final File dir;
    private Active active;
    private Active last;
    private BukkitTask task;

    public SceneManager(MCreator plugin, ActionExecutor executor) {
        this.plugin = plugin;
        this.executor = executor;
        this.dir = new File(plugin.getDataFolder(), "scenes");
        if (!dir.exists() && !dir.mkdirs()) {
            plugin.getLogger().warning("Could not create " + dir);
        }
    }

    public void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    public void shutdown() {
        if (active != null) {
            stop("plugin disabled");
        }
        if (task != null) {
            task.cancel();
        }
    }

    // ------------------------------------------------------------------ API

    /**
     * Runs a scene. Any string value "@player" in it is replaced with
     * {@code player} (or the first online player), so saved scenes work for anyone.
     */
    public String run(JsonObject scene, boolean replace, String player) {
        if (player == null) {
            player = Bukkit.getOnlinePlayers().stream().findFirst().map(Player::getName).orElse(null);
        }
        scene = substitute(scene, player).getAsJsonObject();
        if (active != null) {
            if (!replace) {
                throw new IllegalStateException("Scene '" + active.name + "' is still running. Stop it first or pass replace=true.");
            }
            stop("replaced by a new scene");
        }
        JsonArray steps = scene.has("steps") && scene.get("steps").isJsonArray()
                ? scene.getAsJsonArray("steps") : null;
        if (steps == null || steps.isEmpty()) {
            throw new IllegalArgumentException("Scene needs a non-empty 'steps' array");
        }
        for (int i = 0; i < steps.size(); i++) {
            if (!steps.get(i).isJsonObject() || !steps.get(i).getAsJsonObject().has("do")) {
                throw new IllegalArgumentException("Step " + (i + 1) + " needs a 'do' field");
            }
        }
        String saveAs = Args.str(scene, "save_as", null);
        if (saveAs != null) {
            save(saveAs, scene);
        }

        Active a = new Active();
        a.name = Args.str(scene, "name", saveAs != null ? saveAs : "scene");
        a.steps = steps;
        a.cleanup = Args.bool(scene, "cleanup", false);
        a.maxTicks = plugin.getConfig().getInt("scenes.max-seconds", 600) * 20;

        JsonObject record = Args.obj(scene, "record");
        if (record != null) {
            a.recorder = Args.reqStr(record, "player");
            a.preRoll = Args.integer(record, "pre_roll", 20);
            a.postRoll = Args.integer(record, "post_roll", 60);
            a.record = true;
            Player p = Bukkit.getPlayerExact(a.recorder);
            if (p == null) {
                throw new IllegalArgumentException("Recorder " + a.recorder + " is not online");
            }
            JsonObject cam = Args.obj(record, "camera");
            if (cam != null) {
                JsonObject step = cam.deepCopy();
                step.addProperty("do", "camera");
                a.log(executor.execute(step, a.recorder));
            }
            if (plugin.recording().hasMod(p)) {
                a.log(plugin.recording().startRecording(p));
                a.waitTicks = a.preRoll;
            } else {
                a.record = false;
                a.log("WARNING: " + a.recorder + " has no MCreator Companion mod - running without recording");
            }
        } else {
            a.recorder = Args.str(scene, "player", null);
        }

        a.listener = event -> {
            if (event.type() == ActorEvent.Type.DIED) {
                a.log(event.actor() + " died" + (event.other() != null ? " (killed by " + event.other() + ")" : ""));
            } else {
                a.log(event.actor() + " arrived");
            }
        };
        plugin.actors().addListener(a.listener);
        active = a;
        a.log("scene '" + a.name + "' started with " + steps.size() + " steps");
        return "Scene '" + a.name + "' started (" + steps.size() + " steps"
                + (a.record ? ", recording " + a.recorder : "") + ").";
    }

    private static JsonElement substitute(JsonElement e, String player) {
        if (e.isJsonObject()) {
            JsonObject out = new JsonObject();
            for (var entry : e.getAsJsonObject().entrySet()) {
                out.add(entry.getKey(), substitute(entry.getValue(), player));
            }
            return out;
        }
        if (e.isJsonArray()) {
            JsonArray out = new JsonArray();
            for (JsonElement x : e.getAsJsonArray()) {
                out.add(substitute(x, player));
            }
            return out;
        }
        if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() && e.getAsString().equals("@player")) {
            if (player == null) {
                throw new IllegalArgumentException("Scene uses @player but nobody is online");
            }
            return new com.google.gson.JsonPrimitive(player);
        }
        return e;
    }

    public String stop(String reason) {
        Active a = active;
        if (a == null) {
            return "No scene is running.";
        }
        a.log("stopped: " + reason);
        finish(a);
        return "Scene '" + a.name + "' stopped.";
    }

    public JsonObject status() {
        JsonObject o = new JsonObject();
        Active a = active != null ? active : last;
        if (a == null) {
            o.addProperty("state", "no scene has run yet");
            return o;
        }
        o.addProperty("name", a.name);
        o.addProperty("state", a == active ? (a.phase == Phase.POST_ROLL ? "post-roll" : "running") : "finished");
        o.addProperty("step", Math.min(a.index, a.steps.size()) + "/" + a.steps.size());
        o.addProperty("elapsed_seconds", a.elapsed / 20.0D);
        o.addProperty("recording", a.record);
        if (a.waitingFor != null) {
            o.addProperty("waiting_for", a.waitingFor.toString());
        }
        JsonArray log = new JsonArray();
        for (String line : a.logLines) {
            log.add(line);
        }
        o.add("log", log);
        return o;
    }

    public boolean isRunning() {
        return active != null;
    }

    // --------------------------------------------------------------- saving

    public void save(String name, JsonObject scene) {
        String safe = safeName(name);
        JsonObject copy = scene.deepCopy();
        copy.remove("save_as");
        copy.addProperty("name", safe);
        try {
            Files.writeString(new File(dir, safe + ".json").toPath(), GSON.toJson(copy), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Could not save scene: " + e.getMessage());
        }
    }

    public JsonObject load(String name) {
        File f = new File(dir, safeName(name) + ".json");
        if (!f.exists()) {
            throw new IllegalArgumentException("No saved scene '" + name + "'. Saved: " + list());
        }
        try {
            return JsonParser.parseString(Files.readString(f.toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException e) {
            throw new IllegalStateException("Could not read scene: " + e.getMessage());
        }
    }

    public List<String> list() {
        List<String> out = new ArrayList<>();
        File[] files = dir.listFiles((d, n) -> n.endsWith(".json"));
        if (files != null) {
            for (File f : files) {
                out.add(f.getName().substring(0, f.getName().length() - 5));
            }
        }
        out.sort(String::compareTo);
        return out;
    }

    private static String safeName(String name) {
        String s = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_\\-]", "_");
        if (s.isEmpty()) {
            throw new IllegalArgumentException("Bad scene name");
        }
        return s;
    }

    // ----------------------------------------------------------------- tick

    private enum Phase { STEPS, POST_ROLL }

    private static final class Active {
        String name;
        JsonArray steps;
        int index;
        int waitTicks;
        JsonObject waitingFor;
        int waitForTicks;
        String recorder;
        boolean record;
        boolean cleanup;
        int preRoll;
        int postRoll;
        int elapsed;
        int maxTicks;
        Phase phase = Phase.STEPS;
        final List<String> logLines = new ArrayList<>();
        Consumer<ActorEvent> listener;

        void log(String line) {
            logLines.add(String.format(Locale.ROOT, "[%.1fs] %s", elapsed / 20.0D, line));
            if (logLines.size() > 300) {
                logLines.remove(0);
            }
        }
    }

    private void tick() {
        Active a = active;
        if (a == null) {
            return;
        }
        a.elapsed++;
        if (a.elapsed > a.maxTicks) {
            a.log("hit the scene time limit (scenes.max-seconds)");
            finish(a);
            return;
        }
        if (a.waitTicks > 0) {
            a.waitTicks--;
            return;
        }
        if (a.phase == Phase.POST_ROLL) {
            finish(a);
            return;
        }
        if (a.waitingFor != null) {
            a.waitForTicks--;
            if (waitSatisfied(a.waitingFor)) {
                a.log("done waiting for " + describeWait(a.waitingFor));
                a.waitingFor = null;
            } else if (a.waitForTicks <= 0) {
                a.log("gave up waiting for " + describeWait(a.waitingFor) + " (timeout)");
                a.waitingFor = null;
            } else {
                return;
            }
        }

        int budget = 64; // never run an endless batch in one tick
        while (a.index < a.steps.size() && budget-- > 0) {
            JsonObject step = a.steps.get(a.index++).getAsJsonObject();
            String what = Args.str(step, "do", "").toLowerCase(Locale.ROOT);
            if (what.equals("wait")) {
                a.waitTicks = Math.max(0, Args.integer(step, "ticks",
                        (int) Math.round(Args.num(step, "seconds", 1.0D) * 20)) - 1);
                return;
            }
            if (what.equals("wait_for")) {
                a.waitingFor = step;
                a.waitForTicks = Args.integer(step, "timeout", 1200);
                return;
            }
            try {
                a.log(executor.execute(step, a.recorder));
            } catch (Exception e) {
                a.log("step " + a.index + " (" + what + ") failed: " + e.getMessage());
            }
        }

        if (a.index >= a.steps.size()) {
            a.log("all steps done");
            a.phase = Phase.POST_ROLL;
            a.waitTicks = a.record ? a.postRoll : 0;
        }
    }

    private boolean waitSatisfied(JsonObject w) {
        String event = Args.str(w, "event", "dead").toLowerCase(Locale.ROOT);
        List<String> names = Args.strings(w, "names");
        names.addAll(Args.strings(w, "name"));
        boolean any = Args.str(w, "mode", "all").equalsIgnoreCase("any");
        if (names.isEmpty()) {
            return true;
        }
        int hits = 0;
        for (String n : names) {
            Actor actor = plugin.actors().get(n);
            boolean ok = switch (event) {
                case "dead", "died" -> actor == null || actor.isDead() || actor.isRemoved()
                        || (Bukkit.getPlayerExact(n) != null && Bukkit.getPlayerExact(n).isDead());
                case "arrived", "idle" -> actor == null || actor.isDead() || actor.goal() == Actor.Goal.IDLE;
                case "fight_over" -> actor == null || actor.isDead() || actor.goal() != Actor.Goal.FIGHT;
                default -> true;
            };
            if (ok) {
                hits++;
            }
        }
        return any ? hits > 0 : hits == names.size();
    }

    private static String describeWait(JsonObject w) {
        List<String> names = Args.strings(w, "names");
        names.addAll(Args.strings(w, "name"));
        return Args.str(w, "event", "dead") + " " + names;
    }

    private void finish(Active a) {
        if (a.record && a.recorder != null) {
            Player p = Bukkit.getPlayerExact(a.recorder);
            if (p != null) {
                try {
                    a.log(plugin.recording().finishRecording(p));
                    plugin.recording().stopFollow(p);
                } catch (Exception e) {
                    a.log("could not finish recording: " + e.getMessage());
                }
            }
        }
        if (a.cleanup) {
            int n = plugin.actors().removeAll();
            a.log("cleanup removed " + n + " actors");
        }
        a.log("scene finished");
        if (a.listener != null) {
            plugin.actors().removeListener(a.listener);
        }
        last = a;
        active = null;
    }
}
