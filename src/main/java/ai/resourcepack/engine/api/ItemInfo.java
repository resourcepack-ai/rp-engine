package ai.resourcepack.engine.api;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What a content pack said an item is.
 *
 * <p>A value type, free of Bukkit, so the whole of parsing and asset emission
 * is testable without a server. Turning one of these into an {@code ItemStack}
 * is the only part that needs one.
 */
public final class ItemInfo {

    private final ContentId id;
    private final String material;
    private final String name;
    private final List<String> lore;
    private final String texture;
    private final String modelFile;
    private final ContentId copiedFrom;
    private final String permission;
    private final String armor;
    private final int maxStack;
    private final boolean glow;
    private final boolean unbreakable;
    private final Map<ItemAction.Trigger, List<ItemAction>> actions;
    private final Map<String, AnimationSettings> animations;
    private final ItemStats stats;
    private final boolean hat;
    private final boolean keepOnDeath;
    private final Map<String, Double> hitboxes;
    private final ContentId liquid;
    private final String armorTexture;
    private final boolean vanillaRecipes;
    private final String armor3d;
    private final Map<String, List<ContentId>> parts;
    private final ContentId tooltip;
    private final Map<String, String> tooltipValues;
    private final String tooltipStyle;

    private ItemInfo(ContentId id, String material, String name, List<String> lore,
                     String texture, String modelFile, ContentId copiedFrom, String permission, String armor,
                     int maxStack, boolean glow, boolean unbreakable,
                     Map<ItemAction.Trigger, List<ItemAction>> actions,
                     Map<String, AnimationSettings> animations, ItemStats stats,
                     boolean hat, boolean keepOnDeath, Map<String, Double> hitboxes,
                     ContentId liquid, String armorTexture, boolean vanillaRecipes, String armor3d,
                     Map<String, List<ContentId>> parts, ContentId tooltip, Map<String, String> tooltipValues,
                     String tooltipStyle) {
        this.tooltipStyle = tooltipStyle == null ? "" : tooltipStyle;
        this.tooltipValues = tooltipValues == null ? Map.of() : tooltipValues;
        this.id = id;
        this.material = material;
        this.name = name;
        this.lore = lore;
        this.texture = texture;
        this.modelFile = modelFile;
        this.copiedFrom = copiedFrom;
        this.permission = permission;
        this.armor = armor;
        this.maxStack = maxStack;
        this.glow = glow;
        this.unbreakable = unbreakable;
        this.actions = actions;
        this.animations = animations;
        this.stats = stats;
        this.hat = hat;
        this.keepOnDeath = keepOnDeath;
        this.hitboxes = hitboxes;
        this.liquid = liquid;
        this.armorTexture = armorTexture;
        this.vanillaRecipes = vanillaRecipes;
        this.armor3d = armor3d;
        this.parts = parts;
        this.tooltip = tooltip;
    }

    /** Engine internal; built by the item loader from a definition body. */
    public static ItemInfo of(ContentId id, String material, String name, List<String> lore,
                              String texture, String modelFile, ContentId copiedFrom, String permission, String armor,
                              int maxStack, boolean glow, boolean unbreakable) {
        return new ItemInfo(
                Objects.requireNonNull(id, "id"),
                Objects.requireNonNull(material, "material"),
                name == null ? "" : name,
                lore == null ? List.of() : List.copyOf(lore),
                texture == null ? "" : texture,
                modelFile == null ? "" : modelFile,
                copiedFrom,
                permission == null ? "" : permission,
                armor == null ? "" : armor,
                maxStack,
                glow,
                unbreakable,
                Map.of(),
                Map.of(),
                ItemStats.none(),
                false,
                false,
                Map.of(),
                null,
                "",
                false,
                "",
                Map.of(),
                null,
                Map.of(),
                "");
    }

