package ai.resourcepack.engine.core.font;

import ai.resourcepack.engine.api.BuildReport;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentSource;
import ai.resourcepack.engine.api.Diagnostic;
import ai.resourcepack.engine.api.IconInfo;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.core.content.ContentFolderLoader;
import ai.resourcepack.engine.core.pack.PackBuilder;
import ai.resourcepack.engine.core.registry.ContentRegistryImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IconsTest {

    @TempDir
    Path root;

    private Path content;
    private Path out;

    @BeforeEach
    void setUp() throws IOException {
        content = root.resolve("content");
        out = root.resolve("out");
        Files.createDirectories(content);
        write("mypack/pack.yml", "{}\n");
    }

    private void write(String path, String text) throws IOException {
        Path file = content.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private LoadReport load() {
        return new ContentFolderLoader(new ContentRegistryImpl()).load(content, ContentSource.AUTHORED);
    }

    private IconDefinitions.Result parse() {
        return IconDefinitions.parse(load());
    }

    private static IconInfo one(IconDefinitions.Result result, String id) {
        return result.icons().get(ContentId.parse(id).orElseThrow());
    }

    private Map<String, String> zip() throws IOException {
        BuildReport report = new PackBuilder().with(new FontAssets()).build(content, out, load());
        Map<String, String> entries = new LinkedHashMap<>();
        try (InputStream in = Files.newInputStream(report.pack("main").orElseThrow().file());
             ZipInputStream zin = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zin.getNextEntry()) != null) {
                entries.put(entry.getName(), new String(zin.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return entries;
    }

    // ---- allocation ----------------------------------------------------

    @Test
    void codepointsComeOutOfThePrivateUseAreaInIdOrder() throws IOException {
        write("mypack/fonts/a.yml", "sword: {}\napple: {}\ncoin: {}\n");

        IconDefinitions.Result result = parse();

        // Sorted, so the same content allocates identically on every machine.
        assertEquals(GlyphAllocator.FIRST_CODEPOINT, one(result, "mypack:apple").codepoint());
        assertEquals(GlyphAllocator.FIRST_CODEPOINT + 1, one(result, "mypack:coin").codepoint());
        assertEquals(GlyphAllocator.FIRST_CODEPOINT + 2, one(result, "mypack:sword").codepoint());
    }

    @Test
    void glyphsFirstMovesWhereNumberingStarts() throws IOException {
        write("mypack/fonts/a.yml", "apple: {}\ncoin: {}\n");
        GlyphAllocator.start(0xE200);
        try {
            IconDefinitions.Result result = parse();
            assertEquals(0xE200, one(result, "mypack:apple").codepoint());
            assertEquals(0xE201, one(result, "mypack:coin").codepoint());
            assertEquals(0xF8FF - 0xE200 + 1, GlyphAllocator.capacity());
        } finally {
            GlyphAllocator.start(GlyphAllocator.FIRST_CODEPOINT);
        }
    }

    @Test
    void glyphsFirstIsReadAsHexInThePrivateUseArea() {
        assertEquals(0xE200, GlyphAllocator.parseStart("E200").getAsInt());
        assertEquals(0xE200, GlyphAllocator.parseStart("U+E200").getAsInt());
        assertEquals(0xE200, GlyphAllocator.parseStart("0xe200").getAsInt());
        assertEquals(0xE200, GlyphAllocator.parseStart("\\uE200").getAsInt());
        assertTrue(GlyphAllocator.parseStart("41").isEmpty());
        assertTrue(GlyphAllocator.parseStart("F900").isEmpty());
        assertTrue(GlyphAllocator.parseStart("nope").isEmpty());
    }

    @Test
    void allocationIsTheSameEveryTime() throws IOException {
        write("mypack/fonts/a.yml", "sword: {}\napple: {}\n");

        assertEquals(one(parse(), "mypack:sword").codepoint(), one(parse(), "mypack:sword").codepoint());
    }

    @Test
    void addingAnEarlierIdShiftsTheOnesAfterIt() throws IOException {
        write("mypack/fonts/a.yml", "sword: {}\n");
        int before = one(parse(), "mypack:sword").codepoint();

        write("mypack/fonts/a.yml", "apple: {}\nsword: {}\n");
        int after = one(parse(), "mypack:sword").codepoint();

        // The documented trade. Stable codepoints would mean a file mapping id
        // to number that must never be lost or reordered, which is exactly the
        // problem the item scheme was designed to delete. The rule that makes
        // it safe is elsewhere: resolve the id when you write the text.
        assertNotEquals(before, after);
    }

    @Test
    void twoNamespacesShareOneAllocation() throws IOException {
        write("other/pack.yml", "{}\n");
        write("mypack/fonts/a.yml", "sword: {}\n");
        write("other/fonts/a.yml", "apple: {}\n");

        IconDefinitions.Result result = parse();

        // One font file, so one number line. Two packs allocating separately
        // would hand out the same codepoint twice.
        assertNotEquals(one(result, "mypack:sword").codepoint(), one(result, "other:apple").codepoint());
    }

    @Test
    void anAscentAboveTheHeightIsRefusedBecauseTheGameDrawsNothing() throws IOException {
        write("mypack/fonts/a.yml", "sword:\n  height: 8\n  ascent: 20\n");

        IconDefinitions.Result result = parse();

        assertEquals(8, one(result, "mypack:sword").ascent());
        assertEquals(Diagnostic.Severity.WARNING, result.diagnostics().get(0).severity());
    }

    @Test
    void theDefaultsAreALineOfTextTall() throws IOException {
        write("mypack/fonts/a.yml", "sword: {}\n");

        IconInfo sword = one(parse(), "mypack:sword");

        assertEquals(8, sword.height());
        assertEquals(8, sword.ascent());
        assertEquals("sword", sword.file());
    }

    // ---- chat --------------------------------------------------------------

    @Test
    void aliasesAndAPermissionAreRead() throws IOException {
        write("mypack/fonts/a.yml", """
                heart:
                  aliases: ["<3", ":heart:", "two words", "<3"]
                  permission: mypack.icon.heart
                """);

        IconDefinitions.Result result = parse();
        IconInfo heart = one(result, "mypack:heart");

        assertEquals(List.of("<3", ":heart:"), heart.aliases());
        assertEquals("mypack.icon.heart", heart.permission().orElseThrow());
        // A word with a space in it could never match a word on its own.
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.message().contains("two words")));
    }

    @Test
    void anAliasTwoIconsShareBelongsToTheFirstAndTheOtherIsTold() throws IOException {
        write("mypack/fonts/a.yml", "heart:\n  aliases: [\"<3\"]\nlove:\n  aliases: [\"<3\", \"xo\"]\n");

        IconDefinitions.Result result = parse();

        assertEquals(List.of("<3"), one(result, "mypack:heart").aliases());
        assertEquals(List.of("xo"), one(result, "mypack:love").aliases());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.message().contains("already mypack:heart's")));
    }

    @Test
    void anIconWithNoChatKeysHasNoAliasesAndNoPermission() throws IOException {
        write("mypack/fonts/a.yml", "sword: {}\n");

        IconInfo sword = one(parse(), "mypack:sword");

        assertTrue(sword.aliases().isEmpty());
        assertTrue(sword.permission().isEmpty());
    }

    @Test
    void theEnginesOwnIconsTypeTheirAliasesInChat() throws IOException {
        write("mypack/fonts/a.yml", "heart:\n  aliases: [\"<3\"]\n");
        IconsImpl icons = new IconsImpl();
        icons.replace(parse().icons());

        assertEquals("hi " + one(parse(), "mypack:heart").character(),
                new ChatIcons(icons, true).replace("hi <3"));
    }

    // ---- the font file -------------------------------------------------

    @Test
    void iconsAreDeclaredInTheDefaultFont() throws IOException {
        write("mypack/fonts/a.yml", "sword:\n  height: 12\n  ascent: 10\n");
        write("mypack/assets/textures/font/sword.png", "PNG");

        String font = zip().get("assets/minecraft/font/default.json");

        // The default font, so an icon renders in an anvil-typed item name, a
        // sign and a scoreboard, not only where a plugin can set a font.
        assertTrue(font.contains("\"file\": \"mypack:font/sword.png\""), font);
        assertTrue(font.contains("\"height\": 12"), font);
        assertTrue(font.contains("\"ascent\": 10"), font);
        assertTrue(font.contains("\\uE000"), font);
    }

    @Test
    void anIconOnASheetIsTheSheetWithEveryOtherCellEmpty() throws IOException {
        write("mypack/fonts/a.yml", "smile:\n  file: faces\n  grid: { rows: 2, columns: 2, cell: 3 }\n");
        write("mypack/assets/textures/font/faces.png", "PNG");

        IconInfo smile = one(parse(), "mypack:smile");
        assertEquals(3, smile.cell());
        String font = zip().get("assets/minecraft/font/default.json");

        // The game's own grid cuts the sheet: two rows of two, NUL where
        // another cell is, so nothing is cropped and the sheet ships once.
        assertTrue(font.contains("\"chars\": [\"\\u0000\\u0000\", \"\\uE000\\u0000\"]"), font);
    }

    @Test
    void iconsCutFromOneSheetTheSameWayShareOneProvider() throws IOException {
        write("mypack/fonts/a.yml", """
                a: { file: faces, grid: { rows: 2, columns: 2, cell: 1 } }
                b: { file: faces, grid: { rows: 2, columns: 2, cell: 4 } }
                c: { file: faces, grid: { rows: 2, columns: 2, cell: 2 } }
                """);
        write("mypack/assets/textures/font/faces.png", "PNG");

        IconDefinitions.Result result = parse();
        String font = zip().get("assets/minecraft/font/default.json");

        // One provider, each icon's own character in its own cell. A provider
        // an icon had the game decode the sheet once for each and ask each of
        // them about every character in the default font, which is what made
        // a pack of a few thousand letters take a minute to load.
        assertEquals(1, count(font, "\"file\": \"mypack:font/faces.png\""), font);
        assertTrue(font.contains("\"chars\": [\"" + escape(one(result, "mypack:a")) + escape(one(result, "mypack:c"))
                + "\", \"\\u0000" + escape(one(result, "mypack:b")) + "\"]"), font);
    }

    @Test
    void aSheetCutAtAnotherHeightOrAscentIsAProviderOfItsOwn() throws IOException {
        write("mypack/fonts/a.yml", """
                a: { file: faces, grid: { rows: 2, columns: 2, cell: 1 }, height: 8, ascent: 7 }
                b: { file: faces, grid: { rows: 2, columns: 2, cell: 2 }, height: 8, ascent: 3 }
                c: { file: faces, grid: { rows: 2, columns: 2, cell: 3 }, height: 16, ascent: 7 }
                """);
        write("mypack/assets/textures/font/faces.png", "PNG");

        String font = zip().get("assets/minecraft/font/default.json");

        // Height and ascent are a provider's, not a cell's.
        assertEquals(3, count(font, "\"file\": \"mypack:font/faces.png\""), font);
    }

    @Test
    void twoIconsOfTheSameCellKeepAProviderEach() throws IOException {
        write("mypack/fonts/a.yml", """
                a: { file: faces, grid: { rows: 2, columns: 2, cell: 3 } }
                b: { file: faces, grid: { rows: 2, columns: 2, cell: 3 } }
                """);
        write("mypack/assets/textures/font/faces.png", "PNG");

        IconDefinitions.Result result = parse();
        String font = zip().get("assets/minecraft/font/default.json");

        // A cell draws one character, so the second name for a picture cannot
        // go in the first one's provider. Both still draw.
        assertEquals(2, count(font, "\"file\": \"mypack:font/faces.png\""), font);
        assertTrue(font.contains("\"\\u0000\\u0000\", \"" + escape(one(result, "mypack:a")) + "\\u0000\""), font);
        assertTrue(font.contains("\"\\u0000\\u0000\", \"" + escape(one(result, "mypack:b")) + "\\u0000\""), font);
    }

    private static String escape(IconInfo icon) {
        return String.format("\\u%04X", icon.codepoint());
    }

    private static int count(String text, String part) {
        int found = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length())) {
            found++;
        }
        return found;
    }

    @Test
    void aCellThatIsNotOnTheSheetIsTheWholePictureAndSaysSo() throws IOException {
        write("mypack/fonts/a.yml", "smile:\n  grid: { rows: 2, columns: 2, cell: 5 }\n");

        IconDefinitions.Result result = parse();

        assertEquals(1, one(result, "mypack:smile").rows());
        assertTrue(result.diagnostics().get(0).message().contains("grid.cell"));
    }

    @Test
    void theCodepointIsWrittenAsAnEscape() throws IOException {
        write("mypack/fonts/a.yml", "sword: {}\n");
        write("mypack/assets/textures/font/sword.png", "PNG");

        // Plain ASCII: a Private Use Area character survives some editors and
        // is mangled by the rest, and the failure looks like the icon simply
        // not existing.
        String font = zip().get("assets/minecraft/font/default.json");
        assertTrue(font.chars().allMatch(c -> c < 0x80), "the font file must be plain ASCII");
    }

    @Test
    void anIconWithNoImageIsAnError() throws IOException {
        write("mypack/fonts/a.yml", "sword: {}\n");

        BuildReport report = new PackBuilder().with(new FontAssets()).build(content, out, load());

        assertTrue(report.hasErrors());
        assertTrue(report.diagnostics(Diagnostic.Severity.ERROR).get(0).message()
                .contains("assets/mypack/textures/font/sword.png"));
    }

    @Test
    void aPacksOwnDefaultFontIsMergedAndAllocatedAround() throws IOException {
        write("mypack/fonts/a.yml", "sword: {}\n");
        write("mypack/assets/textures/font/sword.png", "PNG");
        // What a Studio pack in content/ carries: its own icon at U+E000.
        write("studio-x/pack.mcmeta", "{\"pack\":{\"pack_format\":46,\"description\":\"\"}}");
        write("studio-x/assets/minecraft/font/default.json",
                "{\"providers\":[{\"type\":\"bitmap\",\"file\":\"minecraft:font/heart.png\",\"ascent\":7,\"height\":8,\"chars\":[\"\\ue000\"]}]}");
        write("studio-x/assets/minecraft/textures/font/heart.png", "PNG");

        // Ours is moved past theirs, so neither hides the other.
        assertEquals(0xE001, one(parse(), "mypack:sword").codepoint());

        BuildReport report = new PackBuilder().with(new FontAssets()).build(content, out, load());
        assertFalse(report.hasErrors(), () -> report.diagnostics().toString());
        String font = zip().get("assets/minecraft/font/default.json");
        // Both survive: ours (which used to be dropped whole, every glyph in
        // the bundle a box) and theirs after it.
        assertTrue(font.contains("mypack:font/sword.png"), font);
        assertTrue(font.contains("minecraft:font/heart.png"), font);
        assertTrue(font.indexOf("mypack:font/sword.png") < font.indexOf("minecraft:font/heart.png"), font);
        assertTrue(font.chars().allMatch(c -> c < 0x80), "the font file must be plain ASCII");
    }

    @Test
    void anUnreadableDefaultFontIsRefusedLoudly() throws IOException {
        write("mypack/fonts/a.yml", "sword: {}\n");
        write("mypack/assets/textures/font/sword.png", "PNG");
        write("mypack/overrides/font/default.json", "not json");

        BuildReport report = new PackBuilder().with(new FontAssets()).build(content, out, load());

        // It would replace ours and delete every icon in the bundle, while the
        // pack that did it looked fine.
        assertTrue(report.hasErrors());
        assertTrue(report.diagnostics(Diagnostic.Severity.ERROR).get(0).message()
                .contains("default font that is not one RP Engine can read"));
    }

    @Test
    void noIconsMeansNoFontFile() throws IOException {
        write("mypack/items/a.yml", "ruby:\n  material: DIAMOND\n");

        assertFalse(zip().containsKey("assets/minecraft/font/default.json"));
    }

    // ---- putting one into text -----------------------------------------

    @Test
    void aPlaceholderBecomesTheCharacter() throws IOException {
        write("mypack/fonts/a.yml", "sword: {}\n");
        IconsImpl icons = new IconsImpl();
        icons.replace(parse().icons());

        String sword = one(parse(), "mypack:sword").character();

        // White, then back to the colour the line started with: see the
        // tests below for why.
        assertEquals("You hold a §f" + sword + "§r now", icons.format("You hold a :mypack:sword: now"));
    }

    // The game multiplies a glyph by its text's colour, so an icon in lore
    // with no colour of its own was lore's purple, and one after &7 was grey.

    @Test
    void anIconIsWhiteAndTheTextAfterItGetsItsColourBack() throws IOException {
        write("mypack/fonts/a.yml", "leaf: {}\n");
        IconsImpl icons = new IconsImpl();
        icons.replace(parse().icons());
        String leaf = icons.character(ContentId.parse("mypack:leaf").orElseThrow()).orElseThrow();

        assertEquals("§7§lFresh §f" + leaf + "§7§l ok",
                icons.format("§7§lFresh :mypack:leaf: ok"));
        String hex = "§x§e§5§3§9§3§5";
        assertEquals(hex + "a §f" + leaf + hex + " b", icons.format(hex + "a :mypack:leaf: b"));
        // After a reset there is nothing to restore but the line's own start.
        assertEquals("§7a§rb §f" + leaf + "§r c", icons.format("§7a§rb :mypack:leaf: c"));
    }

    @Test
    void iconsSideBySideAreOneWhiteStretch() throws IOException {
        write("mypack/fonts/a.yml", "leaf: {}\n");
        IconsImpl icons = new IconsImpl();
        icons.replace(parse().icons());
        String leaf = icons.character(ContentId.parse("mypack:leaf").orElseThrow()).orElseThrow();

        assertEquals("§7§f" + leaf + leaf + leaf + "§7 3/5",
                icons.format("§7:mypack:leaf::mypack:leaf::mypack:leaf: 3/5"));
    }

    @Test
    void aCharacterAlreadyInTheTextIsWhitenedToo() throws IOException {
        write("mypack/fonts/a.yml", "leaf: {}\n");
        IconsImpl icons = new IconsImpl();
        icons.replace(parse().icons());
        String leaf = icons.character(ContentId.parse("mypack:leaf").orElseThrow()).orElseThrow();

        assertEquals("§5§f" + leaf + "§5 x", icons.format("§5" + leaf + " x"));
        // Already white and plain: nothing to do.
        assertEquals("§f" + leaf + " x", icons.format("§f" + leaf + " x"));
    }

    @Test
    void anIdThatNamesNothingIsLeftExactlyAsWritten() {
        IconsImpl icons = new IconsImpl();

        // Text that silently loses a chunk of itself is much harder to
        // diagnose than text that still visibly says what was asked for.
        assertEquals("a :mypack:nope: b", icons.format("a :mypack:nope: b"));
    }

    @Test
    void ordinaryTextIsUntouched() {
        IconsImpl icons = new IconsImpl();

        assertEquals("no colons here", icons.format("no colons here"));
        assertEquals("12:30 and 14:00", icons.format("12:30 and 14:00"));
        assertEquals("", icons.format(null));
    }

    @Test
    void aPlaceholderMustNameItsNamespace() throws IOException {
        write("mypack/fonts/a.yml", "sword: {}\n");
        IconsImpl icons = new IconsImpl();
        icons.replace(parse().icons());

        // :sword: would mean guessing which pack, and that guess changes
        // answer the day a second pack is installed.
        assertEquals(":sword:", icons.format(":sword:"));
    }

    @Test
    void severalPlaceholdersInOneLine() throws IOException {
        write("mypack/fonts/a.yml", "sword: {}\napple: {}\n");
        IconsImpl icons = new IconsImpl();
        IconDefinitions.Result parsed = parse();
        icons.replace(parsed.icons());

        assertEquals("§f" + one(parsed, "mypack:apple").character() + one(parsed, "mypack:sword").character(),
                icons.format(":mypack:apple::mypack:sword:"));
        assertEquals(List.of(ContentId.parse("mypack:apple").orElseThrow(),
                        ContentId.parse("mypack:sword").orElseThrow()),
                List.copyOf(icons.ids()));
    }
}
