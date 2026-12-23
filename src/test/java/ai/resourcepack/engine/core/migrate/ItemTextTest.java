package ai.resourcepack.engine.core.migrate;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemTextTest {

    private static final Set<String> FORMER = Set.of("nexo:id", "itemsadder:id");
    private static final String FRESH = "[minecraft:custom_name={text:\"Ruby\"},minecraft:item_model=\"gems:ruby\","
            + "minecraft:custom_data={PublicBukkitValues:{\"rpengine:id\":\"gems:ruby\"}}]";
    private static final String PLAIN = "[minecraft:custom_model_data={floats:[10001.0f]},"
            + "minecraft:custom_name={text:\"Ruby\"},"
            + "minecraft:custom_data={itemsadder:{namespace:\"gems\",id:\"ruby\"}}]";

    private static Map<String, String> carried(String old, int maxDamage) {
        return ItemText.components(ItemText.carry(FRESH, old, false, false, maxDamage, FORMER).orElseThrow());
    }

    private static Map<String, String> dataOf(Map<String, String> components) {
        return ItemText.compound(components.get(ItemText.CUSTOM_DATA));
    }

    @Test
    void readsTheIdItemsAdderWrote() {
        assertEquals(Optional.of("gems:ruby"), ItemText.itemsAdderId(PLAIN));
        assertEquals(Optional.of("gems:ruby"), ItemText.itemsAdderId(
                "[custom_data={\"itemsadder\":{\"id\":'ruby',\"namespace\":\"gems\"}}]"));
        assertEquals(Optional.empty(), ItemText.itemsAdderId("[]"));
        assertEquals(Optional.empty(), ItemText.itemsAdderId("[!minecraft:custom_data]"));
    }

    /** Anybody can type this on an anvil, and it would make a ruby of a stone. */
    @Test
    void aNameIsNeverAnIdentity() {
        String typed = "itemsadder:{namespace:\\\"gems\\\",id:\\\"ruby\\\"}";
        assertEquals(Optional.empty(), ItemText.itemsAdderId("[minecraft:custom_name=\"" + typed + "\"]"));
        assertEquals(Optional.empty(), ItemText.itemsAdderId(
                "[minecraft:custom_data={note:\"x\\\"," + typed + "\"}]"));
        assertEquals(Optional.empty(), ItemText.itemsAdderId(
                "[minecraft:custom_data={deeper:{itemsadder:{namespace:\"gems\",id:\"ruby\"}}}]"));
    }

    /** Nothing happened to it, so it is the new item exactly and stacks with one. */
    @Test
    void anUntouchedItemCarriesNothing() {
        assertEquals(Optional.empty(), ItemText.carry(FRESH, PLAIN, false, false, 0, FORMER));
        assertEquals(Optional.empty(), ItemText.carry(FRESH,
                "[minecraft:custom_data={PublicBukkitValues:{\"nexo:id\":\"ruby\"}}]", false, false, 0, FORMER));
    }

    @Test
    void keepsWhatAPlayerDidAndNotTheOldLook() {
        Map<String, String> out = carried("[minecraft:enchantments={\"minecraft:sharpness\":5},"
                + "minecraft:repair_cost=3,minecraft:container=[{slot:0,item:{id:\"minecraft:dirt\",count:1}}],"
                + "minecraft:attribute_modifiers=[],minecraft:unbreakable={},"
                + "minecraft:custom_model_data={floats:[1.0f]},minecraft:item_model=\"old:thing\"]", 0);
        assertEquals("{\"minecraft:sharpness\":5}", out.get("minecraft:enchantments"));
        assertEquals("3", out.get("minecraft:repair_cost"));
        assertEquals("[{slot:0,item:{id:\"minecraft:dirt\",count:1}}]", out.get("minecraft:container"));
        assertEquals("\"gems:ruby\"", out.get("minecraft:item_model"));
        assertFalse(out.containsKey("minecraft:custom_model_data"));
        assertFalse(out.containsKey("minecraft:attribute_modifiers"));
        assertFalse(out.containsKey("minecraft:unbreakable"));
    }

    @Test
    void wearNeverBreaksTheNewItem() {
        assertEquals("40", carried("[minecraft:damage=40]", 100).get("minecraft:damage"));
        assertEquals("99", carried("[minecraft:damage=400]", 100).get("minecraft:damage"));
        assertEquals(Optional.empty(), ItemText.carry(FRESH, "[minecraft:damage=40]", false, false, 0, FORMER));
    }

    @Test
    void keepsAPlayersTrimAndNotItemsAddersOwn() {
        assertTrue(carried("[minecraft:trim={material:\"minecraft:gold\",pattern:\"minecraft:coast\"}]", 0)
                .containsKey("minecraft:trim"));
        assertEquals(Optional.empty(), ItemText.carry(FRESH,
                "[minecraft:trim={material:\"itemsadder:none\",pattern:\"itemsadder:mythril\"}]",
                false, false, 0, FORMER));
    }

    /** Another plugin's soulbinding, and whatever ItemsAdder kept beside its id. */
    @Test
    void nobodyElsesDataIsLost() {
        Map<String, String> out = carried("[minecraft:custom_data={itemsadder:{namespace:\"gems\",id:\"ruby\","
                + "storage:[1,2]},other:{a:1b},PublicBukkitValues:{\"nexo:id\":\"ruby\",\"souls:owner\":\"Ann\"}}]", 0);
        Map<String, String> data = dataOf(out);
        assertEquals("{a:1b}", data.get("other"));
        assertTrue(data.get("itemsadder").contains("storage:[1,2]"));
        Map<String, String> persistent = ItemText.compound(data.get(ItemText.PERSISTENT));
        assertEquals(Map.of("souls:owner", "\"Ann\"", "rpengine:id", "\"gems:ruby\""), persistent);
    }

    @Test
    void aNameIsKeptWhenAskedFor() {
        String old = "[minecraft:custom_name=\"Dad's, [ruby]\"]";
        assertEquals("\"Dad's, [ruby]\"", ItemText.components(
                ItemText.carry(FRESH, old, true, false, 0, FORMER).orElseThrow()).get(ItemText.NAME));
    }

    @Test
    void wordsAreComparedAndColoursAreNot() {
        String s = "\u00a7";
        assertFalse(ItemText.saysMore(List.of(s + "cRuby"), List.of(s + "x" + s + "f" + s + "f" + s + "0Ruby")));
        assertTrue(ItemText.saysMore(List.of("Dad's ruby"), List.of("Ruby")));
        assertFalse(ItemText.saysMore(List.of("\ue001 Ruby"), List.of("Ruby")));
        assertFalse(ItemText.saysMore(List.of(), List.of("Ruby")));
    }
}
