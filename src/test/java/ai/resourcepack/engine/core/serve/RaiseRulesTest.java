package ai.resourcepack.engine.core.serve;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RaiseRulesTest {

    private final UUID player = UUID.randomUUID();
    private final UUID theirs = UUID.randomUUID();
    private final RaiseRules rules = new RaiseRules();

    @Test
    void aPackSentOnEveryWorldChangeIsAnsweredEveryTime() {
        long now = 1_000;
        for (int i = 0; i < 50; i++) {
            assertTrue(rules.allows(player, theirs, now), "time " + i);
            rules.raised(player, now);
            rules.heard(player, now + 900);
            now += 8_000;
        }
    }

    @Test
    void aPluginThatAnswersOursWithItsOwnGetsTheLastWord() {
        long now = 1_000;
        int raised = 0;
        while (rules.allows(player, theirs, now) && raised < 100) {
            raised++;
            rules.raised(player, now);
            // However long the client takes, theirs comes straight after ours loads.
            rules.heard(player, now + 20_000);
            now += 20_500;
        }
        assertTrue(raised <= 3, "raised " + raised + " times");
        assertFalse(rules.allows(player, theirs, now));
    }

    @Test
    void afterTheLastWordAnUnrelatedSendIsAnsweredAgain() {
        rules.raised(player, 1_000);
        for (int i = 0; i < 5; i++) {
            rules.allows(player, theirs, 1_500);
        }
        assertTrue(rules.allows(player, theirs, 60_000));
    }

    @Test
    void twoOtherPluginsSendingTogetherAreBothAnswered() {
        assertTrue(rules.allows(player, theirs, 1_000));
        rules.raised(player, 1_050);
        assertTrue(rules.allows(player, UUID.randomUUID(), 1_200));
    }
}
