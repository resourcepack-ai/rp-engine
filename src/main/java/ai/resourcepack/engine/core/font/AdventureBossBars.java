package ai.resourcepack.engine.core.font;

import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.chat.ComponentSerializer;
import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Boss bars whose title is a component rather than a legacy string, through
 * Paper's Adventure API.
 *
 * <p><b>Why a boss bar needs this at all.</b> Bukkit's {@code BossBar} takes
 * its title as a legacy string, and legacy formatting has codes for colour and
 * none for a font. An overlay whose picture or negative-space characters live
 * in a font of their own (any overlay with a {@code font} other than the
 * default) loses that font on the way: the picture glyph is looked up in the
 * default font, which does not have it, so the picture is missing and every
 * shift character draws as a missing-glyph box, and with the shifts gone
 * every run after them lands in the wrong place. The action bar never had
 * this problem because it already takes components.
 *
 * <p>Adventure's boss bar takes a {@code Component}, which keeps fonts, so on
 * a server that has it the boss bar is sent exactly the components the action
 * bar is. A server without it (Spigot) keeps the legacy path, which is still
 * right for an overlay that needs no font.
 *
 * <p>Everything here is reflective. The engine compiles against Spigot so that
 * it runs on Spigot, and one class is not worth a second API on the classpath;
 * the price is that a renamed Paper method shows up as "not available" and
 * falls back to the legacy title rather than failing to compile. It is not a
 * {@code Feature}: Adventure is on Paper at every version the engine
 * supports and on Spigot at none, so there is no version floor to name.
 */
final class AdventureBossBars {

    private final Method deserialize;
    private final Object gson;
    private final Method create;
    private final Method rename;
    private final Method show;
    private final Method hide;
    private final Object white;
    private final Object progress;
    private final Method actionBar;
    private final Method fill;
    private final Class<?> colors;
    private final Class<?> overlays;
    private final Map<UUID, Object> bars = new ConcurrentHashMap<>();

    private AdventureBossBars(Method deserialize, Object gson, Method create, Method rename,
                              Method show, Method hide, Object white, Object progress, Method actionBar, Method fill,
                              Class<?> colors, Class<?> overlays) {
        this.fill = fill;
        this.colors = colors;
        this.overlays = overlays;
        this.actionBar = actionBar;
        this.deserialize = deserialize;
        this.gson = gson;
        this.create = create;
        this.rename = rename;
        this.show = show;
        this.hide = hide;
        this.white = white;
        this.progress = progress;
    }

    /** Adventure's boss bars, or empty on a server that has none. */
    static Optional<AdventureBossBars> find() {
        try {
            Class<?> component = Class.forName("net.kyori.adventure.text.Component");
            Class<?> bar = Class.forName("net.kyori.adventure.bossbar.BossBar");
            Class<?> color = Class.forName("net.kyori.adventure.bossbar.BossBar$Color");
            Class<?> overlay = Class.forName("net.kyori.adventure.bossbar.BossBar$Overlay");
            Class<?> audience = Class.forName("net.kyori.adventure.audience.Audience");
            Class<?> serializer = Class.forName(
                    "net.kyori.adventure.text.serializer.gson.GsonComponentSerializer");
            if (!audience.isAssignableFrom(Player.class)) {
                // Adventure on the classpath from some other plugin, on a
                // server whose players are not audiences. Nothing to show to.
                return Optional.empty();
            }
            Object gson = serializer.getMethod("gson").invoke(null);
            Method deserialize = serializer.getMethod("deserialize", Object.class);
            Method create = bar.getMethod("bossBar", component, float.class, color, overlay);
            Method rename = bar.getMethod("name", component);
            Method show = audience.getMethod("showBossBar", bar);
            Method hide = audience.getMethod("hideBossBar", bar);
            Object white = color.getField("WHITE").get(null);
            Object progress = overlay.getField("PROGRESS").get(null);
            Method actionBar = audience.getMethod("sendActionBar", component);
            return Optional.of(new AdventureBossBars(deserialize, gson, create, rename, show, hide, white, progress,
                    actionBar, bar.getMethod("progress", float.class), color, overlay));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return Optional.empty();
        }
    }

