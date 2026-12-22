package ai.resourcepack.engine.core.scoreboard;

import ai.resourcepack.engine.api.ContentDefinition;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentKind;
import ai.resourcepack.engine.api.DefinitionNode;
import ai.resourcepack.engine.api.Diagnostic;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.api.ScoreboardInfo;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.font.GlyphAllocator;
import ai.resourcepack.engine.core.font.PanelReader;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads scoreboard definitions out of a load report.
 *
 * <pre>
 * # scoreboards/main.yml
 * main:
 *   title: "&amp;b&amp;lMY SERVER"
 *   lines:
 *     - "&amp;7Rank  %rpengine_tag%"
 *     - ""
 *     - "&amp;fCoins  &amp;e{coins}"
 *     - { text: "&amp;7play.example.com", align: center }
 *   background:               # leave out for the game's own grey box
 *     color: "#10121a"
 *     opacity: 78
 *     radius: 3
 *     padding: 5              # or [top, right, bottom, left]
 *     border: "#3b82f6"
 *     header: "#1b2233"       # a band behind the title
 *     stripe: "#3b82f6"       # a stripe down the left edge
 *     texture: board          # or your own picture, textures/gui/board.png, cut into nine
 *     slice: 6
 *   update: 20                # ticks between fills
 *   worlds: [lobby]
 *   permission: myserver.board
 *   priority: 0
 * </pre>
 *
 * <p>Free of Bukkit, like every definition reader here.
 */
public final class ScoreboardDefinitions {

    /** All the game draws. */
    public static final int MAX_LINES = 15;

    private ScoreboardDefinitions() {
    }

    /** One scoreboard, with what the engine needs beyond what {@link ScoreboardInfo} tells a plugin. */
    public record Board(ScoreboardInfo info, ScoreboardPanel panel, int codepoint,
                        List<ScoreboardLayout.Align> aligns, int minWidth) {
    }

    /** Everything of kind SCOREBOARD in {@code loaded}, parsed. */
    public static Result parse(LoadReport loaded) {
        Map<ContentId, Board> boards = new LinkedHashMap<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        if (loaded == null) {
            return new Result(Map.of(), List.of());
        }
        Map<ContentId, Integer> codepoints = GlyphAllocator.allocate(loaded);
        for (ContentDefinition definition : loaded.definitions(ContentKind.SCOREBOARD)) {
            DefinitionNode body = definition.body();
            String origin = definition.origin();
            String where = definition.id().path();

            List<String> lines = new ArrayList<>();
            List<ScoreboardLayout.Align> aligns = new ArrayList<>();
            readLines(body.raw("lines"), lines, aligns, origin, where, diagnostics);
            if (lines.isEmpty()) {
                diagnostics.add(Diagnostic.error(origin, where,
                        Messages.get("console.scoreboards.lines-has-nothing-in-it")));
                continue;
            }
            if (lines.size() > MAX_LINES) {
                diagnostics.add(Diagnostic.warning(origin, where, Messages.get("console.scoreboards.lines-has-and-the-game",
                        "count", lines.size(), "max-lines", MAX_LINES)));
                lines = new ArrayList<>(lines.subList(0, MAX_LINES));
                aligns = new ArrayList<>(aligns.subList(0, MAX_LINES));
            }

            ScoreboardPanel panel = panel(body, lines.size(), origin, where, diagnostics);
            Integer codepoint = codepoints.get(definition.id());
            if (panel != null && codepoint == null) {
                diagnostics.add(Diagnostic.error(origin, where, Messages.get("console.scoreboards.there-is-no-room-left")));
                panel = null;
            }

            int update = body.integer("update").orElse(20);
            if (update < 1 || update > 1200) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.scoreboards.update-is-outside-1-to", "update", update)));
                update = 20;
            }
            ScoreboardInfo info = ScoreboardInfo.of(definition.id(), body.string("title").orElse(""), lines,
                    panel != null, update, body.bool("auto").orElse(Boolean.TRUE), body.strings("worlds"),
                    body.string("permission").orElse(null), body.integer("priority").orElse(0));
            boards.put(definition.id(), new Board(info, panel, codepoint == null ? 0 : codepoint,
                    List.copyOf(aligns), Math.max(0, Math.min(400, body.integer("width").orElse(0)))));
        }
        return new Result(Map.copyOf(boards), List.copyOf(diagnostics));
    }

    private static void readLines(Object raw, List<String> lines, List<ScoreboardLayout.Align> aligns,
                                  String origin, String where, List<Diagnostic> diagnostics) {
        if (raw == null) {
            return;
        }
        List<?> entries = raw instanceof List<?> list ? list : List.of(raw);
        for (Object entry : entries) {
            if (entry instanceof Map<?, ?> map) {
                DefinitionNode node = DefinitionNode.of(map);
                lines.add(node.string("text").orElse(""));
                aligns.add(align(node.string("align").orElse("left"), origin, where, diagnostics));
            } else if (entry instanceof List) {
                diagnostics.add(Diagnostic.warning(origin, where, Messages.get("console.scoreboards.line-is-text-or-text")));
            } else {
                lines.add(entry == null ? "" : entry.toString());
                aligns.add(ScoreboardLayout.Align.LEFT);
            }
        }
    }

    private static ScoreboardLayout.Align align(String written, String origin, String where, List<Diagnostic> diagnostics) {
        switch (written.trim().toLowerCase(Locale.ROOT)) {
            case "left":
                return ScoreboardLayout.Align.LEFT;
            case "center":
            case "centre":
            case "middle":
                return ScoreboardLayout.Align.CENTER;
            case "right":
                return ScoreboardLayout.Align.RIGHT;
            default:
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.scoreboards.align-is-not-left-center", "value", written)));
                return ScoreboardLayout.Align.LEFT;
        }
    }

    /** The panel a definition asks for, or null when it keeps the game's own box. */
    private static ScoreboardPanel panel(DefinitionNode body, int lines, String origin, String where,
                                         List<Diagnostic> diagnostics) {
        Object raw = body.raw("background");
        if (!PanelReader.wanted(raw)) {
            return null;
        }
        PanelReader read = new PanelReader(raw, origin, where, diagnostics);
        int[] padding = read.padding(5, 5, 5, 5);
        ScoreboardPanel panel = ScoreboardPanel.builder().lines(lines)
                .padding(padding[0], padding[1], padding[2], padding[3]).skin(read.skin()).build();
        if (panel.height() > 256) {
            diagnostics.add(Diagnostic.error(origin, where,
                    Messages.get("console.scoreboards.its-background-would-be-pixels",
                    "height", panel.height())));
            return null;
        }
        return panel;
    }

    /** The scoreboards, and what was wrong. */
    public static final class Result {

        private final Map<ContentId, Board> boards;
        private final List<Diagnostic> diagnostics;

        Result(Map<ContentId, Board> boards, List<Diagnostic> diagnostics) {
            this.boards = boards;
            this.diagnostics = diagnostics;
        }

        /** Every scoreboard that parsed, keyed by id. */
        public Map<ContentId, Board> boards() {
            return boards;
        }

        /** What went wrong. */
        public List<Diagnostic> diagnostics() {
            return diagnostics;
        }
    }
}
