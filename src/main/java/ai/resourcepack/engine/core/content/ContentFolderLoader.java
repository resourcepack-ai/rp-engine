package ai.resourcepack.engine.core.content;

import ai.resourcepack.engine.api.ClaimResult;
import ai.resourcepack.engine.api.ContentDefinition;
import ai.resourcepack.engine.api.ContentEntry;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentKind;
import ai.resourcepack.engine.api.ContentRegistration;
import ai.resourcepack.engine.api.ContentSource;
import ai.resourcepack.engine.api.DefinitionNode;
import ai.resourcepack.engine.api.Diagnostic;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.api.McVersion;
import ai.resourcepack.engine.api.Namespace;
import ai.resourcepack.engine.api.PackMeta;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.migrate.FormerIds;
import ai.resourcepack.engine.core.pack.PlainPack;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Reads a folder of hand-authored content and registers what it finds.
 *
 * <p>The format is specified in {@code FORMAT.md} and this class is tested
 * against that document rather than the other way round. Internal; a host
 * calls it and reads the {@link LoadReport} it returns.
 *
 * <p>Nothing here touches Bukkit, which is why the whole format is testable
 * against a temp directory with no server running.
 */
public final class ContentFolderLoader {

    /**
     * Which top-level folder inside a pack yields which kind.
     *
     * <p><strong>A category exists only if something reads it.</strong> A
     * folder that loads, registers ids and is then never looked at is worse
     * than no folder at all: it is an afternoon spent writing content that
     * does nothing, with no error to explain why. So there is no
     * {@code models/} — a placed model is an item you can put down, declared
     * in a {@code place:} block on the item, because an id is unique across
     * the registry and one chair cannot be two ids without the format feeling
     * like paperwork. There is no {@code blocks/}, because custom blocks are
     * not a feature here. And there is no {@code emotes/} yet: emote keyframes
     * arrive from a Studio push, and the day they can be hand-written is the
     * day this gains a line.
     *
     * <p>Anything else is warned about by name, which is what tells somebody
     * they have typed {@code item/} or {@code Sounds/}.
     */
    private static final Map<String, ContentKind> CATEGORIES = categories();

    /**
     * Folders that hold raw files rather than definitions, and are never
     * walked for them. The builder is what reads these; see FORMAT.md for
     * where each one lands in the built pack.
     */
    private static final Set<String> ASSET_FOLDERS = Set.of("assets", "overrides",
            // ItemsAdder's own layout keeps art at the pack root. Read by the
            // builder from there as well, so warning about it would be telling
            // somebody off for a folder that works.
            "textures", "models", "sounds", "font",
            // ItemsAdder's configs/, read as their configs below.
            ContentFolderLoader.ITEMS_ADDER_CONFIGS,
            // ModelEngine's layout: a folder of .bbmodel blueprints. Read as
            // content rather than as definitions, below.
            "blueprints",
            // BetterModel's: its models/ (read as blueprints, alongside
            // ItemsAdder's art there), players/ (its player animations, read
            // as emotes) and build/, the pack it generated, which is output.
            "players", "build",
            // CraftEngine's layout: configuration/ is read by its translator,
            // resourcepack/ is copied by the builder, and subpacks/ holds
            // more of both. blueprint/ is its own Blockbench folder, which
            // nothing here reads, but it is not a mistake either.
            "configuration", ai.resourcepack.engine.core.item.ModelSources.RESOURCE_PACK, "subpacks", "blueprint");

    /** The folder an ItemsAdder pack keeps its configs in. */
    static final String ITEMS_ADDER_CONFIGS = "configs";

    /**
     * Kinds that are NOT put into the id space.
     *
     * <p>A recipe is not content, it is a rule about content: nothing ships in
     * the pack for it, nothing references it by id, and no asset path derives
     * from it. Registering one would mean {@code mypack:ruby_cube} could be an
     * item or a recipe but never both — and naming a recipe after the thing it
     * makes is the first thing anybody writes.
     *
     * <p>An entity is the same case: nothing ships for it, it is spawned by
     * its id and never worn, given or placed by it, and naming a dragon mob
     * after the dragon model it wears is the first thing anybody writes. While
     * it was registered the two could not share an id, so the item a
     * {@code .bbmodel} makes was refused as already defined and the mob
     * spawned as the plain vanilla one.
     *
     * <p>They still get a {@link ContentDefinition} and are still unique within
     * their own kind, so two recipes cannot quietly share a name either.
     */
    private static final Set<ContentKind> UNREGISTERED =
            Set.of(ContentKind.RECIPE, ContentKind.ENTITY, ContentKind.SKILL, ContentKind.DROP_TABLE,
                    ContentKind.SPAWNER);

    private static final String PACK_FILE = "pack.yml";

    private final ContentRegistration registration;

    /**
     * The Minecraft the server runs, for CraftEngine's version keys
     * ({@code $$>=1.21.4}). Null means newer than anything, which is what a
     * test or a tool without a server gets.
     */
    private final McVersion version;

    public ContentFolderLoader(ContentRegistration registration) {
        this(registration, null);
    }

    public ContentFolderLoader(ContentRegistration registration, McVersion version) {
        this.registration = registration;
        this.version = version;
    }

    private static Map<String, ContentKind> categories() {
        Map<String, ContentKind> map = new LinkedHashMap<>();
        map.put("items", ContentKind.ITEM);
        map.put("blocks", ContentKind.BLOCK);
        map.put("sounds", ContentKind.SOUND);
        map.put("fonts", ContentKind.FONT);
        // Nexo and Oraxen call bitmap font definitions glyphs. The loader
        // recognises their distinct shape before translating them below.
        map.put("glyphs", ContentKind.FONT);
        map.put("screens", ContentKind.SCREEN);
        map.put("huds", ContentKind.HUD);
        map.put("dialogs", ContentKind.DIALOG);
        map.put("recipes", ContentKind.RECIPE);
        map.put("entities", ContentKind.ENTITY);
        map.put("liquids", ContentKind.LIQUID);
        map.put("vehicles", ContentKind.VEHICLE);
        // Emote keyframes, as the JSON a Studio push carries - see
        // AuthoredEmotes. The one category that reads .json as well as YAML,
        // because that is the form the editor exports and nobody should have
        // to convert keyframes by hand.
        map.put("emotes", ContentKind.EMOTE);
        // 3D armour: a set names a .bbmodel with MythicArmors' bone names in
        // it; see Armor3dDefinitions.
        map.put("armor3d", ContentKind.ARMOR3D);
        // 3D shader objects and their sequences; see ObjectDefinitions.
        map.put("objects", ContentKind.OBJECT);
        // Text effects, a preset or GLSL each; see TextEffectDefinitions.
        map.put("text-effects", ContentKind.TEXT_EFFECT);
        // VFX, a preset or a recipe each; see VfxDefinitions.
        map.put("vfx", ContentKind.VFX);
        // Music, a playlist of sounds each; see MusicDefinitions.
        map.put("music", ContentKind.MUSIC);
        // Mob skills, in MythicMobs' own metaskill shape; see SkillDefinitions.
        map.put("skills", ContentKind.SKILL);
        // Drop tables, MythicMobs' shape (and its folder's spelling too); see MobLoot.
        map.put("drop-tables", ContentKind.DROP_TABLE);
        map.put("droptables", ContentKind.DROP_TABLE);
        // Fixed-point mob spawners; see Spawners.
        map.put("spawners", ContentKind.SPAWNER);
        // Scoreboards, a sidebar each; see ScoreboardDefinitions.
        map.put("scoreboards", ContentKind.SCOREBOARD);
        // Boss bars, text at the top of the screen; see BossBarDefinitions.
        map.put("bossbars", ContentKind.BOSS_BAR);
        map.put("boss-bars", ContentKind.BOSS_BAR);
        // Cosmetics, a 3D armour model worn in no armour slot; see CosmeticDefinitions.
        map.put("cosmetics", ContentKind.COSMETIC);
        return Map.copyOf(map);
    }

