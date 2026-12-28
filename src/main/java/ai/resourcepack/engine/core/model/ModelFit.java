package ai.resourcepack.engine.core.model;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Makes a model that is too big for the block model format small enough to
 * load, without changing how it looks as an item.
 *
 * <p>A cube may reach from -16 to 32 on each axis and no further: the client
 * refuses the whole file otherwise, logs "Failed to load model" and draws the
 * missing model. An animated model larger than that still places correctly,
 * because it is placed as its parts and each part is within the range. But the
 * whole model is also written, as what the item looks like in a hand or a
 * chest, and that one file was refused.
 *
 * <p>So the whole model is shrunk about the middle of the block (8, 8, 8)
 * until it fits, and every display setting is scaled up by the same amount.
 * A display scale is applied about that same middle, so the two cancel and the
 * item draws as it was authored. The client holds a display scale to 4, so a
 * model more than four times too big draws smaller than authored instead of
 * not at all.
 */
public final class ModelFit {

    /** How far from the middle of the block a cube's corner may be. */
    private static final float REACH = (ModelRigs.ELEMENT_MAX - ModelRigs.ELEMENT_MIN) / 2f;
    private static final float MIDDLE = (ModelRigs.ELEMENT_MAX + ModelRigs.ELEMENT_MIN) / 2f;

    /** The most a display may scale a model by; the client clamps to it. */
    private static final float MAX_DISPLAY_SCALE = 4f;

    /** Every place an item is drawn that a model can have a display setting for. */
    private static final String[] CONTEXTS = {
            "thirdperson_righthand", "thirdperson_lefthand",
            "firstperson_righthand", "firstperson_lefthand",
            "gui", "head", "ground", "fixed", "on_shelf"};

    private ModelFit() {
    }

    /** Whether every cube of {@code model} is inside the range the format allows. */
    public static boolean fits(JsonObject model) {
        return farthest(model) <= REACH;
    }

    /**
     * {@code model} as a file the client will load: the same object when it
     * already fits, and otherwise a copy shrunk to fit and scaled back up by
     * its display settings.
     *
     * <p>A model with a {@code parent} is given a setting only where it has one
     * of its own, because one written here would replace the parent's whole
     * setting for that place, turn and offset included. It draws smaller in
     * the places it leaves to its parent.
     */
    public static JsonObject fitted(JsonObject model) {
        float farthest = farthest(model);
        if (farthest <= REACH) {
            return model;
        }
        float shrink = REACH / farthest;
        JsonObject out = model.deepCopy();
        for (JsonElement raw : array(out, "elements")) {
            if (!raw.isJsonObject()) {
                continue;
            }
            JsonObject element = raw.getAsJsonObject();
            scalePoint(element, "from", shrink);
            scalePoint(element, "to", shrink);
            // A cube turns about its own origin, which moves with it.
            for (String key : new String[]{"rotation", "free_rotation"}) {
                JsonElement rotation = element.get(key);
                if (rotation != null && rotation.isJsonObject()) {
                    scalePoint(rotation.getAsJsonObject(), "origin", shrink);
                }
            }
        }

        JsonElement declared = out.get("display");
        JsonObject display = declared != null && declared.isJsonObject()
                ? declared.getAsJsonObject() : new JsonObject();
        boolean inherits = out.has("parent");
        for (String context : CONTEXTS) {
            JsonElement own = display.get(context);
            if (own != null && own.isJsonObject()) {
                grow(own.getAsJsonObject(), 1f / shrink);
            } else if (!inherits) {
                JsonObject added = new JsonObject();
                grow(added, 1f / shrink);
                display.add(context, added);
            }
        }
        if (display.size() > 0) {
            out.add("display", display);
        }
        return out;
    }

    /** The farthest any cube's corner is from the middle of the block, on any axis. */
    private static float farthest(JsonObject model) {
        float farthest = 0f;
        for (JsonElement raw : array(model, "elements")) {
            if (!raw.isJsonObject()) {
                continue;
            }
            for (String key : new String[]{"from", "to"}) {
                float[] corner = vec3(raw.getAsJsonObject(), key);
                if (corner == null) {
                    continue;
                }
                for (float value : corner) {
                    farthest = Math.max(farthest, Math.abs(value - MIDDLE));
                }
            }
        }
        return farthest;
    }

    private static void scalePoint(JsonObject holder, String key, float by) {
        float[] point = vec3(holder, key);
        if (point == null) {
            return;
        }
        JsonArray out = new JsonArray();
        for (float value : point) {
            out.add(tidy(MIDDLE + (value - MIDDLE) * by));
        }
        holder.add(key, out);
    }

    /** Multiplies a display setting's scale, which is 1 on each axis when unwritten. */
    private static void grow(JsonObject setting, float by) {
        float[] scale = vec3(setting, "scale");
        JsonArray out = new JsonArray();
        for (int axis = 0; axis < 3; axis++) {
            float grown = (scale == null ? 1f : scale[axis]) * by;
            out.add(tidy(Math.max(-MAX_DISPLAY_SCALE, Math.min(MAX_DISPLAY_SCALE, grown))));
        }
        setting.add("scale", out);
    }

    /**
     * Four decimal places, and whole numbers written whole. The rounding is
     * also what keeps the farthest corner at exactly the limit: a float a hair
     * past 32 would be refused all over again.
     */
    private static Number tidy(float value) {
        double rounded = Math.round(value * 10000d) / 10000d;
        if (rounded == Math.rint(rounded)) {
            return (int) rounded;
        }
        return rounded;
    }

    private static JsonArray array(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonArray() ? value.getAsJsonArray() : new JsonArray();
    }

    private static float[] vec3(JsonObject object, String key) {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonArray() || value.getAsJsonArray().size() < 3) {
            return null;
        }
        JsonArray array = value.getAsJsonArray();
        try {
            return new float[]{array.get(0).getAsFloat(), array.get(1).getAsFloat(), array.get(2).getAsFloat()};
        } catch (RuntimeException e) {
            return null;
        }
    }
}
