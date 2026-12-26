package ai.resourcepack.engine.core.edit;

import ai.resourcepack.common.text.MiniText;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.DefinitionNode;
import ai.resourcepack.engine.api.DialogInfo;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.dialog.DialogDefinitions;
import ai.resourcepack.engine.core.dialog.DialogLinks;
import ai.resourcepack.engine.core.pack.PackBuilder;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * {@code /rp edit} on a dialog: one of a content folder's dialogs, opened in
 * Studio's dialog editor and written back.
 *
 * <p>What the editor makes is a picture and the game's JSON over it, so it does
 * not go back into the YAML it came from. It goes into a folder of its own,
 * {@code dialogs/<name>.studio/}:
 *
 * <ul>
 *   <li>{@code document.json}: the editor's document, which the next
 *       {@code /rp edit} opens.</li>
 *   <li>{@code pages/}: each page's JSON, and {@code pages.yml} defining every
 *       page after the first.</li>
 *   <li>{@code pack/}: what draws it, which {@link PackBuilder} adds to the
 *       pack.</li>
 * </ul>
 *
 * <p>The dialog's own entry stays in the author's file, under the id it had,
 * and becomes a {@code json:} one naming the first page. The folder is replaced
 * whole on every Send. An entry written by hand is kept above the new one as
 * comments, since its words are somebody's and the drawing cannot be read back
 * into them.
 */
final class EditDialogs {

    private static final String DOCUMENT = "document.json";
    private static final String PACK = "pack/";
    private static final Pattern PAGE = Pattern.compile("[a-z0-9_.-]{1,64}");
    /** A colour from outside the sixteen, as the server's own text spells it. */
    private static final Pattern HEX = Pattern.compile("§x§(.)§(.)§(.)§(.)§(.)§(.)");

    private EditDialogs() {
    }

    // ---- out ----------------------------------------------------------------

    /**
     * The dialog an id belongs to: itself, or, for a later page of one the
     * editor drew ({@code shop.ranks}), the dialog it is a page of.
     */
    static ContentId dialogOf(Path packDir, ContentId id) {
        String key = id.path();
        while (true) {
            if (Files.isRegularFile(packDir.resolve(folder(key)).resolve(DOCUMENT))) {
                return ContentId.of(id.namespace(), key).orElse(id);
            }
            int dot = key.lastIndexOf('.');
            if (dot <= 0) {
                return id;
            }
            key = key.substring(0, dot);
        }
    }

    static EditTarget open(Path packDir, ContentId id, EditWire.Open request) throws EditException {
        String key = id.path();
        Path file = file(packDir, key);
        DefinitionNode entry = file == null ? null : entry(file, key);
        if (entry == null) {
            throw new EditException(Messages.get("commands.editor.could-not-find-dialog",
                    "path", key, "file", packDir.getFileName()));
        }
        EditWire.Dialog dialog = new EditWire.Dialog();
        dialog.key = key;
        dialog.path = folder(key);
        Path document = packDir.resolve(dialog.path).resolve(DOCUMENT);
        if (entry.has("json")) {
            if (!Files.isRegularFile(document)) {
                throw new EditException(Messages.get("commands.editor.dialog-has-no-document", "id", id));
            }
            dialog.spec = object(document);
        } else {
            // Written by hand, or put back by hand since the editor drew it:
            // either way the YAML is what the server shows.
            dialog.written = written(entry, key);
        }
        request.dialog = dialog;
        return new EditTarget(id, packDir, request, file);
    }