    /**
     * Loads every pack under {@code root}.
     *
     * <p>Packs are visited in sorted order so that two servers with the same
     * folder on disk load it the same way. That matters more than it looks:
     * once bundles are built from this, load order reaching the output would
     * make the built zip differ between machines and cost every player a
     * redownload.
     *
     * @param root   the content folder, which is allowed not to exist
     * @param source which front door these packs count as
     */
    public LoadReport load(Path root, ContentSource source) {
        return load(root, source, Map.of());
    }

    /**
     * As {@link #load(Path, ContentSource)}, plus resource packs from outside
     * the content folder ({@code pack.merge}), by namespace. Each is read as a
     * plain resource pack in the content folder would be: art for the build,
     * defining nothing.
     */
    public LoadReport load(Path root, ContentSource source, Map<String, Path> merged) {
        List<PackMeta> packs = new ArrayList<>();
        List<ContentDefinition> definitions = new ArrayList<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        formerIds = new FormerIds();

        if (root == null || source == null || !Files.isDirectory(root)) {
            return LoadReport.empty();
        }

        // CraftEngine content is gathered from every pack before any pack is
        // translated: its templates, language text and blocks are shared
        // between packs. See CraftEngine.
        CraftEngine.Library craftEngine = gatherCraftEngine(root, diagnostics);

        for (Path folder : sortedChildren(root, diagnostics, "")) {
            if (Files.isDirectory(folder)) {
                loadPack(root, folder, source, packs, definitions, diagnostics, craftEngine);
            }
        }
        for (Map.Entry<String, Path> pack : merged.entrySet()) {
            ClaimResult claim = registration.claim(pack.getKey(), source);
            if (!claim.success()) {
                diagnostics.add(Diagnostic.error(pack.getValue().toString(), claimMessage(pack.getKey(), claim)));
                continue;
            }
            packs.add(PackMeta.of(pack.getKey(), source, null, null, null, List.of()));
        }
        return LoadReport.of(packs, definitions, diagnostics, defaultFontCodepoints(root, packs, merged));
    }

    private FormerIds formerIds = new FormerIds();

    /**
     * What ItemsAdder, Nexo and Oraxen called the items the last load read out
     * of their files, for recognising the ones players already own.
     */
    public FormerIds formerIds() {
        return formerIds;
    }

    /** Whether this is something a player can be holding: a block is an item too. */
    private static boolean held(ContentKind kind) {
        return kind == ContentKind.ITEM || kind == ContentKind.BLOCK;
    }

    /**
     * The characters the packs' own {@code font/default.json} files draw,
     * wherever a pack can put that file: a plain resource pack's
     * {@code assets/minecraft/}, a content pack's {@code resourcepack/assets/minecraft/}
     * and its {@code overrides/}. The engine's glyphs share that file and are
     * allocated around these. See {@link LoadReport#takenCodepoints()}.
     */
    private static Set<Integer> defaultFontCodepoints(Path root, List<PackMeta> packs, Map<String, Path> merged) {
        Set<Integer> taken = new java.util.TreeSet<>();
        for (PackMeta pack : packs) {
            Path folder = merged.getOrDefault(pack.namespace(), root.resolve(pack.namespace()));
            List<Path> fonts = PlainPack.is(folder) || merged.containsKey(pack.namespace())
                    ? List.of(folder.resolve("assets/minecraft/font/default.json"))
                    : List.of(folder.resolve("resourcepack/assets/minecraft/font/default.json"),
                    folder.resolve("overrides/font/default.json"));
            for (Path font : fonts) {
                if (!Files.isRegularFile(font)) {
                    continue;
                }
                try {
                    ai.resourcepack.engine.core.font.FontAssets.codepointsOf(Files.readAllBytes(font), taken);
                } catch (IOException ignored) {
                    // Unreadable now is unreadable to the build too, which says so.
                }
            }
        }
        return taken;
    }

    /** Every CraftEngine file in every enabled pack, read and gathered; see {@link CraftEngine.Library}. */
    private CraftEngine.Library gatherCraftEngine(Path root, List<Diagnostic> diagnostics) {
        CraftEngine.Library library = new CraftEngine.Library(version);
        for (Path folder : sortedChildren(root, new ArrayList<>(), "")) {
            String name = folder.getFileName().toString();
            if (!Files.isDirectory(folder) || !ContentId.isValidNamespace(name)) {
                continue;
            }
            DefinitionNode packNode = DefinitionNode.empty();
            Path packFile = folder.resolve(PACK_FILE);
            if (Files.isRegularFile(packFile)) {
                packNode = readMap(packFile, relative(root, packFile), new ArrayList<>()).orElse(DefinitionNode.empty());
                packNode = DefinitionNode.of(library.resolve(packNode.values()));
            }
            if (!enabled(packNode)) {
                continue;
            }
            List<Path> files = craftEngineFiles(folder, packNode, library, diagnostics, relative(root, folder));
            if (files.isEmpty()) {
                continue;
            }
            CraftEngine.Pack pack = null;
            for (Path file : files) {
                String origin = relative(root, file);
                boolean configuration = isUnder(folder, file, "configuration") || isUnder(folder, file, "subpacks");
                // A configuration/ file is CraftEngine's wherever it is read
                // from, so its YAML errors are reported here; anything else is
                // read again by the other loaders, which report them there.
                Optional<DefinitionNode> document = readMap(file, origin,
                        configuration ? diagnostics : new ArrayList<>());
                if (document.isEmpty() || (!configuration && !CraftEngine.looksLikeOne(document.get()))) {
                    continue;
                }
                if (pack == null) {
                    String namespace = packNode.string("namespace").orElse(name);
                    pack = library.pack(name, namespace, folder);
                }
                library.add(pack, origin, library.resolve(document.get().values()));
            }
        }
        library.prepare(diagnostics);
        return library;
    }

