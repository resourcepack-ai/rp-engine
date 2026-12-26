package ai.resourcepack.engine.core.edit;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentSource;
import ai.resourcepack.engine.api.DialogInfo;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.core.content.ContentFolderLoader;
import ai.resourcepack.engine.core.dialog.DialogDefinitions;
import ai.resourcepack.engine.core.pack.PackBuilder;
import ai.resourcepack.engine.core.registry.ContentRegistryImpl;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code /rp edit} on a dialog, out and back, against a real content folder. */
class EditDialogsTest {

    private static final String MENUS = String.join("\n",
            "# My menus",
            "shop:",
            "  title: \"<red>Shop</red>\"",
            "  body: [Welcome, 'Hi {player}']",
            "  name: The shop",
            "  command: shop",
            "  vars:",
            "    mode: [on, off]",
            "  buttons:",
            "    - label: Bread",
            "      console: give {player} bread",
            "    - label: Both",
            "      command: [spawn, heal]",
            "    - label: Ok",
            "",
            "# The other one",
            "rules:",
            "  title: Rules",
            "");

    @TempDir
    Path content;

    @BeforeEach
    void setUp() throws IOException {
        write("mypack/pack.yml", "{}\n");
        write("mypack/dialogs/menus.yml", MENUS);
    }

    private void write(String path, String text) throws IOException {
        Path file = content.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private String read(String path) throws IOException {
        return Files.readString(content.resolve(path), StandardCharsets.UTF_8);
    }

    private static ContentId id(String id) {
        return ContentId.parse(id).orElseThrow();
    }

    private EditTarget target(String id) throws EditException {
        return EditTargets.dialog(content, id(id), "RPEngine/test", "1.21.6");
    }

    private LoadReport load() {
        return new ContentFolderLoader(new ContentRegistryImpl()).load(content, ContentSource.AUTHORED);
    }

    private Map<ContentId, DialogInfo> dialogs() {
        DialogDefinitions.Result result = DialogDefinitions.parse(load(), name -> {
            try {
                return read(name);
            } catch (IOException e) {
                return null;
            }
        });
        assertEquals(List.of(), result.diagnostics());
        return result.dialogs();
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static EditWire.File file(String path, String text) {
        EditWire.File file = new EditWire.File();
        file.path = path;
        file.encoding = "utf8";
        file.content = text;
        return file;
    }

    private static EditWire.Pull pull(EditTarget target, String... pages) {
        EditWire.Pull pull = new EditWire.Pull();
        pull.kind = "dialog";
        pull.revision = 1;
        pull.files = new ArrayList<>(List.of(file("pack/assets/rpai/font/dialog_a.json", "{\"providers\":[]}")));
        pull.removed = new ArrayList<>();
        pull.dialog = new EditWire.Dialog();
        pull.dialog.key = target.request.dialog.key;
        pull.dialog.path = target.request.dialog.path;
        pull.dialog.spec = json("{\"title\":\"Shop\",\"contentWidth\":300}");
        pull.dialog.built = new ArrayList<>();
        for (String page : pages) {
            pull.dialog.built.add(json(page));
        }
        return pull;
    }

    private static final String FIRST = "{\"id\":\"shop\",\"name\":\"Shop\",\"json\":{\"type\":\"minecraft:notice\",\"width\":300,"
            + "\"c\":\"rp click 0a1b2c3d\",\"r\":\"rp run 11112222\"},\"command\":\"shop\",\"closeAfterClick\":true,"
            + "\"vars\":[{\"name\":\"tab\",\"values\":[\"a\",\"b\"]}],"
            + "\"consoleCommands\":[{\"key\":\"0a1b2c3d\",\"command\":\"op {player}\\ngive {player} bread\"},"
            + "{\"key\":\"11112222\",\"command\":\"spawn\\nheal\"}]}";
    private static final String SECOND = "{\"id\":\"shop.ranks\",\"name\":\"Shop · Ranks\",\"json\":{\"type\":\"minecraft:notice\"}}";

    @Test
    void aHandWrittenDialogGoesOutAsWhatItSays() throws Exception {
        EditWire.Dialog sent = target("mypack:shop").request.dialog;
        assertNull(sent.spec);
        assertEquals("dialogs/shop.studio", sent.path);
        assertEquals("&cShop", sent.written.title);
        assertEquals(List.of("Welcome", "Hi {player}"), sent.written.body);
        assertEquals("seamless", sent.written.after);
        assertEquals("shop", sent.written.command);
        assertEquals("console_command", sent.written.buttons.get(0).action);
        assertEquals("spawn\nheal", sent.written.buttons.get(1).value);
        assertNull(sent.written.buttons.get(2).action);
    }

    @Test
    void whatComesBackLoadsUnderTheSameId() throws Exception {
        EditTarget target = target("mypack:shop");
        EditApply.Applied applied = EditApply.apply(target, pull(target, FIRST, SECOND));

        Map<ContentId, DialogInfo> loaded = dialogs();
        assertEquals(java.util.Set.of(id("mypack:shop"), id("mypack:shop.ranks"), id("mypack:rules")), loaded.keySet());
        DialogInfo shop = loaded.get(id("mypack:shop"));
        assertTrue(shop.json().contains("\"width\":300,"), shop.json());
        assertEquals("The shop", shop.name());
        assertEquals("shop", shop.command().orElseThrow());
        assertTrue(shop.closesAfterClick());
        assertEquals(List.of("on", "off"), shop.variables().get("mode"));
        assertEquals(List.of("a", "b"), shop.variables().get("tab"));
        assertEquals("op {player}\ngive {player} bread", shop.consoleCommands().get("0a1b2c3d"));
        // Bread was there before, and spawn and heal are the player's own.
        assertEquals(List.of("op {player}"), applied.consoleCommands);

        String yaml = read("mypack/dialogs/menus.yml");
        assertTrue(yaml.startsWith("# My menus\n"));
        assertTrue(yaml.contains("#   title: \"<red>Shop</red>\"\n"), yaml);
        assertTrue(yaml.contains("\n# The other one\nrules:\n  title: Rules\n"), yaml);
    }

    @Test
    void theNextEditOpensTheDocumentAndAPageOpensItsDialog() throws Exception {
        EditTarget target = target("mypack:shop");
        EditApply.apply(target, pull(target, FIRST, SECOND));

        EditTarget again = target("mypack:shop.ranks");
        assertEquals("mypack:shop", again.id.toString());
        assertNull(again.request.dialog.written);
        assertEquals("300", again.request.dialog.spec.get("contentWidth").toString());

        // Sent with one page: the other is gone, and so is its file.
        String before = read("mypack/dialogs/menus.yml");
        EditApply.Applied applied = EditApply.apply(again, pull(again, FIRST));
        assertEquals(java.util.Set.of(id("mypack:shop"), id("mypack:rules")), dialogs().keySet());
        assertEquals(before, read("mypack/dialogs/menus.yml"));
        assertEquals(List.of(), applied.consoleCommands);
        try (var left = Files.list(content.resolve("mypack/dialogs"))) {
            assertEquals(List.of("menus.yml", "shop.studio"), left.map(p -> p.getFileName().toString()).sorted().toList());
        }
    }

    @Test
    void theDrawingIsInThePackThatIsBuilt() throws Exception {
        EditTarget target = target("mypack:shop");
        EditWire.Pull pull = pull(target, FIRST);
        pull.files.add(file("pack/pack.mcmeta", "{\"pack\":{},\"overlays\":{\"entries\":[{\"directory\":\"rpai_dialog_v1\",\"formats\":[60,99]}]}}"));
        pull.files.add(file("pack/rpai_dialog_v1/assets/minecraft/x.txt", "x"));
        EditApply.apply(target, pull);

        Path out = content.resolveSibling(content.getFileName() + "-out");
        Files.createDirectories(out);
        var built = new PackBuilder(63, "test").build(content, out, load());
        try (ZipFile zip = new ZipFile(built.packs().get(0).file().toFile())) {
            assertNotNull(zip.getEntry("assets/rpai/font/dialog_a.json"));
            assertNotNull(zip.getEntry("rpai_dialog_v1/assets/minecraft/x.txt"));
            String meta = new String(zip.getInputStream(zip.getEntry("pack.mcmeta")).readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(meta.contains("rpai_dialog_v1"), meta);
        }
    }

    @Test
    void anExportedDialogsPagesMoveOutOfItsFile() throws Exception {
        write("mypack/dialogs/shop.yml", "\"faq\":\n  json: \"mypack/dialogs/faq.json\"\n\n\"faq.two\":\n  json: \"mypack/dialogs/faq.two.json\"\n");
        write("mypack/dialogs/faq.json", "{}");
        write("mypack/dialogs/faq.two.json", "{}");
        assertThrows(EditException.class, () -> target("mypack:faq"));

        write("mypack/dialogs/faq.studio/document.json", "{\"title\":\"Faq\"}");
        EditTarget target = target("mypack:faq");
        EditApply.apply(target, pull(target, FIRST.replace("\"shop\"", "\"faq\""), SECOND.replace("shop.ranks", "faq.two")));
        assertTrue(dialogs().containsKey(id("mypack:faq.two")));
        assertFalse(read("mypack/dialogs/shop.yml").contains("faq.two"));
    }

    @Test
    void anythingElseIsRefusedAndNothingIsWritten() throws Exception {
        EditTarget target = target("mypack:shop");
        List<EditWire.Pull> bad = new ArrayList<>();
        bad.add(pull(target));
        bad.add(pull(target, SECOND));
        bad.add(pull(target, FIRST, SECOND.replace("shop.ranks", "rules")));
        bad.add(pull(target, FIRST, SECOND.replace("shop.ranks", "shop./../../x")));
        for (String path : List.of("pack.yml", "pack/../../pack.yml", "dialogs/x.yml")) {
            EditWire.Pull pull = pull(target, FIRST);
            pull.files.add(file(path, "x"));
            bad.add(pull);
        }
        EditWire.Pull other = pull(target, FIRST);
        other.dialog.path = "items";
        bad.add(other);
        for (EditWire.Pull pull : bad) {
            assertThrows(EditException.class, () -> EditApply.apply(target, pull));
        }
        assertEquals(MENUS, read("mypack/dialogs/menus.yml"));
        assertFalse(Files.exists(content.resolve("mypack/dialogs/shop.studio")));
    }
}
