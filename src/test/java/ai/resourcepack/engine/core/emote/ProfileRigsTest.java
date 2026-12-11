package ai.resourcepack.engine.core.emote;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Rigs drawn from each player's own skin: the part numbers, the pack and the shaders. */
class ProfileRigsTest {

    private static final String ALEX = "0123456789abcdef0123456789abcdef";
    private static final String SKIN = "http://textures.minecraft.net/texture/"
            + "1a4af718455d4aab528e7a61f86fa25e6a369d1768dcb13f7df319a713eb810b";

    @AfterEach
    void off() {
        ProfileRigs.enable(false);
    }

    @Test
    void everyBoneOfEverySkeletonIsItsOwnPart() {
        Set<Integer> seen = new HashSet<>();
        for (boolean jointed : new boolean[] {false, true}) {
            for (String width : List.of(RigGeometry.WIDE, RigGeometry.SLIM)) {
                for (RigGeometry.Bone bone : RigGeometry.bones(width, jointed)) {
                    if (bone.key.equals(RigGeometry.CAPE_BONE)) {
                        continue;
                    }
                    boolean arm = RigGeometry.VARIANT_BONES.contains(bone.key);
                    String suffix = RigGeometry.itemName("", bone.key, arm ? width : null, jointed);
                    int part = ProfileRigs.part(suffix);
                    assertTrue(part > 0, suffix + " has to be a part the shader knows");
                    seen.add(part);
                }
            }
        }
        // The body, the head, four whole limbs (two arm widths) and eight halves (two arm widths).
        assertEquals(20, seen.size(), "two bones that share a part would be drawn as each other");
        assertEquals(-1, ProfileRigs.part(RigGeometry.itemName("", RigGeometry.CAPE_BONE, null, true)),
                "a cape is a model of its own, not a head");
    }

    @Test
    void partsStandWholeStepsApartAndTheJointedOnesStayClose() {
        assertEquals(0f, ProfileRigs.shift(0));
        Set<Float> seen = new HashSet<>();
        for (int part = 1; part <= ProfileRigs.HEAD; part++) {
            float shift = ProfileRigs.shift(part);
            assertNotEquals(0f, shift, "part " + part);
            assertEquals(0f, Math.abs(shift % 1024f), "the shader reads whole steps of 1024 blocks");
            assertTrue(seen.add(shift), "part " + part + " stands where another does");
        }
        // The jointed skeleton (parts 1 to 13) is what everybody wears: a float has less to give further out.
        for (int part = 1; part <= 13; part++) {
            assertTrue(Math.abs(ProfileRigs.shift(part)) <= 7 * 1024f, "part " + part);
        }
        // Odd parts are (part + 1) / 2 steps up, even ones part / 2 steps down: the shader's own rule.
        assertEquals(1024f, ProfileRigs.shift(1));
        assertEquals(-1024f, ProfileRigs.shift(2));
        assertEquals(-10 * 1024f, ProfileRigs.shift(ProfileRigs.HEAD));
    }

    @Test
    void onlyTheRangesSeenInAClientAreSupported() {
        for (int format : new int[] {84, 86, 88, 97}) {
            assertTrue(ProfileRigs.supports(format), "format " + format);
        }
        for (int format : new int[] {46, 83, 89, 96, 98}) {
            assertFalse(ProfileRigs.supports(format), "format " + format);
        }
    }

    @Test
    void theShadersOfEveryRangeAreInTheJar() {
        ProfileRigs.enable(true);
        assertFalse(ProfileRigs.ranges().isEmpty());
        for (ProfileRigs.Range range : ProfileRigs.ranges()) {
            Map<String, byte[]> files = ProfileRigs.shaderFiles(range);
            String shaders = range.directory() + "/assets/minecraft/shaders/";
            for (String name : List.of("core/entity.vsh", "core/entity.fsh")) {
                String source = new String(files.get(shaders + name), StandardCharsets.UTF_8);
                assertTrue(source.contains("rigPart"), range.directory() + " " + name + " has no rig branch");
                // A see-through pixel of an outer layer is blended over the inner one here, never by the game:
                // the game's own order of the two layers is not stable on a bone (holes through a pair of glasses).
                if (name.endsWith(".fsh")) {
                    assertTrue(source.contains("rigUnder"), range.directory() + " " + name + " blends outer layers itself");
                }
                // The armour's own branch has to still be there: the two features replace the same file.
                assertTrue(source.contains("objmc"), range.directory() + " " + name + " lost 3D armour");
                // 26.3 compiles for Vulkan too, where 'half' is a reserved word and one use costs the whole pack.
                assertFalse(source.matches("(?s).*\\bhalf\\b\\s*[=;].*"), range.directory() + " " + name);
            }
            assertTrue(files.containsKey(shaders + "include/objmc_main.glsl"));
        }
        ProfileRigs.enable(false);
        assertTrue(ProfileRigs.ranges().isEmpty(), "a server on baked rigs ships no entity shader");
    }

    @Test
    void aPlayerWhoseSkinTheClientFetchesPutsNothingOfTheirsInThePack() {
        ProfileRigs.enable(true);
        ProfileRigs.learn(ALEX, SKIN, RigGeometry.SLIM, null);
        assertTrue(ProfileRigs.known(ALEX));
        assertTrue(ProfileRigs.ready(ALEX), "with no cape there is nothing to wait for");

        RigBaker.Baked baked = ProfileRigs.bake(List.of());

        EmoteStore.PlayerRig rig = baked.players.get(ALEX);
        assertEquals(RigGeometry.SLIM, rig.variant);
        assertTrue(rig.jointed);
        assertFalse(rig.cape);
        for (String path : baked.files.keySet()) {
            assertFalse(path.contains(ALEX), path + " is about one player");
            assertFalse(path.endsWith(".png"), path + ": no skin and no cape went in");
        }
    }

    @Test
    void noDefinitionIsASelectWithNothingToChoose() {
        ProfileRigs.enable(true);
        RigBaker.Baked baked = ProfileRigs.bake(List.of());
        int definitions = 0;
        for (Map.Entry<String, byte[]> file : baked.files.entrySet()) {
            if (!file.getKey().contains("/items/")) {
                continue;
            }
            definitions++;
            JsonObject model = JsonParser.parseString(new String(file.getValue(), StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonObject("model");
            JsonElement cases = model.get("cases");
            // The game refuses the whole definition for an empty case list, and the bone is then never drawn.
            assertTrue(cases == null || !cases.getAsJsonArray().isEmpty(), file.getKey());
        }
        assertTrue(definitions > 20, "a definition per bone");
    }

    @Test
    void aSkinFromAnywhereButMojangsHostIsNotLearned() {
        ProfileRigs.learn("fedcba9876543210fedcba9876543210", "https://example.com/skin.png", RigGeometry.WIDE, null);
        assertFalse(ProfileRigs.known("fedcba9876543210fedcba9876543210"), "the client would not fetch it");
    }

    @Test
    void aCapeIsKnownByItsDesign() {
        assertEquals("2340c0e03dd24a11b15a8b33c2a7e9e32abb2051b2481d0ba7defd635ca7a933", ProfileRigs.capeId(
                "http://textures.minecraft.net/texture/2340c0e03dd24a11b15a8b33c2a7e9e32abb2051b2481d0ba7defd635ca7a933"));
        assertNull(ProfileRigs.capeId(null));
        assertNull(ProfileRigs.capeId("http://textures.minecraft.net/texture/not-a-hash"));
    }
}
