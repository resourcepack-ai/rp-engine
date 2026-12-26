package ai.resourcepack.engine.core.pack;

import ai.resourcepack.dialogruntime.DialogShaderRevision;
import ai.resourcepack.engine.api.McVersion;

import ai.resourcepack.engine.api.BuildReport;
import ai.resourcepack.engine.api.BuiltPack;
import ai.resourcepack.engine.api.Bundle;
import ai.resourcepack.engine.api.Diagnostic;
import ai.resourcepack.engine.api.LoadReport;

import ai.resourcepack.engine.core.Messages;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Builds one resource pack per bundle.
 *
 * <p>This is the piece that makes the engine usable by somebody who has never
 * heard of ResourcePack AI. Studio can hand a server a finished pack, but a
 * server owner writing their own content needs the zip built where the content
 * is, and a marketplace plugin that cannot do that is not a whole product.
 *
 * <p><strong>The output is reproducible.</strong> Every ordering decision in
 * here is sorted rather than incidental, because the ordering reaches
 * {@link DeterministicZip} and therefore the SHA-1 the client caches by. See
 * that class for why it matters more than it looks.
 *
 * <p>What this step does <em>not</em> do is generate per-kind files: no item
 * model JSON, no font providers, no rig geometry. Those arrive with the layers
 * that understand them. What is here is the part every kind shares — routing
 * assets, resolving collisions, writing {@code pack.mcmeta}, and producing a
 * hash somebody can serve.
 */
public final class PackBuilder {

    /**
     * The format used when nobody says otherwise.
     *
     * <p>This used to be the engine's whole answer: one number, for the one
     * version it supported. It is now only a fallback for the constructor
     * that takes no format at all, which is a convenience for tests — a
     * running server's format comes from {@code Compatibility}, resolved from
     * the version the server actually reports, because the engine now spans a
     * range of them and a single compiled-in number would be wrong on all but
     * one.
     *
     * <p>Read from {@link PackFormats} rather than written again here, so
     * there is one table and not a literal beside it that can drift.
     */
    public static final int PACK_FORMAT =
            PackFormats.forVersion(McVersion.of(1, 21, 4)).orElse(46);

    /** Namespaced content: {@code <pack>/assets/**} becomes {@code assets/<namespace>/**}. */
    static final String ASSETS = "assets";

    /**
     * Vanilla replacements: {@code <pack>/overrides/**} becomes
     * {@code assets/minecraft/**}.
     *
     * <p>A separate folder rather than letting a pack write
     * {@code assets/minecraft/} itself, because these are the only files that
     * can collide between two packs in one bundle, and a folder named for what
     * it does makes that visible to the person writing it instead of surprising
     * on the day two packs are installed together.
     */
    static final String OVERRIDES = "overrides";

    /** A pack's own icon, offered to the bundle it ships in. */
    static final String ICON = "pack.png";

    /**
     * Where the other plugins keep their art: at the pack root rather than
     * under {@code assets/}.
     *
     * <p>{@code textures/}, {@code models/}, {@code sounds/} and {@code font/}
     * are ItemsAdder's layout; {@code blueprints/} is ModelEngine's. Copied as
     * if they were under {@code assets/}, so somebody who dropped a folder
     * from either in gets their pictures as well as their content. Ours is
     * still the documented layout — these are more places to look, not more
     * ways to write a pack.
     */
    static final List<String> IMPORTED_ASSETS =
            List.of("textures", "models", "sounds", "font", "blueprints");

    /**
     * CraftEngine's layout: a complete resource pack folder beside the
     * configuration, {@code resourcepack/assets/<any namespace>/...}.
     *
     * <p>Copied as written, every namespace included, because that is what it
     * is: art a CraftEngine pack addresses by resource location
     * ({@code minecraft:item/custom/ruby}) rather than by a name of ours, so it
     * has to land exactly where it says. That makes it the same kind of thing
     * as {@code overrides/} for anything outside the pack's own namespace,
     * and a collision with another pack is warned about in the same way.
     */
    static final String RESOURCE_PACK = "resourcepack";

    /**
     * Where in the content folder a file the build puts at {@code zipPath}
     * could have come from, as (pack namespace, path within that pack).
     *
     * <p>{@link #buildBundle}'s routing, run backwards, and kept beside it so
     * that a new place to look is added to both or neither. For the few
     * definitions that need their art before any pack is built — see
     * {@link PackFiles}. The pack's own namespace comes first, which is where
     * nearly everything is; the folders every pack can write into
     * ({@code resourcepack/}, {@code overrides/}) after it.
     */
    public static List<Map.Entry<String, String>> sourcesOf(String zipPath,
                                                            java.util.Collection<String> namespaces) {
        List<Map.Entry<String, String>> out = new ArrayList<>();
        if (zipPath == null || !zipPath.startsWith(ASSETS + "/") || namespaces == null) {
            return out;
        }
        String rest = zipPath.substring(ASSETS.length() + 1);
        int slash = rest.indexOf('/');
        if (slash <= 0) {
            return out;
        }
        String namespace = rest.substring(0, slash);
        String path = rest.substring(slash + 1);
        if (namespaces.contains(namespace)) {
            out.add(Map.entry(namespace, ASSETS + "/" + path));
            int folder = path.indexOf('/');
            if (folder > 0 && IMPORTED_ASSETS.contains(path.substring(0, folder))) {
                out.add(Map.entry(namespace, path));
            }
        }
        for (String pack : new java.util.TreeSet<>(namespaces)) {
            out.add(Map.entry(pack, RESOURCE_PACK + "/" + zipPath));
            if (namespace.equals("minecraft")) {
                out.add(Map.entry(pack, OVERRIDES + "/" + path));
            }
        }
        return out;
    }

