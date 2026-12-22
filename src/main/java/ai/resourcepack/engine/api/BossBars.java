package ai.resourcepack.engine.api;

import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Boss bars: lines of text at the top of the screen, each with a bar under it.
 *
 * <p>A pack declares them in {@code bossbars/}. Unlike a scoreboard, a player
 * can see several at once, stacked, the highest {@code priority} at the top.
 * Which ones is: every boss bar that shows itself in the world they are in and
 * whose permission they hold, plus the ones {@link #show} added for them,
 * less the ones {@link #hide} took away. A player who has hidden theirs
 * ({@link #setHidden}) sees none until they are shown again.
 *
 * <p>The text and the progress are filled in per player: {@code {name}}
 * placeholders, the values a plugin publishes with {@link Overlays#set},
 * PlaceholderAPI's when the server has it, icons and rank tags. So a plugin
 * moves a bar by publishing a value its {@code progress:} names.
 *
 * <p>Each is a boss bar of the player's own, so other plugins' boss bars and
 * a mob's are left as they were.
 *
 * <p>Main thread only, except {@link #ids}, {@link #info} and {@link #announce}.
 */
public interface BossBars {

    /** Every boss bar, sorted. */
    Collection<ContentId> ids();

    /** What the pack said a boss bar is, or empty if there is none. */
    Optional<BossBarInfo> info(ContentId id);

    /**
     * Shows one to a player, wherever they are and whatever its permission
     * says, until {@link #hide} or {@link #reset}. Also un-hides theirs.
     *
     * @return false if there is no such boss bar
     */
    boolean show(Player player, ContentId id);

    /**
     * Shows one to a player for a time, then takes it away again (unless it
     * shows itself where they are, which it then goes back to doing).
     *
     * <p>While the time runs its text and progress can print it:
     * {@code {time_left}} is the seconds left, {@code {time_clock}} the same
     * as {@code 1:30}, and {@code {time_progress}} how much is left, from 1
     * down to 0. Since 0.3.17.
     *
     * @param ticks how long for, twenty to the second
     * @return false if there is no such boss bar
     */
    boolean show(Player player, ContentId id, int ticks);

    /**
     * Shows one to everybody for a time, whoever joins meanwhile included.
     * Announcing it again starts the time again, and 0 ticks ends it. Players
     * who have hidden theirs are left alone. It prints the time as
     * {@link #show(Player, ContentId, int)} does. Any thread. Since 0.3.17.
     *
     * @return false if there is no such boss bar
     */
    boolean announce(ContentId id, int ticks);

    /**
     * Takes one off a player's screen, whether {@link #show} put it there or
     * it shows itself, until {@link #show} or {@link #reset}.
     *
     * @return false if there is no such boss bar
     */
    boolean hide(Player player, ContentId id);

    /** Ends what {@link #show} and {@link #hide} set, so the player is back to the boss bars of where they are. */
    void reset(Player player);

    /**
     * Hides all of a player's boss bars, or brings them back. Hidden stays
     * hidden across worlds and restarts until they are shown again.
     */
    void setHidden(Player player, boolean hidden);

    /** Whether a player has hidden theirs. */
    boolean hidden(Player player);

    /** The boss bars a player is being shown, top to bottom. */
    List<ContentId> showing(Player player);
}
