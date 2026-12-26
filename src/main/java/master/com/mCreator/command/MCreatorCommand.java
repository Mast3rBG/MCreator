package master.com.mCreator.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import master.com.mCreator.MCreator;
import master.com.mCreator.actor.Actor;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** {@code /mcreator} - manual control and testing without the AI. */
@SuppressWarnings("deprecation") // ChatColor keeps this file short; it's console/admin output only
public final class MCreatorCommand implements TabExecutor {

    private static final List<String> SUBS = List.of("help", "list", "spawn", "remove", "fight", "kit",
            "say", "play", "stop", "scenes", "status", "record", "camera", "mcp", "reload");

    private final MCreator plugin;

    public MCreatorCommand(MCreator plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        try {
            switch (sub) {
                case "list" -> {
                    if (plugin.actors().all().isEmpty()) {
                        msg(sender, "No actors.");
                    }
                    for (Actor a : plugin.actors().all()) {
                        msg(sender, a.describe());
                    }
                }
                case "spawn" -> {
                    Player p = player(sender);
                    need(args, 2, "/mcreator spawn <name> [skin]");
                    Location at = p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(3));
                    at.setYaw(p.getLocation().getYaw() + 180);
                    at.setPitch(0);
                    JsonObject step = step("spawn");
                    step.addProperty("name", args[1]);
                    step.addProperty("skin", args.length > 2 ? args[2] : args[1]);
                    JsonObject loc = new JsonObject();
                    loc.addProperty("x", at.getX());
                    loc.addProperty("y", at.getY());
                    loc.addProperty("z", at.getZ());
                    loc.addProperty("world", at.getWorld().getName());
                    loc.addProperty("yaw", at.getYaw());
                    step.add("at", loc);
                    msg(sender, run(step));
                }
                case "remove" -> {
                    need(args, 2, "/mcreator remove <name|all>");
                    JsonObject step = step("remove");
                    step.addProperty("name", args[1]);
                    msg(sender, run(step));
                }
                case "fight" -> {
                    need(args, 3, "/mcreator fight <actor> <target> [skill 0-1]");
                    JsonObject step = step("fight");
                    step.addProperty("name", args[1]);
                    step.addProperty("target", args[2]);
                    if (args.length > 3) {
                        step.addProperty("skill", Double.parseDouble(args[3]));
                    }
                    msg(sender, run(step));
                }
                case "kit" -> {
                    need(args, 3, "/mcreator kit <actor> <netherite|diamond|iron|golden|leather|none>");
                    JsonObject step = step("equip");
                    step.addProperty("name", args[1]);
                    step.addProperty("kit", args[2]);
                    msg(sender, run(step));
                }
                case "say" -> {
                    need(args, 3, "/mcreator say <actor> <message...>");
                    JsonObject step = step("say");
                    step.addProperty("name", args[1]);
                    step.addProperty("message", String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
                    msg(sender, run(step));
                }
                case "play" -> {
                    need(args, 2, "/mcreator play <scene>");
                    msg(sender, plugin.scenes().run(plugin.scenes().load(args[1]), true,
                            sender instanceof Player p ? p.getName() : null));
                }
                case "stop" -> msg(sender, plugin.scenes().stop("stopped with /mcreator stop"));
                case "scenes" -> msg(sender, "Saved scenes: " + (plugin.scenes().list().isEmpty()
                        ? "none" : String.join(", ", plugin.scenes().list())));
                case "status" -> {
                    JsonObject s = plugin.scenes().status();
                    for (String key : s.keySet()) {
                        if (!key.equals("log")) {
                            msg(sender, key + ": " + s.get(key).getAsString());
                        }
                    }
                    JsonArray log = s.has("log") ? s.getAsJsonArray("log") : new JsonArray();
                    int from = Math.max(0, log.size() - 8);
                    for (int i = from; i < log.size(); i++) {
                        JsonElement line = log.get(i);
                        sender.sendMessage(ChatColor.GRAY + "  " + line.getAsString());
                    }
                }
                case "record" -> {
                    Player p = player(sender);
                    need(args, 2, "/mcreator record <start|stop|mark> [color] [text...]");
                    String r = switch (args[1].toLowerCase(Locale.ROOT)) {
                        case "start" -> plugin.recording().startRecording(p);
                        case "stop", "finish" -> plugin.recording().finishRecording(p);
                        case "mark" -> plugin.recording().mark(p, args.length > 2 ? args[2] : "gold",
                                args.length > 3 ? String.join(" ", Arrays.copyOfRange(args, 3, args.length)) : "");
                        default -> throw new IllegalArgumentException("start, stop or mark");
                    };
                    msg(sender, r);
                }
                case "camera" -> {
                    Player p = player(sender);
                    need(args, 2, "/mcreator camera <follow <actor> [distance] [height]|release>");
                    if (args[1].equalsIgnoreCase("release")) {
                        plugin.recording().stopFollow(p);
                        msg(sender, "Camera released.");
                    } else {
                        need(args, 3, "/mcreator camera follow <actor> [distance] [height]");
                        plugin.actors().require(args[2]);
                        double dist = args.length > 3 ? Double.parseDouble(args[3]) : 6;
                        double height = args.length > 4 ? Double.parseDouble(args[4]) : 2;
                        plugin.recording().follow(p, args[2], dist, height, 45);
                        msg(sender, "Following " + args[2] + ".");
                    }
                }
                case "mcp" -> {
                    String host = plugin.getConfig().getString("mcp.host", "127.0.0.1");
                    int port = plugin.getConfig().getInt("mcp.port", 8765);
                    msg(sender, "MCP endpoint: http://" + host + ":" + port + "/mcp "
                            + (plugin.mcpRunning() ? ChatColor.GREEN + "(running)" : ChatColor.RED + "(not running - check console)"));
                    if (sender instanceof Player p) {
                        msg(sender, "Companion mod on your client: "
                                + (plugin.recording().hasMod(p) ? ChatColor.GREEN + "yes" : ChatColor.RED + "no"));
                    }
                }
                case "reload" -> {
                    plugin.reloadEverything();
                    msg(sender, "Reloaded config and restarted the MCP server.");
                }
                default -> help(sender, label);
            }
        } catch (Exception e) {
            sender.sendMessage(ChatColor.RED + e.getMessage());
        }
        return true;
    }