    private final int packFormat;
    private final String description;
    private final List<PackContributor> contributors = new ArrayList<>();

    public PackBuilder() {
        this(PACK_FORMAT, "RP Engine");
    }

    public PackBuilder(int packFormat, String description) {
        this.packFormat = packFormat;
        this.description = description == null ? "RP Engine" : description;
    }

    /**
     * Adds something that writes generated files into every bundle.
     *
     * <p>Contributors run in the order they were added, after the pack's own
     * assets are copied. Order is part of the output, so add them in a fixed
     * order rather than from anything iteration-order-dependent.
     */
    /** Resource packs from outside the content folder, by namespace ({@code pack.merge}). */
    private Map<String, Path> merged = Map.of();

    /** Builds these in as plain resource packs, from where they are. See {@code ExternalPacks}. */
    public PackBuilder merging(Map<String, Path> packs) {
        this.merged = packs == null ? Map.of() : Map.copyOf(packs);
        return this;
    }

    /** The bundles a player can hold at once, bottom first. See {@link PackContributor.Contribution#below}. */
    private List<String> stackOrder = List.of();

    /** Says which bundles are sent stacked on each other, bottom first ({@code BundleRules}). */
    public PackBuilder stacked(List<String> bundles) {
        this.stackOrder = bundles == null ? List.of() : List.copyOf(bundles);
        return this;
    }

    public PackBuilder with(PackContributor contributor) {
        if (contributor != null) {
            contributors.add(contributor);
        }
        return this;
    }

    /**
     * Builds every bundle the loaded packs declared.
     *
     * @param contentRoot where the pack folders are, the same root the loader read
     * @param outputDir   where the zips go, created if it is not there
     */
    public BuildReport build(Path contentRoot, Path outputDir, LoadReport loaded) {
        if (contentRoot == null || outputDir == null || loaded == null) {
            return BuildReport.of(List.of(), List.of());
        }
        List<BuiltPack> built = new ArrayList<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        List<Bundle> below = new ArrayList<>();
        // Shader files the bundles so far hold: path -> who wrote it and its bytes.
        Map<String, StackedShader> shaders = new HashMap<>();
        for (Bundle bundle : Bundles.resolve(loaded.packs(), stackOrder)) {
            boolean stacks = stackOrder.contains(bundle.name());
            buildBundle(contentRoot, outputDir, bundle, stacks ? List.copyOf(below) : List.of(),
                    stacks ? shaders : null, loaded, built, diagnostics);
            if (stacks) {
                below.add(bundle);
            }
        }
        return BuildReport.of(built, diagnostics);
    }

    /** A shader file a bundle holds, for {@link #warnOfShaderClashes}. */
    private record StackedShader(String bundle, boolean generated, byte[] content) {
    }

    /**
     * Warns where two bundles a player can hold together both replace a core
     * shader, with different files: the game runs the upper one's alone, and
     * whatever the lower one draws with its own (a Studio HUD, a moving
     * dialog) is gone while both are held. Two the engine wrote are fine, since
     * the upper one carries the lower one's (see {@code below}).
     */
    private static void warnOfShaderClashes(Bundle bundle, DeterministicZip zip, Map<String, String> writtenBy,
                                            Map<String, StackedShader> shaders, List<Diagnostic> diagnostics) {
        java.util.Set<String> told = new java.util.TreeSet<>();
        for (Map.Entry<String, String> entry : new java.util.TreeMap<>(writtenBy).entrySet()) {
            String path = entry.getKey();
            if (!path.contains("assets/minecraft/shaders/core/") || !zip.has(path)) {
                continue;
            }
            StackedShader mine = new StackedShader(bundle.name(), entry.getValue().equals("generated"), zip.get(path));
            StackedShader lower = shaders.put(path, mine);
            if (lower != null && !(lower.generated() && mine.generated())
                    && !java.util.Arrays.equals(lower.content(), mine.content()) && told.add(lower.bundle())) {
                diagnostics.add(Diagnostic.warning(bundle.name(), Messages.get("console.packs.stacked-bundles-both-replace-shader",
                        "bundle", bundle.name(), "below", lower.bundle(),
                        "file", path.substring(path.lastIndexOf('/') + 1))));
            }
        }
    }

