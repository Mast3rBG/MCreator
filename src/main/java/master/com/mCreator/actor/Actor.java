package master.com.mCreator.actor;

import com.destroystokyo.paper.entity.Pathfinder;
import master.com.mCreator.MCreator;
import master.com.mCreator.npc.PacketNPC;
import master.com.mCreator.npc.Skin;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * One fake player that can walk, sprint, jump, fight, crouch and talk.
 *
 * <p>An actor is two things glued together, the same trick NPCLight uses:</p>
 * <ul>
 *   <li><b>Body</b> - an invisible, silent, unaware zombie. Vanilla gives it
 *   gravity, collisions, step-up, fall damage, armour maths and knockback for
 *   free. We steer it by setting its velocity every tick.</li>
 *   <li><b>Visual</b> - a {@link PacketNPC} fake player with a real skin that
 *   copies the body's position and our chosen head rotation every tick.</li>
 * </ul>
 *
 * <p>Everything here runs on the main thread, once per tick, from
 * {@link ActorManager}.</p>
 */
public final class Actor {

    // Vanilla player movement, in blocks per tick.
    private static final double WALK_SPEED = 0.2159D;
    private static final double SPRINT_SPEED = 0.2806D;
    private static final double SNEAK_SPEED = 0.0648D;
    private static final double JUMP_VELOCITY = 0.42D;
    private static final double REACH = 3.0D;

    public enum Goal { IDLE, MOVE, FOLLOW, FIGHT, FLEE, EMOTE }

    private final MCreator plugin;
    private final ActorManager manager;
    private final String name;
    private final String skinName;

    private Zombie body;
    private PacketNPC npc;

    // ------------------------------------------------------------ goal state
    private Goal goal = Goal.IDLE;
    private Location destination;
    private String targetName;
    private boolean sprint;
    private double followDistance = 3.0D;
    private double skill = 0.7D;
    private String onWin;
    private String lookTargetName;
    private Location lookLocation;

    private final List<Location> path = new ArrayList<>();
    private int pathIndex;
    private int repathTimer;
    private int stuckTicks;
    private Location lastPos;

    // ---------------------------------------------------------- combat state
    private int stunTicks;
    private int attackCooldown;
    private int strafeDir = 1;
    private int strafeTimer;
    private int sprintResetTicks;
    private int kills;
    private String lastAttacker;

    // ----------------------------------------------------------- animation
    private float yaw;
    private float pitch;
    private String emote;
    private int emoteTicks;
    private boolean wantSneak;
    private boolean dead;
    private int deathTicks;
    private boolean removed;

    Actor(MCreator plugin, ActorManager manager, String name, String skinName) {
        this.plugin = plugin;
        this.manager = manager;
        this.name = PacketNPC.sanitize(name);
        this.skinName = skinName == null || skinName.isBlank() ? name : skinName;
    }

    // ================================================================ lifecycle

    void spawn(Location at) {
        World world = at.getWorld();
        this.yaw = at.getYaw();
        this.pitch = at.getPitch();
        body = world.spawn(at, Zombie.class, z -> {
            z.setAdult();
            z.setAware(false);          // no vanilla AI, physics stay on
            z.setSilent(true);
            z.setInvisible(true);
            z.setCollidable(false);
            // Clients only learn about the body when updateVisibility() says so:
            // spectators (the camera) never get it, so it can't show up in replays.
            z.setVisibleByDefault(false);
            z.setPersistent(false);     // never saved: no leftover zombies after a restart
            z.setRemoveWhenFarAway(false);
            z.setCanPickupItems(false);
            z.setShouldBurnInDay(false);
            try {
                z.setConversionTime(-1);
            } catch (Throwable ignored) {
                // not available on every build
            }
            z.setLootTable(null);
            z.customName(Component.text(name)); // death messages read "slain by <name>"
            z.setCustomNameVisible(false);
            if (z.getEquipment() != null) {
                z.getEquipment().clear();
            }
            z.getPersistentDataContainer().set(MCreator.BODY_KEY, PersistentDataType.STRING, name);
            setAttr(z, Attribute.MAX_HEALTH, 20.0D);
            setAttr(z, Attribute.KNOCKBACK_RESISTANCE, 0.0D);
            setAttr(z, Attribute.ARMOR, 0.0D);
            setAttr(z, Attribute.ARMOR_TOUGHNESS, 0.0D);
            setAttr(z, Attribute.SPAWN_REINFORCEMENTS, 0.0D);
            z.setHealth(20.0D);
        });

        Skin cached = plugin.skins().cached(skinName);
        npc = new PacketNPC(plugin, name, at, cached);
        plugin.skins().resolve(skinName, skin -> {
            if (npc != null && skin != null && !skin.isEmpty()
                    && !skin.value().equals(npc.skin().value())) {
                npc.setSkin(skin);
            }
        });
        updateVisibility();
        lastPos = at.clone();
    }

