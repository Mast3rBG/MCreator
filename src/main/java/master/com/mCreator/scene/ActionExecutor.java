package master.com.mCreator.scene;

import com.google.gson.JsonObject;
import master.com.mCreator.MCreator;
import master.com.mCreator.actor.Actor;
import master.com.mCreator.actor.Weapons;
import master.com.mCreator.util.Args;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;

/**
 * Runs one action. The same actions are used by Claude's tools and by scene
 * steps, so anything you can do live you can also put in a saved scene.
 *
 * <p>Every action is a JSON object with a {@code "do"} field. See
 * {@code README.md} for the full list.</p>
 */
public final class ActionExecutor {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final Map<String, EquipmentSlot> SLOTS = Map.of(
            "helmet", EquipmentSlot.HEAD,
            "chestplate", EquipmentSlot.CHEST,
            "leggings", EquipmentSlot.LEGS,
            "boots", EquipmentSlot.FEET,
            "main_hand", EquipmentSlot.HAND,
            "off_hand", EquipmentSlot.OFF_HAND);

    private final MCreator plugin;

    public ActionExecutor(MCreator plugin) {
        this.plugin = plugin;
    }

    /**
     * @param step     the action
     * @param recorder the default camera/recording player for this scene (may be null)
     * @return a short human-readable result
     */
    public String execute(JsonObject step, String recorder) {
        String action = Args.reqStr(step, "do").toLowerCase(Locale.ROOT);
        return switch (action) {
            case "spawn" -> spawn(step);
            case "remove" -> remove(step);
            case "walk", "sprint", "move" -> {
                Actor a = actor(step);
                Location to = Args.location(plugin, step.get("to"), null);
                boolean sprint = action.equals("sprint") || Args.bool(step, "sprint", false);
                a.walkTo(to, sprint);
                yield a.name() + (sprint ? " sprinting" : " walking") + " to " + fmt(to);
            }
            case "follow" -> {
                Actor a = actor(step);
                String target = Args.reqStr(step, "target");
                a.follow(target, Args.num(step, "distance", 3.0D), Args.bool(step, "sprint", true));
                yield a.name() + " following " + target;
            }
            case "fight" -> fight(step);
            case "flee" -> {
                Actor a = actor(step);
                a.flee(Args.reqStr(step, "target"));
                yield a.name() + " running away from " + Args.reqStr(step, "target");
            }
            case "stop" -> {
                Actor a = actor(step);
                a.stop();
                yield a.name() + " stopped";
            }
            case "jump" -> {
                Actor a = actor(step);
                a.jump();
                yield a.name() + " jumped";
            }
            case "sneak", "crouch" -> {
                Actor a = actor(step);
                boolean on = Args.bool(step, "on", true);
                a.setSneaking(on);
                yield a.name() + (on ? " crouching" : " standing");
            }
            case "swing" -> {
                Actor a = actor(step);
                a.swing();
                yield a.name() + " swung";
            }
            case "say", "chat" -> {
                Actor a = actor(step);
                a.say(Args.reqStr(step, "message"));
                yield a.name() + " said it";
            }
            case "look", "look_at" -> {
                Actor a = actor(step);
                String target = Args.str(step, "target", null);
                Location at = step.has("at") ? Args.location(plugin, step.get("at"), a.location()) : null;
                a.lookAt(target, at);
                yield a.name() + " looking at " + (target != null ? target : fmt(at));
            }
            case "emote" -> {
                Actor a = actor(step);
                String type = Args.reqStr(step, "type");
                int ticks = Args.integer(step, "ticks", 60);
                a.emote(type, ticks);
                yield a.name() + " doing " + type + " for " + ticks + " ticks";
            }
            case "equip" -> equip(actor(step), step);
            case "teleport" -> {
                Actor a = actor(step);
                Location to = Args.location(plugin, step.get("to"), a.location());
                a.teleport(to);
                yield a.name() + " teleported to " + fmt(to);
            }
            case "heal" -> {
                Actor a = actor(step);
                a.heal();
                yield a.name() + " healed";
            }
            case "set_health" -> {
                Actor a = actor(step);
                a.setMaxHealth(Args.num(step, "max_health", 20.0D));
                yield a.name() + " max health set";
            }
            case "marker", "mark" -> {
                Player p = recorderPlayer(step, recorder);
                yield plugin.recording().mark(p, Args.str(step, "color", "gold"), Args.str(step, "text", ""));
            }
            case "record_start" -> plugin.recording().startRecording(recorderPlayer(step, recorder));
            case "record_finish", "record_stop" -> plugin.recording().finishRecording(recorderPlayer(step, recorder));
            case "camera" -> camera(step, recorder);
            case "title" -> {
                Component title = MM.deserialize(Args.str(step, "text", ""));
                Component sub = MM.deserialize(Args.str(step, "subtitle", ""));
                Title t = Title.title(title, sub, Title.Times.times(Duration.ofMillis(250),
                        Duration.ofMillis(Args.integer(step, "ticks", 50) * 50L), Duration.ofMillis(400)));
                for (Player p : Bukkit.getOnlinePlayers()) {
                    p.showTitle(t);
                }
                yield "Title shown";
            }
            case "broadcast" -> {
                Bukkit.broadcast(MM.deserialize(Args.reqStr(step, "message")));
                yield "Broadcast sent";
            }
            case "sound" -> sound(step, recorder);
            case "time" -> {
                World w = world(step, recorder);
                String v = Args.reqStr(step, "value").toLowerCase(Locale.ROOT);
                long time = switch (v) {
                    case "day" -> 1000L;
                    case "noon" -> 6000L;
                    case "sunset" -> 12000L;
                    case "night" -> 13000L;
                    case "midnight" -> 18000L;
                    case "sunrise" -> 23000L;
                    default -> Long.parseLong(v);
                };
                w.setTime(time);
                yield "Time set to " + v;
            }
            case "weather" -> {
                World w = world(step, recorder);
                String v = Args.reqStr(step, "type").toLowerCase(Locale.ROOT);
                w.setStorm(!v.equals("clear"));
                w.setThundering(v.equals("thunder"));
                yield "Weather set to " + v;
            }
            case "command" -> {
                if (!plugin.getConfig().getBoolean("mcp.allow-console-commands", false)) {
                    throw new IllegalStateException("Console commands are disabled (mcp.allow-console-commands in config.yml)");
                }
                String cmd = Args.reqStr(step, "command");
                if (cmd.startsWith("/")) {
                    cmd = cmd.substring(1);
                }
                boolean ok = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
                yield (ok ? "Ran: /" : "Command failed: /") + cmd;
            }
            default -> throw new IllegalArgumentException("Unknown action '" + action + "'");
        };
    }

