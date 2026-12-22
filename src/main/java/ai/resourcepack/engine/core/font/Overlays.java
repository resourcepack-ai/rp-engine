package ai.resourcepack.engine.core.font;

import ai.resourcepack.dialogruntime.Placeholders;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.OverlayInfo;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Opens screens and draws HUD overlays. Internal.
 *
 * <p>Both are one line of text with a picture in it. What differs is where the
 * game happens to render that line.
 */
public final class Overlays {

    private volatile Map<ContentId, OverlayInfo> screens = Map.of();
    private volatile Map<ContentId, OverlayInfo> huds = Map.of();
    private final Map<UUID, BossBar> bars = new HashMap<>();
    /**
     * Component boss bars, where the server has them; null on Spigot. See
     * {@link #showBossBar} for why a boss bar wants them.
     */
    private final AdventureBossBars adventure = AdventureBossBars.find().orElse(null);
    /** See {@link #onBossBarAdded}. */
    private volatile java.util.function.Consumer<Player> bossBarAdded = viewer -> { };

    /**
     * Each player's own version of a pushed overlay. Null until told, which
     * shows the catalogue to everybody — what an engine with no sync wants.
     *
     * <p><b>A pushed overlay is not for the whole server.</b> Studio pushes a
     * pack to the player who asked for it; the rest are wearing whatever the
     * server itself serves, and the picture in an overlay is a glyph that only
     * exists in the pushed pack. So drawing one for them puts a row of
     * missing-glyph boxes over their hotbar for something they never asked to
     * see — and the manifest outlives the push, so after one sync every player
     * who ever joined got it, for good.
     *
     * <p><b>And it is not for everybody holding SOME pushed pack either.</b>
     * The gate used to be exactly that, and on a server where several people
     * sync it let the last push's always-on shader object onto every screen
     * that held any Studio pack, drawn out of glyphs from whichever pack each
     * of them happened to hold. So a pushed overlay is looked up per player,
     * in their own push: see {@code PushedPacks}.
     *
     * <p>The engine's own content is not gated: a server's own bundle is what
     * its players are already wearing, and a server owner who turns hosting off
     * has made that decision themselves.
     */
    private volatile PushedView pushedView;

    /** A player's own version of a pushed overlay. */
    public interface PushedView {

        /** Their push's screen of this id, or empty when their push has none or they hold no push. */
        Optional<OverlayInfo> screen(Player viewer, ContentId id);

        /** Their push's HUD of this id, on the same terms. */
        Optional<OverlayInfo> hud(Player viewer, ContentId id);
    }

    /**
     * Says how to find a player's own version of a pushed overlay. Set once at
     * start-up; null shows the catalogue to everybody.
     */
    public void pushedView(PushedView view) {
        this.pushedView = view;
    }

    /**
     * Whether this server's text components have {@code shadow_color}
     * (1.21.4's), so a HUD run marked {@code "shadow": false} can be sent
     * without its drop shadow. Off until the plugin says, which keeps every
     * shadow: a field an older codec does not know is not worth the risk.
     */
    private volatile boolean shadowColors;

    public void shadowColors(boolean available) {
        this.shadowColors = available;
    }

    /**
     * Whether this overlay should go out as JSON with some runs' shadows off:
     * the server can say so, Adventure can carry it, and some run asks.
     */
    private boolean dropsShadows(OverlayInfo info) {
        if (!shadowColors || adventure == null) {
            return false;
        }
        for (OverlayInfo.OverlayRun run : info.runs()) {
            if (!run.shadow()) {
                return true;
            }
        }
        return false;
    }

    /** Whether this player can see this overlay at all. See {@link #pushedView}. */
    /** Whether a player is on Bedrock (through Geyser). Set by the plugin when Geyser is there. */
    private volatile java.util.function.Predicate<java.util.UUID> bedrockViewer = id -> false;

    public void bedrockViewers(java.util.function.Predicate<java.util.UUID> isBedrock) {
        this.bedrockViewer = isBedrock == null ? id -> false : isBedrock;
    }

