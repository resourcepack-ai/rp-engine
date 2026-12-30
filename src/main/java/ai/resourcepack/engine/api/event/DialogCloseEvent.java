package ai.resourcepack.engine.api.event;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.DialogOpening;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

import java.util.Map;

/**
 * A dialog the engine showed has left a player's screen. Fired once, after it
 * has gone, so it cannot be cancelled: open another from here if the player is
 * to stay in a menu.
 *
 * <p>Drawing the same dialog again (a page turned, an item moved, a setting
 * switched) is not a close; each page of a paged dialog is a dialog of its own,
 * and turning between them is not one either. Opening a different dialog is,
 * with {@link Reason#REPLACED}, fired after the new one is on the screen.
 *
 * <p><b>What the server never hears.</b> The game tells the server about a
 * click only when the click runs a command. A dialog closed by Escape with no
 * button to press, or by a button that only opens a link or copies text, is
 * gone without a word, and its close is reported as nothing; a Studio dialog's
 * Escape presses its Close, which is {@link Reason#EXIT}.
 */
public final class DialogCloseEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    /** Why the dialog went. */
    public enum Reason {
        /** The player pressed the dialog's Close, or Escape, which presses it ({@code /rp page close}). */
        EXIT,
        /** A click ran and nothing came after it, so the dialog closed (the game's, or Studio's Seamless). */
        BUTTON,
        /** Another dialog took its place. {@link #next()} is that one. */
        REPLACED,
        /** A plugin closed it ({@code Dialogs.close}). */
        PLUGIN,
        /** The player left the server. */
        QUIT
    }

    private final ContentId dialog;
    private final Map<String, String> values;
    private final Map<String, String> settings;
    private final Reason reason;
    private final ContentId next;
    private final DialogOpening opening;

    public DialogCloseEvent(Player player, ContentId dialog, Map<String, String> values, Map<String, String> settings,
                            Reason reason, ContentId next) {
        this(player, dialog, values, settings, reason, next, null);
    }

    public DialogCloseEvent(Player player, ContentId dialog, Map<String, String> values, Map<String, String> settings,
                            Reason reason, ContentId next, DialogOpening opening) {
        super(player);
        this.dialog = dialog;
        this.values = values == null ? Map.of() : Map.copyOf(values);
        this.settings = settings == null ? Map.of() : Map.copyOf(settings);
        this.reason = reason;
        this.next = next;
        this.opening = opening;
    }

    /** The opening that ended. It is not current any more, so this is for telling which one it was. */
    public DialogOpening opening() {
        return opening;
    }

    /** The dialog that closed: for a paged dialog, the page that was showing. */
    public ContentId dialog() {
        return dialog;
    }

    /** The values it was opened with. Read only. */
    public Map<String, String> values() {
        return values;
    }

    /**
     * The settings it binds (its switches, sliders and dropdowns), as the
     * player left them: only those the player has set. Read only.
     */
    public Map<String, String> settings() {
        return settings;
    }

    public Reason reason() {
        return reason;
    }

    /** The dialog that replaced it, for {@link Reason#REPLACED}; null otherwise. */
    public ContentId next() {
        return next;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
