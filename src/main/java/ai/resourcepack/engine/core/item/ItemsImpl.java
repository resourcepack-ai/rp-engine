package ai.resourcepack.engine.core.item;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ItemInfo;
import ai.resourcepack.engine.api.ItemStats;
import ai.resourcepack.engine.api.Items;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.version.Compatibility;
import ai.resourcepack.engine.core.version.Vanilla;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Turns {@link ItemInfo} into real stacks and back.
 *
 * <p>Internal. The catalogue it serves is replaced whole on a reload, matching
 * the rule everywhere else: a namespace is replaced whole or not at all.
 *
 * <p><strong>The identity is in persistent data, not in the model.</strong> An
 * item renamed in an anvil is still itself, and a vanilla item somebody named
 * "Ruby" is still not one. That key is namespaced by the plugin, which is the
 * concrete reason this plugin can never be renamed once anybody has items in a
 * chest.
 */
public final class ItemsImpl implements Items {

    private final Plugin plugin;
    private final NamespacedKey key;
    /** Which part fills each slot, as {@code slot=namespace:id;...}: the record on every era. */
    private final NamespacedKey partsKey;
    /** The Studio tooltip a stack wears, as {@code studio:<id>}: what lets its values change later. */
    private final NamespacedKey tooltipKey;
    /** A stack's OWN values for its tooltip's placeholders ({@code TooltipFill.encode}). */
    private final NamespacedKey tooltipValuesKey;
    private final ItemModelWiring wiring;
    private final ItemComponents components;
    private final Equipping equipping;
    /** Null below 1.21.5, where an item's {@code tooltip:} is ignored. */
    private final TooltipStacks tooltipStacks;
    /** Whether this server has the {@code tooltip_style} component ({@code Feature.TOOLTIP_STYLES}). */
    private final boolean tooltipStyles;
    private volatile Map<ContentId, ItemInfo> items;

