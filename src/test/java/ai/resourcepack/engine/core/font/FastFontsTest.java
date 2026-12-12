package ai.resourcepack.engine.core.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** {@code pack.fast-fonts}: which providers go behind the game's own letters, and which may not. */
class FastFontsTest {

    private static String bitmap(String file, String chars) {
        return "{\"type\": \"bitmap\", \"file\": \"" + file + "\", \"height\": 8, \"ascent\": 7, \"chars\": [\""
                + chars + "\"]}";
    }

    private static final String SPACE = "{\"type\": \"space\", \"advances\": {\"\\uF900\": -1}}";

    private static int reference(List<String> providers) {
        for (int i = 0; i < providers.size(); i++) {
            if (providers.get(i).contains("minecraft:include/default")) {
                return i;
            }
        }
        return -1;
    }

    @Test
    void privateUseProvidersGoBehindTheGamesLetters() {
        String icon = bitmap("a:icon.png", "\\uE000\\u0000\\uE001");
        String plane = bitmap("a:plane.png", "\\uDB80\\uDC00");
        List<String> out = FontAssets.vanillaFirst(List.of(icon, plane, SPACE));
        assertEquals(6, out.size());
        // The space is not a Private Use Area character, so it stays in front.
        assertEquals(SPACE, out.get(0));
        assertTrue(out.get(1).contains("minecraft:include/space"));
        assertTrue(out.get(2).contains("\"uniform\": false"));
        assertTrue(out.get(3).contains("minecraft:include/unifont"));
        assertEquals(List.of(icon, plane), out.subList(4, 6));
    }

    @Test
    void aProviderDrawingAnOrdinaryLetterStaysInFront() {
        String letter = bitmap("a:letter.png", "A\\uE005");
        String icon = bitmap("a:icon.png", "\\uE000");
        List<String> out = FontAssets.vanillaFirst(List.of(icon, letter));
        assertTrue(out.indexOf(letter) < reference(out));
        assertTrue(out.indexOf(icon) > reference(out));
    }

    @Test
    void aProviderKeepsBeatingALaterOneThatStaysInFront() {
        // first wins U+E005 today; moving it behind letter would hand the character over.
        String first = bitmap("a:first.png", "\\uE005");
        String chained = bitmap("a:chained.png", "\\uE006");
        String link = bitmap("a:link.png", "\\uE006\\uE005");
        String letter = bitmap("a:letter.png", "A\\uE005");
        String icon = bitmap("a:icon.png", "\\uE000");
        List<String> out = FontAssets.vanillaFirst(List.of(chained, first, link, letter, icon));
        int reference = reference(out);
        assertEquals(List.of(chained, first, link, letter), out.subList(0, reference - 1));
        assertTrue(out.indexOf(icon) > reference);
    }

    @Test
    void nothingBeforeAProviderItCannotReadMoves() {
        String icon = bitmap("a:icon.png", "\\uE000");
        String ttf = "{\"type\": \"ttf\", \"file\": \"a:font.ttf\"}";
        String after = bitmap("a:after.png", "\\uE001");
        List<String> out = FontAssets.vanillaFirst(List.of(icon, ttf, after));
        assertEquals(List.of(icon, ttf), out.subList(0, 2));
        assertEquals(after, out.get(out.size() - 1));
        assertNull(FontAssets.vanillaFirst(List.of(icon, ttf)));
    }

    @Test
    void nothingToMoveIsNoSecondFile() {
        assertNull(FontAssets.vanillaFirst(List.of(SPACE, bitmap("a:letter.png", "A"))));
    }
}