    private void buildBundle(Path contentRoot, Path outputDir, Bundle bundle, List<Bundle> below,
                             Map<String, StackedShader> shaders, LoadReport loaded,
                             List<BuiltPack> built, List<Diagnostic> diagnostics) {
        DeterministicZip zip = new DeterministicZip();
        // Who wrote each zip path, so a collision can name both sides rather
        // than saying only that one happened.
        Map<String, String> writtenBy = new HashMap<>();
        // Overlay entries the packs' own pack.mcmeta declared, in pack order.
        com.google.gson.JsonArray overlays = new com.google.gson.JsonArray();
        // Their filter and language sections, gathered for the same file.
        MetaSections sections = new MetaSections();

        for (String namespace : bundle.namespaces()) {
            Path packFolder = merged.getOrDefault(namespace, contentRoot.resolve(namespace));
            if (merged.containsKey(namespace) || PlainPack.is(packFolder)) {
                // An ordinary resource pack: the whole folder is what a
                // resourcepack/ folder would hold. See PlainPack.
                copyTree(packFolder.resolve(ASSETS), ASSETS, namespace, bundle, zip, writtenBy, diagnostics);
                copyOverlays(packFolder, "pack.mcmeta", namespace, bundle, zip, writtenBy, overlays, sections, diagnostics);
                addIcon(packFolder.resolve(ICON), namespace, bundle, zip, writtenBy, diagnostics);
                continue;
            }
            copyTree(packFolder.resolve(ASSETS), ASSETS + "/" + namespace,
                    namespace, bundle, zip, writtenBy, diagnostics);
            for (String theirs : IMPORTED_ASSETS) {
                copyTree(packFolder.resolve(theirs), ASSETS + "/" + namespace + "/" + theirs,
                        namespace, bundle, zip, writtenBy, diagnostics);
            }
            copyTree(packFolder.resolve(OVERRIDES), ASSETS + "/minecraft",
                    namespace, bundle, zip, writtenBy, diagnostics);
            copyTree(packFolder.resolve(RESOURCE_PACK).resolve(ASSETS), ASSETS,
                    namespace, bundle, zip, writtenBy, diagnostics);
            copyOverlays(packFolder.resolve(RESOURCE_PACK), RESOURCE_PACK + "/pack.mcmeta",
                    namespace, bundle, zip, writtenBy, overlays, sections, diagnostics);
            for (Path drawing : dialogDrawings(packFolder)) {
                copyTree(drawing.resolve(ASSETS), ASSETS, namespace, bundle, zip, writtenBy, diagnostics);
                copyOverlays(drawing, packFolder.relativize(drawing).toString().replace('\\', '/') + "/pack.mcmeta",
                        namespace, bundle, zip, writtenBy, overlays, sections, diagnostics);
            }
            addIcon(packFolder.resolve(ICON), namespace, bundle, zip, writtenBy, diagnostics);
        }

        // After the copy, so a contributor can ask whether a texture it is
        // about to point at was actually shipped.
        Map<String, int[]> generatedOverlays = new java.util.LinkedHashMap<>();
        for (PackContributor contributor : contributors) {
            contributor.contribute(bundle, loaded,
                    new Sink(contentRoot, zip, writtenBy, diagnostics, generatedOverlays, below));
        }
        addGeneratedOverlays(overlays, generatedOverlays);
        // The game loads no file with a capital in its path. After the
        // contributors, so the models they wrote follow the files they name.
        LowercasePaths.Result lowered = LowercasePaths.complete(zip);
        lowered.renamed().forEach((namespace, files) -> diagnostics.add(Diagnostic.warning(namespace + "/assets",
                files.size() > 4
                        ? Messages.get("console.packs.file-has-capital-letters-in",
                                "count", files.size(),
                                "files", String.join(", ", files.subList(0, Math.min(4, files.size()))))
                        : Messages.get("console.packs.file-has-capital-letters-in-its",
                                "count", files.size(),
                                "files", String.join(", ", files.subList(0, Math.min(4, files.size())))))));
        lowered.clashes().forEach((namespace, files) -> diagnostics.add(Diagnostic.warning(namespace + "/assets",
                Messages.get("console.packs.minecraft-refuses-capital-letters-in",
                        "files", String.join(", ", files)))));
        // Last, so it sees every model the contributors wrote as well.
        FacelessCubes.drop(zip);
        ModelAtlas.complete(zip);
        if (shaders != null) {
            warnOfShaderClashes(bundle, zip, writtenBy, shaders, diagnostics);
        }

        zip.add("pack.mcmeta", mcmeta(bundle, overlays, sections.json()).getBytes(StandardCharsets.UTF_8));

        Path file = outputDir.resolve(bundle.name() + ".zip");
        try {
            String sha1 = zip.writeTo(file);
            built.add(BuiltPack.of(bundle.name(), file, sha1, Files.size(file), zip.size()));
        } catch (IOException e) {
            diagnostics.add(Diagnostic.error(bundle.name() + ".zip",
                    Messages.get("console.packs.could-not-be-written", "message", message(e))));
        }
    }

    /** A contributor's view of the bundle being built. */
    private static final class Sink implements PackContributor.Contribution {

