package ai.resourcepack.engine.core.version;

import ai.resourcepack.engine.api.Feature;
import ai.resourcepack.engine.api.ItemEra;
import ai.resourcepack.engine.api.McVersion;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.pack.PackFormats;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * What this server can do, resolved once at startup and asked thereafter.
 *
 * <p>One object rather than static lookups, and one place that reads the
 * server's version, for two reasons. The first is that it can then be built
 * from a version string in a test, which is the only way a table of floors
 * spanning fifteen releases gets checked against anything. The second is that
 * a version resolved once cannot drift: a check that re-reads the server on
 * every call is a check that can answer differently in two places for reasons
 * nobody will find.
 *
 * <p><b>It also has to be able to say what it decided.</b> The failure this
 * whole package exists to prevent is silent: a server owner on 1.20.2 writes
 * {@code max_stack: 8}, nothing happens, nothing is logged, and the pack looks
 * broken for a reason that is nowhere. So {@link #report()} lists every
 * reduced capability with the sentence {@link Feature#without()} owes them,
 * and the engine says it at startup whether or not anybody asked.
 */
public final class Compatibility {

    private final McVersion version;
    private final Set<Feature> available;
    private final ItemEra itemEra;
    private final int packFormat;
    private final Integer configuredFormat;
    private final boolean formatGuessed;

    private Compatibility(McVersion version, Integer configuredFormat) {
        this.version = version;
        this.itemEra = ItemEra.on(version);

        Set<Feature> present = EnumSet.noneOf(Feature.class);
        for (Feature feature : Feature.values()) {
            if (feature.on(version)) {
                present.add(feature);
            }
        }
        this.available = present;

        Optional<Integer> known = PackFormats.forVersion(version);
        // A configured format that agrees with the table is not an override
        // of anything, and reporting it as one would greet every server
        // upgrading from a build where this key was mandatory with a line
        // about a decision they did not make. It becomes an override again by
        // itself, and says so, on the day their game version moves past it.
        this.configuredFormat = known.isPresent() && known.get().equals(configuredFormat)
                ? null
                : configuredFormat;
        if (this.configuredFormat != null) {
            this.packFormat = this.configuredFormat;
            this.formatGuessed = false;
        } else if (known.isPresent()) {
            this.packFormat = known.get();
            this.formatGuessed = false;
        } else {
            // A jar outlives the table compiled into it. Guessing the newest
            // known format is right far more often than it is wrong — formats
            // change on a minority of releases — and it degrades to a warning
            // the player sees rather than a pack that fails to build.
            this.packFormat = PackFormats.newestKnown();
            this.formatGuessed = true;
        }
    }

    /** For a known version, with an optional {@code config.yml} override. */
    public static Compatibility of(McVersion version, Integer configuredFormat) {
        return new Compatibility(version, configuredFormat);
    }

    /** For a known version, with no override. */
    public static Compatibility of(McVersion version) {
        return new Compatibility(version, null);
    }

    public McVersion version() {
        return version;
    }

    /** Whether the engine runs here at all; see {@link McVersion#OLDEST_SUPPORTED}. */
    public boolean supported() {
        return version.atLeast(McVersion.OLDEST_SUPPORTED);
    }

    public boolean has(Feature feature) {
        return available.contains(feature);
    }

    public ItemEra itemEra() {
        return itemEra;
    }

    /** The number written into {@code pack.mcmeta}. */
    public int packFormat() {
        return packFormat;
    }

    /** Whether {@link #packFormat()} is a guess because this release is newer than the table. */
    public boolean formatGuessed() {
        return formatGuessed;
    }

    /** Whether {@link #packFormat()} came from {@code config.yml} rather than the table. */
    public boolean formatOverridden() {
        return configuredFormat != null;
    }

    /** Every feature this server does not have, in declaration order. */
    public List<Feature> missing() {
        List<Feature> missing = new ArrayList<>();
        for (Feature feature : Feature.values()) {
            if (!available.contains(feature)) {
                missing.add(feature);
            }
        }
        return missing;
    }

    /**
     * The missing features a server owner should actually be told about.
     *
     * <p>Which is not all of them: see {@link Feature#visible()}. A report that
     * lists a difference the engine handled completely is a report with a line
     * on it that does not matter, and one of those teaches somebody the rest
     * do not either.
     */
    public List<Feature> reportable() {
        List<Feature> reportable = new ArrayList<>();
        for (Feature feature : missing()) {
            if (feature.visible()) {
                reportable.add(feature);
            }
        }
        return reportable;
    }

    /**
     * What to tell the server owner at startup, one line each.
     *
     * <p>Silent on a server that has everything — the overwhelming case, and
     * a plugin that prints a paragraph about capabilities nobody is missing
     * trains people to skip its output, including the day it matters.
     */
    public List<String> report() {
        List<String> lines = new ArrayList<>();
        if (formatOverridden()) {
            lines.add(Messages.get("console.version.pack-format-from-config-yml",
                    "pack-format", packFormat, "version", version));
        } else if (formatGuessed) {
            lines.add(Messages.get("console.version.minecraft-is-newer-than-this",
                    "version", version, "pack-format", packFormat,
                    "newest-known-version", PackFormats.newestKnownVersion()));
        }
        List<Feature> missing = reportable();
        if (missing.isEmpty()) {
            return lines;
        }
        lines.add(Messages.get("console.version.running-on-minecraft-so-feature",
                "version", version, "count", missing.size()));
        for (Feature feature : missing) {
            lines.add(Messages.get("console.version.needs",
                    "label", label(feature), "since", feature.since(), "without", without(feature)));
        }
        return lines;
    }

    /**
     * The server's own version string, e.g. {@code 1.21.8}.
     *
     * <p>{@code getBukkitVersion()} returns {@code "1.21.8-R0.1-SNAPSHOT"} and
     * is present on every implementation, unlike Paper's
     * {@code getMinecraftVersion()}. Kept as the one reader of it so the
     * version the engine gates on and the version it reports to studio's
     * distribution manifest can never be two different answers.
     */
    public static String readServerVersion() {
        return releaseOf(org.bukkit.Bukkit.getBukkitVersion());
    }

    /**
     * The release a server's version string names: its leading digits and
     * dots, so {@code "1.21.8-R0.1-SNAPSHOT"} is {@code 1.21.8} and Paper
     * 26.x's {@code "26.3.build.12-stable"} is {@code 26.3} rather than the
     * {@code 26.3.build.12} Studio cannot look up. What {@link McVersion#parse}
     * reads anyway, so the gate and the report still agree.
     */
    static String releaseOf(String raw) {
        if (raw == null) {
            return "";
        }
        int end = 0;
        while (end < raw.length() && (Character.isDigit(raw.charAt(end)) || raw.charAt(end) == '.')) {
            end++;
        }
        String out = raw.substring(0, end);
        while (out.endsWith(".")) {
            out = out.substring(0, out.length() - 1);
        }
        return out.isEmpty() ? raw : out;
    }

    /** What a feature is called, in the server's own wording. */
    public static String label(Feature feature) {
        return Messages.get(key(feature));
    }

    /** What a server without a feature gets instead, in its own wording. */
    public static String without(Feature feature) {
        return Messages.get(key(feature) + "-without");
    }

    private static String key(Feature feature) {
        return "console.features." + feature.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
    }
}
