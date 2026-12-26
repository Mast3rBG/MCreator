package master.com.mCreator.npc;

import master.com.mCreator.MCreator;
import master.com.mCreator.nms.PacketBridge;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The visible half of an actor: a fake player that exists only as packets.
 *
 * <p>Taken from NPCLight and adapted for actors that move constantly. The
 * important change is {@link #moveTo(Location)}: relative-move packets are
 * encoded in 1/4096 of a block, so this class tracks the position the client
 * actually holds and sends deltas from that. No rounding drift builds up, no
 * matter how long an actor walks around.</p>
 */
public final class PacketNPC {

    private static final byte ALL_SKIN_LAYERS = 0x7F;

    private final MCreator plugin;
    private final int entityId;
    private final UUID uuid;
    private final String profileName;
    private final Set<UUID> viewers = new HashSet<>();
    private final Map<EquipmentSlot, ItemStack> equipment = new EnumMap<>(EquipmentSlot.class);

    /** Position as the clients have it (sum of the encoded deltas we sent). */
    private Location location;
    private float yaw;
    private float pitch;
    private boolean sneaking;
    private boolean dead;
    private Skin skin;
    private Object gameProfile;
    private BukkitTask tabRemovalTask;

    public PacketNPC(MCreator plugin, String profileName, Location location, Skin skin) {
        this.plugin = plugin;
        this.entityId = PacketBridge.nextEntityId();
        this.uuid = UUID.randomUUID();
        this.profileName = sanitize(profileName);
        this.location = location.clone();
        this.yaw = location.getYaw();
        this.pitch = location.getPitch();
        this.skin = skin == null ? Skin.NONE : skin;
        rebuildProfile();
    }

    public static String sanitize(String name) {
        String cleaned = name.replaceAll("[^A-Za-z0-9_]", "_");
        return cleaned.length() > 16 ? cleaned.substring(0, 16) : cleaned;
    }

    public int entityId() {
        return entityId;
    }

    public UUID uuid() {
        return uuid;
    }

    public String profileName() {
        return profileName;
    }

    public Location location() {
        Location l = location.clone();
        l.setYaw(yaw);
        l.setPitch(pitch);
        return l;
    }

    public boolean isVisibleTo(Player player) {
        return viewers.contains(player.getUniqueId());
    }

    public Skin skin() {
        return skin;
    }

    private void rebuildProfile() {
        this.gameProfile = PacketBridge.gameProfile(uuid, profileName, skin.value(), skin.signature());
    }

    // ------------------------------------------------------------- visibility

    public void show(Player viewer) {
        if (!viewers.add(viewer.getUniqueId())) {
            return;
        }
        Location spawnAt = location();
        PacketBridge.send(viewer, PacketBridge.playerInfoAdd(gameProfile, uuid));
        PacketBridge.send(viewer, PacketBridge.addPlayerEntity(entityId, uuid, spawnAt));
        PacketBridge.send(viewer, PacketBridge.skinLayers(entityId, ALL_SKIN_LAYERS));
        PacketBridge.send(viewer, PacketBridge.headRotation(entityId, yaw));
        if (sneaking) {
            PacketBridge.send(viewer, PacketBridge.sneaking(entityId, true));
        }
        if (dead) {
            PacketBridge.send(viewer, PacketBridge.health(entityId, 0.0F));
        }
        sendEquipment(viewer);
        scheduleTabRemoval();
    }

    public void hide(Player viewer) {
        if (!viewers.remove(viewer.getUniqueId())) {
            return;
        }
        PacketBridge.send(viewer,
                PacketBridge.removeEntities(entityId),
                PacketBridge.playerInfoRemove(uuid));
    }

    public void hideAll() {
        for (UUID id : Set.copyOf(viewers)) {
            Player viewer = Bukkit.getPlayer(id);
            if (viewer != null) {
                hide(viewer);
            }
        }
        viewers.clear();
        if (tabRemovalTask != null) {
            tabRemovalTask.cancel();
            tabRemovalTask = null;
        }
    }

    /** Despawns and respawns for every current viewer. */
    public void refresh() {
        Set<UUID> previous = Set.copyOf(viewers);
        hideAll();
        for (UUID id : previous) {
            Player viewer = Bukkit.getPlayer(id);
            if (viewer != null && viewer.isOnline()) {
                show(viewer);
            }
        }
    }

    /**
     * Actors stay in the tab list by default so they look like real players in
     * the clip. Set {@code actors.tab-list-remove-delay} to a tick count to
     * drop them out once the skin has loaded.
     */
    private void scheduleTabRemoval() {
        long delay = plugin.getConfig().getLong("actors.tab-list-remove-delay", -1);
        if (delay < 0 || tabRemovalTask != null) {
            return;
        }
        tabRemovalTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            tabRemovalTask = null;
            Object packet = PacketBridge.playerInfoRemove(uuid);
            forEachViewer(viewer -> PacketBridge.send(viewer, packet));
        }, delay);
    }

    // ----------------------------------------------------------------- updates

    public void setSkin(Skin skin) {
        this.skin = skin == null ? Skin.NONE : skin;
        rebuildProfile();
        refresh();
    }

    public void teleport(Location target) {
        this.location = target.clone();
        this.yaw = target.getYaw();
        this.pitch = target.getPitch();
        refresh();
    }

    /**
     * Moves and rotates in one packet. Called every tick while the actor is
     * alive; sends nothing when neither position nor rotation changed.
     */
    public void moveTo(Location target) {
        if (!target.getWorld().equals(location.getWorld())) {
            teleport(target);
            return;
        }
        double dx = target.getX() - location.getX();
        double dy = target.getY() - location.getY();
        double dz = target.getZ() - location.getZ();

        double limit = PacketBridge.MAX_RELATIVE_MOVE;
        if (Math.abs(dx) > limit || Math.abs(dy) > limit || Math.abs(dz) > limit) {
            teleport(target);
            return;
        }

        short ex = (short) Math.round(dx * 4096.0D);
        short ey = (short) Math.round(dy * 4096.0D);
        short ez = (short) Math.round(dz * 4096.0D);
        float newYaw = target.getYaw();
        float newPitch = target.getPitch();
        boolean rotated = Math.abs(newYaw - yaw) > 0.5F || Math.abs(newPitch - pitch) > 0.5F;

        if (ex == 0 && ey == 0 && ez == 0 && !rotated) {
            return;
        }

        // Advance by exactly what the client will apply, so error never accumulates.
        location.add(ex / 4096.0D, ey / 4096.0D, ez / 4096.0D);
        yaw = newYaw;
        pitch = newPitch;

        Object move = PacketBridge.relativeMove(entityId, ex / 4096.0D, ey / 4096.0D, ez / 4096.0D,
                yaw, pitch, true);
        Object head = PacketBridge.headRotation(entityId, yaw);
        forEachViewer(viewer -> PacketBridge.send(viewer, move, head));
    }

    public void playHurt() {
        Object hurt = PacketBridge.hurtAnimation(entityId, yaw);
        if (hurt != null) {
            forEachViewer(viewer -> PacketBridge.send(viewer, hurt));
        }
    }

    public void playSwing(boolean offHand) {
        Object swing = PacketBridge.swing(entityId, offHand);
        forEachViewer(viewer -> PacketBridge.send(viewer, swing));
    }

    public void setSneaking(boolean sneaking) {
        if (this.sneaking == sneaking) {
            return;
        }
        this.sneaking = sneaking;
        Object packet = PacketBridge.sneaking(entityId, sneaking);
        if (packet != null) {
            forEachViewer(viewer -> PacketBridge.send(viewer, packet));
        }
    }

    public boolean isSneaking() {
        return sneaking;
    }

    /** Client-side health 0: the player model tips over and turns red. */
    public void playDeath() {
        dead = true;
        sneaking = false;
        Object packet = PacketBridge.health(entityId, 0.0F);
        if (packet != null) {
            forEachViewer(viewer -> PacketBridge.send(viewer, packet));
        }
    }

    public void setEquipment(EquipmentSlot slot, ItemStack item) {
        if (item == null || item.getType().isAir()) {
            equipment.remove(slot);
        } else {
            equipment.put(slot, item.clone());
        }
        forEachViewer(this::sendEquipment);
    }

    public ItemStack equipment(EquipmentSlot slot) {
        return equipment.get(slot);
    }

    public Map<EquipmentSlot, ItemStack> equipment() {
        return Map.copyOf(equipment);
    }

    private void sendEquipment(Player viewer) {
        if (equipment.isEmpty()) {
            return;
        }
        try {
            PacketBridge.send(viewer, PacketBridge.equipment(entityId, equipment));
        } catch (Throwable t) {
            plugin.getLogger().fine("Could not send actor equipment: " + t.getMessage());
        }
    }

    private void forEachViewer(Consumer<Player> action) {
        for (UUID id : Set.copyOf(viewers)) {
            Player viewer = Bukkit.getPlayer(id);
            if (viewer != null && viewer.isOnline()) {
                action.accept(viewer);
            } else {
                viewers.remove(id);
            }
        }
    }

    public void destroy() {
        hideAll();
    }
}
