package ai.resourcepack.engine.core.item;

import ai.resourcepack.engine.api.BuildReport;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentSource;
import ai.resourcepack.engine.api.ItemInfo;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.core.content.ContentFolderLoader;
import ai.resourcepack.engine.core.pack.Images;
import ai.resourcepack.engine.core.pack.PackBuilder;
import ai.resourcepack.engine.core.registry.ContentRegistryImpl;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code tooltip-style:}, an item's own tooltip box, and the pictures it is drawn from. */
class TooltipStyleTest {

    @TempDir
    Path content;

    @TempDir
    Path out;

    @Test
    void aValueIsANamespacedNameWithItemsAddersSpellingReadToo() {
        assertEquals("mypack:fancy", ItemDefinitions.tooltipStyle("fancy", "mypack"));
        assertEquals("mypack:fancy", ItemDefinitions.tooltipStyle(" Fancy ", "mypack"));
        assertEquals("other:gold", ItemDefinitions.tooltipStyle("other:gold", "mypack"));
        assertEquals("other:gold", ItemDefinitions.tooltipStyle("other:tooltip/gold", "mypack"));
        assertEquals("mypack:sets/gold", ItemDefinitions.tooltipStyle("sets/gold", "mypack"));
        assertNull(ItemDefinitions.tooltipStyle("not a name!", "mypack"));
        assertNull(ItemDefinitions.tooltipStyle("", "mypack"));
    }

    @Test
    void anItemNamesItsBoxAndThePackShipsItWhereTheGameReadsIt() throws IOException {
        Path pack = content.resolve("mypack");
        write(pack.resolve("pack.yml"), "name: mine\n");
        write(pack.resolve("items/swords.yml"), """
                ruby_sword:
                  material: DIAMOND_SWORD
                  name: "&cRuby Sword"
                  tooltip-style: ruby
                plain:
                  material: STICK
                bad:
                  material: STICK
                  tooltip-style: "not a name!"
                """);
        byte[] background = png(100, 100);
        byte[] frame = png(100, 100);
        Files.createDirectories(pack.resolve("assets/textures/tooltip"));
        Files.write(pack.resolve("assets/textures/tooltip/ruby_background.png"), background);
        Files.write(pack.resolve("assets/textures/tooltip/ruby_frame.png"), frame);

        LoadReport report = load();
        var parsed = ItemDefinitions.parse(report);
        assertEquals("mypack:ruby", item(parsed.items(), "mypack:ruby_sword").tooltipStyle().orElseThrow());
        assertTrue(item(parsed.items(), "mypack:plain").tooltipStyle().isEmpty());
        assertTrue(item(parsed.items(), "mypack:bad").tooltipStyle().isEmpty());
        assertTrue(parsed.diagnostics().stream().anyMatch(d -> d.message().contains("not a name!")),
                parsed.diagnostics().toString());

        Map<String, byte[]> zip = build(report);
        String sprites = "assets/mypack/textures/gui/sprites/tooltip/";
        assertArrayEquals(background, zip.get(sprites + "ruby_background.png"));
        assertArrayEquals(frame, zip.get(sprites + "ruby_frame.png"));
        JsonObject back = scaling(zip.get(sprites + "ruby_background.png.mcmeta"));
        assertEquals("nine_slice", back.get("type").getAsString());
        assertEquals(100, back.get("width").getAsInt());
        assertEquals(9, back.get("border").getAsInt());
        JsonObject edge = scaling(zip.get(sprites + "ruby_frame.png.mcmeta"));
        assertEquals(10, edge.get("border").getAsInt());
        assertTrue(edge.get("stretch_inner").getAsBoolean());
    }