    /**
     * Puts this title on the player's boss bar, creating and showing the bar
     * the first time. False if Adventure refused, so the caller can fall back.
     *
     * <p>Progress zero, white, plain: the bar is a rendering surface here
     * rather than a meter, the same bar the legacy path draws.
     */
    boolean show(Player viewer, BaseComponent[] title) {
        return show(viewer, ComponentSerializer.toString(title));
    }

    /**
     * The same, from the title as JSON: the one format both component models
     * agree on exactly, fonts and hex colours included, and one that can carry
     * a field Spigot's components have no room for ({@code shadow_color}).
     */
    boolean show(Player viewer, String titleJson) {
        try {
            Object name = deserialize.invoke(gson, titleJson);
            Object bar = bars.get(viewer.getUniqueId());
            if (bar == null) {
                bar = create.invoke(null, name, 0f, white, progress);
                bars.put(viewer.getUniqueId(), bar);
                show.invoke(viewer, bar);
            } else {
                rename.invoke(bar, name);
            }
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return false;
        }
    }

    /**
     * Puts this line, as JSON, on the player's action bar. False if Adventure
     * refused, so the caller can send it the Spigot way instead.
     *
     * <p>Only for a line that needs something Spigot's components cannot say
     * (a run with its shadow off); every other action bar goes the Spigot way.
     */
    boolean actionBar(Player viewer, String json) {
        try {
            actionBar.invoke(viewer, deserialize.invoke(gson, json));
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return false;
        }
    }

    /** Whether this player has the overlays' bar on their screen. */
    boolean has(Player viewer) {
        return bars.containsKey(viewer.getUniqueId());
    }

    /** Takes this player's bar away, if they have one. */
    void clear(Player viewer) {
        Object bar = bars.remove(viewer.getUniqueId());
        if (bar == null) {
            return;
        }
        try {
            hide.invoke(viewer, bar);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            // A player who has left has no bar to hide; there is nothing else
            // this can fail on that a retry would fix.
        }
    }

    /**
     * A boss bar of its own, apart from the one {@link #show(Player, String)}
     * keeps for the overlays.
     *
     * @param color   a name of Bukkit's {@code BarColor}, which are Adventure's too
     * @param style   a name of Bukkit's {@code BarStyle}: {@code SOLID} or {@code SEGMENTED_10} and the rest
     * @param shadows whether pictures in its title keep their shadow
     */
    Optional<PlayerBossBar> make(String color, String style, boolean shadows) {
        try {
            String overlay = style.equals("SOLID") ? "PROGRESS" : style.replace("SEGMENTED_", "NOTCHED_");
            Object name = deserialize.invoke(gson, "{\"text\":\"\"}");
            Object bar = create.invoke(null, name, 1f, colors.getField(color).get(null),
                    overlays.getField(overlay).get(null));
            return Optional.of(new Titled(bar, shadows));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return Optional.empty();
        }
    }

    /** A boss bar whose title is components. */
    private final class Titled extends PlayerBossBar {

        private final Object bar;
        private final boolean shadows;

        Titled(Object bar, boolean shadows) {
            this.bar = bar;
            this.shadows = shadows;
        }

        @Override
        public void title(java.util.List<Part> parts) {
            try {
                rename.invoke(bar, deserialize.invoke(gson, json(parts, shadows)));
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                // A title this server will not read (a face from a newer game) leaves the last one up.
            }
        }

        @Override
        public void progress(double value) {
            call(fill, bar, (float) value);
        }

        @Override
        public void show(Player player) {
            call(show, player, bar);
        }

        @Override
        public void hide(Player player) {
            call(hide, player, bar);
        }

        private void call(Method method, Object on, Object with) {
            try {
                method.invoke(on, with);
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
                // A player who has left, or a server that is stopping: there is no screen to change.
            }
        }
    }
}
