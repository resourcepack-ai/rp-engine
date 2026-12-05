package ai.resourcepack.engine.core.cosmetic;

import ai.resourcepack.engine.api.ContentDefinition;
import ai.resourcepack.engine.api.ContentKind;
import ai.resourcepack.engine.api.DefinitionNode;
import ai.resourcepack.engine.api.Diagnostic;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.core.armor3d.Armor3dBaker;
import ai.resourcepack.engine.core.armor3d.Armor3dBlockbench;
import ai.resourcepack.engine.core.armor3d.Armor3dSet;
import ai.resourcepack.engine.core.item.ModelSources;
import ai.resourcepack.engine.core.pack.PackFiles;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads {@code cosmetics/} out of a content folder.
 *
 * <pre>{@code
 * red_backpack:
 *   name: "Red Backpack"   # optional; the id when absent
 *   model: red_backpack    # assets/models/red_backpack.bbmodel; the id's path when absent
 *   slot: back             # optional; one cosmetic per slot per player
 * }</pre>
 *
 * <p>The model is a 3D armour model: a Blockbench project on the player
 * template, cubes in groups named after the bones they ride ({@code head},
 * {@code body}, {@code right_arm}...). That is the whole point of sharing the
 * format: a hat, a backpack and a pair of wings are 3D armour that sits in no
 * armour slot, and the drawing (displays posed onto the body every other tick)
 * is the 3D armour's, walk, crouch and swing included.
 *
 * <p>The slot is free text, so a server can have {@code back}, {@code hat},
 * {@code shoulder} or anything else; it only decides which cosmetics replace
 * each other. Left out, it is {@code head} for a model on the head alone and
 * {@code back} for anything else.
 */
public final class CosmeticDefinitions {

    private static final Set<String> KEYS = Set.of("name", "model", "slot");

    /** What a slot may be called: it is typed in commands and stored on players. */
    static final Pattern SLOT = Pattern.compile("[a-z0-9_-]{1,32}");

    private CosmeticDefinitions() {
    }

    /**
     * @param cosmetics by id ({@code namespace:path}), in load order
     * @param baked     the same cosmetics' sets with the files each puts in the pack
     * @param models    the {@code .bbmodel} each consumed, relative to its pack folder
     */
    public record Result(Map<String, Cosmetic> cosmetics, Map<String, Armor3dBaker.Baked> baked,
                         Map<String, String> models, List<Diagnostic> diagnostics) {

        public static Result empty() {
            return new Result(Map.of(), Map.of(), Map.of(), List.of());
        }
    }

    public static Result parse(LoadReport loaded, PackFiles files) {
        if (loaded == null) {
            return Result.empty();
        }
        Map<String, Cosmetic> cosmetics = new LinkedHashMap<>();
        Map<String, Armor3dBaker.Baked> baked = new LinkedHashMap<>();
        Map<String, String> models = new LinkedHashMap<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        for (ContentDefinition definition : loaded.definitions(ContentKind.COSMETIC)) {
            DefinitionNode body = definition.body();
            String origin = definition.origin();
            String namespace = definition.id().namespace();
            String key = definition.id().path();
            for (String written : body.keys()) {
                if (!KEYS.contains(written)) {
                    diagnostics.add(Diagnostic.warning(origin, key, written + " is not a cosmetic setting, so it "
                            + "was ignored. A cosmetic takes name, model and slot."));
                }
            }
            String model = body.string("model").orElse(key);
            Optional<ModelSources.Found> found = ModelSources.find(namespace, model, ".bbmodel",
                    path -> files.read(namespace, path));
            if (found.isEmpty()) {
                diagnostics.add(Diagnostic.error(origin, key, "No model at "
                        + ModelSources.describe(namespace, model, ".bbmodel")
                        + ". A cosmetic is a Blockbench project on the player template, with cubes in groups "
                        + "named after the bones they ride."));
                continue;
            }
            Optional<Armor3dBlockbench.Source> source = Armor3dBlockbench.read(found.get().bytes(), origin, key,
                    diagnostics);
            if (source.isEmpty()) {
                continue;
            }
            if (!source.get().quads().isEmpty()) {
                diagnostics.add(Diagnostic.warning(origin, key, "The model has mesh faces, which a cosmetic "
                        + "cannot draw (only the client's armour shaders can, and a cosmetic is not armour). "
                        + "They are left out; use cubes."));
            }
            // Under cosmetics/ in the file paths, so a cosmetic and a 3D armour
            // set with the same name in one namespace write different files.
            Armor3dBaker.Baked set = Armor3dBaker.bakeCosmetic(namespace, "cosmetics/" + key,
                    body.string("name").orElse(key), source.get());
            boolean anything = set.set().pieces().values().stream().anyMatch(p -> !p.parts().isEmpty());
            if (!anything) {
                diagnostics.add(Diagnostic.error(origin, key, "The model has no cubes on any bone, so there is "
                        + "nothing to wear. Name its groups " + Armor3dBaker.BONES.keySet() + "."));
                continue;
            }
            String slot = body.string("slot").map(s -> s.trim().toLowerCase(Locale.ROOT))
                    .orElseGet(() -> defaultSlot(set.set()));
            if (!SLOT.matcher(slot).matches()) {
                diagnostics.add(Diagnostic.error(origin, key, "slot: " + slot + " is not a slot name. Use "
                        + "lower-case letters, digits, - and _, such as back or hat."));
                continue;
            }
            String id = namespace + ":" + key;
            cosmetics.put(id, new Cosmetic(id, body.string("name").orElse(key), slot, set.set()));
            baked.put(id, set);
            if (found.get().consumable()) {
                models.put(id, found.get().path());
            }
        }
        return new Result(Collections.unmodifiableMap(cosmetics), Collections.unmodifiableMap(baked),
                Collections.unmodifiableMap(models), List.copyOf(diagnostics));
    }

    /** {@code head} for a model on the head alone, {@code back} for anything else. */
    static String defaultSlot(Armor3dSet set) {
        for (Armor3dSet.Worn worn : set.pieces().values()) {
            for (Armor3dSet.Part part : worn.parts()) {
                if (!"head".equals(part.bone())) {
                    return "back";
                }
            }
        }
        return "head";
    }
}
