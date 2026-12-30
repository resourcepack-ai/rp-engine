package ai.resourcepack.engine.api;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * One time a dialog was opened for one player: what to hold on to while your
 * plugin fetches something, so the answer goes on the screen that asked for it
 * and on no other.
 *
 * <p>Opening a dialog makes a new one of these, the same dialog again
 * included: an item's details opened for a sword and then for an axe are two
 * openings of one dialog. Drawing it again is not a new opening. A page turned,
 * a dropdown opened, a setting changed, an item moved, {@link Dialogs#reopen}
 * and {@link #refresh} all stay in it, and each adds one to {@link #revision}.
 *
 * <pre>
 * engine.dialogs().show(player, "shop:item", Map.of("item", id));
 * DialogOpening opening = engine.dialogs().opening(player).orElseThrow();
 * prices.fetch(id).thenAccept(price -&gt;
 *         opening.refresh(Map.of("price", price)));   // nothing, if they have moved on
 * </pre>
 *
 * <p><b>Any thread</b>, unlike the rest of {@link Dialogs}. Called off the
 * player's own thread, the methods that change the screen do their work on it a
 * moment later, checking again there that this is still current, and answer
 * whether it was when you asked.
 *
 * <p><b>What the server cannot know.</b> It hears that a dialog closed when a
 * click closed it, or when Escape pressed its Close, which every Studio
 * dialog has. A dialog written by hand with no button for Escape to press goes
 * without a word, and its opening stays current until something else opens or
 * ten minutes pass with no click in it.
 */
public interface DialogOpening {

    /** A number no other opening has while the server runs. */
    long id();

    /** Who it was opened for. */
    UUID playerId();

    /** The dialog as it was opened. {@link #page} is the page of it on the screen now. */
    ContentId dialog();

    /** Whether this is still what the player has open. Never true again once it is false. */
    boolean isCurrent();

    /** How many times it has been drawn: 1 as it opens, one more each time it is drawn again. */
    long revision();

    /**
     * The page on the player's screen, each page of a paged dialog being a
     * dialog of its own ({@code studio:shop} the first, {@code studio:shop.two}
     * another). Empty once this is not current.
     *
     * <p>After a restart the client can turn some pages by itself, and the
     * server learns of it with the next click. While a plugin listens to
     * {@link ai.resourcepack.engine.api.event.DialogPageChangeEvent} every turn
     * goes through the server, and this is always right.
     */
    Optional<ContentId> page();

    /** The setting whose dropdown has its list open on the screen, or empty when none has. */
    Optional<String> openDropdown();

    /** The values it was last drawn with. Read only. */
    Map<String, String> values();

    /** Draws it again on the page it is on, every placeholder read afresh. False when it is not current. */
    default boolean refresh() {
        return refresh(Map.of());
    }

    /**
     * Draws it again with some of its values changed; the rest stay as they
     * were. A null value takes one away.
     *
     * @return false, with nothing changed, when it is not current
     */
    boolean refresh(Map<String, String> changes);

    /**
     * {@link #refresh(Map)}, on another of its pages: the same opening, moved on.
     *
     * @return false, with nothing changed, when it is not current or there is no such page
     */
    boolean turnTo(ContentId page, Map<String, String> changes);

    /**
     * Opens another dialog in its place, or the same one about something else.
     * That is a new opening, which {@link Dialogs#opening} then answers.
     *
     * @return false, with nothing opened, when this is not current
     */
    boolean replace(ContentId dialog, Map<String, String> values);

    /** Closes it. False when it is not current, and whatever the player has open stays. */
    boolean close();
}
