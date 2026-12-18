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
 * <p>Main thread only, except {@link #ids} and {@link #info}.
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
