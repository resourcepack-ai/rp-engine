package ai.resourcepack.engine.core.bossbar;

import ai.resourcepack.engine.api.BossBarInfo;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentSource;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.core.content.ContentFolderLoader;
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
        BossBarInfo info = result.bars().get(id("p:main"));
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
                + "  auto: false\n")).bars().get(id("p:event"));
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
            BarStyle.valueOf(result.bars().get(id("p:a")).style());
        }
    }

    @Test
    void whatIsNotAColourOrAStyleIsSaidAndTheBarStillLoads() throws IOException {
        BossBarDefinitions.Result result = BossBarDefinitions.parse(
                load("a:\n  text: x\n  color: orange\n  style: 7\n  progress: lots\n  update: 0\n"));
        assertEquals(4, result.diagnostics().size(), result.diagnostics().toString());
        BossBarInfo info = result.bars().get(id("p:a"));
        assertEquals("WHITE", info.color());
        assertEquals("SOLID", info.style());
        assertEquals("1", info.progress());
        assertEquals(20, info.update());
    }

    @Test
    void aBarThatIsNotDrawnIsTheWhiteOneThePackBlanks() throws IOException {
        BossBarDefinitions.Result result = BossBarDefinitions.parse(
                load("a:\n  text: x\n  bar: false\n  color: red\n"));
        BossBarInfo info = result.bars().get(id("p:a"));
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
}
