package ai.resourcepack.engine.core.serve;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Who has joined and is still without the packs their screen is drawn with.
 *
 * <p>A HUD, a scoreboard or a boss bar is font glyphs, and to a client that has
 * not loaded the pack they are missing-glyph boxes. A join shows them for as
 * long as the download takes, on every join, unless somebody waits; this says
 * how long. Only the FIRST load of a session is waited for: a pack sent later
 * goes to somebody who has the old one, whose screen is already right.
 *
 * <p>It can only ever delay. Whatever ends without a pack (declined, failed, a
 * client that never answers) lets the screen draw as it is, since what a
 * server put on it is worth more with boxes in it than missing.
 *
 * <p>Free of Bukkit, like the rest of the bookkeeping here.
 */
public final class FirstPacks {

    /** How long a client that has said nothing about a pack is waited for. */
    static final long SILENT_MILLIS = 20_000L;

    /** How long after the last thing it said, once it has started: a big pack on a slow line. */
    static final long LOADING_MILLIS = 180_000L;

    private record Wait(long since, boolean answered) {
    }

    private final Map<UUID, Wait> waits = new ConcurrentHashMap<>();
    private final Predicate<UUID> coming;
    private final Predicate<UUID> loading;

    /**
     * @param coming  whether packs are about to be sent to a player and have not been yet
     * @param loading whether a player was sent a pack and has not said how it ended
     */
    public FirstPacks(Predicate<UUID> coming, Predicate<UUID> loading) {
        this.coming = coming;
        this.loading = loading;
    }

    /** A player joined, and is about to be sent the packs. */
    public void joined(UUID player, long now) {
        waits.put(player, new Wait(now, false));
    }

    /** The client said something about a pack that did not end the wait: it accepted it, or downloaded it. */
    public void heard(UUID player, long now) {
        waits.computeIfPresent(player, (id, was) -> new Wait(now, true));
    }

    /** Stops waiting, whatever has loaded: a pack failed, or they left. */
    public void done(UUID player) {
        waits.remove(player);
    }

    /** Whether {@code player}'s screen should wait. */
    public boolean waiting(UUID player, long now) {
        Wait wait = waits.get(player);
        if (wait == null) {
            return false;
        }
        boolean patient = now - wait.since() < (wait.answered() ? LOADING_MILLIS : SILENT_MILLIS);
        if (patient && (coming.test(player) || loading.test(player))) {
            return true;
        }
        waits.remove(player, wait);
        return false;
    }
}
