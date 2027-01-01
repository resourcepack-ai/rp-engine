package ai.resourcepack.engine.core.serve;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.UUID;

class PackRetriesTest {

    private static final UUID ID = new UUID(0, 1);
    private final PackRetries retries = new PackRetries();

    @Test
    void failuresOfOneSendAreOneRetry() {
        assertTrue(retries.next(ID, 0) > 0);
        assertEquals(PackRetries.WAITING, retries.next(ID, 5));
    }

    @Test
    void itStopsTrying() {
        long wait = 0;
        for (int i = 0; i < 3; i++) {
            long next = retries.next(ID, i);
            assertTrue(next > wait);
            wait = next;
            retries.fired(ID);
        }
        assertEquals(PackRetries.GIVE_UP, retries.next(ID, 10));
        assertEquals(PackRetries.GIVE_UP, retries.next(ID, PackRetries.FORGET_MILLIS));
    }

    @Test
    void aFailureMuchLaterStartsAgain() {
        for (int i = 0; i < 3; i++) {
            retries.next(ID, 0);
            retries.fired(ID);
        }
        assertEquals(20L, retries.next(ID, PackRetries.FORGET_MILLIS + 1));
    }

    @Test
    void aRejoinStartsAgain() {
        retries.next(ID, 0);
        retries.forget(ID);
        // The old session's timer, landing late, changes nothing.
        retries.fired(ID);
        assertEquals(20L, retries.next(ID, 1));
    }
}
