package ai.resourcepack.engine.core.bossbar;

import ai.resourcepack.engine.core.font.Overlays;
import ai.resourcepack.engine.core.font.PanelSkin;
import ai.resourcepack.engine.core.font.PlayerBossBar.Part;
import ai.resourcepack.engine.core.font.TextWidth;

import java.util.ArrayList;
import java.util.List;

/**
 * Sets a boss bar's boxes side by side in its one title: for each, the pieces
 * of its panel, a step back, its words, and a step on to where the panel ends.
 *
 * <p>The game centres a title by how far it moves the cursor, so the title is
 * made to move it exactly as far as its boxes are wide and the row of them
 * sits in the middle of the screen. The words' width is {@link TextWidth}'s,
 * so a panel is as wide as what is in front of it for each player.
 *
 * <p>Free of Bukkit.
 */
public final class BossBarLayout {

    private BossBarLayout() {
    }

    /** One box, filled in: its words as a legacy string, and what is behind them (null for nothing). */
    public record Filled(String text, BossBarPanel panel, int codepoint) {
    }

    /** What is sent, and how wide it is. */
    public record Composed(List<Part> parts, int width) {
    }

    /**
     * @param boxes left to right; one with no words is left out, panel and all
     * @param gap   how far apart they are
     */
    public static Composed compose(List<Filled> boxes, int gap) {
        List<Part> parts = new ArrayList<>();
        StringBuilder between = new StringBuilder();
        int width = 0;
        boolean first = true;
        for (Filled box : boxes) {
            int advance = TextWidth.of(box.text());
            if (advance == 0) {
                continue;
            }
            if (!first) {
                between.append(Overlays.space(gap));
                width += gap;
            }
            first = false;
            BossBarPanel panel = box.panel();
            if (panel == null) {
                put(parts, between);
                parts.add(new Part(box.text(), false));
                width += advance;
                continue;
            }
            int whole = panel.widthFor(advance);
            int at = panel.textAt(advance);
            pieces(between, panel, box.codepoint(), whole);
            between.append(Overlays.shift(whole - at));
            put(parts, between);
            parts.add(new Part(box.text(), false));
            between.append(Overlays.space(whole - at - advance));
            width += whole;
        }
        put(parts, between);
        return new Composed(List.copyOf(parts), width);
    }

    /** The spaces and pictures so far as one part: white, plain and with no shadow of their own. */
    private static void put(List<Part> parts, StringBuilder between) {
        if (between.length() > 0) {
            // A reset first: the words' own bold would make each space a pixel wider.
            parts.add(new Part("§r§f" + between, true));
            between.setLength(0);
        }
    }

    private static void pieces(StringBuilder out, BossBarPanel panel, int codepoint, int whole) {
        int middle = whole - panel.leftWidth() - panel.rightWidth();
        piece(out, codepoint + PanelSkin.LEFT);
        for (int index = PanelSkin.MIDDLES - 1; index >= 0; index--) {
            int size = PanelSkin.middleWidth(index);
            while (middle >= size) {
                piece(out, codepoint + PanelSkin.FIRST_MIDDLE + index);
                middle -= size;
            }
        }
        piece(out, codepoint + PanelSkin.RIGHT);
    }

    /** One piece, and the pixel back that the font puts after every glyph, so the next one touches it. */
    private static void piece(StringBuilder out, int codepoint) {
        out.appendCodePoint(codepoint).append(Overlays.shift(1));
    }
}
