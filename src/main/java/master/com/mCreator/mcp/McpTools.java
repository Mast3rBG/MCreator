package master.com.mCreator.mcp;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import master.com.mCreator.MCreator;
import master.com.mCreator.actor.Actor;
import master.com.mCreator.util.Args;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** The tools Claude can call. Every call is run on the server's main thread. */
public final class McpTools {

    static final String INSTRUCTIONS = """
            MCreator controls fake players ("actors") on a Minecraft server and records them with Flashback \
            to make short-form clips (TikTok / YouTube Shorts). Typical flow: get_world_info to find the camera \
            player and where they stand -> design a 15-45 second scene with a hook in the first seconds -> \
            run_scene with a record block -> poll scene_status until finished -> tell the user the replay is \
            saved in Flashback with markers at the highlights, and suggest the edit (camera angles, 1080x1920 export). \
            Positions relative to the camera player ({"player":"Name","forward":6}) are the easiest way to stage actors \
            in view. 20 ticks = 1 second.""";

    private static final Gson PRETTY = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final MCreator plugin;
    private final JsonArray allDefinitions;

    public McpTools(MCreator plugin) {
        this.plugin = plugin;
        try (InputStream in = plugin.getResource("mcp-tools.json")) {
            if (in == null) {
                throw new IllegalStateException("mcp-tools.json missing from the jar");
            }
            allDefinitions = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonArray();
        } catch (Exception e) {
            throw new IllegalStateException("Could not load tool definitions", e);
        }
    }

    JsonArray definitions() {
        boolean commands = plugin.getConfig().getBoolean("mcp.allow-console-commands", false);
        JsonArray out = new JsonArray();
        for (JsonElement e : allDefinitions) {
            String name = e.getAsJsonObject().get("name").getAsString();
            if (name.equals("run_command") && !commands) {
                continue;
            }
            out.add(e);
        }
        return out;
    }

