package ai.resourcepack.engine.core.migrate;

import ai.resourcepack.engine.core.item.ItemTooltip;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;

/**
 * An item's components as the server writes them ({@code [a=1,b={c:2}]}),
 * taken apart and put together again: what an old item was called, and which
 * of its components a player would miss.
 *
 * <p>Text and nothing else, so every rule here has a test that needs no server.
 * Values are never interpreted, only moved, which is what keeps this right for
 * a component nobody here has heard of. Quotes are respected throughout: a
 * player can name an item anything, {@code itemsadder:{id:"ruby"}} included,
 * and a name must never be read as an identity.
 */
final class ItemText {

    static final String CUSTOM_DATA = "minecraft:custom_data";
    /** Where Bukkit keeps every plugin's persistent data, inside {@link #CUSTOM_DATA}. */
    static final String PERSISTENT = "PublicBukkitValues";
    private static final String ITEMS_ADDER = "itemsadder";
    private static final String TRIM = "minecraft:trim";
    private static final String DAMAGE = "minecraft:damage";
    static final String NAME = "minecraft:custom_name";
    static final String LORE = "minecraft:lore";

    /**
     * What happened to one particular item, rather than what its definition
     * says every one of them is. Everything else comes from the definition.
     */
    private static final Set<String> KEPT = Set.of(
            "minecraft:enchantments", "minecraft:stored_enchantments", "minecraft:repair_cost",
            "minecraft:container", "minecraft:bundle_contents",
            "minecraft:charged_projectiles", "minecraft:written_book_content",
            "minecraft:writable_book_content", "minecraft:potion_contents",
            "minecraft:suspicious_stew_effects", "minecraft:banner_patterns", "minecraft:base_color",
            "minecraft:map_id", "minecraft:lodestone_tracker", "minecraft:fireworks",
            "minecraft:firework_explosion", "minecraft:block_entity_data", "minecraft:bucket_entity_data",
            "minecraft:container_loot", "minecraft:lock", "minecraft:bees", "minecraft:pot_decorations",
            TRIM);

    private ItemText() {
    }

