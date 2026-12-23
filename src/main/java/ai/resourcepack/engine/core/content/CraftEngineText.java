package ai.resourcepack.engine.core.content;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * CraftEngine's item text, which is MiniMessage, as the text an RP Engine
 * name or lore line is written in.
 *
 * <p>Colours ({@code <red>}, {@code <#FF8C00>}, {@code <color:#..>}) and the
 * decorations ({@code <bold>}, {@code <i>}, ...) come across as {@code &}
 * codes. Text with more to it (a gradient, a tag that is closed again, a line
 * break, a hover in a message) stays the MiniMessage it is, since that is read
 * here too. The language
 * tags are resolved to their English text where the pack has some:
 * {@code <lang:key>} from its {@code lang:} entries, and {@code <l10n:key>} or
 * {@code <i18n:key>} from its {@code translations:}. A tag that is
 * the other plugin's own, an {@code <image:...>} or a {@code <shift:...>}, is
 * removed, and the ones that changed what the text looks like are named so the
 * caller can warn.
 */
final class CraftEngineText {

    private static final Pattern TAG = Pattern.compile("<(/?)([!a-zA-Z0-9_#.\\-]+)((?::(?:'[^']*'|\"[^\"]*\"|[^>:]*))*)>");

    private static final Map<String, Character> COLOURS = Map.ofEntries(
            Map.entry("black", '0'), Map.entry("dark_blue", '1'), Map.entry("dark_green", '2'),
            Map.entry("dark_aqua", '3'), Map.entry("dark_red", '4'), Map.entry("dark_purple", '5'),
            Map.entry("gold", '6'), Map.entry("gray", '7'), Map.entry("grey", '7'),
            Map.entry("dark_gray", '8'), Map.entry("dark_grey", '8'), Map.entry("blue", '9'),
            Map.entry("green", 'a'), Map.entry("aqua", 'b'), Map.entry("red", 'c'),
            Map.entry("light_purple", 'd'), Map.entry("yellow", 'e'), Map.entry("white", 'f'));

    private static final Map<String, Character> DECORATIONS = Map.ofEntries(
            Map.entry("bold", 'l'), Map.entry("b", 'l'), Map.entry("italic", 'o'), Map.entry("i", 'o'),
            Map.entry("em", 'o'), Map.entry("underlined", 'n'), Map.entry("u", 'n'),
            Map.entry("strikethrough", 'm'), Map.entry("st", 'm'), Map.entry("obfuscated", 'k'),
            Map.entry("obf", 'k'), Map.entry("reset", 'r'));

    /** Tags that only say how text behaves, not what it looks like; dropping them loses nothing visible. */
    private static final Set<String> HARMLESS = Set.of("!i", "!italic", "shadow", "!shadow", "hover", "click",
            "insert", "insertion", "font", "/");

    /** Tags that codes cannot say, or cannot say well. A closing one is here too: a code has no end. */
    private static final Pattern MORE = Pattern.compile("</[a-z#]|<(?:gradient|rainbow|transition|pride|newline|br|key"
            + "|shadow|lang|tr|translate)[:>]", Pattern.CASE_INSENSITIVE);
    private static final Pattern AT_THE_END = Pattern.compile("(?:</[^<>]*>\\s*)+$");
    private static final Pattern CHAT = Pattern.compile("<(?:hover|click|insert|insertion):", Pattern.CASE_INSENSITIVE);

    /** What stays as written in text that stays MiniMessage, beside the colours and decorations. */
    private static final Set<String> KEPT = Set.of("gradient", "rainbow", "transition", "pride", "newline", "br", "key",
            "shadow", "!shadow", "lang", "tr", "translate", "color", "colour", "c");
    private static final Set<String> KEPT_IN_CHAT = Set.of("hover", "click", "insert", "insertion");

    /** The game's own words, which every client has in its own language. */
    private static final Pattern THE_GAMES = Pattern.compile(
            "(?:item|block|entity|effect|enchantment|biome)\\.minecraft\\..+|(?:gui|key)\\..+");

    private CraftEngineText() {
    }

    /** The converted text, and the tags that were removed and changed how it looks. */
    record Converted(String text, Set<String> dropped, Set<String> unresolved) {
    }

    /**
     * @param lookup the English text for a {@code <lang:>}, {@code <l10n:>}
     *               or {@code <i18n:>} key, or null when the pack has none
     */
    static Converted convert(String text, Function<String, String> lookup) {
        return convert(text, lookup, false);
    }

    /** @param chat whether it is a message, where a hover and a click do something */
    static Converted convert(String text, Function<String, String> lookup, boolean chat) {
        Set<String> dropped = new LinkedHashSet<>();
        Set<String> unresolved = new LinkedHashSet<>();
        String current = text;
        // Language text is itself MiniMessage, so it is put in first and the
        // colours converted afterwards, a few rounds deep at most.
        for (int round = 0; round < 4; round++) {
            String expanded = expandLanguage(current, lookup, unresolved);
            if (expanded.equals(current)) break;
            current = expanded;
        }
        // One that closes at the very end ends nothing.
        if (MORE.matcher(AT_THE_END.matcher(current).replaceFirst("")).find() || chat && CHAT.matcher(current).find()) {
            return new Converted(kept(current, chat, dropped), dropped, unresolved);
        }
        StringBuilder out = new StringBuilder();
        Matcher matcher = TAG.matcher(current);
        int last = 0;
        while (matcher.find()) {
            out.append(current, last, matcher.start());
            last = matcher.end();
            boolean closing = !matcher.group(1).isEmpty();
            String name = matcher.group(2).toLowerCase(Locale.ROOT);
            String arguments = matcher.group(3);
            if (closing) {
                continue;
            }
            if (COLOURS.containsKey(name)) {
                out.append('&').append(COLOURS.get(name));
            } else if (name.startsWith("#") && name.length() == 7) {
                out.append(hex(name.substring(1)));
            } else if ((name.equals("color") || name.equals("colour") || name.equals("c")) && !arguments.isEmpty()) {
                String colour = arguments.substring(1).toLowerCase(Locale.ROOT);
                if (COLOURS.containsKey(colour)) out.append('&').append(COLOURS.get(colour));
                else if (colour.startsWith("#") && colour.length() == 7) out.append(hex(colour.substring(1)));
            } else if (DECORATIONS.containsKey(name)) {
                out.append('&').append(DECORATIONS.get(name));
            } else if (!HARMLESS.contains(name) && !name.startsWith("!")) {
                dropped.add(name);
            }
        }
        out.append(current.substring(last));
        return new Converted(out.toString(), dropped, unresolved);
    }

    /** {@code text} as it is, without the tags nothing here reads. */
    private static String kept(String text, boolean chat, Set<String> dropped) {
        StringBuilder out = new StringBuilder();
        Matcher matcher = TAG.matcher(text);
        while (matcher.find()) {
            String name = matcher.group(2).toLowerCase(Locale.ROOT);
            String plain = name.startsWith("!") ? name.substring(1) : name;
            boolean keep = COLOURS.containsKey(name) || DECORATIONS.containsKey(plain) || KEPT.contains(name)
                    || name.matches("#[0-9a-f]{6}") || chat && KEPT_IN_CHAT.contains(name);
            if (!keep && matcher.group(1).isEmpty() && !HARMLESS.contains(name)) {
                dropped.add(name);
            }
            matcher.appendReplacement(out, keep ? Matcher.quoteReplacement(matcher.group()) : "");
        }
        return matcher.appendTail(out).toString();
    }

    private static final Pattern LANGUAGE = Pattern.compile("<(lang|l10n|i18n|tr|translate):([^:>]+)(?::[^>]*)?>");

    private static String expandLanguage(String text, Function<String, String> lookup, Set<String> unresolved) {
        Matcher matcher = LANGUAGE.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(2).replace("'", "").replace("\"", "");
            String value = lookup.apply(key);
            if (value == null && !matcher.group(1).endsWith("n")
                    && THE_GAMES.matcher(key).matches()) {
                value = matcher.group();
            }
            if (value == null) {
                unresolved.add(key);
                value = key;
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** {@code &x&F&F&8&C&0&0}, the legacy spelling of a hex colour Bukkit understands. */
    private static String hex(String rgb) {
        StringBuilder out = new StringBuilder("&x");
        for (char c : rgb.toCharArray()) {
            out.append('&').append(Character.toLowerCase(c));
        }
        return out.toString();
    }
}