    /** Removes everything immediately, no death animation. */
    public void remove() {
        removed = true;
        if (npc != null) {
            npc.destroy();
            npc = null;
        }
        if (body != null) {
            body.remove();
            body = null;
        }
    }

    public boolean isRemoved() {
        return removed;
    }

    // ================================================================ accessors

    public String name() {
        return name;
    }

    public String skinName() {
        return skinName;
    }

    public Zombie body() {
        return body;
    }

    public PacketNPC npc() {
        return npc;
    }

    public boolean isDead() {
        return dead;
    }

    public boolean isAlive() {
        return !dead && !removed && body != null && body.isValid();
    }

    public Goal goal() {
        return goal;
    }

    public String targetName() {
        return targetName;
    }

    public int kills() {
        return kills;
    }

    public double health() {
        return body == null ? 0.0D : body.getHealth();
    }

    public Location location() {
        if (body != null && body.isValid()) {
            Location l = body.getLocation();
            l.setYaw(yaw);
            l.setPitch(pitch);
            return l;
        }
        return npc != null ? npc.location() : null;
    }

    public Location eyeLocation() {
        Location l = location();
        return l == null ? null : l.add(0, 1.62D, 0);
    }

    // ================================================================= commands

    public void walkTo(Location target, boolean sprinting) {
        clearGoal();
        goal = Goal.MOVE;
        destination = target.clone();
        sprint = sprinting;
        computePath(destination);
    }

    public void follow(String target, double distance, boolean sprinting) {
        clearGoal();
        goal = Goal.FOLLOW;
        targetName = target;
        followDistance = Math.max(1.0D, distance);
        sprint = sprinting;
    }

    public void fight(String target, double skillLevel, String winEmote) {
        clearGoal();
        goal = Goal.FIGHT;
        targetName = target;
        skill = Math.max(0.0D, Math.min(1.0D, skillLevel));
        onWin = winEmote;
        sprint = true;
        attackCooldown = 10;
    }

    public void flee(String target) {
        clearGoal();
        goal = Goal.FLEE;
        targetName = target;
        sprint = true;
    }

    public void emote(String type, int ticks) {
        clearGoal();
        goal = Goal.EMOTE;
        emote = type.toLowerCase(Locale.ROOT);
        emoteTicks = Math.max(1, ticks);
    }

    public void stop() {
        clearGoal();
        if (body != null && body.isValid()) {
            Vector v = body.getVelocity();
            body.setVelocity(new Vector(0, v.getY(), 0));
        }
    }

    private void clearGoal() {
        goal = Goal.IDLE;
        destination = null;
        targetName = null;
        emote = null;
        sprint = false;
        path.clear();
        pathIndex = 0;
        if (npc != null && !wantSneak) {
            npc.setSneaking(false);
        }
    }

    public void lookAt(String targetOrNull, Location locationOrNull) {
        this.lookTargetName = targetOrNull;
        this.lookLocation = locationOrNull == null ? null : locationOrNull.clone();
    }

    public void jump() {
        if (body != null && body.isValid() && body.isOnGround()) {
            Vector v = body.getVelocity();
            body.setVelocity(new Vector(v.getX(), JUMP_VELOCITY, v.getZ()));
        }
    }

    public void setSneaking(boolean sneaking) {
        this.wantSneak = sneaking;
        if (npc != null) {
            npc.setSneaking(sneaking);
        }
    }

