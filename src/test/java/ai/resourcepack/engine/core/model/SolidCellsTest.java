package ai.resourcepack.engine.core.model;

import ai.resourcepack.engine.api.ModelShape;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which blocks a placed model's barriers go in. */
class SolidCellsTest {

    private static ModelShape boxes(float[]... boxes) {
        return ModelShape.ofModelUnits(List.of(boxes));
    }

    private static List<String> names(List<int[]> cells) {
        List<String> out = new ArrayList<>();
        for (int[] cell : cells) {
            out.add(cell[0] + "," + cell[1] + "," + cell[2]);
        }
        out.sort(String::compareTo);
        return out;
    }

    @Test
    void aFullCubeIsItsOwnBlock() {
        ModelShape cube = boxes(new float[] {0, 0, 0, 16, 16, 16});
        assertEquals(List.of("0,0,0"), names(SolidCells.cells(cube, SolidCells.Pose.of(0, 1))));
    }

    @Test
    void aRugIsWalkedOver() {
        ModelShape rug = boxes(new float[] {-8, 0, -8, 24, 1, 24});
        assertTrue(SolidCells.cells(rug, SolidCells.Pose.of(0, 1)).isEmpty());
    }

    @Test
    void aThinRailIsNotAWall() {
        ModelShape rail = boxes(new float[] {7, 0, 0, 9, 16, 16});
        assertTrue(SolidCells.cells(rail, SolidCells.Pose.of(0, 1)).isEmpty());
    }

    @Test
    void aTableIsSolidButNotTheAirAboveIt() {
        // Four legs and a top two pixels thick, ten pixels up.
        ModelShape table = boxes(
                new float[] {0, 10, 0, 16, 12, 16},
                new float[] {1, 0, 1, 3, 10, 3},
                new float[] {13, 0, 1, 15, 10, 3},
                new float[] {1, 0, 13, 3, 10, 15},
                new float[] {13, 0, 13, 15, 10, 15});
        assertEquals(List.of("0,0,0"), names(SolidCells.cells(table, SolidCells.Pose.of(0, 1))));
    }

    @Test
    void aTallStatueIsSolidAllTheWayUp() {
        ModelShape statue = boxes(new float[] {4, 0, 4, 12, 40, 12});
        assertEquals(List.of("0,0,0", "0,1,0", "0,2,0"), names(SolidCells.cells(statue, SolidCells.Pose.of(0, 1))));
    }

    @Test
    void aBenchIsSolidAlongItsLengthAndTurnsWithThePlacement() {
        // Three blocks long on the model's x axis, centred on the anchor.
        ModelShape bench = boxes(new float[] {-16, 0, 2, 32, 8, 14});
        assertEquals(List.of("-1,0,0", "0,0,0", "1,0,0"),
                names(SolidCells.cells(bench, SolidCells.Pose.of(0, 1))));
        assertEquals(List.of("0,0,-1", "0,0,0", "0,0,1"),
                names(SolidCells.cells(bench, SolidCells.Pose.of(90, 1))));
    }

    @Test
    void scaleAndAMoveAreTheBlocksThePictureIsIn() {
        ModelShape cube = boxes(new float[] {0, 0, 0, 16, 16, 16});
        // Twice the size about its centre column: half a block over each side, two high.
        assertEquals(18, SolidCells.cells(cube, SolidCells.Pose.of(0, 2)).size());
        // Moved a block up by /rp adjust.
        assertEquals(List.of("0,1,0"),
                names(SolidCells.cells(cube, SolidCells.Pose.of(0, 1).moved(new double[] {0, 1, 0}))));
    }

    @Test
    void aStateThatSwingsADoorOpenMovesItsBlock() {
        // A door one block wide and two tall, a pixel thick slab on its edge
        // would not count, so make it four thick.
        ModelShape door = boxes(new float[] {0, 0, 0, 16, 32, 4});
        List<String> shut = names(SolidCells.cells(door, SolidCells.Pose.of(0, 1)));
        assertEquals(List.of("0,0,0", "0,1,0"), shut);
        // Slid a block along its own x by its state.
        List<String> open = names(SolidCells.cells(door,
                SolidCells.Pose.of(0, 1).inState(0, 1, 0, 0)));
        assertEquals(List.of("1,0,0", "1,1,0"), open);
    }

    @Test
    void anAnchorlessShapeLeavesTheAnchorFree() {
        // An arch: two posts and a lintel, the anchor block between the posts.
        ModelShape arch = boxes(
                new float[] {-16, 0, 4, 0, 32, 12},
                new float[] {16, 0, 4, 32, 32, 12},
                new float[] {-16, 16, 4, 32, 32, 12});
        List<int[]> cells = SolidCells.cells(arch, SolidCells.Pose.of(0, 1));
        assertTrue(!SolidCells.includesAnchor(cells));
        assertEquals(List.of("-1,0,0", "-1,1,0", "0,1,0", "1,0,0", "1,1,0"), names(cells));
        assertEquals(cells.size(), SolidCells.withoutAnchor(cells).size());
    }
}
