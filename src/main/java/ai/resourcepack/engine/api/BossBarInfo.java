package ai.resourcepack.engine.api;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A boss bar: a line of text at the top of the screen with a bar under it, as
 * a pack wrote it.
 *
 * <p>The text and the progress are as written, placeholders and colour codes
 * included; what a player sees is those filled in for them, which is why none
 * of it is here.
 */
public final class BossBarInfo {

    private final ContentId id;
    private final String text;
    private final String progress;
    private final String color;
    private final String style;
    private final boolean bar;
    private final int update;
    private final boolean automatic;
    private final List<String> worlds;
    private final String permission;
    private final int priority;

    private BossBarInfo(ContentId id, String text, String progress, String color, String style, boolean bar,
                        int update, boolean automatic, List<String> worlds, String permission, int priority) {
        this.id = id;
        this.text = text;
        this.progress = progress;
        this.color = color;
        this.style = style;
        this.bar = bar;
        this.update = update;
        this.automatic = automatic;
        this.worlds = worlds;
        this.permission = permission;
        this.priority = priority;
    }

    /** Engine internal; built by the boss bar loader. */
    public static BossBarInfo of(ContentId id, String text, String progress, String color, String style,
                                 boolean bar, int update, boolean automatic, List<String> worlds,
                                 String permission, int priority) {
        return new BossBarInfo(Objects.requireNonNull(id, "id"), text == null ? "" : text,
                progress == null || progress.isBlank() ? "1" : progress.trim(),
                Objects.requireNonNull(color, "color"), Objects.requireNonNull(style, "style"), bar,
                Math.max(1, update), automatic, List.copyOf(worlds),
                permission == null || permission.isBlank() ? null : permission.trim(), priority);
    }

    /** Its id. */
    public ContentId id() {
        return id;
    }

    /**
     * The text above the bar, as written. One with several boxes has them all
     * here, two spaces apart, and one that takes turns has the first.
     */
    public String text() {
        return text;
    }

    /**
     * How full the bar is, as written: a number from 0 to 1, a percentage
     * ({@code 75%}) or a fraction ({@code {health}/{health_max}}), any of
     * which may hold placeholders.
     */
    public String progress() {
        return progress;
    }

    /** The bar's colour, a name of Bukkit's {@code BarColor}: {@code PINK}, {@code WHITE} and the rest. */
    public String color() {
        return color;
    }

    /** The bar's notches, a name of Bukkit's {@code BarStyle}: {@code SOLID}, {@code SEGMENTED_10} and the rest. */
    public String style() {
        return style;
    }

    /**
     * Whether the bar itself is drawn. False is the text alone: the pack
     * blanks the white bar's art, and this one is sent white.
     */
    public boolean bar() {
        return bar;
    }

    /** How often it is filled in again for each player, in ticks. */
    public int update() {
        return update;
    }

    /**
     * Whether players are shown it without anybody asking: in its
     * {@link #worlds}, with its {@link #permission}. One that is not is shown
     * only by {@link BossBars#show} or {@code /rp bossbar show}.
     */
    public boolean automatic() {
        return automatic;
    }

    /** The worlds it is shown in by itself. Empty means every world. */
    public List<String> worlds() {
        return worlds;
    }

    /** The permission a player needs to be shown it by itself, if it asks for one. */
    public Optional<String> permission() {
        return Optional.ofNullable(permission);
    }

    /** Where it sits among a player's boss bars: the higher is nearer the top. */
    public int priority() {
        return priority;
    }

    @Override
    public String toString() {
        return id.toString();
    }
}
