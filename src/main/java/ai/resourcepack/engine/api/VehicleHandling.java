package ai.resourcepack.engine.api;

import java.util.Locale;
import java.util.Optional;

/**
 * How a vehicle is moved along: the horizontal half of its physics.
 *
 * <p>{@link VehicleMedium} decides what holds a vehicle up; this decides how
 * it goes forward and round. The two are independent on purpose. A land
 * vehicle that handles like a boat is an ice-racing kart, a water vehicle that
 * does is a boat that behaves exactly like the game's own, and neither is a
 * combination anything has to pick a winner for.
 *
 * <p>An aircraft ignores this while it is off the ground: nothing up there is
 * either a road or a lake.
 *
 * <p>Studio's vehicle editor offers both under the same names. There is no
 * shared type between a Worker and a jar, so that agreement is by hand: change
 * a name here and change {@code VEHICLE_HANDLINGS} in Studio's vehicle types
 * in the same breath.
 */
public enum VehicleHandling {

    /**
     * Tyres. The vehicle goes where its nose points, the grip pulls any slide
     * back in line, the brakes stop it, and how slippery the block underneath
     * is changes nothing. Every vehicle written before this existed.
     */
    CAR,

    /**
     * A Minecraft boat. The vehicle keeps whatever way it was already going
     * and only the surface slows it, so it slides through every corner; the
     * forward key pushes it along its nose, the back key pushes it back
     * weakly, and left and right spin it, on the spot as well. The block
     * underneath decides how far the slide and the spin carry: water and
     * ordinary ground hold it, ice lets it run five times as fast, and blue
     * ice faster still, by the same proportions a boat has.
     *
     * <p>{@link VehicleInfo#speed()} is its top speed on water and
     * {@link VehicleInfo#turnSpeed()} its fastest turn on water, where a
     * vanilla boat is 8 and 200. Every other surface is that, scaled the way
     * a boat's is. {@link VehicleInfo#acceleration()} is not read: as with a
     * boat, how quickly it gets up to speed is the surface's to decide.
     */
    BOAT;

    /** The name an author writes, lowercased. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Parses what a pack wrote, in any case, or empty if it is not one of these. */
    public static Optional<VehicleHandling> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(valueOf(value.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
