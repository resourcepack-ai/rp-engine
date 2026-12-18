package ai.resourcepack.engine.core.item;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.core.sync.StudioContent;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A Studio Tooltip's words that are filled in per item, held to Studio's own
 * answer.
 *
 * <p>{@code tooltips/studio.json} is written by Studio: sample Tooltips as a
 * push carries them, and for each of several sets of values the lore Studio
 * itself writes. The engine reads the same manifest and has to write the same
 * lore, character for character: a value cut one letter later here than
 * there is a line that no longer comes back to where it began, which moves
 * every word after it.
 */
class StudioTooltipsTest {

    private static JsonObject fixture() throws IOException {
        try (InputStream in = StudioTooltipsTest.class.getResourceAsStream("/tooltips/studio.json")) {
            assertNotNull(in, "tooltips/studio.json is on the test classpath");
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static StudioContent content(JsonObject fixture) {
        JsonObject manifest = new JsonObject();
        manifest.add("pack", fixture.get("pack"));
        manifest.add("tooltips", fixture.get("tooltips"));
        StudioContent content = StudioContent.read(manifest.toString(), "tooltips/studio.json", null);
        assertNotNull(content);
        return content;
    }

    private static ItemTooltip tooltip(StudioContent content, String id) {
        ItemTooltip found = content.tooltips().get(ContentId.of("studio", id).orElseThrow());
        assertNotNull(found, id + " was read");
        return found;
    }

    @Test
    void theEngineWritesTheLoreStudioWrites() throws IOException {
        JsonObject fixture = fixture();
        StudioContent content = content(fixture);
        int cases = 0;
        for (JsonElement element : fixture.getAsJsonArray("cases")) {
            JsonObject one = element.getAsJsonObject();
            ItemTooltip tooltip = tooltip(content, one.get("id").getAsString());
            Map<String, String> values = new LinkedHashMap<>();
            one.getAsJsonObject("values").entrySet().forEach(e -> values.put(e.getKey(), e.getValue().getAsString()));
            String components = tooltip.components(name -> Optional.ofNullable(values.get(name)));
            String lore = "minecraft:lore=[" + one.get("lore").getAsString() + "],minecraft:tooltip_style=";
            assertTrue(components.contains(lore), one.get("id").getAsString() + " with " + values
                    + "\nwanted " + lore + "\n   got " + components);
            cases++;
        }
        assertTrue(cases >= 9, "the fixture has its cases");
    }

    @Test
    void aTooltipKnowsItsPlaceholdersAndItsOwnValues() throws IOException {
        StudioContent content = content(fixture());
        ItemTooltip blade = tooltip(content, "blade");
        assertTrue(blade.placeholders().containsAll(List.of("name", "level", "damage", "tier", "sockets")), blade.placeholders().toString());
        assertEquals("Legend Blade", blade.values().get("name"));
        assertFalse(blade.live().isEmpty());
        ItemTooltip still = tooltip(content, "still");
        assertTrue(still.live().isEmpty());
        assertTrue(still.placeholders().isEmpty());
        // And with no placeholder, the components are what they always were.
        assertTrue(still.components().startsWith("minecraft:item_name=\"\",minecraft:lore=[{text:\"\\ue000\\uf001\",font:"),
                still.components());
        assertTrue(still.components().contains(",italic:false,shadow_color:0},\"\",\"\"],minecraft:tooltip_style="), still.components());
    }

    @Test
    void aRestartKeepsTheWords() throws IOException {
        JsonObject fixture = fixture();
        JsonObject manifest = new JsonObject();
        manifest.add("pack", fixture.get("pack"));
        manifest.add("tooltips", fixture.get("tooltips"));
        java.io.File dir = java.nio.file.Files.createTempDirectory("studio-tooltips").toFile();
        StudioContent stored = new StudioContent(dir);
        assertTrue(stored.updateFromJson(manifest.toString()).ok());
        stored.save(java.util.logging.Logger.getAnonymousLogger());
        StudioContent reread = new StudioContent(dir);
        reread.load(java.util.logging.Logger.getAnonymousLogger());
        ItemTooltip first = tooltip(content(fixture), "blade");
        ItemTooltip again = tooltip(reread, "blade");
        assertEquals(first.live(), again.live());
        assertEquals(first.values(), again.values());
        assertEquals(first.components(), again.components());
    }

    @Test
    void liveLinesThatAreNotOnesAreLeftOutWhole() {
        String[] problem = new String[1];
        ItemTooltip plain = ItemTooltip.of(ContentId.of("studio", "x").orElseThrow(), "X", "rpai:tooltip/0a/x",
                "\uE000\uF001", "#ffffff", 2, "rpai:clear", List.of(), false, problem);
        assertNotNull(plain, problem[0]);
        ItemTooltip.Part good = new ItemTooltip.Part("{a}", "rpai:tooltip_live/w1_d0", "#ffffff", false, false, 40, 1, false);
        ItemTooltip.Part bad = new ItemTooltip.Part("{a}", "not a font", "#ffffff", false, false, 40, 1, false);
        ItemTooltip kept = plain.withLive(List.of(new ItemTooltip.Line(1, List.of(good))), Map.of("a", "1", "no good", "2"), problem);
        assertEquals(1, kept.live().size());
        assertEquals(Map.of("a", "1"), kept.values());
        assertTrue(kept.components().contains("{text:\"1\",font:\"rpai:tooltip_live/w1_d0\",color:\"#ffffff\"}"), kept.components());
        ItemTooltip past = plain.withLive(List.of(new ItemTooltip.Line(3, List.of(good))), Map.of(), problem);
        assertTrue(past.live().isEmpty(), "a line the box does not have");
        assertNotNull(problem[0]);
        assertTrue(plain.withLive(List.of(new ItemTooltip.Line(0, List.of(good, bad))), Map.of(), new String[1]).live().isEmpty());
    }

    @Test
    void aStacksValuesSurviveBeingStored() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("damage", "14");
        values.put("owner", "Sir Ada = the \"best\"");
        values.put("bad name", "x");
        values.put("empty", "");
        Map<String, String> back = TooltipFill.decode(TooltipFill.encode(values));
        assertEquals(Map.of("damage", "14", "owner", "Sir Ada = the \"best\"", "empty", ""), back);
        assertEquals("ab", TooltipFill.stored("a\n§cb"));
        assertEquals(TooltipFill.MAX_VALUE, TooltipFill.stored("x".repeat(1000)).length());
        assertEquals(List.of("a", "b"), TooltipFill.names("{a} and {b?x:1|2} and {a} and {%papi_x%}"));
    }
}
