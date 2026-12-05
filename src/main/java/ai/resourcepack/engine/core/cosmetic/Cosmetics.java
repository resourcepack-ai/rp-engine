package ai.resourcepack.engine.core.cosmetic;

import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.core.armor3d.Armor3dSet;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.Permissible;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The cosmetics this server holds, and who has which on.
 *
 * <p>What a player wears is kept on the player (their persistent data), so it
 * survives a relog and a restart and moves with them between servers that
 * share player data. It is ids, not art: a cosmetic taken out of the content
 * folder stops drawing but stays recorded, and comes back if it returns. The
 * drawing itself is the 3D armour's ({@code WornArmour}), which asks
 * {@link #setsOn} as it asks a player's armour slots.
 *
 * <p>Read and written on the player's own thread (their region's, on Folia).
 * The cache is what other threads see.
 */
public final class Cosmetics implements Listener {

    /** Every cosmetic, whatever its own permission says. */
    public static final String ALL = "rpengine.cosmetic.all";

    /** One cosmetic: this plus its id, the colon and any slash as dots. */
    public static final String WEAR_PREFIX = "rpengine.cosmetic.wear.";

    private final Plugin plugin;
    private final NamespacedKey key;
    private volatile Map<String, Cosmetic> known = Map.of();
    /** Slot to cosmetic id, per player online; each map is immutable and swapped whole. */
    private final Map<UUID, Map<String, String>> worn = new ConcurrentHashMap<>();

    public Cosmetics(Plugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "cosmetics");
    }

    /** Replaces the catalogue, on every load. */
    public void replace(Map<String, Cosmetic> cosmetics) {
        known = cosmetics == null ? Map.of() : cosmetics;
    }

    public Map<String, Cosmetic> all() {
        return known;
    }

    public Cosmetic find(String id) {
        return id == null ? null : known.get(id.toLowerCase(java.util.Locale.ROOT));
    }

    /** Whether {@code who} may put {@code cosmetic} on themselves. */
    public static boolean mayWear(Permissible who, Cosmetic cosmetic) {
        return who.hasPermission(ALL) || who.hasPermission(cosmetic.permission());
    }

    /** Slot to cosmetic id, for what {@code player} has on, including ids this server no longer has. */
    public Map<String, String> worn(Player player) {
        return worn.computeIfAbsent(player.getUniqueId(), id -> read(player));
    }

    /** The sets to draw on {@code player}: what they have on that this server still holds. */
    public List<Armor3dSet> setsOn(Player player) {
        Map<String, String> on = worn(player);
        if (on.isEmpty()) {
            return List.of();
        }
        List<Armor3dSet> sets = new ArrayList<>(on.size());
        Map<String, Cosmetic> catalogue = known;
        for (String id : on.values()) {
            Cosmetic cosmetic = catalogue.get(id);
            if (cosmetic != null) {
                sets.add(cosmetic.set());
            }
        }
        return sets;
    }

    /**
     * Puts {@code cosmetic} on, in its slot.
     *
     * @return the id of what it replaced, or null
     */
    public String wear(Player player, Cosmetic cosmetic) {
        Map<String, String> next = new LinkedHashMap<>(worn(player));
        String was = next.put(cosmetic.slot(), cosmetic.id());
        store(player, next);
        return was;
    }

    /**
     * Takes off whatever is in {@code slot}, or the cosmetic whose id it is.
     *
     * @return the id taken off, or null when nothing matched
     */
    public String remove(Player player, String slotOrId) {
        Map<String, String> next = new LinkedHashMap<>(worn(player));
        String gone = next.remove(slotOrId);
        if (gone == null) {
            for (Map.Entry<String, String> entry : next.entrySet()) {
                if (entry.getValue().equalsIgnoreCase(slotOrId)) {
                    gone = entry.getValue();
                    next.remove(entry.getKey());
                    break;
                }
            }
        }
        if (gone != null) {
            store(player, next);
        }
        return gone;
    }

    /** Takes everything off. @return the ids taken off */
    public List<String> clear(Player player) {
        List<String> gone = new ArrayList<>(worn(player).values());
        if (!gone.isEmpty()) {
            store(player, Map.of());
        }
        return gone;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        worn.put(event.getPlayer().getUniqueId(), read(event.getPlayer()));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        worn.remove(event.getPlayer().getUniqueId());
    }

    private void store(Player player, Map<String, String> next) {
        Map<String, String> fixed = Collections.unmodifiableMap(new LinkedHashMap<>(next));
        worn.put(player.getUniqueId(), fixed);
        String text = encode(fixed);
        // On the player's own thread: on Folia a console command runs elsewhere.
        Tasks.now(plugin, player, () -> {
            if (text.isEmpty()) {
                player.getPersistentDataContainer().remove(key);
            } else {
                player.getPersistentDataContainer().set(key, PersistentDataType.STRING, text);
            }
        });
    }

    private Map<String, String> read(Player player) {
        String text = player.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        return Collections.unmodifiableMap(decode(text));
    }

    /** {@code slot=id;slot=id}, in the order they were put on. */
    static String encode(Map<String, String> worn) {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> entry : worn.entrySet()) {
            if (out.length() > 0) {
                out.append(';');
            }
            out.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return out.toString();
    }

    static Map<String, String> decode(String text) {
        Map<String, String> worn = new LinkedHashMap<>();
        if (text == null || text.isEmpty()) {
            return worn;
        }
        for (String pair : text.split(";")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && eq < pair.length() - 1) {
                worn.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
        }
        return worn;
    }
}
