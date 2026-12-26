package master.com.mCreator.actor;

import master.com.mCreator.MCreator;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.projectiles.ProjectileSource;

/**
 * Turns damage on an actor's invisible body into actor hurt/death, and keeps
 * vanilla from doing zombie things to it (burning, converting, being targeted).
 */
public final class ActorListener implements Listener {

    private final MCreator plugin;

    public ActorListener(MCreator plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        Actor actor = plugin.actors().byBody(event.getEntity());
        if (actor == null) {
            return;
        }
        if (actor.isDead()) {
            event.setCancelled(true);
            return;
        }

        String attacker = null;
        boolean byEntity = false;
        if (event instanceof EntityDamageByEntityEvent byEvent) {
            byEntity = true;
            attacker = nameOf(byEvent.getDamager());
            if (byEvent.getDamager() instanceof Player
                    && !plugin.getConfig().getBoolean("actors.players-can-hurt-actors", true)) {
                event.setCancelled(true);
                return;
            }
        }

        if (actor.body().getHealth() - event.getFinalDamage() <= 0.0D) {
            // Never let the zombie actually die: we play a player death instead.
            event.setCancelled(true);
            actor.die(attacker, causeText(event.getCause()));
            return;
        }
        actor.onHurt(attacker, byEntity);
    }

    private String nameOf(Entity damager) {
        if (damager instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();
            if (shooter instanceof Entity e) {
                damager = e;
            }
        }
        Actor other = plugin.actors().byBody(damager);
        if (other != null) {
            return other.name();
        }
        if (damager instanceof Player p) {
            return p.getName();
        }
        return damager == null ? null : damager.getType().name().toLowerCase();
    }

    private static String causeText(EntityDamageEvent.DamageCause cause) {
        return switch (cause) {
            case FALL -> "fell from a high place";
            case LAVA -> "tried to swim in lava";
            case FIRE, FIRE_TICK -> "burned to death";
            case DROWNING -> "drowned";
            case VOID -> "fell out of the world";
            case BLOCK_EXPLOSION, ENTITY_EXPLOSION -> "blew up";
            default -> "died";
        };
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetEvent event) {
        if (event.getTarget() != null && plugin.actors().byBody(event.getTarget()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCombust(EntityCombustEvent event) {
        if (plugin.actors().byBody(event.getEntity()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTransform(EntityTransformEvent event) {
        if (plugin.actors().byBody(event.getEntity()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDeath(EntityDeathEvent event) {
        if (event.getEntity().getPersistentDataContainer().has(MCreator.BODY_KEY)) {
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        plugin.actors().hideAllFrom(event.getPlayer());
    }
}
