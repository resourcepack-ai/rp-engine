package ai.resourcepack.engine.core.emote;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;

import java.util.List;

/**
 * The item a native rig's bone is worn as.
 *
 * <p>A Studio rig's bone is paper carrying a {@code custom_model_data} string
 * that vanilla paper's own model file, shipped in the pushed pack, dispatches
 * on. A native rig cannot use that file — a pushed pack may already own it
 * and two packs cannot both — so its bone is paper with an {@code item_model}
 * component naming the bone's shared definition in the {@code rpengine}
 * namespace where {@link RigBaker} wrote it, and a {@code custom_model_data}
 * string naming whose skin. A client whose pack has no case for that skin
 * draws Steve rather than the missing-model cube; see
 * {@link RigBaker#definitions}.
 *
 * <p>Its own class, and in {@code version-arms.txt}, because
 * {@code setItemModel} does not exist before 1.21.4. A class that names a
 * method the server may not have is only ever loaded once something has
 * checked the server has it: nothing constructs a native rig on an older
 * server ({@link RigAssets#bake} bakes nothing there), so
 * {@link EmoteStore#rigFor} never answers with one, so this is never reached.
 * The same class-boundary rule {@code DefinitionsWiring} follows, for the same
 * method.
 */
final class NativeRigItems {

    private NativeRigItems() {
    }

    /** Whether a bone item id names a rig baked here rather than one Studio pushed. */
    static boolean isNative(String modelId) {
        return modelId != null && modelId.startsWith(RigBaker.PREFIX);
    }

    static ItemStack item(String modelId) {
        if (ProfileRigs.enabled() && ProfileRigs.known(RigBaker.keyOf(modelId))) {
            return profileItem(modelId);
        }
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setItemModel(new NamespacedKey(RigBaker.NAMESPACE, RigBaker.definitionFor(modelId)));
            CustomModelDataComponent data = meta.getCustomModelDataComponent();
            data.setStrings(List.of(RigBaker.keyOf(modelId)));
            meta.setCustomModelDataComponent(data);
            item.setItemMeta(meta);
        }
        return item;
    }

    /**
     * A bone of a rig drawn from its player's own skin: a player head carrying
     * their profile, so the client fetches the skin itself, wearing the bone's
     * shared definition. The cape is the exception: a cape is not on a skin
     * sheet, so it stays paper, choosing its design's texture by id. See
     * {@link ProfileRigs}.
     */
    private static ItemStack profileItem(String modelId) {
        String key = RigBaker.keyOf(modelId);
        NamespacedKey model = new NamespacedKey(RigBaker.NAMESPACE, RigBaker.definitionFor(modelId));
        if (ProfileRigs.part(RigBaker.suffixOf(modelId)) < 0) {
            ItemStack item = new ItemStack(Material.PAPER);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setItemModel(model);
                CustomModelDataComponent data = meta.getCustomModelDataComponent();
                data.setStrings(List.of(ProfileRigs.capeOf(key)));
                meta.setCustomModelDataComponent(data);
                item.setItemMeta(meta);
            }
            return item;
        }
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        ItemMeta meta = item.getItemMeta();
        if (meta instanceof org.bukkit.inventory.meta.SkullMeta) {
            org.bukkit.inventory.meta.SkullMeta skull = (org.bukkit.inventory.meta.SkullMeta) meta;
            String url = ProfileRigs.skinUrl(key);
            if (url != null) {
                try {
                    org.bukkit.profile.PlayerProfile profile = org.bukkit.Bukkit.createPlayerProfile(ProfileRigs.uuidOf(key), "rig");
                    profile.getTextures().setSkin(java.net.URI.create(url).toURL(), ProfileRigs.slim(key)
                            ? org.bukkit.profile.PlayerTextures.SkinModel.SLIM
                            : org.bukkit.profile.PlayerTextures.SkinModel.CLASSIC);
                    skull.setOwnerProfile(profile);
                } catch (java.io.IOException | RuntimeException ignored) {
                    // No profile is the default skin, which is what a rig nobody could be found for wears.
                }
            }
            skull.setItemModel(model);
            item.setItemMeta(skull);
        }
        return item;
    }
}
