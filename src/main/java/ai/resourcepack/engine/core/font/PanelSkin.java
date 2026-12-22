package ai.resourcepack.engine.core.font;

import java.awt.image.BufferedImage;

/**
 * What a panel behind text looks like: its colours, border, corners and
 * stripe, or the pack's own picture cut into nine.
 *
 * <p>A panel is as wide as the words in front of it, and those are only known
 * when they are filled in for a player. So it is never one picture: it is a
 * left end, a right end, and a middle made of plain columns in widths of
 * powers of two, each a character of the font, joined per player to whatever
 * width their words came to. Its height is fixed. This class answers what
 * colour a pixel of any of those is; {@code ScoreboardPanel} and
 * {@code BossBarPanel} know how tall one is and what is drawn under it.
 *
 * <p>Free of Bukkit. Every measurement is in GUI pixels, and every colour is
 * ARGB, one with no alpha not being drawn.
 */
public final class PanelSkin {

    /** How many middle pieces there are: one, two, four ... 128 pixels wide. */
    public static final int MIDDLES = 8;

    /** How many glyphs a panel takes: the two ends and every middle. */
    public static final int GLYPHS = 2 + MIDDLES;

    /** Which glyph of a panel's run is which. The middles follow, narrowest first. */
    public static final int LEFT = 0;
    public static final int RIGHT = 1;
    public static final int FIRST_MIDDLE = 2;

    /** The text shader draws nothing fainter than this. */
    public static final double FAINTEST = 0.1;

    /** Which part of the panel a pixel is in. */
    public enum Column {
        /** Counted from the panel's left edge. */
        LEFT,
        /** Any column between the ends: they are all alike. */
        MIDDLE,
        /** Counted from the panel's right edge, the last column being 0. */
        RIGHT
    }

    private final int radius;
    private final int fill;
    private final int border;
    private final int borderWidth;
    private final int header;
    private final int stripe;
    private final int stripeWidth;
    private final String texture;
    private final int sliceTop;
    private final int sliceRight;
    private final int sliceBottom;
    private final int sliceLeft;

    private PanelSkin(Builder from) {
        this.radius = Math.max(0, from.radius);
        this.fill = from.fill;
        this.border = from.border;
        this.borderWidth = (from.border >>> 24) == 0 ? 0 : Math.max(1, from.borderWidth);
        this.header = from.header;
        this.stripe = from.stripe;
        this.stripeWidth = (from.stripe >>> 24) == 0 ? 0 : Math.max(1, from.stripeWidth);
        this.texture = from.texture == null || from.texture.isBlank() ? null : from.texture.trim();
        this.sliceTop = Math.max(0, from.sliceTop);
        this.sliceRight = Math.max(0, from.sliceRight);
        this.sliceBottom = Math.max(0, from.sliceBottom);
        this.sliceLeft = Math.max(0, from.sliceLeft);
    }

    /** What a skin is made from. */
    public static final class Builder {
        private int radius = 3;
        private int fill = 0xC710121A;
        private int border;
        private int borderWidth = 1;
        private int header;
        private int stripe;
        private int stripeWidth = 2;
        private String texture;
        private int sliceTop = 4;
        private int sliceRight = 4;
        private int sliceBottom = 4;
        private int sliceLeft = 4;

        public Builder radius(int pixels) {
            this.radius = pixels;
            return this;
        }

        public Builder fill(int argb) {
            this.fill = argb;
            return this;
        }

        public Builder border(int argb, int width) {
            this.border = argb;
            this.borderWidth = width;
            return this;
        }

        /** A band of another colour behind the title. */
        public Builder header(int argb) {
            this.header = argb;
            return this;
        }

        /** A stripe down the left edge. */
        public Builder stripe(int argb, int width) {
            this.stripe = argb;
            this.stripeWidth = width;
            return this;
        }

        /** The pack's own picture, cut into nine: its corners kept, its edges and middle stretched. */
        public Builder texture(String path, int top, int right, int bottom, int left) {
            this.texture = path;
            this.sliceTop = top;
            this.sliceRight = right;
            this.sliceBottom = bottom;
            this.sliceLeft = left;
            return this;
        }