    @Test
    void anItemsAdderTooltipComesAcrossPicturesAndAll() throws IOException {
        // The wiki's own example: contents/test_tooltip, the pictures in textures/tooltip/.
        Path pack = content.resolve("test_tooltip");
        write(pack.resolve("test_tooltip_item.yml"), """
                info:
                  namespace: test_tooltip
                items:
                  tooltip_rainbow_item:
                    display_name: tooltip_rainbow_item
                    resource:
                      generate: false
                      model_path: minecraft:item/emerald
                      material: PAPER
                    tooltip_style: test_tooltip:tooltip/rainbow
                """);
        Files.createDirectories(pack.resolve("textures/tooltip"));
        Files.write(pack.resolve("textures/tooltip/rainbow_background.png"), png(100, 100));
        Files.write(pack.resolve("textures/tooltip/rainbow_frame.png"), png(16, 64));
        // Theirs is animated: kept, and given the box beside it.
        write(pack.resolve("textures/tooltip/rainbow_frame.png.mcmeta"), "{\"animation\":{\"frametime\":2}}");

        LoadReport report = load();
        ItemInfo item = item(ItemDefinitions.parse(report).items(), "test_tooltip:tooltip_rainbow_item");
        assertEquals("test_tooltip:rainbow", item.tooltipStyle().orElseThrow());

        Map<String, byte[]> zip = build(report);
        String sprites = "assets/test_tooltip/textures/gui/sprites/tooltip/";
        assertTrue(zip.containsKey(sprites + "rainbow_background.png"));
        JsonObject frame = JsonParser.parseString(new String(zip.get(sprites + "rainbow_frame.png.mcmeta"),
                StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals(2, frame.getAsJsonObject("animation").get("frametime").getAsInt());
        JsonObject scaling = frame.getAsJsonObject("gui").getAsJsonObject("scaling");
        assertEquals(16, scaling.get("width").getAsInt());
        assertEquals(16, scaling.get("height").getAsInt());
        assertEquals(7, scaling.get("border").getAsInt());
    }

    @Test
    void aBoxWithNoPicturesIsSaidOnce() throws IOException {
        Path pack = content.resolve("mypack");
        write(pack.resolve("pack.yml"), "name: mine\n");
        write(pack.resolve("items/a.yml"), """
                one:
                  material: STICK
                  tooltip-style: gold
                two:
                  material: STICK
                  tooltip-style: gold
                vanilla:
                  material: STICK
                  tooltip-style: minecraft:something
                """);
        BuildReport built = new PackBuilder().with(new TooltipStyleAssets()).build(content, out, load());
        long said = built.diagnostics().stream().filter(d -> d.message().contains("tooltip-style: mypack:gold")).count();
        assertEquals(1, said, built.diagnostics().toString());
        assertTrue(built.diagnostics().stream().anyMatch(d -> d.message().contains("gold_background.png and gold_frame.png")));
        assertFalse(built.diagnostics().stream().anyMatch(d -> d.message().contains("minecraft:something")));
    }

    @Test
    void anAuthorsOwnScalingIsLeftAlone() throws IOException {
        byte[] picture = png(100, 100);
        assertNull(TooltipStyleAssets.scaled(picture,
                "{\"gui\":{\"scaling\":{\"type\":\"stretch\"}}}".getBytes(StandardCharsets.UTF_8), 9, false));
        // A tiny picture still has a middle.
        JsonObject tiny = scaling(TooltipStyleAssets.scaled(png(5, 5), null, 9, false));
        assertEquals(2, tiny.get("border").getAsInt());
    }

    // ---- helpers -------------------------------------------------------------

    private LoadReport load() {
        return new ContentFolderLoader(new ContentRegistryImpl()).load(content, ContentSource.AUTHORED);
    }

    private Map<String, byte[]> build(LoadReport report) throws IOException {
        BuildReport built = new PackBuilder().with(new TooltipStyleAssets()).build(content, out, report);
        assertFalse(built.hasErrors(), built.diagnostics().toString());
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(built.pack("main").orElseThrow().file()))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries.put(entry.getName(), zip.readAllBytes());
            }
        }
        return entries;
    }

    private static ItemInfo item(Map<ContentId, ItemInfo> items, String id) {
        return items.get(ContentId.parse(id).orElseThrow());
    }

    private static JsonObject scaling(byte[] meta) {
        return JsonParser.parseString(new String(meta, StandardCharsets.UTF_8)).getAsJsonObject()
                .getAsJsonObject("gui").getAsJsonObject("scaling");
    }

    private static byte[] png(int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, 0xFFAA2233);
        return Images.png(image);
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }
}
