package ai.resourcepack.engine.core.config;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigMigrationsTest {

    @TempDir
    Path dir;

    private static String resource(String name) throws IOException {
        try (InputStream in = ConfigMigrationsTest.class.getResourceAsStream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static YamlConfiguration yaml(String text) throws InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return yaml;
    }

    @Test
    void theReleasedConfigGetsUploadAndKeepsEverythingElse() throws Exception {
        String old = resource("/config-migrations/0.2.12.yml");
        ConfigMigrations.Result result = ConfigMigrations.migrate(old);
        YamlConfiguration before = yaml(old);
        YamlConfiguration after = yaml(result.text());

        assertEquals(0, result.from());
        assertEquals(ConfigMigrations.latest(), result.to());
        assertEquals("upload", after.getString("host.mode"));
        assertEquals(ConfigMigrations.latest(), after.getInt("config-version"));
        assertFalse(after.contains("host.enabled"), "the old switch goes, mode says it now");
        assertFalse(result.text().contains("only want the plugin to build them"), "and its comment with it");
        // Every other setting, including the other sections' own `enabled`, is untouched.
        for (String key : before.getKeys(true)) {
            if (key.equals("host.enabled") || before.isConfigurationSection(key)) {
                continue;
            }
            assertEquals(before.get(key), after.get(key), key);
        }
        // And so is every comment the owner might have written.
        assertTrue(result.text().contains("# How a CLIENT reaches this server."));
    }

    @Test
    void anAddressSomebodyTypedInStaysOnItsOwnPort() throws Exception {
        String customer = "host:\n  port: 8165\n  public-address: \"http://45.92.216.104:8165\"\n  enabled: true\n";
        YamlConfiguration after = yaml(ConfigMigrations.migrate(customer).text());
        assertEquals("own-port", after.getString("host.mode"));
        assertEquals(8165, after.getInt("host.port"));
        assertEquals("http://45.92.216.104:8165", after.getString("host.public-address"));
    }

    @Test
    void hostingOffBecomesNone() throws Exception {
        String off = "host:\n  port: 8181\n  enabled: false\nchat:\n  enabled: true\n";
        YamlConfiguration after = yaml(ConfigMigrations.migrate(off).text());
        assertEquals("none", after.getString("host.mode"));
        assertFalse(after.contains("host.enabled"));
        assertTrue(after.getBoolean("chat.enabled"), "another section's enabled is not the host's");
    }

    @Test
    void aModeAlreadyThereIsLeftAlone() throws Exception {
        String text = "host:\n  mode: same-port\n  port: 8181\n";
        YamlConfiguration after = yaml(ConfigMigrations.migrate(text).text());
        assertEquals("same-port", after.getString("host.mode"));
        assertEquals(ConfigMigrations.latest(), after.getInt("config-version"));
    }

    @Test
    void itFollowsTheFilesOwnIndentation() throws Exception {
        String text = "host:\n    port: 8181\n    public-address: \"http://play.example.com:8181\"\nother: 1\n";
        String migrated = ConfigMigrations.migrate(text).text();
        assertTrue(migrated.contains("\n    mode: own-port\n"), migrated);
        assertEquals(1, yaml(migrated).getInt("other"));
    }

    @Test
    void anOlderFileGetsTheShaderMergeSwitchOn() throws Exception {
        YamlConfiguration after = yaml(ConfigMigrations.migrate(resource("/config-migrations/0.2.12.yml")).text());
        assertTrue(after.getBoolean("shaders.merge"));
        YamlConfiguration off = yaml(ConfigMigrations.migrate("config-version: 1\nshaders:\n  merge: false\n").text());
        assertFalse(off.getBoolean("shaders.merge"), "an owner's own choice stays");
    }

    @Test
    void anOlderFileGetsTheChatTextEffectsSwitchUnderChat() throws Exception {
        String migrated = ConfigMigrations.migrate(resource("/config-migrations/0.2.12.yml")).text();
        YamlConfiguration after = yaml(migrated);
        assertTrue(after.getBoolean("chat.text-effects"));
        // Beside the owner's own chat settings, not a second chat: section.
        assertEquals(1, migrated.split("(?m)^chat:", -1).length - 1, migrated);
        assertEquals("RPEngine", after.getString("chat.prefix"));
        YamlConfiguration none = yaml(ConfigMigrations.migrate("config-version: 2\nhost:\n  mode: none\n").text());
        assertTrue(none.getBoolean("chat.text-effects"));
        YamlConfiguration off = yaml(ConfigMigrations.migrate("config-version: 2\nchat:\n  text-effects: false\n").text());
        assertFalse(off.getBoolean("chat.text-effects"), "an owner's own choice stays");
    }

    @Test
    void noHostSectionGetsOne() throws Exception {
        YamlConfiguration after = yaml(ConfigMigrations.migrate("chat:\n  icons: true\n").text());
        assertEquals("upload", after.getString("host.mode"));
        assertTrue(after.getBoolean("chat.icons"));
    }

    @Test
    void windowsLineEndingsStayWindowsLineEndings() throws Exception {
        String text = "# mine\r\nhost:\r\n  port: 8181\r\n";
        String migrated = ConfigMigrations.migrate(text).text();
        assertFalse(migrated.replace("\r\n", "").contains("\n"), "a bare \\n crept in");
        assertEquals("upload", yaml(migrated).getString("host.mode"));
    }

    @Test
    void anUpToDateFileIsNotTouched() throws Exception {
        String current = resource("/config.yml");
        ConfigMigrations.Result result = ConfigMigrations.migrate(current);
        assertTrue(result.applied().isEmpty(), "the shipped config.yml must be at the latest version");
        assertEquals(current, result.text());
    }

    @Test
    void runningItTwiceDoesNothingTheSecondTime() throws Exception {
        Path file = dir.resolve("config.yml");
        Files.writeString(file, resource("/config-migrations/0.2.12.yml"));
        List<String> said = new ArrayList<>();
        assertEquals(ConfigMigrations.MIGRATIONS.size(), ConfigMigrations.run(file, said::add));
        assertTrue(Files.exists(dir.resolve("config.yml.v0.bak")));
        assertEquals(resource("/config-migrations/0.2.12.yml"), Files.readString(dir.resolve("config.yml.v0.bak")));
        String once = Files.readString(file);
        assertEquals(0, ConfigMigrations.run(file, said::add));
        assertEquals(once, Files.readString(file));
        assertEquals(ConfigMigrations.MIGRATIONS.size() + 1, said.size());
    }

    @Test
    void addsLocalFallbackDisabledByDefault() throws Exception {
        String old = "config-version: 3\nhost:\n  mode: upload\n";

        String migrated = ConfigMigrations.migrate(old).text();
        YamlConfiguration after = yaml(migrated);

        assertEquals(ConfigMigrations.latest(), after.getInt("config-version"));
        assertFalse(after.getBoolean("host.fallback-on-download-failure"));

        String enabled = "config-version: 3\nhost:\n"
                + "  fallback-on-download-failure: true\n";

        YamlConfiguration preserved =
                yaml(ConfigMigrations.migrate(enabled).text());

        assertTrue(preserved.getBoolean("host.fallback-on-download-failure"));
    }

    @Test
    void addsTheSendSectionAfterPromptWithTodaysBehaviour() throws Exception {
        String old = "config-version: 5\nprompt:\n  message: \"hi\"\n  force: true\n\n"
                + "# HUD overlays.\noverlays:\n  refresh-ticks: 30\n";

        String migrated = ConfigMigrations.migrate(old).text();
        YamlConfiguration after = yaml(migrated);

        assertEquals(ConfigMigrations.latest(), after.getInt("config-version"));
        assertFalse(after.getBoolean("send.before-join"));
        assertTrue(after.getBoolean("send.on-join"));
        assertTrue(after.getBoolean("send.on-reload"));
        assertEquals(0, after.getInt("send.delay"));
        assertEquals("hi", after.getString("prompt.message"));
        assertEquals(30, after.getInt("overlays.refresh-ticks"));
        assertTrue(migrated.indexOf("send:") > migrated.indexOf("force: true"));
        assertTrue(migrated.indexOf("send:") < migrated.indexOf("# HUD overlays."));
        assertTrue(migrated.contains("  delay: 0\n\n# HUD overlays."), migrated);

        String noPrompt = "config-version: 5\nhost:\n  mode: upload\n";
        assertTrue(yaml(ConfigMigrations.migrate(noPrompt).text()).getBoolean("send.on-join"));
    }

    @Test
    void addsTheProtectionCheckOffUnderModels() throws Exception {
        String old = "config-version: 9\nmodels:\n  seat-offset: 0.25\n\nvehicles:\n  seat-offset: 0.0\n";
        String migrated = ConfigMigrations.migrate(old).text();
        YamlConfiguration after = yaml(migrated);
        assertEquals(ConfigMigrations.latest(), after.getInt("config-version"));
        assertTrue(after.contains("models.protection-check"));
        assertFalse(after.getBoolean("models.protection-check"));
        assertEquals(0.25, after.getDouble("models.seat-offset"));
        assertTrue(after.contains("vehicles.seat-offset"));
        assertTrue(migrated.indexOf("protection-check") < migrated.indexOf("seat-offset: 0.25"), migrated);

        String on = "config-version: 9\nmodels:\n  protection-check: true\n";
        assertTrue(yaml(ConfigMigrations.migrate(on).text()).getBoolean("models.protection-check"));

        String none = "config-version: 9\nhost:\n  mode: upload\n";
        YamlConfiguration added = yaml(ConfigMigrations.migrate(none).text());
        assertTrue(added.contains("models.protection-check"));
        assertFalse(added.getBoolean("models.protection-check"));
    }

    @Test
    void addsTheBedrockExportOff() throws Exception {
        String old = "config-version: 10\nproxy:\n  enabled: true\n";
        YamlConfiguration after = yaml(ConfigMigrations.migrate(old).text());
        assertEquals(ConfigMigrations.latest(), after.getInt("config-version"));
        assertFalse(after.getBoolean("bedrock-export.enabled", true));
        assertEquals("bedrock-export/packs", after.getString("bedrock-export.packs"));
        assertEquals("bedrock-export/custom_mappings", after.getString("bedrock-export.mappings"));
        assertTrue(after.getBoolean("proxy.enabled"));

        String on = "config-version: 10\nbedrock-export:\n  enabled: true\n";
        assertTrue(yaml(ConfigMigrations.migrate(on).text()).getBoolean("bedrock-export.enabled"));
    }

    @Test
    void addsGlyphsFirstAtTheStartOfThePrivateUseArea() throws Exception {
        String old = "config-version: 11\nbedrock-export:\n  enabled: true\n";
        YamlConfiguration after = yaml(ConfigMigrations.migrate(old).text());
        assertEquals(ConfigMigrations.latest(), after.getInt("config-version"));
        assertEquals("E000", after.getString("glyphs.first"));
        assertTrue(after.getBoolean("bedrock-export.enabled"));

        String moved = "config-version: 11\nglyphs:\n  first: E200\n";
        assertEquals("E200", yaml(ConfigMigrations.migrate(moved).text()).getString("glyphs.first"));
    }

    @Test
    void addsPackSquashOffUnderPack() throws Exception {
        String old = "config-version: 6\npack:\n  description: \"Mine\"\n\nsync:\n  enabled: true\n";
        YamlConfiguration after = yaml(ConfigMigrations.migrate(old).text());
        assertEquals(ConfigMigrations.latest(), after.getInt("config-version"));
        assertFalse(after.getBoolean("pack.packsquash.enabled"));
        assertEquals("packsquash/packsquash", after.getString("pack.packsquash.executable"));
        assertEquals("Mine", after.getString("pack.description"));
        assertTrue(after.getBoolean("sync.enabled"));

        String noPack = "config-version: 6\nhost:\n  mode: upload\n";
        assertFalse(yaml(ConfigMigrations.migrate(noPack).text()).getBoolean("pack.packsquash.enabled", true));
    }

    @Test
    void fastFontsIsAddedOffUnderPack() throws Exception {
        YamlConfiguration after = yaml(ConfigMigrations.migrate(resource("/config-migrations/0.2.12.yml")).text());
        assertTrue(after.isSet("pack.fast-fonts"));
        assertFalse(after.getBoolean("pack.fast-fonts"));
        YamlConfiguration kept = yaml(ConfigMigrations.migrate(
                "config-version: 12\npack:\n  fast-fonts: true\n").text());
        assertTrue(kept.getBoolean("pack.fast-fonts"));
        YamlConfiguration none = yaml(ConfigMigrations.migrate("config-version: 12\nhost:\n  mode: none\n").text());
        assertFalse(none.getBoolean("pack.fast-fonts", true));
    }

    @Test
    void convertOldItemsIsAddedOnUnderItems() throws Exception {
        YamlConfiguration after = yaml(ConfigMigrations.migrate(
                "config-version: 14\nitems:\n  vanilla-recipes: true\n").text());
        assertTrue(after.getBoolean("items.convert-old-items"));
        assertTrue(after.getBoolean("items.vanilla-recipes"));
        YamlConfiguration kept = yaml(ConfigMigrations.migrate(
                "config-version: 14\nitems:\n  convert-old-items: false\n").text());
        assertFalse(kept.getBoolean("items.convert-old-items"));
        YamlConfiguration none = yaml(ConfigMigrations.migrate("config-version: 14\nhost:\n  mode: none\n").text());
        assertTrue(none.getBoolean("items.convert-old-items"));
    }

    @Test
    void bundlesIsAddedEmptyAfterTheDefaultBundle() throws Exception {
        String text = ConfigMigrations.migrate(resource("/config-migrations/0.2.12.yml")).text();
        assertTrue(yaml(text).isConfigurationSection("bundles"));
        assertTrue(yaml(text).getConfigurationSection("bundles").getKeys(false).isEmpty());
        assertTrue(text.indexOf("\nbundles:") > text.indexOf("\ndefault-bundle:"));
        YamlConfiguration kept = yaml(ConfigMigrations.migrate(
                "config-version: 13\nbundles:\n  dungeon:\n    worlds: [dungeon]\n").text());
        assertEquals(List.of("dungeon"), kept.getStringList("bundles.dungeon.worlds"));
    }
}
