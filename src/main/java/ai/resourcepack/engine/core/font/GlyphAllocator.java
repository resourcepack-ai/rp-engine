package ai.resourcepack.engine.core.font;

import ai.resourcepack.engine.api.ContentDefinition;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentKind;
import ai.resourcepack.engine.api.LoadReport;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.ToIntFunction;

/**
 * Hands out codepoints to everything that becomes a glyph.
 *
 * <p>Icons, GUI backgrounds and HUD overlays are the same mechanism wearing
 * three names: a picture declared in the font and drawn by putting its
 * character into a piece of text. They therefore share <strong>one</strong>
 * number line. Allocating per kind would hand the same codepoint to an icon and
 * a screen, and the failure is a chat message that draws a full-screen GUI
 * across somebody's view.
 *
 * <p>Order is by kind then id, both fixed, so the same content allocates
 * identically on every machine and every restart. See
 * {@link ai.resourcepack.engine.api.IconInfo#codepoint()} for why they are not
 * stable across content <em>changes</em>, and why that is the right trade.
 *
 * <p><strong>An animated icon takes a run of codepoints, one per
 * frame</strong>, and that is why icons come LAST. Screens and HUDs are always
 * one glyph each, so putting them first means their numbers never depend on
 * how many frames an icon has — and how many frames a GIF has is only known by
 * reading the GIF, which the overlay loader has no reason to do. Icons were
 * first until 2026-10-05; a codepoint was never promised to survive a content
 * change, so moving them broke nothing that followed the rules.
 */
public final class GlyphAllocator {

    /**
     * The Unicode Private Use Area: {@code U+E000} to {@code U+F8FF}.
     *
     * <p>6,400 glyphs, and the only range where one cannot collide with a real
     * character somebody might legitimately type.
     */
    public static final int FIRST_CODEPOINT = 0xE000;
    public static final int LAST_CODEPOINT = 0xF8FF;

    /**
     * Where numbering starts: {@link #FIRST_CODEPOINT} unless the owner moved
     * it ({@code glyphs.first} in config.yml), which is for Bedrock players.
     * Bedrock draws its own controller and keyboard buttons at U+E000 to
     * U+E1FF, and an icon of ours on those pages replaces them there.
     */
    private static volatile int start = FIRST_CODEPOINT;

    /** Sets where numbering starts, kept inside the Private Use Area. Read before every load. */
    public static void start(int codepoint) {
        start = Math.max(FIRST_CODEPOINT, Math.min(LAST_CODEPOINT, codepoint));
    }

    /** Where numbering starts. */
    public static int start() {
        return start;
    }

    /**
     * The bundle every player gets, when other bundles are stacked on it
     * ({@code bundles:} in config.yml); empty when there is only ever one.
     */
    private static volatile String shared = "";

    /**
     * Numbers the content of {@code bundle} by itself, from {@link #start()}
     * up, and everything else from the top of the area down.
     *
     * <p>On a network the shared bundle is built by every server beside
     * extras of its own. Numbered on one line, an extra pack's screen would
     * move every shared icon along, and the shared pack would be a different
     * file on each server, sent again at every switch. From opposite ends,
     * neither moves the other. Read before every load, like {@link #start(int)}.
     */
    public static void shared(String bundle) {
        shared = bundle == null ? "" : bundle;
    }

    /** Whether a namespace's content is numbered from the bottom: all of it, unless bundles stack. */
    private static java.util.function.Predicate<String> fromTheBottom(LoadReport loaded) {
        java.util.Set<String> extras = ai.resourcepack.engine.core.pack.Bundles.extras(loaded.packs(), shared);
        return namespace -> !extras.contains(namespace);
    }

    /** How many glyphs there is room for, from {@link #start()}. */
    public static int capacity() {
        return LAST_CODEPOINT - start + 1;
    }

    /**
     * {@code glyphs.first} as written: {@code E200}, {@code U+E200} or
     * {@code 0xE200}. Empty when it is not a character in the Private Use Area.
     */
    public static java.util.OptionalInt parseStart(String text) {
        if (text == null) {
            return java.util.OptionalInt.empty();
        }
        String hex = text.trim().replaceFirst("(?i)^(u\\+|0x|\\\\u)", "");
        try {
            int codepoint = Integer.parseInt(hex, 16);
            return codepoint >= FIRST_CODEPOINT && codepoint <= LAST_CODEPOINT
                    ? java.util.OptionalInt.of(codepoint) : java.util.OptionalInt.empty();
        } catch (NumberFormatException e) {
            return java.util.OptionalInt.empty();
        }
    }

    /** Every kind that becomes a picture in the font, in allocation order. */
    static final ContentKind[] GLYPH_KINDS = {ContentKind.SCREEN, ContentKind.HUD, ContentKind.SCOREBOARD,
        ContentKind.BOSS_BAR, ContentKind.FONT};

    /**
     * How many glyphs a scoreboard takes: the pieces of the panel behind it
     * (see {@code ScoreboardPanel}). The same for every scoreboard, with a
     * panel or without, so like a screen's or a HUD's its number depends on
     * nothing but which definitions exist, and it can go before the icons.
     */
    public static final int SCOREBOARD_GLYPHS = 10;

    private GlyphAllocator() {
    }

