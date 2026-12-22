package ai.resourcepack.engine.core.bossbar;

import ai.resourcepack.engine.api.BossBarInfo;
import ai.resourcepack.engine.api.Bundle;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.pack.Images;
import ai.resourcepack.engine.core.pack.PackContributor;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.List;

/**
 * Blanks the white boss bar's art in a bundle that has a boss bar with
 * {@code bar: false}.
 *
 * <p>A boss bar always draws its bar, and no server can ask for a title with
 * no bar under it. So the text-only ones are sent white, and the pack replaces
 * the two pictures a white bar is drawn from with empty ones. That is for
 * every white boss bar a player with the pack sees, another plugin's included,
 * which is why it is done only when a pack asks for it.
 *
 * <p>The pictures are sprites of their own from Minecraft 1.20.2. Before that
 * every bar was one sheet, which is not this pack's to replace, so an older
 * client keeps the bar.
 */
public final class BossBarAssets implements PackContributor {

    /** The white bar's empty track and its fill. */
    static final List<String> BLANKED = List.of(
            "assets/minecraft/textures/gui/sprites/boss_bar/white_background.png",
            "assets/minecraft/textures/gui/sprites/boss_bar/white_progress.png");

    /** A bar's sprite, in pixels. */
    private static final int WIDTH = 182;
    private static final int HEIGHT = 5;

    @Override
    public void contribute(Bundle bundle, LoadReport loaded, Contribution into) {
        BossBarInfo textOnly = null;
        for (BossBarInfo info : BossBarDefinitions.parse(loaded).bars().values()) {
            if (!info.bar() && bundle.namespaces().contains(info.id().namespace())) {
                textOnly = info;
                break;
            }
        }
        if (textOnly == null) {
            return;
        }
        try {
            byte[] blank = Images.png(new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB));
            for (String path : BLANKED) {
                // A pack that ships its own picture there has chosen what a white bar looks like.
                if (!into.has(path)) {
                    into.add(path, blank);
                }
            }
        } catch (IOException e) {
            into.error(textOnly.id().namespace() + "/bossbars", textOnly.id().path(),
                    Messages.get("console.boss-bars.could-not-write-the-empty",
                            "error", e.getMessage()));
        }
    }
}