    /**
     * @param compatibility what this server's version allows, which decides
     *                      how a model is addressed and which of an item's
     *                      options can be honoured at all
     * @param numbers       the allocator, used only on the versions that
     *                      address models by number
     */
    public ItemsImpl(Plugin plugin, Compatibility compatibility, ModelNumbers numbers) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "id");
        this.partsKey = new NamespacedKey(plugin, "parts");
        this.tooltipKey = new NamespacedKey(plugin, "tooltip");
        this.tooltipValuesKey = new NamespacedKey(plugin, "tooltip-values");
        this.wiring = ItemModelWiring.forEra(compatibility.itemEra(), numbers);
        this.components = ItemComponents.forServer(compatibility);
        this.equipping = Equipping.forServer(compatibility);
        this.tooltipStacks = compatibility.has(ai.resourcepack.engine.api.Feature.ITEM_TOOLTIPS)
                ? new TooltipStacks() : null;
        this.tooltipStyles = compatibility.has(ai.resourcepack.engine.api.Feature.TOOLTIP_STYLES);
        this.items = Map.of();
    }

    /**
     * The Studio tooltips this server holds, by {@code studio:<id>}: a lookup
     * rather than a copy, because pushed and published packs change while it
     * runs and every stack is made against the packs held at that moment.
     */
    private volatile java.util.function.Function<ContentId, ItemTooltip> tooltips = id -> null;

    /**
     * What has been said about an item's {@code tooltip:}, so each thing is said
     * once rather than per stack. Emptied on a reload and whenever the Studio
     * packs change, since the answer may have changed with them.
     */
    private final java.util.Set<String> toldTooltips = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Wires up {@code tooltip:}, once the Studio packs exist. */
    public void tooltips(java.util.function.Function<ContentId, ItemTooltip> lookup) {
        this.tooltips = lookup == null ? id -> null : lookup;
        toldTooltips.clear();
    }

    /** The Studio packs this server holds changed: a missing tooltip may be there now, and is said again if not. */
    public void tooltipsChanged() {
        toldTooltips.clear();
    }

    /** Puts a piece of a 3D armour set on an item that names one with {@code armor3d:}. */
    public interface Armor3dDresser {

        /**
         * @param set  the set as the definition wrote it
         * @param slot the item's {@code armor:} slot, which says which piece
         * @return why it could not, or null once it has
         */
        String dress(ItemMeta meta, ContentId item, String set, String slot);
    }

    private volatile Armor3dDresser armor3d =
            (meta, item, set, slot) -> Messages.get("console.items.armor3d-was-ignored", "set", set);

    /** Wires up {@code armor3d:}, once the 3D armour sets exist. */
    public void armor3d(Armor3dDresser dresser) {
        this.armor3d = dresser;
    }

    /** Replaces the catalogue, as a reload does. */
    public void replace(Map<ContentId, ItemInfo> loaded) {
        this.items = loaded == null ? Map.of() : Map.copyOf(loaded);
        toldTooltips.clear();
    }

    @Override
    public Collection<ContentId> ids() {
        List<ContentId> sorted = new ArrayList<>(items.keySet());
        sorted.sort(ContentId::compareTo);
        return List.copyOf(sorted);
    }

    @Override
    public Optional<ItemInfo> info(ContentId id) {
        return id == null ? Optional.empty() : Optional.ofNullable(items.get(id));
    }

    @Override
    public Optional<ItemInfo> info(String id) {
        return ContentId.parse(id).flatMap(this::info);
    }

    @Override
    public Optional<ItemStack> create(ContentId id) {
        return create(id, 1);
    }

    @Override
    public Optional<ItemStack> create(ContentId id, int amount) {
        Optional<ItemInfo> found = info(id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ItemInfo item = found.get();
        Material material;
        try {
            material = Material.valueOf(item.material());
        } catch (IllegalArgumentException e) {
            // Validated at load time, so this is a material that existed when
            // the pack was read and does not now — a server downgrade.
            return Optional.empty();
        }

        ItemStack stack = new ItemStack(material, Math.max(1, amount));
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return Optional.of(stack);
        }

        // The whole id scheme in one line: the id IS the model reference, so
        // there is nothing to allocate and nothing to keep in sync.
        wiring.apply(meta, item.modelId());
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, id.toString());

        // A tooltip replaces the item's own name and lore: the picture IS the
        // tooltip, and a name would be written over it. Without one (an old
        // server, a pack that does not carry it) they are what it shows.
        ItemTooltip tooltip = tooltipFor(item);
        if (tooltip == null) {
            nameAndLore(meta, item);
            // A Studio tooltip is a box of its own, so a style is for the ones
            // that show the item's own name and lore.
            item.tooltipStyle().ifPresent(style -> tooltipStyle(meta, item, style));
        }
        ItemComponents.Warner warner = warnerFor(item);
        item.armor().ifPresent(slot -> equipping.wearable(meta, item.id(), slot, warner));
        // After its own armour, which the 3D piece's slot and art replace.
        item.armor3d().ifPresent(set -> item.armor().ifPresent(slot -> {
            String problem = armor3d.dress(meta, item.id(), set, slot);
            if (problem != null) {
                warn(item, problem);
            }
        }));
        if (wornAsModel(item, material)) {
            equipping.showsModelOnHead(meta, warner);
        }
        item.maxStack().ifPresent(size -> components.maxStackSize(meta, size, warner));
        if (item.glow()) {
            components.glint(meta, warner);
        }
        if (item.unbreakable()) {
            meta.setUnbreakable(true);
        }
        if (!item.stats().isEmpty()) {
            stats(meta, item, warner);
        }

        if (tooltip != null) {
            meta.getPersistentDataContainer().set(tooltipKey, PersistentDataType.STRING, tooltip.id().toString());
        }
        stack.setItemMeta(meta);
        if (tooltip != null) {
            String[] problem = new String[1];
            ItemStack worn = tooltipStacks.wear(stack, tooltip, valuesFor(Map.of(), item), problem);
            if (worn != null) {
                return Optional.of(worn);
            }
            tellOnce(item, "parser|" + tooltip.id(), Messages.get("console.items.tooltip-could-not-be-put",
                    "id", tooltip.id(), "problem", problem[0]));
            ItemMeta plain = stack.getItemMeta();
            if (plain != null) {
                nameAndLore(plain, item);
                stack.setItemMeta(plain);
            }
        }
        return Optional.of(stack);
    }

    @Override
    public Optional<ItemStack> withTooltip(ItemStack stack, String tooltip) {
        if (stack == null || stack.getType().isAir() || tooltip == null || tooltipStacks == null) {
            return Optional.empty();
        }
        String written = tooltip.trim().toLowerCase(Locale.ROOT);
        if (written.isEmpty()) {
            return Optional.empty();
        }
        Optional<ContentId> id = ContentId.parse(written.contains(":") ? written : "studio:" + written);
        if (id.isEmpty() || !id.get().namespace().equals("studio")) {
            return Optional.empty();
        }
        ItemTooltip found = tooltips.apply(id.get());
        if (found == null) {
            return Optional.empty();
        }
        ItemStack copy = stack.clone();
        ItemMeta meta = copy.getItemMeta();
        Map<String, String> own = Map.of();
        if (meta != null) {
            // Remembered on the stack, so its values can be changed later; and
            // any it already had are kept, since it is the same item.
            own = TooltipFill.decode(meta.getPersistentDataContainer().get(tooltipValuesKey, PersistentDataType.STRING));
            meta.getPersistentDataContainer().set(tooltipKey, PersistentDataType.STRING, found.id().toString());
            copy.setItemMeta(meta);
        }
        return Optional.ofNullable(tooltipStacks.wear(copy, found,
                valuesFor(own, idOf(copy).flatMap(this::info).orElse(null)), new String[1]));
    }

    @Override
    public Map<String, String> tooltipValues(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) {
            return Map.of();
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return Map.of();
        }
        return java.util.Collections.unmodifiableMap(
                TooltipFill.decode(meta.getPersistentDataContainer().get(tooltipValuesKey, PersistentDataType.STRING)));
    }

    @Override
    public Optional<ItemStack> withTooltipValues(ItemStack stack, Map<String, String> values) {
        if (stack == null || stack.getType().isAir() || tooltipStacks == null) {
            return Optional.empty();
        }
        ItemTooltip tooltip = wornTooltip(stack);
        if (tooltip == null) {
            return Optional.empty();
        }
        ItemStack copy = stack.clone();
        ItemMeta meta = copy.getItemMeta();
        if (meta == null) {
            return Optional.empty();
        }
        Map<String, String> own = TooltipFill.decode(meta.getPersistentDataContainer().get(tooltipValuesKey, PersistentDataType.STRING));
        if (values != null) {
            for (Map.Entry<String, String> entry : values.entrySet()) {
                if (!TooltipFill.isName(entry.getKey())) {
                    continue;
                }
                if (entry.getValue() == null) {
                    own.remove(entry.getKey());
                } else {
                    own.put(entry.getKey(), TooltipFill.stored(entry.getValue()));
                }
            }
        }
        if (own.isEmpty()) {
            meta.getPersistentDataContainer().remove(tooltipValuesKey);
        } else {
            meta.getPersistentDataContainer().set(tooltipValuesKey, PersistentDataType.STRING, TooltipFill.encode(own));
        }
        meta.getPersistentDataContainer().set(tooltipKey, PersistentDataType.STRING, tooltip.id().toString());
        copy.setItemMeta(meta);
        return Optional.ofNullable(tooltipStacks.wear(copy, tooltip,
                valuesFor(own, idOf(copy).flatMap(this::info).orElse(null)), new String[1]));
    }

    /**
     * The Studio tooltip a stack wears, or null: the one recorded on it when
     * it was dressed, else the one its item's definition names (a stack made
     * before tooltips were recorded). Null too when no Studio pack this server
     * holds has it any more.
     */
    public ItemTooltip wornTooltip(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta() || tooltipStacks == null) {
            return null;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return null;
        }
        Optional<ContentId> recorded = ContentId.parse(meta.getPersistentDataContainer().get(tooltipKey, PersistentDataType.STRING));
        ContentId id = recorded.orElseGet(() -> idOf(stack).flatMap(this::info).flatMap(ItemInfo::tooltip).orElse(null));
        return id == null ? null : tooltips.apply(id);
    }

    /**
     * What each placeholder of the tooltip a stack wears shows, and whose value
     * that is, in the order the tooltip names them: one line each for
     * {@code /rp tooltip}.
     */
    public List<String> describeTooltipValues(ItemStack stack, ItemTooltip tooltip) {
        Map<String, String> own = tooltipValues(stack);
        Map<String, String> defined = idOf(stack).flatMap(this::info).map(ItemInfo::tooltipValues).orElse(Map.of());
        List<String> lines = new ArrayList<>();
        for (String name : tooltip.placeholders()) {
            if (own.containsKey(name)) {
                lines.add(name + " = " + own.get(name));
            } else if (defined.containsKey(name)) {
                lines.add(Messages.get("console.items.items", "name", name, "value", defined.get(name)));
            } else if (tooltip.values().containsKey(name)) {
                lines.add(Messages.get("console.items.tooltips",
                        "name", name, "value", tooltip.values().get(name)));
            } else {
                lines.add(Messages.get("console.items.not-set", "name", name));
            }
        }
        return lines;
    }

    /**
     * What a stack says in its tooltip's placeholders: its own value, else the
     * one its item's definition gives ({@code tooltip-values:}). The tooltip's
     * own are the last resort, and are the tooltip's to apply.
     */
    private static java.util.function.Function<String, Optional<String>> valuesFor(Map<String, String> own, ItemInfo item) {
        Map<String, String> defined = item == null ? Map.of() : item.tooltipValues();
        return name -> {
            String value = own.get(name);
            return Optional.ofNullable(value != null ? value : defined.get(name));
        };
    }

    private static void nameAndLore(ItemMeta meta, ItemInfo item) {
        item.name().ifPresent(name -> meta.setDisplayName(colour(name)));
        if (!item.lore().isEmpty()) {
            List<String> lore = new ArrayList<>(item.lore().size());
            for (String line : item.lore()) {
                lore.add(colour(line));
            }
            meta.setLore(lore);
        }
    }

    /**
     * The tooltip a stack of {@code item} wears, or null for none: when it
     * names none, when the server is older than 1.21.5, or when no Studio
     * pack this server holds has it. The last two are said once per item.
     */
    private ItemTooltip tooltipFor(ItemInfo item) {
        ContentId wanted = item.tooltip().orElse(null);
        if (wanted == null) {
            return null;
        }
        if (tooltipStacks == null) {
            tellOnce(item, "version", Messages.get("console.items.tooltip-needs-minecraft-and-this",
                    "wanted", wanted, "since", ai.resourcepack.engine.api.Feature.ITEM_TOOLTIPS.since()));
            return null;
        }
        ItemTooltip found = tooltips.apply(wanted);
        if (found == null) {
            tellOnce(item, "missing|" + wanted,
                    Messages.get("console.items.tooltip-no-studio-pack-this", "path", wanted.path()));
        }
        return found;
    }

    private void tooltipStyle(ItemMeta meta, ItemInfo item, String style) {
        if (!tooltipStyles) {
            tellOnce(item, "style-version", Messages.get("console.items.tooltip-style-needs-minecraft",
                    "style", style, "since", ai.resourcepack.engine.api.Feature.TOOLTIP_STYLES.since()));
            return;
        }
        if (!TooltipStyling.apply(meta, style)) {
            tellOnce(item, "style|" + style, Messages.get("console.items.tooltip-style-is-not-a", "value", style));
        }
    }

    private void tellOnce(ItemInfo item, String what, String problem) {
        if (toldTooltips.add(item.id() + "|" + what)) {
            warn(item, problem);
        }
    }

    /**
     * A helmet that is really a hat: made of a helmet, with no armour art of
     * its own, and either a model of its own or {@code hat: true}.
     *
     * <p>A model on a helmet is a 3D helmet, which is how ItemsAdder, Nexo and
     * Oraxen packs build one, and the person who made it wants it on the head
     * rather than the vanilla helmet it is carried on. A flat sprite with no
     * art is left as the vanilla helmet, which is the only look it has.
     */
    private static boolean wornAsModel(ItemInfo item, Material material) {
        return item.armor().isEmpty()
                && material.name().endsWith("_HELMET")
                && (item.hat() || item.model().isPresent());
    }

    /**
     * The vanilla numbers, resolved against this server's own registries.
     *
     * <p>Here rather than in the parser because every lookup below needs a
     * running server, and the parser is deliberately testable without one.
     * The cost is stated in {@code ItemDefinitions.stats}: a misspelled
     * enchantment is one console line the first time the item is given rather
     * than one at load.
     *
     * <p>Each is skipped on its own if it does not resolve. An item that comes
     * out with three of its four enchantments is traceable; one that refuses
     * to exist because of a typo in a fourth is not.
     */
    private void stats(ItemMeta meta, ItemInfo item, ItemComponents.Warner warner) {
        ItemStats stats = item.stats();

        for (Map.Entry<String, Integer> entry : stats.enchantments().entrySet()) {
            NamespacedKey key = NamespacedKey.fromString(entry.getKey().toLowerCase(Locale.ROOT));
            Enchantment enchantment = key == null ? null : Registry.ENCHANTMENT.get(key);
            if (enchantment == null) {
                warn(item, Messages.get("console.items.no-enchantment-called", "key", entry.getKey()));
                continue;
            }
            // Ignoring the level restrictions on purpose: a pack asking for
            // Sharpness X is asking for it, and the game applies it happily.
            meta.addEnchant(enchantment, entry.getValue(), true);
        }

        for (ItemStats.Modifier modifier : stats.modifiers()) {
            // Through Vanilla rather than the registry directly: the vanilla
            // attributes lost their "generic." prefix in 1.21.3, so a pack
            // written for either side of that resolves on both.
            Attribute attribute = Vanilla.attribute(modifier.attribute()).orElse(null);
            if (attribute == null) {
                warn(item, Messages.get("console.items.no-attribute-called",
                        "attribute", modifier.attribute()));
                continue;
            }
            AttributeModifier.Operation operation = operation(modifier.operation());
            if (operation == null) {
                warn(item, Messages.get("console.items.not-add-multiply-base-or",
                        "operation", modifier.operation()));
                continue;
            }
            // The key names the item and the attribute, so two modifiers on
            // one item do not overwrite each other and a modifier from this
            // pack is distinguishable from anybody else's. Both arms key off
            // it — the older one derives its UUID from this same string.
            // Keyed, not Attribute: an enum before 1.21.3, an interface after, and a
            // call on either links only against that one (IncompatibleClassChangeError).
            NamespacedKey id = new NamespacedKey(plugin,
                    item.id().namespace() + "." + item.id().path()
                            + "." + ((org.bukkit.Keyed) attribute).getKey().getKey());
            if (!components.modifier(meta, attribute, id, modifier.amount(), operation,
                    modifier.slot())) {
                warn(item, Messages.get("console.items.not-a-slot", "slot", modifier.slot()));
            }
        }

        stats.maxDamage().ifPresent(max -> {
            // Durability lives on Damageable rather than on ItemMeta, and a
            // material that cannot take damage simply has none — a paper
            // carrier with a durability line is a mistake worth naming rather
            // than a silent no-op. That is the pack's mistake and is reported
            // as such; the version's is reported by the arm.
            if (meta instanceof Damageable) {
                components.maxDamage(meta, max, warner);
            } else {
                warn(item, Messages.get("console.items.durability-on-which-cannot-be",
                        "material", item.material()));
            }
        });

        stats.food().ifPresent(food -> components.food(meta, food, warner));

        for (String flag : stats.flags()) {
            org.bukkit.inventory.ItemFlag resolved = itemFlag(flag);
            if (resolved == null) {
                warn(item, Messages.get("console.items.no-item-flag-called-on", "flag", flag));
                continue;
            }
            meta.addItemFlags(resolved);
        }
    }

    /**
     * A flag by Bukkit's name, or the name it had on the other side of 1.20.5.
     *
     * <p>{@code HIDE_POTION_EFFECTS} became {@code HIDE_ADDITIONAL_TOOLTIP}
     * when item components arrived, and packs are written for both.
     */
    private static org.bukkit.inventory.ItemFlag itemFlag(String name) {
        for (String candidate : List.of(name,
                name.equals("HIDE_POTION_EFFECTS") ? "HIDE_ADDITIONAL_TOOLTIP"
                        : name.equals("HIDE_ADDITIONAL_TOOLTIP") ? "HIDE_POTION_EFFECTS" : name)) {
            try {
                return org.bukkit.inventory.ItemFlag.valueOf(candidate);
            } catch (IllegalArgumentException e) {
                // Not on this server under that name; try the other.
            }
        }
        return null;
    }

    private static AttributeModifier.Operation operation(String written) {
        switch (written.toLowerCase(Locale.ROOT)) {
            case "add":
            case "add_value":
                return AttributeModifier.Operation.ADD_NUMBER;
            case "multiply_base":
            case "add_multiplied_base":
                return AttributeModifier.Operation.ADD_SCALAR;
            case "multiply":
            case "add_multiplied_total":
                return AttributeModifier.Operation.MULTIPLY_SCALAR_1;
            default:
                return null;
        }
    }

    @Override
    public boolean wearModel(ItemStack stack, ContentId modelId) {
        if (stack == null || modelId == null) {
            return false;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return false;
        }
        wiring.apply(meta, modelId);
        stack.setItemMeta(meta);
        return true;
    }

    /**
     * Says once, per item and per option, that this server's Minecraft is too
     * old for something the pack asked for.
     *
     * <p>Through the plugin logger rather than a load diagnostic because it is
     * not a mistake in the pack: the same content on a newer server is
     * correct, and a diagnostic would tell an author to fix something that is
     * not wrong.
     */
    @Override
    public Map<String, ContentId> partsOf(ItemStack stack) {
        ItemInfo item = idOf(stack).map(items::get).orElse(null);
        if (item == null || item.parts().isEmpty()) {
            return Map.of();
        }
        Map<String, String> held = new java.util.HashMap<>();
        ItemMeta meta = stack.getItemMeta();
        String written = meta == null ? null
                : meta.getPersistentDataContainer().get(partsKey, PersistentDataType.STRING);
        if (written != null) {
            for (String pair : written.split(";")) {
                int at = pair.indexOf('=');
                if (at > 0) {
                    held.put(pair.substring(0, at), pair.substring(at + 1));
                }
            }
        }
        // A slot the stack does not name, or names with a part the pack no
        // longer offers there, holds the first option: what it is drawn as.
        Map<String, ContentId> out = new java.util.LinkedHashMap<>();
        item.parts().forEach((slot, options) -> out.put(slot, ContentId.parse(held.getOrDefault(slot, ""))
                .filter(options::contains)
                .orElse(options.get(0))));
        return java.util.Collections.unmodifiableMap(out);
    }

    @Override
    public Optional<ItemStack> withParts(ItemStack stack, Map<String, ContentId> parts) {
        ItemInfo item = idOf(stack).map(items::get).orElse(null);
        if (item == null || item.parts().isEmpty() || parts == null) {
            return Optional.empty();
        }
        Map<String, ContentId> now = new java.util.LinkedHashMap<>(partsOf(stack));
        for (Map.Entry<String, ContentId> entry : parts.entrySet()) {
            List<ContentId> options = item.parts().get(entry.getKey());
            if (options == null || !options.contains(entry.getValue())) {
                return Optional.empty();
            }
            now.put(entry.getKey(), entry.getValue());
        }
        ItemStack out = stack.clone();
        ItemMeta meta = out.getItemMeta();
        if (meta == null) {
            return Optional.empty();
        }
        StringBuilder record = new StringBuilder();
        List<String> chosen = new ArrayList<>(now.size());
        for (Map.Entry<String, ContentId> entry : now.entrySet()) {
            if (record.length() > 0) {
                record.append(';');
            }
            record.append(entry.getKey()).append('=').append(entry.getValue());
            chosen.add(entry.getValue().toString());
        }
        meta.getPersistentDataContainer().set(partsKey, PersistentDataType.STRING, record.toString());
        wiring.parts(meta, chosen);
        out.setItemMeta(meta);
        return Optional.of(out);
    }

    private ItemComponents.Warner warnerFor(ItemInfo item) {
        return (option, needs) -> plugin.getLogger().warning(
                Messages.get("console.items.needs-minecraft-and-this-server",
                        "id", item.id(), "option", option, "since", needs.since(), "without", ai.resourcepack.engine.core.version.Compatibility.without(needs)));
    }

    private void warn(ItemInfo item, String problem) {
        plugin.getLogger().warning(item.id() + ": " + problem + ".");
    }

    @Override
    public Optional<ContentId> idOf(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) {
            return Optional.empty();
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return Optional.empty();
        }
        String id = meta.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        return ContentId.parse(id);
    }

    @Override
    public boolean is(ItemStack stack, ContentId id) {
        return id != null && idOf(stack).filter(id::equals).isPresent();
    }

    /**
     * Ampersand colour codes, because that is what a server owner writes in a
     * YAML file and has written in every plugin they have ever configured.
     * Icons come last, because each one hands back the colour in force before
     * it: lore is purple until told otherwise, and a picture in purple text is
     * a purple picture.
     */
    private static String colour(String text) {
        return ai.resourcepack.engine.core.font.IconsImpl.formatInstalled(
                ai.resourcepack.engine.core.TextColours.colour(text));
    }
}
