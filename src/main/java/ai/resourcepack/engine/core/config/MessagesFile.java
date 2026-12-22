package ai.resourcepack.engine.core.config;

import ai.resourcepack.engine.core.Messages;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The server's own messages.yml: written on first start, read on every start
 * and reload, and brought up to date when a release changes the wording.
 *
 * <p>A release adds messages and rewords some, and an owner's file has to gain
 * both without losing a word of theirs. So what was last written there is kept
 * beside it ({@code cache/messages-shipped.yml}): a line that still reads as it
 * was shipped takes the new wording, and a line the owner changed is theirs for
 * good. The file is laid out again from the jar's, which is what keeps it in
 * its sections, and the one it replaces is kept as {@code messages.yml.old}.
 */
public final class MessagesFile {

    private static final Pattern LINE = Pattern.compile("^( *)([a-z0-9-]+):(?: (.*))?$");

    private MessagesFile() {
    }

    /**
     * Reads the file, writing or updating it first, and puts its wording in
     * use. A file that is not YAML is left alone and the wording already in
     * use stays, so a typo made at a reload does not turn a server English.
     *
     * @param problem told, in words, what could not be done
     */
    public static void load(Path folder, Consumer<String> problem) {
        Path file = folder.resolve(Messages.FILE);
        String shipped = Messages.shipped();
        try {
            if (!Files.exists(file)) {
                write(file, shipped);
                remember(folder, shipped);
                Messages.own(Map.of());
                return;
            }
            String theirs = Files.readString(file, StandardCharsets.UTF_8);
            Map<String, String> wording = Messages.flatten(theirs);
            Path last = remembered(folder);
            String before = Files.exists(last) ? Files.readString(last, StandardCharsets.UTF_8) : "";
            if (!before.equals(shipped)) {
                wording = kept(wording, before.isEmpty() ? Map.of() : Messages.flatten(before));
                String merged = merge(shipped, wording);
                if (!merged.equals(theirs)) {
                    if (!theirs.equals(before)) {
                        Files.copy(file, folder.resolve(Messages.FILE + ".old"), StandardCopyOption.REPLACE_EXISTING);
                    }
                    write(file, merged);
                }
                remember(folder, shipped);
            }
            Messages.own(wording);
        } catch (IOException e) {
            problem.accept(Messages.get("console.config.messages-not-read", "error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            problem.accept(Messages.get("console.config.messages-not-yaml", "error", e.getMessage()));
        }
    }

    /** What of a file is the owner's: everything that is not simply what was last shipped. */
    static Map<String, String> kept(Map<String, String> theirs, Map<String, String> before) {
        Map<String, String> out = new HashMap<>(theirs);
        out.entrySet().removeIf(e -> e.getValue().equals(before.get(e.getKey())));
        return out;
    }

    /** The shipped file with an owner's wording in place of its own, line for line. */
    static String merge(String shipped, Map<String, String> own) {
        StringBuilder out = new StringBuilder();
        Deque<String> path = new ArrayDeque<>();
        for (String line : shipped.split("\n", -1)) {
            Matcher at = LINE.matcher(line);
            if (at.matches()) {
                int depth = at.group(1).length() / 2;
                while (path.size() > depth) {
                    path.removeLast();
                }
                if (at.group(3) == null) {
                    path.addLast(at.group(2));
                } else {
                    String key = String.join(".", path) + (path.isEmpty() ? "" : ".") + at.group(2);
                    String mine = own.get(key);
                    if (mine != null) {
                        line = at.group(1) + at.group(2) + ": " + quoted(mine);
                    }
                }
            }
            out.append(line).append('\n');
        }
        out.setLength(out.length() - 1);
        return out.toString();
    }

    private static String quoted(String text) {
        return '"' + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
                .replace("\t", "\\t").replace("\r", "") + '"';
    }

    private static Path remembered(Path folder) {
        return folder.resolve("cache").resolve("messages-shipped.yml");
    }

    private static void remember(Path folder, String shipped) throws IOException {
        write(remembered(folder), shipped);
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }
}
