package ai.resourcepack.engine.core.bedrock;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The content folder's Bedrock items as a Geyser custom mappings file, for a
 * Geyser that is not on this server.
 *
 * <p>With Geyser on the same server the items are registered through its API
 * as it starts. A network that runs Geyser on the proxy has no such moment: the
 * proxy's Geyser reads {@code custom_mappings/*.json} instead. This writes the
 * same definitions in that file's own format (version 2, Geyser 2.8 and
 * newer), so the two routes cannot disagree about what an item is.
 */
public final class GeyserMappings {

    private GeyserMappings() {
    }

    /** The file, as text, for these items. */
    public static String json(List<BedrockContent.Registration> items) {
        // Sorted, so an unchanged build writes the same bytes.
        Map<String, JsonArray> byItem = new TreeMap<>();
        for (BedrockContent.Registration item : items) {
            byItem.computeIfAbsent(item.javaItem(), k -> new JsonArray()).add(definition(item));
        }
        JsonObject itemsNode = new JsonObject();
        byItem.forEach(itemsNode::add);
        JsonObject root = new JsonObject();
        root.addProperty("format_version", 2);
        root.add("items", itemsNode);
        return new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root) + "\n";
    }

    private static JsonObject definition(BedrockContent.Registration item) {
        JsonObject out = new JsonObject();
        if (item.javaModel() != null) {
            // 1.21.4+: the stack's item_model is the definition's key.
            out.addProperty("type", "definition");
            out.addProperty("model", item.javaModel());
        } else {
            // Below it: the base item, told apart by its custom model data number.
            out.addProperty("type", "legacy");
            out.addProperty("custom_model_data", item.legacyNumber());
        }
        out.addProperty("bedrock_identifier", item.bedrockId());
        if (item.displayName() != null && !item.displayName().isEmpty()) {
            out.addProperty("display_name", item.displayName());
        }
        JsonObject options = new JsonObject();
        options.addProperty("icon", item.icon());
        options.addProperty("allow_offhand", true);
        out.add("bedrock_options", options);
        if (item.armorSlot() != null) {
            JsonObject equippable = new JsonObject();
            equippable.addProperty("slot", item.armorSlot());
            JsonObject components = new JsonObject();
            components.add("minecraft:equippable", equippable);
            out.add("components", components);
        }
        return out;
    }
}
