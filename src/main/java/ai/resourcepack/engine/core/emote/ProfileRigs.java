package ai.resourcepack.engine.core.emote;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.bukkit.Material;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Emote rigs drawn from each player's OWN skin, fetched by the client, with
 * nothing about any player in the pack.
 *
 * <p><strong>Why.</strong> A baked rig is a copy of a skin in the pack, so
 * every newcomer is a new pack and every client that should see them has to
 * load it. Here a bone is a player head carrying the player's profile: the
 * client downloads that skin itself, exactly as it does for the player, and
 * the pack holds only what is the same for everybody. Somebody who joined a
 * second ago has a rig everybody can already see.
 *
 * <p><strong>How.</strong> A head item draws the game's head box with the
 * whole skin sheet bound. Each bone's model squashes that box into the bone's
 * own (its display transform), and the entity shader in the rigs pack draws
 * the limb's part of the sheet on it in place of the face. The shader has to
 * be told which limb, and the only thing a server can hand a vertex shader
 * through a head is where it is: a bone stands a whole number of 1024 blocks
 * above or below where it is drawn ({@link #shift}), and the shader reads the
 * number off and puts it back. The technique is bradleyq's Stable Player
 * Display (CC0); the part table and the shader here are this plugin's own.
 *
 * <p><strong>What it costs.</strong> The rigs pack carries a core shader, the
 * same file 3D armour replaces, so one merged copy is shipped per version
 * range and a server outside every range keeps baked rigs
 * ({@link #supports}). A skin has to be one Mojang's texture host serves,
 * which a pinned puppet skin is not, so those are still baked and the two
 * kinds share each bone's item definition. And a cape is not part of a skin:
 * capes stay pack textures, one per DESIGN rather than per player, so the
 * pack only changes when somebody arrives in a cape no earlier player had.
 */
public final class ProfileRigs {

    /** What a cape design's texture and model are called, ahead of its id. */
    static final String CAPE_PREFIX = "rpengine_cape_";

    /** How far apart the shader's parts stand. The shader's own number. */
    private static final float SPACING = 1024f;

    /** One merged entity shader, for the clients of some resource pack formats. */
    public record Range(String directory, int minFormat, int maxFormat, String port, String armourPort) {
    }

    /**
     * The ranges a shader has been seen drawing a rig in a real client. A
     * core shader that fails to compile costs a client the whole pack, so a
     * range is only here once it has been looked at.
     */
    static final List<Range> RANGES = List.of(
            new Range("rpengine_rig_26_1", 84, 88, "26.1", "26.1"),
            new Range("rpengine_rig_26_3", 97, 97, "26.3", "26.3"),
            new Range("rpengine_rig_26_4", 104, 104, "26.4", "26.4"));

    private static final List<String> SHADER_FILES = List.of("core/entity.fsh", "core/entity.vsh");
    private static final List<String> ARMOUR_INCLUDES = List.of(
            "include/objmc_light.glsl", "include/objmc_main.glsl", "include/objmc_tools.glsl");

    private static final Gson GSON = new GsonBuilder().create();

    /** A player as the client is asked to draw them. */
    private record Look(String url, boolean slim, String cape) {
    }

    private static volatile boolean enabled;
    private static final Map<String, Look> LOOKS = new ConcurrentHashMap<>();
    private static volatile Set<String> bakedCapes = Set.of();
    private static final Map<ItemDisplay, Float> SHIFTS = Collections.synchronizedMap(new WeakHashMap<>());

    private ProfileRigs() {
    }

    public static void enable(boolean on) {
        enabled = on;
    }

    public static boolean enabled() {
        return enabled;
    }

    /** Whether a server building packs of this format has a shader to draw these rigs with. */
    public static boolean supports(int packFormat) {
        for (Range range : RANGES) {
            if (packFormat >= range.minFormat() && packFormat <= range.maxFormat()) {
                return true;
            }
        }
        return false;
    }

    // --- who looks like what ----------------------------------------------

    /** Records where a player's skin is, from their profile. */
    static void learn(String key, String url, String variant, String capeUrl) {
        if (key == null || url == null || !SkinCache.isTextureUrl(url)) {
            return;
        }
        LOOKS.put(key.toLowerCase(Locale.ROOT), new Look(url, RigGeometry.SLIM.equals(variant), capeId(capeUrl)));
    }

    /** Whether this player's rig is drawn from their profile rather than baked. */
    static boolean known(String key) {
        return key != null && (RigBaker.DEFAULT_KEY.equals(key) || LOOKS.containsKey(key.toLowerCase(Locale.ROOT)));
    }

    /** Whether everything this player's rig needs is in the pack already. Only a new cape design is not. */
    static boolean ready(String key) {
        Look look = key == null ? null : LOOKS.get(key.toLowerCase(Locale.ROOT));
        return look != null && (look.cape() == null || bakedCapes.contains(look.cape()));
    }

    /** The rig the store holds for a player whose skin the client fetches. */
    static EmoteStore.PlayerRig rigOf(String key) {
        Look look = LOOKS.get(key.toLowerCase(Locale.ROOT));
        EmoteStore.PlayerRig rig = new EmoteStore.PlayerRig();
        rig.item = RigBaker.prefixFor(key);
        rig.variant = look != null && look.slim() ? RigGeometry.SLIM : RigGeometry.WIDE;
        rig.arms = new ArrayList<>(List.of(RigGeometry.WIDE, RigGeometry.SLIM));
        rig.jointed = true;
        rig.cape = look != null && look.cape() != null;
        return rig;
    }

    /** A cape design's id: the hash its texture is served under. Null for no cape. */
    static String capeId(String capeUrl) {
        if (capeUrl == null || capeUrl.isEmpty()) {
            return null;
        }
        String id = capeUrl.substring(capeUrl.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        return id.matches("[0-9a-f]{16,64}") ? id : null;
    }

    // --- the parts ---------------------------------------------------------

    /**
     * Which of the shader's parts a bone is, from the end of its model id
     * ({@code __jointed__slim__rightforearm}), and -1 for a bone that is not
     * a head at all (the cape). The head is a part too, though it is drawn as
     * the head it is: the shader has to know a rig's head from anybody's, to
     * leave out the faces turned away from the camera as a baked model does,
     * or a wearer in first person looks at the inside of their own face. The
     * numbering is the shader's; see {@code rig_map} in {@code entity.fsh}.
     */
    /** The head's part: the last one, so the parts every limb is cut into keep the small steps. */
    static final int HEAD = 20;

    static int part(String suffix) {
        boolean jointed = false;
        boolean slim = false;
        String bone = "";
        for (String token : suffix.split("__")) {
            if (token.isEmpty()) {
                continue;
            }
            if (token.equals("jointed")) {
                jointed = true;
            } else if (token.equals(RigGeometry.SLIM)) {
                slim = true;
            } else if (!token.equals(RigGeometry.WIDE)) {
                bone = token;
            }
        }
        switch (bone) {
            case "head":
                return HEAD;
            case "body":
                return 1;
            case "rightleg":
                return jointed ? 2 : 14;
            case "leftleg":
                return jointed ? 3 : 15;
            case "rightshin":
                return 4;
            case "leftshin":
                return 5;
            case "rightarm":
                return jointed ? (slim ? 10 : 6) : (slim ? 18 : 16);
            case "leftarm":
                return jointed ? (slim ? 11 : 7) : (slim ? 19 : 17);
            case "rightforearm":
                return slim ? 12 : 8;
            case "leftforearm":
                return slim ? 13 : 9;
            default:
                return -1;
        }
    }

    /**
     * How far up a part stands from where it is drawn, in blocks. Odd parts
     * go up and even ones down, so the jointed skeleton everybody wears stays
     * within seven steps of the truth: a float has less to give a vertex the
     * further out it is.
     */
    static float shift(int part) {
        if (part <= 0) {
            return 0f;
        }
        return SPACING * (part % 2 == 1 ? (part + 1) / 2 : -(part / 2));
    }

    // --- the items and their displays --------------------------------------

    /** Where this player's skin is, or null for the default rig or somebody never learned. */
    static String skinUrl(String key) {
        Look look = LOOKS.get(key);
        return look == null ? null : look.url();
    }

    static boolean slim(String key) {
        Look look = LOOKS.get(key);
        return look != null && look.slim();
    }

    /** The id of the cape design this player wears, or the empty string. */
    static String capeOf(String key) {
        Look look = LOOKS.get(key);
        return look == null || look.cape() == null ? "" : look.cape();
    }

    static UUID uuidOf(String key) {
        return new UUID(Long.parseUnsignedLong(key.substring(0, 16), 16), Long.parseUnsignedLong(key.substring(16), 16));
    }

    /**
     * Sets a freshly spawned bone's display up for the item it holds: a head
     * is drawn through the one display context its model squashes it in, and
     * stands off by its part's step from the first packet, so no client ever
     * sees it travel there.
     */
    static void dress(ItemDisplay display, ItemStack item, String modelId) {
        if (!enabled || item == null || item.getType() != Material.PLAYER_HEAD || !NativeRigItems.isNative(modelId)) {
            return;
        }
        display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.THIRDPERSON_RIGHTHAND);
        float shift = shift(part(RigBaker.suffixOf(modelId)));
        if (shift != 0f) {
            SHIFTS.put(display, shift);
            display.setTransformation(new Transformation(
                    new Vector3f(0f, shift, 0f), new Quaternionf(), new Vector3f(1f), new Quaternionf()));
        }
    }

    /** A bone's pose with its part's step put on, for a display {@link #dress} set up. */
    static Transformation shifted(ItemDisplay display, Transformation pose) {
        Float shift = SHIFTS.get(display);
        if (shift == null) {
            return pose;
        }
        return new Transformation(new Vector3f(pose.getTranslation()).add(0f, shift, 0f),
                pose.getLeftRotation(), pose.getScale(), pose.getRightRotation());
    }

    // --- the pack ----------------------------------------------------------

    /**
     * The rigs build: nothing per player whose skin the client fetches, the
     * old bake for a skin it cannot (a pinned one), one texture per cape
     * design, and a definition per bone that both kinds share.
     */
    static RigBaker.Baked bake(List<RigBaker.Skin> skins) {
        RigBaker.Baked out = new RigBaker.Baked();
        Map<String, byte[]> capes = new TreeMap<>();
        List<RigBaker.Part> pinned = new ArrayList<>();
        for (RigBaker.Skin skin : skins) {
            String key = skin == null || skin.key == null ? null : skin.key.toLowerCase(Locale.ROOT);
            if (key == null || out.players.containsKey(key)) {
                continue;
            }
            if (!known(key)) {
                RigBaker.Part part = RigBaker.part(skin);
                if (part != null) {
                    pinned.add(part);
                    out.parts.put(part.key, part);
                    out.players.put(part.key, part.rig);
                    out.files.putAll(part.files);
                }
                continue;
            }
            out.players.put(key, rigOf(key));
            Look look = LOOKS.get(key);
            if (look != null && look.cape() != null && skin.cape != null && skin.cape.length > 0) {
                capes.putIfAbsent(look.cape(), skin.cape);
            }
        }
        // Everybody learned since the snapshot was cut too: their rig needs nothing built.
        for (String key : LOOKS.keySet()) {
            out.players.putIfAbsent(key, rigOf(key));
        }
        out.files.putAll(files(pinned, capes));
        bakedCapes = Set.copyOf(capes.keySet());
        return out;
    }

    private static Map<String, byte[]> files(List<RigBaker.Part> pinned, Map<String, byte[]> capes) {
        Map<String, byte[]> out = new LinkedHashMap<>();
        // Every bone both skeletons and both arm widths have, by the end of its model id.
        Map<String, RigGeometry.Bone> bones = new LinkedHashMap<>();
        for (RigGeometry.Bone bone : RigGeometry.bones(RigGeometry.WIDE, false)) {
            bones.put(RigGeometry.itemName("", bone.key, null, false), bone);
        }
        for (String width : List.of(RigGeometry.WIDE, RigGeometry.SLIM)) {
            for (RigGeometry.Bone bone : RigGeometry.bones(width, false)) {
                if (RigGeometry.VARIANT_BONES.contains(bone.key)) {
                    bones.put(RigGeometry.itemName("", bone.key, width, false), bone);
                }
            }
            for (RigGeometry.Bone bone : RigGeometry.bones(width, true)) {
                boolean arm = RigGeometry.VARIANT_BONES.contains(bone.key);
                bones.putIfAbsent(RigGeometry.itemName("", bone.key, arm ? width : null, true), bone);
            }
        }
        for (Map.Entry<String, RigGeometry.Bone> entry : bones.entrySet()) {
            String suffix = entry.getKey();
            String base = RigBaker.NAMESPACE + ":block/" + HEAD_MODEL + suffix;
            out.put("assets/" + RigBaker.NAMESPACE + "/models/block/" + HEAD_MODEL + suffix + ".json",
                    GSON.toJson(headModel(entry.getValue())).getBytes(StandardCharsets.UTF_8));
            out.put("assets/" + RigBaker.NAMESPACE + "/items/" + RigBaker.DEFINITION + suffix + ".json",
                    GSON.toJson(settled(definition(suffix, pinned, headItem(base)))).getBytes(StandardCharsets.UTF_8));
        }
        // The cape: one texture and one model per design, chosen by the design's id.
        for (Map.Entry<String, byte[]> cape : capes.entrySet()) {
            String name = CAPE_PREFIX + cape.getKey();
            out.put("assets/" + RigBaker.NAMESPACE + "/textures/block/" + name + ".png", cape.getValue());
            out.put("assets/" + RigBaker.NAMESPACE + "/models/block/" + name + ".json",
                    GSON.toJson(RigGeometry.capeModel(RigBaker.NAMESPACE + ":block/" + name)).getBytes(StandardCharsets.UTF_8));
        }
        JsonObject nothing = new JsonObject();
        nothing.addProperty("type", "minecraft:empty");
        for (boolean jointed : new boolean[] {false, true}) {
            String suffix = RigGeometry.itemName("", RigGeometry.CAPE_BONE, null, jointed);
            JsonObject select = definition(suffix, pinned, nothing);
            JsonArray cases = select.getAsJsonObject("model").getAsJsonArray("cases");
            for (String id : capes.keySet()) {
                JsonObject when = new JsonObject();
                when.addProperty("when", id);
                when.add("model", model(RigBaker.NAMESPACE + ":block/" + CAPE_PREFIX + id));
                cases.add(when);
            }
            out.put("assets/" + RigBaker.NAMESPACE + "/items/" + RigBaker.DEFINITION + suffix + ".json",
                    GSON.toJson(settled(select)).getBytes(StandardCharsets.UTF_8));
        }
        return out;
    }

    /** What a head-drawn bone's base model is called, ahead of the bone's suffix. */
    private static final String HEAD_MODEL = "rigp";

    /**
     * The model that squashes the game's head box into a bone's own.
     *
     * <p>A head item's box is eight px a side, sitting on the item's floor in
     * the middle of it and facing south. A bone's box is anything, measured
     * from the rig's own origin and facing north. So: turn it round, scale
     * each axis by the bone's size over eight, and move its middle onto the
     * bone's. A baked bone is drawn through no display transform at all, so
     * this one, in the context {@link #dress} asks for, is the whole
     * difference between the two.
     */
    private static JsonObject headModel(RigGeometry.Bone bone) {
        double[] scale = {
                (bone.to[0] - bone.from[0]) / 8.0, (bone.to[1] - bone.from[1]) / 8.0, (bone.to[2] - bone.from[2]) / 8.0};
        double[] translation = {
                (bone.from[0] + bone.to[0]) / 2.0,
                (bone.from[1] + bone.to[1]) / 2.0 - RigGeometry.RIG_ORIGIN_PX + 4.0 * scale[1],
                (bone.from[2] + bone.to[2]) / 2.0};
        JsonObject transform = new JsonObject();
        transform.add("rotation", array(0, 180, 0));
        transform.add("translation", array(translation));
        transform.add("scale", array(scale));
        JsonObject display = new JsonObject();
        display.add("thirdperson_righthand", transform);
        JsonObject textures = new JsonObject();
        // Never drawn; a model with no particle texture is a warning per bone in the client's log.
        textures.addProperty("particle", "minecraft:block/soul_sand");
        JsonObject model = new JsonObject();
        model.add("textures", textures);
        model.add("display", display);
        return model;
    }

    /** A head drawn through a bone's base model, placed the way the game's own head item is. */
    private static JsonObject headItem(String base) {
        JsonObject head = new JsonObject();
        head.addProperty("type", "minecraft:player_head");
        JsonObject transformation = new JsonObject();
        transformation.add("left_rotation", array(1, 0, 0, 0));
        transformation.add("right_rotation", array(0, 0, 0, 1));
        transformation.add("scale", array(1, 1, 1));
        transformation.add("translation", array(0.5, 0, 0.5));
        JsonObject special = new JsonObject();
        special.addProperty("type", "minecraft:special");
        special.addProperty("base", base);
        special.add("model", head);
        // 26.1 and later place a head by this; before it the renderer did it itself and the key is ignored.
        special.add("transformation", transformation);
        return special;
    }

    /** One bone's definition: the baked model of each pinned skin by its key, and {@code otherwise} for everybody else. */
    private static JsonObject definition(String suffix, List<RigBaker.Part> pinned, JsonObject otherwise) {
        JsonArray cases = new JsonArray();
        for (RigBaker.Part part : pinned) {
            if (!part.suffixes.contains(suffix)) {
                continue;
            }
            JsonObject when = new JsonObject();
            when.addProperty("when", part.key);
            when.add("model", model(RigBaker.NAMESPACE + ":block/" + RigBaker.prefixFor(part.key) + suffix));
            cases.add(when);
        }
        JsonObject select = new JsonObject();
        select.addProperty("type", "minecraft:select");
        select.addProperty("property", "minecraft:custom_model_data");
        select.addProperty("index", 0);
        select.add("cases", cases);
        select.add("fallback", otherwise);
        JsonObject definition = new JsonObject();
        definition.add("model", select);
        return definition;
    }

    /** A definition as the game will take it: a select with no cases is refused outright, so it becomes its fallback. */
    private static JsonObject settled(JsonObject definition) {
        JsonObject select = definition.getAsJsonObject("model");
        if (select.has("cases") && select.getAsJsonArray("cases").isEmpty()) {
            JsonObject plain = new JsonObject();
            plain.add("model", select.get("fallback"));
            return plain;
        }
        return definition;
    }

    private static JsonObject model(String ref) {
        JsonObject model = new JsonObject();
        model.addProperty("type", "minecraft:model");
        model.addProperty("model", ref);
        return model;
    }

    private static JsonArray array(double... values) {
        JsonArray array = new JsonArray();
        for (double value : values) {
            if (value == Math.rint(value)) {
                array.add((int) value);
            } else {
                array.add(value);
            }
        }
        return array;
    }

    /** The shader overlays the rigs pack carries, as {@code [directory, min, max]}. */
    static List<Range> ranges() {
        return enabled ? RANGES : List.of();
    }

    /** One range's overlay: the merged entity shader and the armour includes it is built on. */
    static Map<String, byte[]> shaderFiles(Range range) {
        Map<String, byte[]> out = new LinkedHashMap<>();
        for (String file : SHADER_FILES) {
            out.put(range.directory() + "/assets/minecraft/shaders/" + file,
                    resource("/rig/shaders/" + range.port() + "/" + file));
        }
        for (String file : ARMOUR_INCLUDES) {
            out.put(range.directory() + "/assets/minecraft/shaders/" + file,
                    resource("/armor3d/shaders/" + range.armourPort() + "/" + file));
        }
        out.put(range.directory() + "/OBJCUBED-LICENSE.txt", resource("/armor3d/shaders/OBJCUBED-LICENSE.txt"));
        return out;
    }

    /** The bones a set of suffixes names, for a caller that wants to know what the pack holds. */
    static Set<String> capes() {
        return new LinkedHashSet<>(bakedCapes);
    }

    private static byte[] resource(String path) {
        try (InputStream in = ProfileRigs.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("The jar is missing " + path);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
