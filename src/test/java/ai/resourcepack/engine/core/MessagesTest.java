package ai.resourcepack.engine.core;

import ai.resourcepack.engine.api.ContentKind;
import ai.resourcepack.engine.api.Feature;
import ai.resourcepack.engine.core.command.ChatStyle;
import ai.resourcepack.engine.core.version.Compatibility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Holds the code and messages.yml together: nothing in the compiler knows
 * that a key names a message or that a placeholder is in it.
 */
class MessagesTest {

    private static final Pattern KEY = Pattern.compile("\"((?:players|commands|help|console)\\.[a-z0-9.-]*[a-z0-9])\"");
    private static final Pattern CALL = Pattern.compile("Messages\\.get\\(\\s*\"([a-z0-9.-]+)\"");
    private static final Pattern NAME = Pattern.compile("\\G,\\s*\"([a-z0-9-]+)\"\\s*(?=,)");

    @AfterEach
    void english() {
        Messages.own(Map.of());
        Messages.style(null);
    }

    @Test
    void everyKeyInTheCodeIsAMessageAndEveryMessageIsUsed() throws IOException {
        TreeSet<String> used = new TreeSet<>();
        for (String source : sources()) {
            Matcher key = KEY.matcher(source);
            while (key.find()) {
                used.add(key.group(1));
            }
        }
        for (Feature feature : Feature.values()) {
            String key = "console.features." + feature.name().toLowerCase(Locale.ROOT).replace('_', '-');
            used.add(key);
            used.add(key + "-without");
        }
        for (ContentKind kind : ContentKind.values()) {
            used.add("commands.general.kind-" + kind.name().toLowerCase(Locale.ROOT).replace('_', '-'));
        }
        TreeSet<String> missing = new TreeSet<>(used);
        missing.removeAll(Messages.english().keySet());
        assertEquals(new TreeSet<String>(), missing, "said by the code and not in messages.yml");
        TreeSet<String> idle = new TreeSet<>(Messages.english().keySet());
        idle.removeAll(used);
        assertEquals(new TreeSet<String>(), idle, "in messages.yml and said by nothing");
    }

    @Test
    void everyValueHandedOverHasAPlaceInItsMessage() throws IOException {
        List<String> wrong = new ArrayList<>();
        for (String source : sources()) {
            Matcher call = CALL.matcher(source);
            while (call.find()) {
                String text = Messages.english().get(call.group(1));
                for (String name : names(source, call.end())) {
                    if (text != null && !text.contains("{" + name + "}") && !text.contains("{" + name + ":")) {
                        wrong.add(call.group(1) + " is given " + name);
                    }
                }
            }
        }
        assertEquals(List.of(), wrong);
    }

    /** The names in a call's arguments: every other one, at the call's own depth. */
    private static List<String> names(String source, int from) {
        List<String> names = new ArrayList<>();
        int depth = 0;
        int commas = 0;
        boolean quoted = false;
        for (int i = from; i < source.length(); i++) {
            char c = source.charAt(i);
            if (quoted) {
                if (c == '\\') i++;
                else if (c == '"') quoted = false;
                continue;
            }
            if (c == ',' && depth == 0 && commas++ % 2 == 0) {
                Matcher name = NAME.matcher(source);
                if (name.find(i)) {
                    names.add(name.group(1));
                    i = name.end() - 1;
                    continue;
                }
            }
            if (c == '"') quoted = true;
            else if (c == '\'') i += source.charAt(i + 1) == '\\' ? 3 : 2;
            else if (c == '(' || c == '{' || c == '[') depth++;
            else if ((c == ')' || c == '}' || c == ']') && depth-- == 0) break;
        }
        return names;
    }

    private static List<String> sources() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            List<String> out = new ArrayList<>();
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                out.add(Files.readString(file));
            }
            assertTrue(out.size() > 100, "the sources are not where this test looks");
            return out;
        }
    }

    /** The API states a feature's words in English; the file is what a server sees. */
    @Test
    void theFeaturesReadAsTheApiSaysThem() {
        for (Feature feature : Feature.values()) {
            assertEquals(feature.label(), Compatibility.label(feature));
            assertEquals(feature.without(), Compatibility.without(feature));
        }
    }

    @Test
    void theConsoleIsLeftAloneByColours() {
        Messages.own(Map.of("console.version.x", "write &a or <red>", "players.x.x", "&cno <accent>{name}</accent>"));
        assertEquals("write &a or <red>", Messages.get("console.version.x"));
        ChatStyle style = ChatStyle.defaults();
        String said = Messages.get("players.x.x", "name", "&a<red>Bob");
        assertTrue(said.endsWith("no " + style.accent() + "&a<red>Bob" + style.body()), said);
        assertTrue(said.startsWith("§"), said);
    }

    @Test
    void bracesThatNameNoValueAreText() {
        Messages.own(Map.of("console.x", "{name}: try {idle: walk, color: RED} or {other}, not ${{name}}"));
        assertEquals("cow: try {idle: walk, color: RED} or {other}, not ${cow}", Messages.get("console.x", "name", "cow"));
    }

    @Test
    void aNumberPicksItsWord() {
        Messages.own(Map.of("console.two", "{count} {count:item|items}", "console.three", "{count:предмет|предмета|предметов}"));
        assertEquals("1 item", Messages.get("console.two", "count", 1));
        assertEquals("0 items", Messages.get("console.two", "count", 0));
        assertEquals("предмет", Messages.get("console.three", "count", 21));
        assertEquals("предмета", Messages.get("console.three", "count", 3L));
        assertEquals("предметов", Messages.get("console.three", "count", 11));
        assertEquals("предметов", Messages.get("console.three", "count", 112));
    }

    @Test
    void whatAnOwnerDidNotWriteIsEnglish() {
        Messages.own(Map.of("players.emotes.stopped", "Gestoppt."));
        assertEquals("Gestoppt.", Messages.get("players.emotes.stopped"));
        assertEquals("Not in water.", Messages.get("players.emotes.not-in-water"));
    }

    @Test
    void aListIsAMessageOfSeveralLines() {
        assertEquals(Map.of("a.b", "one\ntwo"), Messages.flatten("a:\n  b:\n  - one\n  - two\n"));
    }
}
