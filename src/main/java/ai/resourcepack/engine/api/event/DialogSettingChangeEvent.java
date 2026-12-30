package ai.resourcepack.engine.api.event;

import ai.resourcepack.engine.api.ContentId;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/**
 * A player flipped a switch, moved a slider or picked from a dropdown in a
 * dialog, and the setting it is bound to is about to change: the
 * {@code /rp var} their click runs, before the value is kept and the dialog
 * drawn again with it.
 *
 * <p>Cancel it and the setting keeps its old value; the dialog is drawn again
 * showing that. Staff setting somebody else's with {@code /rp var <name>
 * <value> <player>} do not fire it.
 *
 * <p>For a plugin that keeps the state itself, or that wants every click and
 * not only a change, there is {@link DialogControlEvent}, which comes first.
 */
public final class DialogSettingChangeEvent extends PlayerEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final ContentId dialog;
    private final String name;
    private final String oldValue;
    private final String newValue;
    private boolean cancelled;

    public DialogSettingChangeEvent(Player player, ContentId dialog, String name, String oldValue, String newValue) {
        super(player);
        this.dialog = dialog;
        this.name = name;
        this.oldValue = oldValue;
        this.newValue = newValue;
    }

    /** The dialog it was changed in, or null when the player had none open the engine knew of. */
    public ContentId dialog() {
        return dialog;
    }

    /** The setting's name, as {@code {name}} and {@code %rpengine_var_<name>%} read it. */
    public String name() {
        return name;
    }

    /** What it was, or null when the player had never set it. */
    public String oldValue() {
        return oldValue;
    }

    /** What it is about to be: always a value the dialog offers. */
    public String newValue() {
        return newValue;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
