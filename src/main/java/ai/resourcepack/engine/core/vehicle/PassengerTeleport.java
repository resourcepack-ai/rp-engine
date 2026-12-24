package ai.resourcepack.engine.core.vehicle;

import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.Regions;
import org.bukkit.Location;
import org.bukkit.entity.Entity;

import java.lang.reflect.Array;
import java.lang.reflect.Method;

/**
 * Moving an entity that somebody is sitting on.
 *
 * <p><strong>This is the hard part of seating somebody on a moving vehicle,
 * and getting it wrong looks like the rider being left behind.</strong>
 *
 * <p>A seat mount has to arrive EXACTLY where it is told, every tick, because
 * vanilla positions a passenger from its vehicle — so the rider is only as
 * accurate as the mount. Only a teleport is exact, and the mount is a display
 * (see {@code Vehicles}), which cannot be moved any other way at all: a
 * display has no physics, so a velocity is simply forgotten.
 *
 * <p>The complication is that CraftBukkit has historically REFUSED to
 * teleport an entity that is being ridden — {@code isVehicle()} is checked
 * and the call returns false having done nothing. Paper added a flag for it;
 * newer servers position the passengers as a matter of course; and this
 * engine supports the lot.
 *
 * <p>Three arms, tried in order, and the order is the point:
 *
 * <ol>
 *   <li><strong>Paper's {@code RETAIN_PASSENGERS}</strong>, looked up
 *       reflectively for the same reason the input arm is: it is Paper's, this
 *       plugin compiles against Spigot, and taking paper-api on for one
 *       overload would put a second Bukkit in front of the oldest-API audit.</li>
 *   <li><strong>A plain teleport</strong>, which is what modern CraftBukkit
 *       does happily and older CraftBukkit refuses. Asking is free, and its
 *       return value says which one this is.</li>
 *   <li><strong>Neither</strong>, which this class cannot mend and reports
 *       through {@link #exact()}: from the first refusal on, {@code Vehicles}
 *       seats riders on a stand with gravity and moves it by velocity — the
 *       lossy arm, kept only so that such a server still moves its riders
 *       approximately rather than not at all.</li>
 * </ol>
 *
 * <p>Which arm a server got is worth knowing when a rider drifts, so
 * {@link #describe()} says.
 */
public final class PassengerTeleport {

    /** {@code Entity#teleport(Location, TeleportFlag...)}, or null off Paper. */
    private final Method withFlags;

    /** A one-element array holding {@code EntityState.RETAIN_PASSENGERS}. */
    private final Object retainPassengers;

    /** Set the first time a plain teleport is refused, so the fallback is explained once. */
    private volatile boolean refused;

    private PassengerTeleport(Method withFlags, Object retainPassengers) {
        this.withFlags = withFlags;
        this.retainPassengers = retainPassengers;
    }

    /**
     * The arm for this server.
     *
     * <p>Never throws and never returns null: a server with none of this still
     * gets an object, and it falls through to the plain teleport.
     */
    public static PassengerTeleport forServer() {
        try {
            Class<?> flag = Class.forName("io.papermc.paper.entity.TeleportFlag");
            Class<?> entityState = Class.forName("io.papermc.paper.entity.TeleportFlag$EntityState");
            Object retain = null;
            for (Object constant : entityState.getEnumConstants()) {
                if ("RETAIN_PASSENGERS".equals(((Enum<?>) constant).name())) {
                    retain = constant;
                    break;
                }
            }
            if (retain == null) {
                return new PassengerTeleport(null, null);
            }
            Object array = Array.newInstance(flag, 1);
            Array.set(array, 0, retain);
            // Folia refuses every synchronous teleport, flags or not, and
            // moves an entity only asynchronously: the same flags, the async
            // call, and a cause it requires alongside them.
            Method method = Regions.folia()
                    ? Entity.class.getMethod("teleportAsync", Location.class,
                            org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.class,
                            Array.newInstance(flag, 0).getClass())
                    : Entity.class.getMethod("teleport", Location.class,
                            Array.newInstance(flag, 0).getClass());
            return new PassengerTeleport(method, array);
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Not Paper, or a Paper too old to have it. The plain teleport is
            // still worth trying and is the common case on a modern server.
            return new PassengerTeleport(null, null);
        }
    }

    /**
     * Puts {@code entity} exactly at {@code target}, passengers and all.
     *
     * @return whether it arrived. False means the caller should fall back to
     *         something lossy, and means this server can do neither.
     */
    public boolean move(Entity entity, Location target) {
        if (withFlags != null && Regions.folia()) {
            // Within its own region the seat is slid along with its rider still
            // on it. The teleport below takes the rider off and puts them back,
            // which is only right for a jump into somebody else's region.
            if (Tasks.slide(entity, target)) {
                return true;
            }
            try {
                // Started, and answered later; see Regions.move.
                withFlags.invoke(entity, target,
                        org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN, retainPassengers);
                return true;
            } catch (ReflectiveOperationException | RuntimeException e) {
                refused = true;
                return false;
            }
        }
        if (withFlags != null) {
            try {
                Object moved = withFlags.invoke(entity, target, retainPassengers);
                if (Boolean.TRUE.equals(moved)) {
                    return true;
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                // Fall through. A reflective failure here is not worth a log
                // line per tick per seat.
            }
        }
        if (entity.teleport(target)) {
            return true;
        }
        refused = true;
        return false;
    }

    /**
     * Whether a ridden mount can be put exactly where it is told.
     *
     * <p>True until proven otherwise: the Paper arm never refuses, and the
     * plain one has to be asked with a rider aboard before it can. The first
     * refusal latches this false for the rest of the server's life, which is
     * what tells {@code Vehicles} to spawn stands rather than displays from
     * then on.
     */
    boolean exact() {
        return withFlags != null || !refused;
    }

    /** A line for the startup report, once it is known which arm is in use. */
    String describe() {
        if (withFlags != null) {
            return Messages.get("console.vehicles.retaining-passengers-paper");
        }
        return refused
                ? Messages.get("console.vehicles.velocity-this-server-refuses-to")
                : Messages.get("console.vehicles.teleport");
    }
}
