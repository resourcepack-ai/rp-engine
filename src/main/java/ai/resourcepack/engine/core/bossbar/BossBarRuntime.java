package ai.resourcepack.engine.core.bossbar;

import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.api.BossBarInfo;
import ai.resourcepack.engine.api.BossBars;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.core.Regions;
import ai.resourcepack.engine.core.TextColours;
import ai.resourcepack.engine.core.font.IconsImpl;
import ai.resourcepack.engine.core.font.OverlayRuntime;
import ai.resourcepack.engine.core.font.Overlays;
import ai.resourcepack.engine.core.font.PlayerBossBar;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Shows boss bars. Internal; {@link BossBars} is what a plugin sees.
 *
 * <p>One timer walks the players online. For each it works out which boss
 * bars they should have, puts those on their screen in order, and fills in the
 * text and progress of each one that is due. Every bar has that one player on
 * it, because the text is theirs alone; nothing here touches a boss bar
 * another plugin or a mob made.
 *
 * <p>The game stacks a player's boss bars in the order it was told about
 * them, so the order is kept by how they are added: taking one away or adding
 * one at the bottom changes nothing else, and anything else takes them all
 * down and puts them back in order.
 */
public final class BossBarRuntime implements BossBars, Listener {

    /** How often the timer looks, in ticks: the fastest a boss bar can be filled in. */
    private static final long PERIOD = 2;

    /** How often a player's world and permissions are looked at again. */
    private static final long IDLE = 20;

    private final Plugin plugin;
    private final IconsImpl icons;
    private final OverlayRuntime values;
    private final Overlays surface;
    /** Who has no pictures to draw a background with (a Bedrock player), and is sent the words alone. */
    private final Predicate<UUID> plain;
    private final NamespacedKey hiddenKey;

    private volatile Map<ContentId, BossBarDefinitions.Bar> bars = Map.of();
    /** All of them, top to bottom: the highest priority first. */
    private volatile List<BossBarDefinitions.Bar> ordered = List.of();
    /** How often a player is looked at when nothing of theirs is due: sooner when a condition could change. */
    private volatile long idle = IDLE;
    /** Counts the reloads, so every bar on a screen is made again from what the pack says now. */
    private volatile int generation;

    private final Map<UUID, View> views = new ConcurrentHashMap<>();
    private final Map<UUID, Set<ContentId>> added = new ConcurrentHashMap<>();
    private final Map<UUID, Set<ContentId>> removed = new ConcurrentHashMap<>();
    /** The ones in {@link #added} that end by themselves. */
    private final Map<UUID, Map<ContentId, Timed>> timed = new ConcurrentHashMap<>();
    /** What everybody is being shown for a time. */
    private final Map<ContentId, Timed> announced = new ConcurrentHashMap<>();

    private Tasks.Handle task;
    /** Each player's part of the loop, on their own thread (their region's, on Folia). */
    private Regions.Fanout<Player> ticking;
    private volatile long now;

    /** Until when, on {@link #now}'s clock, and how long that was to begin with. */
    private record Timed(long until, long total) {
    }

    /** What one player is being shown. */
    private static final class View {
        final Map<ContentId, Shown> shown = new LinkedHashMap<>();
        int generation;
        volatile long due;
    }

    /** One boss bar on one screen. */
    private static final class Shown {
        final BossBarDefinitions.Bar written;
        final BossBarInfo info;
        final PlayerBossBar bar;
        List<PlayerBossBar.Part> title = List.of();
        double progress = -1;
        boolean sent;
        long due;
        /** Which of its lines is up, and until when; below 0 before the first. */
        int line = -1;
        long lineUntil;

        Shown(BossBarDefinitions.Bar written, PlayerBossBar bar) {
            this.written = written;
            this.info = written.info();
            this.bar = bar;
        }
    }

    /**
     * @param surface what makes the bars, and says when a HUD goes on the boss bar above these
     * @param plain   who is sent the words with no background
     */
    public BossBarRuntime(Plugin plugin, IconsImpl icons, OverlayRuntime values, Overlays surface,
                          Predicate<UUID> plain) {
        this.plugin = plugin;
        this.icons = icons;
        this.values = values;
        this.surface = surface;
        this.plain = plain;
        surface.onBossBarAdded(this::restack);
        this.hiddenKey = new NamespacedKey(plugin, "bossbar_hidden");
    }

