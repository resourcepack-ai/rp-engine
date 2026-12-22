package ai.resourcepack.engine.core.recipe;

import ai.resourcepack.engine.api.ContentDefinition;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentKind;
import ai.resourcepack.engine.api.DefinitionNode;
import ai.resourcepack.engine.api.Diagnostic;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.api.RecipeInfo;

import ai.resourcepack.engine.core.Messages;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Reads recipe definitions.
 *
 * <p>Free of Bukkit, which matters more here than usual: a recipe is fiddly
 * data — a pattern, a key map, the arithmetic of how many rows and columns —
 * and all of it can be got wrong in ways that produce a recipe nobody can
 * craft. Every one of those checks is a test.
 */
public final class RecipeDefinitions {

    /** A crafting grid is three by three, and a pattern cannot exceed it. */
    private static final int MAX_ROWS = 3;
    private static final int MAX_COLUMNS = 3;

    private RecipeDefinitions() {
    }

    /** Everything of kind RECIPE in {@code loaded}, parsed. */
    public static Result parse(LoadReport loaded) {
        Map<ContentId, RecipeInfo> recipes = new LinkedHashMap<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        if (loaded == null) {
            return new Result(Map.of(), List.of());
        }
        for (ContentDefinition definition : loaded.definitions(ContentKind.RECIPE)) {
            parseOne(definition, diagnostics)
                    .map(recipe -> recipe.replacing(replaces(definition, diagnostics)))
                    .ifPresent(recipe -> recipes.put(recipe.id(), recipe));
        }
        return new Result(Map.copyOf(recipes), List.copyOf(diagnostics));
    }

    private static Optional<RecipeInfo> parseOne(ContentDefinition definition, List<Diagnostic> diagnostics) {
        DefinitionNode body = definition.body();
        String origin = definition.origin();
        String where = definition.id().path();

        RecipeInfo.Type type;
        String declared = body.string("type").orElse("shaped").trim().toUpperCase(Locale.ROOT).replace('-', '_');
        try {
            type = RecipeInfo.Type.valueOf(declared);
        } catch (IllegalArgumentException e) {
            diagnostics.add(Diagnostic.error(origin, where,
                    Messages.get("console.recipes.type-is-not-a-kind",
                            "value", declared.toLowerCase(Locale.ROOT), "types", types())));
            return Optional.empty();
        }

        switch (type) {
            case SMITHING:
            case SMITHING_TRIM:
            case BREWING:
            case ANVIL:
                return station(definition, type, diagnostics);
            default:
                break;
        }

        Optional<String> result = body.string("result");
        if (result.isEmpty()) {
            diagnostics.add(Diagnostic.error(origin, where,
                    Messages.get("console.recipes.no-result-a-recipe-has")));
            return Optional.empty();
        }

        int amount = body.integer("amount").orElse(1);
        if (amount < 1 || amount > 64) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.recipes.amount-is-outside-1-to", "amount", amount)));
            amount = 1;
        }

        List<String> rows = List.of();
        Map<String, String> keys = Map.of();
        List<String> ingredients = List.of();

