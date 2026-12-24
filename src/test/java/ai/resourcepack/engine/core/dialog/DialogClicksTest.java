package ai.resourcepack.engine.core.dialog;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DialogClicksTest {

    @Test
    void aClickSaysOurNameWhenItsAliasIsAnotherPlugins() {
        assertEquals("/rpengine:rpengine page studio:shop.two", DialogClicks.ours("/rp page studio:shop.two", Set.of("rpe")::contains));
        assertEquals("/rp page studio:shop.two", DialogClicks.ours("/rp page studio:shop.two", Set.of("rp")::contains));
        assertEquals("/rpg start", DialogClicks.ours("/rpg start", label -> false));
        assertEquals("/warp spawn", DialogClicks.ours("/warp spawn", label -> false));
    }
}