    private boolean onBedrock(Player viewer) {
        try {
            return bedrockViewer.test(viewer.getUniqueId());
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    /**
     * What a Bedrock player is shown in place of a HUD: its words, on the
     * action bar.
     *
     * <p>A HUD is a Java picture: a glyph a core shader draws, placed by
     * characters of negative space, none of which a Bedrock client has. Sent to
     * one as it is, the picture characters drew as boxes and the spaces (which
     * sit at U+F900, where Bedrock keeps CJK compatibility ideographs) drew as
     * Chinese characters across the screen. So a Bedrock player gets each
     * run's text, its values filled, with every character only our fonts
     * define taken out, and nothing at all when that leaves nothing. Bars are
     * left out: they are made of such characters entirely.
     */
    static String plainText(OverlayInfo info, java.util.Map<String, String> filled, Player viewer) {
        StringBuilder out = new StringBuilder();
        for (OverlayInfo.OverlayRun run : info.runs()) {
            if (run.bar() != null) {
                continue;
            }
            String words = withoutGlyphs(drawnRun(info, run, filled, viewer).text());
            if (ChatColor.stripColor(words).isBlank()) {
                continue;
            }
            if (out.length() > 0) {
                out.append(ChatColor.RESET).append("   ");
            }
            out.append(words);
        }
        return out.toString();
    }

    /** Text with the characters only a Java pack can draw taken out, and its spaces tidied. A face (Heads) goes too. */
    static String withoutGlyphs(String text) {
        text = Heads.flat(text);
        StringBuilder kept = new StringBuilder(text.length());
        text.codePoints().forEach(c -> {
            boolean ours = (c >= 0xE000 && c <= 0xF8FF)
                    || (c >= FontAssets.FIRST_SPACE_CODEPOINT && c < FontAssets.FIRST_SPACE_CODEPOINT + FontAssets.SPACE_STEPS)
                    || c >= 0xF0000;
            if (!ours) kept.appendCodePoint(c);
        });
        return kept.toString().replaceAll(" {2,}", " ").trim();
    }

    private boolean visible(Player viewer, OverlayInfo info) {
        PushedView view = pushedView;
        return !info.fromPushedPack() || view == null || view.hud(viewer, info.id()).isPresent();
    }

    /** Replaces both catalogues, as a reload does. */
    public void replace(Map<ContentId, OverlayInfo> loadedScreens, Map<ContentId, OverlayInfo> loadedHuds) {
        this.screens = loadedScreens == null ? Map.of() : Map.copyOf(loadedScreens);
        this.huds = loadedHuds == null ? Map.of() : Map.copyOf(loadedHuds);
    }

    private volatile Map<ContentId, ScreenHeads> screenHeads = Map.of();
    private volatile ScreenHeads.Faces faces = null;

    /**
     * The player heads on pushed screens. Only Studio packs have any: a head is
     * drawn from glyphs the pack build allocated. See {@link ScreenHeads}.
     */
    public void replaceHeads(Map<ContentId, ScreenHeads> loaded) {
        this.screenHeads = loaded == null ? Map.of() : Map.copyOf(loaded);
    }

    /** Where a viewer's face pixels come from. Unset, every head is left as the sheet drew it. */
    public void faces(ScreenHeads.Faces source) {
        this.faces = source;
    }

    /** Every screen id, sorted. */
    public Collection<ContentId> screenIds() {
        return sorted(screens);
    }

    /** Every HUD id, sorted. Shader objects included — see {@link #shaderIds()}. */
    public Collection<ContentId> hudIds() {
        return sorted(huds);
    }

    /**
     * The HUDs that are Studio shader objects, sorted. A subset of
     * {@link #hudIds()}, which the runtime still walks whole: to the engine a
     * shader object IS a HUD, and only the commands tell them apart.
     */
    public Collection<ContentId> shaderIds() {
        return hudIds().stream().filter(id -> huds.get(id).isShader()).toList();
    }

    /**
     * Whether this player would actually see this HUD if it were shown.
     *
     * <p>False for a pushed one they are not holding the pack of. Showing it
     * anyway is not an error — it is recorded and drawn nowhere — so a command
     * that wants to tell somebody why nothing appeared has to ask first.
     */
    public boolean canShow(Player viewer, ContentId id) {
        return viewer != null && hud(viewer, id).isPresent();
    }

    private static Collection<ContentId> sorted(Map<ContentId, OverlayInfo> from) {
        List<ContentId> ids = new ArrayList<>(from.keySet());
        ids.sort(ContentId::compareTo);
        return List.copyOf(ids);
    }

    /** What the pack said a screen is. */
    public Optional<OverlayInfo> screen(ContentId id) {
        return id == null ? Optional.empty() : Optional.ofNullable(screens.get(id));
    }

    /** What the pack said a HUD overlay is. */
    public Optional<OverlayInfo> hud(ContentId id) {
        return id == null ? Optional.empty() : Optional.ofNullable(huds.get(id));
    }

    /**
     * What a screen is for this player: the server's own as it is, and a
     * pushed one as their own push has it — empty if their push has none.
     */
    public Optional<OverlayInfo> screen(Player viewer, ContentId id) {
        Optional<OverlayInfo> found = screen(id);
        PushedView view = pushedView;
        if (found.isEmpty() || !found.get().fromPushedPack() || view == null) {
            return found;
        }
        return viewer == null ? Optional.empty() : view.screen(viewer, id);
    }

    /** What a HUD is for this player, on the terms {@link #screen(Player, ContentId)} gives. */
    public Optional<OverlayInfo> hud(Player viewer, ContentId id) {
        Optional<OverlayInfo> found = hud(id);
        PushedView view = pushedView;
        if (found.isEmpty() || !found.get().fromPushedPack() || view == null) {
            return found;
        }
        return viewer == null ? Optional.empty() : view.hud(viewer, id);
    }

    /**
     * Opens a screen for a player. Main thread only.
     *
     * @return the inventory, so a caller can fill its slots, or empty if there
     *         is no such screen
     */
    public Optional<Inventory> open(Player viewer, ContentId id) {
        Optional<OverlayInfo> found = screen(viewer, id);
        if (viewer == null || !viewer.isOnline() || found.isEmpty()) {
            return Optional.empty();
        }
        OverlayInfo info = found.get();
        String title = title(info);
        ScreenHeads heads = screenHeads.get(id);
        ScreenHeads.Faces source = faces;
        if (heads != null && source != null) {
            // The viewer's own face, in their own colours, over the Steve the
            // sheet carries in the same place.
            title = title + heads.draw(viewer.getUniqueId(), source);
        }
        Inventory inventory = create(info, title);
        if (inventory == null) {
            return Optional.empty();
        }
        viewer.openInventory(inventory);
        return Optional.of(inventory);
    }

    /** Draws a HUD overlay. Main thread only. */
    public boolean draw(Player viewer, ContentId id) {
        Optional<OverlayInfo> found = hud(viewer, id);
        if (viewer == null || !viewer.isOnline() || found.isEmpty()) {
            return false;
        }
        OverlayInfo info = found.get();
        if (!visible(viewer, info)) {
            // Not an error: the overlay exists, this player has no pack to draw
            // it out of. False is what lets /rp hud say so rather than report a
            // success nobody can see.
            return false;
        }
        if (onBedrock(viewer)) {
            send(viewer, info, java.util.Map.of());
            return true;
        }
        if (info.slot() == OverlayInfo.Slot.BOSS_BAR) {
            showBossBar(viewer, info, java.util.Map.of());
        } else {
            // ACTION_BAR, and it really is the action bar.
            //
            // **This used to be `viewer.sendMessage`, which is CHAT** — so an
            // overlay declared `action_bar` drew a full-screen picture into
            // somebody's chat log, and the javadoc on the enum promising it is
            // "redrawn while shown" had nothing redrawing it. Same call
            // `ActionRunner` and `VehicleRuntime.overhead` already use; Paper's
            // `Player#sendActionBar` is not available on the Spigot this
            // compiles against.
            viewer.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR, component(info));
        }
        return true;
    }

    /**
     * Draws one overlay for one player, with that player's values filled in.
     *
     * <p>What {@link OverlayRuntime}'s loop calls. Separate from {@link #draw}
     * because that one looks an id up and this one already has the info — and
     * because only this one knows about values.
     *
     * <p><b>Two components, not one.</b> The picture is a glyph in a font of
     * its own, drawn in a colour the pack's core shader matches on; the text is
     * ordinary words in the default font and an ordinary colour. One component
     * cannot be in two fonts, and drawing the text in the picture's colour
     * would run that shader object's shapes inside every letter — so they are
     * sent as two parts of one message.
     */
    public void send(Player viewer, OverlayInfo info, java.util.Map<String, String> values) {
        if (viewer == null || !viewer.isOnline() || info == null || !visible(viewer, info)) {
            return;
        }
        java.util.Map<String, String> filled = values == null ? java.util.Map.of() : values;
        if (onBedrock(viewer)) {
            clear(viewer);
            String plain = plainText(info, filled, viewer);
            // Nothing to say is said by sending nothing: an empty action bar
            // every redraw would wipe whatever else is on it, a plugin's own
            // message included.
            if (!plain.isEmpty()) {
                viewer.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR,
                        net.md_5.bungee.api.chat.TextComponent.fromLegacyText(plain));
            }
            return;
        }
        if (info.slot() == OverlayInfo.Slot.BOSS_BAR) {
            showBossBar(viewer, info, filled);
            return;
        }
        // Whatever was on the boss bar comes off. An overlay that changed slot
        // between two pushes would otherwise be drawn twice — once on the bar
        // nothing is updating any more, and once where it now lives.
        clear(viewer);
        sendActionBar(viewer, info, filled);
    }

