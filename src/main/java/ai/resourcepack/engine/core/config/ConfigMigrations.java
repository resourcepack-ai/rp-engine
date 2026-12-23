package ai.resourcepack.engine.core.config;

import ai.resourcepack.engine.core.Messages;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Brings a server's config.yml up to date with this version of the plugin.
 *
 * <p>Bukkit writes config.yml once, on first start, and never again, so a
 * setting added in a later release is invisible to everybody who installed an
 * earlier one: it works, at its default, and nothing in their file says it
 * exists. Each change that needs more than a default is therefore a
 * {@link Migration} here, numbered, and the file records the last one it has
 * had in {@code config-version}.
 *
 * <p>Migrations edit the file as TEXT rather than loading and saving it as
 * YAML, because a YAML round trip drops the owner's comments, blank lines and
 * key order, and an owner who opens their config to find it rewritten stops
 * trusting the plugin with it. Each one is small and anchored on something
 * that cannot be mistaken (a top-level key), and adds rather than rewrites.
 * The file as it was is kept beside it, once per migration run.
 *
 * <p><strong>Adding one:</strong> append a {@link Migration} to
 * {@link #MIGRATIONS} with the next number, and set {@code config-version} in
 * the default config.yml to that number, so a new install starts with
 * nothing to do. Never renumber or remove one: a server two releases behind
 * needs every step in between.
 */
public final class ConfigMigrations {

    /** One step: the message that says what it does, for the console, and the edit. */
    public record Migration(int version, String summary, Edit edit) {
    }

    /** Text in, text out. {@code parsed} is the same text read as YAML, without defaults. */
    @FunctionalInterface
    public interface Edit {
        String apply(String text, YamlConfiguration parsed);
    }

    static final List<Migration> MIGRATIONS = List.of(
            new Migration(1, "console.config.host-mode-added", ConfigMigrations::hostMode),
            new Migration(2, "console.config.shaders-merge-added",
                    ConfigMigrations::shaderMerge),
            new Migration(3, "console.config.chat-text-effects-added",
                    ConfigMigrations::chatTextEffects),
            new Migration(4, "console.config.vfx-max-sprites-added",
                    ConfigMigrations::vfxMaxSprites),
            new Migration(5, "console.config.host-fallback-on-download-failure-added",
                    ConfigMigrations::hostFallback),
            new Migration(6, "console.config.send-added",
                    ConfigMigrations::send),
            new Migration(7, "console.config.pack-packsquash-added",
                    ConfigMigrations::packSquash),
            new Migration(8, "console.config.pack-merge-added",
                    ConfigMigrations::packMerge),
            new Migration(9, "console.config.proxy-enabled-added",
                    ConfigMigrations::proxy),
            new Migration(10, "console.config.models-protection-check-added",
                    ConfigMigrations::protectionCheck),
            new Migration(11, "console.config.bedrock-export-added",
                    ConfigMigrations::bedrockExport),
            new Migration(12, "console.config.glyphs-first-added",
                    ConfigMigrations::glyphs),
            new Migration(13, "console.config.pack-fast-fonts-added",
                    ConfigMigrations::fastFonts),
            new Migration(14, "console.config.bundles-added",
                    ConfigMigrations::bundles),
            new Migration(15, "console.config.items-convert-old-items-added",
                    ConfigMigrations::convertOldItems)
    );

    /** The version a fully migrated file says it is at. */
    public static int latest() {
        return MIGRATIONS.get(MIGRATIONS.size() - 1).version();
    }

    private static final String VERSION_KEY = "config-version";
    private static final Pattern VERSION_LINE = Pattern.compile("(?m)^config-version:[^\\n]*\\n?");

    private ConfigMigrations() {
    }

    /**
     * Migrates the file at {@code file} in place, if it needs it.
     *
     * @param say told one line per migration applied
     * @return how many were applied
     */
    public static int run(Path file, Consumer<String> say) throws IOException {
        if (!Files.isRegularFile(file)) {
            return 0;
        }
        String before = Files.readString(file, StandardCharsets.UTF_8);
        Result result = migrate(before);
        if (result.applied().isEmpty()) {
            return 0;
        }
        Path backup = file.resolveSibling(file.getFileName() + ".v" + result.from() + ".bak");
        Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(file, result.text(), StandardCharsets.UTF_8);
        for (Migration migration : result.applied()) {
            say.accept(Messages.get(migration.summary()));
        }
        say.accept(Messages.get("console.config.config-yml-updated-from-version",
                "from", result.from(), "to", result.to(), "file", backup.getFileName()));
        return result.applied().size();
    }

    /** What {@link #migrate} did. */
    public record Result(String text, int from, int to, List<Migration> applied) {
    }

    /** The pure part of {@link #run}: the migrated text, and what it took. */
    public static Result migrate(String text) {
        int from = versionOf(text);
        String current = text.replace("\r\n", "\n");
        List<Migration> applied = new ArrayList<>();
        for (Migration migration : MIGRATIONS) {
            if (migration.version() <= from) {
                continue;
            }
            current = migration.edit().apply(current, parse(current));
            applied.add(migration);
        }
        if (applied.isEmpty()) {
            return new Result(text, from, from, applied);
        }
        int to = applied.get(applied.size() - 1).version();
        current = withVersion(current, to);
        if (text.contains("\r\n")) {
            current = current.replace("\n", "\r\n");
        }
        return new Result(current, from, to, applied);
    }

    static int versionOf(String text) {
        return parse(text).getInt(VERSION_KEY, 0);
    }

    private static YamlConfiguration parse(String text) {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(text);
        } catch (InvalidConfigurationException e) {
            // Broken YAML is the owner's to fix, and Bukkit says so when it
            // loads it. Nothing here edits what it cannot read.
            throw new IllegalArgumentException(Messages.get("console.config.config-yml-is-not-valid"), e);
        }
        return yaml;
    }

    /** Sets {@code config-version}, as the file's first key, after its leading comments. */
    private static String withVersion(String text, int version) {
        String line = VERSION_KEY + ": " + version + "\n";
        Matcher existing = VERSION_LINE.matcher(text);
        if (existing.find()) {
            return existing.replaceFirst(Matcher.quoteReplacement(line));
        }
        String[] lines = text.split("\n", -1);
        int at = 0;
        while (at < lines.length && (lines[at].startsWith("#") || lines[at].isBlank())) {
            at++;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < at; i++) {
            out.append(lines[i]).append('\n');
        }
        out.append("# Which of RP Engine's config updates this file has had. The plugin\n")
                .append("# sets it; leave it alone.\n")
                .append(line).append('\n');
        for (int i = at; i < lines.length; i++) {
            out.append(lines[i]);
            if (i < lines.length - 1) {
                out.append('\n');
            }
        }
        return out.toString();
    }

    // ---- the migrations ----------------------------------------------------

    /** What host.public-address said before anybody changed it. */
    static final String OLD_DEFAULT_ADDRESS = "http://127.0.0.1:8181";

    private static final String OLD_ENABLED_COMMENT =
            "  # Set false if you host the built zips yourself (a CDN, a web server) and\n"
            + "  # only want the plugin to build them.\n";

    /**
     * 1: {@code host.mode}. Set to what the file already meant, which is what
     * the plugin assumes for a file without it: hosting off is {@code none}, a
     * typed-in address is somebody's own port, and the untouched default (which
     * only ever worked on the server's own machine) becomes {@code upload}.
     * The old {@code enabled} line is taken out with it, since mode now says
     * the same thing.
     */
    static String hostMode(String text, YamlConfiguration parsed) {
        if (parsed.contains("host.mode")) {
            return text;
        }
        String mode;
        if (!parsed.getBoolean("host.enabled", true)) {
            mode = "none";
        } else {
            String address = parsed.getString("host.public-address");
            mode = address != null && !address.equals(OLD_DEFAULT_ADDRESS) ? "own-port" : "upload";
        }
        String block = String.join("\n",
                "# How players download the packs this server builds:",
                "#   upload     uploaded to ResourcePack AI's free pack host, which",
                "#              players download from. Nothing to open or set up.",
                "#   same-port  served by this server on its Minecraft port. Not",
                "#              behind a proxy (Velocity, BungeeCord).",
                "#   own-port   served by this server on the port and address below,",
                "#              which you open and set yourself.",
                "#   none       built into the output folder, not served.",
                "# https://resourcepack.ai/docs/rp-engine/config#serving-the-pack",
                "mode: " + mode);

        Matcher host = Pattern.compile("(?m)^host:[ \\t]*(#[^\\n]*)?$").matcher(text);
        if (!host.find()) {
            // No host section at all: everything in it is at its default.
            String section = "\nhost:\n" + indent(block, "  ") + "\n";
            return text.endsWith("\n") ? text + section.substring(1) : text + section;
        }
        String indent = childIndent(text, host.end());
        String head = text.substring(0, host.end());
        String rest = text.startsWith("\n", host.end()) ? text.substring(host.end() + 1) : text.substring(host.end());
        // The host section is everything up to the next top-level key, and the
        // old switch is removed from there only: other sections have an
        // `enabled` of their own.
        Matcher next = Pattern.compile("(?m)^[^\\s#]").matcher(rest);
        int end = next.find() ? next.start() : rest.length();
        String section = rest.substring(0, end);
        section = section.replace(OLD_ENABLED_COMMENT.replace("  ", indent) + indent + "enabled: true\n", "");
        section = section.replaceFirst("(?m)^" + Pattern.quote(indent) + "enabled:[ \\t]*(true|false)[ \\t]*(\\n|$)", "");
        return head + "\n" + indent(block, indent) + "\n" + section + rest.substring(end);
    }

    /**
     * 2: {@code shaders.merge}, on, at the end of the file. Nothing a server had
     * before means anything for it, so a file that already has the section is
     * left alone and one that does not gets it as the default config has it.
     */
    static String shaderMerge(String text, YamlConfiguration parsed) {
        if (parsed.contains("shaders")) {
            return text;
        }
        String section = String.join("\n",
                "",
                "# Another plugin's pack can replace the same core shader as one of RP Engine's",
                "# (BetterHud and Studio's HUD shader objects both replace the text shader), and",
                "# a player's game keeps only one of the two: the one higher in their list.",
                "# With merge on, RP Engine combines its text shader with the other plugin's so",
                "# both draw, inside its own pack. The console says what was combined, and",
                "# anything that could not be, and why.",
                "# https://resourcepack.ai/docs/rp-engine/config#other-plugins-shaders",
                "shaders:",
                "  merge: true",
                "  # Also say it in chat to players with rpengine.shaders.notify (ops), when it",
                "  # happens and when they join. False keeps it to the console.",
                "  notify-players: true",
                "");
        return (text.endsWith("\n") || text.isEmpty() ? text : text + "\n") + section;
    }

    /**
     * 3: {@code chat.text-effects}, on, first under {@code chat:}. A file with
     * no chat section gets one holding only this; every other chat setting is
     * then at its default, as it already was.
     */
    static String chatTextEffects(String text, YamlConfiguration parsed) {
        if (parsed.contains("chat.text-effects")) {
            return text;
        }
        String block = String.join("\n",
                "# Typing <fx:fire>hello</fx> in chat draws \"hello\" in the Text Effect called",
                "# \"fire\", for anybody with rpengine.chat.effects.all (every effect) or",
                "# rpengine.chat.effects.<name> (that one). A tag somebody may not use stays as",
                "# typed. https://resourcepack.ai/docs/rp-engine/text-effects",
                "text-effects: true");
        Matcher chat = Pattern.compile("(?m)^chat:[ \t]*(#[^\n]*)?$").matcher(text);
        if (!chat.find()) {
            String section = "\nchat:\n" + indent(block, "  ") + "\n";
            return text.endsWith("\n") || text.isEmpty() ? text + section.substring(1) : text + section;
        }
        String indent = childIndent(text, chat.end());
        String rest = text.startsWith("\n", chat.end()) ? text.substring(chat.end() + 1) : text.substring(chat.end());
        return text.substring(0, chat.end()) + "\n" + indent(block, indent) + "\n" + rest;
    }

    static String vfxMaxSprites(String text, YamlConfiguration parsed) {
        if (parsed.contains("vfx.max-sprites")) {
            return text;
        }
        String block = String.join("\n",
                "# Every sprite of a VFX is a display entity, and this is how many may be",
                "# alive at once across the whole server. When a new effect would go over it,",
                "# the oldest effects playing end to make room, so a cast always plays. One",
                "# big effect is a couple of hundred. 0 for no limit.",
                "# https://resourcepack.ai/docs/rp-engine/vfx",
                "max-sprites: 4000");
        Matcher vfx = Pattern.compile("(?m)^vfx:[ \t]*(#[^\n]*)?$").matcher(text);
        if (!vfx.find()) {
            String section = "\nvfx:\n" + indent(block, "  ") + "\n";
            return text.endsWith("\n") || text.isEmpty() ? text + section.substring(1) : text + section;
        }
        String indent = childIndent(text, vfx.end());
        String rest = text.startsWith("\n", vfx.end()) ? text.substring(vfx.end() + 1) : text.substring(vfx.end());
        return text.substring(0, vfx.end()) + "\n" + indent(block, indent) + "\n" + rest;
    }

    /**
     * 5: {@code host.fallback-on-download-failure}, off, first under
     * {@code host:}. The port and address comments above it in older files
     * still say "own-port only"; this one says it uses them too.
     */
    static String hostFallback(String text, YamlConfiguration parsed) {
        if (parsed.contains("host.fallback-on-download-failure")) {
            return text;
        }
        String block = String.join("\n",
                "# upload only. Also serve the packs on port and public-address (as",
                "# own-port does), for a player whose game could not download one from the",
                "# pack host, and for everybody while an upload is failing. That port has to",
                "# be open and that address reachable, as for own-port. Read at startup.",
                "fallback-on-download-failure: false");
        Matcher host = Pattern.compile("(?m)^host:[ \t]*(#[^\n]*)?$").matcher(text);
        if (!host.find()) {
            String section = "\nhost:\n" + indent(block, "  ") + "\n";
            return text.endsWith("\n") || text.isEmpty() ? text + section.substring(1) : text + section;
        }
        String indent = childIndent(text, host.end());
        String rest = text.startsWith("\n", host.end()) ? text.substring(host.end() + 1) : text.substring(host.end());
        return text.substring(0, host.end()) + "\n" + indent(block, indent) + "\n" + rest;
    }

    /**
     * 6: {@code send:}, after {@code prompt:} where the file has one and at
     * the end where it does not. Every setting in it is at the default that
     * matches what the plugin did before it existed.
     */
    static String send(String text, YamlConfiguration parsed) {
        if (parsed.contains("send")) {
            return text;
        }
        String section = String.join("\n",
                "# When players are sent the packs.",
                "# https://resourcepack.ai/docs/rp-engine/config#sending-the-pack",
                "send:",
                "  # Send the packs while the player is still connecting, so they arrive in",
                "  # the world with them already loaded, rather than once they are in it.",
                "  # Paper 1.21.7 or newer; anywhere else they are sent on join instead. A",
                "  # big pack keeps the player on the loading screen until it has loaded.",
                "  # Read at startup.",
                "  before-join: false",
                "",
                "  # Send the packs when a player joins: everything, or with before-join on,",
                "  # only what did not arrive before it. false sends nothing at join, for a",
                "  # server that sends them itself.",
                "  on-join: true",
                "",
                "  # Send everybody online the new packs after /rp reload. false keeps what",
                "  # they have until they next join.",
                "  on-reload: true",
                "",
                "  # How long after joining the packs are sent, in ticks (20 a second). Does",
                "  # not apply to before-join.",
                "  delay: 0",
                "");
        Matcher prompt = Pattern.compile("(?m)^prompt:[ \t]*(#[^\n]*)?$").matcher(text);
        if (prompt.find()) {
            // The end of the prompt section: the next line that is not indented or blank.
            Matcher next = Pattern.compile("(?m)^[^\\s]").matcher(text);
            int end = next.find(prompt.end() + 1) ? next.start() : text.length();
            // Back over the blank lines before it, so one sits either side of the new section.
            String head = text.substring(0, end).replaceAll("\n+$", "\n");
            return head + "\n" + section + (end < text.length() ? "\n" : "") + text.substring(end);
        }
        return (text.endsWith("\n") || text.isEmpty() ? text + "\n" : text + "\n\n") + section;
    }

    /** 7: {@code pack.packsquash}, off, first under {@code pack:}. */
    static String packSquash(String text, YamlConfiguration parsed) {
        if (parsed.contains("pack.packsquash")) {
            return text;
        }
        String block = String.join("\n",
                "# Run each pack through PackSquash (https://packsquash.aylas.org/) before",
                "# players are sent it, for a smaller download. Download PackSquash for your",
                "# server's system and put it at executable (both paths are inside",
                "# plugins/RPEngine). Its options are in the options file, written for you",
                "# the first time; the defaults keep every texture RP Engine's shaders read",
                "# exact. A pack is only squashed again when it changes.",
                "packsquash:",
                "  enabled: false",
                "  executable: \"packsquash/packsquash\"",
                "  options: \"packsquash/packsquash.toml\"");
        Matcher pack = Pattern.compile("(?m)^pack:[ \t]*(#[^\n]*)?$").matcher(text);
        if (!pack.find()) {
            String section = "\npack:\n" + indent(block, "  ") + "\n";
            return text.endsWith("\n") || text.isEmpty() ? text + section.substring(1) : text + section;
        }
        String indent = childIndent(text, pack.end());
        String rest = text.startsWith("\n", pack.end()) ? text.substring(pack.end() + 1) : text.substring(pack.end());
        return text.substring(0, pack.end()) + "\n" + indent(block, indent) + "\n\n" + rest;
    }

    /** 8: {@code pack.merge}, empty, first under {@code pack:}. */
    static String packMerge(String text, YamlConfiguration parsed) {
        if (parsed.contains("pack.merge")) {
            return text;
        }
        String block = String.join("\n",
                "# Other resource packs to build into RP Engine's, so players are sent one",
                "# pack instead of one per plugin: the pack another plugin generates, or one",
                "# you downloaded. Each is a folder or a .zip, relative to the plugins folder.",
                "# Read again on every /rp reload. Turn off the other plugin's own sending,",
                "# or players get its pack twice. Where both ship the same file, your",
                "# content/ wins.",
                "# merge:",
                "#   - \"ModelEngine/resource pack\"",
                "#   - \"BetterHud/build.zip\"",
                "merge: []");
        Matcher pack = Pattern.compile("(?m)^pack:[ \t]*(#[^\n]*)?$").matcher(text);
        if (!pack.find()) {
            String section = "\npack:\n" + indent(block, "  ") + "\n";
            return text.endsWith("\n") || text.isEmpty() ? text + section.substring(1) : text + section;
        }
        String indent = childIndent(text, pack.end());
        String rest = text.startsWith("\n", pack.end()) ? text.substring(pack.end() + 1) : text.substring(pack.end());
        return text.substring(0, pack.end()) + "\n" + indent(block, indent) + "\n\n" + rest;
    }

    /** 9: {@code proxy:}, off, at the end of the file. */
    static String proxy(String text, YamlConfiguration parsed) {
        if (parsed.contains("proxy")) {
            return text;
        }
        String section = String.join("\n",
                "",
                "# Behind a Velocity proxy running RPE Proxy, the proxy sends players the",
                "# packs instead of this server: once when they join the network, and not again",
                "# when they switch servers unless the new server wants a different pack. It",
                "# can also serve the packs from the proxy's own port, so nothing else has to",
                "# be opened. Turn it on in every server behind the proxy that runs RP Engine.",
                "# A player whose connection does not run through RPE Proxy is sent the packs",
                "# by this server, as with it off. Read at startup.",
                "# https://resourcepack.ai/docs/rp-engine/proxy",
                "proxy:",
                "  enabled: false",
                "");
        return (text.endsWith("\n") || text.isEmpty() ? text : text + "\n") + section;
    }

    /**
     * 10: {@code models.protection-check}, off, first under {@code models:}.
     * Off because the question is a block event every plugin hears, loggers
     * and reward plugins included, so it is the owner's to turn on.
     */
    static String protectionCheck(String text, YamlConfiguration parsed) {
        if (parsed.contains("models.protection-check")) {
            return text;
        }
        String block = String.join("\n",
                "# Ask the server's protection plugins (GriefPrevention, Towny, Lands,",
                "# Residence, PlotSquared) before a player puts a model down or breaks one,",
                "# so nobody can furnish or strip a claim that is not theirs. It asks with a",
                "# block place or break event, which EVERY plugin hears: CoreProtect logs it",
                "# as a real block (and a rollback acts on it), and Jobs or mcMMO may pay for",
                "# it. Off by default for that reason. Read at startup.",
                "protection-check: false");
        Matcher models = Pattern.compile("(?m)^models:[ \t]*(#[^\n]*)?$").matcher(text);
        if (!models.find()) {
            String section = "\nmodels:\n" + indent(block, "  ") + "\n";
            return text.endsWith("\n") || text.isEmpty() ? text + section.substring(1) : text + section;
        }
        String indent = childIndent(text, models.end());
        String rest = text.startsWith("\n", models.end()) ? text.substring(models.end() + 1) : text.substring(models.end());
        return text.substring(0, models.end()) + "\n" + indent(block, indent) + "\n" + rest;
    }

    /** 11: {@code bedrock-export:}, off, at the end of the file. */
    static String bedrockExport(String text, YamlConfiguration parsed) {
        if (parsed.contains("bedrock-export")) {
            return text;
        }
        String section = String.join("\n",
                "",
                "# Geyser on the proxy rather than on this server? With Geyser on this server,",
                "# RP Engine hands it the Bedrock pack and the item mappings itself. A Geyser on",
                "# a proxy cannot be reached from here, so turn this on and RP Engine writes",
                "# both as files on every build: the .mcpack for Geyser's packs/ folder and the",
                "# item mappings for its custom_mappings/ folder. Copy them across (or point",
                "# these at Geyser's own folders when it shares the machine). Geyser reads new",
                "# item mappings only when it starts. Placed models are drawn for Bedrock",
                "# players only by a Geyser on this server. Paths are inside plugins/RPEngine",
                "# unless absolute. https://resourcepack.ai/docs/rp-engine/bedrock",
                "bedrock-export:",
                "  enabled: false",
                "  packs: \"bedrock-export/packs\"",
                "  mappings: \"bedrock-export/custom_mappings\"",
                "");
        return (text.endsWith("\n") || text.isEmpty() ? text : text + "\n") + section;
    }

    static String glyphs(String text, YamlConfiguration parsed) {
        if (parsed.contains("glyphs")) {
            return text;
        }
        String section = String.join("\n",
                "",
                "# Where icons, screens, HUDs and scoreboards start in the font: a character in",
                "# the Private Use Area, E000 to F8FF. Bedrock draws its own controller and",
                "# keyboard buttons at E000 to E1FF, so with Bedrock players (Geyser, here or on",
                "# the proxy) set this to E200 and those buttons stay theirs. Changing it moves",
                "# every icon to another character: anything that shows one by name or",
                "# placeholder follows, and a character somebody pasted somewhere does not.",
                "# https://resourcepack.ai/docs/rp-engine/icons",
                "glyphs:",
                "  first: \"E000\"",
                "");
        return (text.endsWith("\n") || text.isEmpty() ? text : text + "\n") + section;
    }

    /** 13: {@code pack.fast-fonts}, off, first under {@code pack:}. */
    static String fastFonts(String text, YamlConfiguration parsed) {
        if (parsed.contains("pack.fast-fonts")) {
            return text;
        }
        String block = String.join("\n", FAST_FONTS);
        Matcher pack = Pattern.compile("(?m)^pack:[ \t]*(#[^\n]*)?$").matcher(text);
        if (!pack.find()) {
            String section = "\npack:\n" + indent(block, "  ") + "\n";
            return text.endsWith("\n") || text.isEmpty() ? text + section.substring(1) : text + section;
        }
        String indent = childIndent(text, pack.end());
        String rest = text.startsWith("\n", pack.end()) ? text.substring(pack.end() + 1) : text.substring(pack.end());
        return text.substring(0, pack.end()) + "\n" + indent(block, indent) + "\n\n" + rest;
    }

    /** 14: {@code bundles}, empty, after {@code default-bundle}. */
    static String bundles(String text, YamlConfiguration parsed) {
        if (parsed.contains("bundles")) {
            return text;
        }
        String section = String.join("\n", BUNDLES) + "\n";
        Matcher after = Pattern.compile("(?m)^default-bundle:[^\n]*\n").matcher(text);
        if (after.find()) {
            return text.substring(0, after.end()) + "\n" + section + text.substring(after.end());
        }
        return (text.endsWith("\n") || text.isEmpty() ? text : text + "\n") + "\n" + section;
    }

    /** 15: {@code items.convert-old-items}, on. */
    static String convertOldItems(String text, YamlConfiguration parsed) {
        if (parsed.contains("items.convert-old-items")) {
            return text;
        }
        String block = String.join("\n", CONVERT_OLD_ITEMS);
        Matcher items = Pattern.compile("(?m)^items:[ \t]*(#[^\n]*)?$").matcher(text);
        if (!items.find()) {
            String section = "\nitems:\n" + indent(block, "  ") + "\n";
            return text.endsWith("\n") || text.isEmpty() ? text + section.substring(1) : text + section;
        }
        String indent = childIndent(text, items.end());
        String rest = text.startsWith("\n", items.end()) ? text.substring(items.end() + 1) : text.substring(items.end());
        return text.substring(0, items.end()) + "\n" + indent(block, indent) + "\n\n" + rest;
    }

    private static final String[] CONVERT_OLD_ITEMS = {
            "# Turn the ItemsAdder, Nexo and Oraxen items players already own into the ones",
            "# loaded from those plugins' files in content/: what they carry when they join,",
            "# a chest when it is opened, an item when it is picked up. Amount, enchantments,",
            "# wear, contents and a name given on an anvil are kept. An item is left alone",
            "# while the plugin it came from is still on the server, or when no pack here has",
            "# it. It cannot be undone, so back up the world and playerdata first.",
            "# /rp convert does it now for everybody online, with this on or off.",
            "# Minecraft 1.20.5 or newer.",
            "convert-old-items: true"
    };

    private static final String[] BUNDLES = {
            "# Bundles stacked on top of default-bundle, so everybody shares one pack and",
            "# only some players get the rest: in the worlds listed, with the permission, or",
            "# both when a bundle has both. A bundle with neither ({}) goes to everybody on",
            "# this server. When a player changes world only these are added or taken off;",
            "# the shared pack stays loaded. They stack in the order they are written, the",
            "# last on top. A world can use * (dungeon_*). Content goes into a bundle with",
            "# bundles: [dungeon] in its pack.yml. Minecraft 1.20.3 or newer.",
            "#   bundles:",
            "#     dungeon:",
            "#       worlds: [dungeon, \"dungeon_*\"]",
            "#     vip:",
            "#       permission: myserver.pack.vip",
            "# https://resourcepack.ai/docs/rp-engine/bundles",
            "bundles: {}"
    };

    private static final String[] FAST_FONTS = {
            "# Make the pack load faster on players' clients when it has many icons, HUDs",
            "# or screens: the game's own letters are put in front of them in the default",
            "# font, so the game stops asking every icon about every letter it has. On a",
            "# pack with a thousand icons that is seconds off every join, and nothing of",
            "# yours is drawn differently. Off by default because of one case: a second",
            "# resource pack, under this one, that redraws ordinary letters in its own",
            "# font/default.json loses them to the game's. Minecraft 1.20.2 and newer;",
            "# older clients read the font as before.",
            "fast-fonts: false"};

    /** The indentation of the first key under the section whose line ends at {@code from}. */
    private static String childIndent(String text, int from) {
        Matcher child = Pattern.compile("(?m)^([ \\t]+)[^\\s#]").matcher(text);
        if (child.find(from)) {
            return child.group(1);
        }
        return "  ";
    }

    private static String indent(String block, String indent) {
        StringBuilder out = new StringBuilder();
        for (String line : block.split("\n")) {
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(indent).append(line);
        }
        return out.toString();
    }
}
