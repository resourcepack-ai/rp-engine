package ai.resourcepack.engine.core.bossbar;

import ai.resourcepack.engine.api.BossBarInfo;
import ai.resourcepack.engine.api.ContentDefinition;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentKind;
import ai.resourcepack.engine.api.DefinitionNode;
import ai.resourcepack.engine.api.Diagnostic;
import ai.resourcepack.engine.api.LoadReport;

import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.font.GlyphAllocator;
import ai.resourcepack.engine.core.font.OverlayRuntime;
import ai.resourcepack.engine.core.font.PanelReader;
import ai.resourcepack.engine.core.font.PanelSkin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.stream.Collectors;

/**
 * Reads boss bar definitions out of a load report.
 *
 * <pre>
 * # bossbars/main.yml
 * event:
 *   text: ":mypack:clock: &amp;f{time_left}   &amp;c{kills} :mypack:sword:"
 *   progress: "{event_progress}"   # 0 to 1, 75%, or {health}/{health_max}
 *   color: red                     # pink blue red green yellow purple white
 *   style: solid                   # solid, or 6, 10, 12, 20 notches
 *   bar: true                      # false draws the text alone
 *   update: 20                     # ticks between fills
 *   worlds: [arena]
 *   permission: myserver.event
 *   priority: 0
 *   auto: true
 *   background: "#10121a"          # a box behind the words; a scoreboard's fields
 *   if: "{phase} == boss"          # shown only while this holds
 *
 * # several boxes side by side, in place of text:
 *   boxes:
 *     - ":mypack:pin: &amp;f{region}"
 *     - { text: "&amp;e{event}", background: "#5a3b00", if: "{event} != ''" }
 *   gap: 4
 *
 * # or one after another, in place of either:
 *   rotate:
 *     - "&amp;7Vote with &amp;f/vote"
 *     - { text: "&amp;7Read the &amp;f/rules", ticks: 60, if: "{level} &lt; 5" }
 *     - { boxes: [...] }
 *   rotate-every: 100
 * </pre>
 *
 * <p>Free of Bukkit, like every definition reader here: the colour and style
 * are kept as the names of Bukkit's enums and looked up where a bar is made.
 */
public final class BossBarDefinitions {

    /** The colours the game has, as Bukkit's {@code BarColor} names them. */
    static final List<String> COLOURS = List.of("PINK", "BLUE", "RED", "GREEN", "YELLOW", "PURPLE", "WHITE");

    private BossBarDefinitions() {
    }

    /** How long each of a {@code rotate:} is up, in ticks, unless it says. */
    static final int ROTATE_TICKS = 100;

    /**
     * One boss bar, with what the engine needs beyond what {@link BossBarInfo}
     * tells a plugin.
     *
     * @param lines what its title says: one, or several that take turns
     * @param gap   how far apart boxes side by side are
     * @param when  the condition it is shown under, empty for always
     */
    public record Bar(BossBarInfo info, List<Line> lines, int gap, String when) {

        /** Whether anything about it depends on a condition, so on the player and the moment. */
        public boolean conditional() {
            return !when.isEmpty() || lines.stream().anyMatch(line -> !line.when().isEmpty()
                    || line.boxes().stream().anyMatch(box -> !box.when().isEmpty()));
        }
    }

    /** What the title says at one time: a box or several side by side, and for how many ticks when it takes turns. */
    public record Line(List<Box> boxes, int ticks, String when) {
    }

    /** One piece of the title: its words, and the panel behind them (null for none) with its first codepoint. */
    public record Box(String text, String when, BossBarPanel panel, int codepoint) {
    }

    /**
     * How many of the font's characters a definition's backgrounds take. The
     * same walk {@link #parse} makes, so the two always agree.
     */
    public static int glyphs(ContentDefinition definition) {
        Reader reader = new Reader(definition, 0, new ArrayList<>());
        reader.lines(true);
        return reader.used * PanelSkin.GLYPHS;
    }

