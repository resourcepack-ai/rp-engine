package ai.resourcepack.engine.core.serve;

import ai.resourcepack.engine.api.BuiltPack;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BundleRulesTest {

    private final List<String> warnings = new ArrayList<>();

    private BundleRules rules(String yaml) throws InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(yaml);
        return BundleRules.read(config.getConfigurationSection("bundles"), "main", warnings::add);
    }

    @Test
    void anEmptySectionIsTheDefaultBundleAlone() throws Exception {
        assertTrue(rules("bundles: {}\n").isEmpty());
        assertTrue(rules("other: 1\n").isEmpty());
        assertTrue(warnings.isEmpty());
    }

    @Test
    void worldsPermissionsBothAndNeither() throws Exception {
        BundleRules rules = rules("""
                bundles:
                  survival: {}
                  dungeon:
                    worlds: [Dungeon, "dungeon_*"]
                  vip:
                    permission: my.vip
                  vault:
                    worlds: spawn
                    permission: my.vip
                """);
        Set<String> vip = Set.of("my.vip");
        assertEquals(List.of("survival"), rules.wanted("spawn", node -> false));
        assertEquals(List.of("survival", "vip", "vault"), rules.wanted("spawn", vip::contains));
        assertEquals(List.of("survival", "dungeon"), rules.wanted("dungeon", node -> false));
        assertEquals(List.of("survival", "dungeon", "vip"), rules.wanted("DUNGEON_3", vip::contains));
        assertEquals(List.of("survival"), rules.wanted("old_dungeon", node -> false), "a name is the whole name");
        assertEquals(List.of("survival"), rules.wanted(null, null), "still connecting: only what everybody gets");
        assertEquals(List.of("survival", "dungeon", "vip", "vault"), rules.bundles());
        assertEquals(vip, rules.permissions());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void whatCannotBeMeantIsSaidAndLeftOut() throws Exception {
        BundleRules rules = rules("bundles:\n  main:\n    worlds: [a]\n  odd: true\n  none:\n    worlds: []\n  all:\n    worlds: [\"*\"]\n");
        assertEquals(List.of("all"), rules.bundles());
        assertEquals(List.of("all"), rules.wanted("anywhere", null));
        assertEquals(3, warnings.size(), warnings.toString());
    }

    @Test
    void changingWorldLeavesTheSharedPackAlone() {
        BuiltPack main = pack("main");
        BuiltPack rigs = pack("rpengine-rigs");
        BundleSessions sessions = new BundleSessions();
        UUID player = UUID.randomUUID();
        sessions.applied(player, ServerStack.of(List.of(main, pack("lobby")), rigs, null, null));

        BundleSessions.Delta delta = sessions.plan(player,
                ServerStack.of(List.of(main, pack("dungeon")), rigs, null, null));
        assertEquals(List.of("rpengine-rigs", "lobby"),
                delta.remove().stream().map(BundleSessions.Held::bundle).toList());
        assertEquals(List.of("dungeon", "rpengine-rigs"), delta.add().stream().map(BuiltPack::bundle).toList());
    }

    private static BuiltPack pack(String bundle) {
        return BuiltPack.of(bundle, Path.of(bundle + ".zip"), "a".repeat(40), 1, 1);
    }
}