    JsonObject call(String name, JsonObject args) {
        String text;
        boolean isError = false;
        try {
            Future<String> future = Bukkit.getScheduler().callSyncMethod(plugin, () -> handle(name, args));
            text = future.get(15, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            text = "Error: " + cause.getMessage();
            isError = true;
        } catch (TimeoutException e) {
            text = "Error: the server didn't answer within 15 seconds (is it lagging or paused?)";
            isError = true;
        } catch (Exception e) {
            text = "Error: " + e.getMessage();
            isError = true;
        }
        JsonObject result = new JsonObject();
        JsonArray content = new JsonArray();
        JsonObject block = new JsonObject();
        block.addProperty("type", "text");
        block.addProperty("text", text == null ? "" : text);
        content.add(block);
        result.add("content", content);
        result.addProperty("isError", isError);
        return result;
    }

    private String handle(String name, JsonObject args) {
        return switch (name) {
            case "get_world_info" -> worldInfo();
            case "spawn_actor" -> {
                JsonObject step = args.deepCopy();
                step.addProperty("do", "spawn");
                JsonObject equip = Args.obj(args, "equip");
                if (args.has("kit")) {
                    if (equip == null) {
                        equip = new JsonObject();
                    }
                    equip.addProperty("kit", Args.str(args, "kit", "none"));
                    step.add("equip", equip);
                }
                yield exec(step);
            }
            case "control_actor" -> {
                JsonObject step = args.deepCopy();
                String action = Args.reqStr(args, "action").toLowerCase(Locale.ROOT);
                step.remove("action");
                if (action.equals("unsneak")) {
                    step.addProperty("on", false);
                    action = "sneak";
                }
                step.addProperty("do", action);
                yield exec(step);
            }
            case "equip_actor" -> {
                JsonObject step = args.deepCopy();
                step.addProperty("do", "equip");
                yield exec(step);
            }
            case "remove_actors" -> {
                JsonObject step = args.deepCopy();
                step.addProperty("do", "remove");
                yield exec(step);
            }
            case "run_scene" -> {
                JsonObject scene = Args.obj(args, "scene");
                if (scene == null) {
                    throw new IllegalArgumentException("Missing 'scene' object");
                }
                yield plugin.scenes().run(scene, Args.bool(args, "replace", false), Args.str(args, "player", null))
                        + " Poll scene_status to follow it.";
            }
            case "play_saved_scene" -> plugin.scenes().run(plugin.scenes().load(Args.reqStr(args, "name")),
                    Args.bool(args, "replace", false), Args.str(args, "player", null));
            case "list_saved_scenes" -> {
                var list = plugin.scenes().list();
                yield list.isEmpty() ? "No saved scenes yet." : String.join(", ", list);
            }
            case "scene_status" -> PRETTY.toJson(plugin.scenes().status());
            case "stop_scene" -> plugin.scenes().stop("stopped by Claude");
            case "recording" -> {
                JsonObject step = new JsonObject();
                String action = Args.reqStr(args, "action").toLowerCase(Locale.ROOT);
                step.addProperty("do", switch (action) {
                    case "start" -> "record_start";
                    case "finish", "stop" -> "record_finish";
                    case "mark" -> "marker";
                    default -> throw new IllegalArgumentException("action must be start, finish or mark");
                });
                step.addProperty("player", Args.reqStr(args, "player"));
                if (args.has("color")) {
                    step.add("color", args.get("color"));
                }
                if (args.has("text")) {
                    step.add("text", args.get("text"));
                }
                yield exec(step);
            }
            case "camera" -> {
                JsonObject step = args.deepCopy();
                step.addProperty("do", "camera");
                yield exec(step);
            }
            case "set_environment" -> {
                StringBuilder out = new StringBuilder();
                if (args.has("time")) {
                    JsonObject s = new JsonObject();
                    s.addProperty("do", "time");
                    s.add("value", args.get("time"));
                    if (args.has("world")) {
                        s.add("world", args.get("world"));
                    }
                    out.append(exec(s)).append(". ");
                }
                if (args.has("weather")) {
                    JsonObject s = new JsonObject();
                    s.addProperty("do", "weather");
                    s.add("type", args.get("weather"));
                    if (args.has("world")) {
                        s.add("world", args.get("world"));
                    }
                    out.append(exec(s));
                }
                yield out.isEmpty() ? "Nothing to change." : out.toString();
            }
            case "show_title" -> {
                JsonObject step = args.deepCopy();
                step.addProperty("do", "title");
                yield exec(step);
            }
            case "get_log" -> String.join("\n", plugin.actors().recentLog(Args.integer(args, "lines", 40)));
            case "run_command" -> {
                JsonObject step = args.deepCopy();
                step.addProperty("do", "command");
                yield exec(step);
            }
            default -> throw new IllegalArgumentException("Unknown tool " + name);
        };
    }

    private String exec(JsonObject step) {
        return plugin.executor().execute(step, null);
    }

    private String worldInfo() {
        JsonObject o = new JsonObject();
        JsonArray players = new JsonArray();
        for (Player p : Bukkit.getOnlinePlayers()) {
            JsonObject j = new JsonObject();
            Location l = p.getLocation();
            j.addProperty("name", p.getName());
            j.addProperty("world", l.getWorld().getName());
            j.addProperty("x", round(l.getX()));
            j.addProperty("y", round(l.getY()));
            j.addProperty("z", round(l.getZ()));
            j.addProperty("yaw", round(l.getYaw()));
            j.addProperty("pitch", round(l.getPitch()));
            j.addProperty("gamemode", p.getGameMode().name().toLowerCase(Locale.ROOT));
            j.addProperty("has_companion_mod", plugin.recording().hasMod(p));
            j.addProperty("recording", plugin.recording().isRecording(p));
            j.addProperty("ground_block", l.clone().subtract(0, 0.1, 0).getBlock().getType().getKey().getKey());
            players.add(j);
        }
        o.add("players", players);

        JsonArray actors = new JsonArray();
        for (Actor a : plugin.actors().all()) {
            actors.add(a.describe());
        }
        o.add("actors", actors);

        JsonArray worlds = new JsonArray();
        for (World w : Bukkit.getWorlds()) {
            JsonObject j = new JsonObject();
            j.addProperty("name", w.getName());
            j.addProperty("environment", w.getEnvironment().name().toLowerCase(Locale.ROOT));
            j.addProperty("time", w.getTime());
            j.addProperty("weather", w.isThundering() ? "thunder" : w.hasStorm() ? "rain" : "clear");
            worlds.add(j);
        }
        o.add("worlds", worlds);
        o.addProperty("scene_running", plugin.scenes().isRunning());
        o.add("saved_scenes", PRETTY.toJsonTree(plugin.scenes().list()));
        return PRETTY.toJson(o);
    }

    private static double round(double v) {
        return Math.round(v * 10.0D) / 10.0D;
    }
}
