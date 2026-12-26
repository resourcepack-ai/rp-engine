package ai.resourcepack.engine.core.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A model id reads as the name Studio gives its item. */
class CarrierNameTest {

    @Test
    void wordsAreSplitOnUnderscoresAndCapitalised() {
        assertEquals("Claw Machine", RigPlacementListener.carrierName("claw_machine"));
        assertEquals("Lantern", RigPlacementListener.carrierName("lantern"));
        assertEquals("Crate 2", RigPlacementListener.carrierName("crate_2"));
    }

    @Test
    void emptyWordsAreDropped() {
        assertEquals("Ghost Flame", RigPlacementListener.carrierName("__ghost__flame_"));
        assertEquals("", RigPlacementListener.carrierName(""));
        assertEquals("", RigPlacementListener.carrierName(null));
    }
}
