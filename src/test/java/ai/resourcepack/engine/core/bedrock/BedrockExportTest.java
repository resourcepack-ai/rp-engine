package ai.resourcepack.engine.core.bedrock;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BedrockExportTest {

    @TempDir
    Path root;

    private static final BedrockContent.Registration RUBY = new BedrockContent.Registration(
            "rpengine:gems_ruby", "minecraft:paper", "gems:ruby", null, "rpe_gems_ruby", "Ruby", null);
    private static final BedrockContent.Registration HELMET = new BedrockContent.Registration(
            "rpengine:void_helmet", "minecraft:netherite_helmet", null, 12, "rpe_void_helmet", "Void Helmet", "head");

    private BedrockContent.Result result(List<BedrockContent.Registration> items) throws Exception {
        Path pack = root.resolve("main.mcpack");
        Files.write(pack, new byte[]{1, 2, 3});
        return new BedrockContent.Result(pack, items, 0, 0, 0, Map.of(), Map.of(), "1.0.1");
    }

    @Test
    void mappingsAreGeysersVersionTwoFormat() {
        JsonObject root = JsonParser.parseString(GeyserMappings.json(List.of(RUBY, HELMET))).getAsJsonObject();
        assertEquals(2, root.get("format_version").getAsInt());

        JsonObject ruby = root.getAsJsonObject("items").getAsJsonArray("minecraft:paper").get(0).getAsJsonObject();
        assertEquals("definition", ruby.get("type").getAsString());
        assertEquals("gems:ruby", ruby.get("model").getAsString());
        assertEquals("rpengine:gems_ruby", ruby.get("bedrock_identifier").getAsString());
        assertEquals("Ruby", ruby.get("display_name").getAsString());
        assertEquals("rpe_gems_ruby", ruby.getAsJsonObject("bedrock_options").get("icon").getAsString());
        assertFalse(ruby.has("components"));

        JsonArray helmets = root.getAsJsonObject("items").getAsJsonArray("minecraft:netherite_helmet");
        JsonObject helmet = helmets.get(0).getAsJsonObject();
        assertEquals("legacy", helmet.get("type").getAsString());
        assertEquals(12, helmet.get("custom_model_data").getAsInt());
        assertEquals("head", helmet.getAsJsonObject("components")
                .getAsJsonObject("minecraft:equippable").get("slot").getAsString());
    }

    @Test
    void writesBothFilesAndLeavesThemAloneWhenNothingChanged() throws Exception {
        Path packs = root.resolve("out/packs");
        Path mappings = root.resolve("out/custom_mappings");
        BedrockExport.Written written = BedrockExport.write(result(List.of(RUBY)), packs, mappings, "main");

        assertEquals(packs.resolve("rpengine-main.mcpack"), written.pack());
        assertEquals(mappings.resolve("rpengine-main.json"), written.mappings());
        assertArrayEquals(new byte[]{1, 2, 3}, Files.readAllBytes(written.pack()));
        assertTrue(written.packChanged());
        assertTrue(written.mappingsChanged());

        FileTime stamp = FileTime.fromMillis(1_000_000L);
        Files.setLastModifiedTime(written.pack(), stamp);
        Files.setLastModifiedTime(written.mappings(), stamp);
        BedrockExport.Written again = BedrockExport.write(result(List.of(RUBY)), packs, mappings, "main");
        assertFalse(again.packChanged());
        assertFalse(again.mappingsChanged());
        assertEquals(stamp, Files.getLastModifiedTime(written.pack()));
        assertEquals(stamp, Files.getLastModifiedTime(written.mappings()));
    }

    @Test
    void aBuildWithNothingForBedrockRemovesWhatAnEarlierOneWrote() throws Exception {
        Path packs = root.resolve("packs");
        Path mappings = root.resolve("mappings");
        BedrockExport.write(result(List.of(RUBY)), packs, mappings, "main");

        BedrockExport.Written noItems = BedrockExport.write(result(List.of()), packs, mappings, "main");
        assertTrue(Files.exists(noItems.pack()));
        assertNull(noItems.mappings());
        assertFalse(Files.exists(mappings.resolve("rpengine-main.json")));
        assertFalse(noItems.packChanged());
        assertTrue(noItems.mappingsChanged());

        BedrockExport.write(null, packs, mappings, "main");
        assertFalse(Files.exists(packs.resolve("rpengine-main.mcpack")));
    }

    @Test
    void theVersionGoesUpByOneOnlyWhenTheContentsChange() {
        BedrockVersions versions = new BedrockVersions(root.resolve("cache/bedrock-version.txt"));
        assertEquals(1, versions.applyAsInt(111));
        assertEquals(1, versions.applyAsInt(111));
        assertEquals(2, versions.applyAsInt(222));
        assertEquals(3, versions.applyAsInt(111));
        // Kept across restarts.
        assertEquals(3, new BedrockVersions(root.resolve("cache/bedrock-version.txt")).applyAsInt(111));
        assertEquals(4, new BedrockVersions(root.resolve("cache/bedrock-version.txt")).applyAsInt(333));
    }
}