    // -------------------------------------------------------------- actions

    private String spawn(JsonObject step) {
        String name = Args.reqStr(step, "name");
        Location at = Args.location(plugin, step.get("at"), null);
        Actor a = plugin.actors().spawn(name, Args.str(step, "skin", name), at);
        if (step.has("max_health")) {
            a.setMaxHealth(Args.num(step, "max_health", 20.0D));
        }
        JsonObject equip = Args.obj(step, "equip");
        if (equip != null) {
            equip(a, equip);
        }
        return "Spawned " + a.name() + " at " + fmt(at);
    }

    private String remove(JsonObject step) {
        String name = Args.reqStr(step, "name");
        if (name.equalsIgnoreCase("all") || name.equals("*")) {
            return "Removed " + plugin.actors().removeAll() + " actors";
        }
        return plugin.actors().remove(name) ? "Removed " + name : "No actor named " + name;
    }

    private String fight(JsonObject step) {
        Actor a = actor(step);
        String target = Args.reqStr(step, "target");
        if (plugin.actors().resolveEntity(target) == null) {
            throw new IllegalArgumentException("Nobody to fight called " + target);
        }
        double skill = Args.num(step, "skill", 0.7D);
        a.fight(target, skill, Args.str(step, "on_win", "none"));
        StringBuilder out = new StringBuilder(a.name() + " fighting " + target + " (skill " + skill + ")");
        Actor other = plugin.actors().get(target);
        if (other != null && Args.bool(step, "mutual", true)) {
            other.fight(a.name(), Args.num(step, "target_skill", skill), Args.str(step, "target_on_win", "none"));
            out.append(", and ").append(other.name()).append(" fights back");
        }
        return out.toString();
    }

    private String equip(Actor a, JsonObject step) {
        StringBuilder out = new StringBuilder(a.name() + " equipped:");
        for (Map.Entry<String, EquipmentSlot> e : SLOTS.entrySet()) {
            if (!step.has(e.getKey())) {
                continue;
            }
            ItemStack item = Weapons.parse(Args.str(step, e.getKey(), null));
            a.equip(e.getValue(), item);
            out.append(' ').append(e.getKey()).append('=').append(item == null ? "none" : item.getType().getKey().getKey());
        }
        String kit = Args.str(step, "kit", null);
        if (kit != null) {
            applyKit(a, kit);
            out.append(" kit=").append(kit);
        }
        return out.toString();
    }

