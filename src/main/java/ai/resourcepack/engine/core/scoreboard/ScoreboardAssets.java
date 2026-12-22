package ai.resourcepack.engine.core.scoreboard;

import ai.resourcepack.engine.api.Bundle;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.font.PanelAssets;
import ai.resourcepack.engine.core.pack.PackContributor.Contribution;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Draws each scoreboard's panel into a bundle, and says which font providers
 * its pieces need. Called by the font builder, which owns the one font file
 * they go in.
 *
 * <p>The pieces are written under {@code textures/font/}, which is where the
 * pack optimiser is told to leave a picture's faint and clear pixels alone;
 * both matter here (see {@link ScoreboardPanel}).
 */
public final class ScoreboardAssets {

    private ScoreboardAssets() {
    }

    /** Whether {@code bundle} holds any scoreboard, which is enough to need the font's spaces. */
    public static boolean any(Bundle bundle, LoadReport loaded) {
        for (ScoreboardDefinitions.Board board : ScoreboardDefinitions.parse(loaded).boards().values()) {
            if (bundle.namespaces().contains(board.info().id().namespace())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Writes the pieces of every panel in {@code bundle} and returns their
     * providers, in codepoint order so the font file is the same bytes for the
     * same content.
     */
    public static List<String> contribute(Bundle bundle, LoadReport loaded, Contribution into) {
        List<ScoreboardDefinitions.Board> boards = new ArrayList<>(ScoreboardDefinitions.parse(loaded).boards().values());
        boards.sort(Comparator.comparingInt(ScoreboardDefinitions.Board::codepoint));
        List<String> providers = new ArrayList<>();
        for (ScoreboardDefinitions.Board board : boards) {
            ContentId id = board.info().id();
            ScoreboardPanel panel = board.panel();
            if (panel == null || !bundle.namespaces().contains(id.namespace())) {
                continue;
            }
            try {
                PanelAssets.write(id, "scoreboards", "font/scoreboards/" + id.path() + "/", panel, board.codepoint(),
                        into, providers);
            } catch (IOException e) {
                into.error(id.namespace() + "/scoreboards", id.path(),
                        Messages.get("console.scoreboards.could-not-write-its-background",
                                "error", e.getMessage()));
            }
        }
        return providers;
    }
}