    /** Replaces the boss bars, as a reload does. Everybody's are made again at once. */
    public void replace(BossBarDefinitions.Result loaded) {
        Map<ContentId, BossBarDefinitions.Bar> next = loaded == null ? Map.of() : loaded.bars();
        List<BossBarDefinitions.Bar> sorted = new ArrayList<>(next.values());
        sorted.sort((a, b) -> a.info().priority() != b.info().priority()
                ? Integer.compare(b.info().priority(), a.info().priority())
                : a.info().id().compareTo(b.info().id()));
        long soonest = IDLE;
        for (BossBarDefinitions.Bar bar : sorted) {
            if (bar.conditional()) {
                soonest = Math.min(soonest, bar.info().update());
            }
        }
        idle = soonest;
        bars = next;
        ordered = List.copyOf(sorted);
        generation++;
        for (Set<ContentId> ids : added.values()) {
            ids.removeIf(id -> !next.containsKey(id));
        }
        for (Set<ContentId> ids : removed.values()) {
            ids.removeIf(id -> !next.containsKey(id));
        }
        announced.keySet().removeIf(id -> !next.containsKey(id));
        for (Map<ContentId, Timed> times : timed.values()) {
            times.keySet().removeIf(id -> !next.containsKey(id));
        }
        everybodySoon();
        if (task == null && !next.isEmpty()) {
            ticking = new Regions.Fanout<>(plugin);
            task = Tasks.globalTimer(plugin, this::tick, PERIOD, PERIOD);
        }
    }