    /**
     * The same item, with what it does when it is used.
     *
     * <p>A copy rather than a thirteenth argument to {@link #of}: that
     * factory is the supported surface, its shape is already at the limit of
     * what anybody can read, and adding to it would break every caller for a
     * field almost no item has.
     */
    public ItemInfo withActions(Map<ItemAction.Trigger, List<ItemAction>> actions) {
        return new ItemInfo(id, material, name, lore, texture, modelFile, copiedFrom, permission,
                armor, maxStack, glow, unbreakable,
                actions == null || actions.isEmpty() ? Map.of() : Map.copyOf(actions),
                animations, stats, hat, keepOnDeath, hitboxes, liquid, armorTexture, vanillaRecipes, armor3d, parts, tooltip, tooltipValues, tooltipStyle);
    }

    /**
     * The same item, with how its model's animations should play.
     *
     * <p>Written under {@code place:}, because they are settings about the
     * thing you put down. Kept here rather than on {@link ModelInfo} because
     * this is what the pack builder has in hand when it works out the rig, and
     * a rig with its settings already in it needs nothing to reconcile them
     * afterwards.
     */
    public ItemInfo withAnimations(Map<String, AnimationSettings> animations) {
        return new ItemInfo(id, material, name, lore, texture, modelFile, copiedFrom, permission,
                armor, maxStack, glow, unbreakable, actions,
                animations == null || animations.isEmpty() ? Map.of() : Map.copyOf(animations), stats,
                hat, keepOnDeath, hitboxes, liquid, armorTexture, vanillaRecipes, armor3d, parts, tooltip, tooltipValues, tooltipStyle);
    }

    /** The same item, with the vanilla numbers it carries. */
    public ItemInfo withStats(ItemStats stats) {
        return new ItemInfo(id, material, name, lore, texture, modelFile, copiedFrom, permission,
                armor, maxStack, glow, unbreakable, actions, animations,
                stats == null ? ItemStats.none() : stats, hat, keepOnDeath, hitboxes, liquid, armorTexture, vanillaRecipes, armor3d, parts, tooltip, tooltipValues, tooltipStyle);
    }

    /** The same item, with the two small behaviours the engine does provide. */
    public ItemInfo withFlags(boolean hat, boolean keepOnDeath) {
        return new ItemInfo(id, material, name, lore, texture, modelFile, copiedFrom, permission,
                armor, maxStack, glow, unbreakable, actions, animations, stats, hat, keepOnDeath,
                hitboxes, liquid, armorTexture, vanillaRecipes, armor3d, parts, tooltip, tooltipValues, tooltipStyle);
    }

    /** The same item, with what a hit on each of its bones is worth. */
    public ItemInfo withHitboxes(Map<String, Double> hitboxes) {
        return new ItemInfo(id, material, name, lore, texture, modelFile, copiedFrom, permission,
                armor, maxStack, glow, unbreakable, actions, animations, stats, hat, keepOnDeath,
                hitboxes == null || hitboxes.isEmpty() ? Map.of() : Map.copyOf(hitboxes),
                liquid, armorTexture, vanillaRecipes, armor3d, parts, tooltip, tooltipValues, tooltipStyle);
    }

    /**
     * The same item, made a bucket of a liquid.
     *
     * <p>A copy for the same reason as the rest: {@link #of} is the supported
     * surface and almost no item is a bucket.
     */
    public ItemInfo withLiquid(ContentId liquid) {
        return new ItemInfo(id, material, name, lore, texture, modelFile, copiedFrom, permission,
                armor, maxStack, glow, unbreakable, actions, animations, stats, hat, keepOnDeath,
                hitboxes, liquid, armorTexture, vanillaRecipes, armor3d, parts, tooltip, tooltipValues, tooltipStyle);
    }

    /**
     * The same item, drawing its worn armour from another texture.
     *
     * <p>{@code namespace:name}, which the game reads as
     * {@code assets/<namespace>/textures/entity/equipment/<layer>/<name>.png}
     * - what a CraftEngine equipment names. Empty, the usual case, is the
     * item's own id.
     */
    public ItemInfo withArmorTexture(String armorTexture) {
        return new ItemInfo(id, material, name, lore, texture, modelFile, copiedFrom, permission,
                armor, maxStack, glow, unbreakable, actions, animations, stats, hat, keepOnDeath,
                hitboxes, liquid, armorTexture == null ? "" : armorTexture, vanillaRecipes, armor3d, parts, tooltip, tooltipValues, tooltipStyle);
    }

