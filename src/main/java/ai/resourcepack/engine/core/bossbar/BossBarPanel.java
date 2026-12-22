package ai.resourcepack.engine.core.bossbar;

import ai.resourcepack.engine.core.font.Panel;
import ai.resourcepack.engine.core.font.PanelSkin;

import java.awt.image.BufferedImage;

/**
 * The panel drawn behind a boss bar's words.
 *
 * <p>It is part of the title, in front of the words and stepped back over
 * ({@link BossBarLayout} writes that), so it lands behind them. Nothing of the
 * game's is under it, unlike a scoreboard's; what is under it is its own drop
 * shadow. A boss bar's title is drawn with one, a second copy of every glyph a
 * pixel down and right at a quarter of its colour, and under a see-through
 * panel that copy shows: a panel at 50% would come out at 75%. A server that
 * can turn a shadow off does ({@code shadow_color}, Paper from 1.21.4), and
 * the panel ships as it was asked for. Anywhere else each pixel ships thinner
 * by what the copy under it adds back ({@link #allowing}).
 *
 * <p>Free of Bukkit. Every measurement is in GUI pixels.
 */
public final class BossBarPanel implements Panel {

    /** The rows a capital letter takes. The padding is measured from these, so even padding looks even. */
    static final int LETTER_ROWS = 7;

    private final PanelSkin skin;
    private final int padTop;
    private final int padRight;
    private final int padBottom;
    private final int padLeft;
    private final boolean shadowed;

    private BossBarPanel(PanelSkin skin, int padTop, int padRight, int padBottom, int padLeft, boolean shadowed) {
        this.skin = skin;
        this.padTop = padTop;
        this.padRight = padRight;
        this.padBottom = padBottom;
        this.padLeft = padLeft;
        this.shadowed = shadowed;
    }

    /** @param padding top, right, bottom, left */
    public static BossBarPanel of(PanelSkin skin, int[] padding) {
        return new BossBarPanel(skin, padding[0], padding[1], padding[2], padding[3], false);
    }

    /** The same panel, drawn for a server that cannot turn off the shadow under it. */
    public BossBarPanel withShadow() {
        return new BossBarPanel(skin, padTop, padRight, padBottom, padLeft, true);
    }

    @Override
    public String texture() {
        return skin.texture();
    }

    @Override
    public int height() {
        return Math.max(1, padTop + LETTER_ROWS + padBottom);
    }

    /** A title's letters start seven above its baseline, which is where an ascent of seven puts a glyph's top row. */
    @Override
    public int ascent() {
        return LETTER_ROWS + padTop;
    }

    public int leftWidth() {
        return Math.max(1, skin.leftEnd());
    }

    public int rightWidth() {
        return Math.max(1, skin.rightEnd());
    }

    /**
     * How wide the panel is behind words that move the cursor {@code advance}:
     * the last pixel of that is the gap after the last letter, not a letter.
     */
    public int widthFor(int advance) {
        return Math.max(leftWidth() + rightWidth(), padLeft + Math.max(0, advance - 1) + padRight);
    }

    /** How far into the panel the words start: after the left padding, and half of any room left over. */
    public int textAt(int advance) {
        int spare = widthFor(advance) - (padLeft + Math.max(0, advance - 1) + padRight);
        return padLeft + spare / 2;
    }

    @Override
    public BufferedImage left(BufferedImage source) {
        return piece(PanelSkin.Column.LEFT, leftWidth(), source);
    }

    @Override
    public BufferedImage right(BufferedImage source) {
        return piece(PanelSkin.Column.RIGHT, rightWidth(), source);
    }

    @Override
    public BufferedImage middle(int index, BufferedImage source) {
        return piece(PanelSkin.Column.MIDDLE, PanelSkin.middleWidth(index), source);
    }

    private BufferedImage piece(PanelSkin.Column column, int width, BufferedImage source) {
        int height = height();
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < width; x++) {
            int index = column == PanelSkin.Column.RIGHT ? width - 1 - x : x;
            for (int y = 0; y < height; y++) {
                int wanted = skin.pixel(column, index, y, height, 0, source);
                out.setRGB(x, y, PanelSkin.visible(shadowed ? allowing(wanted) : wanted));
            }
        }
        return PanelSkin.anchored(out);
    }

    /**
     * The pixel that, drawn over its own shadow, comes out as {@code wanted}.
     *
     * <p>The shadow is the same coverage {@code a} at a quarter of the colour
     * {@code c}. The two together cover {@code 1 - (1 - a)²}, which has to be
     * the {@code A} asked for, and carry {@code c·a + (c/4)·a(1 - a)}, which
     * has to be {@code C·A}. A solid pixel is itself.
     */
    static int allowing(int wanted) {
        double alpha = (wanted >>> 24) / 255.0;
        if (alpha <= 0) {
            return 0;
        }
        double each = 1 - Math.sqrt(1 - alpha);
        double lift = alpha / (each * (1 + (1 - each) / 4));
        int out = (int) Math.round(each * 255) << 24;
        for (int shift = 0; shift <= 16; shift += 8) {
            out |= (int) Math.min(255, Math.round(((wanted >> shift) & 0xFF) * lift)) << shift;
        }
        return out;
    }
}