    /** {@code enabled: false} parks a pack of ours; {@code enable: false} is CraftEngine's spelling of it. */
    private static boolean enabled(DefinitionNode packNode) {
        return packNode.bool("enabled").orElse(packNode.bool("enable").orElse(Boolean.TRUE));
    }

    private static boolean isUnder(Path folder, Path file, String child) {
        return file.startsWith(folder.resolve(child));
    }

    /**
     * Where CraftEngine files may be in a pack folder: its own
     * {@code configuration/} tree and those of the subpacks its pack.yml
     * turns on, and - for one of their files dropped into a pack of ours -
     * loose in the folder or in a category folder.
     */
    private List<Path> craftEngineFiles(Path folder, DefinitionNode packNode, CraftEngine.Library library,
                                        List<Diagnostic> diagnostics, String origin) {
        List<Path> files = new ArrayList<>();
        for (Path child : list(folder, new ArrayList<>(), origin, path -> true)) {
            if (!Files.isDirectory(child) && isYaml(child)) {
                files.add(child);
            }
        }
        for (String category : CATEGORIES.keySet()) {
            Path directory = folder.resolve(category);
            if (Files.isDirectory(directory)) {
                files.addAll(sortedYamlFiles(directory, new ArrayList<>(), origin));
            }
        }
        Path configuration = folder.resolve("configuration");
        if (Files.isDirectory(configuration)) {
            files.addAll(sortedDefinitionFiles(configuration, diagnostics, origin, true));
        }
        Object subpacks = packNode.raw("subpacks");
        if (subpacks instanceof Map<?, ?> declared) {
            for (Map.Entry<?, ?> subpack : declared.entrySet()) {
                if (!CraftEngine.truthy(subpack.getValue())) {
                    continue;
                }
                Path directory = folder.resolve("subpacks").resolve(String.valueOf(subpack.getKey()));
                Path subConfiguration = directory.resolve("configuration");
                if (Files.isDirectory(subConfiguration)) {
                    files.addAll(sortedDefinitionFiles(subConfiguration, diagnostics, origin, true));
                }
                if (Files.isDirectory(directory.resolve(ai.resourcepack.engine.core.item.ModelSources.RESOURCE_PACK))) {
                    diagnostics.add(Diagnostic.warning(origin + "/subpacks/" + subpack.getKey(),
                            Messages.get("console.content.this-subpacks-resourcepack-folder-is",
                                    "origin", origin)));
                }
            }
        }
        return files;
    }

    private void loadPack(Path root, Path folder, ContentSource source,
                          List<PackMeta> packs, List<ContentDefinition> definitions,
                          List<Diagnostic> diagnostics, CraftEngine.Library craftEngine) {
        String namespace = folder.getFileName().toString();
        String origin = relative(root, folder);

        if (!ContentId.isValidNamespace(namespace)) {
            diagnostics.add(Diagnostic.error(origin,
                    Messages.get("console.content.folder-name-is-not-a")));
            return;
        }

        if (PlainPack.is(folder)) {
            // An ordinary resource pack: art for the built pack and nothing
            // to define, so its overlay folders are not read as categories.
            ClaimResult claim = registration.claim(namespace, source);
            if (!claim.success()) {
                diagnostics.add(Diagnostic.error(origin, claimMessage(namespace, claim)));
                return;
            }
            packs.add(PackMeta.of(namespace, source, null, null, null, List.of()));
            warnYamlInPlainPack(root, folder, namespace, diagnostics);
            return;
        }

        Path packFile = folder.resolve(PACK_FILE);
        boolean itemsAdder = !Files.isRegularFile(packFile) && holdsItemsAdderConfig(folder, diagnostics, origin);
        boolean nexoOraxen = !Files.isRegularFile(packFile) && !itemsAdder
                && holdsNexoOraxenConfig(folder, diagnostics, origin);
        boolean craftEngineOnly = !Files.isRegularFile(packFile) && !itemsAdder && !nexoOraxen
                && craftEngine.packs.containsKey(namespace);
        // ModelEngine's and BetterModel's plugin folders: Blockbench files and
        // nothing that would be a pack.yml.
        boolean modelsOnly = !Files.isRegularFile(packFile) && !itemsAdder && !nexoOraxen && !craftEngineOnly
                && (holdsBbmodels(folder.resolve("blueprints")) || holdsBbmodels(folder.resolve("models"))
                || holdsBbmodels(folder.resolve("players")));
        if (!Files.isRegularFile(packFile) && !itemsAdder && !nexoOraxen && !craftEngineOnly && !modelsOnly) {
            diagnostics.add(Diagnostic.error(origin,
                    Messages.get("console.content.no-so-this-is-not", "pack-file", PACK_FILE)));
            return;
        }

        DefinitionNode packNode;
        if (itemsAdder || nexoOraxen || craftEngineOnly || modelsOnly) {
            // An ItemsAdder pack folder is their contents/<namespace>/, which
            // has no pack.yml in it. Everything pack.yml would have said has a
            // sensible default, so one is not demanded of somebody whose only
            // mistake was having a pack from somewhere else.
            packNode = DefinitionNode.empty();
        } else {
            Optional<DefinitionNode> meta = readMap(packFile, relative(root, packFile), diagnostics);
            if (meta.isEmpty()) {
                return;
            }
            packNode = meta.get();
        }

        if (!enabled(packNode)) {
            return;
        }

        ClaimResult claim = registration.claim(namespace, source);
        if (!claim.success()) {
            diagnostics.add(Diagnostic.error(origin, claimMessage(namespace, claim)));
            return;
        }
        Namespace claimed = claim.namespace().orElseThrow();

        List<String> bundles = validBundles(packNode, relative(root, packFile), diagnostics);
        packs.add(PackMeta.of(namespace, source,
                // CraftEngine's pack.yml has a description and no name.
                packNode.string("name").or(() -> packNode.string("description")).orElse(null),
                packNode.string("author").orElse(null),
                packNode.string("version").orElse(null),
                bundles));

        for (Path child : sortedChildren(folder, diagnostics, origin)) {
            String name = child.getFileName().toString();
            if (!Files.isDirectory(child)) {
                continue;
            }
            ContentKind kind = CATEGORIES.get(name);
            if (kind != null) {
                loadCategory(root, child, kind, claimed, definitions, diagnostics);
            } else if (!ASSET_FOLDERS.contains(name) && !name.startsWith(".")) {
                diagnostics.add(Diagnostic.warning(relative(root, child),
                        Messages.get("console.content.not-a-content-category-so",
                                "options", CATEGORIES.keySet())));
            }
        }

        // ItemsAdder keeps its configs as loose files in the pack folder, so
        // they are read from where they already are. This runs for our own
        // packs too: dropping one of their files into a pack of yours works,
        // which is the whole point.
        loadItemsAdderConfigs(root, folder, claimed, definitions, diagnostics);
        loadNexoOraxenConfigs(root, folder, claimed, definitions, diagnostics);
        warnNestedPacks(root, folder, diagnostics);
        loadCraftEngine(craftEngine, claimed, definitions, diagnostics);
        // An ItemsAdder pack keeps its own art in models/, so only a pack
        // that is not one reads BetterModel's .bbmodel files from there.
        loadBlueprints(root, folder, claimed, definitions, diagnostics, !itemsAdder);
        loadEntityModels(root, folder, claimed, definitions, diagnostics);
        loadPlayerAnimations(root, folder, claimed, definitions, diagnostics);
    }

