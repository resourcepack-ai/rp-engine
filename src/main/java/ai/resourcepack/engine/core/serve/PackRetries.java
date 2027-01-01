package ai.resourcepack.engine.core.serve;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * When a player is sent again a pack their client failed to load, and when to
 * stop trying.
 *
 * <p>Most failures pass: a download that broke off, or another plugin's pack
 * failing, which makes the client throw away every pack it was still loading.
 * So the first retry is soon and the next ones wait longer. One that fails
 * every time (a wrong address, a pack the client will not take) is a loading
 * screen each time, so there are only a few.
 *
 * <p>Free of Bukkit, like the rest of the bookkeeping here.
 */
public final class PackRetries {

    /** A retry is already on its way, which this failure is part of. */
    public static final long WAITING = -1;
    /** It has been tried enough. */
    public static final long GIVE_UP = -2;

    /** Ticks before each try. */
    private static final long[] DELAYS = {20L, 100L, 300L};

    /** A failure this long after the last one is a new problem, not the same one. */
    static final long FORGET_MILLIS = 3 * 60_000L;

    private static final class Tries {
        int used;
        boolean booked;
        long last;
    }

    private final Map<UUID, Tries> tries = new ConcurrentHashMap<>();

    /** Ticks to wait before sending again, which the caller now owes, or {@link #WAITING} or {@link #GIVE_UP}. */
    public long next(UUID player, long now) {
        long[] answer = {GIVE_UP};
        tries.compute(player, (id, was) -> {
            Tries mine = was == null || !was.booked && now - was.last > FORGET_MILLIS ? new Tries() : was;
            mine.last = now;
            if (mine.booked) {
                answer[0] = WAITING;
            } else if (mine.used < DELAYS.length) {
                answer[0] = DELAYS[mine.used++];
                mine.booked = true;
            }
            return mine;
        });
        return answer[0];
    }

    /** The wait {@link #next} gave is over. */
    public void fired(UUID player) {
        tries.computeIfPresent(player, (id, mine) -> {
            mine.booked = false;
            return mine;
        });
    }

    /** Forgets a player who left. */
    public void forget(UUID player) {
        tries.remove(player);
    }
}
