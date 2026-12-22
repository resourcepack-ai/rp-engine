package ai.resourcepack.engine.core.item;

import ai.resourcepack.engine.core.Messages;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ItemInfo;
import ai.resourcepack.engine.api.ModelShape;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Takes a model file an author exported from Blockbench and makes it fit the
 * pack it is being built into.
 *
 * <p>The awkward part is textures. Blockbench writes them as whatever the
 * author had loaded, typically a bare path like {@code item/sword} or one
 * carrying somebody else's namespace. Neither resolves once the file is inside
 * our pack, and a texture that does not resolve is the purple-and-black square
 * with nothing to trace it to. So a bare path is rewritten into the pack's own
 * namespace, and an explicit one is left exactly as written — an author who
 * typed {@code minecraft:item/stick} meant it.
 *
 * <p>Only textures are touched. Everything else in the file — elements, uvs,
 * display transforms, {@code gui_light}, whatever Blockbench emitted — goes
 * through unread, because a converter that thinks it understands the whole
 * format has to change every time Mojang adds a field.
 */
public final class Geometry {

    /** Written with sorted keys and no spaces so the same input is the same bytes. */
    private static final Gson GSON = new GsonBuilder().create();

    private Geometry() {
    }

    /**
     * How much room a model actually takes up, in blocks.
     *
     * <p>Read off the geometry rather than asked for, because the person who
     * modelled something already decided how big it is and making them say it
     * again in YAML is how the two end up disagreeing. A hitbox that is
     * smaller than what you can see means most of a statue cannot be punched
     * and the part that can is buried inside it.
     */
    public static final class Bounds {

        private final float width;
        private final float height;
        private final float top;
        private final ModelShape shape;

        Bounds(float width, float height) {
            this(width, height, 0f, ModelShape.NONE);
        }

        Bounds(float width, float height, float top, ModelShape shape) {
            this.width = width;
            this.height = height;
            this.top = top;
            this.shape = shape;
        }

        /** The wider of its two horizontal extents, in blocks. */
        public float width() {
            return width;
        }

        /** Its vertical extent, in blocks. */
        public float height() {
            return height;
        }

        /**
         * How far above the model's floor (y 0) its highest element reaches,
         * in blocks. Not {@link #height}: a model that starts below its floor,
         * or above it, has an extent that says nothing about where its top is,
         * and the top is where a worn model's name goes.
         */
        public float top() {
            return top;
        }

        /**
         * Every element's box, in MODEL UNITS: {@code from x,y,z} then
         * {@code to x,y,z}, 16 to the block.
         *
         * <p>Measuring the outside of a model answers "how big is it" and
         * throws away the only thing that can answer "where IS it" — which is
         * what a vehicle needs, and what a single box gets wrong for every
         * model that is not a crate. A block model is already a list of boxes,
         * so this is not a derived shape, it is the elements.
         *
         * <p>{@link ModelShape} owns what the numbers mean once they are
         * placed; this class only reads them off the file.
         */
        public ModelShape shape() {
            return shape;
        }

        @Override
        public String toString() {
            return width + "x" + height + " (" + shape.size() + " boxes)";
        }
    }

    /** What came out, the texture ids it wants, and how big it is. */
    public static final class Model {

        private final byte[] json;
        private final List<String> textures;
        private final Bounds bounds;

        Model(byte[] json, List<String> textures, Bounds bounds) {
            this.json = json;
            this.textures = textures;
            this.bounds = bounds;
        }

        /** How much room it takes up. */
        public Bounds bounds() {
            return bounds;
        }

        /** The rewritten model file. */
        public byte[] json() {
            return json;
        }

        /**
         * Every texture it references, as {@code namespace:path}, sorted.
         *
         * <p>So the builder can say which one is missing rather than leaving
         * somebody to work it out from a black and purple cube.
         */
        public List<String> textures() {
            return textures;
        }
    }

