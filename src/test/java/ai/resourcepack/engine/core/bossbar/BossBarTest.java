package ai.resourcepack.engine.core.bossbar;

import ai.resourcepack.engine.api.BossBarInfo;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentSource;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.core.content.ContentFolderLoader;
import ai.resourcepack.engine.core.font.Overlays;
import ai.resourcepack.engine.core.font.PanelSkin;
import ai.resourcepack.engine.core.font.PlayerBossBar;
import ai.resourcepack.engine.core.font.TextWidth;
import ai.resourcepack.engine.core.registry.ContentRegistryImpl;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BossBarTest {

    @TempDir
    Path root;

    private static ContentId id(String text) {
        return ContentId.parse(text).orElseThrow();
    }

    private LoadReport load(String yaml) throws IOException {
        Path content = root.resolve("content");
        Files.createDirectories(content.resolve("p/bossbars"));
        Files.writeString(content.resolve("p/pack.yml"), "{}\n", StandardCharsets.UTF_8);
        Files.writeString(content.resolve("p/bossbars/a.yml"), yaml, StandardCharsets.UTF_8);
        return new ContentFolderLoader(new ContentRegistryImpl()).load(content, ContentSource.AUTHORED);
    }

    @Test
    void aBarWithOnlyTextIsWhiteSolidFullAndShownToEverybody() throws IOException {
        BossBarDefinitions.Result result = BossBarDefinitions.parse(load("main:\n  text: \"&aHello {name}\"\n"));
        assertTrue(result.diagnostics().isEmpty(), result.diagnostics().toString());
        BossBarInfo info = result.bars().get(id("p:main")).info();
        assertNotNull(info);
        assertEquals("&aHello {name}", info.text());
        assertEquals("1", info.progress());
        assertEquals("WHITE", info.color());
        assertEquals("SOLID", info.style());
        assertTrue(info.bar());
        assertEquals(20, info.update());
        assertTrue(info.automatic());
        assertTrue(info.worlds().isEmpty());
        assertTrue(info.permission().isEmpty());
    }

    @Test
    void everythingWrittenIsRead() throws IOException {
        BossBarInfo info = BossBarDefinitions.parse(load("event:\n"
                + "  text: \"Wave {wave}\"\n"
                + "  progress: \"{health}/{health_max}\"\n"
                + "  color: red\n"
                + "  style: 10\n"
                + "  update: 5\n"
                + "  worlds: [arena]\n"
                + "  permission: my.event\n"
                + "  priority: 3\n"
                + "  auto: false\n")).bars().get(id("p:event")).info();
        assertEquals("{health}/{health_max}", info.progress());
        assertEquals("RED", info.color());
        assertEquals("SEGMENTED_10", info.style());
        assertEquals(5, info.update());
        assertEquals(List.of("arena"), info.worlds());
        assertEquals("my.event", info.permission().orElseThrow());
        assertEquals(3, info.priority());
        assertFalse(info.automatic());
    }

    /** The names are looked up in Bukkit's enums where a bar is made, so each has to be one. */
    @Test
    void everyColourAndStyleIsOneOfBukkits() throws IOException {
        for (String colour : BossBarDefinitions.COLOURS) {
            BarColor.valueOf(colour);
        }
        assertEquals(BarColor.values().length, BossBarDefinitions.COLOURS.size());
        for (String written : List.of("solid", "6", "10", "12", "20", "segmented_6", "notched-12", "SEGMENTED_20")) {
            BossBarDefinitions.Result result = BossBarDefinitions.parse(
                    load("a:\n  text: x\n  style: " + written + "\n"));
            assertTrue(result.diagnostics().isEmpty(), written + ": " + result.diagnostics());
            BarStyle.valueOf(result.bars().get(id("p:a")).info().style());
        }
    }

    @Test
    void whatIsNotAColourOrAStyleIsSaidAndTheBarStillLoads() throws IOException {
        BossBarDefinitions.Result result = BossBarDefinitions.parse(
                load("a:\n  text: x\n  color: orange\n  style: 7\n  progress: lots\n  update: 0\n"));
        assertEquals(4, result.diagnostics().size(), result.diagnostics().toString());
        BossBarInfo info = result.bars().get(id("p:a")).info();
        assertEquals("WHITE", info.color());
        assertEquals("SOLID", info.style());
        assertEquals("1", info.progress());
        assertEquals(20, info.update());
    }

    @Test
    void aBarThatIsNotDrawnIsTheWhiteOneThePackBlanks() throws IOException {
        BossBarDefinitions.Result result = BossBarDefinitions.parse(
                load("a:\n  text: x\n  bar: false\n  color: red\n"));
        BossBarInfo info = result.bars().get(id("p:a")).info();
        assertFalse(info.bar());
        assertEquals("WHITE", info.color());
        assertEquals("SOLID", info.style());
        assertEquals(1, result.diagnostics().size(), "the colour it wrote does nothing, and that is said");
        for (String path : BossBarAssets.BLANKED) {
            assertTrue(path.contains("/boss_bar/white_"), path);
        }
    }

    @Test
    void nothingToShowIsAnError() throws IOException {
        BossBarDefinitions.Result result = BossBarDefinitions.parse(load("a:\n  bar: false\n"));
        assertTrue(result.bars().isEmpty());
        assertEquals(1, result.diagnostics().size());
    }

    @Test
    void progressIsANumberAPercentageOrAFraction() {
        assertEquals(0.5, BossBarDefinitions.progress("0.5").orElseThrow());
        assertEquals(0.75, BossBarDefinitions.progress(" 75% ").orElseThrow());
        assertEquals(0.6, BossBarDefinitions.progress("12/20").orElseThrow());
        assertEquals(0.6, BossBarDefinitions.progress("12.0 / 20.0").orElseThrow());
        assertEquals(0.5, BossBarDefinitions.progress("1,250/2,500").orElseThrow());
        assertEquals(0.25, BossBarDefinitions.progress("§c0.25").orElseThrow());
        // Held to the bar, never an exception from Bukkit.
        assertEquals(1, BossBarDefinitions.progress("30/20").orElseThrow());
        assertEquals(1, BossBarDefinitions.progress("40").orElseThrow());
        assertEquals(0, BossBarDefinitions.progress("-3").orElseThrow());
        assertEquals(0, BossBarDefinitions.progress("5/0").orElseThrow());
    }

    @Test
    void progressThatIsNotANumberYetLeavesTheBarAlone() {
        assertTrue(BossBarDefinitions.progress("{unset}").isEmpty());
        assertTrue(BossBarDefinitions.progress("").isEmpty());
        assertTrue(BossBarDefinitions.progress("NaN").isEmpty());
        assertTrue(BossBarDefinitions.progress(null).isEmpty());
    }

    // ---- backgrounds -----------------------------------------------------

    private static BossBarDefinitions.Bar only(BossBarDefinitions.Result result) {
        assertEquals(1, result.bars().size());
        return result.bars().values().iterator().next();
    }

    @Test
    void aBackgroundIsWrittenAsAScoreboardsIsAndTakesItsOwnCharacters() throws IOException {
        LoadReport loaded = load("a:\n  text: hi\n"
                + "b:\n  text: hi\n  background: \"#102030\"\n"
                + "c:\n  background: { color: \"#102030\", padding: [1, 2, 3, 4] }\n  boxes:\n"
                + "    - one\n    - { text: two, background: \"#ff0000\" }\n    - { text: three, background: false }\n");
        BossBarDefinitions.Result result = BossBarDefinitions.parse(loaded);
        assertTrue(result.diagnostics().isEmpty(), result.diagnostics().toString());
        assertNull(result.bars().get(id("p:a")).lines().get(0).boxes().get(0).panel());
        BossBarDefinitions.Box b = result.bars().get(id("p:b")).lines().get(0).boxes().get(0);
        // Two above the letters' seven and two below: the bar starts right after it.
        assertEquals(11, b.panel().height());
        List<BossBarDefinitions.Box> c = result.bars().get(id("p:c")).lines().get(0).boxes();
        assertEquals(11, c.get(0).panel().height());
        assertEquals(8, c.get(0).panel().ascent());
        assertEquals(b.codepoint() + PanelSkin.GLYPHS, c.get(0).codepoint());
        assertEquals(c.get(0).codepoint() + PanelSkin.GLYPHS, c.get(1).codepoint());
        assertNull(c.get(2).panel());
        assertEquals("one  two  three", result.bars().get(id("p:c")).info().text());
    }

    @Test
    void theRowIsAsWideAsItsBoxesAndEveryPanelIsAsWideAsItsWords() {
        BossBarPanel panel = BossBarPanel.of(PanelSkin.builder().radius(3).build(), new int[] {3, 5, 3, 5});
        int codepoint = 0xE300;
        TextWidth.glyph(codepoint + PanelSkin.LEFT, panel.leftWidth());
        TextWidth.glyph(codepoint + PanelSkin.RIGHT, panel.rightWidth());
        for (int index = 0; index < PanelSkin.MIDDLES; index++) {
            TextWidth.glyph(codepoint + PanelSkin.FIRST_MIDDLE + index, 1 << index);
        }
        for (List<String> words : List.of(List.of("i"), List.of("\u00a7l\u00a7cBold", "1,250"),
                List.of("a", "", "a good deal wider than a hundred and twenty eight pixels"))) {
            BossBarLayout.Composed composed = BossBarLayout.compose(words.stream()
                    .map(text -> new BossBarLayout.Filled(text, panel, codepoint)).toList(), 4);
            int expected = 0;
            int boxes = 0;
            for (String text : words) {
                int advance = TextWidth.of(text);
                if (advance > 0) {
                    expected += panel.widthFor(advance);
                    boxes++;
                }
            }
            expected += 4 * (boxes - 1);
            assertEquals(expected, composed.width());
            int sent = composed.parts().stream().mapToInt(part -> TextWidth.of(part.text())).sum();
            assertEquals(expected, sent, "what the game will measure for " + words);
            assertEquals(boxes, composed.parts().stream().filter(part -> !part.picture()).count());
        }
    }

    @Test
    void wordsWithNoBackgroundAreSentAsTheyAre() {
        assertEquals(List.of(new PlayerBossBar.Part("\u00a7aHello", false)), BossBarLayout.compose(
                List.of(new BossBarLayout.Filled("\u00a7aHello", null, 0)), 4).parts());
    }

    /** Over any background, the pixel on its own shadow is the colour asked for on its own. */
    @Test
    void aBackgroundAllowsForTheShadowUnderIt() {
        for (int wanted : new int[] {0xC710121A, 0x80204060, 0xFF3B82F6}) {
            int shipped = BossBarPanel.allowing(wanted);
            double a = (shipped >>> 24) / 255.0;
            double alpha = (wanted >>> 24) / 255.0;
            for (double world : new double[] {0, 90, 255}) {
                for (int shift : new int[] {16, 8, 0}) {
                    double colour = (shipped >> shift) & 0xFF;
                    double shadow = colour / 4 * a + world * (1 - a);
                    double together = colour * a + shadow * (1 - a);
                    assertEquals(((wanted >> shift) & 0xFF) * alpha + world * (1 - alpha), together, 2.0);
                }
            }
        }
    }

    // ---- taking turns and conditions ------------------------------------

    @Test
    void linesTakeTurnsEachForItsOwnTime() throws IOException {
        BossBarDefinitions.Bar bar = only(BossBarDefinitions.parse(load("a:\n  bar: false\n  rotate-every: 40\n"
                + "  background: true\n  rotate:\n    - one\n    - { text: two, ticks: 60, if: \"{level} > 3\" }\n"
                + "    - { boxes: [three, four], ticks: 80 }\n")));
        assertEquals(List.of(40, 60, 80), bar.lines().stream().map(BossBarDefinitions.Line::ticks).toList());
        assertEquals("{level} > 3", bar.lines().get(1).when());
        assertEquals(2, bar.lines().get(2).boxes().size());
        assertTrue(bar.conditional());
        assertEquals("one", bar.info().text());
        // One background, shared by all of them.
        assertEquals(1, bar.lines().stream().flatMap(line -> line.boxes().stream())
                .map(BossBarDefinitions.Box::codepoint).distinct().count());
    }

    @Test
    void whatIsWrittenTwoWaysIsSaid() throws IOException {
        BossBarDefinitions.Result result = BossBarDefinitions.parse(load("a:\n  text: x\n  boxes: [y, z]\n"));
        assertEquals(1, result.diagnostics().size());
        assertEquals("y  z", only(result).info().text());
    }

    @Test
    void aBarShownForATimePrintsIt() {
        java.util.Map<String, String> values = BossBarRuntime.withTime(java.util.Map.of("a", "b"), 1790, 3600);
        assertEquals("90", values.get("time_left"));
        assertEquals("1:30", values.get("time_clock"));
        assertEquals("0.4972", values.get("time_progress"));
        assertEquals("b", values.get("a"));
        assertEquals("0:01", BossBarRuntime.withTime(values, 2, 3600).get("time_clock"));
    }

    /** The game's accents and symbols are measured, not guessed: a degree sign is four wide. */
    @Test
    void aSymbolIsAsWideAsTheGameDrawsIt() {
        assertEquals(5, TextWidth.of("\u00b0"));
        for (char c = ' '; c < 127; c++) {
            assertEquals(ai.resourcepack.dialogruntime.DialogGlyphWidths.advance(c, 1, false),
                    TextWidth.of(String.valueOf(c)), "the two tables on " + c);
        }
    }

    @Test
    void aConditionReadsPlaceholdersAsTheTextDoes() throws IOException {
        BossBarDefinitions.Bar bar = only(BossBarDefinitions.parse(
                load("a:\n  text: x\n  if: \"%mine_lamp% < 20 && {world} != lobby\"\n")));
        assertEquals("{mine_lamp} < 20 && {world} != lobby", bar.when());
        assertTrue(Overlays.holds(bar.when(), java.util.Map.of("mine_lamp", "12", "world", "mine"), null));
        assertFalse(Overlays.holds(bar.when(), java.util.Map.of("mine_lamp", "40", "world", "mine"), null));
    }
}
