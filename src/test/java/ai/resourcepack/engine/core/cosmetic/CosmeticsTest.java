package ai.resourcepack.engine.core.cosmetic;

import ai.resourcepack.engine.api.Diagnostic;
import ai.resourcepack.engine.core.armor3d.Armor3dBaker;
import ai.resourcepack.engine.core.armor3d.Armor3dBlockbench;
import ai.resourcepack.engine.core.armor3d.Armor3dSet;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CosmeticsTest {

    private static final String PNG =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk"
                    + "+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";

    private static String cube(String uuid, String from, String to, String origin) {
        String face = "{\"uv\": [0, 0, 8, 8], \"texture\": 0}";
        return "{\"name\": \"" + uuid + "\", \"type\": \"cube\", \"uuid\": \"" + uuid + "\","
                + " \"from\": [" + from + "], \"to\": [" + to + "], \"origin\": [" + origin + "],"
                + " \"faces\": {\"north\": " + face + ", \"south\": " + face + "}}";
    }

    /** A top hat on the head and a backpack on the body, in Blockbench 5.0's shape. */
    private static String hatAndPack(boolean pack) {
        return "{"
                + "\"meta\": {\"format_version\": \"5.0\", \"model_format\": \"free\"},"
                + "\"resolution\": {\"width\": 16, \"height\": 16},"
                + "\"elements\": ["
                + cube("hat", "-3, 32, -3", "3, 38, 3", "0, 32, 0")
                + (pack ? "," + cube("pack", "-3, 14, 2", "3, 22, 5", "0, 18, 3.5") : "")
                + "],"
                + "\"groups\": ["
                + "{\"name\": \"head\", \"origin\": [0, 24, 0], \"rotation\": [0, 0, 0], \"uuid\": \"g-head\"},"
                + "{\"name\": \"body\", \"origin\": [0, 24, 0], \"rotation\": [0, 0, 0], \"uuid\": \"g-body\"}"
                + "],"
                + "\"outliner\": ["
                + "{\"uuid\": \"g-head\", \"children\": [\"hat\"]},"
                + "{\"uuid\": \"g-body\", \"children\": [" + (pack ? "\"pack\"" : "") + "]}"
                + "],"
                + "\"textures\": [{\"name\": \"hat.png\", \"id\": \"0\", \"uuid\": \"t-0\","
                + " \"source\": \"data:image/png;base64," + PNG + "\"}]"
                + "}";
    }

    private static Armor3dBaker.Baked bake(boolean pack) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        Armor3dBlockbench.Source source = Armor3dBlockbench.read(hatAndPack(pack).getBytes(StandardCharsets.UTF_8),
                "shop/cosmetics/hats.yml", "top_hat", diagnostics).orElseThrow();
        return Armor3dBaker.bakeCosmetic("shop", "cosmetics/top_hat", "Top Hat", source);
    }

    @Test
    void theHeadIsDisplaysTooAndNothingGoesToTheShaders() {
        Armor3dBaker.Baked baked = bake(true);
        Armor3dSet set = baked.set();

        Armor3dSet.Worn head = set.piece(Armor3dSet.Piece.HELMET).orElseThrow();
        assertEquals(1, head.parts().size());
        assertEquals("head", head.parts().get(0).bone());
        assertEquals("body", set.piece(Armor3dSet.Piece.CHESTPLATE).orElseThrow().parts().get(0).bone());
        assertTrue(set.shaderProtocols().isEmpty());
        assertTrue(baked.overlayFiles().isEmpty());
        assertFalse(set.drawnBy(777));
        // Under cosmetics/, apart from any 3D armour set of the same name.
        assertTrue(baked.files().keySet().stream()
                .anyMatch(path -> path.startsWith("assets/shop/models/item/armor3d/cosmetics/top_hat/")),
                baked.files().keySet().toString());
    }

    @Test
    void aModelOnTheHeadAloneDefaultsToTheHeadSlot() {
        assertEquals("head", CosmeticDefinitions.defaultSlot(bake(false).set()));
        assertEquals("back", CosmeticDefinitions.defaultSlot(bake(true).set()));
    }

    @Test
    void whatSomebodyWearsRoundTripsThroughTheirData() {
        Map<String, String> worn = new LinkedHashMap<>();
        worn.put("back", "shop:red_backpack");
        worn.put("head", "shop:hats/top_hat");
        String text = Cosmetics.encode(worn);
        assertEquals("back=shop:red_backpack;head=shop:hats/top_hat", text);
        assertEquals(worn, Cosmetics.decode(text));
        assertTrue(Cosmetics.decode("").isEmpty());
        assertTrue(Cosmetics.decode(null).isEmpty());
        assertEquals(Map.of("back", "shop:a"), Cosmetics.decode("back=shop:a;=x;broken"));
    }

    @Test
    void eachCosmeticHasItsOwnPermission() {
        Cosmetic hat = new Cosmetic("shop:hats/top_hat", "Top Hat", "head", bake(false).set());
        assertEquals("rpengine.cosmetic.wear.shop.hats.top_hat", hat.permission());
    }
}