    /**
     * The equipment texture worn armour is drawn from, as {@code namespace:name},
     * or empty for the item's own id.
     */
    public Optional<String> armorTexture() {
        return armorTexture.isEmpty() ? Optional.empty() : Optional.of(armorTexture);
    }

    /**
     * The liquid this item places, or empty for the ordinary case.
     *
     * <p>Right-clicking a block with it puts one source block of that liquid
     * down and makes the place count as that liquid, so the pool that carries
     * the rules is built by the person building the pond rather than marked
     * out afterwards. The two ways of making a pool are the same pool: a
     * bucket next to an existing one grows it rather than adding a second.
     */
    public Optional<ContentId> liquid() {
        return Optional.ofNullable(liquid);
    }

    /** Bone name to damage multiplier. Empty for almost every piece. */
    public Map<String, Double> hitboxes() {
        return hitboxes;
    }

    /**
     * Whether right-clicking puts it on your head.
     *
     * <p>Separate from {@link #armor()}: armour is a slot the game already
     * knows about, and this is any item at all worn in the helmet slot \u2014 a
     * pumpkin, a block, a fish. Vanilla lets you do it by dragging, and this
     * is the click that saves the drag.
     */
    public boolean hat() {
        return hat;
    }

    /** Whether it survives its owner dying. */
    public boolean keepOnDeath() {
        return keepOnDeath;
    }

    /**
     * Its damage, durability, enchantments and food value.
     *
     * <p>{@link ItemStats#none()} for nearly every item, which is the point:
     * an item here is a vanilla item wearing a different model, and most of
     * them want the vanilla numbers underneath.
     */
    public ItemStats stats() {
        return stats;
    }

    /** How this piece's animations play, by animation name. Usually empty. */
    public Map<String, AnimationSettings> animations() {
        return animations;
    }

    /** What this item does, by trigger. Empty for almost every item. */
    public Map<ItemAction.Trigger, List<ItemAction>> actions() {
        return actions;
    }

    /** What it does on one trigger, in order. Empty if it does nothing. */
    public List<ItemAction> actions(ItemAction.Trigger trigger) {
        return actions.getOrDefault(trigger, List.of());
    }

    /** The item's id. */
    public ContentId id() {
        return id;
    }

    /** The vanilla material it is built on, as written in the file. */
    public String material() {
        return material;
    }

    /** Its display name, or empty for the material's own. */
    public Optional<String> name() {
        return name.isEmpty() ? Optional.empty() : Optional.of(name);
    }

    /** Its lore lines, possibly empty. */
    public List<String> lore() {
        return lore;
    }

    /**
     * The texture path within the pack's own namespace, without the extension
     * — {@code item/ruby} for {@code assets/textures/item/ruby.png}.
     */
    public String texture() {
        return texture;
    }

    /**
     * The model file this item is shaped by, under the pack's
     * {@code assets/models/}, without the extension.
     *
     * <p>Empty means a flat sprite: the texture extruded by
     * {@code minecraft:item/generated}, which is what a vanilla item is. A 3D
     * item names a Blockbench export here instead.
     */
    public Optional<String> model() {
        return modelFile.isEmpty() ? Optional.empty() : Optional.of(modelFile);
    }

    /**
     * Another content id whose model this item copies, if it said so.
     *
     * <p>Present means no model or texture is emitted for this item: it points
     * at somebody else's. That is how a pack ships five items that look the
     * same without five copies of one PNG.
     */
    public Optional<ContentId> copiedFrom() {
        return Optional.ofNullable(copiedFrom);
    }

    /**
     * The id whose asset path this item renders through — its own unless it
     * borrows one. This is what goes into the {@code item_model} component.
     */
    public ContentId modelId() {
        return copiedFrom == null ? id : copiedFrom;
    }