    /** What a YAML dialog says, read by the rules {@link DialogDefinitions} loads it by. */
    static EditWire.WrittenDialog written(DefinitionNode entry, String key) {
        EditWire.WrittenDialog out = new EditWire.WrittenDialog();
        out.title = words(entry.string("title").or(() -> entry.string("name")).orElse(key));
        out.body = entry.strings("body").stream().map(EditDialogs::words).toList();
        out.columns = entry.integer("columns").orElse(null);
        out.canCloseWithEscape = entry.bool("can_close_with_escape").orElse(null);
        out.after = DialogDefinitions.after(entry.string("after").orElse("seamless"));
        out.hideButton = entry.bool("hide-button").orElse(null);
        out.command = entry.string("command").orElse(null);
        out.permission = entry.string("permission").orElse(null);
        DialogInfo.QuickAction quick = DialogDefinitions.quickAction(entry, "", "", new ArrayList<>());
        if (quick != null) {
            out.quickAction = new EditWire.WrittenQuickAction();
            out.quickAction.launcher = quick.launcher();
            out.quickAction.label = quick.label();
        }
        out.buttons = new ArrayList<>();
        for (DefinitionNode node : entry.nodes("buttons")) {
            EditWire.WrittenButton button = new EditWire.WrittenButton();
            button.label = words(node.string("label").orElse("Ok"));
            button.tooltip = node.string("tooltip").map(EditDialogs::words).orElse(null);
            button.width = node.integer("width").orElse(null);
            action(node, button);
            out.buttons.add(button);
        }
        return out;
    }

    private static void action(DefinitionNode node, EditWire.WrittenButton button) {
        for (String[] kind : new String[][] {{"console", "console_command"}, {"command", "run_command"},
                {"suggest", "suggest_command"}, {"url", "open_url"}, {"copy", "copy_to_clipboard"},
                {"dialog", "show_dialog"}}) {
            List<String> value = node.strings(kind[0]);
            if (!value.isEmpty()) {
                button.action = kind[1];
                button.value = String.join("\n", value);
                return;
            }
        }
    }

    /** Words as the editor reads them: MiniMessage colours as {@code &} codes, everything else as written. */
    static String words(String written) {
        if (!MiniText.tagged(written)) {
            return written;
        }
        String legacy = MiniText.legacy(MiniText.parse(written));
        return HEX.matcher(legacy).replaceAll("&#$1$2$3$4$5$6").replace('§', '&');
    }

    // ---- back ---------------------------------------------------------------

    static void apply(EditTarget target, EditWire.Pull pull, Map<String, byte[]> files, EditApply.Applied applied)
            throws EditException {
        EditWire.Dialog sent = target.request.dialog;
        EditWire.Dialog dialog = pull.dialog;
        String key = sent.key;
        if (dialog == null || dialog.spec == null || dialog.built == null || dialog.built.isEmpty()
                || !key.equals(dialog.key) || !sent.path.equals(dialog.path)) {
            throw new EditException(Messages.get("commands.editor.dialog-not-sent"));
        }

        // Everything is checked before anything is written.
        Map<String, JsonObject> pages = new LinkedHashMap<>();
        for (JsonObject page : dialog.built) {
            String id = page == null ? null : string(page, "id");
            boolean ours = id != null && (pages.isEmpty() ? id.equals(key)
                    : id.startsWith(key + ".") && PAGE.matcher(id.substring(key.length() + 1)).matches());
            if (!ours || !page.has("json") || !page.get("json").isJsonObject() || pages.put(id, page) != null) {
                throw new EditException(Messages.get("commands.editor.dialog-not-sent"));
            }
        }
        for (String path : files.keySet()) {
            if (!path.startsWith(PACK)) {
                throw new EditException(Messages.get("commands.editor.editor-sent-a-file-this", "path", path));
            }
        }
        String text = read(target.dialogFile);
        int[] range = YamlBlocks.find(text, key);
        DefinitionNode before = entry(target.dialogFile, key);
        if (range == null || before == null) {
            throw new EditException(Messages.get("commands.editor.no-longer-in-so-it",
                    "vehicle-key", key, "file", target.dialogFile.getFileName()));
        }
        Set<String> ranBefore = consoleBefore(target.dialogFile, target.packDir.resolve(sent.path), key);

        Map<String, byte[]> out = new LinkedHashMap<>();
        out.put(DOCUMENT, bytes(dialog.spec.toString()));
        StringBuilder later = new StringBuilder("# Written by /rp edit. Each entry is a page of the dialog.\n");
        String first = null;
        for (Map.Entry<String, JsonObject> page : pages.entrySet()) {
            String id = page.getKey();
            out.put("pages/" + id + ".json", bytes(page.getValue().get("json").toString()));
            String json = target.namespace + "/" + sent.path + "/pages/" + id + ".json";
            // The first page keeps the name its author gave it; Studio's is the id's.
            String name = first == null ? before.string("name").orElse(key) : string(page.getValue(), "name");
            String block = definition(id, name, json, page.getValue(), first == null ? vars(before) : Map.of());
            if (first == null) {
                first = block;
            } else {
                later.append('\n').append(block).append('\n');
            }
        }
        if (pages.size() > 1) {
            out.put("pages.yml", bytes(later.toString()));
        }
        out.putAll(files);
        replaceFolder(target, sent.path, out);

        String block = before.has("json") ? first : kept(text, range, key) + first;
        String updated = YamlBlocks.replace(text, key, block);
        if (before.has("json")) {
            // An exported dialog's other pages are entries beside it, and are
            // now in pages.yml.
            for (String other : entries(target.dialogFile).keys()) {
                if (other.startsWith(key + ".")
                        && entries(target.dialogFile).node(other).map(node -> node.has("json")).orElse(false)) {
                    updated = YamlBlocks.remove(updated, other);
                }
            }
        }
        EditApply.writeAbsolute(target.dialogFile, bytes(updated));

        applied.written.add(target.packDir.relativize(target.dialogFile).toString().replace('\\', '/'));
        out.keySet().forEach(path -> applied.written.add(sent.path + "/" + path));
        for (JsonObject page : pages.values()) {
            for (String command : consoleCommands(page)) {
                if (!ranBefore.contains(command) && !applied.consoleCommands.contains(command)) {
                    applied.consoleCommands.add(command);
                }
            }
        }
    }

