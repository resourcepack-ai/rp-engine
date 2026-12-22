package ai.resourcepack.engine.core.scoreboard;

import ai.resourcepack.engine.core.font.Panel;
import ai.resourcepack.engine.core.font.PanelSkin;

import java.awt.image.BufferedImage;

/**
 * The panel drawn behind a scoreboard, and the pictures it is made of.
 *
 * <h2>How a picture gets behind a sidebar</h2>
 *
 * The game draws a sidebar in a fixed order: its own two grey rectangles, then
 * the title, then each line. So a picture that is part of the TITLE lands
 * over the rectangles and under the lines, which is exactly where a background
 * belongs. The panel is therefore font glyphs, put in front of the title's
 * words and stepped back over with negative space; {@link ScoreboardLayout}
 * writes that string.
 *
 * <h2>Why it is three kinds of piece</h2>
 *
 * A sidebar is as wide as its widest line, and what a line says is only known
 * when it is filled in for a player. So the panel cannot be one picture: it is
 * a left end, a right end, and a middle made of plain columns in widths of
 * powers of two, joined per player to whatever width their lines came to. Its
 * height is fixed, because the number of lines is.
 *
 * <h2>The game's own rectangles are still there</h2>
 *
 * Nothing a server sends takes them away, so they are allowed for instead.
 * They are black at a known strength (three tenths behind the lines, four
 * tenths behind the title), and a pixel of the panel that lands on one is
 * painted lighter and thinner by exactly as much as the rectangle under it
 * will add back ({@link #over}). What reaches the screen is then the colour
 * the pack asked for, the same inside the rectangle as in the padding around
 * it. A panel thinner than the rectangle itself cannot be reached that way,
 * and shows the rectangle; so does a client set to draw text backgrounds
 * everywhere, which uses another strength.
 *
 * <p>Free of Bukkit. Every measurement is in GUI pixels.
 */
public final class ScoreboardPanel implements Panel {

    /** How many middle pieces there are: one, two, four ... 128 pixels wide. */
    public static final int MIDDLES = PanelSkin.MIDDLES;

    /** How many glyphs a panel takes: the two ends and every middle. */
    public static final int GLYPHS = PanelSkin.GLYPHS;

    /** Which glyph of a panel's run is which. The middles follow, narrowest first. */
    public static final int LEFT = PanelSkin.LEFT;
    public static final int RIGHT = PanelSkin.RIGHT;
    public static final int FIRST_MIDDLE = PanelSkin.FIRST_MIDDLE;

    /** How far the game's rectangle reaches left of the text, and right of it. */
    static final int BOX_SIDE = 2;

    /** The rows of the game's rectangle behind the title: one above the text, and its eight. */
    static final int TITLE_ROWS = 9;

    /** The rows a line takes. */
    static final int LINE_ROWS = 9;

    /** How strong the game's rectangle is behind the title, and behind the lines. */
    static final double TITLE_BOX = 0.4;
    static final double BODY_BOX = 0.3;

    private final int lines;
    private final int padTop;
    private final int padRight;
    private final int padBottom;
    private final int padLeft;
    private final PanelSkin skin;

    private ScoreboardPanel(Builder from) {
        this.lines = Math.max(1, from.lines);
        this.padTop = Math.max(0, from.padTop);
        this.padRight = Math.max(0, from.padRight);
        this.padBottom = Math.max(0, from.padBottom);
        this.padLeft = Math.max(0, from.padLeft);
        this.skin = from.skin;
    }

    /** What a panel is made from. Colours are ARGB; one with no alpha is not drawn. */
    public static final class Builder {
        int lines = 1;
        int padTop = 5;
        int padRight = 5;
        int padBottom = 5;
        int padLeft = 5;
        PanelSkin skin = PanelSkin.builder().build();

        public Builder lines(int count) {
            this.lines = count;
            return this;
        }

        /** The room between the panel's edge and the text, on each side. */
        public Builder padding(int top, int right, int bottom, int left) {
            this.padTop = top;
            this.padRight = right;
            this.padBottom = bottom;
            this.padLeft = left;
            return this;
        }

        /** What it looks like: its colours, border and corners, or the pack's own picture. */
        public Builder skin(PanelSkin skin) {
            this.skin = skin;
            return this;
        }

