package ai.resourcepack.engine.core.item;

import ai.resourcepack.engine.api.Bundle;
import ai.resourcepack.engine.api.ContentDefinition;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentKind;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.pack.Images;
import ai.resourcepack.engine.core.pack.PackContributor;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Puts the two pictures of every {@code tooltip-style:} an item names where
 * the game reads them.
 *
 * <p>A style {@code mypack:fancy} is drawn from the GUI sprites
 * {@code mypack:tooltip/fancy_background} and {@code mypack:tooltip/fancy_frame},
 * which is {@code assets/mypack/textures/gui/sprites/tooltip/}. A pack may ship
 * them there, but the documented place is the shorter
 * {@code assets/textures/tooltip/}, which is also where an ItemsAdder pack keeps
 * them, so this copies them across.
 *
 * <p>A sprite drawn without a {@code gui.scaling} in its {@code .mcmeta} is
 * stretched to the size of the tooltip, which smears its border. So a picture
 * that has none is given the nine-slice the game's own box uses (a border of 9
 * for the background and 10 for the frame), sized to the picture, and an
 * animation the author wrote is kept beside it.
 */
public final class TooltipStyleAssets implements PackContributor {

    /** The two pictures a style is drawn from, and the border of each in the game's own box. */
    private static final Map<String, Integer> PARTS = Map.of("background", 9, "frame", 10);
    private static final List<String> ORDER = List.of("background", "frame");

    @Override
    public void contribute(Bundle bundle, LoadReport loaded, Contribution into) {
        if (loaded == null) {
            return;
        }
        Map<String, ContentId> styles = new LinkedHashMap<>();
        for (ContentDefinition definition : loaded.definitions(ContentKind.ITEM)) {
            String style = ItemDefinitions.tooltipStyle(definition.body(), definition.id(),
                    definition.origin(), definition.id().path(), new ArrayList<>());
            if (style != null) {
                styles.putIfAbsent(style, definition.id());
            }
        }
        for (Map.Entry<String, ContentId> entry : styles.entrySet()) {
            ContentId style = ContentId.parse(entry.getKey()).orElse(null);
            if (style == null || !bundle.namespaces().contains(style.namespace())) {
                // The game's own (minecraft:...) or another pack's: not this bundle's to ship.
                continue;
            }
            List<String> missing = new ArrayList<>();
            for (String part : ORDER) {
                if (!ship(style, part, into)) {
                    missing.add(style.path() + "_" + part + ".png");
                }
            }
            if (!missing.isEmpty()) {
                ContentId item = entry.getValue();
                into.warn(item.namespace() + "/items", item.path(),
                        Messages.get("console.items.tooltip-style-has-no-pictures",
                                "style", style, "missing", String.join(" and ", missing),
                                "name", style.path(), "namespace", style.namespace()));
            }
        }
    }

    /** @return whether the picture is in the pack once this is done */
    private static boolean ship(ContentId style, String part, Contribution into) {
        String file = style.path() + "_" + part + ".png";
        String sprite = "assets/" + style.namespace() + "/textures/gui/sprites/tooltip/" + file;
        if (!into.has(sprite)) {
            String shorter = "assets/" + style.namespace() + "/textures/tooltip/" + file;
            Optional<byte[]> picture = into.read(shorter);
            if (picture.isEmpty()) {
                return false;
            }
            into.add(sprite, picture.get());
            into.read(shorter + ".mcmeta").ifPresent(meta -> into.add(sprite + ".mcmeta", meta));
        }
        Optional<byte[]> meta = into.read(sprite + ".mcmeta");
        byte[] picture = into.read(sprite).orElse(null);
        byte[] scaled = scaled(picture, meta.orElse(null), PARTS.get(part), part.equals("frame"));
        if (scaled != null) {
            into.add(sprite + ".mcmeta", scaled);
        }
        return true;
    }

    /**
     * The {@code .mcmeta} a sprite needs to be drawn as a box rather than
     * stretched, or null when the one it has already says how ({@code gui}) or
     * the picture cannot be read.
     */
    static byte[] scaled(byte[] picture, byte[] meta, int border, boolean stretchInner) {
        JsonObject root = new JsonObject();
        if (meta != null) {
            try {
                JsonElement parsed = JsonParser.parseString(new String(meta, StandardCharsets.UTF_8));
                if (parsed.isJsonObject()) {
                    root = parsed.getAsJsonObject();
                }
            } catch (RuntimeException e) {
                // A broken .mcmeta is the author's; replacing it with a working one loses nothing.
            }
        }
        if (root.has("gui") || picture == null) {
            return null;
        }
        BufferedImage image;
        try {
            image = Images.read(picture);
        } catch (IOException e) {
            return null;
        }
        if (image == null) {
            return null;
        }
        int width = image.getWidth();
        int height = image.getHeight();
        // An animation is a strip of frames, and the box is one frame.
        if (root.has("animation") && root.get("animation").isJsonObject()) {
            JsonObject animation = root.getAsJsonObject("animation");
            int side = Math.min(width, height);
            width = animation.has("width") ? animation.get("width").getAsInt() : side;
            height = animation.has("height") ? animation.get("height").getAsInt() : side;
        }
        // The middle needs at least a pixel; a tiny picture gets a thinner border.
        int edge = Math.max(0, Math.min(border, (Math.min(width, height) - 1) / 2));
        JsonObject scaling = new JsonObject();
        scaling.addProperty("type", "nine_slice");
        scaling.addProperty("width", width);
        scaling.addProperty("height", height);
        scaling.addProperty("border", edge);
        if (stretchInner) {
            scaling.addProperty("stretch_inner", true);
        }
        JsonObject gui = new JsonObject();
        gui.add("scaling", scaling);
        root.add("gui", gui);
        return root.toString().getBytes(StandardCharsets.UTF_8);
    }
}
