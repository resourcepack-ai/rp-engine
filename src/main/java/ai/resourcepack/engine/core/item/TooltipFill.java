package ai.resourcepack.engine.core.item;

import ai.resourcepack.dialogruntime.DialogGlyphWidths;
import ai.resourcepack.dialogruntime.DialogPlaceholders;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fills the placeholders in a tooltip's live words: {@code {damage}} with an
 * item's own value.
 *
 * <p>A placeholder is a name between braces (letters, digits, underscores), or
 * a name and a CHOICE, {@code {tier?epic:Epic|rare:Rare|Common}}: the entry the
 * value names, the last one when none does, exactly as a dialog's choice.
 *
 * <p>A plain value is drawn by the game in the middle of a line that has to
 * advance the same whatever it says, so it is followed by the same value in a
 * font of negative spaces, one per character of the game's own bitmap font.
 * That only cancels for characters that font has, so any other becomes a
 * {@code ?}; and a value too long for its line would run out of the picture,
 * so it is cut to the room the part gives it and ended with an ellipsis. Both
 * halves are filled by this one function from the same part settings, which is
 * what keeps them the same words.
 *
 * <p>Formatting codes in a value are dropped: the colour is the tooltip's.
 *
 * <p>Free of Bukkit. Studio's tooltip builder carries the same rule, and
 * {@code StudioTooltipsTest} holds the two to one set of cases.
 */
public final class TooltipFill {

    private TooltipFill() {
    }

    /** A value's name: what an item, a definition and a command may set. */
    private static final Pattern VALUE_NAME = Pattern.compile("[A-Za-z0-9_]{1,48}");

    /**
     * A placeholder, as a dialog's: a name, or a name and the entries of a
     * choice. A whole PlaceholderAPI placeholder between the braces is matched
     * too, so that it is one token here as it is everywhere else, and never
     * answered: a tooltip belongs to an item, not to whoever is looking at it.
     */
    private static final Pattern PLACEHOLDER = Pattern.compile(
            "\\{([A-Za-z0-9_]{1,48}|%[A-Za-z0-9]+_(?:[^\\s%{}\\\\\\x22]|\\{[^\\s%{}\\\\\\x22]{1,64}\\}){1,200}%)(?:\\?([^{}]*))?\\}");

    private static final Pattern LEGACY = Pattern.compile("§.?");

    private static final int ELLIPSIS = 0x2026;
    /** What a space in a live value is written as: the live fonts make it exactly as wide as a space. */
    private static final int LIVE_SPACE = 0x00A0;

    /** Whether {@code name} can be a value's name. */
    public static boolean isName(String name) {
        return name != null && VALUE_NAME.matcher(name).matches();
    }

    /** Every name some words hold, in order, once each: plain placeholders and choices alike. */
    public static List<String> names(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.indexOf('{') < 0) {
            return out;
        }
        Matcher m = PLACEHOLDER.matcher(text);
        while (m.find()) {
            if (isName(m.group(1)) && !out.contains(m.group(1))) {
                out.add(m.group(1));
            }
        }
        return out;
    }

    /** The longest value kept, in characters: far more than any line has room for. */
    static final int MAX_VALUE = 256;

    /**
     * A stack's own values as one string, for its persistent data: a line
     * each, {@code name=value}. A value holds no line break ({@link #clean}).
     */
    public static String encode(java.util.Map<String, String> values) {
        StringBuilder out = new StringBuilder();
        for (java.util.Map.Entry<String, String> entry : values.entrySet()) {
            if (!isName(entry.getKey()) || entry.getValue() == null) {
                continue;
            }
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(entry.getKey()).append('=').append(stored(entry.getValue()));
        }
        return out.toString();
    }

    /** {@link #encode} read back; anything that is not a line of it is skipped. */
    public static java.util.Map<String, String> decode(String stored) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        if (stored == null || stored.isEmpty()) {
            return out;
        }
        for (String line : stored.split("\n")) {
            int equals = line.indexOf('=');
            if (equals > 0 && isName(line.substring(0, equals))) {
                out.put(line.substring(0, equals), line.substring(equals + 1));
            }
        }
        return out;
    }

    /** A value as it is kept: clean, and no longer than {@link #MAX_VALUE}. */
    public static String stored(String value) {
        String clean = clean(value);
        return clean.length() <= MAX_VALUE ? clean : clean.substring(0, clean.offsetByCodePoints(0, clean.codePointCount(0, MAX_VALUE)));
    }

    /** A part's words with every placeholder {@code lookup} answers filled in; one it does not is left as written. */
    public static String fill(ItemTooltip.Part part, Function<String, Optional<String>> lookup) {
        String text = part.text();
        if (text.indexOf('{') < 0) {
            return text;
        }
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder(text.length() + 16);
        int at = 0;
        while (m.find()) {
            Optional<String> value = isName(m.group(1)) ? lookup.apply(m.group(1)).map(TooltipFill::clean) : Optional.empty();
            String shown;
            if (m.group(2) != null) {
                shown = DialogPlaceholders.choose(m.group(2), value).orElse(null);
            } else {
                shown = value.map(v -> fit(v, Math.max(0, part.room()), part.scale(), part.measureBold())).orElse(null);
            }
            if (shown != null) {
                out.append(text, at, m.start()).append(shown);
                at = m.end();
            }
        }
        return out.append(text, at, text.length()).toString();
    }

    /** A value with no formatting codes and no control characters. */
    static String clean(String value) {
        String plain = LEGACY.matcher(value).replaceAll("");
        StringBuilder out = new StringBuilder(plain.length());
        for (int i = 0; i < plain.length(); i++) {
            char c = plain.charAt(i);
            if (c >= ' ' && c != 0x7f) {
                out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * A value as live words draw it: every space a no-break space, every
     * character the game's bitmap font lacks a {@code ?}, and the whole cut
     * short, ending in an ellipsis, when it would move the pen further than
     * {@code room} pixels.
     */
    static String fit(String value, int room, int scale, boolean bold) {
        int[] codepoints = value.codePoints()
                .map(cp -> cp == ' ' || cp == LIVE_SPACE ? LIVE_SPACE : DialogGlyphWidths.covers(cp) ? cp : '?')
                .toArray();
        int total = 0;
        for (int cp : codepoints) {
            total += advance(cp, scale, bold);
        }
        StringBuilder out = new StringBuilder(value.length());
        if (total <= room) {
            for (int cp : codepoints) {
                out.appendCodePoint(cp);
            }
            return out.toString();
        }
        int ellipsis = advance(ELLIPSIS, scale, bold);
        int used = 0;
        for (int cp : codepoints) {
            int advance = advance(cp, scale, bold);
            if (used + advance + ellipsis > room) {
                break;
            }
            out.appendCodePoint(cp);
            used += advance;
        }
        if (used + ellipsis <= room) {
            out.appendCodePoint(ELLIPSIS);
        }
        return out.toString();
    }

    /** How far a character moves the pen: a no-break space as the space it stands for, an unknown one nothing. */
    private static int advance(int codepoint, int scale, boolean bold) {
        return Math.max(0, DialogGlyphWidths.advance(codepoint == LIVE_SPACE ? ' ' : codepoint, scale, bold));
    }
}