        public ScoreboardPanel build() {
            return new ScoreboardPanel(this);
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    /** The pack's own picture this is cut from, as written, or null when it is drawn from colours. */
    @Override
    public String texture() {
        return skin.texture();
    }

    /** How far the panel reaches left of the game's own rectangle. */
    public int outLeft() {
        return Math.max(0, padLeft - BOX_SIDE);
    }

    /** How far it reaches above the game's rectangle. The rectangle is already a row above the title. */
    public int outTop() {
        return Math.max(Math.max(0, padTop - 1), cornerRoom());
    }

    /** How far it reaches below. The last line's own row leaves two under its letters. */
    public int outBottom() {
        return Math.max(Math.max(0, padBottom - 2), cornerRoom());
    }

    /**
     * The least a drawn panel reaches above and below the game's rectangle,
     * whatever its padding says, so its rounded corners have somewhere to be.
     *
     * <p>On the right the panel ends where the game's rectangle does, so the
     * part of a corner that is cut away shows that rectangle's square corner
     * through it. Six tenths of the radius up, the curve has come within a
     * twelfth of the radius of the edge, which is under a pixel for any radius
     * allowed; with the rectangle starting no higher than that, nothing of it
     * is left outside the curve to see.
     */
    private int cornerRoom() {
        return skin.texture() != null ? 0 : (int) Math.ceil(skin.radius() * 0.6);
    }

    /**
     * How much wider than its text the sidebar is made, so the text stops
     * short of the panel's right edge. The panel cannot reach further right
     * than the game's rectangle does, which is a pixel off the screen's edge,
     * so the room is made on the inside.
     */
    public int extraRight() {
        return Math.max(0, padRight - BOX_SIDE);
    }

    /** How tall every piece is. */
    @Override
    public int height() {
        return outTop() + TITLE_ROWS + 1 + LINE_ROWS * lines + outBottom();
    }

    /**
     * The font ascent that puts a piece's top row where the panel starts: a
     * glyph is drawn from seven above the line's baseline less its ascent, and
     * the title's line starts a row under the top of the game's rectangle.
     */
    @Override
    public int ascent() {
        return 8 + outTop();
    }

    /** How wide the left end is. Never narrower than what reaches outside the game's rectangle. */
    public int leftWidth() {
        return Math.max(1, Math.max(skin.leftEnd(), outLeft()));
    }

    /** How wide the right end is. */
    public int rightWidth() {
        return Math.max(1, skin.rightEnd());
    }

    /** How wide a middle piece is. */
    public static int middleWidth(int index) {
        return PanelSkin.middleWidth(index);
    }

    /**
     * How wide the whole panel is for a sidebar whose text is {@code width}
     * wide: the game's rectangle, and what reaches left of it.
     */
    public int widthFor(int width) {
        return outLeft() + BOX_SIDE + width + BOX_SIDE;
    }

    /** The narrowest a sidebar can be and still hold both ends. */
    public int narrowest() {
        return Math.max(0, leftWidth() + rightWidth() - outLeft() - 2 * BOX_SIDE);
    }

    /** The left end, drawn. {@code source} is the pack's picture, or null for one drawn from colours. */
    @Override
    public BufferedImage left(BufferedImage source) {
        int width = leftWidth();
        BufferedImage out = new BufferedImage(width, height(), BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height(); y++) {
                out.setRGB(x, y, shipped(PanelSkin.Column.LEFT, x, y, source));
            }
        }
        return PanelSkin.anchored(out);
    }

    /** The right end, drawn. */
    @Override
    public BufferedImage right(BufferedImage source) {
        int width = rightWidth();
        BufferedImage out = new BufferedImage(width, height(), BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height(); y++) {
                out.setRGB(x, y, shipped(PanelSkin.Column.RIGHT, width - 1 - x, y, source));
            }
        }
        return PanelSkin.anchored(out);
    }

    /** One middle piece, drawn: the same column, {@link #middleWidth} times. */
    @Override
    public BufferedImage middle(int index, BufferedImage source) {
        int width = middleWidth(index);
        BufferedImage out = new BufferedImage(width, height(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height(); y++) {
            int argb = shipped(PanelSkin.Column.MIDDLE, 0, y, source);
            for (int x = 0; x < width; x++) {
                out.setRGB(x, y, argb);
            }
        }
        return PanelSkin.anchored(out);
    }

    /** A pixel as it ships: what the pack asked for, allowing for the game's rectangle under it. */
    private int shipped(PanelSkin.Column column, int index, int y, BufferedImage source) {
        int wanted = skin.pixel(column, index, y, height(), outTop() + TITLE_ROWS, source);
        boolean insideColumn = column != PanelSkin.Column.LEFT || index >= outLeft();
        if (!insideColumn) {
            return PanelSkin.visible(wanted);
        }
        int row = y - outTop();
        if (row < 0 || row >= TITLE_ROWS + 1 + LINE_ROWS * lines) {
            return PanelSkin.visible(wanted);
        }
        return over(wanted, row < TITLE_ROWS ? TITLE_BOX : BODY_BOX);
    }

    /**
     * The pixel to draw over black of strength {@code box} so that the two
     * together come out as {@code wanted} would alone.
     *
     * <p>Over a background {@code B}, the rectangle leaves {@code B(1 - box)}
     * and a pixel {@code (c, a)} on top makes {@code c·a + B(1 - box)(1 - a)}.
     * For that to be {@code C·A + B(1 - A)} whatever {@code B} is, the two
     * coverages have to multiply to the one wanted, and the colour has to
     * carry the light the black took: {@code a = 1 - (1 - A)/(1 - box)} and
     * {@code c = C·A/a}. A pixel wanted thinner than the rectangle has no
     * answer and is left out, which shows the rectangle as it is.
     */
    static int over(int wanted, double box) {
        double alpha = (wanted >>> 24) / 255.0;
        double needed = 1 - (1 - alpha) / (1 - box);
        if (needed < PanelSkin.FAINTEST) {
            return 0;
        }
        int a = (int) Math.round(needed * 255);
        int r = lift((wanted >> 16) & 0xFF, alpha, needed);
        int g = lift((wanted >> 8) & 0xFF, alpha, needed);
        int b = lift(wanted & 0xFF, alpha, needed);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int lift(int channel, double alpha, double needed) {
        return (int) Math.max(0, Math.min(255, Math.round(channel * alpha / needed)));
    }
}
