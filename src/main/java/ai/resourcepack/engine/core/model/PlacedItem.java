package ai.resourcepack.engine.core.model;

import ai.resourcepack.dialogruntime.ItemBytes;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;

/**
 * The stack an animated placement was put down from, kept on its hitbox so
 * breaking it gives that stack back.
 *
 * <p>A still model needs none of this: its one display holds the stack itself,
 * and a break drops what the display holds. An animated model is several
 * displays each holding a part, which is not something a player can carry, so
 * the stack it came from has nowhere to live but here. Without it a break has
 * to build a new item from the model's id, and everything else the stack had
 * (its name, its lore, an enchantment) is lost.
 */
final class PlacedItem {

    private PlacedItem() {
    }

    /** Keeps one of {@code source} on {@code data}. Nothing is kept for an empty stack. */
    static void keep(PersistentDataContainer data, NamespacedKey key, ItemStack source) {
        if (source == null || source.getType().isAir()) {
            return;
        }
        ItemStack one = source.clone();
        one.setAmount(1);
        try {
            data.set(key, PersistentDataType.BYTE_ARRAY, ItemBytes.write(new ItemStack[] {one}));
        } catch (IOException | RuntimeException e) {
            // A placement without it still breaks into an item built from its id.
        }
    }

    /**
     * The stack kept by {@link #keep}, or null when there is none or it cannot
     * be read, in which case the caller builds one.
     */
    static ItemStack read(PersistentDataContainer data, NamespacedKey key) {
        byte[] stored = data.get(key, PersistentDataType.BYTE_ARRAY);
        if (stored == null) {
            return null;
        }
        try {
            ItemStack[] read = ItemBytes.read(stored);
            ItemStack kept = read.length > 0 ? read[0] : null;
            if (kept == null || kept.getType().isAir()) {
                return null;
            }
            kept.setAmount(1);
            return kept;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
