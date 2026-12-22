package ai.resourcepack.engine.core.config;

import ai.resourcepack.engine.core.Messages;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MessagesFileTest {

    private static final String KEY = "players.emotes.stopped";

    @TempDir
    Path folder;

    private final List<String> problems = new ArrayList<>();

    @AfterEach
    void english() {
        Messages.own(Map.of());
    }

    private Path file() {
        return folder.resolve("messages.yml");
    }

    private void load() {
        MessagesFile.load(folder, problems::add);
    }

    /** Pretends the last start was an older release, whose file read {@code shipped}. */
    private void lastShipped(String shipped) throws IOException {
        Files.createDirectories(folder.resolve("cache"));
        Files.writeString(folder.resolve("cache/messages-shipped.yml"), shipped);
    }

    @Test
    void theFirstStartWritesTheFile() throws IOException {
        load();
        assertEquals(Messages.shipped(), Files.readString(file()));
        assertEquals("Stopped.", Messages.get(KEY));
        assertEquals(List.of(), problems);
    }

    @Test
    void anOwnersWordingIsReadAndTheFileIsLeftAsTheyWroteIt() throws IOException {
        load();
        String theirs = "# mine\n" + Files.readString(file()).replace("stopped: \"Stopped.\"\n    usage-from", "stopped: \"Fertig.\"\n    usage-from");
        Files.writeString(file(), theirs);
        load();
        assertEquals("Fertig.", Messages.get(KEY));
        assertEquals(theirs, Files.readString(file()));
    }

    @Test
    void anUpdateBringsNewWordingAndKeepsTheOwners() throws IOException {
        // Last release had no "Not in water.", and said "Not flying."
        String before = Messages.shipped()
                .replace("    not-in-water: \"Not in water.\"\n", "")
                .replace("\"Not while flying.\"", "\"Not flying.\"");
        assertFalse(before.contains("not-in-water:"));
        lastShipped(before);
        String theirs = before.replace("stopped: \"Stopped.\"\n    usage-from", "stopped: 'Say \"stop\" \\o/'\n    usage-from");
        Files.writeString(file(), theirs);
        load();
        assertEquals("Say \"stop\" \\o/", Messages.get(KEY));
        assertEquals("Not while flying.", Messages.get("players.emotes.not-while-flying"));
        assertEquals("Not in water.", Messages.get("players.emotes.not-in-water"));
        Map<String, String> now = Messages.flatten(Files.readString(file()));
        Map<String, String> expected = new LinkedHashMap<>(Messages.english());
        expected.put(KEY, "Say \"stop\" \\o/");
        assertEquals(expected, now);
        assertEquals(theirs, Files.readString(folder.resolve("messages.yml.old")));
    }

    @Test
    void aFileNobodyTouchedIsReplacedWithoutACopy() throws IOException {
        String before = Messages.shipped().replace("stopped: \"Stopped.\"\n    usage-from", "stopped: \"Stop.\"\n    usage-from");
        lastShipped(before);
        Files.writeString(file(), before);
        load();
        assertEquals(Messages.shipped(), Files.readString(file()));
        assertFalse(Files.exists(folder.resolve("messages.yml.old")));
    }

    @Test
    void aFileThatIsNotYamlIsLeftAloneAndTheWordingStays() throws IOException {
        load();
        Files.writeString(file(), Files.readString(file()).replace("stopped: \"Stopped.\"\n    usage-from", "stopped: \"Fertig.\"\n    usage-from"));
        load();
        Files.writeString(file(), "players: [oops\n  x: \"");
        load();
        assertEquals("Fertig.", Messages.get(KEY));
        assertEquals("players: [oops\n  x: \"", Files.readString(file()));
        assertEquals(1, problems.size());
        assertTrue(problems.get(0).contains("messages.yml is not valid YAML"), problems.get(0));
    }

    /** Every line of the shipped file is one the merge can find, and nothing else moves. */
    @Test
    void everyMessageCanBeTheOwners() {
        assertEquals(Messages.shipped(), MessagesFile.merge(Messages.shipped(), Map.of()));
        Map<String, String> own = new LinkedHashMap<>();
        Messages.english().forEach((key, text) -> own.put(key, "é \"" + text + "\" \\ '"));
        assertEquals(own, Messages.flatten(MessagesFile.merge(Messages.shipped(), own)));
    }
}