    /** Whether a folder holds a {@code .bbmodel} anywhere under it. */
    private static boolean holdsBbmodels(Path folder) {
        if (!Files.isDirectory(folder)) {
            return false;
        }
        try (java.util.stream.Stream<Path> files = Files.walk(folder)) {
            return files.anyMatch(file -> file.getFileName().toString().endsWith(".bbmodel"));
        } catch (java.io.IOException e) {
            return false;
        }
    }

    /**
     * BetterModel's player animations, as emotes; see
     * {@link BetterModelPlayers}.
     */
    private void loadPlayerAnimations(Path root, Path folder, Namespace namespace,
                                      List<ContentDefinition> definitions, List<Diagnostic> diagnostics) {
        Path players = folder.resolve("players");
        if (!Files.isDirectory(players)) {
            return;
        }
        Set<ContentId> seen = new HashSet<>();
        for (Path file : blueprintFiles(players, diagnostics, relative(root, players))) {
            String origin = relative(root, file);
            String name = file.getFileName().toString();
            String stem = name.substring(0, name.length() - ".bbmodel".length()).toLowerCase(Locale.ROOT);
            byte[] bytes;
            try {
                bytes = Files.readAllBytes(file);
            } catch (java.io.IOException e) {
                diagnostics.add(Diagnostic.warning(origin,
                        Messages.get("console.content.could-not-be-read", "error", e.getMessage())));
                continue;
            }
            for (Map.Entry<String, Map<String, Object>> emote
                    : BetterModelPlayers.emotes(bytes, stem, origin, diagnostics).entrySet()) {
                DefinitionNode document = DefinitionNode.of(Map.of(emote.getKey(), emote.getValue()));
                define(ContentKind.EMOTE, namespace, document, emote.getKey(), origin, seen, definitions,
                        diagnostics);
            }
        }
    }

    /** This pack's CraftEngine content, translated; see {@link CraftEngine}. */
    private void loadCraftEngine(CraftEngine.Library library, Namespace namespace,
                                 List<ContentDefinition> definitions, List<Diagnostic> diagnostics) {
        Set<ContentId> seen = new HashSet<>();
        for (CraftEngine.Output output : library.translate(namespace.name(), diagnostics)) {
            Map<String, Object> document = new LinkedHashMap<>();
            document.put(output.path(), output.body());
            define(output.kind(), namespace, DefinitionNode.of(document), output.path(), output.origin(),
                    seen, definitions, diagnostics);
        }
    }

    /**
     * ModelEngine blueprints, as items that wear them.
     *
     * <p>A blueprint is a {@code .bbmodel} in a {@code blueprints/} folder, and
     * that is the whole of ModelEngine's content format — there is no YAML to
     * translate, because their models carry everything in the save file. What
     * is missing on this side is the thing that OWNS a model: an id somebody
     * can give, place, or bind to a mob. So each blueprint becomes one, named
     * after the file.
     *
     * <p>The bone names already mean the same thing in both engines — {@code
     * h_}, {@code b_}, {@code p_seat}, {@code mount}, {@code tag_name} are
     * ModelEngine's, adopted deliberately so a rig somebody already has works
     * here. See FORMAT.md.
     */
    private void loadBlueprints(Path root, Path folder, Namespace namespace,
                                List<ContentDefinition> definitions,
                                List<Diagnostic> diagnostics, boolean readModelsFolder) {
        Set<ContentId> seen = new HashSet<>();
        // ModelEngine keeps them in blueprints/, BetterModel in models/.
        for (String where : readModelsFolder ? List.of("blueprints", "models") : List.of("blueprints")) {
            Path blueprints = folder.resolve(where);
            if (!Files.isDirectory(blueprints)) {
                continue;
            }
            for (Path file : blueprintFiles(blueprints, diagnostics, relative(root, blueprints))) {
                String origin = relative(root, file);
                String name = file.getFileName().toString();
                String path = name.substring(0, name.length() - ".bbmodel".length())
                        .toLowerCase(Locale.ROOT);
                if (!ContentId.isValidPath(path)) {
                    diagnostics.add(Diagnostic.warning(origin, path,
                            Messages.get("console.content.blueprints-file-name-is-its")));
                    continue;
                }
                // A pack wanting more says so in items/ under the same id, and
                // that wins, because a definition somebody wrote beats one
                // derived from a file name - it was defined first, and the
                // duplicate is reported below rather than silently dropped.
                // The model is named by where it is under the folder, so one in
                // a subfolder is found; the id is the file's name alone.
                String relativeModel = blueprints.relativize(file).toString().replace('\\', '/');
                relativeModel = relativeModel.substring(0, relativeModel.length() - ".bbmodel".length());

                // An item of the plainest kind: a thing that wears the model.
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("material", "PAPER");
                item.put("model", relativeModel);
                DefinitionNode document = DefinitionNode.of(Map.of(path, item));
                define(ContentKind.ITEM, namespace, document, path, origin, seen,
                        definitions, diagnostics);
            }
        }
    }

