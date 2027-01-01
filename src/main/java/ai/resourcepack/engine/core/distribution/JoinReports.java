package ai.resourcepack.engine.core.distribution;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Who joined since the last report to Studio, and what their client said about
 * the pack.
 *
 * <p>A join and its answer come apart in both directions. The answer is often
 * in before the join is counted: the engine's pack goes out as the player
 * joins, or before it ({@code send.before-join}), and the join is counted a
 * second later. And it is often in after the minute's report would have gone,
 * because a big pack takes a while to load. Either way it used to be lost, and
 * Studio showed "No answer" for a pack the player had loaded. So an early
 * answer is kept for the join, and a join still waiting for one is held back
 * from the report for a few minutes.
 *
 * <p>Free of Bukkit, so that can be tested. Any thread.
 */
final class JoinReports {

    /** How long a join is held back for its answer. Past this it goes without one. */
    static final long ANSWER_WAIT_MS = 5 * 60_000L;

    /** How long a failure is held back in case the pack, sent again, loads after all. */
    static final long FAILURE_WAIT_MS = 60_000L;

    /** One player's joins since the last report, and how the latest went. */
    static final class Report {
        String ign;
        String platform;
        String version;
        int protocol = -1;
        String outcome = "pending";
        int joins;
        private long until;
    }

    private final Map<UUID, Report> pending = new ConcurrentHashMap<>();
    /** Counted joins whose client has not answered yet. */
    private final Map<UUID, Boolean> awaiting = new ConcurrentHashMap<>();
    /** Answers for a join that has not been counted yet. */
    private final Map<UUID, String> early = new ConcurrentHashMap<>();

    /** Counts a join. */
    void joined(UUID id, String ign, String platform, String version, int protocol, String outcome, long now) {
        pending.compute(id, (key, existing) -> {
            Report report = existing == null ? new Report() : existing;
            report.ign = ign;
            report.platform = platform;
            report.version = version;
            report.protocol = protocol;
            report.outcome = outcome;
            report.joins++;
            report.until = now + ANSWER_WAIT_MS;
            return report;
        });
    }

    /** The join just counted is waiting for its client's answer, unless that came first. */
    void await(UUID id) {
        String answered = early.remove(id);
        if (answered == null) {
            awaiting.put(id, Boolean.TRUE);
            return;
        }
        answered(id, answered, System.currentTimeMillis(), true);
    }

    boolean awaiting(UUID id) {
        return awaiting.containsKey(id);
    }

    /**
     * What the client said. Kept for the join when that has not been counted
     * yet, which is told by nothing waiting: a report still here may be the
     * player's last join, and is not this answer's.
     *
     * <p>A failure is not the last word: the engine sends a pack that failed
     * again, and a player who ends up with it is not one who went without.
     */
    void answered(UUID id, String outcome, long now) {
        answered(id, outcome, now, awaiting.containsKey(id));
    }

    private void answered(UUID id, String outcome, long now, boolean counted) {
        if (!counted) {
            early.put(id, outcome);
            return;
        }
        boolean failed = outcome.equals("failed");
        if (failed) {
            awaiting.put(id, Boolean.TRUE);
        } else {
            awaiting.remove(id);
        }
        pending.computeIfPresent(id, (key, report) -> {
            report.outcome = outcome;
            if (failed) {
                report.until = Math.min(report.until, now + FAILURE_WAIT_MS);
            }
            return report;
        });
    }

    /** A new connection: an answer kept from an earlier one is not about it. */
    void connecting(UUID id) {
        early.remove(id);
    }

    /** A player who left answers nothing more; their join goes in the next report as it stands. */
    void left(UUID id) {
        awaiting.remove(id);
        early.remove(id);
    }

    /**
     * Takes what is ready to report.
     *
     * @param all everything, waiting or not: the server is stopping
     */
    Map<UUID, Report> take(long now, boolean all) {
        Map<UUID, Report> out = new HashMap<>();
        for (UUID id : pending.keySet()) {
            pending.computeIfPresent(id, (key, report) -> {
                if (!all && awaiting.containsKey(key) && now < report.until) {
                    return report;
                }
                out.put(key, report);
                return null;
            });
        }
        return out;
    }
}
