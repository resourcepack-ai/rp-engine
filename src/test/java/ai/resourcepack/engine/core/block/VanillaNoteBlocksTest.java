package ai.resourcepack.engine.core.block;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What is kept for an ordinary note block, and what it plays. */
class VanillaNoteBlocksTest {

    @Test
    void tuningWrapsAfterTwoOctaves() {
        assertEquals(1, VanillaNoteBlocks.next(0));
        assertEquals(24, VanillaNoteBlocks.next(23));
        assertEquals(0, VanillaNoteBlocks.next(24));
    }

    @Test
    void pitchIsTheGamesOwn() {
        assertEquals(0.5f, VanillaNoteBlocks.pitch(0), 1e-6);
        assertEquals(1f, VanillaNoteBlocks.pitch(12), 1e-6);
        assertEquals(2f, VanillaNoteBlocks.pitch(24), 1e-6);
    }

    @Test
    void aNoteAndItsPowerShareAByte() {
        for (int note = 0; note < VanillaNoteBlocks.NOTES; note++) {
            for (boolean powered : new boolean[] {false, true}) {
                byte kept = VanillaNoteBlocks.pack(note, powered);
                assertEquals(note, VanillaNoteBlocks.noteOf(kept));
                assertEquals(powered, VanillaNoteBlocks.poweredOf(kept));
            }
        }
    }

    @Test
    void readsAPropertyOutOfBlockData() {
        String data = "minecraft:note_block[instrument=iron_xylophone,note=13,powered=true]";
        assertEquals("iron_xylophone", VanillaNoteBlocks.property(data, "instrument"));
        assertEquals("13", VanillaNoteBlocks.property(data, "note"));
        assertEquals("true", VanillaNoteBlocks.property(data, "powered"));
        assertEquals("", VanillaNoteBlocks.property("minecraft:note_block", "note"));
    }

    @Test
    void aHeadHasOneSoundAndAnInstrumentHasItsOwn() {
        assertEquals("minecraft:block.note_block.harp", VanillaNoteBlocks.soundOf("harp"));
        assertEquals("minecraft:block.note_block.trumpet_oxidized", VanillaNoteBlocks.soundOf("trumpet_oxidized"));
        assertEquals("minecraft:block.note_block.imitate.zombie", VanillaNoteBlocks.soundOf("zombie"));
        assertEquals("minecraft:block.note_block.imitate.ender_dragon", VanillaNoteBlocks.soundOf("dragon"));
        assertNull(VanillaNoteBlocks.soundOf("custom_head"), "a player's head carries its own");
        assertTrue(VanillaNoteBlocks.fromHead("piglin"));
        assertFalse(VanillaNoteBlocks.fromHead("banjo"));
    }
}