    /**
     * Measures every item that names a model, straight off the content folder.
     *
     * <p>The files are read a second time here — the pack builder also reads
     * them — and that is the cheaper of two bad options. Threading measurements
     * out of the build would put the pack builder in the business of telling
     * the placement layer things, and these files are small and read once per
     * reload.
     *
     * <p>An item whose model cannot be read is simply absent from the result:
     * the builder reports the problem properly, and failing to measure only
     * means the hitbox falls back to one block. {@code onProblem} is for a
     * debug log, not for a user.
     */
    public static Map<ContentId, Bounds> measure(Path content, Collection<ItemInfo> items,
                                                 Consumer<String> onProblem) {
        Map<ContentId, Bounds> measured = new HashMap<>();
        for (ItemInfo item : items) {
            String name = item.model().orElse(null);
            if (name == null) {
                continue;
            }
            Path pack = content.resolve(item.id().namespace());
            Optional<ModelSources.Found> found = ModelSources.find(item.id().namespace(), name, ".json",
                    path -> readInside(pack, path, item.id(), onProblem));
            found.flatMap(model -> read(model.bytes(), model.textureNamespace()))
                    .ifPresent(model -> measured.put(item.id(), model.bounds()));
        }
        return measured;
    }

    /**
     * How far above its floor the model {@code item} wears reaches, in blocks,
     * or 0 when it cannot be read. A Blockbench project counts as well as a
     * JSON model, because that is what a mob's model usually is: the top is
     * read off the same converted elements the pack is built from.
     *
     * <p>Separate from {@link #measure}, which deliberately reads JSON only:
     * what it measures sizes a placed piece's hitbox, and teaching it about
     * Blockbench would quietly resize every placed {@code .bbmodel}.
     */
    public static float topOf(Path content, ItemInfo item, Consumer<String> onProblem) {
        String name = item == null ? null : item.model().orElse(null);
        if (name == null) {
            return 0f;
        }
        String namespace = item.id().namespace();
        Path pack = content.resolve(namespace);
        Optional<Model> json = ModelSources.find(namespace, name, ".json",
                        path -> readInside(pack, path, item.id(), onProblem))
                .flatMap(model -> read(model.bytes(), model.textureNamespace()));
        if (json.isPresent()) {
            return json.get().bounds().top();
        }
        return ModelSources.find(namespace, name, ".bbmodel", path -> readInside(pack, path, item.id(), onProblem))
                .flatMap(found -> BbModel.convert(found.bytes(), namespace, item.id().path()))
                .map(converted -> boundsOf(converted.model()).top())
                .orElse(0f);
    }

