package ai.resourcepack.engine.core.item;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Puts a {@code tooltip-style:} on a stack, through Bukkit's own
 * {@link ItemMeta#setTooltipStyle}.
 *
 * <p>A class of its own because that method is 1.21.2's, and the caller only
 * reaches this one on a server that has it ({@code Feature.TOOLTIP_STYLES}).
 */
final class TooltipStyling {

    private TooltipStyling() {
    }

    /** @return whether the style was a resource location the server took */
    static boolean apply(ItemMeta meta, String style) {
        NamespacedKey key = NamespacedKey.fromString(style);
        if (key == null) {
            return false;
        }
        meta.setTooltipStyle(key);
        return true;
    }
}
