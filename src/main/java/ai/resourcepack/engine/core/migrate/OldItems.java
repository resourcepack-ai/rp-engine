package ai.resourcepack.engine.core.migrate;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.item.ItemsImpl;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.nio.file.Files;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Turns an item another plugin made into the RP Engine item loaded from that
 * plugin's files.
 *
 * <p>A server that moves its ItemsAdder, Nexo or Oraxen folder over has the
 * definitions, but everything players already own still carries the old
 * plugin's name and model, and is a piece of paper without it.
 *
 * <p>This rewrites what people own, so it does nothing whenever it is unsure:
 * an id this server has not loaded, an id two packs share, a plugin that is
 * still running here (its items are still its own), or an item the server's
 * parser would not take back.
 *
 * <p>Minecraft 1.20.5 and newer, where an item's components can be written out
 * and read in. A version arm: see {@code version-arms.txt}.
 */
public final class OldItems {

    private static final NamespacedKey ITEMS_ADDER_ID = new NamespacedKey("itemsadder", "id");
    private static final NamespacedKey NEXO_ID = new NamespacedKey("nexo", "id");
    private static final NamespacedKey ORAXEN_ID = new NamespacedKey("oraxen", "id");
    private static final Set<String> FORMER_KEYS =
            Set.of(ITEMS_ADDER_ID.toString(), NEXO_ID.toString(), ORAXEN_ID.toString());

    /** What one pass over some items did. */
    public static final class Tally {
        private int converted;
        private final Set<String> unknown = new TreeSet<>();

        /** How many stacks were turned into ours. */
        public int converted() {
            return converted;
        }

        /** The old ids that are not loaded here, as the old plugin wrote them. */
        public Set<String> unknown() {
            return unknown;
        }

        public void add(Tally other) {
            converted += other.converted;
            unknown.addAll(other.unknown);
        }
    }

    private record Former(FormerIds.Origin origin, String id) {
    }

    private final Plugin plugin;
    private final ItemsImpl items;
    private final Set<String> refused = ConcurrentHashMap.newKeySet();
    private volatile FormerIds ids = new FormerIds();
    private volatile Set<FormerIds.Origin> looking = Set.of();

    public OldItems(Plugin plugin, ItemsImpl items) {
        this.plugin = plugin;
        this.items = items;
    }

    /** Adopts what a load found, as every catalogue does on a reload. */
    public void replace(FormerIds loaded) {
        ids = loaded;
        refused.clear();
        EnumSet<FormerIds.Origin> now = EnumSet.noneOf(FormerIds.Origin.class);
        for (FormerIds.Origin origin : FormerIds.Origin.values()) {
            // An ItemsAdder id says its namespace, so an item rewritten by hand
            // under the same id is known for the same one. Only looked for where
            // ItemsAdder has been, because looking costs every item in a chest.
            boolean was = origin == FormerIds.Origin.ITEMS_ADDER && Files.isDirectory(
                    plugin.getDataFolder().toPath().toAbsolutePath().resolveSibling(origin.plugin()));
            if (loaded.any(origin) || was) {
                now.add(origin);
            }
        }
        looking = now;
    }

    private boolean lookingFor(FormerIds.Origin origin) {
        return looking.contains(origin) && !Bukkit.getPluginManager().isPluginEnabled(origin.plugin());
    }

    /** Whether there is anything here to look for at all. */
    public boolean idle() {
        for (FormerIds.Origin origin : looking) {
            if (lookingFor(origin)) {
                return false;
            }
        }
        return true;
    }

    /** Converts what is in {@code inventory}, each item in the slot it is in. */
    public Tally convert(Inventory inventory) {
        Tally tally = new Tally();
        if (idle()) {
            return tally;
        }
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack now = convert(inventory.getItem(slot), tally);
            if (now != null) {
                inventory.setItem(slot, now);
            }
        }
        return tally;
    }

    /** What a player carries and what is in their ender chest. */
    public Tally own(Player player) {
        Tally tally = convert(player.getInventory());
        tally.add(convert(player.getEnderChest()));
        return tally;
    }

    /** {@code stack} as ours, or null when it is to be left as it is. */
    public ItemStack convert(ItemStack stack, Tally tally) {
        if (stack == null || !stack.hasItemMeta()) {
            return null;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null || items.idOf(stack).isPresent()) {
            return null;
        }
        Former former = former(meta);
        if (former == null) {
            return null;
        }
        Optional<ItemStack> fresh = ours(former).flatMap(id -> items.create(id, stack.getAmount()));
        if (fresh.isEmpty()) {
            tally.unknown.add(former.id());
            return null;
        }
        try {
            ItemStack out = carried(fresh.get(), meta);
            tally.converted++;
            return out;
        } catch (RuntimeException e) {
            // The parser refused something the server itself wrote. The old
            // item is worth more than a new one with a piece missing.
            if (refused.add(former.id())) {
                plugin.getLogger().warning(Messages.get("console.items.old-item-not-converted",
                        "id", former.id(), "error", e.getMessage()));
            }
            return null;
        }
    }

    private Former former(ItemMeta meta) {
        PersistentDataContainer data = meta.getPersistentDataContainer();
        if (lookingFor(FormerIds.Origin.NEXO) && data.has(NEXO_ID, PersistentDataType.STRING)) {
            return new Former(FormerIds.Origin.NEXO, data.get(NEXO_ID, PersistentDataType.STRING));
        }
        if (lookingFor(FormerIds.Origin.ORAXEN) && data.has(ORAXEN_ID, PersistentDataType.STRING)) {
            return new Former(FormerIds.Origin.ORAXEN, data.get(ORAXEN_ID, PersistentDataType.STRING));
        }
        if (lookingFor(FormerIds.Origin.ITEMS_ADDER)) {
            if (data.has(ITEMS_ADDER_ID, PersistentDataType.STRING)) {
                return new Former(FormerIds.Origin.ITEMS_ADDER, data.get(ITEMS_ADDER_ID, PersistentDataType.STRING));
            }
            return ItemText.itemsAdderId(meta.getAsComponentString())
                    .map(id -> new Former(FormerIds.Origin.ITEMS_ADDER, id)).orElse(null);
        }
        return null;
    }

    private Optional<ContentId> ours(Former former) {
        Optional<ContentId> found = ids.find(former.origin(), former.id());
        return found.isPresent() || former.origin() != FormerIds.Origin.ITEMS_ADDER
                ? found : ContentId.parse(former.id());
    }

    private ItemStack carried(ItemStack fresh, ItemMeta old) {
        ItemMeta meta = fresh.getItemMeta();
        // A Studio tooltip IS the name and lore, and either would draw over it.
        boolean pictured = items.wornTooltip(fresh) != null;
        boolean name = !pictured && old.hasDisplayName() && ItemText.saysMore(
                List.of(old.getDisplayName()), meta.hasDisplayName() ? List.of(meta.getDisplayName()) : List.of());
        boolean lore = !pictured && old.hasLore() && ItemText.saysMore(
                old.getLore(), meta.hasLore() ? meta.getLore() : List.of());
        int wear = meta instanceof Damageable damageable && damageable.hasMaxDamage()
                ? damageable.getMaxDamage() : fresh.getType().getMaxDurability();
        Optional<String> components = ItemText.carry(meta.getAsComponentString(), old.getAsComponentString(),
                name, lore, wear, FORMER_KEYS);
        if (components.isEmpty()) {
            return fresh;
        }
        ItemStack out = Bukkit.getItemFactory().createItemStack(fresh.getType().getKey() + components.get());
        out.setAmount(fresh.getAmount());
        return out;
    }
}
