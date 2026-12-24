package ai.resourcepack.engine.core.recipe;

import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.Feature;
import ai.resourcepack.engine.api.Items;
import ai.resourcepack.engine.api.RecipeInfo;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.version.Compatibility;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.BlastingRecipe;
import org.bukkit.inventory.CampfireRecipe;
import org.bukkit.inventory.CookingRecipe;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.SmithingRecipe;
import org.bukkit.inventory.SmithingTransformRecipe;
import org.bukkit.inventory.SmithingTrimRecipe;
import org.bukkit.inventory.SmokingRecipe;
import org.bukkit.inventory.StonecuttingRecipe;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Registers a pack's recipes with the server, and takes them away again.
 *
 * <p><strong>Taking them away is the part that matters.</strong> A recipe lives
 * in the server's own registry, not in ours, so a reload that only added would
 * leave every previous version of every recipe behind — and a recipe deleted
 * from a content pack would keep working for ever, which is a bug nobody can
 * fix without restarting. Everything registered is remembered, and dropped by
 * the next load that does not have it.
 *
 * <p><strong>One the next load does have is left standing</strong>
 * ({@link #register}). The server works its whole recipe book out again for
 * every recipe added or removed, and sends it to everybody online, so taking
 * sixty away and putting the same sixty back froze it for over a second a
 * reload.
 *
 * <p>Ingredients are resolved late, after every pack has loaded, so a recipe
 * may name an item from a pack that had not been read when it was parsed.
 * Otherwise load order would decide whether somebody's recipe worked.
 *
 * <p>Three kinds are not the server's alone. A smithing recipe is registered
 * but its result is decided by {@link RecipeStations}; an anvil recipe is
 * nothing but {@link RecipeStations}, there being no anvil recipe to register;
 * and a brewing recipe goes to Paper's brewer, there being no Bukkit one (see
 * {@link PaperBrewing}).
 *
 * <p>A recipe with {@code replaces:} also takes the server recipes it names
 * away, once it has itself been registered, and they go back when it goes.
 * Removing rather than out-ranking is the only way: two recipes for the same
 * grid both match, and the game picks one, usually vanilla's. Put back from
 * the {@link Recipe} the server handed over rather than by resetting every
 * recipe, which would undo every other plugin's too.
 */
public final class Recipes {

    private final Plugin plugin;
    private final Items items;
    private final Compatibility compatibility;
    private final RecipeStations stations;
    private final VanillaRecipeGuard guard;
    /** Every recipe standing in the server's registry, and what it was made of. */
    private final Map<NamespacedKey, List<Object>> registered = new LinkedHashMap<>();
    /** The last load's, while the next one is being registered over it. */
    private Map<NamespacedKey, List<Object>> standing = Map.of();
    private Map<NamespacedKey, Recipe> taken = Map.of();
    private final List<NamespacedKey> brewing = new ArrayList<>();
    private final Map<NamespacedKey, Recipe> replaced = new LinkedHashMap<>();
    /** What the last load gave, for {@link #watchReloads}. */
    private Map<ContentId, RecipeInfo> last = Map.of();
    private Optional<PaperBrewing> brewer;
    private int anvilCount;

    public Recipes(Plugin plugin, Items items, Compatibility compatibility) {
        this.plugin = plugin;
        this.items = items;
        this.compatibility = compatibility;
        this.stations = new RecipeStations(items, compatibility);
        this.guard = new VanillaRecipeGuard(items);
    }

    /**
     * The listener the smithing table and the anvil need. Registered once by
     * the plugin; it holds whatever the last {@link #replace} gave it.
     */
    public Listener stations() {
        return stations;
    }

    /**
     * The listeners that keep custom items out of vanilla's recipes: the guard,
     * and on a server with a crafter, the crafter's arm of it. See
     * {@link VanillaRecipeGuard}. Registered once by the plugin. Also the
     * one that fills in an item made of parts from what it was crafted from,
     * {@link PartAssembly}, which has to run after the guard.
     */
    public List<Listener> vanillaGuards() {
        if (compatibility.has(Feature.CRAFTER)) {
            return List.of(guard, new CrafterGuard(guard), new PartAssembly(items));
        }
        return List.of(guard, new PartAssembly(items));
    }

    /** {@code items.vanilla-recipes}: true lets every custom item into vanilla's recipes. */
    public void allowVanillaRecipes(boolean allow) {
        guard.allowAll(allow);
    }

    /**
     * Replaces every recipe this engine has registered.
     *
     * @return what could not be registered, as sentences a console can print
     */
    public List<String> replace(Map<ContentId, RecipeInfo> recipes) {
        List<String> problems = new ArrayList<>();
        if (recipes == null) {
            clear();
            return problems;
        }
        last = recipes;
        standing = new LinkedHashMap<>(registered);
        taken = new LinkedHashMap<>(replaced);
        registered.clear();
        replaced.clear();
        clearBrewing();
        Map<NamespacedKey, RecipeStations.Smithing> smithing = new LinkedHashMap<>();
        List<RecipeStations.Anvil> anvil = new ArrayList<>();
        int unbrewed = 0;
        for (RecipeInfo info : recipes.values()) {
            try {
                switch (info.type()) {
                    case ANVIL:
                        anvil(info, problems).ifPresent(resolved -> {
                            anvil.add(resolved);
                            takeOver(info, problems);
                        });
                        break;
                    case BREWING:
                        int brewed = brewing.size();
                        if (!brew(info, problems)) {
                            unbrewed++;
                        } else if (brewing.size() > brewed) {
                            takeOver(info, problems);
                        }
                        break;
                    case SMITHING:
                    case SMITHING_TRIM:
                        smithing(info, problems).ifPresent(resolved -> {
                            smithing.put(keyOf(info.id()), resolved);
                            takeOver(info, problems);
                        });
                        break;
                    default:
                        build(info, problems).ifPresent(recipe -> {
                            register(info, recipe);
                            takeOver(info, problems);
                        });
                }
            } catch (IllegalArgumentException | IllegalStateException e) {
                // A duplicate key, or an ingredient the server refused. Never
                // let one bad recipe stop the rest being registered.
                problems.add(info.id() + ": " + e.getMessage());
            }
        }
        if (unbrewed > 0) {
            problems.add(Messages.get("console.recipes.brewing-recipe-was-not-registered", "count", unbrewed));
        }
        for (NamespacedKey key : standing.keySet()) {
            Bukkit.removeRecipe(key);
        }
        taken.keySet().removeAll(replaced.keySet());
        putBack(taken);
        standing = Map.of();
        taken = Map.of();
        anvilCount = anvil.size();
        stations.replace(smithing, anvil);
        return problems;
    }

    /**
     * Puts the recipes back after a datapack reload ({@code /minecraft:reload},
     * {@code /datapack enable}), which reads the server's own from disk again
     * and drops every one a plugin added. Paper says when, and Spigot does
     * not; there, {@code /rp reload} brings them back.
     */
    public void watchReloads() {
        Class<? extends Event> reloaded;
        try {
            reloaded = Class.forName("io.papermc.paper.event.server.ServerResourcesReloadedEvent")
                    .asSubclass(Event.class);
        } catch (ClassNotFoundException | ClassCastException e) {
            return;
        }
        Bukkit.getPluginManager().registerEvent(reloaded, stations, EventPriority.MONITOR,
                (listener, event) -> Tasks.global(plugin, () -> replace(last)), plugin);
    }

    /** Puts a recipe in the server's registry, unless the same one is standing there from the last load. */
    private void register(RecipeInfo info, Recipe recipe) {
        NamespacedKey key = keyOf(info.id());
        List<Object> made = madeOf(info, recipe);
        List<Object> had = standing.remove(key);
        if (had != null) {
            // Asked of the server too: a datapack reload empties its registry.
            if (had.equals(made) && Bukkit.getRecipe(key) != null) {
                registered.put(key, made);
                return;
            }
            Bukkit.removeRecipe(key);
        }
        Bukkit.addRecipe(recipe);
        registered.put(key, made);
    }

    /** Everything about a recipe the server was given, to tell one from the next load's. */
    static List<Object> madeOf(RecipeInfo info, Recipe recipe) {
        List<Object> made = new ArrayList<>();
        made.add(info.type());
        made.add(info.pattern());
        made.add(recipe.getResult());
        if (recipe instanceof ShapedRecipe) {
            made.add(List.of(((ShapedRecipe) recipe).getShape()));
            made.add(((ShapedRecipe) recipe).getChoiceMap());
        } else if (recipe instanceof ShapelessRecipe) {
            made.add(((ShapelessRecipe) recipe).getChoiceList());
        } else if (recipe instanceof CookingRecipe) {
            made.add(((CookingRecipe<?>) recipe).getInputChoice());
            made.add(((CookingRecipe<?>) recipe).getExperience());
            made.add(((CookingRecipe<?>) recipe).getCookingTime());
        } else if (recipe instanceof StonecuttingRecipe) {
            made.add(((StonecuttingRecipe) recipe).getInputChoice());
        } else if (recipe instanceof SmithingRecipe) {
            made.add(((SmithingRecipe) recipe).getBase());
            made.add(((SmithingRecipe) recipe).getAddition());
            if (recipe instanceof SmithingTransformRecipe) {
                made.add(((SmithingTransformRecipe) recipe).getTemplate());
            } else if (recipe instanceof SmithingTrimRecipe) {
                made.add(((SmithingTrimRecipe) recipe).getTemplate());
            }
        } else {
            // A kind nobody told this about: never the same as the last one.
            made.add(new Object());
        }
        return made;
    }

    /** Removes every recipe this engine registered, and puts back every one it replaced. */
    public void clear() {
        for (NamespacedKey key : registered.keySet()) {
            Bukkit.removeRecipe(key);
        }
        last = Map.of();
        registered.clear();
        putBack(replaced);
        replaced.clear();
        clearBrewing();
        anvilCount = 0;
        stations.clear();
    }

    private void putBack(Map<NamespacedKey, Recipe> originals) {
        for (Map.Entry<NamespacedKey, Recipe> entry : originals.entrySet()) {
            try {
                if (Bukkit.getRecipe(entry.getKey()) == null) {
                    Bukkit.addRecipe(entry.getValue());
                }
            } catch (IllegalArgumentException | IllegalStateException e) {
                plugin.getLogger().warning(Messages.get("console.recipes.could-not-put-back-the",
                        "key", entry.getKey(), "error", e.getMessage()));
            }
        }
    }

    private void clearBrewing() {
        if (!brewing.isEmpty() && brewer != null) {
            brewer.ifPresent(paper -> brewing.forEach(paper::remove));
        }
        brewing.clear();
    }

    /** How many are currently registered, anvil recipes included. */
    public int size() {
        return registered.size() + brewing.size() + anvilCount;
    }

    /** How many server recipes are currently taken away by {@code replaces:}. */
    public int replacedCount() {
        return replaced.size();
    }

    /**
     * Takes away the server recipes {@code info} replaces. Called only once
     * {@code info} is registered, so a replacement that failed leaves the
     * original working rather than leaving nothing.
     */
    private void takeOver(RecipeInfo info, List<String> problems) {
        for (String written : info.replaces()) {
            NamespacedKey key = NamespacedKey.fromString(written);
            if (key == null || replaced.containsKey(key)) {
                continue;
            }
            if (key.getNamespace().equals(plugin.getName().toLowerCase(Locale.ROOT))) {
                problems.add(Messages.get("console.recipes.replaces-which-is-one-of",
                        "id", info.id(), "value", written));
                continue;
            }
            Recipe original = Bukkit.getRecipe(key);
            if (original == null && taken.containsKey(key)) {
                // Taken away by the last load, and still gone.
                replaced.put(key, taken.get(key));
                continue;
            }
            if (original == null) {
                problems.add(Messages.get("console.recipes.replaces-and-this-server-has",
                        "id", info.id(), "value", written));
                continue;
            }
            Bukkit.removeRecipe(key);
            replaced.put(key, original);
        }
    }

    private NamespacedKey keyOf(ContentId id) {
        // The path carries the namespace too, because a NamespacedKey's own
        // namespace is this plugin and two packs may both define "ruby_block".
        return new NamespacedKey(plugin,
                (id.namespace() + "_" + id.path()).replace('/', '_').toLowerCase(Locale.ROOT));
    }

    /** An ingredient, or empty with the reason added to {@code problems}. */
    private Optional<RecipeItem> resolve(RecipeInfo info, String written, String role, List<String> problems) {
        Optional<RecipeItem> item = RecipeItem.resolve(written, items);
        if (item.isEmpty()) {
            problems.add(Messages.get("console.recipes.its-is-not-an-item",
                    "id", info.id(), "role", role, "value", written));
        }
        return item;
    }

    /**
     * A crafting ingredient, which may be several items any of which will do:
     * {@code tools:iron_head | tools:gold_head}. What an item made of parts is
     * crafted from, one recipe for every combination.
     */
    private Optional<RecipeChoice> anyOf(RecipeInfo info, String written, List<String> problems) {
        if (written == null || written.indexOf('|') < 0) {
            return resolve(info, written, "ingredient", problems).map(RecipeItem::exact);
        }
        List<ItemStack> exact = new ArrayList<>();
        List<org.bukkit.Material> plain = new ArrayList<>();
        for (String one : written.split("[|]")) {
            Optional<RecipeItem> item = resolve(info, one, "ingredient", problems);
            if (item.isEmpty()) {
                return Optional.empty();
            }
            RecipeChoice choice = item.get().exact();
            if (choice instanceof RecipeChoice.ExactChoice) {
                exact.addAll(((RecipeChoice.ExactChoice) choice).getChoices());
            } else {
                plain.add(item.get().material());
            }
        }
        if (exact.isEmpty()) {
            return Optional.of(new RecipeChoice.MaterialChoice(plain));
        }
        // Mixed: a plain material is matched as a plain stack of itself.
        for (org.bukkit.Material material : plain) {
            exact.add(new ItemStack(material));
        }
        return Optional.of(new RecipeChoice.ExactChoice(exact));
    }

    private Optional<Recipe> build(RecipeInfo info, List<String> problems) {
        Optional<RecipeItem> result = resolve(info, info.result(), "result", problems);
        if (result.isEmpty()) {
            return Optional.empty();
        }
        ItemStack made = result.get().stack(info.amount());
        NamespacedKey key = keyOf(info.id());

        switch (info.type()) {
            case SHAPED: {
                ShapedRecipe recipe = new ShapedRecipe(key, made);
                recipe.shape(info.rows().toArray(new String[0]));
                for (Map.Entry<String, String> entry : info.keys().entrySet()) {
                    Optional<RecipeChoice> choice = anyOf(info, entry.getValue(), problems);
                    if (choice.isEmpty()) {
                        return Optional.empty();
                    }
                    recipe.setIngredient(entry.getKey().charAt(0), choice.get());
                }
                return Optional.of(recipe);
            }
            case SHAPELESS: {
                ShapelessRecipe recipe = new ShapelessRecipe(key, made);
                for (String ingredient : info.ingredients()) {
                    Optional<RecipeChoice> choice = anyOf(info, ingredient, problems);
                    if (choice.isEmpty()) {
                        return Optional.empty();
                    }
                    recipe.addIngredient(choice.get());
                }
                return Optional.of(recipe);
            }
            case STONECUTTING: {
                return resolve(info, info.ingredients().get(0), "ingredient", problems)
                        .map(choice -> new StonecuttingRecipe(key, made, choice.exact()));
            }
            default: {
                Optional<RecipeItem> ingredient = resolve(info, info.ingredients().get(0), "ingredient", problems);
                if (ingredient.isEmpty()) {
                    return Optional.empty();
                }
                RecipeChoice choice = ingredient.get().exact();
                switch (info.type()) {
                    case BLASTING:
                        return Optional.of(new BlastingRecipe(
                                key, made, choice, info.experience(), info.cookingTime()));
                    case SMOKING:
                        return Optional.of(new SmokingRecipe(
                                key, made, choice, info.experience(), info.cookingTime()));
                    case CAMPFIRE:
                        return Optional.of(new CampfireRecipe(
                                key, made, choice, info.experience(), info.cookingTime()));
                    default:
                        return Optional.of(new FurnaceRecipe(
                                key, made, choice, info.experience(), info.cookingTime()));
                }
            }
        }
    }

    /**
     * A smithing recipe: registered with the server on loose choices, so the
     * table lets the items in, and resolved for {@link RecipeStations}, which
     * decides what comes out.
     */
    private Optional<RecipeStations.Smithing> smithing(RecipeInfo info, List<String> problems) {
        Optional<RecipeItem> template = resolve(info, info.template().orElse(""), "template", problems);
        Optional<RecipeItem> base = resolve(info, info.base().orElse(""), "base", problems);
        Optional<RecipeItem> addition = resolve(info, info.addition().orElse(""), "addition", problems);
        if (template.isEmpty() || base.isEmpty() || addition.isEmpty()) {
            return Optional.empty();
        }
        NamespacedKey key = keyOf(info.id());
        boolean templates = compatibility.has(Feature.SMITHING_TEMPLATES);

        if (info.type() == RecipeInfo.Type.SMITHING_TRIM) {
            if (!templates) {
                problems.add(Messages.get("console.recipes.trim-recipes-need-minecraft-where",
                        "id", info.id(), "since", Feature.SMITHING_TEMPLATES.since()));
                return Optional.empty();
            }
            Optional<Recipe> trim = trim(info, key, template.get(), base.get(), addition.get(), problems);
            if (trim.isEmpty()) {
                return Optional.empty();
            }
            register(info, trim.get());
            return Optional.of(new RecipeStations.Smithing(info, template.get(), base.get(), addition.get(), null));
        }

        Optional<RecipeItem> result = resolve(info, info.result(), "result", problems);
        if (result.isEmpty()) {
            return Optional.empty();
        }
        ItemStack made = result.get().stack(info.amount());
        Recipe recipe = templates
                ? new SmithingTransformRecipe(key, made,
                template.get().loose(), base.get().loose(), addition.get().loose())
                // The old two-slot table: the same upgrade, without a template.
                : legacySmithing(key, made, base.get(), addition.get());
        register(info, recipe);
        return Optional.of(new RecipeStations.Smithing(info, template.get(), base.get(), addition.get(),
                result.get()));
    }

    @SuppressWarnings("deprecation")
    private static Recipe legacySmithing(NamespacedKey key, ItemStack made, RecipeItem base, RecipeItem addition) {
        return new SmithingRecipe(key, made, base.loose(), addition.loose());
    }

    /**
     * A trim recipe, in whichever form this server takes.
     *
     * <p>Until 1.21.5 a trim's pattern came from its template item, so the
     * recipe names none, and a template that is not a vanilla trim template
     * trims nothing. From 1.21.5 the recipe names the pattern, and the
     * constructor that takes one is looked up rather than called, so the
     * engine still loads below it. A recipe there without a pattern borrows
     * the one its template stands for, when it is a vanilla template.
     */
    private Optional<Recipe> trim(RecipeInfo info, NamespacedKey key, RecipeItem template, RecipeItem base,
                                  RecipeItem addition, List<String> problems) {
        Constructor<SmithingTrimRecipe> withPattern = null;
        try {
            withPattern = SmithingTrimRecipe.class.getConstructor(NamespacedKey.class, RecipeChoice.class,
                    RecipeChoice.class, RecipeChoice.class, TrimPattern.class);
        } catch (NoSuchMethodException e) {
            // Below 1.21.5: the template decides the pattern.
        }
        if (withPattern == null) {
            return Optional.of(newTrim(key, template, base, addition));
        }
        String patternKey = info.pattern().orElseGet(() -> patternOf(template.material()));
        if (patternKey == null) {
            problems.add(Messages.get("console.recipes.trim-recipe-on-this-version", "id", info.id()));
            return Optional.empty();
        }
        NamespacedKey patternId = NamespacedKey.fromString(patternKey.toLowerCase(Locale.ROOT));
        TrimPattern pattern = patternId == null ? null : Registry.TRIM_PATTERN.get(patternId);
        if (pattern == null) {
            problems.add(Messages.get("console.recipes.pattern-is-not-a-trim",
                    "id", info.id(), "pattern-key", patternKey));
            return Optional.empty();
        }
        try {
            return Optional.of(withPattern.newInstance(key, template.loose(), base.loose(), addition.loose(),
                    pattern));
        } catch (ReflectiveOperationException e) {
            problems.add(Messages.get("console.recipes.server-refused-the-trim-recipe",
                    "id", info.id(), "error", e.getMessage()));
            return Optional.empty();
        }
    }

    @SuppressWarnings("deprecation")
    private static Recipe newTrim(NamespacedKey key, RecipeItem template, RecipeItem base, RecipeItem addition) {
        return new SmithingTrimRecipe(key, template.loose(), base.loose(), addition.loose());
    }

    /** The pattern a vanilla trim template stands for: SENTRY_ARMOR_TRIM_SMITHING_TEMPLATE is minecraft:sentry. */
    static String patternOf(Material template) {
        String name = template.name();
        String suffix = "_ARMOR_TRIM_SMITHING_TEMPLATE";
        return name.endsWith(suffix)
                ? "minecraft:" + name.substring(0, name.length() - suffix.length()).toLowerCase(Locale.ROOT)
                : null;
    }

    private Optional<RecipeStations.Anvil> anvil(RecipeInfo info, List<String> problems) {
        Optional<RecipeItem> base = resolve(info, info.base().orElse(""), "base", problems);
        Optional<RecipeItem> addition = info.addition().isPresent()
                ? resolve(info, info.addition().get(), "addition", problems)
                : Optional.empty();
        if (base.isEmpty() || (info.addition().isPresent() && addition.isEmpty())) {
            return Optional.empty();
        }
        RecipeItem result = null;
        if (!info.isRepair()) {
            Optional<RecipeItem> made = resolve(info, info.result(), "result", problems);
            if (made.isEmpty()) {
                return Optional.empty();
            }
            result = made.get();
        }
        return Optional.of(new RecipeStations.Anvil(info, base.get(), addition.orElse(null), result));
    }

    /** @return false when brewing is not available here, so the caller can say so once */
    private boolean brew(RecipeInfo info, List<String> problems) {
        if (brewer == null) {
            brewer = PaperBrewing.find();
        }
        if (brewer.isEmpty()) {
            return false;
        }
        Optional<RecipeItem> base = resolve(info, info.base().orElse(""), "base", problems);
        Optional<RecipeItem> ingredient = resolve(info, info.ingredients().isEmpty() ? ""
                : info.ingredients().get(0), "ingredient", problems);
        Optional<RecipeItem> result = resolve(info, info.result(), "result", problems);
        if (base.isEmpty() || ingredient.isEmpty() || result.isEmpty()) {
            return true;
        }
        NamespacedKey key = keyOf(info.id());
        try {
            brewer.get().add(key, result.get().stack(info.amount()), base.get(), ingredient.get());
            brewing.add(key);
        } catch (ReflectiveOperationException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            problems.add(Messages.get("console.recipes.server-refused-the-brewing-recipe",
                    "id", info.id(), "error", cause.getMessage()));
        }
        return true;
    }
}