    /**
     * How many a definition takes, icons aside. A boss bar takes a run for
     * each background it writes and usually none: which it is can be read off
     * the definition alone, so it too can go before the icons.
     */
    private static int glyphs(ContentKind kind, ContentDefinition definition) {
        return kind == ContentKind.SCOREBOARD ? SCOREBOARD_GLYPHS
                : kind == ContentKind.BOSS_BAR
                ? ai.resourcepack.engine.core.bossbar.BossBarDefinitions.glyphs(definition) : 1;
    }

    /**
     * Every glyph-bearing id in {@code loaded}, mapped to its codepoint, with
     * every definition taking one glyph.
     *
     * <p>Right for screens and HUDs whatever the icons are, because they are
     * allocated first. Wrong for an animated icon, whose loader asks
     * {@link #allocate(LoadReport, ToIntFunction)} instead.
     */
    public static Map<ContentId, Integer> allocate(LoadReport loaded) {
        return allocate(loaded, definition -> 1);
    }

    /**
     * Every glyph-bearing id in {@code loaded}, mapped to its FIRST codepoint;
     * a definition that takes {@code n} glyphs owns that one and the
     * {@code n - 1} after it.
     *
     * <p>Includes ids whose definitions later turn out to be unusable. That
     * costs a codepoint out of six thousand and buys something worth more: a
     * broken definition does not shift every glyph after it, so fixing one
     * typo does not change what every other glyph resolves to.
     *
     * <p>A definition whose whole run does not fit is left out, rather than
     * given the codepoints that are left: half an animation would draw the
     * next glyph's picture as its later frames.
     */
    public static Map<ContentId, Integer> allocate(LoadReport loaded, ToIntFunction<ContentDefinition> glyphs) {
        if (loaded == null) {
            return Map.of();
        }
        Map<ContentId, Integer> allocated = new LinkedHashMap<>();
        // Characters a resource pack beside ours already draws in the default
        // font (a Studio pack's icons start at U+E000 too): one font holds
        // both, so a glyph of ours there would hide one of theirs.
        java.util.Set<Integer> taken = loaded.takenCodepoints();
        java.util.function.Predicate<String> fromTheBottom = fromTheBottom(loaded);
        int next = start;
        for (Map.Entry<ContentDefinition, Integer> entry : wanted(loaded, glyphs, fromTheBottom)) {
            int wanted = entry.getValue();
            next = free(next, wanted, taken);
            if (next + wanted - 1 > LAST_CODEPOINT) {
                return Map.copyOf(allocated);
            }
            allocated.put(entry.getKey().id(), next);
            next += wanted;
        }
        // The extras, downwards from the end. See shared(String).
        int last = LAST_CODEPOINT;
        for (Map.Entry<ContentDefinition, Integer> entry : wanted(loaded, glyphs, fromTheBottom.negate())) {
            int first = freeBelow(last, entry.getValue(), taken);
            if (first < next) {
                return Map.copyOf(allocated);
            }
            allocated.put(entry.getKey().id(), first);
            last = first - 1;
        }
        return Map.copyOf(allocated);
    }

    /** What takes a glyph, in allocation order, and how many each. */
    private static java.util.List<Map.Entry<ContentDefinition, Integer>> wanted(
            LoadReport loaded, ToIntFunction<ContentDefinition> glyphs, java.util.function.Predicate<String> namespaces) {
        java.util.List<Map.Entry<ContentDefinition, Integer>> out = new java.util.ArrayList<>();
        for (ContentKind kind : GLYPH_KINDS) {
            Map<ContentId, ContentDefinition> sorted = new TreeMap<>();
            for (ContentDefinition definition : loaded.definitions(kind)) {
                if (namespaces.test(definition.id().namespace())) {
                    sorted.put(definition.id(), definition);
                }
            }
            for (ContentDefinition definition : sorted.values()) {
                int wanted = kind == ContentKind.FONT ? Math.max(1, glyphs.applyAsInt(definition))
                        : glyphs(kind, definition);
                if (wanted > 0) {
                    out.add(Map.entry(definition, wanted));
                }
            }
        }
        return out;
    }

    /** The highest codepoint with {@code wanted} free ones from it up to {@code last}, or below the area if none. */
    private static int freeBelow(int last, int wanted, java.util.Set<Integer> taken) {
        int first = last - wanted + 1;
        for (int i = 0; i < wanted && first >= FIRST_CODEPOINT; i++) {
            if (taken.contains(first + i)) {
                first = first + i - wanted;
                i = -1;
            }
        }
        return first;
    }

    /** The first codepoint from {@code from} with {@code wanted} free ones in a row: an animation's frames are consecutive. */
    private static int free(int from, int wanted, java.util.Set<Integer> taken) {
        int start = from;
        for (int i = 0; i < wanted && start + i <= LAST_CODEPOINT; i++) {
            if (taken.contains(start + i)) {
                start += i + 1;
                i = -1;
            }
        }
        return start;
    }

    /** Whether {@code loaded} asks for more glyphs than there is room for, one each. */
    public static boolean overflows(LoadReport loaded) {
        if (loaded == null) {
            return false;
        }
        int wanted = 0;
        for (ContentKind kind : GLYPH_KINDS) {
            for (ContentDefinition definition : loaded.definitions(kind)) {
                wanted += glyphs(kind, definition);
            }
        }
        for (int codepoint : loaded.takenCodepoints()) {
            if (codepoint >= start && codepoint <= LAST_CODEPOINT) {
                wanted++;
            }
        }
        return wanted > capacity();
    }
}