    public void swing() {
        if (npc != null) {
            npc.playSwing(false);
        }
    }

    public void say(String message) {
        String format = plugin.getConfig().getString("actors.chat-format", "<{name}> {message}");
        Bukkit.broadcast(Component.text(format.replace("{name}", name).replace("{message}", message)));
    }

    public void teleport(Location to) {
        if (body != null && body.isValid()) {
            body.teleport(to);
            body.setVelocity(new Vector());
        }
        yaw = to.getYaw();
        pitch = to.getPitch();
        if (npc != null) {
            npc.teleport(to);
        }
        path.clear();
    }

    public void heal() {
        if (body != null && body.isValid()) {
            AttributeInstance max = body.getAttribute(Attribute.MAX_HEALTH);
            body.setHealth(max == null ? 20.0D : max.getValue());
        }
    }

    public void setMaxHealth(double max) {
        if (body != null && body.isValid()) {
            setAttr(body, Attribute.MAX_HEALTH, max);
            body.setHealth(max);
        }
    }

    public void equip(EquipmentSlot slot, ItemStack item) {
        if (npc == null) {
            return;
        }
        npc.setEquipment(slot, item);
        recalcArmor();
    }

    public ItemStack mainHand() {
        return npc == null ? null : npc.equipment(EquipmentSlot.HAND);
    }