        private final Path contentRoot;
        private final DeterministicZip zip;
        private final Map<String, String> writtenBy;
        private final List<Diagnostic> diagnostics;
        private final Map<String, int[]> overlays;
        private final List<Bundle> below;

        private Sink(Path contentRoot, DeterministicZip zip,
                     Map<String, String> writtenBy, List<Diagnostic> diagnostics, Map<String, int[]> overlays,
                     List<Bundle> below) {
            this.contentRoot = contentRoot;
            this.zip = zip;
            this.writtenBy = writtenBy;
            this.diagnostics = diagnostics;
            this.overlays = overlays;
            this.below = below;
        }

        @Override
        public List<Bundle> below() {
            return below;
        }

        @Override
        public void overlay(String directory, int minFormat, int maxFormat) {
            if (directory != null && OVERLAY_DIRECTORY.matcher(directory).matches() && !directory.equals(ASSETS)) {
                overlays.putIfAbsent(directory, new int[]{minFormat, maxFormat});
            }
        }

        @Override
        public void add(String zipPath, byte[] content) {
            zip.add(zipPath, content);
            writtenBy.put(zipPath, "generated");
        }

        @Override
        public boolean has(String zipPath) {
            return zip.has(zipPath);
        }

        @Override
        public java.util.Optional<byte[]> read(String zipPath) {
            return java.util.Optional.ofNullable(zip.get(zipPath));
        }

        @Override
        public void drop(String zipPath) {
            zip.remove(zipPath);
            writtenBy.remove(zipPath);
        }

        @Override
        public java.util.Optional<byte[]> source(String namespace, String relativePath) {
            if (namespace == null || relativePath == null) {
                return java.util.Optional.empty();
            }
            Path file = contentRoot.resolve(namespace).resolve(relativePath);
            // Never outside the pack's own folder, whatever the definition
            // asked for. A content pack is somebody else's file on your disk.
            if (!file.normalize().startsWith(contentRoot.resolve(namespace).normalize())
                    || !Files.isRegularFile(file)) {
                return java.util.Optional.empty();
            }
            try {
                return java.util.Optional.of(Files.readAllBytes(file));
            } catch (IOException e) {
                return java.util.Optional.empty();
            }
        }

        @Override
        public void warn(String origin, String where, String message) {
            diagnostics.add(Diagnostic.warning(origin, where, message));
        }

        @Override
        public void error(String origin, String where, String message) {
            diagnostics.add(Diagnostic.error(origin, where, message));
        }
    }

    /**
     * {@code pack.mcmeta}, written by hand rather than through a JSON library.
     *
     * <p>Two fields and no user input beyond a description we control the
     * escaping of. Pulling in a serializer for this would be more moving parts
     * than the file has. The overlays a pack declared ready-made are the one
     * part that is somebody else's JSON, and those go through Gson.
     */
    private String mcmeta(Bundle bundle, com.google.gson.JsonArray overlays, com.google.gson.JsonObject sections) {
        return packMeta(packFormat, description + " - " + bundle.name(), overlays, sections);
    }

    /**
     * A {@code pack.mcmeta} for a pack of {@code packFormat} with these
     * overlay entries, written the way every version from the oldest the
     * engine supports to the newest accepts. Also used by the packs the engine
     * makes beside its bundles (the merged shaders), so they follow one rule.
     */
    public static String packMeta(int packFormat, String description, com.google.gson.JsonArray overlays) {
        return packMeta(packFormat, description, overlays, new com.google.gson.JsonObject());
    }

    /**
     * As above, plus top-level sections the packs declared themselves
     * ({@code filter}, {@code language}), written after the rest as given.
     */
    public static String packMeta(int packFormat, String description, com.google.gson.JsonArray overlays,
                                  com.google.gson.JsonObject sections) {
        StringBuilder tail = new StringBuilder();
        for (Map.Entry<String, com.google.gson.JsonElement> section : sections.entrySet()) {
            tail.append(",\n  \"").append(escape(section.getKey())).append("\": ")
                    .append(new com.google.gson.Gson().toJson(section.getValue()));
        }
        String pack = "  \"pack\": {\n"
                + "    \"pack_format\": " + packFormat + ",\n"
                // Past format 64 a client wants the range at the top even with
                // no overlays; without it 1.21.9+ logs a parse error and falls
                // back to reading the pack the old way.
                + (packFormat > LAST_OLD_PACK_FORMAT
                        ? "    \"min_format\": " + packFormat + ",\n    \"max_format\": " + packFormat + ",\n"
                        : "")
                + "    \"description\": \"" + escape(description) + "\"\n"
                + "  }";
        if (overlays.isEmpty()) return "{\n" + pack + tail + "\n}\n";
        // A pack whose overlays reach past format 64 must say, at the top,
        // which formats it supports (1.21.9+ refuses the whole pack
        // otherwise): from the oldest to the newest it or any overlay names.
        // Older clients read the same range as supported_formats, and only
        // they may be told it: on a range wholly past 64 the key is
        // deprecated and 1.21.9+ refuses the pack for having it.
        int min = packFormat;
        int max = packFormat;
        for (com.google.gson.JsonElement e : overlays) {
            int[] range = overlayRange(e);
            if (range == null) continue;
            min = Math.min(min, range[0]);
            max = Math.max(max, range[1]);
        }
        overlays = declaredOverlays(overlays);
        pack = "  \"pack\": {\n"
                + "    \"pack_format\": " + packFormat + ",\n"
                + (min <= LAST_OLD_PACK_FORMAT
                        ? "    \"supported_formats\": {\"min_inclusive\": " + min + ", \"max_inclusive\": " + max + "},\n"
                        : "")
                + "    \"min_format\": " + min + ",\n"
                + "    \"max_format\": " + max + ",\n"
                + "    \"description\": \"" + escape(description) + "\"\n"
                + "  }";
        com.google.gson.JsonObject entries = new com.google.gson.JsonObject();
        entries.add("entries", overlays);
        return "{\n" + pack + ",\n  \"overlays\": " + new com.google.gson.Gson().toJson(entries) + tail + "\n}\n";
    }

