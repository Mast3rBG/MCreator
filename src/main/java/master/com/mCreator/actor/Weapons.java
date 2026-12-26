package master.com.mCreator.actor;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.Locale;

/**
 * Plain-number combat stats for actors. Actors aren't real players, so vanilla
 * never works out their attack damage; these tables match vanilla 1.21 values.
 */
public final class Weapons {

    private Weapons() {
    }

    /** Base melee damage of the held item (vanilla 1.21 values). */
    public static double damage(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return 1.0D;
        }
        String n = item.getType().name();
        if (n.endsWith("_SWORD")) {
            return switch (tier(n)) {
                case "NETHERITE" -> 8.0D;
                case "DIAMOND" -> 7.0D;
                case "IRON" -> 6.0D;
                case "STONE", "COPPER" -> 5.0D;
                default -> 4.0D; // wood, gold
            };
        }
        if (n.endsWith("_AXE")) {
            return switch (tier(n)) {
                case "NETHERITE" -> 10.0D;
                case "DIAMOND", "IRON", "STONE", "COPPER" -> 9.0D;
                default -> 7.0D;
            };
        }
        if (item.getType() == Material.MACE) {
            return 6.0D;
        }
        if (item.getType() == Material.TRIDENT) {
            return 9.0D;
        }
        if (n.endsWith("_SPEAR")) {
            return 5.0D;
        }
        return 1.0D;
    }

    /** Ticks between full-strength attacks (vanilla attack speed). */
    public static int cooldownTicks(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return 5;
        }
        String n = item.getType().name();
        if (n.endsWith("_SWORD")) {
            return 13; // 1.6 attacks/s
        }
        if (n.endsWith("_AXE")) {
            return tier(n).equals("WOODEN") || tier(n).equals("STONE") ? 25 : 20;
        }
        if (item.getType() == Material.MACE) {
            return 34;
        }
        if (item.getType() == Material.TRIDENT) {
            return 18;
        }
        return 5;
    }

    private static String tier(String name) {
        int idx = name.indexOf('_');
        return idx < 0 ? name : name.substring(0, idx).toUpperCase(Locale.ROOT);
    }

    /** Armour points a piece gives (vanilla). */
    public static double armor(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return 0.0D;
        }
        String n = item.getType().name();
        String t = tier(n);
        if (n.endsWith("_HELMET")) {
            return switch (t) {
                case "NETHERITE", "DIAMOND" -> 3;
                case "IRON", "CHAINMAIL", "GOLDEN", "COPPER" -> 2;
                case "TURTLE" -> 2;
                default -> 1;
            };
        }
        if (n.endsWith("_CHESTPLATE")) {
            return switch (t) {
                case "NETHERITE", "DIAMOND" -> 8;
                case "IRON" -> 6;
                case "CHAINMAIL", "GOLDEN" -> 5;
                case "COPPER" -> 4;
                default -> 3;
            };
        }
        if (n.endsWith("_LEGGINGS")) {
            return switch (t) {
                case "NETHERITE", "DIAMOND" -> 6;
                case "IRON" -> 5;
                case "CHAINMAIL" -> 4;
                case "GOLDEN", "COPPER" -> 3;
                default -> 2;
            };
        }
        if (n.endsWith("_BOOTS")) {
            return switch (t) {
                case "NETHERITE", "DIAMOND" -> 3;
                case "IRON", "CHAINMAIL", "COPPER" -> 2;
                default -> 1;
            };
        }
        return 0.0D;
    }

    /** Armour toughness a piece gives (vanilla). */
    public static double toughness(ItemStack item) {
        if (item == null) {
            return 0.0D;
        }
        String n = item.getType().name();
        if (n.startsWith("NETHERITE_") && isArmor(n)) {
            return 3.0D;
        }
        if (n.startsWith("DIAMOND_") && isArmor(n)) {
            return 2.0D;
        }
        return 0.0D;
    }

    private static boolean isArmor(String n) {
        return n.endsWith("_HELMET") || n.endsWith("_CHESTPLATE")
                || n.endsWith("_LEGGINGS") || n.endsWith("_BOOTS");
    }

    /** Parses "diamond_sword" / "minecraft:diamond_sword" into an item, or null. */
    public static ItemStack parse(String id) {
        if (id == null || id.isBlank() || id.equalsIgnoreCase("none") || id.equalsIgnoreCase("air")) {
            return null;
        }
        Material m = Material.matchMaterial(id.trim());
        if (m == null || !m.isItem()) {
            throw new IllegalArgumentException("Unknown item: " + id);
        }
        return new ItemStack(m);
    }
}
