package ai.resourcepack.engine.api;

import org.bukkit.inventory.ItemStack;

import java.util.Collection;
import java.util.Optional;

/**
 * The custom items this server holds.
 *
 * <p>Reads ({@link #ids}, {@link #info}) ask what the server HOLDS and are safe
 * from any thread. Everything that touches an {@link ItemStack} is main-thread
 * only, because Bukkit's item factory is.
 *
 * <p>Nothing here returns null and nothing throws on a null argument: an id out
 * of somebody's config should answer empty rather than a stack trace.
 */
public interface Items {

    /** Every custom item id, sorted. */
    Collection<ContentId> ids();

    /** What the pack said an item is, or empty if there is no such item. */
    Optional<ItemInfo> info(ContentId id);

    /** As {@link #info(ContentId)}, from the text form of an id. */
    Optional<ItemInfo> info(String id);

    /**
     * Builds one of them.
     *
     * @return the stack, or empty if there is no such item. Main thread only.
     */
    Optional<ItemStack> create(ContentId id);

    /** Builds {@code amount} of them. Main thread only. */
    Optional<ItemStack> create(ContentId id, int amount);

    /**
     * Which custom item a stack is, or empty if it is an ordinary one.
     *
     * <p>Read from the stack's persistent data rather than inferred from its
     * model or its name, so an item somebody renamed in an anvil is still
     * itself, and a vanilla item somebody named "Ruby" is still not.
     */
    Optional<ContentId> idOf(ItemStack stack);

    /** Whether {@code stack} is the custom item {@code id}. */
    boolean is(ItemStack stack, ContentId id);

    /**
     * Points {@code stack} at the model belonging to {@code modelId}, however
     * this server's Minecraft addresses models.
     *
     * <p>For building a stack the engine did not create: one part of a rig,
     * or a stack of your own that should wear a pack's art. It changes only
     * the model — not the item's identity, which stays whatever the stack
     * already was.
     *
     * <p><b>Use this rather than setting the model yourself.</b> On 1.21.4 and
     * up a model is named by the {@code item_model} component; below that it
     * is chosen by a number that has to be allocated and remembered, and the
     * number this returns is the one the built pack was written against.
     * Calling {@code setItemModel} directly works on a current server and
     * silently produces an unmodelled item on an older one.
     *
     * @return whether the model was applied; false if the stack has no meta
     */
    boolean wearModel(ItemStack stack, ContentId modelId);

    /**
     * Which part fills each slot of an item made of parts ({@code parts:} in
     * its definition), in slot order.
     *
     * <p>A slot the stack has never been given a part for holds that slot's
     * first option, which is also what it is drawn with, so every slot always
     * has an answer. Empty for a stack that is not an item made of parts.
     */
    java.util.Map<String, ContentId> partsOf(ItemStack stack);

    /**
     * A copy of {@code stack} with some of its parts changed; slots not named
     * keep what they had. How a crafting recipe or a plugin's own workbench
     * puts a tool together:
     *
     * <pre>{@code
     * items.create(ContentId.of("tools", "pickaxe").get())
     *     .flatMap(pick -> items.withParts(pick, Map.of(
     *         "head", ContentId.of("tools", "gold_head").get(),
     *         "handle", ContentId.of("tools", "birch_handle").get())));
     * }</pre>
     *
     * Only the look and this record change: the stack's name, lore, damage
     * and everything else are yours to set to match.
     *
     * @return the new stack, or empty if {@code stack} is not an item made of
     *         parts, or a slot is not one of its own, or a part is not one of
     *         that slot's options. Main thread only.
     */
    Optional<ItemStack> withParts(ItemStack stack, java.util.Map<String, ContentId> parts);

    /**
     * A copy of {@code stack} wearing a Studio Tooltip: any stack, not only a
     * custom item's, so a plugin decides which stacks get which picture. Two
     * papers with different {@code custom_model_data} can wear two Tooltips,
     * and a paper nobody passed through here wears none.
     *
     * <pre>{@code
     * ItemStack ticket = new ItemStack(Material.PAPER);
     * // ... your own custom_model_data, persistent data and so on
     * ticket = items.withTooltip(ticket, "golden_ticket").orElse(ticket);
     * }</pre>
     *
     * The Tooltip replaces the stack's name and lore while it wears one (the
     * picture IS its tooltip), and hides the lines the game would add.
     * Everything else on the stack (its model, its persistent data, its
     * enchantments) is kept.
     *
     * @param tooltip the Tooltip's id in Studio ({@code golden_ticket}), or that
     *                in the namespace Studio content lands in
     *                ({@code studio:golden_ticket})
     * @return the new stack, or empty when the server is older than Minecraft
     *         1.21.5, no Studio pack the server holds (pushed, published or in
     *         {@code content/}) has that Tooltip, or the server's item parser
     *         refused the result. Main thread only.
     */
    Optional<ItemStack> withTooltip(ItemStack stack, String tooltip);

    /**
     * A copy of {@code stack} whose Tooltip says something of its own: the
     * values for the placeholders in its words. A Tooltip drawn in Studio with
     * "Damage: {damage}" shows each stack's own {@code damage}, so an item a
     * player upgrades can show its new numbers.
     *
     * <pre>{@code
     * ItemStack sword = player.getInventory().getItemInMainHand();
     * items.withTooltipValues(sword, Map.of("damage", "14", "level", "3"))
     *         .ifPresent(player.getInventory()::setItemInMainHand);
     * }</pre>
     *
     * The values are kept ON the stack, so they follow it through chests,
     * trades and restarts, and are MERGED into the ones it already has: name a
     * placeholder to change it, map it to {@code null} to give it back to its
     * default, and an empty map only redraws the tooltip. What a placeholder
     * says, in order: the stack's own value, the item's {@code tooltip-values:},
     * the value typed for it in Studio, and failing all three the placeholder
     * as written.
     *
     * <p>A value is drawn in the Tooltip's own color and font. Formatting
     * codes in it are dropped, a character the game's default font lacks is
     * drawn as {@code ?}, and a value too long for its line is cut short with
     * an ellipsis rather than run out of the picture.
     *
     * @param stack  a stack that wears a Tooltip: a custom item whose
     *               definition names one, or any stack dressed by
     *               {@link #withTooltip}
     * @param values placeholder name (letters, digits, underscores) to value
     * @return the new stack, or empty when the stack wears no Tooltip this
     *         server still holds, the server is older than Minecraft 1.21.5, or
     *         the server's item parser refused the result. Main thread only.
     */
    Optional<ItemStack> withTooltipValues(ItemStack stack, java.util.Map<String, String> values);

    /**
     * The values {@code stack} carries for its Tooltip's placeholders: only
     * the ones set on this stack ({@link #withTooltipValues}), not the item's
     * or the Tooltip's defaults. Empty for a stack with none.
     */
    java.util.Map<String, String> tooltipValues(ItemStack stack);
}