    /** Everything of kind BOSS_BAR in {@code loaded}, parsed. */
    public static Result parse(LoadReport loaded) {
        Map<ContentId, Integer> codepoints = GlyphAllocator.allocate(loaded);
        Map<ContentId, Bar> bars = new LinkedHashMap<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        if (loaded == null) {
            return new Result(Map.of(), List.of());
        }
        for (ContentDefinition definition : loaded.definitions(ContentKind.BOSS_BAR)) {
            DefinitionNode body = definition.body();
            String origin = definition.origin();
            String where = definition.id().path();

            boolean bar = body.bool("bar").orElse(Boolean.TRUE);
            Reader reader = new Reader(definition, codepoints.getOrDefault(definition.id(), -1), diagnostics);
            List<Line> lines = reader.lines(bar);
            // What it says to begin with, for a plugin that asks.
            String text = lines.isEmpty() ? "" : lines.get(0).boxes().stream().map(Box::text)
                    .collect(Collectors.joining("  "));
            if (text.isBlank() && !bar) {
                diagnostics.add(Diagnostic.error(origin, where,
                        Messages.get("console.boss-bars.it-has-no-text-and")));
                continue;
            }

            String colour = colour(body.string("color").or(() -> body.string("colour")).orElse(null),
                    origin, where, diagnostics);
            String style = style(body.string("style").orElse(null), origin, where, diagnostics);
            if (!bar) {
                // The pack blanks the white bar's art and no other, so a bar
                // that is not drawn is always that one.
                if (body.raw("color") != null || body.raw("colour") != null || body.raw("style") != null
                        || body.raw("progress") != null) {
                    diagnostics.add(Diagnostic.warning(origin, where,
                            Messages.get("console.boss-bars.bar-false-draws-no-bar")));
                }
                colour = "WHITE";
                style = "SOLID";
            }

            String progress = body.string("progress").orElse("1");
            if (!progress.contains("{") && !progress.contains("%") && progress(progress).isEmpty()) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.boss-bars.progress-is-not-a-number", "progress", progress)));
                progress = "1";
            }

            int update = body.integer("update").orElse(20);
            if (update < 1 || update > 1200) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.boss-bars.update-is-outside-1-to", "update", update)));
                update = 20;
            }
            BossBarInfo info = BossBarInfo.of(definition.id(), text, progress, colour, style, bar, update,
                    body.bool("auto").orElse(Boolean.TRUE), body.strings("worlds"),
                    body.string("permission").orElse(null), body.integer("priority").orElse(0));
            bars.put(definition.id(), new Bar(info, lines,
                    Math.max(0, Math.min(200, body.integer("gap").orElse(4))), condition(body)));
        }
        return new Result(Map.copyOf(bars), List.copyOf(diagnostics));
    }

    /** An {@code if:}, in the language a dialog's is written in, with {@code %name%} read as the text reads it; empty for none. */
    private static String condition(DefinitionNode node) {
        return OverlayRuntime.braced(node.string("if").map(String::trim).orElse(""));
    }

    /** Reads what one boss bar's title says, handing its backgrounds their characters in the order they are written. */
    private static final class Reader {

        private final DefinitionNode body;
        private final String origin;
        private final String where;
        private final int codepoint;
        private final List<Diagnostic> diagnostics;
        private int[] padding;
        /** How many backgrounds it has so far. */
        private int used;

        /** @param codepoint the first of its characters, or below 0 when there was no room for them */
        Reader(ContentDefinition definition, int codepoint, List<Diagnostic> diagnostics) {
            this.body = definition.body();
            this.origin = definition.origin();
            this.where = definition.id().path();
            this.codepoint = codepoint;
            this.diagnostics = diagnostics;
        }

        /** @param bar whether the bar is drawn under it, which leaves a background less room */
        List<Line> lines(boolean bar) {
            // A drawn bar starts two rows under the letters.
            padding = bar ? new int[] {2, 5, 2, 5} : new int[] {3, 5, 3, 5};
            Box shared = panel(body.raw("background"));

            Object rotate = body.raw("rotate");
            Object boxes = body.raw("boxes");
            boolean text = body.raw("text") != null || body.raw("title") != null;
            if ((rotate != null ? 1 : 0) + (boxes != null ? 1 : 0) + (text ? 1 : 0) > 1) {
                diagnostics.add(Diagnostic.warning(origin, where, Messages.get("console.boss-bars.text-boxes-and-rotate",
                        "used", rotate != null ? "rotate" : "boxes")));
            }
            List<Line> lines = new ArrayList<>();
            if (rotate != null) {
                int every = ticks(body, "rotate-every", ROTATE_TICKS);
                for (Object entry : rotate instanceof List<?> list ? list : List.of(rotate)) {
                    DefinitionNode node = entry instanceof Map<?, ?> map ? DefinitionNode.of(map) : null;
                    List<Box> made = node != null && node.raw("boxes") != null
                            ? boxes(node.raw("boxes"), node.raw("background") == null
                                    ? shared : panel(node.raw("background")))
                            : boxes(entry, shared);
                    if (!made.isEmpty()) {
                        // One with boxes has its if: here; one with text: has it on its box, which is the same.
                        lines.add(new Line(made, node == null ? every : ticks(node, "ticks", every),
                                node == null ? "" : condition(node)));
                    }
                }
            } else if (boxes != null) {
                lines.add(new Line(boxes(boxes, shared), 0, ""));
            } else {
                lines.add(new Line(List.of(new Box(body.string("text").or(() -> body.string("title")).orElse(""), "",
                        shared.panel(), shared.codepoint())), 0, ""));
            }
            lines.removeIf(line -> line.boxes().isEmpty());
            return List.copyOf(lines);
        }

        private List<Box> boxes(Object raw, Box shared) {
            List<Box> out = new ArrayList<>();
            for (Object entry : raw instanceof List<?> list ? list : List.of(raw)) {
                if (entry instanceof Map<?, ?> map) {
                    DefinitionNode node = DefinitionNode.of(map);
                    Object own = node.raw("background");
                    Box behind = own == null ? shared : panel(own);
                    out.add(new Box(node.string("text").orElse(""), condition(node), behind.panel(),
                            behind.codepoint()));
                } else if (entry instanceof List || entry == null) {
                    diagnostics.add(Diagnostic.warning(origin, where,
                            Messages.get("console.boss-bars.a-box-is-text-or")));
                } else {
                    out.add(new Box(entry.toString(), "", shared.panel(), shared.codepoint()));
                }
            }
            return out;
        }

        /** A background as written, as a box with no words yet. */
        private Box panel(Object raw) {
            Box none = new Box("", "", null, 0);
            if (!PanelReader.wanted(raw)) {
                return none;
            }
            int first = codepoint + used++ * PanelSkin.GLYPHS;
            if (codepoint < 0) {
                if (used == 1) {
                    diagnostics.add(Diagnostic.error(origin, where, Messages.get("console.boss-bars.there-is-no-room-left")));
                }
                return none;
            }
            PanelReader read = new PanelReader(raw, origin, where, diagnostics);
            return new Box("", "", BossBarPanel.of(read.skin(),
                    read.padding(padding[0], padding[1], padding[2], padding[3])), first);
        }

        private int ticks(DefinitionNode node, String key, int fallback) {
            int written = node.integer(key).orElse(fallback);
            if (written >= 1 && written <= 72000) {
                return written;
            }
            diagnostics.add(Diagnostic.warning(origin, where, Messages.get("console.boss-bars.ticks-is-outside",
                    "key", key, "value", written, "used", fallback)));
            return fallback;
        }
    }

    private static String colour(String written, String origin, String where, List<Diagnostic> diagnostics) {
        if (written == null || written.isBlank()) {
            return "WHITE";
        }
        String name = written.trim().toUpperCase(Locale.ROOT);
        if (COLOURS.contains(name)) {
            return name;
        }
        diagnostics.add(Diagnostic.warning(origin, where,
                Messages.get("console.boss-bars.color-is-not-pink-blue", "value", written)));
        return "WHITE";
    }

    /** {@code solid}, a number of notches, or Bukkit's own name for either. */
    private static String style(String written, String origin, String where, List<Diagnostic> diagnostics) {
        if (written == null || written.isBlank()) {
            return "SOLID";
        }
        String name = written.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        switch (name) {
            case "SOLID":
            case "PROGRESS":
            case "0":
            case "1":
                return "SOLID";
            case "6":
            case "10":
            case "12":
            case "20":
                return "SEGMENTED_" + name;
            case "SEGMENTED_6":
            case "SEGMENTED_10":
            case "SEGMENTED_12":
            case "SEGMENTED_20":
                return name;
            case "NOTCHED_6":
            case "NOTCHED_10":
            case "NOTCHED_12":
            case "NOTCHED_20":
                return "SEGMENTED_" + name.substring("NOTCHED_".length());
            default:
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.boss-bars.style-is-not-solid-6", "value", written)));
                return "SOLID";
        }
    }

    /**
     * How full a bar is, from its {@code progress:} once the placeholders are
     * filled in: a number from 0 to 1, a percentage ({@code 75%}) or a
     * fraction ({@code 12/20}), held to 0 to 1. Empty when it is none of
     * those, which leaves the bar where it was.
     *
     * <p>A number over 1 with no sign is not guessed to be a percentage: a
     * bar at 1% would read as full.
     */
    public static OptionalDouble progress(String filled) {
        if (filled == null) {
            return OptionalDouble.empty();
        }
        // A placeholder's own colour codes and thousands separators are not part of the number.
        String text = filled.replaceAll("§.", "").replace(",", "").trim();
        try {
            double value;
            int slash = text.indexOf('/');
            if (slash >= 0) {
                double of = number(text.substring(slash + 1));
                value = of == 0 ? 0 : number(text.substring(0, slash)) / of;
            } else if (text.endsWith("%")) {
                value = number(text.substring(0, text.length() - 1)) / 100;
            } else {
                value = number(text);
            }
            if (!Double.isFinite(value)) {
                return OptionalDouble.empty();
            }
            return OptionalDouble.of(Math.max(0, Math.min(1, value)));
        } catch (NumberFormatException e) {
            return OptionalDouble.empty();
        }
    }

    private static double number(String text) {
        String trimmed = text.trim();
        if (trimmed.endsWith("%")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1).trim();
        }
        return Double.parseDouble(trimmed);
    }

    /** The boss bars, and what was wrong. */
    public static final class Result {

        private final Map<ContentId, Bar> bars;
        private final List<Diagnostic> diagnostics;

        Result(Map<ContentId, Bar> bars, List<Diagnostic> diagnostics) {
            this.bars = bars;
            this.diagnostics = diagnostics;
        }

        /** Every boss bar that parsed, keyed by id. */
        public Map<ContentId, Bar> bars() {
            return bars;
        }

        /** What went wrong. */
        public List<Diagnostic> diagnostics() {
            return diagnostics;
        }
    }
}