    /** One page's definition, with what a push sends beside its JSON. */
    private static String definition(String id, String called, String json, JsonObject page, Map<String, List<String>> kept) {
        StringBuilder out = new StringBuilder(quote(id)).append(":\n");
        line(out, "name", called);
        line(out, "json", json);
        line(out, "command", string(page, "command"));
        line(out, "permission", string(page, "permission"));

        Map<String, Set<String>> vars = new LinkedHashMap<>();
        kept.forEach((name, values) -> vars.put(name, new LinkedHashSet<>(values)));
        for (JsonObject var : objects(page, "vars")) {
            Set<String> values = vars.computeIfAbsent(String.valueOf(string(var, "name")), name -> new LinkedHashSet<>());
            if (var.get("values") instanceof JsonArray array) {
                array.forEach(value -> values.add(value.getAsString()));
            }
        }
        if (!vars.isEmpty()) {
            out.append("  vars:\n");
            vars.forEach((name, values) -> out.append("    ").append(quote(name)).append(": [")
                    .append(String.join(", ", values.stream().map(EditDialogs::quote).toList())).append("]\n"));
        }
        List<JsonObject> commands = objects(page, "consoleCommands");
        if (!commands.isEmpty()) {
            out.append("  console-commands:\n");
            for (JsonObject command : commands) {
                out.append("    ").append(quote(string(command, "key"))).append(": ")
                        .append(quote(string(command, "command"))).append('\n');
            }
        }
        if (page.has("closeAfterClick") && page.get("closeAfterClick").getAsBoolean()) {
            out.append("  close-after-click: true\n");
        }
        if (page.get("quickAction") instanceof JsonObject quick) {
            boolean launcher = quick.has("launcher") && quick.get("launcher").getAsBoolean();
            out.append("  quick-action:\n    mode: ").append(launcher ? "launcher" : "direct").append('\n');
            if (string(quick, "label") != null) {
                out.append("    label: ").append(quote(string(quick, "label"))).append('\n');
            }
        }
        if (page.get("clickSound") instanceof JsonObject sound) {
            out.append("  click-sound: { ").append(sound(sound)).append(" }\n");
        }
        List<JsonObject> sounds = objects(page, "clickSounds");
        if (!sounds.isEmpty()) {
            out.append("  click-sounds:\n");
            for (JsonObject sound : sounds) {
                out.append("    - { command: ").append(quote(string(sound, "command"))).append(", ")
                        .append(sound(sound)).append(" }\n");
            }
        }
        return out.substring(0, out.length() - 1);
    }

