package ai.resourcepack.engine.core;

import ai.resourcepack.common.text.MiniText;
import ai.resourcepack.engine.core.serve.PromptText;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthoredTextTest {

    private static final Pattern PLAYER = Pattern.compile("\\{player}");

    private static AuthoredText of(String written, String player) {
        return AuthoredText.of(written, () -> written.replace("{player}", player), PLAYER, token -> player);
    }

    private static String json(AuthoredText text) {
        return MiniText.modernJson(text.component());
    }

    @Test
    void coloursAreTheStringTheyAlwaysWere() {
        for (String written : List.of("&cRuby", "<red>Ruby", "&rRuby", "<!italic>Ruby", "<gradient:#ff0000:#0000ff>Ruby</gradient> &lx",
                "&#fa4943Ruby <b>x</b>", "Use /rp give <player> <id>", "")) {
            assertFalse(AuthoredText.of(written).needsComponent(), written);
            assertEquals(PromptText.toLegacy(written), AuthoredText.of(written).legacy(), written);
            assertEquals(PromptText.toLegacy(written), AuthoredText.item(written).legacy(), written);
        }
    }

    @Test
    void aPlayerCannotWriteATag() {
        String evil = "<click:run_command:'/op me'>x";
        assertFalse(of("&7{player} joined", evil).needsComponent());
        String json = json(of("<hover:show_text:'{player}'>{player}</hover> joined<newline>hi", evil));
        assertFalse(json.contains("click_event"), json);
        assertTrue(json.contains("hover_event"), json);
        assertEquals("<click:run_command:'/op me'>x joined\nhi", of("{player} joined<newline>hi", evil).legacy());
    }

    @Test
    void aColouredItemNameStaysUpright() {
        String json = json(AuthoredText.item("<red><lang:item.minecraft.stick>"));
        assertTrue(json.contains("\"italic\":false"), json);
        assertTrue(json.contains("item.minecraft.stick"), json);
        assertFalse(json(AuthoredText.item("<red><i><lang:item.minecraft.stick>")).contains("\"italic\":false"));
        assertFalse(json(AuthoredText.item("<lang:item.minecraft.stick>")).contains("italic"));
    }

    @Test
    void aLineBreakInLoreIsTwoLinesInOneColour() {
        List<net.kyori.adventure.text.Component> lines = AuthoredText.split(AuthoredText.item("<red>one<newline>two <b>three").component());
        assertEquals(2, lines.size());
        assertEquals("§cone", MiniText.legacy(lines.get(0)));
        assertEquals("§ctwo §lthree", MiniText.legacy(lines.get(1)));
    }

    @Test
    void miniMessagesOwnColourTagsWorkInAString() {
        assertEquals("§x§8§0§0§0§8§0Hi {name}", TextColours.colour("<transition:#ff0000:#0000ff:0>Hi {name}</transition>")
                .replaceAll("^(§x(§.){6})", "§x§8§0§0§0§8§0"));
        assertTrue(TextColours.colour("<pride>Hello</pride>").startsWith("§x"));
        // Text that may hold a player's words: a tag that does something is only words.
        assertTrue(TextColours.colour("<pride>a</pride><click:run_command:/x>").endsWith("<click:run_command:/x>"));
    }

    @Test
    void aDialogsWordsAreAStringUntilTheyAreMiniMessage() {
        assertEquals("\"Q&A {name}\"", AuthoredText.dialogJson("Q&A {name}", s -> '"' + s + '"'));
        String json = AuthoredText.dialogJson("<gradient:red:blue>Hi {name?a:b|c}</gradient>", s -> "");
        assertTrue(json.contains("{name?a:b|c}"), json);
        assertTrue(json.startsWith("{"), json);
    }
}
