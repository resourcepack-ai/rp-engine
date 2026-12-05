package ai.resourcepack.engine.core;

import ai.resourcepack.engine.core.serve.PromptText;
import ai.resourcepack.engine.core.textfx.TextEffectCatalogue;

/**
 * Authored text as the legacy string Bukkit takes: MiniMessage tags,
 * {@code &} codes, {@code &#rrggbb} and {@code &x} hex (see
 * {@link PromptText}), then Text Effects ({@code <fx:fire>}).
 *
 * <p>The colours go first because an effect is written as the exact
 * {@code §x} colour the pack's shader matches on, and nothing may touch it
 * after. Icons are not done here: a caller that draws them does them last,
 * since each hands back the colour in force before it.
 */
public final class TextColours {

    private TextColours() {
    }

    /** {@code text} coloured; null or empty in, empty out. */
    public static String colour(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return TextEffectCatalogue.formatInstalled(PromptText.toLegacy(text));
    }
}