    private static String sound(JsonObject sound) {
        StringBuilder out = new StringBuilder("sound: ").append(quote(string(sound, "sound")));
        for (String number : new String[] {"volume", "pitch"}) {
            if (sound.has(number)) {
                out.append(", ").append(number).append(": ").append(sound.get(number).getAsDouble());
            }
        }
        return out.toString();
    }

    private static void line(StringBuilder out, String key, String value) {
        if (value != null && !value.isEmpty()) {
            out.append("  ").append(key).append(": ").append(quote(value)).append('\n');
        }
    }

    private static String quote(String value) {
        return VehicleYaml.quote(value == null ? "" : value);
    }

    /** The entry somebody wrote, as comments to go above what replaces it. */
    private static String kept(String text, int[] range, String key) {
        String[] lines = text.split("\n", -1);
        StringBuilder out = new StringBuilder("# ").append(Messages.get("console.editor.dialog-as-written", "id", key)).append('\n');
        for (int i = range[0]; i < range[1]; i++) {
            String line = lines[i].stripTrailing();
            if (!line.isEmpty()) {
                out.append("# ").append(line).append('\n');
            }
        }
        return out.toString();
    }

    /** The settings an entry declares: a command written by hand may set one the editor knows nothing of. */
    private static Map<String, List<String>> vars(DefinitionNode entry) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        entry.node("vars").ifPresent(vars -> {
            for (String name : vars.keys()) {
                Object raw = vars.raw(name);
                List<String> values = new ArrayList<>();
                for (Object value : raw instanceof List<?> list ? list : raw == null ? List.of() : List.of(raw)) {
                    // An unquoted on or off is a boolean to YAML.
                    values.add(value instanceof Boolean flag ? (flag ? "on" : "off") : String.valueOf(value));
                }
                out.put(name, values);
            }
        });
        return out;
    }

    // ---- what the console runs ----------------------------------------------

    /** The commands a built page has the console run, one line each. */
    private static List<String> consoleCommands(JsonObject page) {
        String json = page.get("json").toString();
        List<String> out = new ArrayList<>();
        for (JsonObject command : objects(page, "consoleCommands")) {
            String text = string(command, "command");
            // The same list holds what `rp run` has the PLAYER run.
            if (text != null && json.contains(DialogLinks.consoleClick(string(command, "key")))) {
                out.addAll(List.of(text.split("\n")));
            }
        }
        return out;
    }

    /** Every console command the dialog had before this edit, by hand or drawn. */
    private static Set<String> consoleBefore(Path file, Path folder, String key) {
        Set<String> out = new LinkedHashSet<>();
        for (Path source : List.of(file, folder.resolve("pages.yml"))) {
            DefinitionNode all;
            try {
                all = Files.isRegularFile(source) ? entries(source) : DefinitionNode.empty();
            } catch (EditException e) {
                continue;
            }
            for (String name : all.keys()) {
                if (!name.equals(key) && !name.startsWith(key + ".")) {
                    continue;
                }
                DefinitionNode entry = all.node(name).orElse(DefinitionNode.empty());
                entry.node("console-commands").ifPresent(commands -> commands.keys().forEach(id ->
                        commands.string(id).ifPresent(text -> out.addAll(List.of(text.split("\n"))))));
                for (DefinitionNode button : entry.nodes("buttons")) {
                    for (String command : button.strings("console")) {
                        // The editor drops the slash, as the engine does.
                        String plain = command.strip();
                        out.add(plain.startsWith("/") ? plain.substring(1) : plain);
                    }
                }
            }
        }
        return out;
    }

    // ---- files --------------------------------------------------------------

    static String folder(String key) {
        return "dialogs/" + key + PackBuilder.DRAWING_SUFFIX;
    }

    /** The file under {@code dialogs/} holding a top-level key, outside the folders this class writes. */
    private static Path file(Path packDir, String key) throws EditException {
        Path root = packDir.resolve("dialogs");
        if (!Files.isDirectory(root)) {
            return null;
        }
        List<Path> candidates;
        try (Stream<Path> files = Files.walk(root)) {
            candidates = files.filter(path -> {
                String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                return (name.endsWith(".yml") || name.endsWith(".yaml")) && Files.isRegularFile(path);
            }).filter(path -> {
                for (Path part : root.relativize(path)) {
                    if (part.toString().endsWith(PackBuilder.DRAWING_SUFFIX)) {
                        return false;
                    }
                }
                return true;
            }).sorted().toList();
        } catch (IOException e) {
            return null;
        }
        for (Path candidate : candidates) {
            if (YamlBlocks.find(read(candidate), key) != null) {
                return candidate;
            }
        }
        return null;
    }

    private static DefinitionNode entry(Path file, String key) throws EditException {
        return entries(file).node(key).orElse(null);
    }

    private static DefinitionNode entries(Path file) throws EditException {
        try {
            Object loaded = new Yaml(new SafeConstructor(new LoaderOptions())).load(read(file));
            return loaded instanceof Map<?, ?> map ? DefinitionNode.of(map) : DefinitionNode.empty();
        } catch (RuntimeException e) {
            throw new EditException(Messages.get("commands.editor.could-not-read",
                    "file", file.getFileName(), "error", e.getMessage()));
        }
    }

    /**
     * Writes the drawing's folder beside the old one and puts it in its place,
     * so a full disk or a crash leaves the dialog as it was.
     */
    private static void replaceFolder(EditTarget target, String path, Map<String, byte[]> files) throws EditException {
        Path folder = EditPaths.resolve(target.packDir, path);
        if (folder == null) {
            throw new EditException(Messages.get("commands.editor.editor-sent-a-path-this", "path", path));
        }
        Path fresh = folder.resolveSibling(folder.getFileName() + ".part");
        Path old = folder.resolveSibling(folder.getFileName() + ".old");
        try {
            delete(fresh);
            delete(old);
            Files.createDirectories(fresh);
            for (Map.Entry<String, byte[]> file : files.entrySet()) {
                Path to = EditPaths.resolve(fresh, file.getKey());
                if (to == null) {
                    throw new EditException(Messages.get("commands.editor.editor-sent-a-path-this", "path", file.getKey()));
                }
                Files.createDirectories(to.getParent());
                Files.write(to, file.getValue());
            }
            boolean had = Files.exists(folder);
            if (had) {
                Files.move(folder, old);
            }
            try {
                Files.move(fresh, folder);
            } catch (IOException e) {
                if (had) {
                    Files.move(old, folder);
                }
                throw e;
            }
        } catch (IOException e) {
            throw new EditException(Messages.get("commands.editor.could-not-write",
                    "file", folder.getFileName(), "error", e.getMessage()));
        } finally {
            for (Path scratch : List.of(fresh, old)) {
                try {
                    delete(scratch);
                } catch (IOException ignored) {
                    // Left for the next Send to clear.
                }
            }
        }
    }

    private static void delete(Path folder) throws IOException {
        if (!Files.exists(folder)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(folder)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    private static String read(Path file) throws EditException {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new EditException(Messages.get("commands.editor.could-not-read",
                    "file", file.getFileName(), "error", e.getMessage()));
        }
    }

    private static JsonObject object(Path file) throws EditException {
        try {
            return JsonParser.parseString(read(file)).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new EditException(Messages.get("commands.editor.not-valid-json", "path", file.getFileName()));
        }
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String string(JsonObject from, String key) {
        JsonElement value = from.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }

    private static List<JsonObject> objects(JsonObject from, String key) {
        List<JsonObject> out = new ArrayList<>();
        if (from.get(key) instanceof JsonArray array) {
            for (JsonElement element : array) {
                if (element.isJsonObject()) {
                    out.add(element.getAsJsonObject());
                }
            }
        }
        return out;
    }
}
