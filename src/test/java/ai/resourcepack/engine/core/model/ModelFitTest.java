package ai.resourcepack.engine.core.model;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Shrinking a model that is too big for one file, and scaling it back up
 * where it is drawn.
 */
class ModelFitTest {

    private static JsonObject model(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    /** A blade two and a half blocks past the top of the range. */
    private static final String BLADE = "{\"from\":[6,0,7],\"to\":[10,72,9],"
            + "\"rotation\":{\"origin\":[8,40,8],\"axis\":\"z\",\"angle\":22.5},\"faces\":{}}";

    @Test
    void aModelThatFitsIsLeftAlone() {
        JsonObject small = model("{\"elements\":[{\"from\":[-16,0,0],\"to\":[32,16,16],\"faces\":{}}]}");

        assertTrue(ModelFit.fits(small));
        assertSame(small, ModelFit.fitted(small));
    }

    @Test
    void aModelThatIsTooBigIsShrunkAboutTheMiddleOfTheBlock() {
        JsonObject big = model("{\"elements\":[" + BLADE + "]}");
        assertFalse(ModelFit.fits(big));

        JsonObject fitted = ModelFit.fitted(big);

        // 72 is 64 from the middle and may be 24, so everything is 0.375 of
        // its distance from (8, 8, 8).
        JsonObject element = fitted.getAsJsonArray("elements").get(0).getAsJsonObject();
        assertEquals("[7.25,5,7.625]", element.get("from").toString());
        assertEquals("[8.75,32,8.375]", element.get("to").toString());
        assertEquals("[8,20,8]", element.getAsJsonObject("rotation").get("origin").toString(),
                "a cube turns about its own origin, which moves with it");
        assertTrue(ModelFit.fits(fitted));
        assertEquals("[6,0,7]", big.getAsJsonArray("elements").get(0).getAsJsonObject().get("from").toString(),
                "the model a rig is built from is not touched");
    }

    @Test
    void everyCornerOfAFittedModelIsInsideTheRange() {
        // An awkward size, so the scale is not a round number.
        JsonObject fitted = ModelFit.fitted(model("{\"elements\":["
                + "{\"from\":[-37.3,0,0],\"to\":[4,61.7,16],\"faces\":{}},"
                + "{\"from\":[0,0,-9],\"to\":[16,16,53.21],\"faces\":{}}]}"));

        for (JsonElement element : fitted.getAsJsonArray("elements")) {
            for (String key : new String[]{"from", "to"}) {
                for (JsonElement value : element.getAsJsonObject().getAsJsonArray(key)) {
                    assertTrue(value.getAsDouble() >= -16 && value.getAsDouble() <= 32, element.toString());
                }
            }
        }
    }

    @Test
    void theDisplayScalesItBackUp() {
        JsonObject fitted = ModelFit.fitted(model("{\"elements\":[" + BLADE + "]}"));

        // 1 / 0.375, in every place an item is drawn.
        JsonObject display = fitted.getAsJsonObject("display");
        for (String context : new String[]{"thirdperson_righthand", "thirdperson_lefthand",
                "firstperson_righthand", "firstperson_lefthand", "gui", "head", "ground", "fixed", "on_shelf"}) {
            assertEquals("[2.6667,2.6667,2.6667]", display.getAsJsonObject(context).get("scale").toString(), context);
        }
    }

    @Test
    void aDisplaySettingOfItsOwnKeepsItsTurnAndOffset() {
        JsonObject fitted = ModelFit.fitted(model("{\"elements\":[" + BLADE + "],\"display\":{"
                + "\"gui\":{\"rotation\":[30,225,0],\"translation\":[0,-2,0],\"scale\":[0.5,0.5,0.25]}}}"));

        JsonObject gui = fitted.getAsJsonObject("display").getAsJsonObject("gui");
        assertEquals("[30,225,0]", gui.get("rotation").toString());
        assertEquals("[0,-2,0]", gui.get("translation").toString());
        assertEquals("[1.3333,1.3333,0.6667]", gui.get("scale").toString());
    }

    @Test
    void aDisplayScaleStopsAtWhatTheClientAllows() {
        // Ten times too big: the display can give back four of them.
        JsonObject fitted = ModelFit.fitted(model(
                "{\"elements\":[{\"from\":[0,0,0],\"to\":[16,248,16],\"faces\":{}}]}"));

        JsonArray scale = fitted.getAsJsonObject("display").getAsJsonObject("gui").getAsJsonArray("scale");
        assertEquals("[4,4,4]", scale.toString());
    }

    @Test
    void aSettingLeftToAParentIsNotReplaced() {
        JsonObject fitted = ModelFit.fitted(model("{\"parent\":\"block/block\",\"elements\":[" + BLADE + "],"
                + "\"display\":{\"head\":{\"scale\":[1,1,1]}}}"));

        // One written here would drop the parent's turn and offset for that
        // place, so only the model's own settings are scaled.
        JsonObject display = fitted.getAsJsonObject("display");
        assertEquals("[2.6667,2.6667,2.6667]", display.getAsJsonObject("head").get("scale").toString());
        assertFalse(display.has("gui"));
    }
}