    /**
     * An item for each entity whose {@code model:} names a model file of this
     * pack that no item wears.
     *
     * <p>A mob's model is drawn by an item riding it, but nobody holds a
     * dragon in their hand, so making somebody write an item to own the model
     * is paperwork. This is what a blueprint gets, for the same reason, and a
     * placed piece's state model already works without one.
     */
    private void loadEntityModels(Path root, Path folder, Namespace namespace,
                                  List<ContentDefinition> definitions, List<Diagnostic> diagnostics) {
        Set<ContentId> items = new HashSet<>();
        List<ContentId> wanted = new ArrayList<>();
        for (ContentDefinition definition : definitions) {
            if (definition.kind() == ContentKind.ITEM) {
                items.add(definition.id());
            } else if (definition.kind() == ContentKind.ENTITY
                    && definition.id().namespace().equals(namespace.name())) {
                definition.body().string("model").flatMap(ContentId::parse)
                        .filter(model -> model.namespace().equals(namespace.name()))
                        .ifPresent(wanted::add);
            }
        }
        Set<ContentId> seen = new HashSet<>();
        for (ContentId model : wanted) {
            // Added here rather than left to define(), which only records
            // unregistered kinds: two mobs wearing one model asked for its
            // item twice, and the second was reported as a clash.
            if (items.contains(model) || !seen.add(model)) {
                continue;
            }
            Path models = folder.resolve("assets").resolve("models");
            if (!Files.isRegularFile(models.resolve(model.path() + ".bbmodel"))
                    && !Files.isRegularFile(models.resolve(model.path() + ".json"))) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("material", "PAPER");
            item.put("model", model.path());
            define(ContentKind.ITEM, namespace, DefinitionNode.of(Map.of(model.path(), item)), model.path(),
                    relative(root, models), seen, definitions, diagnostics);
        }
    }

    private List<Path> blueprintFiles(Path folder, List<Diagnostic> diagnostics, String origin) {
        List<Path> found = new ArrayList<>();
        for (Path child : list(folder, diagnostics, origin, path -> true)) {
            if (Files.isDirectory(child)) {
                // Subfolders organise; like every other category, they
                // contribute nothing to the id.
                found.addAll(blueprintFiles(child, diagnostics, origin));
            } else if (child.getFileName().toString().endsWith(".bbmodel")) {
                found.add(child);
            }
        }
        return found;
    }

