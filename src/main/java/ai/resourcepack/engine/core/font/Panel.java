package ai.resourcepack.engine.core.font;

import java.awt.image.BufferedImage;

/** A panel drawn behind text as pieces of the font: what {@link PanelAssets} writes into a pack. Free of Bukkit. */
public interface Panel {

    /** The pack's own picture it is cut from, as written, or null when it is drawn from colours. */
    String texture();

    /** How tall every piece is, in GUI pixels. */
    int height();

    /** The font ascent that puts a piece's top row where the panel starts. */
    int ascent();

    /** The left end, drawn. {@code source} is the pack's picture, or null for one drawn from colours. */
    BufferedImage left(BufferedImage source);

    /** The right end, drawn. */
    BufferedImage right(BufferedImage source);

    /** One middle piece, drawn: {@link PanelSkin#middleWidth} pixels of the same column. */
    BufferedImage middle(int index, BufferedImage source);
}
