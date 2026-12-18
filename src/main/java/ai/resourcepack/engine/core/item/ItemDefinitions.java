package ai.resourcepack.engine.core.item;

import ai.resourcepack.engine.api.AnimationSettings;
import ai.resourcepack.engine.api.ContentDefinition;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentKind;
import ai.resourcepack.engine.api.DefinitionNode;
import ai.resourcepack.engine.api.Diagnostic;
import ai.resourcepack.engine.api.ItemInfo;
import ai.resourcepack.engine.api.ItemStats;
import ai.resourcepack.engine.api.LoadReport;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Reads item definitions out of a load report.
 *
 * <p>Separate from the loader on purpose: the loader knows what an id is and
 * deliberately does not know what an item is, so this is where the item's own
 * fields get their meaning. Adding a field to an item touches this class and
 * nothing else.
 *
 * <p>Free of Bukkit apart from {@link org.bukkit.Material}, whose enum
 * constants resolve without a server — its registry-backed methods do not, and
 * {@link #checkGivable} is where the one question that needs a server lives.
 * Validating a material name at load rather than at give time is the difference
 * between a console line naming the file and a player being told nothing
 * happened.
 */
public final class ItemDefinitions {

    /** The default texture for {@code mypack:ruby} is {@code item/ruby}. */
    static String defaultTexture(ContentId id) {
        return "item/" + id.path();
    }

    private ItemDefinitions() {
    }

    /** Everything of kind ITEM in {@code loaded}, parsed, in id order. */
    public static Result parse(LoadReport loaded) {
        Map<ContentId, ItemInfo> items = new LinkedHashMap<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        if (loaded == null) {
            return new Result(Map.of(), List.of());
        }
        for (ContentDefinition definition : loaded.definitions(ContentKind.ITEM)) {
            parseOne(definition, diagnostics).ifPresent(item -> items.put(item.id(), item));
        }
        return new Result(Map.copyOf(items), List.copyOf(diagnostics));
    }

    private static Optional<ItemInfo> parseOne(ContentDefinition definition, List<Diagnostic> diagnostics) {
        DefinitionNode body = definition.body();
        String origin = definition.origin();
        String where = definition.id().path();

        Optional<String> material = body.string("material");
        if (material.isEmpty()) {
            diagnostics.add(Diagnostic.error(origin, where,
                    "No material. An item is a vanilla item wearing a different model, "
                            + "so it needs one to be built on - try material: PAPER."));
            return Optional.empty();
        }
        String name = material.get().trim().toUpperCase(Locale.ROOT);
        if (!isMaterial(name)) {
            diagnostics.add(Diagnostic.error(origin, where,
                    "There is no vanilla item called " + material.get() + "."));
            return Optional.empty();
        }

        // A copied model is validated for SHAPE here and for existence later,
        // because the id it names may belong to a pack that has not loaded yet.
        ContentId copiedFrom = null;
        Optional<String> declared = body.string("copy-model");
        if (declared.isPresent()) {
            Optional<ContentId> parsed = ContentId.parse(declared.get());
            if (parsed.isEmpty()) {
                diagnostics.add(Diagnostic.error(origin, where,
                        "copy-model: " + declared.get() + " is not a namespace:id."));
                return Optional.empty();
            }
            copiedFrom = parsed.get();
        }

        int maxStack = body.integer("stack").orElse(0);
        if (maxStack < 0 || maxStack > 99) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    "stack: " + maxStack + " is outside 1-99 and was ignored."));
            maxStack = 0;
        }

        java.util.Map<ai.resourcepack.engine.api.ItemAction.Trigger,
                java.util.List<ai.resourcepack.engine.api.ItemAction>> actions =
                ItemActions.parse(body, definition.id(), origin, diagnostics);
        ItemActions.validate(actions, definition.id(), origin, diagnostics);
        ItemActions.checkStanding(actions, body.node("place").isPresent(), definition.id(), origin, diagnostics);

        return Optional.of(ItemInfo.of(
                definition.id(),
                name,
                body.string("name").orElse(null),
                body.strings("lore"),
                body.string("texture").orElse(defaultTexture(definition.id())),
                model(body),
                copiedFrom,
                body.string("permission").orElse(null),
                armorSlot(body, origin, where, diagnostics),
                maxStack,
                body.bool("glow").orElse(Boolean.FALSE),
                body.bool("unbreakable").orElse(Boolean.FALSE))
                .withActions(actions)
                .withAnimations(animations(body, definition.id(), origin, diagnostics))
                .withStats(stats(body, definition.id(), origin, diagnostics))
                .withFlags(body.bool("hat").orElse(Boolean.FALSE),
                        body.bool("keep-on-death").orElse(Boolean.FALSE))
                .withHitboxes(hitboxes(body, definition.id(), origin, diagnostics))
                .withLiquid(liquid(body, origin, where, diagnostics))
                .withArmorTexture(armorTexture(body, origin, where, diagnostics))
                .withArmor3d(armor3d(body, origin, where, diagnostics))
                .withVanillaRecipes(body.bool("vanilla-recipes").orElse(Boolean.FALSE))
                .withParts(parts(body, definition.id(), origin, diagnostics))
                .withTooltip(tooltip(body, origin, where, diagnostics))
                .withTooltipValues(tooltipValues(body, origin, where, diagnostics)));
    }

    /**
     * {@code tooltip-values:}, what this item says in its tooltip's
     * placeholders: a map of name to value, where a Tooltip's words hold
     * {@code {name}}.
     *
     * <pre>
     * legend_blade:
     *   material: DIAMOND_SWORD
     *   tooltip: legendary
     *   tooltip-values: { damage: 12, tier: Epic }
     * </pre>
     *
     * Checked for shape only: which placeholders the Tooltip has is known when
     * a stack is made, and a value for one it lacks does nothing.
     */
    static Map<String, String> tooltipValues(DefinitionNode body, String origin, String where,
                                             List<Diagnostic> diagnostics) {
        if (!body.has("tooltip-values")) {
            return Map.of();
        }
        DefinitionNode declared = body.node("tooltip-values").orElse(null);
        if (declared == null) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    "tooltip-values: is a map of placeholder to value, like tooltip-values: { damage: 12 }. It was ignored."));
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (String name : declared.keys()) {
            Optional<String> value = declared.string(name);
            if (!TooltipFill.isName(name) || value.isEmpty()) {
                diagnostics.add(Diagnostic.warning(origin, where, "tooltip-values." + name
                        + " was ignored: a name is letters, digits and underscores, and its value one line of text."));
                continue;
            }
            out.put(name, value.get());
        }
        return out;
    }

    /**
     * {@code tooltip:}, a designed tooltip from a Studio pack the server holds:
     * its id ({@code legendary}) or that with the namespace pushed content lands
     * in ({@code studio:legendary}). Checked for SHAPE only; whether a pack
     * carries it is answered when a stack is made, because pushed and published
     * packs come and go while the server runs.
     */
    static ContentId tooltip(DefinitionNode body, String origin, String where,
                             List<Diagnostic> diagnostics) {
        if (!body.has("tooltip")) {
            return null;
        }
        Optional<String> declared = body.string("tooltip").map(String::trim).filter(value -> !value.isEmpty());
        if (declared.isEmpty()) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    "tooltip: is the id of a Tooltip in a Studio pack, like tooltip: legendary. It was ignored."));
            return null;
        }
        String written = declared.get().toLowerCase(Locale.ROOT);
        Optional<ContentId> id = ContentId.parse(written.contains(":") ? written : TOOLTIP_NAMESPACE + ":" + written);
        if (id.isEmpty()) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    "tooltip: " + declared.get() + " is not a Tooltip id. It was ignored."));
            return null;
        }
        if (!id.get().namespace().equals(TOOLTIP_NAMESPACE)) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    "tooltip: " + declared.get() + " names a namespace of its own, but Tooltips come from Studio "
                            + "packs: write tooltip: " + id.get().path() + " (or studio:" + id.get().path()
                            + "). It was ignored."));
            return null;
        }
        return id.get();
    }

    /** Where Studio content is named, pushed or published alike. */
    private static final String TOOLTIP_NAMESPACE = "studio";

    /** Most slots an item may have, since each one is a layer drawn on every stack of it. */
    private static final int MAX_PARTS = 16;

    /**
     * {@code parts:}, the slots an item is built from, in drawing order:
     *
     * <pre>
     * pickaxe:
     *   material: iron_pickaxe
     *   parts:
     *     handle: [oak_handle, birch_handle]
     *     head: [iron_pickaxe_head, gold_pickaxe_head]
     * </pre>
     *
     * Each option is an item, by id; a bare name is in the item's own
     * namespace. Whether each one exists is checked when the pack is built,
     * because it may belong to a pack that has not loaded yet.
     */
    static Map<String, List<ContentId>> parts(DefinitionNode body, ContentId id,
                                              String origin, List<Diagnostic> diagnostics) {
        DefinitionNode declared = body.node("parts").orElse(null);
        if (declared == null) {
            if (body.has("parts")) {
                diagnostics.add(Diagnostic.warning(origin, id.path(),
                        "parts: is a map of slot names to the items that can fill them, like "
                                + "parts: {handle: [oak_handle], head: [iron_head]}. It was ignored."));
            }
            return Map.of();
        }
        Map<String, List<ContentId>> out = new LinkedHashMap<>();
        for (String slot : declared.keys()) {
            if (out.size() == MAX_PARTS) {
                diagnostics.add(Diagnostic.warning(origin, id.path(),
                        "parts: has more than " + MAX_PARTS + " slots; the rest were ignored."));
                break;
            }
            if (!slot.matches("[a-z0-9_.-]+")) {
                diagnostics.add(Diagnostic.warning(origin, id.path(), "parts." + slot
                        + ": a slot name is lower case letters, digits, _ . and -. It was ignored."));
                continue;
            }
            List<ContentId> options = new ArrayList<>();
            for (String written : declared.strings(slot)) {
                String text = written.trim().toLowerCase(Locale.ROOT);
                Optional<ContentId> option = ContentId.parse(text.contains(":") ? text : id.namespace() + ":" + text);
                if (option.isEmpty()) {
                    diagnostics.add(Diagnostic.warning(origin, id.path(),
                            "parts." + slot + ": " + written + " is not an item id. It was left out."));
                } else if (!options.contains(option.get())) {
                    options.add(option.get());
                }
            }
            if (options.isEmpty()) {
                diagnostics.add(Diagnostic.warning(origin, id.path(),
                        "parts." + slot + " names no items, so it was ignored."));
                continue;
            }
            out.put(slot, List.copyOf(options));
        }
        return out;
    }

    /**
     * {@code model:}, a name, a resource location, or a whole model written
     * inline ({@code {parent: minecraft:block/cube_all, textures: {all: ...}}}),
     * which is carried as its JSON.
     */
    public static String model(DefinitionNode body) {
        return model(body, "model");
    }

    /**
     * A model field under another name ({@code first-person:}), read the way
     * {@code model:} is: a name, a resource location, or a model inline.
     */
    public static String model(DefinitionNode body, String key) {
        Object raw = body.raw(key);
        if (raw instanceof Map) {
            return new com.google.gson.GsonBuilder().disableHtmlEscaping().create().toJson(raw);
        }
        return body.string(key).orElse(null);
    }

    /**
     * {@code armor-texture:}, the equipment texture worn armour is drawn from
     * instead of the item's own id: {@code namespace:name}.
     */
    private static String armorTexture(DefinitionNode body, String origin, String where,
                                       List<Diagnostic> diagnostics) {
        Optional<String> declared = body.string("armor-texture");
        if (declared.isEmpty()) {
            return null;
        }
        String value = declared.get().trim();
        int colon = value.indexOf(':');
        if (colon <= 0 || colon == value.length() - 1 || value.indexOf(':', colon + 1) >= 0) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    "armor-texture: " + value + " is not a namespace:name. The item's own id is used."));
            return null;
        }
        return value;
    }

    /**
     * {@code liquid:}, which makes the item a bucket of one.
     *
     * <p>Checked for SHAPE only, like {@code copy-model} above and for the
     * same reason: the liquid it names may live in a pack that has not loaded
     * yet, so the only thing knowable here is whether it is an id at all.
     */
    private static ContentId liquid(DefinitionNode body, String origin, String where,
                                    List<Diagnostic> diagnostics) {
        Optional<String> declared = body.string("liquid");
        if (declared.isEmpty()) {
            return null;
        }
        Optional<ContentId> parsed = ContentId.parse(declared.get());
        if (parsed.isEmpty()) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    "liquid: " + declared.get() + " is not a namespace:id. "
                            + "The item is not a bucket."));
            return null;
        }
        return parsed.get();
    }

    /**
     * {@code place.hitboxes}, which says what a hit on each bone is worth.
     *
     * <pre>
     * place:
     *   hitboxes:
     *     head: 2.0
     *     wing: 0.5
     * </pre>
     *
     * <p>A rule the PACK states rather than one the engine invents, which is
     * the difference between a headshot being a property of a model and being
     * an opinion about somebody's game.
     */
    private static Map<String, Double> hitboxes(DefinitionNode body, ContentId id,
                                                String origin, List<Diagnostic> diagnostics) {
        DefinitionNode place = body.node("place").orElse(null);
        DefinitionNode declared = place == null ? null : place.node("hitboxes").orElse(null);
        if (declared == null) {
            return Map.of();
        }
        Map<String, Double> out = new LinkedHashMap<>();
        for (String bone : declared.keys()) {
            Optional<Double> multiplier = declared.decimal(bone);
            if (multiplier.isEmpty() || multiplier.get() < 0) {
                diagnostics.add(Diagnostic.warning(origin, id.path(),
                        "place.hitboxes." + bone + " is not a multiplier."));
                continue;
            }
            out.put(bone, multiplier.get());
        }
        return Map.copyOf(out);
    }

    /**
     * The vanilla numbers: {@code damage}, {@code durability},
     * {@code enchantments}, {@code food}.
     *
     * <pre>
     * sword:
     *   material: IRON_SWORD
     *   durability: 500
     *   enchantments: { sharpness: 3, unbreaking: 2 }
     *   attributes:
     *     - attack_damage: 9
     *     - attack_speed: -2.4
     *   food: { nutrition: 6, saturation: 7.2, always: false }
     * </pre>
     *
     * <p>Names are vanilla's, unprefixed, because that is what an author has
     * in front of them on the wiki. They are resolved against the server's own
     * registries at CREATE time rather than here \u2014 the registries need a
     * running server, and this parser is deliberately testable without one.
     * The consequence is honest: a misspelled enchantment is one line in the
     * console the first time the item is given, not at load.
     */
    private static ItemStats stats(DefinitionNode body, ContentId id,
                                   String origin, List<Diagnostic> diagnostics) {
        Map<String, Integer> enchantments = new LinkedHashMap<>();
        body.node("enchantments").ifPresent(node -> {
            for (String name : node.keys()) {
                Optional<Integer> level = node.integer(name);
                if (level.isEmpty()) {
                    diagnostics.add(Diagnostic.warning(origin, id.path(),
                            "enchantments." + name + " is not a level."));
                    continue;
                }
                enchantments.put(name, Math.max(1, level.get()));
            }
        });

        List<ItemStats.Modifier> modifiers = new ArrayList<>();
        for (DefinitionNode entry : body.nodes("attributes")) {
            for (String name : entry.keys()) {
                // Either "attack_damage: 9" or a block with an operation and
                // a slot on it. The short form is what almost everybody wants
                // and the long one is there when they do not.
                Optional<DefinitionNode> detailed = entry.node(name);
                if (detailed.isPresent()) {
                    Optional<Double> amount = detailed.get().decimal("amount");
                    if (amount.isEmpty()) {
                        diagnostics.add(Diagnostic.warning(origin, id.path(),
                                "attributes." + name + " has no amount."));
                        continue;
                    }
                    modifiers.add(ItemStats.Modifier.of(name, amount.get(),
                            detailed.get().string("operation").orElse(null),
                            detailed.get().string("slot").orElse(null)));
                    continue;
                }
                Optional<Double> amount = entry.decimal(name);
                if (amount.isEmpty()) {
                    diagnostics.add(Diagnostic.warning(origin, id.path(),
                            "attributes." + name + " is not a number."));
                    continue;
                }
                modifiers.add(ItemStats.Modifier.of(name, amount.get(), null, null));
            }
        }

        Integer maxDamage = body.integer("durability").filter(value -> value > 0).orElse(null);
        ItemStats.Food food = body.node("food")
                .map(node -> ItemStats.Food.of(
                        node.integer("nutrition").orElse(0),
                        node.decimal("saturation").orElse(0d).floatValue(),
                        node.bool("always").orElse(Boolean.FALSE)))
                .orElse(null);

        // Bukkit's names, as every plugin and wiki writes them. Uppercased
        // here so hide_enchants and HIDE_ENCHANTS are one flag; whether this
        // server has it is answered when the item is made.
        List<String> flags = new ArrayList<>();
        for (String flag : body.strings("flags")) {
            String name = flag.trim().toUpperCase(java.util.Locale.ROOT).replace('-', '_');
            if (!name.isEmpty() && !flags.contains(name)) {
                flags.add(name);
            }
        }

        return enchantments.isEmpty() && modifiers.isEmpty() && maxDamage == null && food == null
                && flags.isEmpty()
                ? ItemStats.none()
                : ItemStats.of(enchantments, modifiers, maxDamage, food, flags);
    }

    /**
     * {@code place.animations}, which says how a model's animations play.
     *
     * <pre>
     * chair:
     *   place:
     *     animations:
     *       spin: { mode: loop, speed: 0.5, priority: 10, blend: 0.25 }
     * </pre>
     *
     * <p>Under {@code place:} because these are settings about the thing you
     * put down. A name nobody recognises is left alone rather than refused:
     * the animation names live in a {@code .bbmodel} this parser has never
     * opened, so it is in no position to say one is wrong.
     */
    private static Map<String, AnimationSettings> animations(DefinitionNode body, ContentId id,
                                                             String origin, List<Diagnostic> diagnostics) {
        DefinitionNode place = body.node("place").orElse(null);
        DefinitionNode declared = place == null ? null : place.node("animations").orElse(null);
        if (declared == null) {
            return Map.of();
        }
        Map<String, AnimationSettings> out = new LinkedHashMap<>();
        for (String name : declared.keys()) {
            DefinitionNode settings = declared.node(name).orElse(null);
            if (settings == null) {
                diagnostics.add(Diagnostic.error(origin, id.path(),
                        "place.animations." + name + " should be a block of settings, "
                                + "like { mode: hold, blend: 0.25 }."));
                continue;
            }
            AnimationSettings.Mode mode = null;
            Optional<String> writtenMode = settings.string("mode");
            if (writtenMode.isPresent()) {
                mode = AnimationSettings.Mode.parse(writtenMode.get()).orElse(null);
                if (mode == null) {
                    diagnostics.add(Diagnostic.warning(origin, id.path(),
                            "place.animations." + name + ".mode: " + writtenMode.get()
                                    + " is not loop, hold or once. The model's own was kept."));
                }
            }
            out.put(name, AnimationSettings.of(
                    mode,
                    settings.decimal("speed").orElse(0d),
                    settings.integer("priority").orElse(0),
                    settings.decimal("blend").orElse(0d),
                    settings.integer("layer").orElse(0),
                    settings.decimal("weight").orElse(0d),
                    settings.strings("bones")));
        }
        return Map.copyOf(out);
    }

    /**
     * {@code armor3d:}, the 3D armour set this item wears a piece of. Which
     * piece is the item's {@code armor:}, so without one the line does nothing
     * and is said. The set itself is looked up when the item is made, because
     * it may be another pack's, or pushed from Studio.
     */
    private static String armor3d(DefinitionNode body, String origin, String where,
                                  List<Diagnostic> diagnostics) {
        Optional<String> declared = body.string("armor3d").map(String::trim).filter(value -> !value.isEmpty());
        if (declared.isEmpty()) {
            return null;
        }
        if (body.string("armor").isEmpty()) {
            diagnostics.add(Diagnostic.warning(origin, where, "armor3d: " + declared.get()
                    + " needs armor: head, chest, legs or feet as well, to say which piece of the set this is."));
            return null;
        }
        return declared.get();
    }

    /** The body slots a piece of armour can be worn in. */
    private static final List<String> ARMOR_SLOTS = List.of("head", "chest", "legs", "feet");

    /**
     * Which slot this is worn in, or null for an item that is not armour.
     *
     * <p>Refused rather than guessed when it is not one of the four: a slot
     * the game does not have produces an item that cannot be worn at all, and
     * finding that out at load beats finding it out while wearing nothing.
     */
    private static String armorSlot(DefinitionNode body, String origin, String where,
                                    List<Diagnostic> diagnostics) {
        Optional<String> declared = body.string("armor");
        if (declared.isEmpty()) {
            return null;
        }
        String slot = declared.get().trim().toLowerCase(Locale.ROOT);
        if (!ARMOR_SLOTS.contains(slot)) {
            diagnostics.add(Diagnostic.error(origin, where,
                    "armor: " + declared.get() + " is not a body slot. One of: "
                            + String.join(", ", ARMOR_SLOTS) + "."));
            return null;
        }
        return slot;
    }

    /**
     * Whether {@code name} names a {@link org.bukkit.Material} at all.
     *
     * <p>Only the enum constant, deliberately. {@code Material.isItem()} would
     * be the better question — a material that is only ever a block cannot be
     * given to anybody — but it resolves through Bukkit's registry and throws
     * without a running server, which would make the whole of this class
     * untestable. So the shape is checked here and the givable check is
     * {@link #checkGivable}, run by the plugin where a server exists.
     */
    private static boolean isMaterial(String name) {
        try {
            org.bukkit.Material.valueOf(name);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Warns about items built on a material nobody can hold.
     *
     * <p><strong>Needs a running server</strong> and is therefore not unit
     * tested: {@code Material.isItem()} reaches Bukkit's registry. Kept apart
     * from {@link #parse} for exactly that reason — everything testable is in
     * there, and this is the one question that cannot be.
     *
     * <p>A warning rather than an error. The definition is still registered and
     * the pack still builds; it is the give that will do nothing, and saying so
     * at load time is the whole point.
     */
    public static List<Diagnostic> checkGivable(Result parsed) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        for (ItemInfo item : parsed.items().values()) {
            try {
                if (!org.bukkit.Material.valueOf(item.material()).isItem()) {
                    diagnostics.add(Diagnostic.warning(item.id().namespace() + "/items", item.id().path(),
                            item.material() + " is a block that never exists as an item, "
                                    + "so this can be placed in a world but never given to anybody."));
                }
            } catch (IllegalArgumentException | NoClassDefFoundError | ExceptionInInitializerError e) {
                // No server, or a material that went away. Either way this
                // check is the wrong place to complain about it.
                return List.of();
            }
        }
        return List.copyOf(diagnostics);
    }

    /** The items, and what was wrong with the ones that are missing. */
    public static final class Result {

        private final Map<ContentId, ItemInfo> items;
        private final List<Diagnostic> diagnostics;

        Result(Map<ContentId, ItemInfo> items, List<Diagnostic> diagnostics) {
            this.items = items;
            this.diagnostics = diagnostics;
        }

        /** Every item that parsed, keyed by id. */
        public Map<ContentId, ItemInfo> items() {
            return items;
        }

        /** What went wrong. */
        public List<Diagnostic> diagnostics() {
            return diagnostics;
        }
    }
}