    /**
     * The overlays contributors declared, after the ones the packs shipped
     * (a directory a pack already declared keeps the pack's entry).
     *
     * <p>Written the way Studio writes its own: {@code min_format} and
     * {@code max_format}, plus the older {@code formats} only when some entry
     * reaches a format before 65, which is when a client that needs it could
     * be reading the pack at all.
     */
    private static void addGeneratedOverlays(com.google.gson.JsonArray overlays, Map<String, int[]> generated) {
        if (generated.isEmpty()) return;
        java.util.Set<String> declared = new java.util.HashSet<>();
        boolean anyOld = false;
        for (com.google.gson.JsonElement e : overlays) {
            if (e.isJsonObject() && e.getAsJsonObject().has("directory")) {
                declared.add(e.getAsJsonObject().get("directory").getAsString());
            }
            int[] range = overlayRange(e);
            anyOld |= range != null && range[0] <= LAST_OLD_PACK_FORMAT;
        }
        for (int[] range : generated.values()) {
            anyOld |= range[0] <= LAST_OLD_PACK_FORMAT;
        }
        for (Map.Entry<String, int[]> entry : generated.entrySet()) {
            if (declared.contains(entry.getKey())) continue;
            com.google.gson.JsonObject o = new com.google.gson.JsonObject();
            int[] range = entry.getValue();
            if (anyOld) {
                com.google.gson.JsonObject formats = new com.google.gson.JsonObject();
                formats.addProperty("min_inclusive", range[0]);
                formats.addProperty("max_inclusive", range[1]);
                o.add("formats", formats);
            }
            o.addProperty("min_format", range[0]);
            o.addProperty("max_format", range[1]);
            o.addProperty("directory", entry.getKey());
            overlays.add(o);
        }
    }

    /**
     * Every overlay entry declared the way 1.21.9+ accepts, whoever wrote it.
     * The list is validated as a unit and one wrong entry refuses the whole
     * pack: an entry past format 64 needs {@code min_format}/{@code max_format};
     * if any entry reaches 64 or below, every entry also carries {@code formats}
     * matching them; if none does, {@code formats} is a deprecated key and must
     * be absent. A content pack declaring {@code formats} for an overlay only
     * 26.x reads was enough to keep its whole pack off every client.
     */
    private static com.google.gson.JsonArray declaredOverlays(com.google.gson.JsonArray overlays) {
        boolean anyOld = false;
        for (com.google.gson.JsonElement e : overlays) {
            int[] range = overlayRange(e);
            anyOld |= range != null && range[0] <= LAST_OLD_PACK_FORMAT;
        }
        com.google.gson.JsonArray out = new com.google.gson.JsonArray();
        for (com.google.gson.JsonElement e : overlays) {
            int[] range = overlayRange(e);
            if (range == null) {
                // Nothing to read a range from: the game skips such an entry with a warning.
                out.add(e);
                continue;
            }
            com.google.gson.JsonObject o = e.getAsJsonObject().deepCopy();
            o.remove("formats");
            o.remove("min_format");
            o.remove("max_format");
            com.google.gson.JsonObject entry = new com.google.gson.JsonObject();
            if (anyOld) {
                com.google.gson.JsonObject formats = new com.google.gson.JsonObject();
                formats.addProperty("min_inclusive", range[0]);
                formats.addProperty("max_inclusive", range[1]);
                entry.add("formats", formats);
            }
            entry.addProperty("min_format", range[0]);
            entry.addProperty("max_format", range[1]);
            for (Map.Entry<String, com.google.gson.JsonElement> rest : o.entrySet()) entry.add(rest.getKey(), rest.getValue());
            out.add(entry);
        }
        return out;
    }

    /** The last resource pack format whose clients read an overlay's range from {@code formats}. */
    public static final int LAST_OLD_PACK_FORMAT = 64;

