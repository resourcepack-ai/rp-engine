package ai.resourcepack.engine.core.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** How often a part is posed, by how far the nearest player is. */
class RigReachTest {

    @Test
    void nearIsEveryPassAndFarIsFewer() {
        assertEquals(1, RigAnimator.passes(0, 1, 160));
        assertEquals(1, RigAnimator.passes(48, 1, 160));
        assertEquals(2, RigAnimator.passes(60, 1, 160));
        assertEquals(4, RigAnimator.passes(120, 1, 160));
    }

    @Test
    void aBigModelIsNearFromFurtherOff() {
        assertEquals(1, RigAnimator.passes(140, 3, 160));
        assertEquals(1, RigAnimator.passes(40, 0.25, 160));
        assertEquals(2, RigAnimator.passes(60, Double.NaN, 160));
    }

    @Test
    void nobodyNearIsHousekeepingOnly() {
        assertEquals(20, RigAnimator.passes(Double.MAX_VALUE, 1, 160));
        // Never nearer than the furthest a display is tracked, whatever the view distance.
        assertEquals(4, RigAnimator.passes(150, 1, 64));
    }
}
