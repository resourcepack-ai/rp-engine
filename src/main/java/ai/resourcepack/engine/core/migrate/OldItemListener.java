package ai.resourcepack.engine.core.migrate;

import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.core.Messages;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.function.BooleanSupplier;

/**
 * Converts old items as people come across them: their own on joining, a
 * container's as it is opened, one on the ground as it is picked up.
 *
 * <p>Never the whole world at once. An item in a chest nobody opens is an item
 * nobody sees, and walking every region file is how a server does not start.
 */
public final class OldItemListener implements Listener {

    /** Long enough for a plugin that keeps inventories in a database to have put one back. */
    private static final long AFTER_JOIN_TICKS = 40L;

    private final Plugin plugin;
    private final OldItems old;
    private final BooleanSupplier wanted;

    public OldItemListener(Plugin plugin, OldItems old, BooleanSupplier wanted) {
        this.plugin = plugin;
        this.old = old;
        this.wanted = wanted;
    }

    private boolean off() {
        return old.idle() || !wanted.getAsBoolean();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        if (off()) {
            return;
        }
        Player player = event.getPlayer();
        said(player, old.own(player));
        Tasks.onLater(plugin, player, () -> {
            // Somebody who left meanwhile has been saved already.
            if (player.isValid()) {
                said(player, old.own(player));
            }
        }, AFTER_JOIN_TICKS);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (off() || !(event.getPlayer() instanceof Player player)) {
            return;
        }
        OldItems.Tally tally = old.convert(event.getInventory());
        tally.add(old.convert(player.getInventory()));
        said(player, tally);
    }

    /** First, so that everything else that hears of the item hears of ours. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (off() || !(event.getEntity() instanceof Player player)) {
            return;
        }
        OldItems.Tally tally = new OldItems.Tally();
        ItemStack now = old.convert(event.getItem().getItemStack(), tally);
        if (now != null) {
            event.getItem().setItemStack(now);
            said(player, tally);
        }
    }

    private void said(Player player, OldItems.Tally tally) {
        if (tally.converted() > 0) {
            plugin.getLogger().info(Messages.get("console.items.old-items-converted",
                    "count", tally.converted(), "player", player.getName()));
        }
    }
}
