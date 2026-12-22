package ai.resourcepack.engine.core.bossbar;

import ai.resourcepack.engine.api.BossBarInfo;
import ai.resourcepack.engine.api.Bundle;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.font.PanelAssets;
import ai.resourcepack.engine.core.pack.Images;
import ai.resourcepack.engine.core.pack.PackContributor;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Draws boss bars' backgrounds into a bundle ({@link #backgrounds}), and
 * blanks the white boss bar's art in a bundle that has a boss bar with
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

    /** Whether {@code bundle} holds a boss bar with boxes, which is enough to need the font's spaces. */
    public static boolean any(Bundle bundle, LoadReport loaded) {
        for (BossBarDefinitions.Bar bar : BossBarDefinitions.parse(loaded).bars().values()) {
            if (bundle.namespaces().contains(bar.info().id().namespace())
                    && bar.lines().stream().anyMatch(line -> line.boxes().size() > 1)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Writes the pieces of every background in {@code bundle} and returns
     * their providers, in codepoint order so the font file is the same bytes
     * for the same content. Called by the font builder, which owns the file.
     *
     * @param shadows whether this server's boss bars draw a shadow under them ({@link BossBarPanel})
     */
    public static List<String> backgrounds(Bundle bundle, LoadReport loaded, Contribution into, boolean shadows) {
        // Several boxes share one background, so by its characters rather than by box.
        Map<Integer, BossBarPanel> panels = new TreeMap<>();
        Map<Integer, ContentId> owners = new TreeMap<>();
        for (BossBarDefinitions.Bar bar : BossBarDefinitions.parse(loaded).bars().values()) {
            ContentId id = bar.info().id();
            if (!bundle.namespaces().contains(id.namespace())) {
                continue;
            }
            for (BossBarDefinitions.Line line : bar.lines()) {
                for (BossBarDefinitions.Box box : line.boxes()) {
                    if (box.panel() != null) {
                        panels.put(box.codepoint(), box.panel());
                        owners.put(box.codepoint(), id);
                    }
                }
            }
        }
        List<String> providers = new ArrayList<>();
        Map<ContentId, Integer> counts = new HashMap<>();
        panels.forEach((codepoint, panel) -> {
            ContentId id = owners.get(codepoint);
            String folder = "font/bossbars/" + id.path() + "/" + counts.merge(id, 1, Integer::sum) + "/";
            try {
                PanelAssets.write(id, "bossbars", folder, shadows ? panel.withShadow() : panel, codepoint, into,
                        providers);
            } catch (IOException e) {
                into.error(id.namespace() + "/bossbars", id.path(),
                        Messages.get("console.boss-bars.could-not-write-its-background", "error", e.getMessage()));
            }
        });
        return providers;
    }

    @Override
    public void contribute(Bundle bundle, LoadReport loaded, Contribution into) {
        BossBarInfo textOnly = null;
        for (BossBarDefinitions.Bar bar : BossBarDefinitions.parse(loaded).bars().values()) {
            BossBarInfo info = bar.info();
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
