package ai.resourcepack.engine.api.event;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.DialogOpening;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/**
 * A player clicked to another page of the dialog they are in, and it is about
 * to be shown. A dropdown's open list is a page too ({@code
 * studio:shop.main-sort} is {@code sort}'s, on {@code main}), so opening one
 * and clicking away from it both come through here; picking from it is
 * {@link DialogControlEvent}.
 *
 * <p>Cancel it and the player stays on the page they were on.
 *
 * <p>After a restart the client can turn pages without asking the server.
 * While anything listens to this event, none do.
 */
public final class DialogPageChangeEvent extends PlayerEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final DialogOpening opening;
    private final ContentId from;
    private final ContentId to;
    private boolean cancelled;

    public DialogPageChangeEvent(Player player, DialogOpening opening, ContentId from, ContentId to) {
        super(player);
        this.opening = opening;
        this.from = from;
        this.to = to;
    }

    /** The opening it happens in. */
    public DialogOpening opening() {
        return opening;
    }

    /** The page they are on. */
    public ContentId from() {
        return from;
    }

    /** The page they asked for. */
    public ContentId to() {
        return to;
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