    /** An overlay entry's formats, from min_format/max_format or formats, or null. */
    private static int[] overlayRange(com.google.gson.JsonElement e) {
        if (!e.isJsonObject()) return null;
        com.google.gson.JsonObject o = e.getAsJsonObject();
        try {
            if (o.has("min_format") && o.has("max_format")) {
                return new int[] {major(o.get("min_format")), major(o.get("max_format"))};
            }
            com.google.gson.JsonElement f = o.get("formats");
            if (f != null && f.isJsonObject()) {
                return new int[] {f.getAsJsonObject().get("min_inclusive").getAsInt(), f.getAsJsonObject().get("max_inclusive").getAsInt()};
            }
            if (f != null && f.isJsonPrimitive()) return new int[] {f.getAsInt(), f.getAsInt()};
        } catch (RuntimeException ignored) {
            return null;
        }
        return null;
    }

    /** A format as written: 75, or [75, 1] whose first number is the major one. */
    private static int major(com.google.gson.JsonElement e) {
        return e.isJsonArray() ? e.getAsJsonArray().get(0).getAsInt() : e.getAsInt();
    }

    /** An overlay directory: what Minecraft accepts, and nothing that climbs out of the pack. */
    private static final java.util.regex.Pattern OVERLAY_DIRECTORY = java.util.regex.Pattern.compile("[a-z0-9_-]{1,64}");

    /**
     * Version OVERLAYS a pack ships ready-made: {@code resourcepack/pack.mcmeta}
     * declares them exactly as a resource pack's own would, and each declared
     * directory beside it is copied to the zip's root, where the game looks.
     * The entries are carried into the bundle's pack.mcmeta as written.
     *
     * <p>This is the one way a content folder can ship a file that must sit
     * outside {@code assets/}: a core shader for some versions only, say,
     * which in the base pack would break every client its GLSL does not
     * compile on. Studio's dialogs use it for the shader that draws a live
     * player head at its full size.
     *
     * <p>The same file's {@code filter} and {@code language} sections are
     * gathered into {@code sections} on the way, since the bundle's
     * pack.mcmeta is the only one the game will read.
     */
    private void copyOverlays(Path resourcePack, String metaPath, String namespace, Bundle bundle, DeterministicZip zip,
                              Map<String, String> writtenBy, com.google.gson.JsonArray overlays,
                              MetaSections sections, List<Diagnostic> diagnostics) {
        Path meta = resourcePack.resolve("pack.mcmeta");
        if (!Files.isRegularFile(meta)) return;
        com.google.gson.JsonArray declared;
        try {
            com.google.gson.JsonElement root = com.google.gson.JsonParser.parseString(Files.readString(meta, StandardCharsets.UTF_8));
            if (root.isJsonObject()) {
                sections.add(root.getAsJsonObject(), namespace, metaPath, diagnostics);
            }
            com.google.gson.JsonElement list = root.isJsonObject() && root.getAsJsonObject().has("overlays")
                    ? root.getAsJsonObject().getAsJsonObject("overlays").get("entries") : null;
            if (list == null || !list.isJsonArray()) return;
            declared = list.getAsJsonArray();
        } catch (IOException | RuntimeException e) {
            diagnostics.add(Diagnostic.warning(namespace, metaPath,
                    Messages.get("console.packs.could-not-be-read-so", "message", message(e))));
            return;
        }
        for (com.google.gson.JsonElement entry : declared) {
            if (!entry.isJsonObject() || !entry.getAsJsonObject().has("directory")) continue;
            String directory = entry.getAsJsonObject().get("directory").getAsString();
            if (!OVERLAY_DIRECTORY.matcher(directory).matches() || directory.equals(ASSETS)) {
                diagnostics.add(Diagnostic.warning(namespace, metaPath,
                        Messages.get("console.packs.overlay-directory-is-not-a",
                                "directory", directory)));
                continue;
            }
            copyTree(resourcePack.resolve(directory), directory, namespace, bundle, zip, writtenBy, diagnostics);
            overlays.add(entry);
            int[] range = overlayRange(entry);
            if (packFormat < FIRST_OVERLAY_FORMAT && range != null
                    && range[0] <= packFormat && packFormat <= range[1]) {
                promote(resourcePack.resolve(directory).resolve(ASSETS), namespace, zip, writtenBy, diagnostics);
            }
        }
    }

    /**
     * The first resource pack format whose clients read overlays at all
     * (1.20.2). An older client ignores the {@code overlays} section entirely.
     */
    public static final int FIRST_OVERLAY_FORMAT = 18;

    /**
     * Copies an overlay meant for this server's own version into the base.
     *
     * <p>Below 1.20.2 a client never reads an overlay, so a file that a pack
     * ships only in the overlay for its format (Studio's core shaders do: the
     * HUD shader for 1.19.4 - 1.20.1 is {@code rpe_shader_v13}) would never
     * reach anybody playing on the server's own version. The base is that
     * version's, so the overlay's files belong in it, over whatever the base
     * had at the same path, exactly as a client with overlays would see them.
     * The overlay stays too, for newer clients the range also covers.
     */
    private void promote(Path overlayAssets, String namespace, DeterministicZip zip,
                         Map<String, String> writtenBy, List<Diagnostic> diagnostics) {
        if (!Files.isDirectory(overlayAssets)) {
            return;
        }
        for (Path file : sortedFiles(overlayAssets, namespace, diagnostics)) {
            readInto(file, ASSETS + "/" + relative(overlayAssets, file), namespace, zip, writtenBy, diagnostics);
        }
    }