        public PanelSkin build() {
            return new PanelSkin(this);
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    /** The pack's own picture this is cut from, as written, or null when it is drawn from colours. */
    public String texture() {
        return texture;
    }

    /** How round its corners are. */
    public int radius() {
        return radius;
    }

    /** How wide a left end has to be to hold what is only on the left. */
    public int leftEnd() {
        return texture != null ? sliceLeft : Math.max(radius, borderWidth + stripeWidth);
    }

    /** How wide a right end has to be. */
    public int rightEnd() {
        return texture != null ? sliceRight : Math.max(radius, borderWidth);
    }

    /** How wide a middle piece is. */
    public static int middleWidth(int index) {
        return 1 << index;
    }

    /**
     * What a pixel is.
     *
     * @param index      how far in it is, from the side its {@code column} says
     * @param height     how tall the panel is
     * @param headerRows how many rows the header's band takes, from the top
     * @param source     the pack's picture, or null for a panel drawn from its colours
     */
    public int pixel(Column column, int index, int y, int height, int headerRows, BufferedImage source) {
        return source == null ? drawn(column, index, y, height, headerRows) : cut(column, index, y, height, source);
    }

    /** A pixel too faint for the shader to draw is not shipped as anything. */
    public static int visible(int argb) {
        return (argb >>> 24) / 255.0 < FAINTEST ? 0 : argb;
    }

    /** A pixel of a panel drawn from colours. */
    private int drawn(Column column, int index, int y, int height, int headerRows) {
        // How far in from the nearest side edge, and from the top or bottom.
        int fromSide = column == Column.MIDDLE ? Integer.MAX_VALUE : index;
        int fromEnd = Math.min(y, height - 1 - y);
        if (fromSide < radius && fromEnd < radius) {
            return corner(column, index, y, fromSide, fromEnd, headerRows);
        }
        if (borderWidth > 0 && (fromEnd < borderWidth || fromSide < borderWidth)) {
            return border;
        }
        return inside(column, index, y, headerRows);
    }

    /** What a pixel is inside the border: the stripe, the header's band or the fill. */
    private int inside(Column column, int index, int y, int headerRows) {
        if (column == Column.LEFT && stripeWidth > 0 && index < borderWidth + stripeWidth) {
            return stripe;
        }
        if ((header >>> 24) != 0 && y < headerRows) {
            return header;
        }
        return fill;
    }

    /** How finely a corner pixel is sampled each way to find how much of it the curve covers. */
    private static final int SAMPLES = 4;

    /**
     * A pixel in a rounded corner, smoothed: the curve crosses a pixel at an
     * angle, so the pixel is sampled sixteen times and drawn as much as the
     * curve covers it. A corner cut in whole pixels reads as a staircase once
     * the radius is more than a few pixels, which is what a GUI pixel being
     * three or four screen pixels wide makes of it.
     */
    private int corner(Column column, int index, int y, int fromSide, int fromEnd, int headerRows) {
        int within = inside(column, index, y, headerRows);
        double a = 0;
        double r = 0;
        double g = 0;
        double b = 0;
        for (int sx = 0; sx < SAMPLES; sx++) {
            for (int sy = 0; sy < SAMPLES; sy++) {
                double dx = radius - fromSide - (sx + 0.5) / SAMPLES;
                double dy = radius - fromEnd - (sy + 0.5) / SAMPLES;
                double distance = Math.sqrt(dx * dx + dy * dy);
                if (distance > radius) {
                    continue;
                }
                int argb = borderWidth > 0 && distance > radius - borderWidth ? border : within;
                double alpha = (argb >>> 24) / 255.0;
                a += alpha;
                r += ((argb >> 16) & 0xFF) * alpha;
                g += ((argb >> 8) & 0xFF) * alpha;
                b += (argb & 0xFF) * alpha;
            }
        }
        if (a <= 0) {
            return 0;
        }
        int alpha = (int) Math.round(a / (SAMPLES * SAMPLES) * 255);
        return (alpha << 24) | ((int) Math.round(r / a) << 16) | ((int) Math.round(g / a) << 8) | (int) Math.round(b / a);
    }

    /** A pixel of a panel cut from the pack's picture: corners kept, the rest stretched. */
    private int cut(Column column, int index, int y, int height, BufferedImage source) {
        int width = source.getWidth();
        int rows = source.getHeight();
        int left = Math.min(sliceLeft, width);
        int right = Math.min(sliceRight, Math.max(0, width - left));
        int centre = Math.min(width - 1, left + Math.max(0, width - left - right) / 2);
        int x;
        if (column == Column.LEFT) {
            x = index < left ? index : centre;
        } else if (column == Column.RIGHT) {
            x = index < right ? width - 1 - index : centre;
        } else {
            x = centre;
        }
        int top = Math.min(sliceTop, rows);
        int bottom = Math.min(sliceBottom, Math.max(0, rows - top));
        int sourceY;
        if (y < top) {
            sourceY = y;
        } else if (y >= height - bottom) {
            sourceY = rows - (height - y);
        } else {
            int span = Math.max(1, height - top - bottom);
            int from = Math.max(1, rows - top - bottom);
            sourceY = top + Math.min(from - 1, (y - top) * from / span);
        }
        return source.getRGB(Math.max(0, Math.min(width - 1, x)), Math.max(0, Math.min(rows - 1, sourceY)));
    }

    /**
     * Makes sure the game measures a piece as wide as it is. A bitmap glyph is
     * advanced by its last column with anything in it, so a piece whose last
     * column came out empty would be measured short and every piece after it
     * would sit a pixel left. One pixel at the faintest alpha there is, which
     * the shader does not draw, holds the width.
     */
    public static BufferedImage anchored(BufferedImage image) {
        int x = image.getWidth() - 1;
        for (int y = 0; y < image.getHeight(); y++) {
            if ((image.getRGB(x, y) >>> 24) != 0) {
                return image;
            }
        }
        image.setRGB(x, 0, 0x01000000);
        return image;
    }
}
