package ai.resourcepack.engine.core.font;

import ai.resourcepack.engine.api.DefinitionNode;
import ai.resourcepack.engine.api.Diagnostic;
import ai.resourcepack.engine.core.Messages;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Reads a {@code background:}, which is written the same for a scoreboard and
 * a boss bar: a colour alone, {@code true} for the usual one, or its fields.
 *
 * <p>Free of Bukkit.
 */
public final class PanelReader {

    private final DefinitionNode node;
    private final String origin;
    private final String where;
    private final List<Diagnostic> diagnostics;

    /** @param raw what was written at {@code background:}, for which {@link #wanted} is true */
    public PanelReader(Object raw, String origin, String where, List<Diagnostic> diagnostics) {
        // background: "#10121a" is the colour and nothing else.
        this.node = raw instanceof Map<?, ?> map ? DefinitionNode.of(map)
                : Boolean.TRUE.equals(raw) || "true".equals(raw) ? DefinitionNode.empty()
                : DefinitionNode.of(Map.of("color", raw.toString()));
        this.origin = origin;
        this.where = where;
        this.diagnostics = diagnostics;
    }

    /** Whether what was written asks for a background at all. */
    public static boolean wanted(Object raw) {
        return raw != null && !Boolean.FALSE.equals(raw) && !"none".equals(raw) && !"false".equals(raw);
    }

    /** The room round the text: top, right, bottom, left. What is given is what it is when nothing is written. */
    public int[] padding(int top, int right, int bottom, int left) {
        int[] written = sides("padding", 0, 32);
        return written == null ? new int[] {top, right, bottom, left} : written;
    }

    /** Its colours, border and corners, or the picture it is cut from. */
    public PanelSkin skin() {
        PanelSkin.Builder builder = PanelSkin.builder();
        Optional<String> colour = node.string("color").or(() -> node.string("colour"));
        int opacity = percent("opacity", 78);
        builder.fill(argb(colour.orElse("#10121a"), opacity, "color"));
        builder.radius(clamp(node.integer("radius").orElse(3), 0, 16));

        Optional<String> border = node.string("border");
        if (border.isPresent()) {
            builder.border(argb(border.get(), percent("border-opacity", 100), "border"),
                    clamp(node.integer("border-width").orElse(1), 1, 8));
        }
        Optional<String> header = node.string("header");
        if (header.isPresent()) {
            builder.header(argb(header.get(), percent("header-opacity", Math.max(opacity, 90)), "header"));
        }
        Optional<String> stripe = node.string("stripe");
        if (stripe.isPresent()) {
            builder.stripe(argb(stripe.get(), percent("stripe-opacity", 100), "stripe"),
                    clamp(node.integer("stripe-width").orElse(2), 1, 16));
        }

        Optional<String> texture = node.string("texture");
        if (texture.isPresent()) {
            String file = texture.get().trim();
            if (file.toLowerCase(Locale.ROOT).endsWith(".png")) {
                file = file.substring(0, file.length() - 4);
            }
            int[] written = sides("slice", 0, 64);
            int[] slice = written == null ? new int[] {4, 4, 4, 4} : written;
            builder.texture(file, slice[0], slice[1], slice[2], slice[3]);
        }
        return builder.build();
    }

    /**
     * One number for every side, two for top-and-bottom then sides, or four:
     * top, right, bottom, left. Null when nothing readable is written.
     */
    private int[] sides(String key, int min, int max) {
        List<String> written = node.strings(key);
        int[] values = new int[written.size()];
        int read = 0;
        for (String value : written) {
            try {
                values[read++] = clamp((int) Math.round(Double.parseDouble(value.trim())), min, max);
            } catch (NumberFormatException e) {
                // Left out; the count below decides what the rest mean.
                read--;
            }
        }
        if (read == 1) {
            return new int[] {values[0], values[0], values[0], values[0]};
        }
        if (read == 2) {
            return new int[] {values[0], values[1], values[0], values[1]};
        }
        if (read >= 4) {
            return new int[] {values[0], values[1], values[2], values[3]};
        }
        return null;
    }

    private int percent(String key, int fallback) {
        Optional<Double> written = node.decimal(key);
        if (written.isEmpty()) {
            return fallback;
        }
        double value = written.get();
        if (!Double.isFinite(value) || value < 0 || value > 100) {
            diagnostics.add(Diagnostic.warning(origin, where, Messages.get("console.scoreboards.not-a-percentage-from-0",
                    "key", key, "value", written.get(), "used", fallback)));
            return fallback;
        }
        return (int) Math.round(value);
    }

    /** {@code #rrggbb} at {@code opacity} percent, or {@code #rrggbbaa} with its own alpha. */
    private int argb(String written, int opacity, String key) {
        String hex = written.trim();
        if (hex.startsWith("#")) {
            hex = hex.substring(1);
        }
        try {
            if (hex.length() == 6) {
                return ((int) Math.round(opacity * 2.55) << 24) | Integer.parseInt(hex, 16);
            }
            if (hex.length() == 8) {
                long rgba = Long.parseLong(hex, 16);
                return (int) ((rgba & 0xFF) << 24 | (rgba >>> 8));
            }
        } catch (NumberFormatException e) {
            // Falls through to the warning.
        }
        diagnostics.add(Diagnostic.warning(origin, where,
                Messages.get("console.scoreboards.not-a-colour-like-10121a", "key", key, "value", written)));
        return (int) Math.round(opacity * 2.55) << 24;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