    /**
     * The two sections of a pack's own pack.mcmeta that mean something to the
     * game besides its overlays, gathered from every pack in a bundle.
     *
     * <p>{@code filter} hides files in the packs below this one, vanilla
     * included; every pack's patterns are kept, since one bundle now stands
     * where each of them stood. {@code language} adds languages to the game's
     * list; the first pack to declare a code keeps it, and a second that says
     * something different is warned about.
     */
    private static final class MetaSections {
        private final com.google.gson.JsonArray block = new com.google.gson.JsonArray();
        private final com.google.gson.JsonObject language = new com.google.gson.JsonObject();
        private final Map<String, String> languageBy = new HashMap<>();

        void add(com.google.gson.JsonObject meta, String namespace, String metaPath, List<Diagnostic> diagnostics) {
            com.google.gson.JsonElement filter = meta.get("filter");
            if (filter != null && filter.isJsonObject()
                    && filter.getAsJsonObject().get("block") instanceof com.google.gson.JsonArray patterns) {
                for (com.google.gson.JsonElement pattern : patterns) {
                    if (pattern.isJsonObject() && !block.contains(pattern)) {
                        block.add(pattern);
                    }
                }
            }
            com.google.gson.JsonElement languages = meta.get("language");
            if (languages == null || !languages.isJsonObject()) {
                return;
            }
            for (Map.Entry<String, com.google.gson.JsonElement> entry : languages.getAsJsonObject().entrySet()) {
                com.google.gson.JsonElement previous = language.get(entry.getKey());
                if (previous == null) {
                    language.add(entry.getKey(), entry.getValue());
                    languageBy.put(entry.getKey(), namespace);
                } else if (!previous.equals(entry.getValue())) {
                    String first = languageBy.get(entry.getKey());
                    diagnostics.add(Diagnostic.warning(namespace, metaPath,
                            Messages.get("console.packs.both-and-declare-the-language",
                            "first", first, "namespace", namespace, "key", entry.getKey())));
                }
            }
        }

        com.google.gson.JsonObject json() {
            com.google.gson.JsonObject out = new com.google.gson.JsonObject();
            if (!block.isEmpty()) {
                com.google.gson.JsonObject filter = new com.google.gson.JsonObject();
                filter.add("block", block);
                out.add("filter", filter);
            }
            if (language.size() > 0) {
                out.add("language", language);
            }
            return out;
        }
    }

