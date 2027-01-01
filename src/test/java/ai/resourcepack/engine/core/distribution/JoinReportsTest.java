package ai.resourcepack.engine.core.distribution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

/** A pack a player loaded is reported as loaded, whichever side of the join or the minute the answer fell. */
class JoinReportsTest {

    private static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private final JoinReports reports = new JoinReports();

    private void join(long now) {
        reports.joined(ID, "Steve", "java", "26.3", 1, "pending", now);
        reports.await(ID);
    }

    private String outcome(Map<UUID, JoinReports.Report> taken) {
        return taken.get(ID).outcome;
    }

    @Test
    void anAnswerBeforeTheJoinIsTheJoins() {
        reports.connecting(ID);
        reports.answered(ID, "accepted", 0);
        join(0);

        assertEquals("accepted", outcome(reports.take(1, false)));
    }

    @Test
    void aJoinWaitsForItsAnswer() {
        join(0);
        assertTrue(reports.take(60_000, false).isEmpty());

        reports.answered(ID, "accepted", 0);
        assertEquals("accepted", outcome(reports.take(120_000, false)));
        assertTrue(reports.take(180_000, false).isEmpty());
    }

    @Test
    void aClientThatNeverAnswersIsStillCounted() {
        join(0);
        assertEquals("pending", outcome(reports.take(JoinReports.ANSWER_WAIT_MS, false)));
    }

    @Test
    void oneWhoLeftIsNotWaitedFor() {
        join(0);
        reports.left(ID);
        assertEquals("pending", outcome(reports.take(1, false)));
    }

    @Test
    void stoppingTakesEverything() {
        join(0);
        assertEquals("pending", outcome(reports.take(1, true)));
    }

    @Test
    void aQuickRejoinKeepsItsOwnAnswer() {
        join(0);
        reports.answered(ID, "accepted", 0);
        reports.left(ID);
        reports.connecting(ID);
        // In before this join is counted, with the last one not yet reported.
        reports.answered(ID, "declined", 0);
        join(5_000);

        Map<UUID, JoinReports.Report> taken = reports.take(6_000, false);
        assertEquals("declined", outcome(taken));
        assertEquals(2, taken.get(ID).joins);
    }

    @Test
    void anAnswerFromAnEarlierConnectionIsNotKept() {
        reports.answered(ID, "accepted", 0);
        reports.connecting(ID);
        join(0);
        assertTrue(reports.take(1, false).isEmpty());
    }

    @Test
    void aFailureThatIsThenPutRightIsReportedAsLoaded() {
        join(0);
        reports.answered(ID, "failed", 1_000);
        assertTrue(reports.take(30_000, false).isEmpty());
        reports.answered(ID, "accepted", 31_000);
        assertEquals("accepted", outcome(reports.take(60_000, false)));
    }

    @Test
    void oneThatIsNotIsReportedAsAFailure() {
        join(0);
        reports.answered(ID, "failed", 1_000);
        assertEquals("failed", outcome(reports.take(1_000 + JoinReports.FAILURE_WAIT_MS, false)));
    }
}