    /** Takes every boss bar down and stops the timer, for shutdown. */
    public void shutdown() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (ticking != null) {
            ticking.clear();
        }
        views.forEach((id, view) -> {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                take(view, player);
            }
        });
        views.clear();
        announced.clear();
        timed.clear();
        bars = Map.of();
        ordered = List.of();
    }

    @Override
    public Collection<ContentId> ids() {
        List<ContentId> sorted = new ArrayList<>(bars.keySet());
        sorted.sort(ContentId::compareTo);
        return List.copyOf(sorted);
    }

    @Override
    public Optional<BossBarInfo> info(ContentId id) {
        return id == null ? Optional.empty() : Optional.ofNullable(bars.get(id)).map(BossBarDefinitions.Bar::info);
    }

    @Override
    public boolean show(Player player, ContentId id) {
        if (player == null || id == null || !bars.containsKey(id)) {
            return false;
        }
        put(player, id);
        untime(player, id);
        return true;
    }

    @Override
    public boolean show(Player player, ContentId id, int ticks) {
        if (player == null || id == null || ticks < 1 || !bars.containsKey(id)) {
            return false;
        }
        timed.computeIfAbsent(player.getUniqueId(), key -> new ConcurrentHashMap<>())
                .put(id, new Timed(now + ticks, ticks));
        put(player, id);
        return true;
    }

    @Override
    public boolean announce(ContentId id, int ticks) {
        if (id == null || !bars.containsKey(id)) {
            return false;
        }
        if (ticks < 1) {
            announced.remove(id);
        } else {
            announced.put(id, new Timed(now + ticks, ticks));
        }
        everybodySoon();
        return true;
    }

    /** Forgets that one was to end by itself. */
    private void untime(Player player, ContentId id) {
        Map<ContentId, Timed> times = timed.get(player.getUniqueId());
        if (times != null) {
            times.remove(id);
        }
    }

    private void put(Player player, ContentId id) {
        UUID uuid = player.getUniqueId();
        Set<ContentId> minus = removed.get(uuid);
        if (minus != null) {
            minus.remove(id);
        }
        added.computeIfAbsent(uuid, key -> ConcurrentHashMap.newKeySet()).add(id);
        setHidden(player, false);
    }

    @Override
    public boolean hide(Player player, ContentId id) {
        if (player == null || id == null || !bars.containsKey(id)) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        Set<ContentId> plus = added.get(uuid);
        if (plus != null) {
            plus.remove(id);
        }
        untime(player, id);
        removed.computeIfAbsent(uuid, key -> ConcurrentHashMap.newKeySet()).add(id);
        soon(player);
        return true;
    }

    @Override
    public void reset(Player player) {
        if (player != null) {
            added.remove(player.getUniqueId());
            removed.remove(player.getUniqueId());
            timed.remove(player.getUniqueId());
            soon(player);
        }
    }

    @Override
    public void setHidden(Player player, boolean hidden) {
        if (player == null) {
            return;
        }
        if (hidden) {
            player.getPersistentDataContainer().set(hiddenKey, PersistentDataType.BYTE, (byte) 1);
        } else {
            player.getPersistentDataContainer().remove(hiddenKey);
        }
        soon(player);
    }

    @Override
    public boolean hidden(Player player) {
        return player != null && player.getPersistentDataContainer().has(hiddenKey, PersistentDataType.BYTE);
    }

    @Override
    public List<ContentId> showing(Player player) {
        View view = player == null ? null : views.get(player.getUniqueId());
        if (view == null) {
            return List.of();
        }
        synchronized (view) {
            return List.copyOf(view.shown.keySet());
        }
    }

    /** Whether a command or a plugin changed which boss bars this player has, rather than where they are choosing. */
    public boolean changed(Player player) {
        if (player == null) {
            return false;
        }
        Set<ContentId> plus = added.get(player.getUniqueId());
        Set<ContentId> minus = removed.get(player.getUniqueId());
        return plus != null && !plus.isEmpty() || minus != null && !minus.isEmpty();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        View view = views.remove(id);
        if (view != null) {
            // A Bukkit boss bar keeps hold of its players, so each is emptied.
            take(view, event.getPlayer());
        }
        added.remove(id);
        removed.remove(id);
        timed.remove(id);
    }

    /**
     * A HUD has just gone on this player's boss bar: these come off and go
     * back on in the same tick, so it is the first and they are under it.
     */
    private void restack(Player player) {
        View view = views.get(player.getUniqueId());
        if (view == null) {
            return;
        }
        synchronized (view) {
            for (Shown shown : view.shown.values()) {
                if (shown.sent) {
                    shown.bar.hide(player);
                }
            }
            for (Shown shown : view.shown.values()) {
                if (shown.sent) {
                    shown.bar.show(player);
                }
            }
        }
    }

    /** Has a player's boss bars looked at again on the next pass, rather than when they were next due. */
    private void soon(Player player) {
        View view = views.get(player.getUniqueId());
        if (view != null) {
            view.due = 0;
        }
    }

    private void everybodySoon() {
        for (View view : views.values()) {
            view.due = 0;
        }
    }

    private void tick() {
        now += PERIOD;
        announced.values().removeIf(time -> now >= time.until());
        if (bars.isEmpty() && views.isEmpty()) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            View view = views.get(player.getUniqueId());
            if (view != null && now < view.due) {
                continue;
            }
            // A player's world, permissions and placeholders belong to their
            // region's thread on Folia; elsewhere this runs right here.
            ticking.on(player, player, this::tick);
        }
    }

    private void tick(Player player) {
        if (values.waiting(player)) {
            // Still loading the pack its pictures are in: looked at again next time.
            return;
        }
        View view = views.computeIfAbsent(player.getUniqueId(), key -> new View());
        synchronized (view) {
            int current = generation;
            if (view.generation != current) {
                take(view, player);
                view.generation = current;
            }
            expire(player);
            Map<String, String> published = values.values(player);
            arrange(view, wanted(player, published), player);

            long next = now + idle;
            for (Shown shown : view.shown.values()) {
                Timed time = time(player, shown.info.id());
                if (now >= shown.due) {
                    fill(shown, time == null ? published : withTime(published, time), player);
                    shown.due = Math.min(now + shown.info.update(),
                            shown.written.lines().size() > 1 ? shown.lineUntil : Long.MAX_VALUE);
                }
                if (!shown.sent) {
                    // After the fill, so the first thing a player is sent is the finished bar.
                    shown.bar.show(player);
                    shown.sent = true;
                }
                next = Math.min(next, time == null ? shown.due : Math.min(shown.due, time.until()));
            }
            view.due = next;
        }
    }

    /** Takes off what was shown to this player for a time that has run out. */
    private void expire(Player player) {
        Map<ContentId, Timed> times = timed.get(player.getUniqueId());
        if (times == null) {
            return;
        }
        times.forEach((id, time) -> {
            if (now >= time.until() && times.remove(id, time)) {
                Set<ContentId> plus = added.get(player.getUniqueId());
                if (plus != null) {
                    plus.remove(id);
                }
            }
        });
    }

    /** The time a bar is running down for this player: their own first, then everybody's. Null for none. */
    private Timed time(Player player, ContentId id) {
        Map<ContentId, Timed> times = timed.get(player.getUniqueId());
        Timed own = times == null ? null : times.get(id);
        return own != null ? own : announced.get(id);
    }

    private Map<String, String> withTime(Map<String, String> published, Timed time) {
        return withTime(published, time.until() - now, time.total());
    }

    /** {@code published} with what a bar shown for a time can print. */
    static Map<String, String> withTime(Map<String, String> published, long left, long total) {
        Map<String, String> out = new HashMap<>(published);
        long ticks = Math.max(0, Math.min(total, left));
        // Rounded up, so it reads 1 through the last second and never 0 while it is up.
        long seconds = (ticks + 19) / 20;
        out.put("time_left", Long.toString(seconds));
        out.put("time_clock", seconds / 60 + ":" + (seconds % 60 < 10 ? "0" : "") + seconds % 60);
        out.put("time_progress", Double.toString(Math.round(ticks * 10000.0 / total) / 10000.0));
        return out;
    }

    /** The boss bars a player should have now, top to bottom. */
    private List<BossBarDefinitions.Bar> wanted(Player player, Map<String, String> published) {
        if (hidden(player)) {
            return List.of();
        }
        Set<ContentId> plus = added.getOrDefault(player.getUniqueId(), Set.of());
        Set<ContentId> minus = removed.getOrDefault(player.getUniqueId(), Set.of());
        String world = player.getWorld().getName();
        List<BossBarDefinitions.Bar> out = new ArrayList<>();
        for (BossBarDefinitions.Bar bar : ordered) {
            BossBarInfo info = bar.info();
            if (minus.contains(info.id())) {
                continue;
            }
            if (!plus.contains(info.id()) && !announced.containsKey(info.id())) {
                if (!info.automatic()) {
                    continue;
                }
                if (!info.worlds().isEmpty() && !info.worlds().contains(world)) {
                    continue;
                }
                if (info.permission().isPresent() && !player.hasPermission(info.permission().get())) {
                    continue;
                }
            }
            // A condition is about what the bar has to say, so it holds for one shown by command too.
            if (bar.conditional() && !speaks(bar, published, player)) {
                continue;
            }
            out.add(bar);
        }
        return out;
    }

    /** Whether a bar's condition holds, and, when it is its words alone, whether any of them do. */
    private static boolean speaks(BossBarDefinitions.Bar bar, Map<String, String> published, Player player) {
        if (!Overlays.holds(bar.when(), published, player)) {
            return false;
        }
        return bar.info().bar() || bar.lines().stream().anyMatch(line -> holds(line, published, player));
    }

    /** Whether a line has anything to say to this player now. */
    private static boolean holds(BossBarDefinitions.Line line, Map<String, String> published, Player player) {
        return Overlays.holds(line.when(), published, player)
                && line.boxes().stream().anyMatch(box -> Overlays.holds(box.when(), published, player));
    }

    /**
     * Makes a view hold exactly {@code wanted}, in that order. New bars are
     * made here and put on the screen by the caller once they are filled in.
     */
    private void arrange(View view, List<BossBarDefinitions.Bar> wanted, Player player) {
        Set<ContentId> keep = new HashSet<>();
        for (BossBarDefinitions.Bar bar : wanted) {
            keep.add(bar.info().id());
        }
        for (Iterator<Shown> it = view.shown.values().iterator(); it.hasNext(); ) {
            Shown shown = it.next();
            if (!keep.contains(shown.info.id())) {
                shown.bar.hide(player);
                it.remove();
            }
        }
        // What is left is in order when it is the start of what is wanted;
        // the rest then go on underneath. Otherwise one belongs above
        // something already there, and the only way up is to start again.
        int index = 0;
        for (ContentId id : view.shown.keySet()) {
            if (!wanted.get(index++).info().id().equals(id)) {
                index = 0;
                break;
            }
        }
        if (index == 0 && !view.shown.isEmpty()) {
            // Each keeps where it was: a line that takes turns does not start over.
            Map<ContentId, Shown> had = new HashMap<>(view.shown);
            view.shown.clear();
            for (BossBarDefinitions.Bar bar : wanted) {
                Shown shown = had.get(bar.info().id());
                if (shown != null && shown.sent) {
                    shown.bar.hide(player);
                    shown.sent = false;
                }
                view.shown.put(bar.info().id(), shown != null ? shown : make(bar));
            }
            return;
        }
        for (; index < wanted.size(); index++) {
            BossBarDefinitions.Bar bar = wanted.get(index);
            view.shown.put(bar.info().id(), make(bar));
        }
    }

    private Shown make(BossBarDefinitions.Bar bar) {
        return new Shown(bar, surface.bossBar(bar.info().color(), bar.info().style()));
    }

    /** Fills one bar in for its player, sending only what changed. */
    private void fill(Shown shown, Map<String, String> published, Player player) {
        List<PlayerBossBar.Part> title = title(shown, published, player);
        if (!title.equals(shown.title)) {
            shown.title = title;
            shown.bar.title(title);
        }
        double progress = 0;
        if (shown.info.bar()) {
            OptionalDouble read = BossBarDefinitions.progress(
                    OverlayRuntime.fill(shown.info.progress(), published, player));
            // One that is not a number yet (a placeholder nobody has set) leaves the bar where it was.
            progress = read.isPresent() ? read.getAsDouble() : shown.progress < 0 ? 1 : shown.progress;
        }
        if (progress != shown.progress) {
            shown.progress = progress;
            shown.bar.progress(progress);
        }
    }

    /** What a bar's title says now: its line, each box of it that holds, with its panel behind its words. */
    private List<PlayerBossBar.Part> title(Shown shown, Map<String, String> published, Player player) {
        BossBarDefinitions.Line line = turn(shown, published, player);
        if (line == null) {
            return List.of();
        }
        boolean bare = plain.test(player.getUniqueId());
        List<BossBarLayout.Filled> boxes = new ArrayList<>(line.boxes().size());
        for (BossBarDefinitions.Box box : line.boxes()) {
            if (Overlays.holds(box.when(), published, player)) {
                boxes.add(new BossBarLayout.Filled(format(box.text(), published, player),
                        bare ? null : box.panel(), box.codepoint()));
            }
        }
        // Eight pixels are two spaces, which need none of the pack's characters.
        return BossBarLayout.compose(boxes, bare ? 8 : shown.written.gap()).parts();
    }

    /** Which line is up: the one that was until its time is up or it stops holding, then the next that holds. */
    private BossBarDefinitions.Line turn(Shown shown, Map<String, String> published, Player player) {
        List<BossBarDefinitions.Line> lines = shown.written.lines();
        if (lines.size() == 1) {
            return holds(lines.get(0), published, player) ? lines.get(0) : null;
        }
        if (shown.line >= 0 && now < shown.lineUntil && holds(lines.get(shown.line), published, player)) {
            return lines.get(shown.line);
        }
        for (int step = 1; step <= lines.size(); step++) {
            int index = Math.floorMod(shown.line + step, lines.size());
            if (holds(lines.get(index), published, player)) {
                shown.line = index;
                shown.lineUntil = now + lines.get(index).ticks();
                return lines.get(index);
            }
        }
        // None holds, or there are none: looked at again when it is next filled in.
        shown.lineUntil = now + shown.info.update();
        return null;
    }

    /** Takes all of a player's boss bars off their screen. */
    private static void take(View view, Player player) {
        synchronized (view) {
            for (Shown shown : view.shown.values()) {
                shown.bar.hide(player);
            }
            view.shown.clear();
        }
    }

    /**
     * The text as it is sent: placeholders filled for this player, then
     * colours ({@code &} codes, hex and MiniMessage, which a placeholder's own
     * {@code §} codes go through too), then text effects, then icons. Icons go
     * last because each hands back the colour in force before it.
     */
    private String format(String text, Map<String, String> published, Player player) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String filled = OverlayRuntime.fill(text, published, player);
        return icons.formatNow(TextColours.colour(filled));
    }
}
