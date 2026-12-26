package master.com.mCreator.nms;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Everything in MCreator that has to speak to the client directly lives here.
 *
 * <p>Paper 1.20.5+ runs on Mojang mappings at runtime, so these lookups use the
 * plain Mojang names. The bridge initialises once; if anything is missing,
 * {@link #isAvailable()} returns false and {@link #failureReason()} explains
 * why, so the plugin can disable itself with a useful message instead of
 * spraying stack traces every tick.</p>
 */
public final class PacketBridge {

    private static boolean available;
    private static String failureReason = "not initialised";

    // Sending
    private static Method craftPlayerGetHandle;
    private static Field serverPlayerConnection;
    private static Method connectionSend;

    // Entity ids
    private static AtomicInteger entityCounter;
    private static final AtomicInteger FALLBACK_COUNTER = new AtomicInteger(Integer.MAX_VALUE / 2);

    // Profiles
    private static Constructor<?> gameProfileCtor;
    private static Method gameProfileGetProperties;
    private static Constructor<?> propertyCtor;
    private static Method propertyMapPut;
    private static Class<?> gameProfileClass;

    // Player info
    private static Class<?> infoUpdatePacketClass;
    private static Class<?> infoUpdateActionClass;
    private static Class<?> infoUpdateEntryClass;
    private static Constructor<?> infoUpdateEntryCtor;
    private static Field infoUpdateActionsField;
    private static Field infoUpdateEntriesField;
    private static Object gameTypeSurvival;
    private static Constructor<?> infoRemovePacketCtor;

    // Spawning
    private static Constructor<?> addEntityCtor;
    private static Object entityTypePlayer;
    private static Object vec3Zero;
    private static Constructor<?> removeEntitiesCtor;

    // Metadata
    private static Constructor<?> setEntityDataCtor;
    private static Constructor<?> dataValueCtor;
    private static Object byteSerializer;
    private static int skinLayersIndex = 17;
    private static Object floatSerializer;
    private static Object poseSerializer;
    private static int healthIndex = 9;
    private static int sharedFlagsIndex = 0;
    private static int poseIndex = 6;
    private static Object poseStanding;
    private static Object poseCrouching;
    private static boolean extendedMetadata;

    // Movement / animation
    private static Class<?> rotateHeadPacketClass;
    private static Field rotateHeadIdField;
    private static Field rotateHeadYawField;
    private static Constructor<?> moveEntityRotCtor;
    private static Constructor<?> moveEntityPosRotCtor;
    private static Constructor<?> hurtAnimationCtor;
    private static Class<?> animatePacketClass;
    private static Field animateIdField;
    private static Field animateActionField;

    // Equipment
    private static Constructor<?> setEquipmentCtor;
    private static Constructor<?> pairCtor;
    private static Class<?> nmsEquipmentSlotClass;
    private static Method craftItemAsNmsCopy;

    private PacketBridge() {
    }

    // ------------------------------------------------------------------ set-up

    public static synchronized void init() {
        if (available) {
            return;
        }
        try {
            initSending();
            initProfiles();
            initPlayerInfo();
            initSpawning();
            initMetadata();
            initMovement();
            initEquipment();
            available = true;
            failureReason = null;
        } catch (Throwable t) {
            available = false;
            failureReason = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    public static boolean isAvailable() {
        return available;
    }

    public static String failureReason() {
        return failureReason;
    }

    private static void initSending() throws Exception {
        Class<?> craftPlayer = craftClass("entity.CraftPlayer");
        craftPlayerGetHandle = craftPlayer.getMethod("getHandle");
        Class<?> serverPlayer = Reflect.clazz("net.minecraft.server.level.ServerPlayer");
        Class<?> listener = Reflect.clazz("net.minecraft.server.network.ServerGamePacketListenerImpl");
        serverPlayerConnection = Reflect.fieldByNameOrType(serverPlayer, "connection", listener);

        Class<?> packet = Reflect.clazz("net.minecraft.network.protocol.Packet");
        connectionSend = Reflect.method(listener, "send", packet);

        Class<?> nmsEntity = Reflect.clazz("net.minecraft.world.entity.Entity");
        entityCounter = (AtomicInteger) Reflect.staticField(nmsEntity, "ENTITY_COUNTER", AtomicInteger.class);
    }

    private static void initProfiles() throws Exception {
        gameProfileClass = Reflect.clazz("com.mojang.authlib.GameProfile");
        gameProfileCtor = Reflect.ctor(gameProfileClass, UUID.class, String.class);
        gameProfileGetProperties = gameProfileClass.getMethod("getProperties");
        Class<?> property = Reflect.clazz("com.mojang.authlib.properties.Property");
        propertyCtor = Reflect.ctor(property, String.class, String.class, String.class);
        propertyMapPut = Reflect.methodByCount(
                Reflect.clazz("com.mojang.authlib.properties.PropertyMap"), "put", 2);
    }

    private static void initPlayerInfo() throws Exception {
        infoUpdatePacketClass = Reflect.clazz(
                "net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket");
        infoUpdateActionClass = Reflect.nested(infoUpdatePacketClass, "Action");
        infoUpdateEntryClass = Reflect.nested(infoUpdatePacketClass, "Entry");
        infoUpdateEntryCtor = Reflect.widestCtor(infoUpdateEntryClass);
        infoUpdateActionsField = Reflect.fieldByNameOrType(infoUpdatePacketClass, "actions", EnumSet.class);
        infoUpdateEntriesField = Reflect.fieldByNameOrType(infoUpdatePacketClass, "entries", List.class);
        gameTypeSurvival = Reflect.enumValue(
                Reflect.clazz("net.minecraft.world.level.GameType"), "SURVIVAL");
        infoRemovePacketCtor = Reflect.ctor(
                Reflect.clazz("net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket"),
                List.class);
    }

    private static void initSpawning() throws Exception {
        Class<?> addEntity = Reflect.clazz(
                "net.minecraft.network.protocol.game.ClientboundAddEntityPacket");
        addEntityCtor = Reflect.ctorByCount(addEntity, 11);
        Class<?> entityType = Reflect.clazz("net.minecraft.world.entity.EntityType");
        entityTypePlayer = Reflect.staticField(entityType, "PLAYER", entityType);
        Class<?> vec3 = Reflect.clazz("net.minecraft.world.phys.Vec3");
        vec3Zero = Reflect.staticField(vec3, "ZERO", vec3);
        removeEntitiesCtor = Reflect.ctor(
                Reflect.clazz("net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket"),
                int[].class);
    }

    private static void initMetadata() throws Exception {
        setEntityDataCtor = Reflect.ctor(
                Reflect.clazz("net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket"),
                int.class, List.class);

        Class<?> synched = Reflect.clazz("net.minecraft.network.syncher.SynchedEntityData");
        Class<?> dataValue = Reflect.nested(synched, "DataValue");
        dataValueCtor = Reflect.widestCtor(dataValue);

        Class<?> serializers = Reflect.clazz("net.minecraft.network.syncher.EntityDataSerializers");
        Class<?> serializer = Reflect.clazz("net.minecraft.network.syncher.EntityDataSerializer");
        byteSerializer = Reflect.staticField(serializers, "BYTE", serializer);

        // Resolve the skin-layers metadata index instead of hard-coding it.
        try {
            Class<?> playerClass = Reflect.clazz("net.minecraft.world.entity.player.Player");
            Class<?> accessorClass = Reflect.clazz("net.minecraft.network.syncher.EntityDataAccessor");
            Object accessor = Reflect.staticField(
                    playerClass, "DATA_PLAYER_MODE_CUSTOMISATION", accessorClass);
            skinLayersIndex = (int) Reflect.invoke(Reflect.methodByCount(accessorClass, "id", 0), accessor);
        } catch (Throwable ignored) {
            skinLayersIndex = 17; // stable across 1.19 - 1.21
        }

        // Health (death animation), shared flags and pose (crouching). Optional:
        // if any of this fails the actors still work, they just can't crouch or
        // play the fall-over animation.
        try {
            floatSerializer = Reflect.staticField(serializers, "FLOAT", serializer);
            poseSerializer = Reflect.staticField(serializers, "POSE", serializer);
            Class<?> accessorClass = Reflect.clazz("net.minecraft.network.syncher.EntityDataAccessor");
            Method id = Reflect.methodByCount(accessorClass, "id", 0);
            Class<?> living = Reflect.clazz("net.minecraft.world.entity.LivingEntity");
            Class<?> entity = Reflect.clazz("net.minecraft.world.entity.Entity");
            healthIndex = accessorIdOr(id, living, "DATA_HEALTH_ID", accessorClass, 9);
            sharedFlagsIndex = accessorIdOr(id, entity, "DATA_SHARED_FLAGS_ID", accessorClass, 0);
            poseIndex = accessorIdOr(id, entity, "DATA_POSE", accessorClass, 6);
            Class<?> pose = Reflect.clazz("net.minecraft.world.entity.Pose");
            poseStanding = Reflect.enumValue(pose, "STANDING");
            poseCrouching = Reflect.enumValue(pose, "CROUCHING");
            extendedMetadata = true;
        } catch (Throwable ignored) {
            extendedMetadata = false;
        }
    }

    private static int accessorIdOr(Method id, Class<?> owner, String name, Class<?> accessorClass, int fallback) {
        try {
            return (int) Reflect.invoke(id, Reflect.staticField(owner, name, null));
        } catch (Throwable t) {
            return fallback;
        }
    }

    /** True when health, pose and shared-flag metadata can be sent. */
    public static boolean hasExtendedMetadata() {
        return extendedMetadata;
    }

    private static void initMovement() throws Exception {
        rotateHeadPacketClass = Reflect.clazz(
                "net.minecraft.network.protocol.game.ClientboundRotateHeadPacket");
        Class<?> moveEntity = Reflect.clazz(
                "net.minecraft.network.protocol.game.ClientboundMoveEntityPacket");
        moveEntityRotCtor = Reflect.ctorByCount(Reflect.nested(moveEntity, "Rot"), 4);
        moveEntityPosRotCtor = Reflect.ctorByCount(Reflect.nested(moveEntity, "PosRot"), 7);
        hurtAnimationCtor = null;
        Class<?> hurt = Reflect.classOrNull(
                "net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket");
        if (hurt != null) {
            try {
                hurtAnimationCtor = Reflect.ctor(hurt, int.class, float.class);
            } catch (Throwable ignored) {
                hurtAnimationCtor = null;
            }
        }
        animatePacketClass = Reflect.clazz(
                "net.minecraft.network.protocol.game.ClientboundAnimatePacket");

        // Resolved once: these are written on every rotation and every hit.
        rotateHeadIdField = Reflect.fieldByNameOrType(rotateHeadPacketClass, "entityId", int.class);
        rotateHeadYawField = Reflect.fieldByNameOrType(rotateHeadPacketClass, "yHeadRot", byte.class);
        animateIdField = Reflect.fieldByNameOrType(animatePacketClass, "id", int.class);
        animateActionField = Reflect.fieldByNameOrType(animatePacketClass, "action", int.class);
    }

    private static void initEquipment() throws Exception {
        setEquipmentCtor = Reflect.ctor(
                Reflect.clazz("net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket"),
                int.class, List.class);
        pairCtor = Reflect.ctorByCount(Reflect.clazz("com.mojang.datafixers.util.Pair"), 2);
        nmsEquipmentSlotClass = Reflect.clazz("net.minecraft.world.entity.EquipmentSlot");
        craftItemAsNmsCopy = Reflect.method(
                craftClass("inventory.CraftItemStack"), "asNMSCopy", ItemStack.class);
    }

    /** Resolves a CraftBukkit class with or without the legacy version package. */
    private static Class<?> craftClass(String suffix) {
        String pkg = org.bukkit.Bukkit.getServer().getClass().getPackage().getName();
        return Reflect.clazz("org.bukkit.craftbukkit." + suffix, pkg + "." + suffix);
    }

    // ----------------------------------------------------------------- sending

    public static void send(Player viewer, Object packet) {
        if (packet == null || !viewer.isOnline()) {
            return;
        }
        Object handle = Reflect.invoke(craftPlayerGetHandle, viewer);
        Object connection = Reflect.get(serverPlayerConnection, handle);
        Reflect.invoke(connectionSend, connection, packet);
    }

    public static void send(Player viewer, Object... packets) {
        for (Object packet : packets) {
            send(viewer, packet);
        }
    }

    public static int nextEntityId() {
        return entityCounter != null ? entityCounter.incrementAndGet() : FALLBACK_COUNTER.incrementAndGet();
    }

    // ---------------------------------------------------------------- profiles

    /** Builds a GameProfile carrying the given (optionally signed) skin texture. */
    public static Object gameProfile(UUID uuid, String name, String texture, String signature) {
        Object profile = Reflect.construct(gameProfileCtor, uuid, name);
        if (texture != null && !texture.isEmpty()) {
            Object property = Reflect.construct(propertyCtor, "textures", texture, signature);
            Object properties = Reflect.invoke(gameProfileGetProperties, profile);
            Reflect.invoke(propertyMapPut, properties, "textures", property);
        }
        return profile;
    }

    // ------------------------------------------------------------- tab entries

    public static Object playerInfoAdd(Object gameProfile, UUID uuid) {
        Object entry = buildInfoEntry(gameProfile, uuid);
        EnumSet<?> actions = actionSet("ADD_PLAYER", "UPDATE_LISTED", "UPDATE_GAME_MODE");
        Object packet = Reflect.allocate(infoUpdatePacketClass);
        Reflect.writeField(packet, infoUpdateActionsField, actions);
        Reflect.writeField(packet, infoUpdateEntriesField, List.of(entry));
        return packet;
    }

    public static Object playerInfoRemove(UUID uuid) {
        return Reflect.construct(infoRemovePacketCtor, List.of(uuid));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static EnumSet<?> actionSet(String... names) {
        EnumSet set = EnumSet.noneOf((Class) infoUpdateActionClass);
        for (String name : names) {
            try {
                set.add((Enum) Reflect.enumValue(infoUpdateActionClass, name));
            } catch (IllegalStateException ignored) {
                // action removed in this version; skip it
            }
        }
        return set;
    }

    /**
     * Builds a player-info Entry by matching each record component to a value by
     * type, so component reordering between versions does not matter.
     */
    private static Object buildInfoEntry(Object gameProfile, UUID uuid) {
        Class<?>[] params = infoUpdateEntryCtor.getParameterTypes();
        Type[] generics = infoUpdateEntryCtor.getGenericParameterTypes();
        Object[] args = new Object[params.length];

        for (int i = 0; i < params.length; i++) {
            Class<?> p = params[i];
            if (p == UUID.class) {
                args[i] = uuid;
            } else if (p.isAssignableFrom(gameProfileClass)) {
                args[i] = gameProfile;
            } else if (p == boolean.class) {
                args[i] = Boolean.TRUE;           // listed / showHat
            } else if (p == int.class) {
                args[i] = 0;                      // latency / listOrder
            } else if (p.isEnum() && p.getName().endsWith("GameType")) {
                args[i] = gameTypeSurvival;
            } else if (p == Optional.class) {
                args[i] = wrapsGameProfile(generics[i]) ? Optional.of(gameProfile) : Optional.empty();
            } else {
                args[i] = null;                   // display name, chat session
            }
        }
        return Reflect.construct(infoUpdateEntryCtor, args);
    }

    private static boolean wrapsGameProfile(Type generic) {
        if (generic instanceof ParameterizedType pt && pt.getActualTypeArguments().length == 1) {
            Type arg = pt.getActualTypeArguments()[0];
            return arg instanceof Class<?> c && c.isAssignableFrom(gameProfileClass);
        }
        return false;
    }

    // ------------------------------------------------------------ spawn/remove

    public static Object addPlayerEntity(int entityId, UUID uuid, Location loc) {
        return Reflect.construct(addEntityCtor,
                entityId,
                uuid,
                loc.getX(), loc.getY(), loc.getZ(),
                loc.getPitch(), loc.getYaw(),
                entityTypePlayer,
                0,
                vec3Zero,
                (double) loc.getYaw());
    }

    public static Object removeEntities(int... entityIds) {
        return Reflect.construct(removeEntitiesCtor, (Object) entityIds);
    }

    // ---------------------------------------------------------------- metadata

    /**
     * Sends the skin-layer bitmask so cape, jacket, sleeves and trousers render.
     * {@code 0x7F} enables every layer.
     */
    public static Object skinLayers(int entityId, byte mask) {
        Object dataValue = Reflect.construct(dataValueCtor, skinLayersIndex, byteSerializer, mask);
        return Reflect.construct(setEntityDataCtor, entityId, List.of(dataValue));
    }

    /** Sets the client-side health. 0 makes the client play the death fall-over. */
    public static Object health(int entityId, float health) {
        if (!extendedMetadata) {
            return null;
        }
        Object value = Reflect.construct(dataValueCtor, healthIndex, floatSerializer, health);
        return Reflect.construct(setEntityDataCtor, entityId, List.of(value));
    }

    /** Crouch on/off: shared-flag bit 0x02 plus the CROUCHING pose. */
    public static Object sneaking(int entityId, boolean sneaking) {
        if (!extendedMetadata) {
            return null;
        }
        byte flags = (byte) (sneaking ? 0x02 : 0x00);
        Object flagValue = Reflect.construct(dataValueCtor, sharedFlagsIndex, byteSerializer, flags);
        Object poseValue = Reflect.construct(dataValueCtor, poseIndex, poseSerializer,
                sneaking ? poseCrouching : poseStanding);
        return Reflect.construct(setEntityDataCtor, entityId, List.of(flagValue, poseValue));
    }

    // -------------------------------------------------------- movement/anim

    public static Object headRotation(int entityId, float yaw) {
        byte packedYaw = packAngle(yaw);
        // No public constructor exists that takes a raw id, so allocate and fill.
        Object packet = Reflect.allocate(rotateHeadPacketClass);
        Reflect.writeField(packet, rotateHeadIdField, entityId);
        Reflect.writeField(packet, rotateHeadYawField, packedYaw);
        return packet;
    }

    /** Largest distance a single relative-move packet can express, in blocks. */
    public static final double MAX_RELATIVE_MOVE = 7.5D;

    /**
     * Relative move plus rotation. Deltas are encoded in 1/4096 of a block, so
     * each axis must stay within {@link #MAX_RELATIVE_MOVE}.
     */
    public static Object relativeMove(int entityId, double dx, double dy, double dz,
                                      float yaw, float pitch, boolean onGround) {
        return Reflect.construct(moveEntityPosRotCtor,
                entityId,
                encodeDelta(dx), encodeDelta(dy), encodeDelta(dz),
                packAngle(yaw), packAngle(pitch),
                onGround);
    }

    private static short encodeDelta(double delta) {
        return (short) Math.round(delta * 4096.0D);
    }

    public static Object bodyRotation(int entityId, float yaw, float pitch, boolean onGround) {
        return Reflect.construct(moveEntityRotCtor, entityId, packAngle(yaw), packAngle(pitch), onGround);
    }

    /** The red damage tint plus the client-side recoil. */
    public static Object hurtAnimation(int entityId, float yaw) {
        if (hurtAnimationCtor == null) {
            return null;
        }
        return Reflect.construct(hurtAnimationCtor, entityId, yaw);
    }

    /** Arm swing. 0 = main hand, 3 = off hand. */
    public static Object swing(int entityId, boolean offHand) {
        Object packet = Reflect.allocate(animatePacketClass);
        Reflect.writeField(packet, animateIdField, entityId);
        Reflect.writeField(packet, animateActionField, offHand ? 3 : 0);
        return packet;
    }

    private static byte packAngle(float degrees) {
        return (byte) (degrees * 256.0F / 360.0F);
    }

    // --------------------------------------------------------------- equipment

    /** Builds one equipment packet for every slot supplied. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Object equipment(int entityId, Map<org.bukkit.inventory.EquipmentSlot, ItemStack> items) {
        List pairs = new ArrayList();
        for (Map.Entry<org.bukkit.inventory.EquipmentSlot, ItemStack> e : items.entrySet()) {
            Object slot = toNmsSlot(e.getKey());
            if (slot == null) {
                continue;
            }
            Object nmsItem = Reflect.invoke(craftItemAsNmsCopy, null, e.getValue());
            pairs.add(Reflect.construct(pairCtor, slot, nmsItem));
        }
        if (pairs.isEmpty()) {
            return null;
        }
        return Reflect.construct(setEquipmentCtor, entityId, Collections.unmodifiableList(pairs));
    }

    private static Object toNmsSlot(org.bukkit.inventory.EquipmentSlot slot) {
        String name = switch (slot) {
            case HAND -> "MAINHAND";
            case OFF_HAND -> "OFFHAND";
            case FEET -> "FEET";
            case LEGS -> "LEGS";
            case CHEST -> "CHEST";
            case HEAD -> "HEAD";
            default -> null;
        };
        if (name == null) {
            return null;
        }
        try {
            return Reflect.enumValue(nmsEquipmentSlotClass, name);
        } catch (IllegalStateException e) {
            return null;
        }
    }
}
