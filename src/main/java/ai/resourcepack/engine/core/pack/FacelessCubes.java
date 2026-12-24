package ai.resourcepack.engine.core.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.regex.Pattern;

/**
 * Takes every cube with no faces out of the bundle's block models.
 *
 * <p>Such a cube draws nothing, and an editor that lets you switch off a
 * hidden cube's six faces leaves one behind. The game does not shrug at it:
 * "Expected between 1 and 6 unique faces, got 0", and the whole model is the
 * purple and black cube instead. Only the player's own log says so.
 */
final class FacelessCubes {

    private static final Pattern MODEL = Pattern.compile("(?:[^/]+/)?assets/[^/]+/models/.+[.]json");
    /** What nearly every model does not have, so nearly none is parsed. */
    private static final Pattern SUSPECT = Pattern.compile("\"faces\"\\s*:\\s*\\{\\s*}");

    private FacelessCubes() {
    }

    static void drop(DeterministicZip zip) {
        for (String path : new ArrayList<>(zip.paths())) {
            if (!MODEL.matcher(path).matches()) {
                continue;
            }
            String text = new String(zip.get(path), StandardCharsets.UTF_8);
            if (!SUSPECT.matcher(text).find()) {
                continue;
            }
            try {
                JsonObject model = JsonParser.parseString(text).getAsJsonObject();
                JsonArray kept = new JsonArray();
                JsonArray cubes = model.getAsJsonArray("elements");
                int[] now = new int[cubes.size()];
                for (int i = 0; i < now.length; i++) {
                    JsonElement cube = cubes.get(i);
                    boolean drawn = cube.getAsJsonObject().getAsJsonObject("faces").size() > 0;
                    now[i] = drawn ? kept.size() : -1;
                    if (drawn) {
                        kept.add(cube);
                    }
                }
                model.add("elements", kept);
                if (model.has("groups")) {
                    model.add("groups", renumbered(model.getAsJsonArray("groups"), now));
                }
                zip.add(path, model.toString().getBytes(StandardCharsets.UTF_8));
            } catch (RuntimeException e) {
                // Not a model the game would read either way: left as written.
            }
        }
    }

    /** An editor's groups, which name the cubes in them by number. */
    private static JsonArray renumbered(JsonArray children, int[] now) {
        JsonArray out = new JsonArray();
        for (JsonElement child : children) {
            if (child.isJsonPrimitive()) {
                int at = child.getAsInt();
                if (at >= 0 && at < now.length && now[at] >= 0) {
                    out.add(now[at]);
                }
                continue;
            }
            JsonObject group = child.getAsJsonObject();
            if (group.has("children")) {
                group.add("children", renumbered(group.getAsJsonArray("children"), now));
            }
            out.add(group);
        }
        return out;
    }
}