    private void applyKit(Actor a, String kit) {
        String tier = switch (kit.toLowerCase(Locale.ROOT)) {
            case "netherite" -> "netherite";
            case "diamond" -> "diamond";
            case "iron" -> "iron";
            case "gold", "golden" -> "golden";
            case "leather", "noob" -> "leather";
            case "none", "naked" -> null;
            default -> throw new IllegalArgumentException("Unknown kit " + kit + " (netherite, diamond, iron, golden, leather, none)");
        };
        if (tier == null) {
            for (EquipmentSlot slot : SLOTS.values()) {
                a.equip(slot, null);
            }
            return;
        }
        a.equip(EquipmentSlot.HEAD, Weapons.parse(tier + "_helmet"));
        a.equip(EquipmentSlot.CHEST, Weapons.parse(tier + "_chestplate"));
        a.equip(EquipmentSlot.LEGS, Weapons.parse(tier + "_leggings"));
        a.equip(EquipmentSlot.FEET, Weapons.parse(tier + "_boots"));
        String sword = tier.equals("leather") ? "wooden_sword" : tier + "_sword";
        a.equip(EquipmentSlot.HAND, Weapons.parse(sword));
    }

    private String camera(JsonObject step, String recorder) {
        Player p = recorderPlayer(step, recorder);
        String follow = Args.str(step, "follow", null);
        if (follow != null) {
            plugin.actors().require(follow);
            plugin.recording().follow(p, follow, Args.num(step, "distance", 6.0D),
                    Args.num(step, "height", 2.0D), Args.num(step, "angle", 45.0D));
            return "Camera (" + p.getName() + ") following " + follow;
        }
        if (Args.bool(step, "release", false)) {
            plugin.recording().stopFollow(p);
            return "Camera released";
        }
        Location at = Args.location(plugin, step.get("at"), p.getLocation());
        Location look = step.has("look_at") ? Args.location(plugin, step.get("look_at"), at) : null;
        if (look != null && step.get("look_at").isJsonPrimitive()) {
            look.add(0, 1.2D, 0); // look at a body, not its feet
        }
        plugin.recording().place(p, at, look);
        return "Camera (" + p.getName() + ") placed at " + fmt(at);
    }

    private String sound(JsonObject step, String recorder) {
        String id = Args.reqStr(step, "sound").toLowerCase(Locale.ROOT);
        NamespacedKey key = id.contains(":") ? NamespacedKey.fromString(id) : NamespacedKey.minecraft(id);
        Sound sound = key == null ? null : Registry.SOUNDS.get(key);
        if (sound == null && !id.contains(":")) {
            // Allow enum-style names like ENTITY_WITHER_SPAWN.
            sound = Registry.SOUNDS.get(NamespacedKey.minecraft(id.replace('_', '.')));
        }
        if (sound == null) {
            throw new IllegalArgumentException("Unknown sound " + id + " (use ids like entity.wither.spawn)");
        }
        Location at;
        if (step.has("at")) {
            at = Args.location(plugin, step.get("at"), null);
        } else {
            at = recorderPlayer(step, recorder).getLocation();
        }
        at.getWorld().playSound(at, sound, (float) Args.num(step, "volume", 1.0D), (float) Args.num(step, "pitch", 1.0D));
        return "Played " + id;
    }

    // -------------------------------------------------------------- helpers

    private Actor actor(JsonObject step) {
        return plugin.actors().require(Args.reqStr(step, "name"));
    }

    private Player recorderPlayer(JsonObject step, String recorder) {
        String name = Args.str(step, "player", recorder);
        if (name == null) {
            throw new IllegalArgumentException("Which player? Give 'player' (the one recording with Flashback)");
        }
        Player p = Bukkit.getPlayerExact(name);
        if (p == null) {
            throw new IllegalArgumentException("Player " + name + " is not online");
        }
        return p;
    }

    private World world(JsonObject step, String recorder) {
        String w = Args.str(step, "world", null);
        if (w != null) {
            World world = Bukkit.getWorld(w);
            if (world == null) {
                throw new IllegalArgumentException("No world " + w);
            }
            return world;
        }
        if (recorder != null && Bukkit.getPlayerExact(recorder) != null) {
            return Bukkit.getPlayerExact(recorder).getWorld();
        }
        return Bukkit.getWorlds().get(0);
    }

    public static String fmt(Location l) {
        if (l == null) {
            return "?";
        }
        return String.format(Locale.ROOT, "%s %.1f %.1f %.1f", l.getWorld().getName(), l.getX(), l.getY(), l.getZ());
    }
}