    /**
     * Draws everything a player is wearing, in the order they put it on.
     *
     * <p>What {@link OverlayRuntime}'s loop calls. <b>Every boss-bar overlay is
     * drawn, together, on the one boss bar</b> (see {@link #showBossBars}), and
     * the most recently shown action-bar overlay is drawn on the action bar
     * beside them: the action bar takes one line, so there the last one shown
     * still wins and the rest wait underneath. Before 0.3.2 the last overlay
     * shown won outright, whichever surface it was on, so a second boss-bar
     * HUD took the first one off the screen.
     *
     * <p>A Bedrock player gets the words of the last one shown, as before: none
     * of the pictures exist on that client.
     */
    public void drawAll(Player viewer, java.util.List<OverlayInfo> worn, java.util.Map<String, String> values) {
        if (viewer == null || !viewer.isOnline() || worn == null) {
            return;
        }
        java.util.List<OverlayInfo> shown = new java.util.ArrayList<>();
        for (OverlayInfo info : worn) {
            if (info != null && visible(viewer, info)) {
                shown.add(info);
            }
        }
        if (shown.isEmpty()) {
            return;
        }
        java.util.Map<String, String> filled = values == null ? java.util.Map.of() : values;
        if (onBedrock(viewer)) {
            send(viewer, shown.get(shown.size() - 1), filled);
            return;
        }
        OverlayInfo action = null;
        java.util.List<OverlayInfo> boss = new java.util.ArrayList<>();
        for (OverlayInfo info : shown) {
            if (info.slot() == OverlayInfo.Slot.BOSS_BAR) {
                boss.add(info);
            } else {
                action = info;
            }
        }
        if (boss.isEmpty()) {
            clear(viewer);
        } else {
            boolean first = !onBossBar(viewer);
            showBossBars(viewer, boss, filled);
            if (first) {
                bossBarAdded.accept(viewer);
            }
        }
        if (action != null) {
            sendActionBar(viewer, action, filled);
            onActionBar.add(viewer.getUniqueId());
        } else if (onActionBar.remove(viewer.getUniqueId())) {
            // The action-bar overlay came off while a boss-bar one stayed:
            // wiped now rather than left to fade for three seconds, for the
            // reason OverlayRuntime.hide gives.
            viewer.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR, new TextComponent(""));
        }
    }

    /** Who {@link #drawAll} last drew an action-bar overlay for. */
    private final java.util.Set<java.util.UUID> onActionBar = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Several boss-bar overlays on the one boss bar, as one title.
     *
     * <p><b>One bar, not one bar each</b>, because the client stacks boss bars
     * about nineteen pixels apart and every shader object's pack is built to
     * find its picture on the FIRST bar's title row: a second bar would draw
     * every object on it nineteen pixels low, and the pack cannot tell which
     * row an object landed on. On one title they share the row and each
     * object's own branch in the pack moves it from there, exactly as when it
     * is alone.
     *
     * <p>Only overlays that say where their picture leaves the cursor can be
     * placed side by side ({@link OverlayInfo#positionsRuns()}, every Studio
     * shader object from a current Studio). When any worn one cannot, the
     * last one shown is drawn alone, as before.
     */
    private void showBossBars(Player viewer, java.util.List<OverlayInfo> boss, java.util.Map<String, String> filled) {
        OverlayInfo top = boss.get(boss.size() - 1);
        if (boss.size() == 1 || !boss.stream().allMatch(OverlayInfo::positionsRuns)) {
            putBossBar(viewer, top, filled);
            return;
        }
        int[] offsets = sharedOffsets(boss);
        int line = sharedWidth(boss);
        if (adventure != null) {
            com.google.gson.JsonArray extra = new com.google.gson.JsonArray();
            int cursor = 0;
            for (int i = 0; i < boss.size(); i++) {
                OverlayInfo info = boss.get(i);
                addShift(extra, info, offsets[i] - cursor);
                String json = dropsShadows(info)
                        ? composeJson(info, filled, viewer)
                        : withHeads(net.md_5.bungee.chat.ComponentSerializer.toString(compose(info, filled, viewer)));
                extra.add(asComponent(com.google.gson.JsonParser.parseString(json)));
                cursor = offsets[i] + info.advance();
            }
            addShift(extra, top, line - cursor);
            com.google.gson.JsonObject title = new com.google.gson.JsonObject();
            title.addProperty("text", "");
            title.add("extra", extra);
            if (adventure.show(viewer, title.toString())) {
                BossBar stale = bars.remove(viewer.getUniqueId());
                if (stale != null) {
                    stale.removeAll();
                }
                return;
            }
            adventure.clear(viewer);
        }
        BossBar bar = bars.computeIfAbsent(viewer.getUniqueId(),
                key -> Bukkit.createBossBar("", BarColor.WHITE, BarStyle.SOLID));
        bar.setTitle(Heads.flat(legacySharedLine(boss, filled, viewer)));
        bar.setProgress(0d);
        bar.addPlayer(viewer);
        bar.setVisible(true);
    }

    /** The shared line as a legacy string, for a server without component boss bars. */
    static String legacySharedLine(java.util.List<OverlayInfo> boss, java.util.Map<String, String> filled,
                                   Player viewer) {
        int[] offsets = sharedOffsets(boss);
        StringBuilder out = new StringBuilder();
        int cursor = 0;
        for (int i = 0; i < boss.size(); i++) {
            OverlayInfo info = boss.get(i);
            out.append(shiftTo(info, offsets[i] - cursor));
            out.append(legacyComposed(info, filled, viewer));
            cursor = offsets[i] + info.advance();
        }
        out.append(shiftTo(boss.get(boss.size() - 1), sharedWidth(boss) - cursor));
        return out.toString();
    }

    /**
     * How wide the shared line is: the widest overlay's advance.
     *
     * <p>The client centres a boss bar's title on the screen, and each shader
     * object's pack expects its picture where the client puts it when that
     * object's line is the only one. So the line is made exactly as wide as
     * its widest member and every member is set inside it where centring would
     * have put it alone. See {@link #sharedOffsets}.
     */
    static int sharedWidth(java.util.List<OverlayInfo> boss) {
        int widest = 0;
        for (OverlayInfo info : boss) {
            widest = Math.max(widest, info.advance());
        }
        return widest;
    }

    /**
     * Where each overlay starts on the shared line, from its left end.
     *
     * <p>The client starts a title of width {@code w} at
     * {@code screen / 2 - w / 2}, in integer pixels. An overlay of advance
     * {@code a} alone would start at {@code screen / 2 - a / 2}; on a line of
     * width {@code W} it starts at {@code screen / 2 - W / 2 + offset}. Equal
     * when {@code offset = W / 2 - a / 2}, the same integer halves, at every
     * screen width: so every object lands on the pixel it would have alone.
     */
    static int[] sharedOffsets(java.util.List<OverlayInfo> boss) {
        int line = sharedWidth(boss);
        int[] offsets = new int[boss.size()];
        for (int i = 0; i < offsets.length; i++) {
            offsets[i] = line / 2 - boss.get(i).advance() / 2;
        }
        return offsets;
    }

    /** A cursor move as a component in that overlay's font, added only when there is one. */
    private static void addShift(com.google.gson.JsonArray extra, OverlayInfo info, int pixels) {
        String move = shiftTo(info, pixels);
        if (move.isEmpty()) {
            return;
        }
        com.google.gson.JsonObject shift = new com.google.gson.JsonObject();
        shift.addProperty("text", move);
        if (!info.font().isEmpty()) {
            shift.addProperty("font", info.font());
        }
        extra.add(shift);
    }

    /** A serialised line as one component: an array becomes the extra of an empty one. */
    private static com.google.gson.JsonElement asComponent(com.google.gson.JsonElement json) {
        if (!json.isJsonArray()) {
            return json;
        }
        com.google.gson.JsonObject wrapped = new com.google.gson.JsonObject();
        wrapped.addProperty("text", "");
        wrapped.add("extra", json);
        return wrapped;
    }

    /** One overlay on the action bar, without touching the boss bar. */
    private void sendActionBar(Player viewer, OverlayInfo info, java.util.Map<String, String> filled) {
        // A run without its shadow needs a field Spigot's components cannot
        // carry, so that overlay goes through Adventure as JSON. Every other
        // overlay is sent exactly as before.
        if (dropsShadows(info) && adventure.actionBar(viewer, composeJson(info, filled, viewer))) {
            return;
        }
        BaseComponent[] parts = compose(info, filled, viewer);
        // A face (Heads) is a component Spigot's have no room for, so a line with one goes
        // through Adventure as JSON too, where there is Adventure.
        if (adventure != null && hasHeads(parts) && adventure.actionBar(viewer,
                withHeads(net.md_5.bungee.chat.ComponentSerializer.toString(parts)))) {
            return;
        }
        // Spigot's components have no face (Heads), so a face here is a space as wide.
        viewer.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR, flatHeads(parts));
    }

    /**
     * Puts an overlay on this player's boss bar.
     *
     * <p><b>Components where the server can take them, a legacy string where it
     * cannot.</b> Bukkit's boss bar takes a legacy string, and legacy formatting
     * has no code for a font. That is harmless for an overlay whose every
     * character is in the default font, and fatal for one that names a font of
     * its own: the picture glyph and the negative-space characters are then
     * looked up in the default font, the picture vanishes, each shift draws as
     * a missing-glyph box and nothing after it is where it was put. So where
     * Adventure is available (Paper) the bar is given exactly the components
     * the action bar is sent, fonts and all, and the legacy title is only the
     * fallback.
     */
    private void showBossBar(Player viewer, OverlayInfo info, java.util.Map<String, String> filled) {
        boolean first = !onBossBar(viewer);
        putBossBar(viewer, info, filled);
        if (first) {
            bossBarAdded.accept(viewer);
        }
    }

    private void putBossBar(Player viewer, OverlayInfo info, java.util.Map<String, String> filled) {
        if (adventure != null) {
            String title = dropsShadows(info)
                    ? composeJson(info, filled, viewer)
                    : withHeads(net.md_5.bungee.chat.ComponentSerializer.toString(compose(info, filled, viewer)));
            if (adventure.show(viewer, title)) {
                // A legacy bar left over from before (it cannot happen today,
                // but two bars drawing one overlay is the failure to rule out).
                BossBar stale = bars.remove(viewer.getUniqueId());
                if (stale != null) {
                    stale.removeAll();
                }
                return;
            }
            adventure.clear(viewer);
        }
        BossBar bar = bars.computeIfAbsent(viewer.getUniqueId(),
                key -> Bukkit.createBossBar("", BarColor.WHITE, BarStyle.SOLID));
        bar.setTitle(Heads.flat(legacyComposed(info, filled, viewer)));
        // Invisible bar, visible art: the bar itself is a rendering surface
        // here rather than a meter.
        bar.setProgress(0d);
        bar.addPlayer(viewer);
        bar.setVisible(true);
    }

    /**
     * The same composed run, as the legacy string a boss bar takes where the
     * server has no component boss bars (Spigot).
     *
     * <p>Walks the same cursor {@link #compose} does, over the same runs, and
     * differs in how it spells a colour ({@code §x} gives the exact RGB a
     * shader matches on) and in having no way to name a font. So it is right
     * for an overlay whose picture, shifts and runs are all in the default
     * font, and wrong for one that is not: everything that names a font is
     * drawn in the default one instead. {@link #showBossBar} uses it only when
     * components are not available.
     */
    static String legacyComposed(OverlayInfo info, java.util.Map<String, String> filled, Player viewer) {
        StringBuilder out = new StringBuilder(legacy(info));
        boolean placeOurselves = info.positionsRuns();
        int cursor = info.advance();
        Laid laid = laidOut(info, filled, viewer);
        for (int i = 0; i < info.runs().size(); i++) {
            OverlayInfo.OverlayRun run = info.runs().get(i);
            Drawn drawn = laid.drawn()[i];
            if (drawn.text().isEmpty()) {
                continue;
            }
            int start = laid.start(i, run, drawn);
            out.append(placeOurselves ? shiftTo(info, start - cursor) : run.shift());
            // A bar's fill can name its own colour — the mark for whichever
            // threshold the value fell under — and it wins over the run's,
            // which is the mark for the bar's base colour. Everything else
            // reports null and keeps what the pack wrote.
            String tint = drawn.colorOr(run.color());
            out.append(tint.isEmpty()
                    ? ChatColor.WHITE.toString()
                    : net.md_5.bungee.api.ChatColor.of(tint).toString());
            out.append(drawn.text());
            cursor = start + drawn.advance();
        }
        if (info.runs().isEmpty()) {
            String plain = OverlayRuntime.fill(info.text(), filled, viewer);
            if (!plain.isEmpty()) {
                out.append(ChatColor.RESET).append(' ').append(plain);
            }
        } else if (placeOurselves) {
            out.append(shiftTo(info, info.advance() - cursor));
        }
        return out.toString();
    }

    /**
     * Every run as drawn for one player, and where the containers put the ones
     * in a container. See {@link OverlayBoxes}.
     *
     * @param starts each run's start from its container, or null for none at all
     */
    private record Laid(Drawn[] drawn, Integer[] starts) {
        /** Where a run starts: its container's place for it, else its own x and alignment. */
        int start(int index, OverlayInfo.OverlayRun run, Drawn drawn) {
            Integer laid = starts == null ? null : starts[index];
            return laid != null ? laid : startOf(run, drawn.advance());
        }
    }

    /**
     * Every run drawn, then the containers laid out from what they came to,
     * each background rebuilt as wide as its container (or dropped with it).
     * An overlay with no containers is exactly the runs it always was.
     */
    static Laid laidOut(OverlayInfo info, java.util.Map<String, String> filled, Player viewer) {
        java.util.List<OverlayInfo.OverlayRun> runs = info.runs();
        Drawn[] drawn = new Drawn[runs.size()];
        for (int i = 0; i < drawn.length; i++) {
            drawn[i] = drawnRun(info, runs.get(i), filled, viewer);
        }
        if (info.boxes().isEmpty() || !info.positionsRuns()) {
            return new Laid(drawn, null);
        }
        int[] ink = new int[drawn.length];
        boolean[] shown = new boolean[drawn.length];
        for (int i = 0; i < drawn.length; i++) {
            shown[i] = !drawn[i].text().isEmpty();
            // A bar is assembled to exactly its pixels; anything else moves the
            // cursor one past its last glyph.
            ink[i] = runs.get(i).bar() != null ? drawn[i].advance() : Math.max(0, drawn[i].advance() - 1);
        }
        OverlayBoxes.Layout layout = OverlayBoxes.layout(info.boxes(), ink, shown);
        Integer[] starts = layout.starts();
        for (int b = 0; b < info.boxes().size(); b++) {
            int bg = info.boxes().get(b).background();
            if (bg < 0 || bg >= runs.size()) {
                continue;
            }
            OverlayInfo.OverlayRun.Bar rects = runs.get(bg).bar();
            if (!layout.shown()[b] || rects == null) {
                drawn[bg] = new Drawn("", 0, null);
                continue;
            }
            int width = layout.width()[b];
            drawn[bg] = new Drawn(strip(info, rects, width), width, null);
            starts[bg] = layout.left()[b];
        }
        return new Laid(drawn, starts);
    }

    /**
     * What one run actually says for one player, placeholders filled.
     *
     * <p>Two substitutions, in this order and not the other: which CHARACTER
     * this player draws (a head is their own face, and the pack baked one glyph
     * each), and then what the {@code {name}} placeholders in it come to. A head
     * carries no placeholders and a label carries no per-player character, so
     * the order is only a rule for the case that never happens — but a rule
     * beats finding out.
     */
    private static Drawn drawnRun(OverlayInfo info, OverlayInfo.OverlayRun run,
                                  java.util.Map<String, String> filled, Player viewer) {
        // A run whose condition fails is sent as nothing. Every run after it
        // is placed from its own x, so nothing else moves.
        if (!holds(run.when(), filled, viewer)) {
            return new Drawn("", 0, null);
        }
        String picked = stateMark(run, filled, viewer);
        if (run.bar() != null) {
            Drawn bar = barRun(info, run.bar(), filled, viewer);
            // A named state wins over the thresholds; only the fill has states.
            return picked == null ? bar : new Drawn(bar.text(), bar.advance(), picked);
        }
        String drawn = OverlayRuntime.fill(
                run.textFor(viewer == null ? null : viewer.getUniqueId()), filled, viewer);
        // A shader run's RGB is its positioning address. Legacy codes in a value
        // must not replace it or make half a label unpositioned.
        if (isRunMark(run.color())) {
            drawn = ChatColor.stripColor(drawn);
        }
        // The run's own figure when it has one, and a measurement otherwise.
        // A head's glyph is one the pack invented, and so is any picture the
        // author placed — no table of vanilla's widths can hold either, and
        // guessing puts every run after it in the wrong place.
        return new Drawn(drawn, run.advance() > 0 ? run.advance() : TextWidth.of(drawn), picked);
    }

    /**
     * Whether a run's condition holds for this player: Dialog Engine's
     * {@code if:} language over the overlay's values (what a plugin set, the
     * engine's own, then PlaceholderAPI). Empty always holds. One that cannot be
     * read does not, and is reported once.
     */
    public static boolean holds(String when, java.util.Map<String, String> filled, Player viewer) {
        if (when == null || when.isEmpty()) {
            return true;
        }
        return ai.resourcepack.dialogruntime.DialogConditions.test(when,
                name -> Placeholders.lookup(viewer, name, filled),
                permission -> viewer != null && viewer.hasPermission(permission));
    }

    /**
     * The MARK of the named colour this run is switched to, or null for its
     * own: the value its {@code state} placeholder names, matched without
     * regard to case. A value naming no state is the run's own colour, so an
     * unset value is the colour the author drew.
     */
    static String stateMark(OverlayInfo.OverlayRun run, java.util.Map<String, String> filled, Player viewer) {
        if (run.states().isEmpty() || run.state().isEmpty()) {
            return null;
        }
        String value = Placeholders.lookup(viewer, run.state(), filled).orElse("").trim();
        for (OverlayInfo.OverlayRun.State state : run.states()) {
            if (state.name().equalsIgnoreCase(value)) {
                return state.color();
            }
        }
        return null;
    }

    /**
     * What a run came to, and how far it moved the cursor.
     *
     * <p>One value rather than two calls, because for a bar the two answers come
     * out of the same arithmetic — measuring the assembled string afterwards
     * would mean re-deriving a number we had already worked out, against a
     * width table that has never heard of the glyphs in it.
     */
    private record Drawn(String text, int advance, String color) {
        /** The colour to draw it in: the bar's chosen shade, else the run's own. */
        String colorOr(String fallback) {
            return color == null || color.isEmpty() ? fallback : color;
        }
    }

    /**
     * One of a bar's two runs, assembled.
     *
     * <p>The background is always the full length; the fill is as long as the
     * value says. Both are built the same way: take the widest rectangle that
     * still fits, then a single left shift to close the pixel the font renderer
     * puts after every glyph, and repeat. Greedy over powers of two, so any
     * length is about a dozen characters rather than one per pixel.
     *
     * <p>A value nothing can answer reads as zero, which draws an empty bar. A
     * MAX nothing can answer reads as the bar's own length, so the bar becomes a
     * plain pixel gauge rather than dividing by zero.
     */
    private static Drawn barRun(OverlayInfo info, OverlayInfo.OverlayRun.Bar bar,
                                java.util.Map<String, String> filled, Player viewer) {
        // Its length can come from a value too: the rectangles are assembled
        // here every time, so a length is as free as a fill. Both runs read the
        // same value, so the background and the fill always agree.
        int total = (int) Math.round(Math.max(0d, Math.min(MAX_BAR_LENGTH,
                number(bar.length(), filled, viewer, bar.total()))));
        double fraction = 1d;
        if (bar.fill()) {
            double value = number(bar.value(), filled, viewer, 0d);
            double max = number(bar.max(), filled, viewer, total);
            fraction = max <= 0d ? 0d : Math.max(0d, Math.min(1d, value / max));
        }
        String color = bar.fill() ? shadeFor(bar, fraction, filled, viewer) : null;
        return bar.segments() > 0
                ? segmented(info, bar, total, fraction, color)
                : new Drawn(strip(info, bar, (int) Math.round(fraction * total)),
                        (int) Math.round(fraction * total), color);
    }

    /** The longest a bar's length may come out from a value, in pixels. Studio's MAX_BAR_WIDTH. */
    private static final double MAX_BAR_LENGTH = 512;

    /**
     * The colour a fill takes at this fraction, or null to keep the run's own.
     *
     * <p>The list is lowest threshold first and its last entry is the bar's own
     * colour at 1, so the first match is always the right one and there is no
     * fallback to disagree with it. Every value in it is a MARK the pack has
     * declared a vertex branch for — see {@link OverlayInfo.OverlayRun.Bar.Shade}.
     */
    private static String shadeFor(OverlayInfo.OverlayRun.Bar bar, double fraction,
                                   java.util.Map<String, String> filled, Player viewer) {
        for (OverlayInfo.OverlayRun.Bar.Shade shade : bar.colors()) {
            // A threshold can be moved per player: its value is a percentage.
            // The catch-all at 1 never carries one, so the list still ends in
            // a colour every fraction is under.
            double at = shade.atFrom().isEmpty()
                    ? shade.at()
                    : number(shade.atFrom(), filled, viewer, shade.at() * 100d) / 100d;
            if (fraction <= at) {
                return shade.color();
            }
        }
        return null;
    }

    /**
     * A run of rectangles that draws exactly {@code pixels} across.
     *
     * <p>Greedy from the widest, and every glyph followed by a one-pixel LEFT
     * shift: a bitmap glyph advances by its width plus the pixel the font
     * renderer puts between glyphs, and without closing that up a bar is a
     * dotted line.
     */
    private static String strip(OverlayInfo info, OverlayInfo.OverlayRun.Bar bar, int pixels) {
        StringBuilder out = new StringBuilder();
        int left = pixels;
        for (OverlayInfo.OverlayRun.Bar.Glyph glyph : bar.glyphs()) {
            while (glyph.px() > 0 && left >= glyph.px()) {
                out.append(glyph.character()).append(shiftTo(info, -1));
                left -= glyph.px();
            }
        }
        return out.toString();
    }

    /**
     * A bar drawn as discrete chunks rather than one strip.
     *
     * <p>Vanilla's own hearts and armour read this way, and a value out of ten
     * is easier to read as ten things than as a length. The chunks are the same
     * rectangles a solid bar is built from — what differs is that the fill
     * rounds UP to a whole chunk and each one is followed by a gap.
     *
     * <p>Rounds up rather than down so that any value above empty lights at
     * least one chunk: a bar showing nothing at 4% reads as broken, and the
     * whole point of chunks is that the last one going out is the warning.
     *
     * <p><b>The advance is the whole bar's, not the drawn part's.</b> Both runs
     * have to occupy the same width or the background and the fill would start
     * the cursor in different places and every run after them would move as the
     * value changed.
     */
    private static Drawn segmented(OverlayInfo info, OverlayInfo.OverlayRun.Bar bar, int total,
                                   double fraction, String color) {
        int count = Math.max(1, bar.segments());
        int gap = Math.max(0, bar.gap());
        // What is left for the chunks once the gaps between them are taken out.
        int chunk = Math.max(1, (total - gap * (count - 1)) / count);
        int lit = (int) Math.ceil(fraction * count - 1e-9);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lit; i++) {
            if (i > 0) {
                out.append(shiftTo(info, gap));
            }
            out.append(strip(info, bar, chunk));
        }
        return new Drawn(out.toString(), chunk * count + gap * (count - 1), color);
    }

    /**
     * A number out of a placeholder, or out of the text itself.
     *
     * <p>Both spellings are ordinary — a mana bar is out of a number somebody
     * chose and a health bar is out of {@code health_max}, which only the server
     * knows — so a name that parses as a number is used as one and everything
     * else is looked up. That order matters: it means a bar can be given a plain
     * ceiling without inventing a placeholder to hold it.
     */
    private static double number(String name, java.util.Map<String, String> filled, Player viewer, double fallback) {
        if (name == null || name.isEmpty()) {
            return fallback;
        }
        Double literal = parse(name);
        if (literal != null) {
            return literal;
        }
        Double resolved = parse(Placeholders.resolve(viewer, name, filled));
        return resolved == null ? fallback : resolved;
    }

    /** A number, or null. Commas and a trailing percent are what people type. */
    private static Double parse(String text) {
        if (text == null) {
            return null;
        }
        String cleaned = text.trim().replace(",", "").replace("%", "");
        if (cleaned.isEmpty()) {
            return null;
        }
        try {
            return Double.parseDouble(cleaned);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Whether this colour is a shader run's ADDRESS rather than a look.
     *
     * <p>The band is {@code #f0GGBB} with both of the last two channels a
     * multiple of eight, which is not decoration: the game draws every label a
     * second time at a quarter of its colour as a drop shadow, and the pack's
     * shader recognises that shadow so it can move it with the label it belongs
     * to. Spacing the channels is what keeps a shadow legible after being
     * divided by four — see Studio's `signatures.ts`, which is the other end of
     * this and has the full reasoning.
     *
     * <p>Matched loosely on purpose: a manifest from an older Studio uses the
     * previous {@code #fdGGBB} band, and a run of that vintage still wants its
     * legacy codes stripped for exactly the same reason.
     */
    static boolean isRunMark(String color) {
        return color.matches("(?i)#f0[0-9a-f][08][0-9a-f][08]")
                || color.matches("(?i)#fd[0-9a-f]{2}(0[2-9a-f]|1[0-9a-f]|2[01])");
    }



    /** Compose a stable-width action bar independently of the network send. */
    static BaseComponent[] compose(OverlayInfo info, java.util.Map<String, String> filled) {
        return compose(info, filled, null);
    }

    /** The same, for one player — whose head is their own. See {@code OverlayRun.textFor}. */
    static BaseComponent[] compose(OverlayInfo info, java.util.Map<String, String> filled, Player viewer) {
        return compose(info, filled, viewer, null);
    }

    /**
     * The same composed line as JSON, with {@code shadow_color: 0} on every
     * part drawn from a run whose shadow is off.
     *
     * <p>JSON because Spigot's chat components have no field for a shadow
     * colour, and JSON is what Adventure reads (see {@link AdventureBossBars}).
     * Each part is serialised on its own and the field added to its object,
     * never spliced into a string, so nothing a run says can confuse it.
     */
    static String composeJson(OverlayInfo info, java.util.Map<String, String> filled, Player viewer) {
        java.util.Set<BaseComponent> shadowless =
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        BaseComponent[] parts = compose(info, filled, viewer, shadowless);
        com.google.gson.JsonArray extra = new com.google.gson.JsonArray();
        for (BaseComponent part : parts) {
            com.google.gson.JsonElement json = com.google.gson.JsonParser.parseString(
                    net.md_5.bungee.chat.ComponentSerializer.toString(part));
            if (shadowless.contains(part) && json.isJsonObject()) {
                json.getAsJsonObject().addProperty("shadow_color", 0);
            }
            extra.add(json);
        }
        com.google.gson.JsonObject line = new com.google.gson.JsonObject();
        line.addProperty("text", "");
        line.add("extra", extra);
        return Heads.expand(line).toString();
    }

    /** A line of JSON with its faces (Heads) made the components that draw them. */
    static String withHeads(String json) {
        return Heads.has(json) ? Heads.expand(com.google.gson.JsonParser.parseString(json)).toString() : json;
    }

    /** Whether any of these parts holds a face (Heads). */
    static boolean hasHeads(BaseComponent[] parts) {
        for (BaseComponent part : parts) {
            if (part instanceof TextComponent text && Heads.has(text.getText())) {
                return true;
            }
        }
        return false;
    }

    /** Parts with each face (Heads) a space as wide, for a line that cannot carry one. */
    static BaseComponent[] flatHeads(BaseComponent[] parts) {
        for (BaseComponent part : parts) {
            if (part instanceof TextComponent text && Heads.has(text.getText())) {
                text.setText(Heads.flat(text.getText()));
            }
        }
        return parts;
    }

    /**
     * The composed line, noting in {@code shadowless} (when given) each part
     * drawn from a run whose shadow is off.
     */
    private static BaseComponent[] compose(OverlayInfo info, java.util.Map<String, String> filled, Player viewer,
                                           java.util.Set<BaseComponent> shadowless) {
        java.util.List<BaseComponent> parts = new java.util.ArrayList<>();
        parts.add(component(info)[0]);

        // Positioned runs first, and the unpositioned `text` only if there are
        // none: they are two spellings of the same thing, and an overlay pushed
        // by a newer Studio carries the positioned form. Drawing both would put
        // every label on screen twice.
        if (!info.runs().isEmpty()) {
            // WHERE THE CURSOR IS, carried across the runs.
            //
            // This is the arithmetic the pack cannot do. Each run's shift was
            // worked out as if the cursor were still where the picture left it,
            // which is true of the first run and of no other: drawing a run
            // moves the cursor by however wide the drawn string turned out to
            // be, and the string is only finished here, once the placeholders
            // are filled. Without this the second label landed a whole label to
            // the right of where the author put it, and the third further
            // still.
            boolean placeOurselves = info.positionsRuns();
            int cursor = info.advance();
            Laid laid = laidOut(info, filled, viewer);
            for (int i = 0; i < info.runs().size(); i++) {
                OverlayInfo.OverlayRun run = info.runs().get(i);
                Drawn drawn = laid.drawn()[i];
                if (drawn.text().isEmpty()) {
                    continue;
                }
                // The shift is space characters in the pack's own font, where
                // their advances are declared — so it is its own component. Put
                // them in the text's font and they are glyphs that font has
                // never heard of.
                int start = laid.start(i, run, drawn);
                String moveBy = placeOurselves ? shiftTo(info, start - cursor) : run.shift();
                if (!moveBy.isEmpty()) {
                    TextComponent shift = new TextComponent(moveBy);
                    shift.setFont(info.font().isEmpty() ? null : info.font());
                    parts.add(shift);
                }
                TextComponent body = new TextComponent(drawn.text());
                if (!run.font().isEmpty()) {
                    body.setFont(run.font());
                }
                // See the legacy path: a bar's fill picks its own mark by value.
                String tint = drawn.colorOr(run.color());
                body.setColor(tint.isEmpty()
                        ? net.md_5.bungee.api.ChatColor.WHITE
                        : net.md_5.bungee.api.ChatColor.of(tint));
                parts.add(body);
                if (shadowless != null && !run.shadow()) {
                    shadowless.add(body);
                }
                cursor = start + drawn.advance();
            }
            // The action bar centres the FINAL advance, not the picture.
            // Restore the canvas width so labels and changing values cannot
            // drag the whole overlay sideways (including empty final runs).
            if (placeOurselves) {
                TextComponent end = new TextComponent(shiftTo(info, info.advance() - cursor));
                end.setFont(info.font().isEmpty() ? null : info.font());
                parts.add(end);
            }
        } else {
            String text = OverlayRuntime.fill(info.text(), filled, viewer);
            if (!text.isEmpty()) {
                parts.add(new TextComponent(" " + text));
            }
        }
        return parts.toArray(new BaseComponent[0]);
    }

    /**
     * Where a run's drawn words start: its {@code x}, less however much of its
     * width its alignment puts to the left of that point.
     *
     * <p>Measured on the INK, not the advance: a drawn string moves the cursor
     * one pixel past its last glyph (the gap the font renderer leaves after
     * every one), and aligning on that would leave a right-pinned label a pixel
     * short of its point. Zero alignment is the run's own {@code x}, which is
     * every run that is not a label on a full-screen shader object.
     */
    static int startOf(OverlayInfo.OverlayRun run, int advance) {
        if (run.align() <= 0) {
            return run.x();
        }
        return run.x() - (int) Math.round(run.align() * Math.max(0, advance - 1));
    }

    /** Powers of two, repeating the largest step when a move exceeds 1023 pixels. */
    static String shiftTo(OverlayInfo info, int pixels) {
        String alphabet = pixels < 0 ? info.shiftMinus() : info.shiftPlus();
        if (alphabet.isEmpty() || pixels == 0) {
            return "";
        }
        int left = Math.abs(pixels);
        StringBuilder out = new StringBuilder();
        for (int step = alphabet.length() - 1; step >= 0; step--) {
            int size = 1 << step;
            while (left >= size) {
                out.append(alphabet.charAt(step));
                left -= size;
            }
        }
        return out.toString();
    }

    /**
     * The run to draw, as a component.
     *
     * <p>Components rather than a legacy string because a shader overlay needs
     * two things a legacy string cannot carry: an exact RGB colour, and a font.
     * The colour is the object's address — the pack's core shader recognises it
     * by the vertex colour its text arrived with — so "close enough" renders
     * nothing.
     */
    static BaseComponent[] component(OverlayInfo info) {
        TextComponent text = new TextComponent(drawnText(info));
        // White unless the overlay named a colour: the client tints art with
        // whatever colour the surrounding text is drawn in, and anything but
        // white comes out muddy. A shader overlay is the exception, and for it
        // the colour is not a look at all.
        text.setColor(info.color().isEmpty()
                ? net.md_5.bungee.api.ChatColor.WHITE
                : net.md_5.bungee.api.ChatColor.of(info.color()));
        if (!info.font().isEmpty()) {
            text.setFont(info.font());
        }
        return new BaseComponent[] {text};
    }

    /**
     * The same run as a legacy string, for the boss bar.
     *
     * <p>White, or the client tints the art with whatever colour the
     * surrounding text is drawn in and it comes out muddy. A colour the overlay
     * named wins, spelled the legacy way ({@code §x§r§r§g§g§b§b}) since that is
     * all this surface can take.
     */
    static String legacy(OverlayInfo info) {
        String prefix = info.color().isEmpty()
                ? ChatColor.WHITE.toString()
                : net.md_5.bungee.api.ChatColor.of(info.color()).toString();
        return prefix + drawnText(info);
    }

    /** The characters themselves, without any colour in front of them. */
    private static String drawnText(OverlayInfo info) {
        if (!info.title().isEmpty()) {
            // A pushed pack did its own arithmetic with its own codepoints.
            return info.title();
        }
        return shift(info.offset()) + info.character();
    }

    /** Whether a boss-bar overlay is on this player's screen. */
    private boolean onBossBar(Player viewer) {
        return bars.containsKey(viewer.getUniqueId()) || adventure != null && adventure.has(viewer);
    }

    /**
     * Who is told when a boss-bar overlay first goes on a player's screen.
     *
     * <p>A Studio HUD on the boss bar is placed from the FIRST bar's row, and
     * the game stacks bars in the order it was told of them. So one that goes
     * on after a player's written boss bars would be drawn a row or more too
     * low; those listen here, and step down behind it.
     */
    public void onBossBarAdded(java.util.function.Consumer<Player> listener) {
        bossBarAdded = listener;
    }

    /**
     * Whether a picture in a boss bar's title can go without the game's drop
     * shadow: {@code shadow_color}, sent through Adventure.
     */
    public boolean canDropShadows() {
        return shadowColors && adventure != null;
    }

    /**
     * A boss bar for one player, on nobody's screen yet.
     *
     * @param color a name of Bukkit's {@code BarColor}
     * @param style a name of Bukkit's {@code BarStyle}
     */
    public PlayerBossBar bossBar(String color, String style) {
        return adventure == null ? new PlayerBossBar.Legacy(color, style)
                : adventure.make(color, style, !shadowColors).orElseGet(() -> new PlayerBossBar.Legacy(color, style));
    }

    /** Clears whatever this engine is drawing for a player. */
    public void clear(Player viewer) {
        if (viewer == null) {
            return;
        }
        BossBar bar = bars.remove(viewer.getUniqueId());
        if (bar != null) {
            bar.removeAll();
        }
        if (adventure != null) {
            adventure.clear(viewer);
        }
    }

    /**
     * The line of text a picture travels in.
     *
     * <p>White, or the client tints the art with whatever colour the
     * surrounding text is drawn in and it comes out muddy. Then the negative
     * space, then the glyph.
     */
    /** What a container opened as this screen is called: its picture, or empty for one that is not loaded. */
    public Optional<String> screenTitle(ContentId id) {
        return screen(id).map(Overlays::title);
    }

    private static String title(OverlayInfo info) {
        // A container title is a legacy string too, so it is the same run the
        // boss bar draws. One builder, so the two cannot drift.
        return legacy(info);
    }

    /**
     * Negative space, in pixels, as a string of space glyphs.
     *
     * <p>Built out of powers of two — see {@link FontAssets} — so any shift is
     * at most nine characters rather than one per pixel.
     */
    public static String shift(int pixels) {
        if (pixels <= 0) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        int left = Math.min(pixels, (1 << FontAssets.SPACE_STEPS) - 1);
        for (int step = FontAssets.SPACE_STEPS - 1; step >= 0; step--) {
            int size = 1 << step;
            while (left >= size) {
                out.append(Character.toChars(FontAssets.FIRST_SPACE_CODEPOINT + step));
                left -= size;
            }
        }
        return out.toString();
    }

    /**
     * Pixels of space either way, as characters of the default font: the
     * game's own space (four pixels) for the whole of a rightward move, then
     * {@link #shift} back for what it overshot. Behind
     * {@link ai.resourcepack.engine.api.Overlays#space}.
     */
    public static String space(int pixels) {
        if (pixels <= 0) {
            return shift(-pixels);
        }
        int spaces = (pixels + 3) / 4;
        return " ".repeat(spaces) + shift(spaces * 4 - pixels);
    }

    /**
     * Containers whose name in a pack is not their name in Bukkit.
     *
     * <p>Each is a real disagreement rather than an oversight: {@code crafting}
     * is the workbench, which Bukkit still calls {@code WORKBENCH} long after
     * the block stopped being called that, and the other three are the game's
     * own words against Bukkit's longer ones. {@code chest_54} is not here
     * because it is a size rather than a type — see below.
     *
     * <p>Names rather than constants: {@link InventoryType} is registry-backed
     * now, so naming one in a static field asks Bukkit a question at class-load
     * time and gets null without a server — which is a test suite that cannot
     * run for a map it never reads.
     */
    private static final Map<String, String> ALIASES = Map.of(
            "crafting", "WORKBENCH",
            "enchanting", "ENCHANTING",
            "brewing", "BREWING",
            "cartography", "CARTOGRAPHY");

    /**
     * The container a screen opens as.
     *
     * <p>Chest rows are a size rather than a type, which is why they are split
     * out: {@code createInventory(null, 54, title)} is a six-row chest and
     * there is no {@code InventoryType} that says so. {@code chest_54} is the
     * same thing under the name a pushed Studio pack uses for it.
     */
    private static Inventory create(OverlayInfo info, String title) {
        String container = info.container().toLowerCase(Locale.ROOT);
        if (container.startsWith("chest_9x")) {
            int rows = container.charAt(container.length() - 1) - '0';
            return Bukkit.createInventory(null, rows * 9, title);
        }
        if (container.equals("chest_54")) {
            return Bukkit.createInventory(null, 54, title);
        }
        String named = ALIASES.getOrDefault(container, container.toUpperCase(Locale.ROOT));
        try {
            InventoryType type = InventoryType.valueOf(named);
            return Bukkit.createInventory(null, type, title);
        } catch (IllegalArgumentException e) {
            // Our own screens are validated at load, so this is either a
            // container Bukkit spells differently from the game — add it above
            // — or one a pushed pack named that this server is too old for.
            // Better empty than a stack trace.
            return null;
        }
    }
}