    private void recalcArmor() {
        if (body == null || npc == null) {
            return;
        }
        double armor = 0, toughness = 0;
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack piece = npc.equipment(slot);
            armor += Weapons.armor(piece);
            toughness += Weapons.toughness(piece);
        }
        setAttr(body, Attribute.ARMOR, armor);
        setAttr(body, Attribute.ARMOR_TOUGHNESS, toughness);
    }

    private static void setAttr(LivingEntity e, Attribute attribute, double value) {
        AttributeInstance inst = e.getAttribute(attribute);
        if (inst != null) {
            inst.setBaseValue(value);
        }
    }

    // ==================================================================== tick

    void tick(long tick) {
        if (removed) {
            return;
        }
        if (dead) {
            tickDeath();
            return;
        }
        if (body == null || !body.isValid()) {
            // Chunk unloaded or something killed the body outright.
            manager.log(name + " vanished (its chunk unloaded or the body was removed)");
            remove();
            return;
        }

        if (stunTicks > 0) {
            stunTicks--;
        }
        if (attackCooldown > 0) {
            attackCooldown--;
        }
        if (sprintResetTicks > 0) {
            sprintResetTicks--;
        }

        Vector move = switch (goal) {
            case MOVE -> tickMove();
            case FOLLOW -> tickFollow();
            case FIGHT -> tickFight();
            case FLEE -> tickFlee();
            case EMOTE -> tickEmote();
            case IDLE -> tickIdle();
        };

        applyMovement(move);
        body.setRotation(yaw, pitch);

        if (npc != null) {
            Location here = body.getLocation();
            here.setYaw(yaw);
            here.setPitch(pitch);
            npc.moveTo(here);
        }
        if (tick % 10 == 0) {
            updateVisibility();
        }
    }

    // --------------------------------------------------------------- goals

    private Vector tickIdle() {
        Location look = resolveLookTarget();
        if (look != null) {
            faceTowards(look, 20.0F);
        }
        return null;
    }

    private Vector tickMove() {
        Location here = body.getLocation();
        if (horizontalDistance(here, destination) < 0.6D) {
            manager.log(name + " arrived");
            manager.fire(new ActorEvent(ActorEvent.Type.ARRIVED, name, null));
            goal = Goal.IDLE;
            destination = null;
            return null;
        }
        if (--repathTimer <= 0 || stuckTicks > 15) {
            computePath(destination);
            stuckTicks = 0;
        }
        Location next = nextWaypoint(destination);
        faceTowards(next.clone().add(0, 1.62D, 0), 30.0F);
        return directionTo(here, next);
    }

    private Vector tickFollow() {
        Entity target = manager.resolveEntity(targetName);
        if (target == null) {
            return null;
        }
        Location here = body.getLocation();
        Location there = target.getLocation();
        faceTowards(eyeOf(target), 30.0F);
        double d = horizontalDistance(here, there);
        if (d <= followDistance) {
            path.clear();
            return null;
        }
        return chase(here, there, d);
    }

    private Vector tickFlee() {
        Entity target = manager.resolveEntity(targetName);
        if (target == null) {
            return null;
        }
        Location here = body.getLocation();
        Vector away = here.toVector().subtract(target.getLocation().toVector()).setY(0);
        if (away.lengthSquared() < 1.0E-4D) {
            away = new Vector(1, 0, 0);
        }
        away.normalize();
        Location ahead = here.clone().add(away);
        faceTowards(ahead.add(0, 1.62D, 0), 35.0F);
        return away;
    }

    /**
     * The PvP brain. Rough model of a decent player: sprint in, strafe in
     * range, hit on cooldown, jump for crits, back off a little after a hit.
     * {@code skill} (0-1) scales aim speed, miss chance and crit-jumping.
     */
    private Vector tickFight() {
        Entity target = manager.resolveEntity(targetName);
        Actor targetActor = manager.byBody(target);
        if (target == null || (target instanceof LivingEntity le && le.isDead())
                || (targetActor != null && targetActor.isDead())) {
            String winner = onWin;
            manager.log(name + " finished fighting " + targetName);
            clearGoal();
            if (winner != null && !winner.isBlank() && !winner.equalsIgnoreCase("none")) {
                emote(winner, 60);
            }
            return null;
        }

        Location here = body.getLocation();
        Location there = target.getLocation();
        double d = horizontalDistance(here, there);

        // Aim: skilled actors snap faster and with less wobble.
        float turnSpeed = (float) (18.0D + skill * 42.0D);
        Location aim = eyeOf(target).add(randomJitter(1.0D - skill));
        faceTowards(aim, turnSpeed);

        // Attack when the weapon is ready.
        if (d <= REACH + 0.3D && attackCooldown <= 0 && stunTicks <= 0) {
            boolean falling = !body.isOnGround() && body.getVelocity().getY() < -0.08D;
            boolean wantsCrit = skill > 0.5D && !body.isOnGround() && body.getVelocity().getY() > 0;
            if (!wantsCrit || falling) {
                attack(target, targetActor, falling);
            }
        }

        // Crit jumps.
        if (body.isOnGround() && d < 3.6D && attackCooldown <= 6
                && ThreadLocalRandom.current().nextDouble() < 0.12D * skill) {
            jump();
        }

        if (d > 2.6D) {
            sprint = sprintResetTicks <= 0;
            Vector toward = chase(here, there, d);
            if (toward != null && d < 5.0D) {
                toward.add(strafeVector(here, there).multiply(0.35D));
            }
            return toward;
        }

        // In range: strafe, drift back if hugging.
        sprint = false;
        if (--strafeTimer <= 0) {
            strafeTimer = 8 + ThreadLocalRandom.current().nextInt(22);
            if (ThreadLocalRandom.current().nextDouble() < 0.6D) {
                strafeDir = -strafeDir;
            }
        }
        Vector strafe = strafeVector(here, there);
        Vector toward = there.toVector().subtract(here.toVector()).setY(0);
        if (toward.lengthSquared() > 1.0E-4D) {
            toward.normalize();
        }
        if (d < 1.6D) {
            strafe.add(toward.multiply(-0.6D));
        } else if (d > 2.3D) {
            strafe.add(toward.multiply(0.5D));
        }
        return strafe;
    }

    private Vector strafeVector(Location here, Location there) {
        Vector toward = there.toVector().subtract(here.toVector()).setY(0);
        if (toward.lengthSquared() < 1.0E-4D) {
            return new Vector();
        }
        toward.normalize();
        return new Vector(-toward.getZ(), 0, toward.getX()).multiply(strafeDir);
    }

    private void attack(Entity target, Actor targetActor, boolean crit) {
        ItemStack weapon = mainHand();
        attackCooldown = Weapons.cooldownTicks(weapon) + ThreadLocalRandom.current().nextInt(0, 1 + (int) ((1.0D - skill) * 6));
        swing();

        double missChance = 0.30D * (1.0D - skill);
        World world = body.getWorld();
        if (ThreadLocalRandom.current().nextDouble() < missChance) {
            world.playSound(body.getLocation(), Sound.ENTITY_PLAYER_ATTACK_NODAMAGE, 0.8F, 1.0F);
            return;
        }

        double damage = Weapons.damage(weapon);
        if (crit) {
            damage *= 1.5D;
            world.spawnParticle(Particle.CRIT, eyeOf(target).add(0, -0.4D, 0), 18, 0.3D, 0.4D, 0.3D, 0.2D);
            world.playSound(body.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0F, 1.0F);
        } else {
            world.playSound(body.getLocation(), sprint ? Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK
                    : Sound.ENTITY_PLAYER_ATTACK_STRONG, 1.0F, 1.0F);
        }

        boolean sprintHit = sprint;
        LivingEntity victim = targetActor != null ? targetActor.body() : (target instanceof LivingEntity le ? le : null);
        if (victim == null) {
            return;
        }
        victim.damage(damage, body);

        // Sprint hits push harder, then the attacker "W-taps" (drops sprint briefly).
        if (sprintHit) {
            Vector push = victim.getLocation().toVector().subtract(body.getLocation().toVector()).setY(0);
            if (push.lengthSquared() > 1.0E-4D) {
                push.normalize().multiply(0.45D).setY(0.08D);
                victim.setVelocity(victim.getVelocity().add(push));
            }
            sprintResetTicks = 4 + ThreadLocalRandom.current().nextInt(4);
        }
    }

    private Vector tickEmote() {
        emoteTicks--;
        switch (emote) {
            case "crouch_spam", "teabag" -> {
                if (npc != null && emoteTicks % 3 == 0) {
                    npc.setSneaking(!npc.isSneaking());
                }
            }
            case "spin" -> yaw = wrap(yaw + 36.0F);
            case "jump" -> jump();
            case "nod" -> pitch = (emoteTicks / 5) % 2 == 0 ? 35.0F : -10.0F;
            case "look_around" -> {
                yaw = wrap(yaw + (float) Math.sin(emoteTicks / 6.0D) * 8.0F);
                pitch = (float) Math.sin(emoteTicks / 9.0D) * 20.0F;
            }
            case "wave", "swing" -> {
                if (emoteTicks % 6 == 0) {
                    swing();
                }
            }
            default -> {
                // unknown emote: just stand
            }
        }
        if (emoteTicks <= 0) {
            clearGoal();
            if (npc != null) {
                npc.setSneaking(wantSneak);
            }
            pitch = 0.0F;
        }
        return null;
    }

    // ------------------------------------------------------------ movement

    private Vector chase(Location here, Location there, double distance) {
        if (distance > 6.0D) {
            if (--repathTimer <= 0 || path.isEmpty() || stuckTicks > 10) {
                computePath(there);
                stuckTicks = 0;
            }
            return directionTo(here, nextWaypoint(there));
        }
        path.clear();
        return directionTo(here, there);
    }

    private void applyMovement(Vector direction) {
        Vector v = body.getVelocity();
        Location here = body.getLocation();
        boolean wantsToMove = direction != null && direction.lengthSquared() > 1.0E-4D;

        if (stunTicks > 0) {
            // Let knockback play out untouched.
            lastPos = here;
            return;
        }

        if (!wantsToMove) {
            if (body.isOnGround()) {
                body.setVelocity(new Vector(v.getX() * 0.3D, v.getY(), v.getZ() * 0.3D));
            }
            stuckTicks = 0;
            lastPos = here;
            return;
        }

        double speed = wantSneak ? SNEAK_SPEED : (sprint ? SPRINT_SPEED : WALK_SPEED);
        Vector horizontal = direction.clone().setY(0);
        double len = horizontal.length();
        if (len > 1.0D) {
            horizontal.multiply(1.0D / len);
        }
        horizontal.multiply(speed);

        double vy = v.getY();
        if (body.isOnGround() && needsJump(here, horizontal)) {
            vy = JUMP_VELOCITY;
        }
        // In the air, keep most of the momentum (players can't fully steer mid-jump).
        if (!body.isOnGround()) {
            horizontal = new Vector(v.getX(), 0, v.getZ()).multiply(0.65D).add(horizontal.multiply(0.35D * 1.3D));
        }
        body.setVelocity(new Vector(horizontal.getX(), vy, horizontal.getZ()));

        // Stuck detection: trying to move but not getting anywhere.
        if (lastPos != null && lastPos.getWorld().equals(here.getWorld())
                && horizontalDistance(lastPos, here) < 0.02D) {
            stuckTicks++;
            if (stuckTicks % 6 == 5 && body.isOnGround()) {
                body.setVelocity(body.getVelocity().setY(JUMP_VELOCITY));
            }
        } else {
            stuckTicks = 0;
        }
        lastPos = here;
    }

    /** True when there is a step taller than 0.6 directly ahead with room above it. */
    private boolean needsJump(Location here, Vector horizontal) {
        if (horizontal.lengthSquared() < 1.0E-4D) {
            return false;
        }
        Vector dir = horizontal.clone().normalize().multiply(0.7D);
        Location ahead = here.clone().add(dir.getX(), 0, dir.getZ());
        Block feet = ahead.getBlock();
        if (feet.isPassable()) {
            return false;
        }
        double height = feet.getBoundingBox().getMaxY() - here.getY();
        if (height <= 0.6D || height > 1.25D) {
            return false;
        }
        return feet.getRelative(0, 1, 0).isPassable() && feet.getRelative(0, 2, 0).isPassable();
    }

    private void computePath(Location to) {
        path.clear();
        pathIndex = 0;
        repathTimer = 20;
        if (to == null || !to.getWorld().equals(body.getWorld())) {
            return;
        }
        try {
            Pathfinder.PathResult result = body.getPathfinder().findPath(to);
            if (result != null) {
                path.addAll(result.getPoints());
            }
        } catch (Throwable ignored) {
            // Pathfinding is a nice-to-have; straight lines still work.
        }
    }

    private Location nextWaypoint(Location fallback) {
        Location here = body.getLocation();
        while (pathIndex < path.size()) {
            Location p = path.get(pathIndex).clone().add(0.5D, 0, 0.5D);
            if (horizontalDistance(here, p) < 0.55D) {
                pathIndex++;
                continue;
            }
            return p;
        }
        return fallback;
    }

    private static Vector directionTo(Location from, Location to) {
        Vector v = to.toVector().subtract(from.toVector()).setY(0);
        if (v.lengthSquared() < 1.0E-4D) {
            return null;
        }
        return v.normalize();
    }

    // -------------------------------------------------------------- facing

    private Location resolveLookTarget() {
        if (lookTargetName != null) {
            Entity e = manager.resolveEntity(lookTargetName);
            if (e != null) {
                return eyeOf(e);
            }
        }
        return lookLocation;
    }

    private void faceTowards(Location point, float maxTurn) {
        Location eye = body.getLocation().add(0, 1.62D, 0);
        double dx = point.getX() - eye.getX();
        double dy = point.getY() - eye.getY();
        double dz = point.getZ() - eye.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        if (horizontal < 1.0E-3D && Math.abs(dy) < 1.0E-3D) {
            return;
        }
        float targetYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
        float targetPitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
        float deltaYaw = wrap(targetYaw - yaw);
        yaw = wrap(yaw + clamp(deltaYaw, -maxTurn, maxTurn));
        pitch = clamp(pitch + clamp(targetPitch - pitch, -maxTurn, maxTurn), -90.0F, 90.0F);
    }

    private static Location eyeOf(Entity e) {
        if (e instanceof LivingEntity le) {
            return le.getEyeLocation();
        }
        return e.getLocation().add(0, 1.6D, 0);
    }

    private static Vector randomJitter(double amount) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        return new Vector(r.nextGaussian() * 0.15D * amount, r.nextGaussian() * 0.2D * amount,
                r.nextGaussian() * 0.15D * amount);
    }

    private static float wrap(float angle) {
        angle %= 360.0F;
        if (angle >= 180.0F) {
            angle -= 360.0F;
        }
        if (angle < -180.0F) {
            angle += 360.0F;
        }
        return angle;
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    private static double horizontalDistance(Location a, Location b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    // ========================================================== hits & death

    /** Called by the damage listener when the body takes a hit that doesn't kill it. */
    void onHurt(String attacker, boolean byEntity) {
        if (npc != null) {
            npc.playHurt();
        }
        body.getWorld().playSound(body.getLocation(), Sound.ENTITY_PLAYER_HURT, 1.0F, 1.0F);
        if (attacker != null) {
            lastAttacker = attacker;
        }
        if (byEntity) {
            stunTicks = 8;
        }
    }

    /** Called by the damage listener instead of letting the zombie die. */
    void die(String killer, String cause) {
        if (dead) {
            return;
        }
        dead = true;
        deathTicks = 0;
        goal = Goal.IDLE;
        String by = killer != null ? killer : lastAttacker;
        if (npc != null) {
            npc.playHurt();
            npc.playDeath();
        }
        Location at = body.getLocation();
        body.getWorld().playSound(at, Sound.ENTITY_PLAYER_DEATH, 1.0F, 1.0F);
        body.setInvulnerable(true);
        body.setVelocity(new Vector(0, Math.min(0, body.getVelocity().getY()), 0));

        Actor killerActor = by == null ? null : manager.get(by);
        if (killerActor != null) {
            killerActor.kills++;
        }
        if (plugin.getConfig().getBoolean("actors.death-messages", true)) {
            String msg = by != null ? name + " was slain by " + by
                    : name + " " + (cause == null ? "died" : cause);
            Bukkit.broadcast(Component.text(msg));
        }
        manager.log(name + " died" + (by != null ? " (killed by " + by + ")" : ""));
        manager.fire(new ActorEvent(ActorEvent.Type.DIED, name, by));
    }

    private void tickDeath() {
        deathTicks++;
        if (npc != null && body != null && body.isValid()) {
            Location here = body.getLocation();
            here.setYaw(yaw);
            here.setPitch(pitch);
            npc.moveTo(here);
        }
        if (deathTicks >= 20) {
            Location at = location();
            if (at != null) {
                at.getWorld().spawnParticle(Particle.POOF, at.add(0, 0.9D, 0), 20, 0.3D, 0.6D, 0.3D, 0.02D);
            }
            remove();
        }
    }

    // ============================================================ visibility

    void updateVisibility() {
        if (npc == null || body == null) {
            return;
        }
        double range = plugin.getConfig().getDouble("actors.view-distance", 96.0D);
        double rangeSquared = range * range;
        Location here = body.getLocation();
        boolean hittable = plugin.getConfig().getBoolean("actors.players-can-hurt-actors", true);
        for (Player player : Bukkit.getOnlinePlayers()) {
            boolean inRange = player.getWorld().equals(here.getWorld())
                    && player.getLocation().distanceSquared(here) <= rangeSquared;
            if (inRange && !npc.isVisibleTo(player)) {
                npc.show(player);
            } else if (!inRange && npc.isVisibleTo(player)) {
                npc.hide(player);
            }
            // The hitbox body: only players who might actually hit the actor get it.
            boolean seeBody = hittable && player.getGameMode() != GameMode.SPECTATOR;
            if (seeBody != player.canSee(body)) {
                if (seeBody) {
                    player.showEntity(plugin, body);
                } else {
                    player.hideEntity(plugin, body);
                }
            }
        }
    }

    void hideFrom(Player player) {
        if (npc != null) {
            npc.hide(player);
        }
    }

    /** Short status line for list output and the AI. */
    public String describe() {
        Location l = location();
        String pos = l == null ? "?" : String.format(Locale.ROOT, "%s %.1f %.1f %.1f",
                l.getWorld().getName(), l.getX(), l.getY(), l.getZ());
        return name + " [" + (dead ? "dead" : goal.name().toLowerCase(Locale.ROOT)
                + (targetName != null ? " " + targetName : "")) + "] hp="
                + String.format(Locale.ROOT, "%.1f", health()) + " kills=" + kills + " at " + pos;
    }
}
