package ai.resourcepack.engine.core.font;

import ai.resourcepack.dialogruntime.Placeholders;
import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.core.Regions;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.OverlayInfo;
import ai.resourcepack.engine.api.OverlayTrigger;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What each player is wearing, and the loop that keeps it on screen. Internal;
 * {@link ai.resourcepack.engine.api.Overlays} is the face of it.
 *
 * <h2>Why there is a loop at all</h2>
 *
 * The action bar fades after about three seconds. A picture that is meant to
 * stay therefore has to be re-sent, which makes an overlay a thing a player
 * WEARS rather than a message they were sent — and that is the whole design:
 * {@link #show} adds to a set, {@link #hide} takes away, and the loop draws
 * whatever is in the set. Nothing here is a one-shot.
 *
 * <h2>Who is drawn</h2>
 *
 * Every boss-bar overlay a player wears is drawn, together on the one boss bar
 * (see {@code Overlays.drawAll}): each Studio shader object is placed on the
 * shared line exactly where it would sit alone, so none of the pack's
 * arithmetic is redone. On the action bar the most recently shown overlay wins
 * and the rest wait underneath: a caller that shows a second one gets the
 * second one, and hiding it uncovers the first. Before 0.3.2 that rule covered
 * both surfaces.
 *
 * <h2>Values</h2>
 *
 * Held per player rather than per overlay, because a number like "mana" means
 * the same thing to every overlay that prints it. Substituted at draw time, so
 * setting several in a row costs one draw.
 */
public final class OverlayRuntime {

    /**
     * How often the action bar is refreshed, in ticks, unless the config says.
     *
     * <p>Comfortably inside the client's own fade (about 60 ticks) so the
     * picture never dims between draws, and not so often that a server with a
     * hundred wearers spends its tick budget on packets nobody asked for.
     *
     * <p><b>This is not how quickly a new value shows.</b> It was, and a plugin
     * driving a bar from {@link #set} saw it move twice every three seconds:
     * see {@link #dirty}. What is left for this period is the re-send against
     * the fade and the placeholders the server answers on its own (health,
     * PlaceholderAPI), which nothing tells us have changed.
     */
    public static final long DEFAULT_PERIOD_TICKS = 30L;

    /** The longest redraw period the config may ask for: past it, the action bar fades between draws. */
    public static final long MAX_PERIOD_TICKS = 50L;

    /**
     * How often a state trigger is re-asked, in ticks.
     *
     * <p><b>Not the redraw period, and that split is the whole of "showing it
     * feels slow".</b> Both used to ride the same thirty-tick loop, so crouching
     * put an overlay on screen anywhere up to a second and a half later — which
     * reads as the feature being sluggish rather than as a poll interval, since
     * every other thing a crouch does happens at once.
     *
     * <p>Two ticks costs almost nothing: this walks the overlays that HAVE state
     * triggers and does an equality check per player, and it only sends anything
     * on the tick the answer actually changes — {@link #triggered} is what makes
     * that true. The redraw stays at thirty because that one really does send a
     * packet every time.
     *
     * <p>Two is the default rather than the rule: a minigame whose HUD answers
     * a crouch or a held item wants it on the same tick, and
     * {@code overlays.trigger-ticks} says so.
     */
    public static final long DEFAULT_TRIGGER_TICKS = 2L;

    /** The longest trigger period the config may ask for: a second, past which a trigger stops reading as a response. */
    public static final long MAX_TRIGGER_TICKS = 20L;

    private final Overlays overlays;
    private final Map<UUID, Set<ContentId>> worn = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, String>> values = new ConcurrentHashMap<>();
    /**
     * Which overlays a STATE trigger put on, per player.
     *
     * <p>Kept apart from {@link #worn} so a trigger only ever takes off what it
     * itself put on. Without it, standing up out of a crouch would remove an
     * overlay a plugin had shown deliberately.
     */
    private final Map<UUID, Set<ContentId>> triggered = new ConcurrentHashMap<>();
    /**
     * Who has had a value change since their last draw.
     *
     * <p>{@link #set} only marks; a one-tick loop draws, once per marked
     * player. That keeps both halves of what {@code set} promised: a caller
     * updating six values in a row still costs one packet, and the packet goes
     * on the next tick rather than whenever the redraw comes round. A value
     * set to what it already was marks nothing, so a plugin that publishes
     * every tick sends only when the number moves.
     */
    private final Set<UUID> dirty = ConcurrentHashMap.newKeySet();
    private long periodTicks = DEFAULT_PERIOD_TICKS;
    private long triggerTicks = DEFAULT_TRIGGER_TICKS;
    private Tasks.Handle task;
    private Tasks.Handle triggerTask;
    private Tasks.Handle flushTask;
    /** Each player's part of each loop, on their own thread (their region's, on Folia). */
    private Regions.Fanout<UUID> drawing;
    private Regions.Fanout<UUID> triggering;
    private Regions.Fanout<UUID> flushing;

    /** Whose screen has to wait for the pack it is drawn with. */
    private volatile java.util.function.Predicate<Player> waiting = viewer -> false;

    public OverlayRuntime(Overlays overlays) {
        this.overlays = overlays;
    }

    /** Sets who is still loading the packs of their join, and is drawn nothing until they have. */
    public void waitFor(java.util.function.Predicate<Player> waiting) {
        this.waiting = waiting;
    }

    /**
     * Whether {@code viewer} has yet to load the packs their join sends: every
     * glyph is a missing-glyph box until then, so a HUD, a scoreboard and a
     * boss bar all wait for it.
     */
    public boolean waiting(Player viewer) {
        return waiting.test(viewer);
    }

    /**
     * Sets the redraw period, clamped to 1 to {@link #MAX_PERIOD_TICKS}. Takes
     * effect at the next {@link #start}.
     */
    public void period(long ticks) {
        periodTicks = Math.max(1L, Math.min(MAX_PERIOD_TICKS, ticks));
    }

    /**
     * Sets how often state triggers are re-asked, clamped to 1 to
     * {@link #MAX_TRIGGER_TICKS}. Takes effect at the next {@link #start}.
     */
    public void triggerPeriod(long ticks) {
        triggerTicks = Math.max(1L, Math.min(MAX_TRIGGER_TICKS, ticks));
    }

    /** Starts the redraw loop, the trigger loop and the value flush. Idempotent. */
    public void start(Plugin plugin) {
        if (task != null) {
            return;
        }
        drawing = new Regions.Fanout<>(plugin);
        triggering = new Regions.Fanout<>(plugin);
        flushing = new Regions.Fanout<>(plugin);
        task = Tasks.globalTimer(plugin, this::tick, periodTicks, periodTicks);
        triggerTask = Tasks.globalTimer(plugin, this::triggerTick, triggerTicks, triggerTicks);
        flushTask = Tasks.globalTimer(plugin, this::flushDirty, 1L, 1L);
    }

    /** Stops the loops and forgets everything. For disable and for reload. */
    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (triggerTask != null) {
            triggerTask.cancel();
            triggerTask = null;
        }
        if (flushTask != null) {
            flushTask.cancel();
            flushTask = null;
        }
        worn.clear();
        values.clear();
        triggered.clear();
        dirty.clear();
        Placeholders.reset();
    }

    /**
     * The fast loop: is anybody's answer different from last time.
     *
     * <p>Draws nothing itself. {@link #show} and {@link #hide} each draw
     * immediately, and this only calls them on the tick the answer changed — so
     * the cost of running it fifteen times as often as the redraw is fifteen
     * times a comparison, not fifteen times a packet.
     */
    private void triggerTick() {
        for (Player viewer : org.bukkit.Bukkit.getOnlinePlayers()) {
            triggering.on(viewer.getUniqueId(), viewer, ignored -> applyStateTriggers(viewer));
        }
    }

    /** Draws everybody whose values changed since their last draw. Every tick; free when nobody did. */
    private void flushDirty() {
        if (dirty.isEmpty()) {
            return;
        }
        for (java.util.Iterator<UUID> it = dirty.iterator(); it.hasNext(); ) {
            UUID id = it.next();
            it.remove();
            Player viewer = org.bukkit.Bukkit.getPlayer(id);
            if (viewer != null) {
                flushing.on(id, viewer, ignored -> draw(viewer));
            }
        }
    }

    private void tick() {
        // Over the ONLINE players rather than over who is wearing something:
        // a state trigger has to be able to turn an overlay ON for somebody
        // wearing nothing, which a loop over wearers can never do.
        for (Player viewer : org.bukkit.Bukkit.getOnlinePlayers()) {
            drawing.on(viewer.getUniqueId(), viewer, ignored -> draw(viewer));
        }
        // Anyone who left takes their set with them. An overlay is something a
        // caller put on; a caller that wants it back on login has a JOIN
        // trigger or a join handler.
        worn.keySet().removeIf(id -> org.bukkit.Bukkit.getPlayer(id) == null);
        values.keySet().removeIf(id -> org.bukkit.Bukkit.getPlayer(id) == null);
        triggered.keySet().removeIf(id -> org.bukkit.Bukkit.getPlayer(id) == null);
        // Everybody was just drawn, so nobody is waiting on a change.
        dirty.clear();
    }

    /**
     * Turns state-triggered overlays on and off for one player.
     *
     * <p>Only ever touches overlays it put there itself — {@link #triggered} is
     * that record. Without it, crouching once and standing up would take off an
     * overlay a plugin had shown deliberately, and the two ways in would fight
     * over the same screen.
     */
    private void applyStateTriggers(Player viewer) {
        Set<ContentId> mine = triggered.computeIfAbsent(viewer.getUniqueId(),
                key -> Collections.synchronizedSet(new LinkedHashSet<>()));
        for (ContentId id : overlays.hudIds()) {
            // Their own version, and only if they have one: a pushed HUD's
            // triggers belong to the push it came in, so somebody else's
            // always-on overlay is not put on this player's screen.
            Optional<OverlayInfo> info = overlays.hud(viewer, id);
            if (info.isEmpty()) {
                if (mine.remove(id)) {
                    hide(viewer, id);
                }
                continue;
            }
            List<OverlayTrigger> triggers = info.get().triggers();
            if (triggers.isEmpty()) {
                continue;
            }
            boolean wanted = false;
            boolean hasState = false;
            for (OverlayTrigger trigger : triggers) {
                if (!trigger.isState()) {
                    continue;
                }
                hasState = true;
                if (holds(viewer, trigger)) {
                    wanted = true;
                    break;
                }
            }
            if (!hasState) {
                continue;
            }
            if (wanted && mine.add(id)) {
                show(viewer, id);
            } else if (!wanted && mine.remove(id)) {
                hide(viewer, id);
            }
        }
    }

    /** Whether one rule holds for this player, right now. */
    private static boolean holds(Player viewer, OverlayTrigger trigger) {
        if (!trigger.permission().isEmpty() && !viewer.hasPermission(trigger.permission())) {
            return false;
        }
        switch (trigger.kind()) {
            case ALWAYS:
                return true;
            case SNEAK:
                return viewer.isSneaking();
            case HOLDING:
                return holding(viewer, trigger.item());
            default:
                // JOIN is not a state and never reaches here.
                return false;
        }
    }

    /**
     * Whether they are holding the named item, in either hand.
     *
     * <p>Matched on the VANILLA MATERIAL, case-insensitively, so
     * {@code diamond_sword} and {@code DIAMOND_SWORD} both work. A custom
     * item's content id does NOT match yet — that needs the item registry,
     * which this class deliberately does not hold — so a rule naming one never
     * fires. That is a gap rather than a trap: nothing throws, and a server
     * owner sees an overlay that does not appear rather than a broken one.
     */
    private static boolean holding(Player viewer, String item) {
        return matches(viewer.getInventory().getItemInMainHand(), item)
                || matches(viewer.getInventory().getItemInOffHand(), item);
    }

    private static boolean matches(org.bukkit.inventory.ItemStack stack, String item) {
        if (stack == null || stack.getType().isAir()) {
            return false;
        }
        return stack.getType().name().equalsIgnoreCase(item);
    }

    /**
     * Fires the JOIN triggers for a player who has just arrived.
     *
     * <p>A moment rather than a state, so this is a one-shot: what it shows
     * stays until something hides it, and nothing here takes it off again.
     */
    public void onJoin(Player viewer) {
        for (ContentId id : overlays.hudIds()) {
            overlays.hud(viewer, id).ifPresent(info -> {
                for (OverlayTrigger trigger : info.triggers()) {
                    if (trigger.kind() == OverlayTrigger.Kind.JOIN && holds(viewer, joinAsState(trigger))) {
                        show(viewer, id);
                        return;
                    }
                }
            });
        }
    }

    /**
     * A JOIN rule as something {@link #holds} can answer.
     *
     * <p>{@code holds} switches on the kind and JOIN is not a state, so asking
     * it directly would always be false. What a JOIN rule still has is its
     * permission gate, and this is how that one part gets asked.
     */
    private static OverlayTrigger joinAsState(OverlayTrigger trigger) {
        return OverlayTrigger.of(OverlayTrigger.Kind.ALWAYS, trigger.item(), trigger.permission());
    }

    /**
     * Draws whatever this player is wearing, right now.
     *
     * <p><b>The loop calls this for a boss bar too, though a boss bar does not
     * fade.</b> That looks like a wasted packet and is not: the whole point of a
     * placeholder is that its value changes, and the redraw is the only thing
     * that ever notices. Skipping the surfaces that persist would mean a HUD
     * showing the health somebody had when they put it on.
     */
    public void draw(Player viewer) {
        Set<ContentId> set = worn.get(viewer.getUniqueId());
        if (set == null || set.isEmpty() || waiting(viewer)) {
            return;
        }
        List<ContentId> ids;
        synchronized (set) {
            ids = new ArrayList<>(set);
        }
        List<OverlayInfo> infos = new ArrayList<>(ids.size());
        for (ContentId id : ids) {
            overlays.hud(viewer, id).ifPresent(infos::add);
        }
        overlays.drawAll(viewer, infos, valuesOf(viewer));
    }

    public boolean show(Player viewer, ContentId id) {
        if (viewer == null || !viewer.isOnline() || id == null || overlays.hud(viewer, id).isEmpty()) {
            return false;
        }
        // A LinkedHashSet keyed on insertion order, and re-showing something
        // already worn deliberately does NOT move it to the top: "make sure it
        // is up" is the common call, and having it steal the screen from
        // whatever was shown after it would make that call unsafe to repeat.
        worn.computeIfAbsent(viewer.getUniqueId(), key -> Collections.synchronizedSet(new LinkedHashSet<>())).add(id);
        draw(viewer);
        return true;
    }

    public boolean hide(Player viewer, ContentId id) {
        if (viewer == null || id == null) {
            return false;
        }
        Set<ContentId> set = worn.get(viewer.getUniqueId());
        if (set == null || !set.remove(id)) {
            return false;
        }
        if (!set.isEmpty()) {
            // Whatever was underneath comes back at once.
            draw(viewer);
            return true;
        }
        // **Nothing underneath, so the surface is cleared rather than left to
        // fade.** It used to be left, on the reasoning that an empty action bar
        // stamps on anything else that legitimately wrote there — an item's
        // message, a speedometer. That reasoning is still true and is outweighed
        // by what it cost: the action bar fades over about three seconds, so
        // taking an overlay off looked like the server had not noticed, for long
        // enough that people pressed the button again. The window in which we
        // could stamp on somebody is the same three seconds, and what we stamp
        // on is a message that was already going to be replaced by our overlay
        // on the next redraw anyway.
        //
        // A boss bar has no fade to cut short — removing it IS instant — so it
        // is simply taken away.
        overlays.clear(viewer);
        viewer.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR,
                new net.md_5.bungee.api.chat.TextComponent(""));
        return true;
    }

    public void hideAll(Player viewer) {
        if (viewer == null) {
            return;
        }
        boolean had = worn.remove(viewer.getUniqueId()) != null;
        if (had && viewer.isOnline()) {
            // Same reasoning as hide()'s last branch: the surface is cleared
            // rather than left to fade, because a three-second ghost of
            // something somebody just turned off reads as it not having worked.
            overlays.clear(viewer);
            viewer.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR,
                    new net.md_5.bungee.api.chat.TextComponent(""));
        }
        // Forgotten too, or a state trigger that is still holding would not
        // put its overlay back: `applyStateTriggers` only shows what it has not
        // already recorded as shown.
        triggered.remove(viewer.getUniqueId());
    }

    public boolean isShowing(Player viewer, ContentId id) {
        Set<ContentId> set = viewer == null ? null : worn.get(viewer.getUniqueId());
        return set != null && id != null && set.contains(id);
    }

    public Collection<ContentId> showing(Player viewer) {
        Set<ContentId> set = viewer == null ? null : worn.get(viewer.getUniqueId());
        return set == null ? List.of() : List.copyOf(set);
    }

    public void set(Player viewer, String name, String value) {
        if (viewer == null || name == null || name.isEmpty()) {
            return;
        }
        Map<String, String> map = values.computeIfAbsent(viewer.getUniqueId(), key -> new ConcurrentHashMap<>());
        String was = value == null ? map.remove(name) : map.put(name, value);
        // Not drawn here: this may be off the main thread, and a caller
        // updating six values in a row must not send six packets. Marked, and
        // drawn on the next tick.
        if (!java.util.Objects.equals(was, value)) {
            dirty.add(viewer.getUniqueId());
        }
    }

    public Optional<String> value(Player viewer, String name) {
        Map<String, String> map = viewer == null ? null : values.get(viewer.getUniqueId());
        return map == null || name == null ? Optional.empty() : Optional.ofNullable(map.get(name));
    }

    private Map<String, String> valuesOf(Player viewer) {
        Map<String, String> map = values.get(viewer.getUniqueId());
        return map == null ? Map.of() : new LinkedHashMap<>(map);
    }

    /**
     * Every value a plugin has published for this player, as it is now.
     *
     * <p>A copy: what a dialog prints as it opens, which is the other reader of
     * these values. One set per player for both is the point — a number called
     * {@code coins} means the same thing on a HUD and in a shop's dialog, and a
     * plugin publishes it once.
     */
    public Map<String, String> values(Player viewer) {
        return viewer == null ? Map.of() : valuesOf(viewer);
    }

    /**
     * Fills {@code {name}} placeholders from a player's values.
     *
     * <p>An unset placeholder becomes empty rather than staying as
     * {@code {mana}} — a gap in a HUD reads as "no value yet", where a brace
     * reads as a broken pack, and the second is the one people report.
     */
    static String fill(String text, Map<String, String> values) {
        return fill(text, values, null);
    }

    /**
     * PlaceholderAPI's own spelling, read as ours: a plain {@code %name%} as
     * {@code {name}}, one with arguments in it whole,
     * {@code {%stat_{player_name}%}}.
     */
    public static String braced(String text) {
        return text.indexOf('%') < 0 ? text : Placeholders.PERCENT.matcher(text).replaceAll(m ->
                java.util.regex.Matcher.quoteReplacement("{" + (m.group(1) != null ? m.group(1) : m.group(2)) + "}"));
    }

    /**
     * The same, for one player — which is what makes a placeholder mean
     * anything at all.
     *
     * <p>{@code values} is still asked first and still wins, because a plugin
     * that published a number meant that number. What changed is that there is
     * now somewhere else to look: see {@link Placeholders}, which answers the
     * questions the server can answer about a player on its own and then hands
     * anything left to PlaceholderAPI.
     */
    public static String fill(String text, Map<String, String> values, org.bukkit.entity.Player viewer) {
        if (text == null || text.isEmpty()) {
            return text == null ? "" : text;
        }
        text = braced(text);
        if (text.indexOf('{') < 0) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        int at = 0;
        while (at < text.length()) {
            int open = text.indexOf('{', at);
            if (open < 0) {
                out.append(text, at, text.length());
                break;
            }
            int close = closing(text, open);
            if (close < 0) {
                // An unclosed brace is text, not a placeholder. Somebody wrote
                // it on purpose or wrote it wrong, and either way eating the
                // rest of the line would be worse than showing it.
                out.append(text, at, text.length());
                break;
            }
            out.append(text, at, open);
            String name = text.substring(open + 1, close);
            out.append(viewer == null
                    ? values.getOrDefault(name, "")
                    : Placeholders.resolve(viewer, name, values));
            at = close + 1;
        }
        return out.toString();
    }

    /**
     * Where the brace opened at {@code open} closes, counting braces inside it,
     * so {@code {%stat_{player_name}%}} is one placeholder rather than one that
     * ends after the inner name. -1 when it never closes.
     */
    private static int closing(String text, int open) {
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    /** Every id anybody is wearing, for diagnostics. */
    public Collection<UUID> wearers() {
        return new ArrayList<>(worn.keySet());
    }
}
