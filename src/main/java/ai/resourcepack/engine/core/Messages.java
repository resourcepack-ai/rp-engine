package ai.resourcepack.engine.core;

import ai.resourcepack.engine.core.command.ChatStyle;
import ai.resourcepack.engine.core.serve.PromptText;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every word this plugin says, by key, out of {@code messages.yml}.
 *
 * <p>The English lives in one place, the {@code messages.yml} in the jar, and
 * nowhere in the code: a call names a key and hands over the values its
 * placeholders stand for. A server's own copy (see {@code
 * core.config.MessagesFile}) is laid over it, so a line the owner has not
 * written, or one added since they last looked, is the English one.
 *
 * <pre>Messages.get("commands.content.gave", "amount", amount, "name", id)</pre>
 *
 * <p>In a message:
 *
 * <ul>
 *   <li>{@code {name}} is that value. Braces that name no value of the call
 *       are left exactly as written, which is what lets a message show a
 *       piece of YAML without escaping it.</li>
 *   <li>{@code {count:item|items}} picks a word by a number. Two forms are one
 *       and everything else; three are the East Slavic one, few and many.</li>
 *   <li>Colours, everywhere but under {@code console}: {@code &a}, {@code
 *       &#rrggbb}, MiniMessage, and {@code <accent>}, {@code <body>}, {@code
 *       <error>}, {@code <success>} and {@code <strong>} for the palette in
 *       config.yml. They are read in the message and never in a value, so a
 *       player's name cannot colour a line.</li>
 * </ul>
 *
 * <p>Any thread.
 */
public final class Messages {

    /** The file in the jar, and the name of the server's copy of it. */
    public static final String FILE = "messages.yml";

    private static final String CONSOLE = "console.";

    /** The server's own wording, by key. Only what differs has to be here. */
    private static volatile Map<String, String> own = Map.of();
    private static volatile ChatStyle style = ChatStyle.defaults();
    /** Messages already taken apart. Replaced whole when the wording or the palette changes. */
    private static volatile Map<String, List<Part>> parsed = new ConcurrentHashMap<>();

    private Messages() {
    }

    /** The English, read from the jar the first time anything is said. */
    private static final class English {
        static final Map<String, String> TEXT = flatten(shipped());
    }

    /** The messages.yml in the jar, as written. */
    public static String shipped() {
        try (InputStream in = Messages.class.getResourceAsStream("/" + FILE)) {
            if (in == null) {
                throw new IllegalStateException("The jar is missing " + FILE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Every message in the jar, by key, in the file's order. */
    public static Map<String, String> english() {
        return English.TEXT;
    }

    /**
     * A messages.yml as key to text.
     *
     * @throws IllegalArgumentException when it is not YAML, saying where
     */
    public static Map<String, String> flatten(String yaml) {
        YamlConfiguration file = new YamlConfiguration();
        try {
            file.loadFromString(yaml);
        } catch (InvalidConfigurationException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (String key : file.getKeys(true)) {
            Object value = file.get(key);
            if (value instanceof ConfigurationSection || value == null) {
                continue;
            }
            // A list is a message of several lines.
            out.put(key, value instanceof List<?> lines
                    ? String.join("\n", lines.stream().map(String::valueOf).toList())
                    : String.valueOf(value));
        }
        return out;
    }

    /** Lays a server's own wording over the English. */
    public static void own(Map<String, String> wording) {
        own = Map.copyOf(wording);
        parsed = new ConcurrentHashMap<>();
    }

    /** The palette the colour tags stand for. */
    public static void style(ChatStyle palette) {
        style = palette == null ? ChatStyle.defaults() : palette;
        parsed = new ConcurrentHashMap<>();
    }

    /**
     * A message, with its placeholders filled in.
     *
     * @param values each placeholder's name followed by its value
     */
    public static String get(String key, Object... values) {
        Map<String, List<Part>> cache = parsed;
        List<Part> parts = cache.get(key);
        if (parts == null) {
            parts = parse(key);
            cache.put(key, parts);
        }
        if (parts.size() == 1 && parts.get(0).name == null) {
            return parts.get(0).text;
        }
        StringBuilder out = new StringBuilder();
        for (Part part : parts) {
            Object value = null;
            boolean known = false;
            for (int i = 0; part.name != null && i + 1 < values.length; i += 2) {
                if (part.name.equals(values[i])) {
                    value = values[i + 1];
                    known = true;
                    break;
                }
            }
            if (!known) {
                out.append(part.text);
            } else if (part.forms == null) {
                out.append(value);
            } else {
                out.append(part.forms[form(value, part.forms.length)]);
            }
        }
        return out.toString();
    }

    /** One stretch of a message: words, or a placeholder and how it was written. */
    private record Part(String text, String name, String[] forms) {
    }

    private static List<Part> parse(String key) {
        String text = own.get(key);
        if (text == null) {
            text = English.TEXT.get(key);
        }
        if (text == null) {
            // Only a mistake in the code gets here, and MessagesTest is what
            // catches it. Saying the key beats throwing inside a log line.
            return List.of(new Part(key, null, null));
        }
        if (!key.startsWith(CONSOLE)) {
            text = coloured(text);
        }
        List<Part> parts = new ArrayList<>();
        int from = 0;
        int at = 0;
        while ((at = text.indexOf('{', at)) >= 0) {
            int nameEnd = at + 1;
            while (nameEnd < text.length() && isName(text.charAt(nameEnd))) {
                nameEnd++;
            }
            boolean plain = nameEnd < text.length() && text.charAt(nameEnd) == '}';
            int close = plain ? nameEnd
                    : nameEnd < text.length() && text.charAt(nameEnd) == ':' ? text.indexOf('}', nameEnd) : -1;
            if (nameEnd == at + 1 || close < 0) {
                at++;
                continue;
            }
            if (at > from) {
                parts.add(new Part(text.substring(from, at), null, null));
            }
            parts.add(new Part(text.substring(at, close + 1), text.substring(at + 1, nameEnd),
                    plain ? null : text.substring(nameEnd + 1, close).split("\\|", -1)));
            at = close + 1;
            from = at;
        }
        if (from < text.length() || parts.isEmpty()) {
            parts.add(new Part(text.substring(from), null, null));
        }
        return List.copyOf(parts);
    }

    private static boolean isName(char c) {
        return c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '-';
    }

    /** Which of a word's forms goes with a number. */
    static int form(Object value, int forms) {
        if (forms < 2) {
            return 0;
        }
        double number;
        try {
            number = Math.abs(value instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(value)));
        } catch (NumberFormatException e) {
            return forms - 1;
        }
        if (forms == 2) {
            return number == 1 ? 0 : 1;
        }
        long whole = (long) number;
        long ten = whole % 10;
        long hundred = whole % 100;
        if (whole != number) {
            return 1;
        }
        return ten == 1 && hundred != 11 ? 0 : ten >= 2 && ten <= 4 && (hundred < 12 || hundred > 14) ? 1 : 2;
    }

    private static String coloured(String text) {
        if (text.indexOf('&') < 0 && text.indexOf('<') < 0) {
            return text;
        }
        ChatStyle palette = style;
        return PromptText.toLegacy(text)
                .replace("<accent>", palette.accent()).replace("</accent>", palette.body())
                .replace("<body>", palette.body()).replace("</body>", palette.body())
                .replace("<error>", palette.error()).replace("</error>", palette.body())
                .replace("<success>", palette.success()).replace("</success>", palette.body())
                .replace("<strong>", palette.command()).replace("</strong>", palette.body());
    }
}
