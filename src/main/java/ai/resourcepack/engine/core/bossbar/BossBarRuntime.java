package ai.resourcepack.engine.core.bossbar;

import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.api.BossBarInfo;
import ai.resourcepack.engine.api.BossBars;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.core.Regions;
import ai.resourcepack.engine.core.TextColours;
import ai.resourcepack.engine.core.font.IconsImpl;
import ai.resourcepack.engine.core.font.OverlayRuntime;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shows boss bars. Internal; {@link BossBars} is what a plugin sees.
 *
 * <p>One timer walks the players online. For each it works out which boss
 * bars they should have, puts those on their screen in order, and fills in the
 * text and progress of each one that is due. Every bar is a Bukkit boss bar
 * with that one player on it, because the text is theirs alone; nothing here
 * touches a boss bar another plugin or a mob made.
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
    private final NamespacedKey hiddenKey;

    private volatile Map<ContentId, BossBarInfo> bars = Map.of();
    /** All of them, top to bottom: the highest priority first. */
    private volatile List<BossBarInfo> ordered = List.of();
    /** Counts the reloads, so every bar on a screen is made again from what the pack says now. */
    private volatile int generation;

    private final Map<UUID, View> views = new ConcurrentHashMap<>();
    private final Map<UUID, Set<ContentId>> added = new ConcurrentHashMap<>();
    private final Map<UUID, Set<ContentId>> removed = new ConcurrentHashMap<>();

    private Tasks.Handle task;
    /** Each player's part of the loop, on their own thread (their region's, on Folia). */
    private Regions.Fanout<Player> ticking;
    private volatile long now;

    /** What one player is being shown. */
    private static final class View {
        final Map<ContentId, Shown> shown = new LinkedHashMap<>();
        int generation;
        volatile long due;
    }

    /** One boss bar on one screen. */
    private static final class Shown {
        final BossBarInfo info;
        final BossBar bar;
        String title = "";
        double progress = -1;
        boolean sent;
        long due;

        Shown(BossBarInfo info, BossBar bar) {
            this.info = info;
            this.bar = bar;
        }
    }

    public BossBarRuntime(Plugin plugin, IconsImpl icons, OverlayRuntime values) {
        this.plugin = plugin;
        this.icons = icons;
        this.values = values;
        this.hiddenKey = new NamespacedKey(plugin, "bossbar_hidden");
    }

    /** Replaces the boss bars, as a reload does. Everybody's are made again at once. */
    public void replace(BossBarDefinitions.Result loaded) {
        Map<ContentId, BossBarInfo> next = loaded == null ? Map.of() : loaded.bars();
        List<BossBarInfo> sorted = new ArrayList<>(next.values());
        sorted.sort((a, b) -> a.priority() != b.priority()
                ? Integer.compare(b.priority(), a.priority())
                : a.id().compareTo(b.id()));
        bars = next;
        ordered = List.copyOf(sorted);
        generation++;
        for (Set<ContentId> ids : added.values()) {
            ids.removeIf(id -> !next.containsKey(id));
        }
        for (Set<ContentId> ids : removed.values()) {
            ids.removeIf(id -> !next.containsKey(id));
        }
        for (View view : views.values()) {
            view.due = 0;
        }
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
        for (View view : views.values()) {
            take(view);
        }
        views.clear();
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
        return id == null ? Optional.empty() : Optional.ofNullable(bars.get(id));
    }

    @Override
    public boolean show(Player player, ContentId id) {
        if (player == null || id == null || !bars.containsKey(id)) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        Set<ContentId> minus = removed.get(uuid);
        if (minus != null) {
            minus.remove(id);
        }
        added.computeIfAbsent(uuid, key -> ConcurrentHashMap.newKeySet()).add(id);
        setHidden(player, false);
        return true;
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
        removed.computeIfAbsent(uuid, key -> ConcurrentHashMap.newKeySet()).add(id);
        soon(player);
        return true;
    }

    @Override
    public void reset(Player player) {
        if (player != null) {
            added.remove(player.getUniqueId());
            removed.remove(player.getUniqueId());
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
            take(view);
        }
        added.remove(id);
        removed.remove(id);
    }

    /** Has a player's boss bars looked at again on the next pass, rather than when they were next due. */
    private void soon(Player player) {
        View view = views.get(player.getUniqueId());
        if (view != null) {
            view.due = 0;
        }
    }

    private void tick() {
        now += PERIOD;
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
        View view = views.computeIfAbsent(player.getUniqueId(), key -> new View());
        synchronized (view) {
            int current = generation;
            if (view.generation != current) {
                take(view);
                view.generation = current;
            }
            arrange(view, wanted(player));

            long next = now + IDLE;
            Map<String, String> published = null;
            for (Shown shown : view.shown.values()) {
                if (now >= shown.due) {
                    if (published == null) {
                        published = values.values(player);
                    }
                    fill(shown, published, player);
                    shown.due = now + shown.info.update();
                }
                if (!shown.sent) {
                    // After the fill, so the first thing a player is sent is the finished bar.
                    shown.bar.addPlayer(player);
                    shown.sent = true;
                }
                next = Math.min(next, shown.due);
            }
            view.due = next;
        }
    }

    /** The boss bars a player should have now, top to bottom. */
    private List<BossBarInfo> wanted(Player player) {
        if (hidden(player)) {
            return List.of();
        }
        Set<ContentId> plus = added.getOrDefault(player.getUniqueId(), Set.of());
        Set<ContentId> minus = removed.getOrDefault(player.getUniqueId(), Set.of());
        String world = player.getWorld().getName();
        List<BossBarInfo> out = new ArrayList<>();
        for (BossBarInfo info : ordered) {
            if (minus.contains(info.id())) {
                continue;
            }
            if (!plus.contains(info.id())) {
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
            out.add(info);
        }
        return out;
    }

    /**
     * Makes a view hold exactly {@code wanted}, in that order. New bars are
     * made here and put on the screen by the caller once they are filled in.
     */
    private static void arrange(View view, List<BossBarInfo> wanted) {
        Set<ContentId> keep = new java.util.HashSet<>();
        for (BossBarInfo info : wanted) {
            keep.add(info.id());
        }
        for (Iterator<Shown> it = view.shown.values().iterator(); it.hasNext(); ) {
            Shown shown = it.next();
            if (!keep.contains(shown.info.id())) {
                shown.bar.removeAll();
                it.remove();
            }
        }
        // What is left is in order when it is the start of what is wanted;
        // the rest then go on underneath. Otherwise one belongs above
        // something already there, and the only way up is to start again.
        int index = 0;
        for (ContentId id : view.shown.keySet()) {
            if (!wanted.get(index++).id().equals(id)) {
                take(view);
                index = 0;
                break;
            }
        }
        for (; index < wanted.size(); index++) {
            BossBarInfo info = wanted.get(index);
            view.shown.put(info.id(), new Shown(info,
                    Bukkit.createBossBar("", BarColor.valueOf(info.color()), BarStyle.valueOf(info.style()))));
        }
    }

    /** Fills one bar in for its player, sending only what changed. */
    private void fill(Shown shown, Map<String, String> published, Player player) {
        String title = format(shown.info.text(), published, player);
        if (!title.equals(shown.title)) {
            shown.title = title;
            shown.bar.setTitle(title);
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
            shown.bar.setProgress(progress);
        }
    }

    /** Takes all of a player's boss bars off their screen. */
    private static void take(View view) {
        synchronized (view) {
            for (Shown shown : view.shown.values()) {
                shown.bar.removeAll();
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
