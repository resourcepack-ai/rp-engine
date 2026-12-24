package ai.resourcepack.engine.core.serve;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FirstPacksTest {

    private final UUID player = UUID.randomUUID();
    private final Set<UUID> coming = new HashSet<>();
    private final Set<UUID> loading = new HashSet<>();
    private final FirstPacks packs = new FirstPacks(coming::contains, loading::contains);

    @Test
    void waitsFromTheJoinUntilTheLastPackHasLoaded() {
        coming.add(player);
        packs.joined(player, 0);
        assertTrue(packs.waiting(player, 50));
        loading.add(player);
        coming.remove(player);
        assertTrue(packs.waiting(player, 100));
        loading.remove(player);
        assertFalse(packs.waiting(player, 150));
        // A pack sent later goes to somebody whose screen is already right.
        loading.add(player);
        assertFalse(packs.waiting(player, 200));
    }

    @Test
    void neverWaitsWhereNothingIsSent() {
        packs.joined(player, 0);
        assertFalse(packs.waiting(player, 50));
        assertFalse(packs.waiting(UUID.randomUUID(), 50));
    }

    @Test
    void givesUpOnAClientThatSaysNothing() {
        loading.add(player);
        packs.joined(player, 0);
        assertTrue(packs.waiting(player, FirstPacks.SILENT_MILLIS - 1));
        assertFalse(packs.waiting(player, FirstPacks.SILENT_MILLIS));
        assertFalse(packs.waiting(player, 1), "and stays given up");
    }

    @Test
    void isPatientWithASlowDownload() {
        loading.add(player);
        packs.joined(player, 0);
        packs.heard(player, 10_000);
        assertTrue(packs.waiting(player, 10_000 + FirstPacks.LOADING_MILLIS - 1));
        assertFalse(packs.waiting(player, 10_000 + FirstPacks.LOADING_MILLIS));
    }

    @Test
    void aFailureDrawsWhatThereIs() {
        loading.add(player);
        packs.joined(player, 0);
        packs.done(player);
        assertFalse(packs.waiting(player, 50));
    }
}
