package ai.resourcepack.engine.core.pack;

import ai.resourcepack.engine.api.BuildReport;
import ai.resourcepack.engine.api.BuiltPack;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentSource;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.core.block.BlockAssets;
import ai.resourcepack.engine.core.block.BlockDefinitions;
import ai.resourcepack.engine.core.block.BlockStates;
import ai.resourcepack.engine.core.content.ContentFolderLoader;
import ai.resourcepack.engine.core.font.FontAssets;
import ai.resourcepack.engine.core.font.GlyphAllocator;
import ai.resourcepack.engine.core.item.ItemAssets;
import ai.resourcepack.engine.core.item.ItemDefinitions;
import ai.resourcepack.engine.core.item.ModelNumbers;
import ai.resourcepack.engine.core.registry.ContentRegistryImpl;
import ai.resourcepack.engine.core.textfx.TextEffectAssets;
import ai.resourcepack.engine.core.textfx.TextEffectDefinitions;
import ai.resourcepack.engine.core.textfx.TextEffectIds;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code bundles:}: packs a player holds on top of each other, and what each has to carry of the ones under it. */
class StackedBundlesTest {

    private static final String NOTE_BLOCK = "assets/minecraft/blockstates/note_block.json";
    private static final String PAPER = "assets/minecraft/models/item/paper.json";
    private static final String FONT = "assets/minecraft/font/default.json";

    private static final Logger LOG = Logger.getAnonymousLogger();

    @TempDir
    Path root;

    @AfterEach
    void oneBundleAgain() {
        GlyphAllocator.shared("");
    }

    private static void write(Path content, String path, String text) throws IOException {
        Path file = content.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    /** A pack with one of everything two stacked bundles would fight over. */
    private static void pack(Path content, String namespace, String bundle) throws IOException {
        write(content, namespace + "/pack.yml", "name: x\nbundles: [" + bundle + "]\n");
        write(content, namespace + "/blocks/b.yml", namespace + "_block:\n  model: cube\n");
        write(content, namespace + "/assets/models/cube.json",
                "{\"parent\":\"minecraft:block/cube_all\",\"textures\":{\"all\":\"minecraft:block/stone\"}}");
        write(content, namespace + "/items/i.yml", namespace + "_gem:\n  material: PAPER\n  texture: item/gem\n");
        write(content, namespace + "/fonts/f.yml", namespace + "_icon:\n  file: icon\n  height: 8\n  ascent: 7\n");
        write(content, namespace + "/text-effects/t.yml", namespace + "_fx:\n  glsl: |\n"
                + "    vec4 effect(Fx f) { return vec4(" + effect(namespace) + ", 0.0, 0.0, 1.0); }\n");
        for (String png : List.of("item/gem", "font/icon")) {
            Path file = content.resolve(namespace + "/assets/textures/" + png + ".png");
            Files.createDirectories(file.getParent());
            Files.write(file, Images.png(new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB)));
        }
    }

    /** A number only this pack's text effect has in it. */
    private static String effect(String namespace) {
        return "0." + (10000 + Math.floorMod(namespace.hashCode(), 80000));
    }

    private BuildReport build(Path server, List<String> order) throws IOException {
        Path content = server.resolve("content");
        GlyphAllocator.shared(order.isEmpty() ? "" : order.get(0));
        LoadReport loaded = new ContentFolderLoader(new ContentRegistryImpl()).load(content, ContentSource.AUTHORED);
        BlockStates states = new BlockStates(server.toFile());
        states.load(LOG);
        Set<String> extras = Bundles.extras(loaded.packs(), order.isEmpty() ? "" : order.get(0));
        states.extras(extras);
        BlockDefinitions.parse(loaded).blocks().values().forEach(states::numberFor);
        states.save(LOG);
        ModelNumbers numbers = new ModelNumbers(server.toFile());
        numbers.load(LOG);
        numbers.extras(extras);
        numbers.assignAll(ItemDefinitions.parse(loaded).items().keySet());
        numbers.save(LOG);
        TextEffectDefinitions.Result effects = TextEffectDefinitions.parse(loaded, name -> null);
        TextEffectIds ids = new TextEffectIds(server.resolve("effects.properties"), 32);
        ids.load(LOG);
        Map<ContentId, Integer> indices = ids.assign(effects.effects().keySet(), Set.of(), extras);
        ids.save(LOG);
        return new PackBuilder(PackBuilder.PACK_FORMAT, "x")
                .with(new ItemAssets(numbers, false))
                .with(new FontAssets())
                .with(new BlockAssets(states))
                .with(new TextEffectAssets(effects.effects(), indices, PackBuilder.PACK_FORMAT))
                .stacked(order)
                .build(content, server.resolve("out"), loaded);
    }

