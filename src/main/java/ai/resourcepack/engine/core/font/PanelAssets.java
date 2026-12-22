package ai.resourcepack.engine.core.font;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.pack.Images;
import ai.resourcepack.engine.core.pack.PackContributor.Contribution;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.List;
import java.util.Optional;

/** Writes a {@link Panel}'s pieces into a bundle, and the font providers that draw them. */
public final class PanelAssets {

    private PanelAssets() {
    }

    /**
     * Writes every piece of one panel and adds its providers, in codepoint order.
     *
     * @param kind      the content folder it was written in, for what is said about it
     * @param folder    where under {@code textures/} its pieces go, ending in a slash
     * @param codepoint the first of its {@link PanelSkin#GLYPHS} characters
     */
    public static void write(ContentId id, String kind, String folder, Panel panel, int codepoint,
                             Contribution into, List<String> providers) throws IOException {
        BufferedImage source = source(panel, id, kind, into);
        piece(id, folder + "left", panel.left(source), panel, codepoint + PanelSkin.LEFT, into, providers);
        piece(id, folder + "right", panel.right(source), panel, codepoint + PanelSkin.RIGHT, into, providers);
        for (int index = 0; index < PanelSkin.MIDDLES; index++) {
            piece(id, folder + "middle_" + PanelSkin.middleWidth(index), panel.middle(index, source), panel,
                    codepoint + PanelSkin.FIRST_MIDDLE + index, into, providers);
        }
    }

    /** The pack's own picture for a panel cut from one, or null for a panel drawn from colours. */
    private static BufferedImage source(Panel panel, ContentId id, String kind, Contribution into) {
        if (panel.texture() == null) {
            return null;
        }
        String path = "assets/" + id.namespace() + "/textures/gui/" + panel.texture() + ".png";
        Optional<byte[]> png = into.read(path);
        BufferedImage image = null;
        if (png.isPresent()) {
            try {
                image = Images.read(png.get());
            } catch (IOException | RuntimeException e) {
                image = null;
            }
        }
        if (image == null) {
            into.error(id.namespace() + "/" + kind, id.path(),
                    Messages.get("console.scoreboards.no-image-at-so-its", "path", path));
        }
        return image;
    }

    private static void piece(ContentId id, String path, BufferedImage image, Panel panel, int codepoint,
                              Contribution into, List<String> providers) throws IOException {
        into.add("assets/" + id.namespace() + "/textures/" + path + ".png", Images.png(image));
        providers.add("    {\n"
                + "      \"type\": \"bitmap\",\n"
                + "      \"file\": \"" + id.namespace() + ':' + path + ".png\",\n"
                + "      \"height\": " + panel.height() + ",\n"
                + "      \"ascent\": " + panel.ascent() + ",\n"
                + "      \"chars\": [\"\\" + "u" + String.format("%04X", codepoint) + "\"]\n"
                + "    }");
    }
}