    private static String escape(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\\') {
                out.append('\\').append(c);
            } else if (c < 0x20) {
                out.append(' ');
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private void addIcon(Path icon, String namespace, Bundle bundle, DeterministicZip zip,
                         Map<String, String> writtenBy, List<Diagnostic> diagnostics) {
        if (!Files.isRegularFile(icon)) {
            return;
        }
        // A bundle has one icon and its packs are visited in sorted order, so
        // the first namespace alphabetically wins. Arbitrary, but stable, and
        // stable is the property that matters: the alternative is a hash that
        // moves depending on which pack was installed first.
        if (writtenBy.containsKey(ICON)) {
            diagnostics.add(Diagnostic.warning(namespace + "/" + ICON,
                    Messages.get("console.packs.bundle-already-takes-its-icon",
                            "bundle", bundle.name(), "first", writtenBy.get(ICON))));
            return;
        }
        readInto(icon, ICON, namespace, zip, writtenBy, diagnostics);
    }

    /** What {@code /rp edit} calls the folder it keeps a dialog's drawing in: {@code dialogs/shop.studio}. */
    public static final String DRAWING_SUFFIX = ".studio";

    /**
     * What draws each dialog {@code /rp edit} wrote: a whole resource pack in
     * {@code dialogs/<name>.studio/pack}, copied as {@code resourcepack/} is.
     * One each, rather than one shared tree, so sending a dialog again replaces
     * its own files and nobody else's.
     */
    private static List<Path> dialogDrawings(Path packFolder) {
        Path dialogs = packFolder.resolve("dialogs");
        if (!Files.isDirectory(dialogs)) {
            return List.of();
        }
        try (Stream<Path> children = Files.list(dialogs)) {
            return children.filter(path -> path.getFileName().toString().endsWith(DRAWING_SUFFIX))
                    .map(path -> path.resolve("pack"))
                    .filter(Files::isDirectory)
                    .sorted()
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private void copyTree(Path from, String toPrefix, String namespace, Bundle bundle,
                          DeterministicZip zip, Map<String, String> writtenBy,
                          List<Diagnostic> diagnostics) {
        if (!Files.isDirectory(from)) {
            return;
        }
        for (Path file : sortedFiles(from, namespace, diagnostics)) {
            String path = toPrefix + "/" + relative(from, file);
            String previous = writtenBy.get(path);
            if (previous != null && FONT_FILE.matcher(path).matches() && mergeFont(file, path, namespace, zip, writtenBy)) {
                continue;
            }
            if (previous != null && ai.resourcepack.dialogruntime.DialogShaderRevision.applies(path)) {
                // A Studio dialog's overlay shader: the newest copy wins, whoever
                // sorts last (DialogShaderRevision), and saying so would only be noise.
                try {
                    byte[] mine = Files.readAllBytes(file);
                    byte[] had = zip.get(path);
                    if (ai.resourcepack.dialogruntime.DialogShaderRevision.pick(had, mine) == had) continue;
                    zip.add(path, mine);
                    writtenBy.put(path, namespace);
                } catch (IOException e) {
                    diagnostics.add(Diagnostic.error(namespace, Messages.get("console.packs.could-not-read",
                            "path", path, "message", message(e))));
                }
                continue;
            }
            if (previous != null && !same(file, zip.get(path))) {
                // Only reachable through overrides/ or a resource pack folder,
                // since everything else is namespaced. Later-sorted wins, which is stable; the warning
                // is what makes it findable.
                String folder = from.endsWith(Path.of(RESOURCE_PACK, ASSETS)) ? RESOURCE_PACK
                        : from.endsWith(OVERRIDES) ? OVERRIDES : from.getFileName().toString();
                diagnostics.add(Diagnostic.warning(namespace + "/" + folder,
                        Messages.get("console.packs.both-and-replace-in-the",
                                "previous", previous, "namespace", namespace, "path", path,
                                "bundle", bundle.name())));
            }
            readInto(file, path, namespace, zip, writtenBy, diagnostics);
        }
    }

    /**
     * Whether a file is what the bundle already holds at its path, which is
     * nothing to warn about: every addon with a Studio HUD ships one and the
     * same text shader, on purpose.
     */
    private static boolean same(Path file, byte[] had) {
        try {
            return had != null && Files.size(file) == had.length && java.util.Arrays.equals(Files.readAllBytes(file), had);
        } catch (IOException e) {
            return false;
        }
    }

    /** A font definition, in a pack or in one of its overlays. */
    private static final java.util.regex.Pattern FONT_FILE = java.util.regex.Pattern.compile("(?:[^/]+/)?assets/[^/]+/font/[^/]+[.]json");

    /**
     * Two packs that define the same font get one font holding both: its
     * providers are the first pack's and then whatever of the second's the
     * first did not already have. A font is a LIST of providers and the game
     * asks each in turn for a character, so nothing either pack draws is lost
     * — where replacing the file dropped every character only the loser
     * declared, and a Studio dialog's line that named one drew the
     * missing-glyph box and pushed everything after it out of place. False
     * when either file is not a font this can read; the caller then replaces
     * it as before.
     */
    private boolean mergeFont(Path file, String path, String namespace, DeterministicZip zip, Map<String, String> writtenBy) {
        try {
            com.google.gson.JsonObject before = com.google.gson.JsonParser.parseString(
                    new String(zip.get(path), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            com.google.gson.JsonObject added = com.google.gson.JsonParser.parseString(
                    Files.readString(file, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            com.google.gson.JsonArray providers = before.getAsJsonArray("providers");
            com.google.gson.JsonArray more = added.getAsJsonArray("providers");
            if (providers == null || more == null) {
                return false;
            }
            for (com.google.gson.JsonElement provider : more) {
                if (!providers.contains(provider)) {
                    providers.add(provider);
                }
            }
            zip.add(path, new com.google.gson.GsonBuilder().disableHtmlEscaping().create().toJson(before)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            writtenBy.put(path, writtenBy.get(path) + "+" + namespace);
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private void readInto(Path file, String path, String namespace, DeterministicZip zip,
                          Map<String, String> writtenBy, List<Diagnostic> diagnostics) {
        try {
            zip.add(path, Files.readAllBytes(file));
            writtenBy.put(path, namespace);
        } catch (IOException e) {
            diagnostics.add(Diagnostic.error(namespace,
                    Messages.get("console.packs.could-not-read", "path", path, "message", message(e))));
        }
    }

    private List<Path> sortedFiles(Path folder, String namespace, List<Diagnostic> diagnostics) {
        List<Path> found = new ArrayList<>();
        try (Stream<Path> children = Files.list(folder)) {
            List<Path> sorted = children
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
            for (Path child : sorted) {
                if (Files.isDirectory(child)) {
                    found.addAll(sortedFiles(child, namespace, diagnostics));
                } else {
                    found.add(child);
                }
            }
        } catch (IOException e) {
            diagnostics.add(Diagnostic.error(namespace,
                    Messages.get("console.packs.could-not-list-a-folder", "message", message(e))));
        }
        return found;
    }

    private static String relative(Path root, Path path) {
        return root.relativize(path).toString().replace('\\', '/');
    }

    private static String message(Exception e) {
        String text = e.getMessage();
        return text == null || text.isEmpty() ? e.getClass().getSimpleName() : text;
    }
}
