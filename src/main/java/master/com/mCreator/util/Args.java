package master.com.mCreator.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import master.com.mCreator.MCreator;
import master.com.mCreator.actor.Actor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/** Small helpers for reading JSON arguments from tools and scene steps. */
public final class Args {

    private Args() {
    }

    public static String str(JsonObject o, String key, String def) {
        JsonElement e = o == null ? null : o.get(key);
        return e == null || e.isJsonNull() ? def : e.getAsString();
    }

    public static String reqStr(JsonObject o, String key) {
        String v = str(o, key, null);
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException("Missing '" + key + "'");
        }
        return v;
    }

    public static double num(JsonObject o, String key, double def) {
        JsonElement e = o == null ? null : o.get(key);
        return e == null || e.isJsonNull() ? def : e.getAsDouble();
    }

    public static int integer(JsonObject o, String key, int def) {
        JsonElement e = o == null ? null : o.get(key);
        return e == null || e.isJsonNull() ? def : e.getAsInt();
    }

    public static boolean bool(JsonObject o, String key, boolean def) {
        JsonElement e = o == null ? null : o.get(key);
        return e == null || e.isJsonNull() ? def : e.getAsBoolean();
    }

    public static JsonObject obj(JsonObject o, String key) {
        JsonElement e = o == null ? null : o.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    public static List<String> strings(JsonObject o, String key) {
        List<String> out = new ArrayList<>();
        JsonElement e = o == null ? null : o.get(key);
        if (e == null || e.isJsonNull()) {
            return out;
        }
        if (e.isJsonArray()) {
            JsonArray a = e.getAsJsonArray();
            for (JsonElement x : a) {
                out.add(x.getAsString());
            }
        } else {
            out.add(e.getAsString());
        }
        return out;
    }

    /**
     * Reads a location. Accepted shapes:
     * <ul>
     *   <li>{@code {"x":1,"y":64,"z":2,"world":"world","yaw":90,"pitch":0}}</li>
     *   <li>{@code {"player":"Kalo","forward":5,"right":2,"up":0}} - relative to where a player looks</li>
     *   <li>{@code {"actor":"Steve","forward":3}} - relative to an actor</li>
     * </ul>
     * A bare string is treated as a player or actor name.
     */
    public static Location location(MCreator plugin, JsonElement e, Location fallback) {
        if (e == null || e.isJsonNull()) {
            if (fallback == null) {
                throw new IllegalArgumentException("Missing location");
            }
            return fallback.clone();
        }
        JsonObject o;
        if (e.isJsonPrimitive()) {
            o = new JsonObject();
            o.addProperty("player", e.getAsString());
        } else {
            o = e.getAsJsonObject();
        }

        Location base = null;
        String player = str(o, "player", null);
        String actor = str(o, "actor", null);
        if (player != null) {
            Actor a = plugin.actors().get(player);
            if (a != null && a.location() != null) {
                base = a.location();
            } else {
                Player p = Bukkit.getPlayerExact(player);
                if (p == null) {
                    throw new IllegalArgumentException("No online player or actor named " + player);
                }
                base = p.getLocation();
            }
        } else if (actor != null) {
            base = plugin.actors().require(actor).location();
        }

        if (base != null) {
            double forward = num(o, "forward", 0), right = num(o, "right", 0), up = num(o, "up", 0);
            Location flat = base.clone();
            flat.setPitch(0);
            Vector f = flat.getDirection().setY(0).normalize();
            Vector r = new Vector(-f.getZ(), 0, f.getX());
            Location result = base.clone().add(f.multiply(forward)).add(r.multiply(right)).add(0, up, 0);
            if (o.has("yaw")) {
                result.setYaw((float) num(o, "yaw", 0));
            } else if (bool(o, "face_back", true) && forward != 0) {
                // Face back towards the reference so spawned actors look at the camera/player.
                result.setYaw(base.getYaw() + 180.0F);
            }
            result.setPitch((float) num(o, "pitch", 0));
            return result;
        }

        if (!o.has("x") || !o.has("y") || !o.has("z")) {
            throw new IllegalArgumentException("Location needs x/y/z, or player/actor (+ forward/right/up)");
        }
        World world;
        String worldName = str(o, "world", null);
        if (worldName != null) {
            world = Bukkit.getWorld(worldName);
            if (world == null) {
                throw new IllegalArgumentException("No world named " + worldName);
            }
        } else if (fallback != null) {
            world = fallback.getWorld();
        } else {
            world = Bukkit.getWorlds().get(0);
        }
        return new Location(world, num(o, "x", 0), num(o, "y", 0), num(o, "z", 0),
                (float) num(o, "yaw", 0), (float) num(o, "pitch", 0));
    }
}
