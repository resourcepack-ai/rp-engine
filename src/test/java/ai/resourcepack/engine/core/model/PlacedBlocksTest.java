package ai.resourcepack.engine.core.model;

import ai.resourcepack.engine.api.ModelShape;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which blocks a placed Studio model's barriers go in. */
class PlacedBlocksTest {

    private static Set<String> cells(ModelShape shape, double yaw, double scale) {
        Set<String> out = new TreeSet<>();
        for (int[] cell : PlacedBlocks.cellsOf(shape, yaw, scale)) {
            out.add(cell[0] + "," + cell[1] + "," + cell[2]);
        }
        return out;
    }

    private static ModelShape boxes(float[]... boxes) {
        return ModelShape.ofModelUnits(List.of(boxes));
    }

    @Test
    void aFullCubeIsItsOwnBlock() {
        assertEquals(Set.of("0,0,0"), cells(boxes(new float[] {0, 0, 0, 16, 16, 16}), 0, 1));
    }

    @Test
    void aThinPostIsSolidAllTheWayUp() {
        assertEquals(Set.of("0,0,0", "0,1,0"), cells(boxes(new float[] {6, 0, 6, 10, 32, 10}), 0, 1));
    }

    @Test
    void aWireThinArmIsNotAWall() {
        ModelShape lamp = boxes(new float[] {6, 0, 6, 10, 32, 10}, new float[] {8, 28, 7, 24, 30, 9});
        assertEquals(Set.of("0,0,0", "0,1,0"), cells(lamp, 0, 1));
    }

    @Test
    void aSofaFillsItsLengthAndTurnsWithThePlacement() {
        ModelShape sofa = boxes(new float[] {-8, 0, 0, 24, 8, 16});
        assertEquals(Set.of("-1,0,0", "0,0,0", "1,0,0"), cells(sofa, 0, 1));
        assertEquals(Set.of("0,0,-1", "0,0,0", "0,0,1"), cells(sofa, 90, 1));
    }

    @Test
    void aBiggerPlacementFillsMoreBlocks() {
        Set<String> doubled = cells(boxes(new float[] {0, 0, 0, 16, 16, 16}), 0, 2);
        assertEquals(18, doubled.size());
        assertTrue(doubled.contains("-1,1,-1") && doubled.contains("1,0,1"));
    }

    @Test
    void nothingToFillWithoutAShape() {
        assertTrue(PlacedBlocks.cellsOf(ModelShape.NONE, 0, 1).isEmpty());
    }
}