        if (type == RecipeInfo.Type.SHAPED) {
            rows = body.strings("pattern");
            if (rows.isEmpty()) {
                diagnostics.add(Diagnostic.error(origin, where,
                        Messages.get("console.recipes.shaped-recipe-needs-a-pattern")));
                return Optional.empty();
            }
            if (rows.size() > MAX_ROWS) {
                diagnostics.add(Diagnostic.error(origin, where,
                        Messages.get("console.recipes.pattern-is-at-most-rows",
                                "max-rows", MAX_ROWS, "count", rows.size())));
                return Optional.empty();
            }
            for (String row : rows) {
                if (row.length() > MAX_COLUMNS) {
                    diagnostics.add(Diagnostic.error(origin, where,
                            Messages.get("console.recipes.row-is-wide-a-crafting",
                                    "row", row, "count", row.length(), "max-columns", MAX_COLUMNS)));
                    return Optional.empty();
                }
            }

            Optional<DefinitionNode> declaredKeys = body.node("keys");
            Map<String, String> parsedKeys = new LinkedHashMap<>();
            if (declaredKeys.isPresent()) {
                for (String key : declaredKeys.get().keys()) {
                    declaredKeys.get().string(key)
                            .ifPresent(value -> parsedKeys.put(key, value));
                }
            }
            keys = Map.copyOf(parsedKeys);

            // Every character in the pattern has to stand for something, or
            // the recipe is one nobody can craft and nothing in game says why.
            for (String row : rows) {
                for (int i = 0; i < row.length(); i++) {
                    String character = String.valueOf(row.charAt(i));
                    if (!character.equals(" ") && !keys.containsKey(character)) {
                        diagnostics.add(Diagnostic.error(origin, where,
                                Messages.get("console.recipes.pattern-uses-and-keys-does",
                                        "character", character)));
                        return Optional.empty();
                    }
                }
            }
        } else {
            ingredients = body.strings("ingredients");
            if (ingredients.isEmpty()) {
                Optional<String> single = body.string("ingredient");
                if (single.isPresent()) {
                    ingredients = List.of(single.get());
                }
            }
            if (ingredients.isEmpty()) {
                diagnostics.add(Diagnostic.error(origin, where,
                        Messages.get("console.recipes.nothing-to-make-it-from")));
                return Optional.empty();
            }
            if (type != RecipeInfo.Type.SHAPELESS && ingredients.size() > 1) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.recipes.recipe-takes-one-ingredient-using",
                                "value", declared.toLowerCase(Locale.ROOT), "count", ingredients.size() - 1)));
                ingredients = List.of(ingredients.get(0));
            }
            if (type == RecipeInfo.Type.SHAPELESS && ingredients.size() > 9) {
                diagnostics.add(Diagnostic.error(origin, where,
                        Messages.get("console.recipes.crafting-grid-holds-nine-ingredients",
                                "count", ingredients.size())));
                return Optional.empty();
            }
        }

        float experience = 0f;
        int cookingTime = 200;
        if (type == RecipeInfo.Type.SMELTING || type == RecipeInfo.Type.BLASTING
                || type == RecipeInfo.Type.SMOKING || type == RecipeInfo.Type.CAMPFIRE) {
            experience = body.string("experience").map(RecipeDefinitions::number).orElse(0f);
            // Vanilla's own defaults: a furnace is ten seconds, and the fast
            // ones are half that. Getting this wrong is not an error, it is a
            // recipe that feels wrong to play, which nobody reports.
            int fallback = type == RecipeInfo.Type.BLASTING || type == RecipeInfo.Type.SMOKING ? 100 : 200;
            cookingTime = body.integer("time").orElse(fallback);
            if (cookingTime < 1) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.recipes.time-is-not-a-number",
                                "cooking-time", cookingTime, "used", fallback)));
                cookingTime = fallback;
            }
        }

        return Optional.of(RecipeInfo.of(definition.id(), type, result.get(), amount,
                rows, keys, ingredients, experience, cookingTime));
    }

    /**
     * A recipe made at a smithing table, a brewing stand or an anvil: named
     * slots rather than a grid, which is why it is parsed apart from the rest.
     */
    private static Optional<RecipeInfo> station(ContentDefinition definition, RecipeInfo.Type type,
                                                List<Diagnostic> diagnostics) {
        DefinitionNode body = definition.body();
        String origin = definition.origin();
        String where = definition.id().path();
        String name = type.name().toLowerCase(Locale.ROOT);

        Optional<String> template = body.string("template");
        // A brewing stand's bottle slot is what the other two call the base,
        // and "input" is what most people coming from elsewhere call it.
        Optional<String> base = body.string("base").or(() -> body.string("input"));
        Optional<String> addition = body.string("addition");
        Optional<String> ingredient = body.string("ingredient");
        Optional<String> result = body.string("result");

        List<String> missing = new ArrayList<>();
        if (type == RecipeInfo.Type.SMITHING || type == RecipeInfo.Type.SMITHING_TRIM) {
            if (template.isEmpty()) missing.add("template");
            if (base.isEmpty()) missing.add("base");
            if (addition.isEmpty()) missing.add("addition");
            if (type == RecipeInfo.Type.SMITHING && result.isEmpty()) missing.add("result");
        } else if (type == RecipeInfo.Type.BREWING) {
            if (base.isEmpty()) missing.add("base");
            if (ingredient.isEmpty()) missing.add("ingredient");
            if (result.isEmpty()) missing.add("result");
        } else if (base.isEmpty()) {
            missing.add("base");
        }
        if (!missing.isEmpty()) {
            diagnostics.add(Diagnostic.error(origin, where,
                    Messages.get("console.recipes.recipe-needs",
                            "name", name, "missing", String.join(", ", missing), "slots-of", slotsOf(type))));
            return Optional.empty();
        }

        int amount = body.integer("amount").orElse(1);
        if (amount < 1 || amount > 64) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.recipes.amount-is-outside-1-to", "amount", amount)));
            amount = 1;
        }

        String made = result.orElse("");
        if (type == RecipeInfo.Type.SMITHING_TRIM && result.isPresent()) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.recipes.trim-recipe-has-no-result")));
            made = "";
        }

        int additionAmount = 1;
        int cost = 0;
        int repairPoints = 0;
        float repairFraction = 0f;
        if (type == RecipeInfo.Type.ANVIL) {
            additionAmount = body.integer("addition-amount").orElse(1);
            if (additionAmount < 1 || additionAmount > 64) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.recipes.addition-amount-is-outside-1",
                                "addition-amount", additionAmount)));
                additionAmount = 1;
            }
            cost = body.integer("cost").orElse(1);
            if (cost < 0) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.recipes.cost-is-not-a-number", "cost", cost)));
                cost = 0;
            } else if (cost >= 40) {
                // Vanilla's own ceiling: at 40 a survival player is told
                // "Too Expensive!" and cannot take the result at all.
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.recipes.cost-is-40-or-more", "cost", cost)));
            }
            Optional<String> repair = body.string("repair");
            if (repair.isPresent() && result.isPresent()) {
                diagnostics.add(Diagnostic.error(origin, where,
                        Messages.get("console.recipes.anvil-recipe-either-makes-a")));
                return Optional.empty();
            }
            if (repair.isEmpty() && result.isEmpty()) {
                diagnostics.add(Diagnostic.error(origin, where,
                        Messages.get("console.recipes.anvil-recipe-needs-a-result")));
                return Optional.empty();
            }
            if (repair.isPresent()) {
                if (addition.isEmpty()) {
                    diagnostics.add(Diagnostic.error(origin, where,
                            Messages.get("console.recipes.repair-needs-an-addition-the")));
                    return Optional.empty();
                }
                String text = repair.get().trim();
                try {
                    if (text.endsWith("%")) {
                        repairFraction = Float.parseFloat(text.substring(0, text.length() - 1).trim()) / 100f;
                    } else {
                        repairPoints = Integer.parseInt(text);
                    }
                } catch (NumberFormatException e) {
                    repairFraction = 0f;
                    repairPoints = 0;
                }
                if (repairFraction <= 0f && repairPoints <= 0) {
                    diagnostics.add(Diagnostic.error(origin, where,
                            Messages.get("console.recipes.repair-is-not-a-number", "text", text)));
                    return Optional.empty();
                }
                repairFraction = Math.min(1f, repairFraction);
            }
        } else {
            for (String key : List.of("cost", "repair", "addition-amount")) {
                if (body.has(key)) {
                    diagnostics.add(Diagnostic.warning(origin, where,
                            Messages.get("console.recipes.for-an-anvil-recipe-and",
                                    "key", key, "name", name)));
                }
            }
        }

        boolean copyData = body.bool("copy-data").orElse(Boolean.TRUE);
        RecipeInfo.Stations stations = RecipeInfo.Stations.of(
                template.orElse(null), base.orElse(null), addition.orElse(null), copyData,
                type == RecipeInfo.Type.SMITHING_TRIM ? body.string("pattern").orElse(null) : null,
                additionAmount, cost, repairPoints, repairFraction);
        List<String> ingredients = ingredient.map(List::of).orElse(List.of());
        return Optional.of(RecipeInfo.of(definition.id(), type, made, amount,
                List.of(), Map.of(), ingredients, 0f, 0, stations));
    }

    /**
     * {@code replaces:}, the server recipes this one takes the place of, as
     * keys. A bare name is vanilla's, so {@code stick} is {@code minecraft:stick},
     * which is the id {@code /recipe} and the recipe book use.
     */
    private static List<String> replaces(ContentDefinition definition, List<Diagnostic> diagnostics) {
        List<String> keys = new ArrayList<>();
        for (String written : definition.body().strings("replaces")) {
            String key = written.trim().toLowerCase(Locale.ROOT);
            if (key.indexOf(':') < 0) {
                key = "minecraft:" + key;
            }
            if (!key.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
                diagnostics.add(Diagnostic.warning(definition.origin(), definition.id().path(),
                        Messages.get("console.recipes.replaces-is-not-a-recipe", "value", written)));
            } else if (!keys.contains(key)) {
                keys.add(key);
            }
        }
        return keys;
    }

    /** What each station recipe is made of, for the message when part of it is missing. */
    private static String slotsOf(RecipeInfo.Type type) {
        switch (type) {
            case SMITHING:
                return Messages.get("console.recipes.smithing-table-takes-a-template");
            case SMITHING_TRIM:
                return Messages.get("console.recipes.smithing-table-takes-a-template-a");
            case BREWING:
                return Messages.get("console.recipes.brewing-stand-brews-the-base");
            default:
                return Messages.get("console.recipes.anvil-takes-a-base-on");
        }
    }

    private static float number(String text) {
        try {
            return Float.parseFloat(text.trim());
        } catch (NumberFormatException e) {
            return 0f;
        }
    }

    private static String types() {
        List<String> names = new ArrayList<>();
        for (RecipeInfo.Type type : RecipeInfo.Type.values()) {
            names.add(type.name().toLowerCase(Locale.ROOT));
        }
        return String.join(", ", names);
    }

    /** The recipes, and what was wrong with the ones that are missing. */
    public static final class Result {

        private final Map<ContentId, RecipeInfo> recipes;
        private final List<Diagnostic> diagnostics;

        Result(Map<ContentId, RecipeInfo> recipes, List<Diagnostic> diagnostics) {
            this.recipes = recipes;
            this.diagnostics = diagnostics;
        }

        /** Every recipe that parsed, keyed by id. */
        public Map<ContentId, RecipeInfo> recipes() {
            return recipes;
        }

        /** What went wrong. */
        public List<Diagnostic> diagnostics() {
            return diagnostics;
        }
    }
}
