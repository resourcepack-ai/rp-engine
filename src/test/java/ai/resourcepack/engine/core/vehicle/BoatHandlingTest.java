package ai.resourcepack.engine.core.vehicle;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.VehicleHandling;
import ai.resourcepack.engine.api.VehicleHitbox;
import ai.resourcepack.engine.api.VehicleInfo;
import ai.resourcepack.engine.api.VehicleMedium;
import ai.resourcepack.engine.api.VehicleSeat;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code handling: boat}: a Minecraft boat's arithmetic, on any vehicle.
 *
 * <p>A vanilla boat is speed 8 and turn speed 200 here, and these hold it to
 * the game's own figures: 8 blocks a second on water, 40 on ice, a crawl on
 * grass, and a slide that keeps going after the nose has turned away.
 */
class BoatHandlingTest {

    private static final double DT = 1 / 20.0;

    private static VehicleInfo boat(VehicleMedium medium) {
        return VehicleInfo.of(ContentId.parse("mypack:boat").orElseThrow(), null, null, medium,
                VehiclePhysics.NOMINAL_WEIGHT, 8, 6, 200, VehicleHitbox.DEFAULT,
                List.of(VehicleSeat.of(VehicleSeat.Role.DRIVER, VehicleSeat.Pose.SITTING, 0, 0, 0, 0, null)),
                Map.of(), List.of())
                .withHandling(VehicleHandling.BOAT);
    }

    private static final VehiclePhysics.Surroundings WATER =
            new VehiclePhysics.Surroundings(false, true, 0);
    private static final VehiclePhysics.Surroundings GRASS =
            new VehiclePhysics.Surroundings(true, false, 0).withFriction(0.6);
    private static final VehiclePhysics.Surroundings ICE =
            new VehiclePhysics.Surroundings(true, false, 0).withFriction(0.98);
    private static final VehiclePhysics.Surroundings BLUE_ICE =
            new VehiclePhysics.Surroundings(true, false, 0).withFriction(0.989);

    private static final VehiclePhysics.Demand FORWARD = VehiclePhysics.Demand.steering(0, 0, 0, 1, 0, false);
    private static final VehiclePhysics.Demand NONE = VehiclePhysics.Demand.steering(0, 0, 0, 0, 0, false);
    private static final VehiclePhysics.Demand RIGHT = VehiclePhysics.Demand.steering(0, 0, 1, 0, 0, false);

    private static VehiclePhysics.State run(VehicleInfo info, VehiclePhysics.State state,
                                            VehiclePhysics.Demand demand, VehiclePhysics.Surroundings around,
                                            int ticks) {
        for (int tick = 0; tick < ticks; tick++) {
            state = VehiclePhysics.step(info, state, demand, around, DT).state();
        }
        return state;
    }

    @Test
    void aVanillaBoatDoesTheGamesSpeedOnEachSurface() {
        VehicleInfo boat = boat(VehicleMedium.WATER);
        VehiclePhysics.State still = VehiclePhysics.State.still(0);
        assertEquals(8, run(boat, still, FORWARD, WATER, 400).speed(), 0.05);
        assertEquals(2, run(boat, still, FORWARD, GRASS, 400).speed(), 0.05);
        assertEquals(40, run(boat, still, FORWARD, ICE, 2000).speed(), 0.1);
        // 72.7 in the game; the engine's ceiling for every vehicle is 60.
        assertEquals(VehiclePhysics.BOAT_MAX_SPEED,
                run(boat, still, FORWARD, BLUE_ICE, 2000).speed(), 0.1);
    }

    @Test
    void itTurnsAtTheGamesRateAndOnTheSpot() {
        VehicleInfo boat = boat(VehicleMedium.WATER);
        // Standing still: a boat spins where it floats, unlike a car.
        VehiclePhysics.State spun = run(boat, VehiclePhysics.State.still(0), RIGHT, WATER, 200);
        assertEquals(200, spun.yawRate(), 0.5);
        // And five times as freely on ice, as the game's does.
        VehiclePhysics.State icy = run(boat, VehiclePhysics.State.still(0), RIGHT, ICE, 1000);
        assertEquals(1000, icy.yawRate(), 1);
    }

    /**
     * The whole of why ice racing is a sport: turn the nose and the old
     * momentum carries on underneath it.
     */
    @Test
    void onIceTheMomentumOutlivesTheTurn() {
        VehicleInfo kart = boat(VehicleMedium.LAND);
        VehiclePhysics.State flying = run(kart, VehiclePhysics.State.still(0), FORWARD, ICE, 400);
        double[] before = VehiclePhysics.worldVelocity(flying.yaw(), flying.speed(), flying.slip());
        // The nose a quarter turn round in a moment, the momentum not, and the
        // throttle off: one tick later it is still going the old way, less
        // only what the ice took.
        VehiclePhysics.State sliding = slidingState(flying.yaw() + 90, before);
        VehiclePhysics.State after = VehiclePhysics.step(kart, sliding, NONE, ICE, DT).state();
        double[] velocity = VehiclePhysics.worldVelocity(after.yaw(), after.speed(), after.slip());
        assertEquals(before[0] * 0.98, velocity[0], 0.05);
        assertEquals(before[1] * 0.98, velocity[1], 0.05);
        assertTrue(Math.abs(after.slip()) > 30, "still going the old way, sideways to the nose");

        // A car on the same ice kills the same slide with its tyres.
        VehicleInfo car = kart.withHandling(VehicleHandling.CAR);
        VehiclePhysics.State gripped = run(car, sliding, NONE, ICE, 40);
        assertTrue(Math.abs(gripped.slip()) < 1);
    }

    @Test
    void aCarIsUnchangedAndHandlingSurvivesARebuild() {
        VehicleInfo kart = boat(VehicleMedium.LAND);
        assertSame(VehicleHandling.BOAT, kart.withSpeed(20).handling());
        assertSame(VehicleHandling.BOAT, kart.withAddons(Map.of()).withCapes(false).handling());
        assertSame(VehicleHandling.CAR, kart.withHandling(VehicleHandling.CAR).handling());
    }

    @Test
    void aBoatInTheAirFallsLikeAnythingElse() {
        VehicleInfo kart = boat(VehicleMedium.LAND);
        assertTrue(!VehiclePhysics.boatHandled(kart, VehiclePhysics.Surroundings.falling(), null));
        assertTrue(VehiclePhysics.boatHandled(kart, ICE, null));
    }

    /** A state whose world velocity is {@code velocity}, pointing at {@code yaw}. */
    private static VehiclePhysics.State slidingState(double yaw, double[] velocity) {
        double[] ahead = VehiclePhysics.forward(yaw);
        double[] side = VehiclePhysics.right(yaw);
        double speed = velocity[0] * ahead[0] + velocity[1] * ahead[1];
        double slip = velocity[0] * side[0] + velocity[1] * side[1];
        return new VehiclePhysics.State(yaw, speed, slip, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }
}
