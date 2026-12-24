package ai.resourcepack.engine.core.armor3d;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Cubes turned alike about different points share one display, and must not move by it. */
class TurnedGroupTest {

    private static Armor3dBlockbench.Cube cube(double[] turn, double[] origin) {
        return new Armor3dBlockbench.Cube("body", Armor3dSet.Piece.CHESTPLATE, new double[]{-3, 14, 2}, new double[]{1, 19, 3.5},
                turn, origin, Map.of());
    }

    @Test
    void everyCornerLandsWhereItsOwnTurnPutIt() {
        double[] turn = {17, -40, 63};
        double[] own = {2.5, 11, -4};
        double[] shared = {-6, 20, 1.25};
        Armor3dBaker.Element element = Armor3dBaker.turnedAbout(cube(turn, own), shared);
        for (int corner = 0; corner < 8; corner++) {
            double[] was = new double[3];
            double[] now = new double[3];
            double[] from = {-3, 14, 2};
            double[] to = {1, 19, 3.5};
            for (int axis = 0; axis < 3; axis++) {
                boolean far = (corner >> axis & 1) == 1;
                was[axis] = (far ? to : from)[axis] - own[axis];
                // A model's (8, 8, 8) is the point the display turns about.
                now[axis] = (far ? element.to : element.from)[axis] - 8;
            }
            was = Armor3dBaker.rotate(was, turn);
            now = Armor3dBaker.rotate(now, turn);
            for (int axis = 0; axis < 3; axis++) {
                assertEquals(was[axis] + own[axis], now[axis] + shared[axis], 0.001, "corner " + corner);
            }
        }
    }

    @Test
    void aCubeAboutTheSharedPointIsUntouched() {
        double[] at = {2, 12, 0};
        Armor3dBaker.Element element = Armor3dBaker.turnedAbout(cube(new double[]{10, 20, 30}, at), at);
        assertEquals(3, element.from[0], 1e-9);
        assertEquals(10, element.from[1], 1e-9);
    }
}
