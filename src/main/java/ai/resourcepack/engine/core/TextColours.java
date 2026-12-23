package ai.resourcepack.engine.core;

import ai.resourcepack.common.text.MiniText;
import ai.resourcepack.engine.core.serve.PromptText;
import ai.resourcepack.engine.core.textfx.TextEffectCatalogue;

import java.util.regex.Pattern;

/**
 * Authored text as the legacy string Bukkit takes: MiniMessage tags,
 * {@code &} codes, {@code &#rrggbb} and {@code &x} hex (see
 * {@link PromptText}), then Text Effects ({@code <fx:fire>}).
 *
 * <p>The colours go first because an effect is written as the exact
 * {@code §x} colour the pack's shader matches on, and nothing may touch it
 * after. This is for text that may already have a player's words in it, and
 * reads only what colours it; {@link AuthoredText} is the one that also reads
 * a hover, a click or a translation. Icons are not done here: a caller that draws them does them last,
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
        return TextEffectCatalogue.formatInstalled(PromptText.toLegacy(
                text.indexOf('<') >= 0 && MINIMESSAGE_ONLY.matcher(text).find() ? MiniText.styled(text, WHOLE) : text));
    }

    /** Colour tags {@link PromptText} does not know, or knows less of than MiniMessage does. */
    private static final Pattern MINIMESSAGE_ONLY = Pattern.compile(
            "<(?:transition:|pride[:>]|rainbow:|gradient>|gradient:[^<>]*:-?[0-9.]+>)", Pattern.CASE_INSENSITIVE);

    /** What is kept whole through it: a placeholder, an icon, a Text Effect's tag. */
    private static final Pattern WHOLE = Pattern.compile(
            "\\{[^{}]*}|%[^%\\s<>]+%|:[a-z0-9_.-]+:[a-z0-9_./-]+:|</?fx[^<>]*>", Pattern.CASE_INSENSITIVE);
}