    /** The components of {@code list}, name to value; one written {@code !name} (taken off) has a null value. */
    static Map<String, String> components(String list) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String entry : ItemTooltip.topLevelEntries(list)) {
            int equals = entry.indexOf('=');
            out.put(ItemTooltip.componentKey(entry), equals < 0 ? null : entry.substring(equals + 1).trim());
        }
        return out;
    }

    static String write(Map<String, String> components) {
        StringJoiner out = new StringJoiner(",", "[", "]");
        components.forEach((key, value) -> out.add(value == null ? "!" + key : key + "=" + value));
        return out.toString();
    }

    /** The entries of a compound ({@code {a:1,"b:c":{}}}), unquoted key to value as written. */
    static Map<String, String> compound(String snbt) {
        Map<String, String> out = new LinkedHashMap<>();
        String body = snbt == null ? "" : snbt.trim();
        if (!body.startsWith("{") || !body.endsWith("}")) {
            return out;
        }
        for (String entry : ItemTooltip.topLevelEntries(body.substring(1, body.length() - 1))) {
            int colon = keyEnd(entry);
            if (colon > 0) {
                out.put(unquoted(entry.substring(0, colon)), entry.substring(colon + 1).trim());
            }
        }
        return out;
    }

    private static String writeCompound(Map<String, String> entries) {
        StringJoiner out = new StringJoiner(",", "{", "}");
        entries.forEach((key, value) -> out.add(quoted(key) + ":" + value));
        return out.toString();
    }

    /** Where an entry's key stops: the first colon that is not inside quotes. */
    private static int keyEnd(String entry) {
        char quote = 0;
        for (int i = 0; i < entry.length(); i++) {
            char c = entry.charAt(i);
            if (quote != 0) {
                if (c == '\\') {
                    i++;
                } else if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == ':') {
                return i;
            }
        }
        return -1;
    }

    static String unquoted(String written) {
        String text = written.trim();
        if (text.length() < 2 || (text.charAt(0) != '"' && text.charAt(0) != '\'')
                || text.charAt(text.length() - 1) != text.charAt(0)) {
            return text;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 1; i < text.length() - 1; i++) {
            char c = text.charAt(i);
            out.append(c == '\\' && i + 1 < text.length() - 1 ? text.charAt(++i) : c);
        }
        return out.toString();
    }

    private static String quoted(String text) {
        return '"' + text.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    /**
     * The {@code namespace:id} ItemsAdder gave this item: the pair it writes
     * at the root of the item's own data.
     */
    static Optional<String> itemsAdderId(String components) {
        Map<String, String> tag = compound(compound(components(components).get(CUSTOM_DATA)).get(ITEMS_ADDER));
        String namespace = tag.get("namespace");
        String id = tag.get("id");
        return namespace == null || id == null
                ? Optional.empty() : Optional.of(unquoted(namespace) + ":" + unquoted(id));
    }

    /**
     * {@code fresh} (a new item of ours) with what happened to {@code old}
     * put on it, or empty when nothing had: then the new item is the answer as
     * it stands, and stacks with every other one.
     *
     * @param keepName      whether the old name says something ours does not
     * @param keepLore      the same, of the lore
     * @param maxDamage     how much wear the new item takes, 0 for none
     * @param formerKeys    the persistent data keys that were the old identity
     */
    static Optional<String> carry(String fresh, String old, boolean keepName, boolean keepLore,
                                  int maxDamage, Set<String> formerKeys) {
        Map<String, String> was = components(old);
        Map<String, String> now = components(fresh);
        boolean changed = false;
        for (Map.Entry<String, String> entry : was.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (value == null) {
                continue;
            }
            boolean keep = key.equals(NAME) ? keepName : key.equals(LORE) ? keepLore : KEPT.contains(key);
            // ItemsAdder has drawn armour with trims of its own, which are the
            // old look rather than something a player put on.
            if (key.equals(TRIM) && !value.contains("\"minecraft:")) {
                keep = false;
            }
            if (keep && !value.equals(now.get(key))) {
                now.put(key, value);
                changed = true;
            }
        }
        int damage = Math.min(number(was.get(DAMAGE)), maxDamage - 1);
        if (damage > 0) {
            now.put(DAMAGE, String.valueOf(damage));
            changed = true;
        }
        Map<String, String> data = othersData(was.get(CUSTOM_DATA), formerKeys);
        if (!data.isEmpty()) {
            now.put(CUSTOM_DATA, writeCompound(merged(data, compound(now.get(CUSTOM_DATA)))));
            changed = true;
        }
        return changed ? Optional.of(write(now)) : Optional.empty();
    }

    /**
     * An old item's data without what only named it. Anything else stays, the
     * old plugin's own included: a backpack's contents may be in there.
     */
    private static Map<String, String> othersData(String customData, Set<String> formerKeys) {
        Map<String, String> data = compound(customData);
        if (compound(data.get(ITEMS_ADDER)).keySet().equals(Set.of("namespace", "id"))) {
            data.remove(ITEMS_ADDER);
        }
        Map<String, String> persistent = compound(data.get(PERSISTENT));
        persistent.keySet().removeAll(formerKeys);
        if (persistent.isEmpty()) {
            data.remove(PERSISTENT);
        } else {
            data.put(PERSISTENT, writeCompound(persistent));
        }
        return data;
    }

    /** Two items' data in one, ours winning, each plugin's persistent keys side by side. */
    private static Map<String, String> merged(Map<String, String> old, Map<String, String> ours) {
        Map<String, String> out = new LinkedHashMap<>(old);
        out.putAll(ours);
        if (old.containsKey(PERSISTENT) && ours.containsKey(PERSISTENT)) {
            Map<String, String> both = new LinkedHashMap<>(compound(old.get(PERSISTENT)));
            both.putAll(compound(ours.get(PERSISTENT)));
            out.put(PERSISTENT, writeCompound(both));
        }
        return out;
    }

    private static int number(String value) {
        try {
            return value == null ? 0 : Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * Whether an old name or lore says something the new item does not: an
     * anvil's rename, another plugin's line. The words are compared and not
     * their colours, since the two plugins style one name differently.
     *
     * <p>One holding a private-use character is never kept: that is a picture
     * out of the old plugin's pack, and an empty box without it.
     */
    static boolean saysMore(List<String> old, List<String> ours) {
        List<String> was = words(old);
        return !was.isEmpty() && !was.equals(words(ours))
                && was.stream().noneMatch(line -> line.codePoints().anyMatch(
                        c -> Character.getType(c) == Character.PRIVATE_USE));
    }

    private static List<String> words(List<String> lines) {
        List<String> out = new ArrayList<>();
        for (String line : lines) {
            String bare = line.replaceAll("(?i)\u00a7[0-9a-fk-orx]", "").trim();
            if (!bare.isEmpty()) {
                out.add(bare);
            }
        }
        return out;
    }
}