    /**
     * A permission node somebody needs to use this item, if the pack set one.
     *
     * <p>Checked when the item is USED, not when it is given or held. A
     * permission that stopped somebody holding an item would mean taking it out
     * of their inventory, which is a thing to do to somebody's stuff and not a
     * decision an engine makes.
     */
    public Optional<String> permission() {
        return permission.isEmpty() ? Optional.empty() : Optional.of(permission);
    }

    /**
     * Which body slot this is worn in, if it is armour.
     *
     * <p>{@code head}, {@code chest}, {@code legs} or {@code feet}. Empty for
     * everything that is not worn.
     *
     * <p>Armour here is the vanilla 1.21.4 path rather than the old dyed-
     * leather or trim tricks: the item declares an {@code equippable}
     * component naming an equipment asset, and the pack ships the layers that
     * asset points at. That means real armour with its own art, on any base
     * item, without spending the leather colour space.
     */
    public Optional<String> armor() {
        return armor.isEmpty() ? Optional.empty() : Optional.of(armor);
    }

    /** Its maximum stack size, or empty for the material's own. */
    public Optional<Integer> maxStack() {
        return maxStack > 0 ? Optional.of(maxStack) : Optional.empty();
    }

    /** Whether it has an enchantment glint. */
    public boolean glow() {
        return glow;
    }

    /**
     * The same item, wearing a piece of a 3D armour set as well: {@code armor3d:}
     * in its definition, naming the set ({@code namespace:id}, or an id in the
     * item's own namespace). Which piece is the item's {@code armor:} slot.
     * The item keeps everything else it is, its attributes and durability
     * included, which is what a set's own pieces cannot have.
     */
    public ItemInfo withArmor3d(String armor3d) {
        return new ItemInfo(id, material, name, lore, texture, modelFile, copiedFrom, permission,
                armor, maxStack, glow, unbreakable, actions, animations, stats, hat, keepOnDeath,
                hitboxes, liquid, armorTexture, vanillaRecipes, armor3d == null ? "" : armor3d, parts, tooltip, tooltipValues, tooltipStyle);
    }

    /**
     * The same item, built out of parts: {@code parts:} in its definition.
     * Each slot, in drawing order, names the items that can fill it.
     */
    public ItemInfo withParts(Map<String, List<ContentId>> parts) {
        Map<String, List<ContentId>> copy = new java.util.LinkedHashMap<>();
        if (parts != null) {
            parts.forEach((slot, options) -> {
                if (slot != null && options != null && !options.isEmpty()) copy.put(slot, List.copyOf(options));
            });
        }
        return new ItemInfo(id, material, name, lore, texture, modelFile, copiedFrom, permission,
                armor, maxStack, glow, unbreakable, actions, animations, stats, hat, keepOnDeath,
                hitboxes, liquid, armorTexture, vanillaRecipes, armor3d,
                copy.isEmpty() ? Map.of() : java.util.Collections.unmodifiableMap(copy), tooltip, tooltipValues, tooltipStyle);
    }

    /**
     * The slots this item is built from, in the order they are drawn, each with
     * the items that can fill it (the first is what a fresh one has). Empty for
     * an ordinary item.
     *
     * <p>A stack of it is drawn as the models of the parts it holds, layered
     * together by the client, so a tool of three slots with four options each
     * is twelve small models rather than sixty-four whole ones. Which parts a
     * stack holds is {@link Items#partsOf}; {@link Items#withParts} changes them.
     */
    public Map<String, List<ContentId>> parts() {
        return parts;
    }

    /**
     * The same item, wearing a designed tooltip from a Studio pack:
     * {@code tooltip:} in its definition, as {@code studio:<id>}. Every stack
     * of it then shows that picture in place of its own name and lore, on
     * Minecraft 1.21.5 and newer.
     */
    public ItemInfo withTooltip(ContentId tooltip) {
        return new ItemInfo(id, material, name, lore, texture, modelFile, copiedFrom, permission,
                armor, maxStack, glow, unbreakable, actions, animations, stats, hat, keepOnDeath,
                hitboxes, liquid, armorTexture, vanillaRecipes, armor3d, parts, tooltip, tooltipValues, tooltipStyle);
    }

