package ai.resourcepack.engine.core.bossbar;

import ai.resourcepack.engine.api.BossBarInfo;
import ai.resourcepack.engine.api.ContentDefinition;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentKind;
import ai.resourcepack.engine.api.DefinitionNode;
import ai.resourcepack.engine.api.Diagnostic;
import ai.resourcepack.engine.api.LoadReport;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;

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

    /** Everything of kind BOSS_BAR in {@code loaded}, parsed. */
    public static Result parse(LoadReport loaded) {
        Map<ContentId, BossBarInfo> bars = new LinkedHashMap<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        if (loaded == null) {
            return new Result(Map.of(), List.of());
        }
        for (ContentDefinition definition : loaded.definitions(ContentKind.BOSS_BAR)) {
            DefinitionNode body = definition.body();
            String origin = definition.origin();
            String where = definition.id().path();

            String text = body.string("text").or(() -> body.string("title")).orElse("");
            boolean bar = body.bool("bar").orElse(Boolean.TRUE);
            if (text.isBlank() && !bar) {
                diagnostics.add(Diagnostic.error(origin, where,
                        "It has no text: and bar: false, so there is nothing to show."));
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
                            "bar: false draws no bar, so its color:, style: and progress: do nothing."));
                }
                colour = "WHITE";
                style = "SOLID";
            }

            String progress = body.string("progress").orElse("1");
            if (!progress.contains("{") && !progress.contains("%") && progress(progress).isEmpty()) {
                diagnostics.add(Diagnostic.warning(origin, where, "progress: " + progress
                        + " is not a number from 0 to 1, a percentage like 75% or a fraction like 3/20. Using 1."));
                progress = "1";
            }

            int update = body.integer("update").orElse(20);
            if (update < 1 || update > 1200) {
                diagnostics.add(Diagnostic.warning(origin, where, "update: " + update
                        + " is outside 1 to 1200 ticks. Using 20."));
                update = 20;
            }
            bars.put(definition.id(), BossBarInfo.of(definition.id(), text, progress, colour, style, bar, update,
                    body.bool("auto").orElse(Boolean.TRUE), body.strings("worlds"),
                    body.string("permission").orElse(null), body.integer("priority").orElse(0)));
        }
        return new Result(Map.copyOf(bars), List.copyOf(diagnostics));
    }

    private static String colour(String written, String origin, String where, List<Diagnostic> diagnostics) {
        if (written == null || written.isBlank()) {
            return "WHITE";
        }
        String name = written.trim().toUpperCase(Locale.ROOT);
        if (COLOURS.contains(name)) {
            return name;
        }
        diagnostics.add(Diagnostic.warning(origin, where, "color: " + written
                + " is not pink, blue, red, green, yellow, purple or white. Using white."));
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
                diagnostics.add(Diagnostic.warning(origin, where, "style: " + written
                        + " is not solid, 6, 10, 12 or 20. Using solid."));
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

        private final Map<ContentId, BossBarInfo> bars;
        private final List<Diagnostic> diagnostics;

        Result(Map<ContentId, BossBarInfo> bars, List<Diagnostic> diagnostics) {
            this.bars = bars;
            this.diagnostics = diagnostics;
        }

        /** Every boss bar that parsed, keyed by id. */
        public Map<ContentId, BossBarInfo> bars() {
            return bars;
        }

        /** What went wrong. */
        public List<Diagnostic> diagnostics() {
            return diagnostics;
        }
    }
}