    /** A file inside a pack folder, never outside it, or empty. */
    private static Optional<byte[]> readInside(Path pack, String path, ContentId id, Consumer<String> onProblem) {
        Path file = pack.resolve(path).normalize();
        if (!file.startsWith(pack.normalize()) || !Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Files.readAllBytes(file));
        } catch (IOException e) {
            onProblem.accept(Messages.get("console.items.could-not-measure", "id", id, "error", e.getMessage()));
            return Optional.empty();
        }
    }

    /**
     * Rewrites {@code source} for {@code namespace}.
     *
     * @return the model, or empty if the file is not a JSON object
     */
    public static Optional<Model> read(byte[] source, String namespace) {
        if (source == null || namespace == null) {
            return Optional.empty();
        }
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(new String(source, StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) {
                return Optional.empty();
            }
            root = parsed.getAsJsonObject();
        } catch (JsonSyntaxException e) {
            return Optional.empty();
        }

        List<String> referenced = new ArrayList<>();
        JsonElement textures = root.get("textures");
        if (textures != null && textures.isJsonObject()) {
            JsonObject rewritten = new JsonObject();
            // Sorted, so two builds of the same file are the same bytes.
            Map<String, JsonElement> sorted = new TreeMap<>();
            for (Map.Entry<String, JsonElement> entry : textures.getAsJsonObject().entrySet()) {
                sorted.put(entry.getKey(), entry.getValue());
            }
            for (Map.Entry<String, JsonElement> entry : sorted.entrySet()) {
                String value = entry.getValue().isJsonPrimitive()
                        ? entry.getValue().getAsString()
                        : "";
                // A leading # is a reference to another slot in the same file,
                // not a texture path. Rewriting one would break the link.
                if (value.isEmpty() || value.startsWith("#")) {
                    rewritten.add(entry.getKey(), entry.getValue());
                    continue;
                }
                String resolved = value.indexOf(':') >= 0 ? value : namespace + ':' + value;
                rewritten.addProperty(entry.getKey(), resolved);
                referenced.add(resolved);
            }
            root.add("textures", rewritten);
        }

        // A model with no parent and no elements renders as nothing. Left
        // alone rather than repaired: guessing a parent for somebody else's
        // file is how a converter starts lying about what it was given.
        return Optional.of(new Model(
                GSON.toJson(root).getBytes(StandardCharsets.UTF_8),
                List.copyOf(referenced.stream().distinct().sorted().toList()),
                boundsOf(root)));
    }

    /**
     * Measures the elements.
     *
     * <p>Minecraft's model space is 16 units to a block and runs from -16 to
     * 32, so a model may legally be three blocks across and three tall. A
     * character model built to the top of that space is two blocks of height
     * above the ground, which is why placed model cannot assume one.
     */
    private static Bounds boundsOf(JsonObject root) {
        JsonElement elements = root.get("elements");
        if (elements == null || !elements.isJsonArray()) {
            return new Bounds(1f, 1f);
        }
        float[] lo = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE};
        float[] hi = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        List<ModelShape.Element> elementList = new ArrayList<>();
        boolean any = false;
        for (JsonElement element : elements.getAsJsonArray()) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject cube = element.getAsJsonObject();
            ModelShape.Element one = elementOf(cube);
            if (one == null) {
                continue;
            }
            elementList.add(one);
            for (String key : new String[] {"from", "to"}) {
                float[] point = corner(cube.get(key));
                if (point == null) {
                    continue;
                }
                for (int axis = 0; axis < 3; axis++) {
                    lo[axis] = Math.min(lo[axis], point[axis]);
                    hi[axis] = Math.max(hi[axis], point[axis]);
                }
            }
            any = true;
        }
        if (!any) {
            return new Bounds(1f, 1f);
        }
        // The wider of the two horizontal extents: an Interaction hitbox is a
        // square column, so the narrow axis has to give.
        float width = Math.max(hi[0] - lo[0], hi[2] - lo[2]) / 16f;
        float height = (hi[1] - lo[1]) / 16f;
        return new Bounds(Math.max(0.1f, width), Math.max(0.1f, height), hi[1] / 16f,
                ModelShape.ofElements(elementList));
    }

    /**
     * One element, transcribed rather than converted, or null if it has no
     * readable corners.
     *
     * <p><strong>The turn is passed on, not folded in.</strong> The format
     * stores an unrotated cube plus an angle, and an earlier version of this
     * enclosed the two in a box — which is several times the volume of a long
     * thin element on the diagonal, so a handrail became an invisible wall a
     * foot away from itself. {@link ModelShape} keeps the angle and turns the
     * query instead.
     */
    private static ModelShape.Element elementOf(JsonObject cube) {
        float[] from = corner(cube.get("from"));
        float[] to = corner(cube.get("to"));
        if (from == null || to == null) {
            return null;
        }
        float[] box = {from[0], from[1], from[2], to[0], to[1], to[2]};

        JsonElement rotation = cube.get("rotation");
        if (rotation == null || !rotation.isJsonObject()) {
            return ModelShape.Element.of(box);
        }
        JsonObject turn = rotation.getAsJsonObject();
        float[] origin = corner(turn.get("origin"));
        JsonElement axis = turn.get("axis");
        JsonElement angle = turn.get("angle");
        if (origin == null || axis == null || angle == null) {
            return ModelShape.Element.of(box);
        }
        try {
            return ModelShape.Element.turned(box, axis.getAsString(), angle.getAsFloat(), origin);
        } catch (RuntimeException e) {
            return ModelShape.Element.of(box);
        }
    }

    /** Three numbers out of a JSON array, or null if it is not one. */
    private static float[] corner(JsonElement value) {
        if (value == null || !value.isJsonArray() || value.getAsJsonArray().size() < 3) {
            return null;
        }
        try {
            return new float[] {
                value.getAsJsonArray().get(0).getAsFloat(),
                value.getAsJsonArray().get(1).getAsFloat(),
                value.getAsJsonArray().get(2).getAsFloat()};
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Where a texture id lands inside a built pack. */
    public static String zipPathOf(String textureId) {
        int colon = textureId.indexOf(':');
        String namespace = textureId.substring(0, colon);
        String path = textureId.substring(colon + 1);
        return "assets/" + namespace + "/textures/" + path + ".png";
    }
}