    /** Whether this folder holds an ItemsAdder config, which is what makes it a pack of theirs. */
    private boolean holdsItemsAdderConfig(Path folder, List<Diagnostic> diagnostics, String origin) {
        for (Path child : itemsAdderConfigFiles(folder, diagnostics, origin)) {
            if (readMap(child, origin, new ArrayList<>()).map(ItemsAdder::looksLikeOne).orElse(false)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Where an ItemsAdder pack keeps its configs: {@code configs/}, at any
     * depth, which is their own layout and where nearly every real pack has
     * them, and loose in the pack folder, which their older packs did and
     * which is how one of their files dropped into a pack of ours is found.
     */
    private List<Path> itemsAdderConfigFiles(Path folder, List<Diagnostic> diagnostics, String origin) {
        List<Path> found = new ArrayList<>();
        for (Path child : list(folder, diagnostics, origin, path -> true)) {
            if (!Files.isDirectory(child) && isDefinitionFile(child)) {
                found.add(child);
            }
        }
        Path configs = folder.resolve(ITEMS_ADDER_CONFIGS);
        if (Files.isDirectory(configs)) {
            found.addAll(sortedDefinitionFiles(configs, diagnostics, origin, false));
        }
        return found;
    }

    /** Nexo/Oraxen's item YAML (top-level ids with a Pack, Components or Mechanics block), or their sounds.yml. */
    private boolean holdsNexoOraxenConfig(Path folder, List<Diagnostic> diagnostics, String origin) {
        for (Path child : nexoOraxenConfigFiles(folder, diagnostics, origin)) {
            if (readMap(child, relative(folder, child), new ArrayList<>())
                    .map(document -> NexoOraxen.looksLikeOne(document) || NexoOraxenSound.looksLikeOne(document))
                    .orElse(false)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Reads every ItemsAdder config in a pack folder as definitions of ours.
     *
     * <p>Their namespace is taken from the folder rather than from the file's
     * own {@code info.namespace}: the folder is what this engine claimed, and
     * a file claiming a different one would put content somewhere the pack
     * does not own. A mismatch is worth saying out loud, because it means the
     * folder was renamed on the way in.
     *
     * <p><strong>Their art is still where they put it</strong>, though:
     * ItemsAdder never cared what the folder is called, so a pack whose folder
     * is {@code galaxyset} keeps its models and textures in
     * {@code resourcepack/assets/galaxy_set/}, the namespace its configs
     * declare. When that folder exists, its art is read from there
     * ({@link ItemsAdder.Art}); looking under the folder's name instead found
     * nothing, and every item in the pack came out without a model.
     */
    private void loadItemsAdderConfigs(Path root, Path folder, Namespace namespace,
                                       List<ContentDefinition> definitions,
                                       List<Diagnostic> diagnostics) {
        Set<ContentId> unregisteredSeen = new HashSet<>();
        Map<Path, DefinitionNode> documents = new LinkedHashMap<>();
        // What files share first, from every file: an item names its armour
        // set by id and a sound its subtitle by key, and either may be
        // declared in another file of the same pack.
        ItemsAdder.Shared shared = new ItemsAdder.Shared();
        for (Path file : itemsAdderConfigFiles(folder, diagnostics, relative(root, folder))) {
            Optional<DefinitionNode> document = readMap(file, relative(root, file), diagnostics);
            if (document.isPresent() && ItemsAdder.looksLikeOne(document.get())) {
                documents.put(file, document.get());
                shared.add(document.get());
                // Their block loot usually sits in a file of its own, so every
                // file's is gathered before any block is translated.
                shared.drops.putAll(ItemsAdder.blockDrops(document.get(), namespace.name(),
                        relative(root, file), diagnostics));
            }
        }
        // Their resource pack's own English, for a subtitle written as a key.
        Path resourcePackAssets = folder.resolve(ai.resourcepack.engine.core.item.ModelSources.RESOURCE_PACK)
                .resolve("assets");
        String packArt = namespace.name();
        if (!Files.isDirectory(resourcePackAssets.resolve(packArt))) {
            for (DefinitionNode document : documents.values()) {
                Optional<String> declared = ItemsAdder.namespaceOf(document)
                        .filter(ContentId::isValidNamespace)
                        .filter(name -> Files.isDirectory(resourcePackAssets.resolve(name)));
                if (declared.isPresent()) {
                    packArt = declared.get();
                    break;
                }
            }
        }
        Path assets = resourcePackAssets.resolve(packArt);
        if (!documents.isEmpty()) {
            ItemsAdderSound.langFile(assets.resolve("lang").resolve("en_us.json"))
                    .forEach(shared.lang::putIfAbsent);
        }
        Set<String> configSounds = new HashSet<>();
        for (Map.Entry<Path, DefinitionNode> read : documents.entrySet()) {
            String origin = relative(root, read.getKey());
            Optional<DefinitionNode> document = Optional.of(read.getValue());
            ItemsAdder.Art art = ItemsAdder.Art.same(namespace.name());
            Optional<String> declared = ItemsAdder.namespaceOf(document.get());
            if (declared.isPresent() && !declared.get().equals(namespace.name())) {
                boolean artThere = ContentId.isValidNamespace(declared.get())
                        && !Files.isDirectory(resourcePackAssets.resolve(namespace.name()))
                        && Files.isDirectory(resourcePackAssets.resolve(declared.get()));
                if (artThere) {
                    art = new ItemsAdder.Art(namespace.name(), declared.get());
                }
                diagnostics.add(Diagnostic.warning(origin, "info.namespace",
                        artThere
                                ? Messages.get("console.content.says-but-the-folder-is",
                                        "value", declared.get(), "namespace", namespace.name())
                                : Messages.get("console.content.says-but-the-folder-is-and",
                                        "value", declared.get(), "namespace", namespace.name())));
            }

            for (Map.Entry<ContentKind, Map<String, Object>> kind
                    : ItemsAdder.translate(document.get(), namespace.name(), art, origin, diagnostics, shared)
                    .entrySet()) {
                DefinitionNode translated = DefinitionNode.of(kind.getValue());
                for (String path : translated.keys()) {
                    define(kind.getKey(), namespace, translated, path, origin,
                            unregisteredSeen, definitions, diagnostics);
                    if (held(kind.getKey())) {
                        ContentId.of(namespace.name(), path).ifPresent(
                                id -> formerIds.itemsAdder(declared.orElse(namespace.name()), id));
                    }
                }
                if (kind.getKey() == ContentKind.SOUND) {
                    configSounds.addAll(translated.keys());
                }
            }
        }

        // Before 4.0.12 an ItemsAdder sound was a hand-written sounds.json in
        // the pack's resource pack folder. Read as RP Engine sounds, which also
        // keeps it working: the sounds.json the build writes for this
        // namespace would otherwise take its place.
        Path soundsJson = assets.resolve("sounds.json");
        if (!documents.isEmpty() && Files.isRegularFile(soundsJson)) {
            String origin = relative(root, soundsJson);
            DefinitionNode translated = DefinitionNode.of(
                    ItemsAdderSound.fromSoundsJson(soundsJson, namespace.name(), origin, diagnostics, shared.lang));
            for (String path : translated.keys()) {
                // One the config already declares is the same sound written
                // twice, during a move from one way to the other.
                if (!configSounds.contains(path)) {
                    define(ContentKind.SOUND, namespace, translated, path, origin,
                            unregisteredSeen, definitions, diagnostics);
                }
            }
        }
    }

    /** Reads Nexo and Oraxen item configs beside an authored pack or by themselves. */
    private void loadNexoOraxenConfigs(Path root, Path folder, Namespace namespace,
                                       List<ContentDefinition> definitions,
                                       List<Diagnostic> diagnostics) {
        Set<ContentId> seen = new HashSet<>();
        // Their armour art is found by file name, so the pack is looked
        // through once, and only if it holds one of their item files.
        ArmourLayers layers = null;
        NexoArt art = NexoArt.of(folder, namespace.name());
        for (Path file : nexoOraxenConfigFiles(folder, diagnostics, relative(root, folder))) {
            String origin = relative(root, file);
            Optional<DefinitionNode> document = readMap(file, origin, diagnostics);
            if (document.isEmpty()) {
                continue;
            }
            // Their sounds.yml lives at the top of the plugin folder, so a copy
            // of it is as likely to land loose in the pack as in sounds/.
            if (NexoOraxenSound.looksLikeOne(document.get()) && file.getParent().equals(folder)) {
                DefinitionNode translated = DefinitionNode.of(
                        NexoOraxenSound.translate(document.get(), namespace.name(), origin, diagnostics));
                for (String path : translated.keys()) {
                    define(ContentKind.SOUND, namespace, translated, path, origin, seen, definitions, diagnostics);
                }
                continue;
            }
            if (!NexoOraxen.looksLikeOne(document.get())) {
                continue;
            }
            if (layers == null) {
                layers = ArmourLayers.index(folder, namespace.name());
            }
            for (Map.Entry<ContentKind, Map<String, Object>> kind
                    : NexoOraxen.translate(document.get(), namespace.name(), origin, diagnostics, layers, art).entrySet()) {
                DefinitionNode translated = DefinitionNode.of(kind.getValue());
                for (String path : translated.keys()) {
                    define(kind.getKey(), namespace, translated, path, origin, seen, definitions, diagnostics);
                    if (held(kind.getKey())) {
                        ContentId.of(namespace.name(), path).ifPresent(formerIds::nexoOraxen);
                    }
                }
            }
        }
        warnMissingArt(art, relative(root, folder), diagnostics);
    }

    /**
     * A whole resource pack dropped into {@code resourcepack/assets/} as if it
     * were one namespace ({@code resourcepack/assets/ItemsAdder/assets/...}).
     * Everything in it is copied where the game never looks, and the only thing
     * that used to say so was a warning about capital letters.
     */
    private static void warnNestedPacks(Path root, Path folder, List<Diagnostic> diagnostics) {
        Path assets = folder.resolve("resourcepack").resolve("assets");
        if (!Files.isDirectory(assets)) {
            return;
        }
        try (Stream<Path> children = Files.list(assets)) {
            for (Path namespace : children.sorted().toList()) {
                if (Files.isDirectory(namespace.resolve("assets"))) {
                    String name = namespace.getFileName().toString();
                    diagnostics.add(Diagnostic.warning(relative(root, namespace),
                            Messages.get("console.content.whole-resource-pack-rather-than",
                                    "name", name)));
                }
            }
        } catch (IOException e) {
            // An unreadable folder is reported by the builder when it copies it.
        }
    }

    /**
     * A plain resource pack defines nothing, so a definition dropped into one
     * (an item's YAML in {@code assets/minecraft/items/}, beside the game's
     * own item JSON) is never read, and "No items loaded" was all anybody got
     * to say so. The usual case is a Studio export unzipped here and then
     * treated as the place for the server's own content.
     */
    static void warnYamlInPlainPack(Path root, Path folder, String namespace, List<Diagnostic> diagnostics) {
        List<Path> yaml;
        try (Stream<Path> files = Files.walk(folder, 8)) {
            yaml = files.filter(Files::isRegularFile)
                    .filter(file -> {
                        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                        return name.endsWith(".yml") || name.endsWith(".yaml");
                    })
                    .sorted()
                    .toList();
        } catch (IOException | UncheckedIOException e) {
            return;
        }
        if (yaml.isEmpty()) {
            return;
        }
        String first = relative(root, yaml.get(0));
        String more = yaml.size() == 2
                ? Messages.get("console.content.and-1-other-yaml-file")
                : yaml.size() > 2
                ? Messages.get("console.content.and-other-yaml-files", "count", yaml.size() - 1)
                : "";
        diagnostics.add(Diagnostic.warning(relative(root, folder),
                Messages.get("console.content.plain-resource-pack-pack-mcmeta",
                        "first", first, "more", more, "namespace", namespace)));
    }

    private static String claimMessage(String namespace, ClaimResult claim) {
        switch (claim.reason()) {
            case ALREADY_CLAIMED:
                return Messages.get("console.content.namespace-is-already-loaded-from",
                        "namespace", namespace, "owner", claim.heldBy().map(Enum::name).orElse("elsewhere"));
            case RESERVED:
                return Messages.get("console.content.namespace-belongs-to-the-game",
                        "namespace", namespace);
            default:
                return Messages.get("console.content.namespace-was-refused", "namespace", namespace);
        }
    }

    private List<String> validBundles(DefinitionNode packNode, String origin, List<Diagnostic> diagnostics) {
        List<String> valid = new ArrayList<>();
        for (String bundle : packNode.strings("bundles")) {
            if (ContentId.isValidNamespace(bundle)) {
                valid.add(bundle);
            } else {
                diagnostics.add(Diagnostic.warning(origin, "bundles",
                        Messages.get("console.content.ignoring-the-bundle-name-use",
                                "bundle", bundle)));
            }
        }
        // Empty falls through to PackMeta, which means the default bundle. A
        // pack whose only bundle name was a typo therefore still ships rather
        // than vanishing with one warning nobody read.
        return valid;
    }

    private void loadCategory(Path root, Path folder, ContentKind kind, Namespace namespace,
                              List<ContentDefinition> definitions, List<Diagnostic> diagnostics) {
        Set<ContentId> unregisteredSeen = new HashSet<>();
        NexoArt glyphArt = kind == ContentKind.FONT ? NexoArt.of(folder.getParent(), namespace.name()) : NexoArt.NONE;
        for (Path file : sortedDefinitionFiles(folder, diagnostics, relative(root, folder),
                kind == ContentKind.EMOTE || kind == ContentKind.VFX)) {
            String origin = relative(root, file);
            Optional<DefinitionNode> document = readMap(file, origin, diagnostics);
            if (document.isEmpty()) {
                continue;
            }
            // A VFX file that IS a recipe (Studio's JSON, as its page copies
            // it out) is one effect named after the file, rather than a map of
            // effects whose keys would be "duration" and "layers".
            if (kind == ContentKind.VFX && document.get().has("layers")) {
                String name = file.getFileName().toString();
                String stem = name.substring(0, name.lastIndexOf('.')).toLowerCase(Locale.ROOT);
                DefinitionNode wrapped = DefinitionNode.of(Map.of(stem, Map.of("recipe", document.get().values())));
                define(kind, namespace, wrapped, stem, origin, unregisteredSeen, definitions, diagnostics);
                continue;
            }
            // A CraftEngine file is read by its own translator, which needs
            // every pack's files at once; see gatherCraftEngine.
            if (kind != ContentKind.EMOTE && CraftEngine.looksLikeOne(document.get())) {
                continue;
            }
            // Nexo/Oraxen keep their item files under items/ too. They are
            // loaded by the dedicated translator after categories, rather
            // than first being mistaken for native RP Engine items.
            if (kind == ContentKind.ITEM && NexoOraxen.looksLikeOne(document.get())) {
                continue;
            }
            if (kind == ContentKind.RECIPE && NexoOraxenRecipe.looksLikeOne(document.get())) {
                // The path below recipes/, because Nexo says the type with a
                // folder (recipes/shaped/x.yml) where Oraxen names the file.
                DefinitionNode translated = DefinitionNode.of(NexoOraxenRecipe.translate(document.get(), namespace.name(),
                        folder.relativize(file).toString(), origin, diagnostics));
                for (String path : translated.keys()) {
                    define(kind, namespace, translated, path, origin, unregisteredSeen, definitions, diagnostics);
                }
                continue;
            }
            if (kind == ContentKind.SOUND && NexoOraxenSound.looksLikeOne(document.get())) {
                DefinitionNode translated = DefinitionNode.of(NexoOraxenSound.translate(document.get(), namespace.name(),
                        origin, diagnostics));
                for (String path : translated.keys()) {
                    define(kind, namespace, translated, path, origin, unregisteredSeen, definitions, diagnostics);
                }
                continue;
            }
            if (kind == ContentKind.FONT && NexoOraxenGlyph.looksLikeOne(document.get())) {
                DefinitionNode translated = DefinitionNode.of(NexoOraxenGlyph.translate(document.get(), namespace.name(),
                        glyphArt, origin, diagnostics));
                for (String path : translated.keys()) {
                    define(kind, namespace, translated, path, origin, unregisteredSeen, definitions, diagnostics);
                }
                continue;
            }
            if (kind == ContentKind.SKILL || kind == ContentKind.DROP_TABLE) {
                // MythicMobs names its skills in CamelCase (GroundSlam) and
                // looks them up ignoring case, so the id is the name lowercased.
                Map<String, Object> lowered = new LinkedHashMap<>();
                document.get().values().forEach((key, value) -> lowered.put(key.toLowerCase(Locale.ROOT), value));
                DefinitionNode skills = DefinitionNode.of(lowered);
                for (String path : skills.keys()) {
                    define(kind, namespace, skills, path, origin, unregisteredSeen, definitions, diagnostics);
                }
                continue;
            }
            for (String path : document.get().keys()) {
                define(kind, namespace, document.get(), path, origin,
                        unregisteredSeen, definitions, diagnostics);
            }
        }
        warnMissingArt(glyphArt, relative(root, folder), diagnostics);
    }

    /**
     * Once for the pack rather than once per item: on a real server this is
     * hundreds of entries with one cause.
     */
    private static void warnMissingArt(NexoArt art, String origin, List<Diagnostic> diagnostics) {
        if (art.missing() > 0) {
            diagnostics.add(Diagnostic.warning(origin,
                    Messages.get("console.content.model-and-texture-paths-in",
                            "missing", art.missing())));
        }
    }

    /** Nexo/Oraxen accept either loose item files or their normal items/ tree. */
    private List<Path> nexoOraxenConfigFiles(Path folder, List<Diagnostic> diagnostics, String origin) {
        List<Path> files = new ArrayList<>();
        for (Path child : list(folder, diagnostics, origin, path -> true)) {
            if (!Files.isDirectory(child) && isDefinitionFile(child)) {
                files.add(child);
            }
        }
        Path items = folder.resolve("items");
        if (Files.isDirectory(items)) {
            files.addAll(sortedDefinitionFiles(items, diagnostics, origin, false));
        }
        return files;
    }

    private void define(ContentKind kind, Namespace namespace, DefinitionNode document,
                        String path, String origin, Set<ContentId> unregisteredSeen,
                        List<ContentDefinition> definitions, List<Diagnostic> diagnostics) {
        if (!ContentId.isValidPath(path)) {
            diagnostics.add(Diagnostic.error(origin, path,
                    Messages.get("console.content.not-a-valid-id-use")));
            return;
        }

        Optional<ContentEntry> entry;
        if (UNREGISTERED.contains(kind)) {
            // Outside the id space; see UNREGISTERED. Still unique within its
            // own kind, so two recipes cannot share a name unnoticed.
            ContentId id = ContentId.of(namespace.name(), path).orElseThrow();
            if (!unregisteredSeen.add(id)) {
                diagnostics.add(Diagnostic.error(origin, path,
                        Messages.get("console.content.already-defined-in",
                                "namespace", namespace.name())));
                return;
            }
            entry = Optional.of(ContentEntry.of(id, kind, namespace.source()));
        } else {
            entry = namespace.define(kind, path);
        }

        if (entry.isEmpty()) {
            diagnostics.add(Diagnostic.error(origin, path,
                    Messages.get("console.content.already-defined-in-ids-are",
                            "namespace", namespace.name())));
            return;
        }
        // The body is handed on untouched: the loader knows what an id is and
        // does not know what an item is, and a loader that thought it did would
        // change every time a layer gained a field.
        DefinitionNode body = document.node(path).orElse(DefinitionNode.empty());
        definitions.add(ContentDefinition.of(entry.get(), body, origin));
    }

    /**
     * Reads one definition file as a map, whichever of the two it is.
     *
     * <p>A file that parses to something other than a map is an error rather
     * than an empty result: a definition file holding a list is a mistake with
     * a fix, and silently loading nothing from it is how somebody spends an
     * afternoon wondering where their items went.
     */
    private Optional<DefinitionNode> readMap(Path file, String origin, List<Diagnostic> diagnostics) {
        if (isToml(file)) {
            return readToml(file, origin, diagnostics);
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            // SafeConstructor on purpose: content files come from strangers on
            // the internet as often as from the server owner, and the default
            // constructor instantiates arbitrary classes named in the document.
            Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
            Object document = yaml.load(reader);
            if (document == null) {
                return Optional.of(DefinitionNode.empty());
            }
            if (!(document instanceof Map)) {
                diagnostics.add(Diagnostic.error(origin, Messages.get("console.content.expected-a-map-of-definitions")));
                return Optional.empty();
            }
            return Optional.of(DefinitionNode.of((Map<?, ?>) document));
        } catch (YAMLException e) {
            diagnostics.add(Diagnostic.error(origin,
                    Messages.get("console.content.could-not-be-parsed-as", "first-line", firstLine(e))));
            return Optional.empty();
        } catch (IOException e) {
            diagnostics.add(Diagnostic.error(origin,
                    Messages.get("console.content.could-not-be-read-2", "first-line", firstLine(e))));
            return Optional.empty();
        }
    }

    /**
     * The same, for TOML.
     *
     * <p>A separate method rather than a branch inside the YAML one because
     * the failures are different: TOML's own most common mistake is a table
     * name with a slash in it, which the message says out loud, since
     * {@code [weapons/sword]} looks perfectly reasonable to somebody writing
     * an id.
     */
    private Optional<DefinitionNode> readToml(Path file, String origin, List<Diagnostic> diagnostics) {
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return Optional.of(DefinitionNode.of(Toml.read(reader)));
        } catch (com.electronwill.nightconfig.core.io.ParsingException e) {
            diagnostics.add(Diagnostic.error(origin, Messages.get("console.content.could-not-be-parsed-as-toml",
                    "first-line", firstLine(e))));
            return Optional.empty();
        } catch (IOException e) {
            diagnostics.add(Diagnostic.error(origin,
                    Messages.get("console.content.could-not-be-read-2", "first-line", firstLine(e))));
            return Optional.empty();
        }
    }

    /**
     * SnakeYAML puts the line, the column and a caret diagram in its message,
     * which is genuinely useful and several lines long. The console gets the
     * first line and the rest is dropped rather than wrapped.
     */
    private static String firstLine(Exception e) {
        String message = e.getMessage();
        if (message == null || message.isEmpty()) {
            return e.getClass().getSimpleName();
        }
        int newline = message.indexOf('\n');
        return newline < 0 ? message : message.substring(0, newline);
    }

    private List<Path> sortedChildren(Path folder, List<Diagnostic> diagnostics, String origin) {
        return list(folder, diagnostics, origin, path -> true);
    }

    private List<Path> sortedYamlFiles(Path folder, List<Diagnostic> diagnostics, String origin) {
        return sortedDefinitionFiles(folder, diagnostics, origin, false);
    }

    /**
     * The definition files under a category, recursively: items/weapons/swords.yml
     * is fine, and the subfolder contributes nothing to the id. With
     * {@code json} on, {@code .json} files count too — the emotes folder,
     * where the file is what an editor exported. YAML is a superset of JSON,
     * so the same reader takes both.
     */
    private List<Path> sortedDefinitionFiles(Path folder, List<Diagnostic> diagnostics, String origin, boolean json) {
        List<Path> found = new ArrayList<>();
        for (Path child : list(folder, diagnostics, origin, path -> true)) {
            if (Files.isDirectory(child)) {
                found.addAll(sortedDefinitionFiles(child, diagnostics, origin, json));
            } else if (isDefinitionFile(child) || (json && child.getFileName().toString().endsWith(".json"))) {
                found.add(child);
            }
        }
        return found;
    }

    /**
     * Whether this is a definition file.
     *
     * <p>Both spellings, side by side in one folder if somebody likes: they
     * produce the same map and the loader cannot tell them apart afterwards.
     */
    private static boolean isDefinitionFile(Path file) {
        return isYaml(file) || isToml(file);
    }

    private static boolean isYaml(Path file) {
        String name = file.getFileName().toString();
        return name.endsWith(".yml") || name.endsWith(".yaml");
    }

    private static boolean isToml(Path file) {
        return file.getFileName().toString().endsWith(".toml");
    }

    private List<Path> list(Path folder, List<Diagnostic> diagnostics, String origin,
                            java.util.function.Predicate<Path> filter) {
        try (Stream<Path> children = Files.list(folder)) {
            return children.filter(filter)
                    // Sorted by name rather than by whatever order the
                    // filesystem hands back, so a load is reproducible.
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
        } catch (IOException e) {
            diagnostics.add(Diagnostic.error(origin,
                    Messages.get("console.content.could-not-be-listed", "first-line", firstLine(e))));
            return List.of();
        }
    }

    /** A path a server owner can find, relative to the content root. */
    private static String relative(Path root, Path path) {
        try {
            return root.relativize(path).toString().replace('\\', '/');
        } catch (IllegalArgumentException e) {
            return path.getFileName().toString();
        }
    }
}