    private static BuiltPack bundle(BuildReport report, String name) {
        return report.packs().stream().filter(pack -> pack.bundle().equals(name)).findFirst().orElseThrow();
    }

    private static String file(BuildReport report, String bundle, String path) throws IOException {
        try (ZipFile zip = new ZipFile(bundle(report, bundle).file().toFile())) {
            var entry = zip.getEntry(path);
            return entry == null ? null : new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String effectShader(BuildReport report, String bundle) throws IOException {
        StringBuilder all = new StringBuilder();
        try (ZipFile zip = new ZipFile(bundle(report, bundle).file().toFile())) {
            for (var entry : java.util.Collections.list(zip.entries())) {
                if (entry.getName().contains("/shaders/")) {
                    all.append(new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        return all.toString();
    }

    @Test
    void anUpperBundleCarriesWhatTheGameWouldTakeFromItAlone() throws IOException {
        Path server = root.resolve("server");
        // Named to sort before the shared pack, which must not decide the order.
        pack(server.resolve("content"), "arena", "arena");
        pack(server.resolve("content"), "shared", "main");
        BuildReport report = build(server, List.of("main", "arena"));

        assertEquals(List.of("main", "arena"), report.packs().stream().map(BuiltPack::bundle).toList());
        String states = file(report, "arena", NOTE_BLOCK);
        assertTrue(states.contains("arena:block/arena_block") && states.contains("shared:block/shared_block"), states);
        String paper = file(report, "arena", PAPER);
        assertTrue(paper.contains("arena:item/arena_gem") && paper.contains("shared:item/shared_gem"), paper);
        // Named, not shipped: the shared pack is under it and has the files.
        assertNull(file(report, "arena", "assets/shared/models/block/shared_block.json"));
        assertNull(file(report, "arena", "assets/shared/models/item/shared_gem.json"));

        // And never the other way up.
        assertFalse(file(report, "main", NOTE_BLOCK).contains("arena"));
        assertFalse(file(report, "main", PAPER).contains("arena"));

        // Fonts add up across packs, so each draws its own, on characters of its own.
        assertFalse(file(report, "arena", FONT).contains("shared"));
        String upper = effectShader(report, "arena");
        assertTrue(upper.contains(effect("arena")) && upper.contains(effect("shared")), "one text shader runs, so it draws both");
        assertTrue(effectShader(report, "main").contains(effect("shared")));
        assertFalse(effectShader(report, "main").contains(effect("arena")));
        assertTrue(report.diagnostics().isEmpty(), report.diagnostics().toString());
    }

    @Test
    void theSharedPackIsTheSameFileWhateverIsStackedOnIt() throws IOException {
        Path lobby = root.resolve("lobby");
        pack(lobby.resolve("content"), "shared", "main");
        Path survival = root.resolve("survival");
        pack(survival.resolve("content"), "arena", "arena");
        pack(survival.resolve("content"), "shared", "main");
        pack(survival.resolve("content"), "zoo", "zoo");

        assertEquals(bundle(build(lobby, List.of()), "main").sha1(),
                bundle(build(survival, List.of("main", "arena", "zoo")), "main").sha1());

        // Content added later on, to the extras first and then to what is shared,
        // which is what one line of numbers would have got wrong.
        pack(survival.resolve("content"), "castle", "arena");
        build(survival, List.of("main", "arena", "zoo"));
        pack(lobby.resolve("content"), "shared_too", "main");
        pack(survival.resolve("content"), "shared_too", "main");
        assertEquals(bundle(build(lobby, List.of()), "main").sha1(),
                bundle(build(survival, List.of("main", "arena", "zoo")), "main").sha1());
    }

    @Test
    void withoutARuleBundlesKnowNothingOfEachOther() throws IOException {
        Path server = root.resolve("server");
        pack(server.resolve("content"), "arena", "arena");
        pack(server.resolve("content"), "shared", "main");
        BuildReport report = build(server, List.of());
        assertFalse(file(report, "arena", NOTE_BLOCK).contains("shared"));
        assertFalse(file(report, "main", NOTE_BLOCK).contains("arena"));
    }

    @Test
    void twoBundlesReplacingOneShaderAreWarnedAbout() throws IOException {
        Path server = root.resolve("server");
        for (String name : List.of("one", "two")) {
            write(server.resolve("content"), name + "/pack.yml", "name: x\nbundles: [" + name + "]\n");
            write(server.resolve("content"), name + "/overrides/shaders/core/rendertype_text.fsh", "// " + name);
        }
        assertTrue(build(server, List.of()).diagnostics().isEmpty());
        BuildReport stacked = build(server, List.of("one", "two"));
        assertEquals(1, stacked.diagnostics().size(), stacked.diagnostics().toString());
        assertTrue(stacked.diagnostics().get(0).toString().contains("rendertype_text.fsh"));
    }
}
