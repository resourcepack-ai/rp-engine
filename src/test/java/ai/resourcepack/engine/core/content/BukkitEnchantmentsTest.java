package ai.resourcepack.engine.core.content;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BukkitEnchantmentsTest {

    @Test
    void theOldNamesAreTheGamesOwn() {
        assertEquals("sharpness", BukkitEnchantments.vanilla("DAMAGE_ALL"));
        assertEquals("unbreaking", BukkitEnchantments.vanilla("durability"));
        assertEquals("luck_of_the_sea", BukkitEnchantments.vanilla("LUCK"));
        assertEquals("knockback", BukkitEnchantments.vanilla("KNOCKBACK"));
        assertEquals("sharpness", BukkitEnchantments.vanilla("sharpness"));
    }

    /** Another plugin's own enchantment that happens to share an old name. */
    @Test
    void aNamespacedNameIsLeftAsWritten() {
        assertEquals("other:durability", BukkitEnchantments.vanilla("other:durability"));
    }
}