    /** The Studio tooltip this item wears, as {@code studio:<id>}, or empty. */
    public Optional<ContentId> tooltip() {
        return Optional.ofNullable(tooltip);
    }

    /**
     * The same item, with its own values for its tooltip's placeholders:
     * {@code tooltip-values:} in its definition. A Tooltip whose words hold
     * {@code {damage}} shows this item's {@code damage} on every stack of it,
     * until a stack is given a value of its own
     * ({@code Items.withTooltipValues}).
     */
    public ItemInfo withTooltipValues(Map<String, String> values) {
        Map<String, String> tooltipValues = values == null || values.isEmpty() ? Map.of()
                : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(values));
        return new ItemInfo(id, material, name, lore, texture, modelFile, copiedFrom, permission,
                armor, maxStack, glow, unbreakable, actions, animations, stats, hat, keepOnDeath,
                hitboxes, liquid, armorTexture, vanillaRecipes, armor3d, parts, tooltip, tooltipValues, tooltipStyle);
    }

    /**
     * The same item, drawn with a tooltip box of its own: {@code tooltip-style:}
     * in its definition, as the {@code namespace:name} of the box. The game draws
     * {@code tooltip/<name>_background} and {@code tooltip/<name>_frame} from that
     * namespace around the item's ordinary name and lore, on Minecraft 1.21.2 and
     * newer. A Studio {@link #tooltip()} replaces the box with its own picture,
     * so an item wearing one ignores this.
     */
    public ItemInfo withTooltipStyle(String tooltipStyle) {
        return new ItemInfo(id, material, name, lore, texture, modelFile, copiedFrom, permission,
                armor, maxStack, glow, unbreakable, actions, animations, stats, hat, keepOnDeath,
                hitboxes, liquid, armorTexture, vanillaRecipes, armor3d, parts, tooltip, tooltipValues, tooltipStyle);
    }

    /** The tooltip box this item is drawn with, as {@code namespace:name}, or empty for the game's own. */
    public Optional<String> tooltipStyle() {
        return tooltipStyle.isEmpty() ? Optional.empty() : Optional.of(tooltipStyle);
    }

    /** This item's values for its tooltip's placeholders, by name; empty when it sets none. */
    public Map<String, String> tooltipValues() {
        return tooltipValues;
    }

    /** The 3D armour set this item wears a piece of, as it was written, or empty. */
    public Optional<String> armor3d() {
        return armor3d.isEmpty() ? Optional.empty() : Optional.of(armor3d);
    }

    /**
     * The same item, allowed into vanilla's own recipes as the material it is
     * made of.
     *
     * <p>Off for every item unless its definition says otherwise: a custom
     * tomato carried on paper is still paper to the server, and without this
     * three of them and some leather make a book. The engine's own recipes
     * name items exactly and are not affected either way.
     */
    public ItemInfo withVanillaRecipes(boolean vanillaRecipes) {
        return new ItemInfo(id, material, name, lore, texture, modelFile, copiedFrom, permission,
                armor, maxStack, glow, unbreakable, actions, animations, stats, hat, keepOnDeath,
                hitboxes, liquid, armorTexture, vanillaRecipes, armor3d, parts, tooltip, tooltipValues, tooltipStyle);
    }

    /**
     * Whether vanilla recipes may use it as its material: {@code vanilla-recipes: true}
     * in its definition. Server-wide, {@code items.vanilla-recipes} in the
     * config lets every item in.
     */
    public boolean vanillaRecipes() {
        return vanillaRecipes;
    }

    /** Whether it is unbreakable. */
    public boolean unbreakable() {
        return unbreakable;
    }

    @Override
    public String toString() {
        return id + " (" + material + ")";
    }
}