    private String run(JsonObject step) {
        return plugin.executor().execute(step, null);
    }

    private static JsonObject step(String action) {
        JsonObject o = new JsonObject();
        o.addProperty("do", action);
        return o;
    }

    private static Player player(CommandSender sender) {
        if (sender instanceof Player p) {
            return p;
        }
        throw new IllegalArgumentException("Only a player can do that.");
    }

    private static void need(String[] args, int n, String usage) {
        if (args.length < n) {
            throw new IllegalArgumentException("Usage: " + usage);
        }
    }

    private static void msg(CommandSender sender, String text) {
        sender.sendMessage(ChatColor.GOLD + "[MCreator] " + ChatColor.WHITE + text);
    }

    private static void help(CommandSender s, String label) {
        String[] lines = {
                "/" + label + " list - all actors",
                "/" + label + " spawn <name> [skin] - spawn an actor in front of you",
                "/" + label + " remove <name|all>",
                "/" + label + " fight <actor> <target> [skill 0-1]",
                "/" + label + " kit <actor> <netherite|diamond|iron|golden|leather|none>",
                "/" + label + " say <actor> <message>",
                "/" + label + " play <scene> / stop / scenes / status",
                "/" + label + " record <start|stop|mark> [color] [text]",
                "/" + label + " camera follow <actor> [dist] [height] | camera release",
                "/" + label + " mcp - connection info for Claude",
                "/" + label + " reload"
        };
        s.sendMessage(ChatColor.GOLD + "MCreator commands:");
        for (String l : lines) {
            s.sendMessage(ChatColor.YELLOW + l);
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : SUBS) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    out.add(s);
                }
            }
            return out;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2 && List.of("remove", "fight", "kit", "say").contains(sub)) {
            plugin.actors().all().forEach(a -> out.add(a.name()));
            if (sub.equals("remove")) {
                out.add("all");
            }
        } else if (args.length == 3 && sub.equals("fight")) {
            plugin.actors().all().forEach(a -> out.add(a.name()));
            plugin.getServer().getOnlinePlayers().forEach(p -> out.add(p.getName()));
        } else if (args.length == 3 && sub.equals("kit")) {
            out.addAll(List.of("netherite", "diamond", "iron", "golden", "leather", "none"));
        } else if (args.length == 2 && sub.equals("play")) {
            out.addAll(plugin.scenes().list());
        } else if (args.length == 2 && sub.equals("record")) {
            out.addAll(List.of("start", "stop", "mark"));
        } else if (args.length == 2 && sub.equals("camera")) {
            out.addAll(List.of("follow", "release"));
        } else if (args.length == 3 && sub.equals("camera")) {
            plugin.actors().all().forEach(a -> out.add(a.name()));
        }
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(last));
        return out;
    }
}
