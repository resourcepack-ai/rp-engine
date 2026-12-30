package ai.resourcepack.engine.core.dialog;

import ai.resourcepack.dialogruntime.DialogStamps;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.DialogInfo;
import ai.resourcepack.engine.api.DialogOpening;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * One opening of a dialog: what a plugin holds on to, so an answer that took a
 * while never lands on a dialog opened since. What a real server does with one
 * is {@code integration/folia}'s {@code --session dialogs}.
 */
class DialogOpeningTest {

    private static ContentId id(String text) {
        return ContentId.parse(text).orElseThrow();
    }

    private static final ContentId SHOP = id("shop:item");
    private static final ContentId LIST = id("shop:item.main-sort");
    private static final ContentId BY_HAND = id("shop:item.page-two");

    private final AtomicLong now = new AtomicLong(1_000_000);

    private final Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
            new Class<?>[]{Player.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> UUID.nameUUIDFromBytes("tester".getBytes());
                case "hasPermission", "isOnline" -> false;
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "getName", "toString" -> "Tester";
                default -> null;
            });

    private DialogsImpl dialogs;

    @BeforeEach
    void load() {
        dialogs = new DialogsImpl(new DialogDatapack(Logger.getAnonymousLogger(), Map.of(), x -> false), false);
        Map<ContentId, DialogInfo> catalogue = new LinkedHashMap<>();
        for (ContentId id : List.of(SHOP, LIST, BY_HAND)) {
            catalogue.put(id, DialogInfo.authored(id, "{\"type\":\"minecraft:notice\"}", "item", Map.of("sort", List.of("a", "b"))));
        }
        dialogs.replace(catalogue);
        dialogs.clock(now::get);
    }

    private DialogOpening shown(ContentId id, Map<String, String> values, boolean followed) {
        dialogs.remember(player, new DialogsImpl.Shown(id, values), followed);
        return dialogs.opening(player).orElseThrow();
    }

    @Test
    void theSameDialogOpenedAgainIsAnotherOpening() {
        DialogOpening sword = shown(SHOP, Map.of("item", "sword"), false);
        assertTrue(sword.isCurrent());

        DialogOpening axe = shown(SHOP, Map.of("item", "axe"), false);

        assertFalse(sword.isCurrent());
        assertTrue(axe.isCurrent());
        assertNotEquals(sword.id(), axe.id());
        assertEquals(Optional.empty(), sword.page());
        assertFalse(sword.refresh(Map.of("item", "late")));
        assertFalse(sword.replace(SHOP, Map.of()));
        assertFalse(sword.close());
        assertTrue(axe.isCurrent(), "a stale one closes nothing");
    }

    @Test
    void drawingItAgainStaysInItAndCounts() {
        DialogOpening opening = shown(SHOP, Map.of("item", "sword"), false);
        assertEquals(1, opening.revision());

        assertEquals(opening, shown(LIST, Map.of("item", "sword"), true));

        assertEquals(2, opening.revision());
        assertEquals(SHOP, opening.dialog());
        assertEquals(Optional.of(LIST), opening.page());
        assertEquals(Optional.of("sort"), opening.openDropdown());
        shown(BY_HAND, Map.of(), true);
        assertEquals(Optional.empty(), opening.openDropdown(), "a page that only looks like a list");
    }

    @Test
    void itEndsWithTheDialog() {
        DialogOpening opening = shown(SHOP, Map.of(), false);
        assertTrue(opening.close());
        assertFalse(opening.isCurrent());

        DialogOpening forgotten = shown(SHOP, Map.of(), false);
        now.addAndGet(DialogsImpl.SHOWN_FOR_MILLIS + 1);
        assertFalse(forgotten.isCurrent());
        assertEquals(Optional.empty(), dialogs.opening(player));
    }

    @Test
    void aLateClickIsToldFromOneInTheDialogOnTheScreen() {
        DialogOpening sword = shown(SHOP, Map.of(), false);
        DialogStamps.Click late = new DialogStamps.Click("/rp var sort a", sword.id(), 1);
        assertFalse(dialogs.fromAnotherOpening(player, late));

        shown(SHOP, Map.of(), false);

        assertTrue(dialogs.fromAnotherOpening(player, late));
        assertFalse(dialogs.fromAnotherOpening(player, DialogStamps.read("/rp var sort a")), "one that does not say is taken");
        // Closed since: the command is left to say there is no dialog.
        dialogs.close(player);
        assertFalse(dialogs.fromAnotherOpening(player, late));
    }

    @Test
    void aClickOnAnEarlierDrawingIsOutdated() {
        DialogOpening opening = shown(SHOP, Map.of(), false);
        dialogs.noteClick(player, new DialogStamps.Click("/rp var sort a", opening.id(), 1));
        assertFalse(dialogs.clickedOutdated(player, "/rp var sort a"));

        shown(SHOP, Map.of(), true);

        assertTrue(dialogs.clickedOutdated(player, "/rp var sort a"));
        dialogs.noteClick(player, DialogStamps.read("/buy sword"));
        assertFalse(dialogs.clickedOutdated(player, "/buy sword"), "nothing to tell by");
    }

    @Test
    void changesGoOverTheValuesWhateverTheirCase() {
        Map<String, String> gone = new HashMap<>();
        gone.put("price", null);
        gone.put("ITEM", "axe");
        assertEquals(Map.of("ITEM", "axe", "count", "3"),
                DialogsImpl.changed(Map.of("item", "sword", "price", "10", "count", "3"), gone));
    }
}
