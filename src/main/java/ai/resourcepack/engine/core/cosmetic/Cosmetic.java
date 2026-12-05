package ai.resourcepack.engine.core.cosmetic;

import ai.resourcepack.engine.core.armor3d.Armor3dSet;

/**
 * Something a player wears that is not armour: a hat, a backpack, wings.
 *
 * @param id   {@code namespace:path}
 * @param name what players are told it is called
 * @param slot which cosmetics it replaces: one per slot per player
 * @param set  its parts, drawn on the body exactly as a 3D armour set's are
 */
public record Cosmetic(String id, String name, String slot, Armor3dSet set) {

    /** The permission that lets a player put this one on: {@code rpengine.cosmetic.wear.<namespace>.<path>}. */
    public String permission() {
        return Cosmetics.WEAR_PREFIX + id.replace(':', '.').replace('/', '.');
    }
}
