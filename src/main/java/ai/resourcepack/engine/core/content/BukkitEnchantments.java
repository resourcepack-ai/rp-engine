package ai.resourcepack.engine.core.content;

import java.util.Locale;
import java.util.Map;

/**
 * The names Bukkit had for enchantments before it took the game's own, which
 * ItemsAdder's wiki still teaches ({@code ARROW_FIRE:1}) and older packs of
 * every plugin are full of. Only the ones that differ: {@code KNOCKBACK} is
 * {@code knockback} either way.
 */
final class BukkitEnchantments {

    private static final Map<String, String> VANILLA = Map.ofEntries(
            Map.entry("protection_environmental", "protection"),
            Map.entry("protection_fire", "fire_protection"),
            Map.entry("protection_fall", "feather_falling"),
            Map.entry("protection_explosions", "blast_protection"),
            Map.entry("protection_projectile", "projectile_protection"),
            Map.entry("oxygen", "respiration"),
            Map.entry("water_worker", "aqua_affinity"),
            Map.entry("damage_all", "sharpness"),
            Map.entry("damage_undead", "smite"),
            Map.entry("damage_arthropods", "bane_of_arthropods"),
            Map.entry("loot_bonus_mobs", "looting"),
            Map.entry("dig_speed", "efficiency"),
            Map.entry("durability", "unbreaking"),
            Map.entry("loot_bonus_blocks", "fortune"),
            Map.entry("arrow_damage", "power"),
            Map.entry("arrow_knockback", "punch"),
            Map.entry("arrow_fire", "flame"),
            Map.entry("arrow_infinite", "infinity"),
            Map.entry("luck", "luck_of_the_sea"));

    private BukkitEnchantments() {
    }

    /** {@code name} as the game knows it, lower case; one Bukkit never renamed comes back as written. */
    static String vanilla(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return VANILLA.getOrDefault(lower, lower);
    }
}
