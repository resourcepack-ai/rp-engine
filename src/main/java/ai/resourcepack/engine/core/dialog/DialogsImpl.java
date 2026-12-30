package ai.resourcepack.engine.core.dialog;

import ai.resourcepack.dialogruntime.DialogBars;
import ai.resourcepack.dialogruntime.DialogConditions;
import ai.resourcepack.dialogruntime.DialogItems;
import ai.resourcepack.dialogruntime.DialogPackets;
import ai.resourcepack.dialogruntime.DialogPlaceholders;
import ai.resourcepack.dialogruntime.DialogRows;
import ai.resourcepack.dialogruntime.DialogSlots;
import ai.resourcepack.dialogruntime.DialogSnbt;
import ai.resourcepack.dialogruntime.DialogSorts;
import ai.resourcepack.dialogruntime.DialogStamps;
import ai.resourcepack.dialogruntime.DialogVariables;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.Regions;
import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.DialogInfo;
import ai.resourcepack.engine.api.DialogOpening;
import ai.resourcepack.engine.api.Dialogs;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Opening dialogs. The implementation behind {@link Dialogs}.
 *
 * <p>Two things happen here and they are a long way apart in time. The
 * catalogue is replaced whenever content loads, and the datapack is rewritten
 * with it ({@link DialogDatapack}); showing one is a command dispatched from
 * the console, later.
 *
 * <p><b>A command rather than an API call</b> — {@code /dialog show} — because
 * Bukkit has no dialog API at all and Paper's is Paper's. The engine compiles
 * against Spigot and runs on both, and a vanilla command that has existed
 * since the feature did works the same on every server that has the feature.
 * The cost is that opening one is a console dispatch; the benefit is that
 * nothing here has to be written twice.
 *
 * <p><b>The dialog travels IN the command, which is why none of this needs a
 * restart.</b> {@code /dialog show} takes either a registry id or a whole
 * dialog written out in SNBT, and it has taken both since the first snapshot
 * that had dialogs at all — the same version this engine requires for them. So
 * the ordinary route hands the game the dialog itself ({@link DialogSnbt}) and
 * the registry is not consulted: a dialog that arrived in a push thirty
 * seconds ago opens now, and one edited in Studio opens as edited rather than
 * as the copy some earlier start happened to read.
 *
 * <p>Naming the id is still the fallback, for the narrow case of a dialog SNBT
 * cannot carry — a control character inside a string is the realistic one. That
 * route does need the restart, and is the only thing left that does.
 */
public final class DialogsImpl implements Dialogs {

    private final DialogDatapack datapack;
    private final boolean supported;
    /** Each player's own values for the dialogs' bound controls. Null in a test with none. */
    private final DialogVariables variables;
    /**
     * What plugins have published for each player — the overlays' values, which
     * a dialog prints too ({@link #set}). Null in a test with none.
     */
    private final ai.resourcepack.engine.core.font.OverlayRuntime published;

    private volatile Map<ContentId, DialogInfo> dialogs = Map.of();

    /**
     * What each player has picked up in a dialog whose items move, and the
     * containers a dialog's slots can show: see {@link DialogSlots}. Without
     * the plugin (a test) only the ones that keep nothing of their own.
     */
    private volatile DialogSlots<ContentId> slots = new DialogSlots<>(null);

    /** The commands dialogs are opened with ({@code /shop}); null until {@link #attach}. */
    private volatile DialogCommands commands;

    /**
     * The dialog each player was last shown, and what it was opened with — so
     * a click that changes one of their values can open it again, drawn in the
     * new state, about the same somebody. Weak on the player: a session that
     * ends takes its entry with it.
     *
     * <p>It is also what every {@code /rp page}, {@code /rp slot} and list pick
     * is checked against, so it does not last for ever: see {@link #current}.
     */
    private final Map<Player, Entry> lastShown = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /**
     * How long a dialog counts as the one a player is looking at, since it was
     * last drawn for them or clicked in. The game does not tell the server when
     * a dialog is closed with Escape, so without a limit a player shown a vault
     * once could type its {@code /rp slot} and {@code /rp page} commands for the
     * rest of their session. Every page turn and item move draws the dialog
     * again, so this is ten minutes of doing nothing in it, not ten minutes in
     * all.
     */
    static final long SHOWN_FOR_MILLIS = java.util.concurrent.TimeUnit.MINUTES.toMillis(10);

    /**
     * How many dialogs each player has been shown, so an answer to a click can
     * tell whether one arrived since ({@link #answerClick}). Weak on the player.
     */
    private final Map<Player, Long> shows = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** For scheduling an answer to a click; null until {@link #attach}. */
    private volatile org.bukkit.plugin.Plugin plugin;

    /** Milliseconds, from any fixed origin. Replaced in a test. */
    private volatile java.util.function.LongSupplier clock = () -> System.nanoTime() / 1_000_000L;

    /**
     * A dialog shown, when, and the permissions the player held that opening
     * it may have depended on: the dialog's own {@code permission}, held as it
     * opened, and those of the dialog it was followed from. A player who loses
     * one of them loses the dialog too.
     */
    private record Entry(Shown shown, long at, Set<String> gates, Opening opening) {
    }

    /** Numbers every {@link Opening}. */
    private final java.util.concurrent.atomic.AtomicLong openings = new java.util.concurrent.atomic.AtomicLong();

    /**
     * One opening of a dialog: the API's {@link DialogOpening}. Current for as
     * long as the player's {@link Entry} holds it, which every redraw that
     * FOLLOWS from the dialog carries on and every dialog opened afresh
     * replaces. Weak on the player, since the entries' map is.
     */
    final class Opening implements DialogOpening {
        private final long id = openings.incrementAndGet();
        private final java.util.UUID playerId;
        private final java.lang.ref.WeakReference<Player> player;
        private final ContentId dialog;
        private volatile long revision;
        private volatile Map<String, String> values = Map.of();
        /** The page last sent and its JSON as the player holds it, stamps left out: what {@link #clickedOutdated} reads. */
        private volatile ContentId sentPage;
        private volatile String sent;
        /** The drawing the click now being answered came from; -1 for one that does not say. */
        private volatile long clicked = -1;
        /** A plugin is answering the last click, so the engine is not to close the dialog over it. */
        private volatile boolean kept;

        private Opening(Player player, ContentId dialog) {
            this.playerId = player.getUniqueId();
            this.player = new java.lang.ref.WeakReference<>(player);
            this.dialog = dialog;
        }

        private Entry entry() {
            Player viewer = player.get();
            Entry entry = viewer == null ? null : currentEntry(viewer);
            return entry != null && entry.opening() == this ? entry : null;
        }

        @Override
        public long id() {
            return id;
        }

        @Override
        public java.util.UUID playerId() {
            return playerId;
        }

        @Override
        public ContentId dialog() {
            return dialog;
        }

        @Override
        public boolean isCurrent() {
            return entry() != null;
        }

        @Override
        public long revision() {
            return revision;
        }

        @Override
        public Optional<ContentId> page() {
            Entry entry = entry();
            return entry == null ? Optional.empty() : Optional.of(entry.shown().id());
        }

        @Override
        public Optional<String> openDropdown() {
            Player viewer = player.get();
            return page().flatMap(page -> info(viewer, page).map(info ->
                    DialogStamps.openDropdown(page.toString(), info.variables()::containsKey)));
        }

        @Override
        public Map<String, String> values() {
            return values;
        }

        @Override
        public boolean refresh(Map<String, String> changes) {
            return onThread((viewer, entry) -> redraw(viewer, entry, entry.shown().id(), changes));
        }

        @Override
        public boolean turnTo(ContentId page, Map<String, String> changes) {
            Player viewer = player.get();
            return viewer != null && page != null && info(viewer, page).isPresent()
                    && onThread((on, entry) -> redraw(on, entry, page, changes));
        }

        private boolean redraw(Player viewer, Entry entry, ContentId page, Map<String, String> changes) {
            return open(viewer, page, changed(entry.shown().values(), changes), true, this);
        }

        /** Runs {@code work} while this is current: here on the player's own thread, else there a moment later. */
        private boolean onThread(java.util.function.BiPredicate<Player, Entry> work) {
            Entry entry = entry();
            Player viewer = player.get();
            if (entry == null || viewer == null) {
                return false;
            }
            org.bukkit.plugin.Plugin scheduler = plugin;
            if (scheduler == null || Tasks.owns(viewer)) {
                return work.test(viewer, entry);
            }
            Tasks.on(scheduler, viewer, () -> {
                Entry then = entry();
                if (then != null) {
                    work.test(viewer, then);
                }
            });
            return true;
        }

        @Override
        public boolean replace(ContentId next, Map<String, String> with) {
            return onThread((viewer, entry) -> show(viewer, next, with));
        }

        @Override
        public boolean close() {
            return onThread((viewer, entry) -> {
                DialogsImpl.this.close(viewer);
                return true;
            });
        }
    }

    /** {@code values} with {@code changes} over them, a null taking one away. Names are matched without regard to case, as they are read. */
    static Map<String, String> changed(Map<String, String> values, Map<String, String> changes) {
        if (changes == null || changes.isEmpty()) {
            return values;
        }
        Map<String, String> out = new LinkedHashMap<>(values);
        changes.forEach((name, value) -> {
            out.keySet().removeIf(had -> had.equalsIgnoreCase(name));
            if (value != null) {
                out.put(name, value);
            }
        });
        return out;
    }

    @Override
    public Optional<DialogOpening> opening(Player viewer) {
        Entry entry = currentEntry(viewer);
        return entry == null ? Optional.empty() : Optional.of(entry.opening());
    }

    /**
     * Whether a click stamped with {@code opening} was made in a dialog that
     * something else has been opened over since: it was on its way as the new
     * one was sent, and is not a click on that. False when the player has no
     * dialog now, so the command answers for itself.
     */
    boolean fromAnotherOpening(Player viewer, DialogStamps.Click click) {
        Entry entry = click.stamped() ? currentEntry(viewer) : null;
        return entry != null && entry.opening().id != click.opening();
    }

    /** Notes which drawing the click about to run came from, for {@link #clickedOutdated}. */
    void noteClick(Player viewer, DialogStamps.Click click) {
        Entry entry = currentEntry(viewer);
        if (entry != null) {
            entry.opening().clicked = click.revision();
        }
    }

    /**
     * Whether {@code command}, a click in the player's dialog, was made on an
     * earlier drawing than the one last sent. One of the engine's own commands
     * says which it came from; any other is held against what was sent, whose
     * placeholders are filled, so {@code buy sword} is not a click on a page
     * that says {@code buy axe}. False when there is nothing to tell by.
     */
    boolean clickedOutdated(Player viewer, String command) {
        Entry entry = currentEntry(viewer);
        if (entry == null) {
            return false;
        }
        Opening opening = entry.opening();
        if (opening.clicked >= 0) {
            return opening.clicked < opening.revision;
        }
        return command != null && opening.sent != null && entry.shown().id().equals(opening.sentPage)
                && !DialogLinks.runsCommand(opening.sent, command);
    }

    /**
     * Leaves the player's dialog as it is after the click being answered: a
     * plugin has taken it on, or refused it, and a Seamless dialog would
     * otherwise be closed on the next tick for opening nothing.
     */
    public void keepOpen(Player viewer) {
        Entry entry = currentEntry(viewer);
        if (entry != null) {
            entry.opening().kept = true;
        }
    }

    /** What is to be done about a click on a control, once the plugins have been asked. */
    public enum Control {
        /** Keep the value, and draw the dialog with it. */
        APPLY,
        /** Keep the old value, and draw the dialog again showing that. */
        REFUSED,
        /** A plugin is answering it: nothing at all. */
        HANDLED
    }

    /**
     * Asks the plugins about a player's click on a control:
     * {@code DialogControlEvent} for every one, then
     * {@code DialogSettingChangeEvent} when their setting would change.
     *
     * @param turnsTo the page the click goes to as well (a pick from an open
     *                dropdown), or null
     */
    public Control control(Player viewer, String name, String value, ContentId turnsTo) {
        Entry entry = currentEntry(viewer);
        if (entry != null && ai.resourcepack.engine.api.event.DialogControlEvent.getHandlerList().getRegisteredListeners().length > 0) {
            Shown shown = entry.shown();
            ai.resourcepack.engine.api.event.DialogControlEvent event = new ai.resourcepack.engine.api.event.DialogControlEvent(
                    viewer, entry.opening(), shown.id(), name, lookup(viewer, shown.values()).apply(name).orElse(null),
                    value, turnsTo == null ? shown.id() : turnsTo, clickedOutdated(viewer, null));
            Bukkit.getPluginManager().callEvent(event);
            if (event.isHandled()) {
                entry.opening().kept = true;
                return Control.HANDLED;
            }
        }
        if (ai.resourcepack.engine.api.event.DialogSettingChangeEvent.getHandlerList().getRegisteredListeners().length > 0) {
            String old = variables.get(viewer, name).orElse(null);
            if (!value.equals(old)) {
                ai.resourcepack.engine.api.event.DialogSettingChangeEvent event = new ai.resourcepack.engine.api.event.DialogSettingChangeEvent(
                        viewer, entry == null ? null : entry.shown().id(), name, old, value);
                Bukkit.getPluginManager().callEvent(event);
                if (event.isCancelled()) {
                    return Control.REFUSED;
                }
            }
        }
        return Control.APPLY;
    }

    /**
     * Whether the player's click may turn them to {@code to}:
     * {@code DialogPageChangeEvent}. Refused, the page they are on stays: as it
     * is, or drawn again when the client has put its waiting screen over it.
     */
    public boolean mayTurn(Player viewer, ContentId to) {
        Entry entry = currentEntry(viewer);
        if (entry == null || entry.shown().id().equals(to)
                || ai.resourcepack.engine.api.event.DialogPageChangeEvent.getHandlerList().getRegisteredListeners().length == 0) {
            return true;
        }
        ai.resourcepack.engine.api.event.DialogPageChangeEvent event = new ai.resourcepack.engine.api.event.DialogPageChangeEvent(
                viewer, entry.opening(), entry.shown().id(), to);
        Bukkit.getPluginManager().callEvent(event);
        if (!event.isCancelled()) {
            return true;
        }
        entry.opening().kept = true;
        if (info(viewer, entry.shown().id()).map(info -> waitsForResponse(info.json())).orElse(false)) {
            entry.opening().refresh();
        }
        return false;
    }

    /**
     * A dialog as it was shown to somebody, and the pages its links turn to on
     * the client, without asking the server ({@link #instantPages}) — which the
     * player may be looking at instead by now.
     */
    public record Shown(ContentId id, Map<String, String> values, Set<ContentId> reach) {
        public Shown(ContentId id, Map<String, String> values) {
            this(id, values, Set.of());
        }
    }

    /**
     * How far a dialog's pages are followed looking for the ones that turn on
     * the client. Above the most pages a Studio dialog may have (99).
     */
    private static final int MAX_PAGES = 128;

    /**
     * Each player's own version of a pushed dialog. Null until told, which
     * opens the catalogue's for everybody.
     *
     * <p>Same gate the overlays have and for the same reason: a pushed
     * dialog's picture is a glyph that only exists in the pack Studio sent to
     * one player, so opening it for anybody else is a screen of missing-glyph
     * boxes — and on a server where several people sync, "anybody holding a
     * pushed pack" is not the same as holding THIS one, which is what the gate
     * used to ask. The engine's own content is not gated — a server's bundle
     * is what its players are already wearing.
     */
    private volatile java.util.function.BiFunction<Player, ContentId, Optional<DialogInfo>> pushedView;

    public DialogsImpl(DialogDatapack datapack, boolean supported) {
        this(datapack, supported, null, null);
    }

    public DialogsImpl(DialogDatapack datapack, boolean supported, DialogVariables variables) {
        this(datapack, supported, variables, null);
    }

    public DialogsImpl(DialogDatapack datapack, boolean supported, DialogVariables variables,
                       ai.resourcepack.engine.core.font.OverlayRuntime published) {
        this.datapack = datapack;
        this.supported = supported;
        this.variables = variables;
        this.published = published;
    }

    /** Says how to find a player's own version of a pushed dialog: their push's, or empty. */
    public void pushedView(java.util.function.BiFunction<Player, ContentId, Optional<DialogInfo>> view) {
        this.pushedView = view;
    }

    /** This server's icons, which a Studio dialog's picture can name: see {@link DialogIcons}. */
    private volatile ai.resourcepack.engine.api.Icons icons;

    /** Says where this server's icons are, for the icons a Studio dialog's picture names. */
    public void icons(ai.resourcepack.engine.api.Icons icons) {
        this.icons = icons;
    }

    /**
     * An icon by the id a dialog's marker names: {@code namespace:id}, or a bare
     * id looked up in every namespace, first by id — as chat reads {@code :wave:}.
     * Its advance is the one the engine measured as it built the font.
     */
    static Optional<DialogIcons.Icon> icon(ai.resourcepack.engine.api.Icons icons, String id) {
        Optional<ai.resourcepack.engine.api.IconInfo> info = id.indexOf(':') >= 0
                ? icons.info(id)
                : icons.ids().stream().filter(c -> c.path().equals(id)).findFirst().flatMap(icons::info);
        return info.map(i -> new DialogIcons.Icon(i.character(), ai.resourcepack.engine.core.font.TextWidth.of(i.character())));
    }

    /**
     * What a dialog is for this player: the server's own as it is, and a pushed
     * one as their own push has it — empty if their push has none.
     */
    public Optional<DialogInfo> info(Player viewer, ContentId id) {
        Optional<DialogInfo> found = info(id);
        java.util.function.BiFunction<Player, ContentId, Optional<DialogInfo>> view = pushedView;
        if (found.isEmpty() || !found.get().fromPushedPack() || view == null) {
            return found;
        }
        return viewer == null ? Optional.empty() : view.apply(viewer, id);
    }

    /**
     * Replaces the catalogue and rewrites the datapack.
     *
     * <p>Both halves together, always: the file on disk IS the dialog as far
     * as the game is concerned, so a catalogue holding an id with no file
     * behind it is a command that reports success and opens nothing.
     */
    public void replace(Map<ContentId, DialogInfo> loaded) {
        this.dialogs = loaded == null ? Map.of() : Map.copyOf(loaded);
        if (supported) {
            datapack.write(this.dialogs.values());
            QuickDialogs key = quick;
            if (key != null) {
                key.update(this.dialogs.values());
            }
        }
        // And the commands dialogs are opened with: /shop for one that says so.
        DialogCommands opened = commands;
        if (opened != null) {
            opened.sync(this.dialogs.values());
        }
    }

    /** The command a dialog is opened with, as registered — {@code /shop} — or empty. */
    public Optional<String> commandOf(ContentId id) {
        DialogCommands opened = commands;
        return opened == null || id == null ? Optional.empty() : opened.label(id);
    }

    /** Whether a dialog asked for a command the server already had, and so went without. */
    public boolean commandTaken(DialogInfo info) {
        DialogCommands opened = commands;
        return opened != null && info != null && info.command().map(opened::taken).orElse(false);
    }

    /** Takes the dialogs' commands back out of the server: the plugin is going. */
    public void detach() {
        DialogCommands opened = commands;
        if (opened != null) {
            opened.clear();
        }
        QuickDialogs key = quick;
        if (key != null) {
            key.close();
        }
    }

    @Override
    public Collection<ContentId> ids() {
        List<ContentId> out = new ArrayList<>(dialogs.keySet());
        out.sort(ContentId::compareTo);
        return List.copyOf(out);
    }

    @Override
    public Optional<DialogInfo> info(ContentId id) {
        return id == null ? Optional.empty() : Optional.ofNullable(dialogs.get(id));
    }

    @Override
    public boolean supported() {
        return supported;
    }

    @Override
    public boolean pending() {
        return supported && datapack.reloadWanted();
    }

    @Override
    public boolean canShow(Player viewer, ContentId id) {
        if (!supported || viewer == null || !viewer.isOnline()) {
            return false;
        }
        return info(viewer, id).isPresent();
    }

    @Override
    public boolean show(Player viewer, ContentId id) {
        return show(viewer, id, Map.of());
    }

    @Override
    public boolean show(Player viewer, ContentId id, Map<String, String> values) {
        return open(viewer, id, values, false, null);
    }

    /**
     * Opens a dialog the player reached FROM the one they were looking at — a
     * page turned, a move made, a setting changed: the item it was opened from
     * (a backpack) is still the one its slots show. {@link #show} is for a
     * dialog opened afresh, which forgets it.
     */
    public boolean follow(Player viewer, ContentId id, Map<String, String> values) {
        Entry entry = currentEntry(viewer);
        return open(viewer, id, values, true, entry == null ? null : entry.opening());
    }

    /**
     * Opens a dialog from an item in the player's hand — an item's
     * {@code dialog:} action. When the dialog's slots show the item's own
     * contents, the item is the backpack they show; see
     * {@link DialogSlots#openFrom}.
     */
    public DialogSlots.Opening showFrom(Player viewer, ContentId id, Map<String, String> values,
                                        org.bukkit.inventory.ItemStack used) {
        Optional<DialogInfo> info = viewer == null ? Optional.empty() : info(viewer, id);
        DialogSlots.Opening opening = info.isPresent()
                ? slots.openFrom(viewer, id, info.get().json(), used)
                : DialogSlots.Opening.NOT_A_BACKPACK;
        if (opening == DialogSlots.Opening.STACKED || opening == DialogSlots.Opening.NOT_HELD) {
            return opening;
        }
        // Opened afresh either way; "followed" only keeps the backpack bound.
        open(viewer, id, values, opening == DialogSlots.Opening.BOUND, null);
        return opening;
    }

    /**
     * @param in the opening this is another drawing of, or null for a new one
     */
    private boolean open(Player viewer, ContentId id, Map<String, String> values, boolean followed, Opening in) {
        if (!canShow(viewer, id)) {
            return false;
        }
        DialogInfo info = info(viewer, id).orElse(null);
        if (info == null) {
            return false;
        }
        Opening opening = in == null ? new Opening(viewer, id) : in;
        // A server's own rules about when a dialog may open: the API's event.
        // Only on a running server, which is what attach() says this is.
        if (plugin != null) {
            ai.resourcepack.engine.api.event.DialogOpenEvent asked =
                    new ai.resourcepack.engine.api.event.DialogOpenEvent(viewer, id, values, followed, opening);
            Bukkit.getPluginManager().callEvent(asked);
            if (asked.isCancelled()) {
                return false;
            }
        }
        String named = id.namespace() + ":" + id.path();
        String json = filled(viewer, info.json(), values);
        // A Studio dialog's live progress bars, filled from the numbers the
        // pass above has just put in their markers: DialogBars.
        json = DialogBars.fill(json);
        // The player's own items in a Studio dialog's inventory slots, the one
        // they have picked up lit, and no item tooltip this server would refuse
        // the dialog over: DialogItems.
        slots.shown(viewer, id, followed);
        json = DialogItems.fill(json, slots.reader(viewer), slots.held(viewer, id).orElse(null), info.itemIcons());
        // This server's own icons where a Studio dialog's picture names one,
        // each brought to the room it was given: DialogIcons. After the
        // placeholders, so an icon's id can hold one.
        ai.resourcepack.engine.api.Icons known = icons;
        if (known != null && DialogIcons.any(json)) {
            json = DialogIcons.fill(json, name -> icon(known, name));
        }
        // Its links to pages the client already holds as they are turn there
        // without a round trip: see instantPages.
        // Followed from what this player can see: a link in a piece hidden from
        // them reaches nothing they could turn to.
        Set<ContentId> instant = instantPages(viewer, id, visibleJson(viewer, id, values).orElse(info.json()));
        if (!instant.isEmpty()) {
            json = DialogLinks.swap(json, instant::contains);
        }
        Shown shown = new Shown(id, values == null ? Map.of() : Map.copyOf(values), instant);
        // Last, so nothing above reads one: which drawing this is, on every
        // click of the engine's own, for telling a late one (DialogStamps).
        String plain = json;
        json = DialogStamps.stamp(json, opening.id, opening.revision + 1);

        // Decode JSON directly so multiline text and other values need not
        // pass through the command parser or wait for the datapack registry.
        if (DialogPackets.show(viewer, json)) {
            remember(viewer, shown, followed, opening, plain);
            return true;
        }
        // Null when the codec read it and something else went wrong, or there
        // is no direct route on this server.
        String refused = DialogPackets.lastRefusal();

        // The dialog itself, in the command. Nothing needs to be in the
        // registry for this, so nothing needs a restart — see the class note.
        Optional<String> inline = DialogSnbt.of(json);
        if (inline.isPresent() && dispatch(dialogCommand(viewer, "show @s " + inline.get()),
                named, false) == Outcome.SHOWN) {
            remember(viewer, shown, followed, opening, plain);
            return true;
        }

        // The old route, kept for the dialog the line above could not carry.
        // Reached in two cases and they want telling apart: SNBT had no
        // spelling for something in the JSON, or the game refused what was
        // written. Either way the registry is worth trying, because a server
        // that has been restarted since the last content load has the dialog
        // in it and this still works.
        // Its own refusal is worth a line only when the dialog never got that
        // far as itself: otherwise it says the id is not in the registry, which
        // reads like the problem and is not.
        Outcome byName = dispatch(dialogCommand(viewer, "show @s " + named), named,
                inline.isEmpty() && refused == null);
        if (byName == Outcome.SHOWN) {
            remember(viewer, shown, followed, opening, plain);
            // A show that worked is the only proof available that the server
            // has read what was written — nothing can ask the registry
            // directly. So it is what clears the flag, and without this
            // `pending()` stayed true for the life of the process.
            datapack.read();
            return true;
        }
        if (byName == Outcome.REFUSED) {
            datapack.unread();
            // Both routes are out. Say WHICH, once: "the file is on disk and
            // unread" and "this dialog is not something a command can carry"
            // are different problems with different fixes, and reporting the
            // first for the second would send somebody restarting over a stray
            // newline in a string.
            if (inline.isEmpty()) {
                Bukkit.getLogger().warning(Messages.get("console.dialogs.could-not-be-opened-as",
                        "name", named, "enable-command", DialogDatapack.enableCommand()));
            } else if (refused != null) {
                Bukkit.getLogger().warning(Messages.get("console.dialogs.game-will-not-read-that",
                        "name", named, "refused", refused));
            } else {
                Bukkit.getLogger().info(Messages.get("console.dialogs.was-refused-both-as-itself", "name", named));
            }
        }
        return false;
    }

    /**
     * The pages a player can be turned to from {@code from} by the client alone.
     *
     * <p>A {@code show_dialog} by id opens the copy in the registry the server
     * synced at join, with no round trip — see {@link DialogDatapack}. That
     * copy is the file written before this server last started, so a link may
     * go that way only to a page whose copy is EXACTLY what this player would be
     * sent, and only to one with nothing per-player in it, since nothing fills a
     * placeholder in a registry copy. And it is all or nothing for everything
     * reachable from here: the registry's pages link to each other the same way,
     * so a client that has turned to one can go on turning without the server,
     * and every page it could reach has to be the player's own — one stale page
     * would be a screen of somebody else's push, or of missing glyphs.
     *
     * <p>Empty whenever any of that cannot be shown: no restart since the
     * dialog was pushed, a different push for this player, the pack disabled
     * in this world, a server the engine cannot ask. Every link then stays the
     * {@code /rp page} it was, which is a round trip and always correct.
     */
    Set<ContentId> instantPages(Player viewer, ContentId from, String json) {
        return instantPages(from, json, next -> info(viewer, next));
    }

    /**
     * Whether a dialog's page links turn on the client, for the server's own
     * copy of it: what {@code /rp dialogs} says beside each one. Null for a
     * dialog with no page links at all.
     */
    public Boolean pagesTurnInstantly(ContentId id) {
        DialogInfo info = info(id).orElse(null);
        if (info == null || DialogLinks.targets(info.json()).isEmpty()) {
            return null;
        }
        return !instantPages(id, info.json(), this::info).isEmpty();
    }

    private Set<ContentId> instantPages(ContentId from, String json,
                                        java.util.function.Function<ContentId, Optional<DialogInfo>> lookup) {
        // Nor while a plugin wants to hear of every turn (DialogPageChangeEvent).
        if (!datapack.instantPossible() || from == null || json == null
                || ai.resourcepack.engine.api.event.DialogPageChangeEvent.getHandlerList().getRegisteredListeners().length > 0) {
            return Set.of();
        }
        // Every page reachable from here by page links, as this player has it.
        Map<ContentId, String> pages = new LinkedHashMap<>();
        pages.put(from, json);
        Deque<ContentId> todo = new ArrayDeque<>(DialogLinks.targets(json));
        while (!todo.isEmpty() && pages.size() < MAX_PAGES) {
            ContentId next = todo.poll();
            if (pages.containsKey(next)) {
                continue;
            }
            Optional<DialogInfo> page = lookup.apply(next);
            if (page.isPresent()) {
                pages.put(next, page.get().json());
                todo.addAll(DialogLinks.targets(page.get().json()));
            }
        }
        if (pages.size() == 1) {
            return Set.of();
        }
        Set<ContentId> out = new LinkedHashSet<>();
        for (Map.Entry<ContentId, String> page : pages.entrySet()) {
            // Nothing filled per player can come from the registry's copy: not a
            // placeholder, not a player's inventory in a page's slots, not a
            // piece only some players see, and not a server icon.
            if (DialogDatapack.servedOnly(page.getValue())) {
                continue;
            }
            if (!datapack.registered(page.getKey(), DialogDatapack.fileContent(page.getValue(), pages))) {
                return Set.of();
            }
            out.add(page.getKey());
        }
        return Set.copyOf(out);
    }

    /**
     * Follows a player the client turned to another page by itself. A command
     * held by a click on one of the pages they could have reached, and not by
     * the page they were sent, says that is where they are — so a
     * {@link #reopen} after it (a store's Buy button, say) reopens that page
     * rather than the one they came from.
     */
    public void noteCommand(Player viewer, String command) {
        Entry entry = command == null ? null : currentEntry(viewer);
        Shown shown = entry == null ? null : entry.shown();
        if (shown == null || shown.reach().isEmpty()) {
            return;
        }
        String current = visibleJson(viewer, shown.id(), shown.values()).orElse(null);
        if (current != null && DialogLinks.holdsCommand(current, command)) {
            return;
        }
        for (ContentId page : shown.reach()) {
            if (page.equals(shown.id())) {
                continue;
            }
            Optional<String> json = visibleJson(viewer, page, shown.values());
            if (json.isPresent() && DialogLinks.holdsCommand(json.get(), command)) {
                lastShown.put(viewer, new Entry(new Shown(page, shown.values(), shown.reach()),
                        clock.getAsLong(), entry.gates(), entry.opening()));
                return;
            }
        }
    }

    /**
     * Whether {@code command} is what a click on the PICTURE of the dialog the
     * player was last shown runs: an area of a Studio dialog's body, which the
     * game does not click for by itself the way it does a button.
     */
    public boolean clickedPicture(Player viewer, String command) {
        Shown shown = command == null ? null : current(viewer);
        return shown != null && visibleJson(viewer, shown.id(), shown.values()).map(json -> DialogLinks.clicksCommand(json, command)).orElse(false);
    }

    /**
     * What a click on the picture of the dialog the player was last shown
     * sounds like, when {@code command} is what one runs: that click's own
     * sound, else the dialog's, else {@code fallback} (the server's configured
     * click). Empty when it was no click on a picture: a footer button clicks
     * by itself, on the client.
     */
    public Optional<DialogInfo.ClickSound> pictureClickSound(Player viewer, String command, DialogInfo.ClickSound fallback) {
        Shown shown = command == null ? null : current(viewer);
        if (shown == null || !visibleJson(viewer, shown.id(), shown.values())
                .map(json -> DialogLinks.clicksCommand(json, command)).orElse(false)) {
            return Optional.empty();
        }
        DialogInfo info = info(viewer, shown.id()).orElse(null);
        if (info != null) {
            for (DialogInfo.CommandSound sound : info.clickSounds()) {
                if (DialogLinks.sameCommand(sound.command(), command)) {
                    return Optional.of(sound.sound());
                }
            }
            if (info.clickSound().isPresent()) {
                return info.clickSound();
            }
        }
        return Optional.ofNullable(fallback);
    }

    /** The dialog a player was last shown, and what it was opened with. */
    public Optional<Shown> lastShown(Player viewer) {
        return Optional.ofNullable(current(viewer));
    }

    @Override
    public Optional<ContentId> showing(Player viewer) {
        return lastShown(viewer).map(Shown::id);
    }

    /**
     * The dialog a command is a click in: the one the player was last shown,
     * when a click in it (a button, an area of its picture, a button building
     * its command from the dialog's inputs) runs exactly {@code command}. Empty
     * for any other command.
     */
    public Optional<Shown> clicked(Player viewer, String command) {
        Shown shown = command == null ? null : current(viewer);
        if (shown == null) {
            return Optional.empty();
        }
        DialogInfo info = info(viewer, shown.id()).orElse(null);
        if (info == null || !DialogLinks.runsCommand(
                visibleJson(viewer, shown.id(), shown.values()).orElse(info.json()), command)) {
            return Optional.empty();
        }
        return Optional.of(shown);
    }

    /**
     * Lets go of a player whose click a plugin refused. A dialog still on the
     * screen stays there, as it was; one the client swapped for its "Waiting
     * for Server" screen has to be answered, since nothing else will be.
     */
    public void refuseClick(Player viewer) {
        Shown shown = current(viewer);
        DialogInfo info = shown == null ? null : info(viewer, shown.id()).orElse(null);
        if (info != null && waitsForResponse(info.json())) {
            closeAnswered(viewer, true);
        }
    }

    /**
     * The dialog a player was last shown, while it still counts as theirs: shown
     * or clicked in within {@link #SHOWN_FOR_MILLIS}, not closed by the server
     * since, and with every permission it was opened on still held. Null
     * otherwise, and the entry is forgotten.
     */
    private Shown current(Player viewer) {
        Entry entry = currentEntry(viewer);
        return entry == null ? null : entry.shown();
    }

    private Entry currentEntry(Player viewer) {
        Entry entry = viewer == null ? null : lastShown.get(viewer);
        if (entry == null) {
            return null;
        }
        boolean stale = clock.getAsLong() - entry.at() > SHOWN_FOR_MILLIS;
        if (stale || !entry.gates().stream().allMatch(viewer::hasPermission)) {
            lastShown.remove(viewer, entry);
            return null;
        }
        return entry;
    }

    /**
     * Records what a player has just been shown. A dialog reached from the one
     * before it (a page, a move) keeps that one's permissions to recheck, since
     * a second page has no permission of its own and is only as open as the
     * first.
     */
    void remember(Player viewer, Shown shown, boolean followed) {
        Entry before = followed ? currentEntry(viewer) : null;
        remember(viewer, shown, followed, before == null ? new Opening(viewer, shown.id()) : before.opening(), null);
    }

    private void remember(Player viewer, Shown shown, boolean followed, Opening opening, String sent) {
        Entry replaced = followed ? null : lastShown.get(viewer);
        opening.values = shown.values();
        opening.sentPage = shown.id();
        opening.sent = sent;
        opening.revision++;
        rememberOnly(viewer, shown, followed, opening);
        // Opened afresh over a different dialog: that one has left the screen.
        if (replaced != null && !replaced.shown().id().equals(shown.id())) {
            closed(viewer, replaced, ai.resourcepack.engine.api.event.DialogCloseEvent.Reason.REPLACED, shown.id());
        }
    }

    private void rememberOnly(Player viewer, Shown shown, boolean followed, Opening opening) {
        Set<String> gates = new LinkedHashSet<>();
        if (followed) {
            Entry before = currentEntry(viewer);
            if (before != null) {
                gates.addAll(before.gates());
            }
        }
        info(viewer, shown.id()).flatMap(DialogInfo::permission).filter(viewer::hasPermission).ifPresent(gates::add);
        lastShown.put(viewer, new Entry(shown, clock.getAsLong(), Set.copyOf(gates), opening));
        shows.merge(viewer, 1L, Long::sum);
    }

    /**
     * Answers a click on the dialog a player is looking at, when that dialog
     * leaves the answering to the server — the client will not take it away by
     * itself. Two kinds do:
     *
     * <ul>
     *   <li>one the engine closes after a click ({@link DialogInfo#closesAfterClick},
     *       Studio's Seamless): sent as {@code after_action: none}, so it is
     *       still on the screen, exactly as it was;</li>
     *   <li>one sent with {@code wait_for_response}: the client has swapped it
     *       for its own "Waiting for Server" screen, whose Back button only wakes
     *       five seconds later, and which the game's clear_dialog does not
     *       close ({@link #closeAnswered}).</li>
     * </ul>
     *
     * <p>And one the client closes itself ({@code after_action: close}, the
     * game's default): nothing to close, but it is no longer the player's
     * dialog, so it is forgotten once the click has run. It used to count as
     * theirs for {@link #SHOWN_FOR_MILLIS}, renewed by every click, so its
     * {@code /rp click} (a reward's "Run as console") could be typed again and
     * again after the dialog had gone.
     *
     * <p>A click is a command the player sent; this is called for every command
     * a player sends, and does nothing unless a click in that dialog runs it.
     * Then: a command of this plugin's ({@code /rp page}, {@code /rp var}, a
     * dialog's own {@code /shop}) usually opens the next dialog, which takes
     * this one's place on the screen with nothing in between, so the dialog is
     * closed on the next tick only if none came. Any other plugin's command is
     * answered NOW, before it runs: the engine cannot see what another plugin
     * opens, and a close sent after its dialog (or its chest) would shut that.
     */
    public void answerClick(Player viewer, String command) {
        Entry entry = command == null || viewer == null ? null : currentEntry(viewer);
        if (entry == null) {
            return;
        }
        Shown shown = entry.shown();
        DialogInfo info = info(viewer, shown.id()).orElse(null);
        if (info == null) {
            return;
        }
        boolean waits = waitsForResponse(info.json());
        boolean clientCloses = !info.closesAfterClick() && !waits && clientClosesOnClick(info.json());
        if (!info.closesAfterClick() && !waits && !clientCloses) {
            return;
        }
        if (!DialogLinks.runsCommand(visibleJson(viewer, shown.id(), shown.values()).orElse(info.json()), command)) {
            return;
        }
        Runnable answer = clientCloses ? () -> forget(viewer, entry) : () -> closeAnswered(viewer, waits);
        org.bukkit.plugin.Plugin scheduler = plugin;
        if (scheduler != null && ownCommand(command)) {
            long before = shows.getOrDefault(viewer, 0L);
            Opening opening = entry.opening();
            opening.kept = false;
            Tasks.on(scheduler, viewer, () -> {
                // Kept: a plugin has the click (DialogControlEvent). One the
                // client closed itself is gone whatever anybody says.
                if (viewer.isOnline() && shows.getOrDefault(viewer, 0L) == before && (clientCloses || !opening.kept)) {
                    answer.run();
                }
            });
        } else {
            answer.run();
        }
    }

    /** A dialog the client closed itself after a click: nothing in it can be clicked again. */
    private void forget(Player viewer, Entry entry) {
        if (lastShown.remove(viewer, entry)) {
            slots.forget(viewer);
            closed(viewer, entry, ai.resourcepack.engine.api.event.DialogCloseEvent.Reason.BUTTON, null);
        }
    }

    /**
     * {@code DialogCloseEvent} for a dialog that has left the screen, when the
     * engine still had it as the player's; after it has gone, so nothing is
     * waiting on a listener.
     */
    private void closed(Player viewer, Entry entry, ai.resourcepack.engine.api.event.DialogCloseEvent.Reason reason, ContentId next) {
        if (entry == null || viewer == null || plugin == null
                || ai.resourcepack.engine.api.event.DialogCloseEvent.getHandlerList().getRegisteredListeners().length == 0) {
            return;
        }
        Shown shown = entry.shown();
        Map<String, String> settings = new LinkedHashMap<>();
        DialogVariables store = variables;
        if (store != null) {
            info(viewer, shown.id()).ifPresent(info -> {
                for (String name : info.variables().keySet()) {
                    store.get(viewer, name).ifPresent(value -> settings.put(name, value));
                }
            });
        }
        Bukkit.getPluginManager().callEvent(new ai.resourcepack.engine.api.event.DialogCloseEvent(
                viewer, shown.id(), shown.values(), settings, reason, next, entry.opening()));
    }

    /** Tells {@link #quit} who left. Public, so every server's event executor can call it. */
    public static final class QuitWatch implements org.bukkit.event.Listener {
        private final DialogsImpl dialogs;

        QuitWatch(DialogsImpl dialogs) {
            this.dialogs = dialogs;
        }

        @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
        public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
            dialogs.quit(event.getPlayer());
        }
    }

    /** A player left: the dialog they had, if any, has gone with them. */
    public void quit(Player viewer) {
        Entry entry = viewer == null ? null : lastShown.remove(viewer);
        closed(viewer, entry, ai.resourcepack.engine.api.event.DialogCloseEvent.Reason.QUIT, null);
    }

    /**
     * Whether the client takes the dialog away by itself after any click:
     * {@code after_action} is {@code close}, or not given, which the game reads
     * as {@code close}.
     */
    static boolean clientClosesOnClick(String json) {
        if (json == null) {
            return false;
        }
        if (!json.contains("after_action")) {
            return true;
        }
        try {
            com.google.gson.JsonElement after = com.google.gson.JsonParser.parseString(json).getAsJsonObject().get("after_action");
            return after == null || (after.isJsonPrimitive() && "close".equals(after.getAsString()));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Closes a dialog a click was answered with. On the waiting screen the
     * game's clear_dialog does nothing (it closes a DIALOG, and that screen is
     * not one), so the player's inventory is closed too, which the client
     * answers by setting no screen at all.
     */
    private void closeAnswered(Player viewer, boolean waiting) {
        close(viewer, ai.resourcepack.engine.api.event.DialogCloseEvent.Reason.BUTTON);
        if (waiting) {
            try {
                viewer.closeInventory();
            } catch (RuntimeException e) {
                // Nothing more to try: the Back button wakes in five seconds.
            }
        }
    }

    /** Whether a dialog is sent to wait for the server's response: its own {@code after_action}, not an inlined one's. */
    static boolean waitsForResponse(String json) {
        if (json == null || !json.contains("wait_for_response")) {
            return false;
        }
        try {
            com.google.gson.JsonElement after = com.google.gson.JsonParser.parseString(json).getAsJsonObject().get("after_action");
            return after != null && after.isJsonPrimitive() && "wait_for_response".equals(after.getAsString());
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Whether a command is this plugin's: {@code /rp}, {@code /rpe},
     * {@code /rpengine}, anything under {@code rpengine:}, and the commands
     * dialogs are opened with.
     */
    private boolean ownCommand(String command) {
        String bare = command.startsWith("/") ? command.substring(1) : command;
        int space = bare.indexOf(' ');
        String label = (space < 0 ? bare : bare.substring(0, space)).toLowerCase(java.util.Locale.ROOT);
        if (label.startsWith("rpengine:") || label.equals("rp") || label.equals("rpe") || label.equals("rpengine")) {
            return true;
        }
        DialogCommands own = commands;
        return own != null && own.owns(label);
    }

    /** Replaces the clock, for a test. */
    void clock(java.util.function.LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * Opens the dialog a player was last shown again, with what it was opened
     * with — which, since their values are read as it opens, draws every bound
     * control in its current state. False when there is none to reopen.
     */
    @Override
    public boolean reopen(Player viewer) {
        Shown shown = current(viewer);
        return shown != null && info(viewer, shown.id()).isPresent() && follow(viewer, shown.id(), shown.values());
    }

    @Override
    public void set(Player viewer, String name, String value) {
        if (published != null) {
            published.set(viewer, name, value);
        }
    }

    @Override
    public Optional<String> value(Player viewer, String name) {
        return published == null ? Optional.empty() : published.value(viewer, name);
    }

    @Override
    public Optional<String> setting(Player viewer, String name) {
        return variables == null ? Optional.empty() : variables.get(viewer, name);
    }

    @Override
    public boolean setSetting(Player viewer, String name, String value) {
        if (variables == null || viewer == null || name == null) {
            return false;
        }
        if (value == null) {
            variables.clear(viewer, name);
            return true;
        }
        return variables.set(viewer, name, value);
    }

    /**
     * Whether the dialog a player was last shown turns to {@code target} — holds
     * a click running {@code /rp page <target>}. The check every {@code /rp page}
     * passes, because a player runs it: see {@link DialogLinks}. Read against the
     * catalogue as it is now, so a push that took the link away takes the page
     * with it.
     */
    public boolean links(Player viewer, ContentId target) {
        return linked(viewer).contains(target);
    }

    /**
     * Every dialog the one a player was last shown turns to — what {@code /rp page}
     * completes — and every one turned to from the pages the client could have
     * gone to by itself: a page reached without the server still links onward
     * through it, and the server has no other way to know the player is there.
     */
    public List<ContentId> linked(Player viewer) {
        Shown shown = current(viewer);
        if (shown == null) {
            return List.of();
        }
        Set<ContentId> out = new LinkedHashSet<>();
        Set<ContentId> from = new LinkedHashSet<>();
        from.add(shown.id());
        from.addAll(shown.reach());
        for (ContentId page : from) {
            visibleJson(viewer, page, shown.values()).ifPresent(json -> out.addAll(DialogLinks.targets(json)));
        }
        return List.copyOf(out);
    }

    /**
     * Whether a loaded dialog lets {@code name} be set to {@code value}: some
     * dialog declares the name, and lists the value for it. What staff naming
     * another player's setting are held to; a player setting their own is held
     * to {@link #declaresShown}, which is narrower.
     */
    public boolean declares(String name, String value) {
        for (DialogInfo info : dialogs.values()) {
            if (lists(info, name, value)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the dialog this player was last shown lets them set {@code name}
     * to {@code value}: it, or one of the pages their client could have turned
     * to from it by itself, declares the name and lists the value. The check
     * every {@code /rp var} a player runs on themselves passes, because the
     * click is theirs and so is the command — see {@link DialogVariables}.
     *
     * <p>Narrower than {@link #declares} on purpose. A name some OTHER dialog
     * declares is not one this player was offered, and a value it lists is not
     * one they could have clicked; a dialog they have not been in for
     * {@link #SHOWN_FOR_MILLIS} is not one they are clicking in.
     */
    public boolean declaresShown(Player viewer, String name, String value) {
        Shown shown = current(viewer);
        if (shown == null) {
            return false;
        }
        Set<ContentId> pages = new LinkedHashSet<>();
        pages.add(shown.id());
        pages.addAll(shown.reach());
        for (ContentId page : pages) {
            Optional<DialogInfo> info = info(viewer, page);
            if (info.isPresent() && lists(info.get(), name, value)) {
                return true;
            }
        }
        return false;
    }

    private static boolean lists(DialogInfo info, String name, String value) {
        java.util.List<String> values = info.variables().get(name);
        return values != null && values.stream().anyMatch(v -> v.equalsIgnoreCase(value));
    }

    /** Every variable any loaded dialog declares, with the values it may take. */
    public Map<String, java.util.List<String>> declared() {
        Map<String, java.util.List<String>> out = new java.util.TreeMap<>();
        for (DialogInfo info : dialogs.values()) {
            info.variables().forEach((name, values) -> out.merge(name, values, (a, b) -> {
                java.util.List<String> both = new java.util.ArrayList<>(a);
                for (String v : b) {
                    if (!both.contains(v)) {
                        both.add(v);
                    }
                }
                return both;
            }));
        }
        return out;
    }

    /** The store of player values, for the command that sets them. Null when this was made without one. */
    public DialogVariables variables() {
        return variables;
    }

    /**
     * The dialog's JSON with its placeholders filled for this viewer — see
     * {@link DialogPlaceholders}. What a caller handed over wins, matched
     * without regard to case; then what a plugin published for them
     * ({@link #set}, shared with the overlays); then the built-ins and
     * PlaceholderAPI; and only then the player's own dialog settings (what a
     * bound control shows).
     *
     * <p>Settings come LAST because the player writes them. {@code /rp var} is
     * a command every player has, and a dialog may hide a piece behind
     * {@code {level} >= 30} or behind a value a plugin publishes: were settings
     * read first, a setting called {@code level} would answer for the real
     * level. A bound control is unaffected so long as its name is its own. One
     * that shares a name with a built-in, a published value or a
     * PlaceholderAPI placeholder shows that value instead, and clicking it
     * changes nothing on screen. A plugin that means to move a setting has
     * {@link #setSetting}.
     */
    private String filled(Player viewer, String json, Map<String, String> values) {
        boolean conditions = DialogConditions.any(json);
        boolean rows = DialogRows.any(json);
        if (!conditions && !rows && !DialogPlaceholders.any(json)) {
            return json;
        }
        java.util.function.Function<String, Optional<String>> lookup = lookup(viewer, values);
        // A sorted box's order for this player first (DialogSorts): it answers
        // the placeholders its slots' conditions test.
        if (DialogSorts.any(json)) {
            DialogSorts.Sorted sorted = DialogSorts.apply(json, lookup, permissions(viewer));
            json = sorted.json();
            lookup = sorted.over(lookup);
        }
        // The pieces this player is not to see go first, so nothing in one is
        // looked up and no marker in one is there for the passes after this.
        String out = conditions ? DialogConditions.strip(json, lookup, permissions(viewer)) : json;
        out = DialogPlaceholders.any(out) ? DialogPlaceholders.fill(out, lookup) : out;
        // An empty row of a list keeps no click and no tooltip.
        return rows ? DialogRows.strip(out, lookup) : out;
    }

    /**
     * A dialog's JSON with only the pieces this player may see in it
     * ({@link DialogConditions}), for every check of a command against "the
     * dialog they were shown": a click on a piece that was hidden from them
     * was never theirs to make, and typing its command by hand must not make
     * it — a second vault behind a permission, say, is the player's own
     * storage, and {@code /rp slot} would otherwise move items in it.
     */
    public Optional<String> visibleJson(Player viewer, ContentId id, Map<String, String> values) {
        return info(viewer, id).map(info -> {
            if (!DialogConditions.any(info.json())) {
                return info.json();
            }
            java.util.function.Function<String, Optional<String>> lookup = lookup(viewer, values);
            String json = info.json();
            if (DialogSorts.any(json)) {
                DialogSorts.Sorted sorted = DialogSorts.apply(json, lookup, permissions(viewer));
                json = sorted.json();
                lookup = sorted.over(lookup);
            }
            return DialogConditions.strip(json, lookup, permissions(viewer));
        });
    }

    /** What a condition's {@code perm:} asks of the player. */
    private static java.util.function.Predicate<String> permissions(Player viewer) {
        return node -> viewer != null && viewer.hasPermission(node);
    }

    /**
     * Every source a placeholder is answered from, in order — see
     * {@link #filled}.
     */
    private java.util.function.Function<String, Optional<String>> lookup(Player viewer, Map<String, String> values) {
        Map<String, String> given = new java.util.HashMap<>();
        if (values != null) {
            values.forEach((k, v) -> {
                if (k != null && v != null) {
                    given.put(k.toLowerCase(java.util.Locale.ROOT), v);
                }
            });
        }
        Map<String, String> plugins = published == null ? Map.of() : published.values(viewer);
        java.util.function.Function<String, Optional<String>> direct = name -> {
            String mine = given.get(name.toLowerCase(java.util.Locale.ROOT));
            if (mine != null) {
                return Optional.of(mine);
            }
            // Published, built-in and PlaceholderAPI values before the player's
            // own settings, so a setting can never stand in for one: see filled().
            Optional<String> known = ai.resourcepack.dialogruntime.Placeholders.lookup(viewer, name, plugins);
            if (known.isPresent()) {
                return known;
            }
            return variables == null ? Optional.empty() : variables.get(viewer, name);
        };
        // Last, a row of a list (DialogRows): an item of a list given whole to
        // the opener, or nothing for a row past the end of a list of known length.
        return name -> {
            Optional<String> found = direct.apply(name);
            return found.isPresent() ? found : DialogRows.item(name, given, direct);
        };
    }

    /** What players have picked up in dialogs whose items move, and the containers slots can show. */
    public DialogSlots<ContentId> slots() {
        return slots;
    }

    /**
     * Gives the slots the plugin, for the keys a backpack and a player's
     * storage are kept under. Called once, at start, before anything can have
     * registered a container.
     */
    public void attach(org.bukkit.plugin.Plugin plugin) {
        this.plugin = plugin;
        DialogSlots<ContentId> made = new DialogSlots<>(plugin);
        // A move a plugin may veto: the API's event, fired as it always was.
        made.gate((player, dialog, from, to, moving, onto) -> {
            ai.resourcepack.engine.api.event.DialogSlotMoveEvent event =
                    new ai.resourcepack.engine.api.event.DialogSlotMoveEvent(player, dialog, from, to, moving, onto);
            Bukkit.getPluginManager().callEvent(event);
            return !event.isCancelled();
        });
        this.slots = made;
        // A player who leaves takes their dialog with them: DialogCloseEvent's QUIT.
        Bukkit.getPluginManager().registerEvents(new QuitWatch(this), plugin);
        // Dialogs that name a command are opened with it — only where they can open.
        this.commands = supported ? new DialogCommands(plugin, this) : null;
        if (supported) {
            QuickDialogs key = new QuickDialogs(this, plugin);
            Bukkit.getPluginManager().registerEvents(key, plugin);
            this.quick = key;
            if (!dialogs.isEmpty()) {
                key.update(dialogs.values());
            }
        }
    }

    /** The Quick Actions key's dialogs ({@link QuickDialogs}): null where dialogs cannot open. */
    private volatile QuickDialogs quick;

    /** {@code /rp quick <id>}: opens a dialog on the Quick Actions key, as its launcher asks. */
    public boolean openQuick(Player viewer, ContentId id) {
        QuickDialogs key = quick;
        return key != null && viewer != null && id != null && key.open(viewer, id);
    }

    /** A command a player sent, which may be a click on their own copy of a quick action: see {@link QuickDialogs#adopt}. */
    public void adoptQuick(Player viewer, String command) {
        QuickDialogs key = quick;
        if (key != null) {
            key.adopt(viewer, command);
        }
    }

    /**
     * A dialog as drawn for a player still joining, for their copy of a quick
     * action ({@link QuickDialogs}): the placeholders, conditions, bars and
     * icons {@link #open} fills, with nothing from the world they are not in
     * yet. Null for one with the player's own items in it.
     */
    String drawJoining(Player standIn, DialogInfo info) {
        if (DialogItems.perPlayer(info.json())) {
            return null;
        }
        String json = DialogBars.fill(filled(standIn, info.json(), Map.of()));
        ai.resourcepack.engine.api.Icons known = icons;
        if (known != null && DialogIcons.any(json)) {
            json = DialogIcons.fill(json, name -> icon(known, name));
        }
        return json;
    }

    @Override
    public boolean container(String name, ai.resourcepack.engine.api.DialogContainer container) {
        // The API's type, handed to the runtime as its own: nothing in the API names the runtime.
        return slots.register(name, container == null ? null : new ai.resourcepack.dialogruntime.SlotContainer() {
            @Override
            public org.bukkit.inventory.Inventory inventory(Player viewer) {
                return container.inventory(viewer);
            }

            @Override
            public boolean mayTake(Player viewer, int slot, org.bukkit.inventory.ItemStack stack) {
                return container.mayTake(viewer, slot, stack);
            }

            @Override
            public boolean mayPlace(Player viewer, int slot, org.bukkit.inventory.ItemStack stack) {
                return container.mayPlace(viewer, slot, stack);
            }

            @Override
            public void changed(Player viewer) {
                container.changed(viewer);
            }
        });
    }

    /**
     * Whether the dialog a player was last shown holds a click running
     * {@code rp slot <key>} — the check every {@code /rp slot} passes, because a
     * player runs it: see {@link DialogSlots}. A slot in a piece hidden from
     * them is not held ({@link #visibleJson}).
     */
    public boolean holdsSlot(Player viewer, DialogSlots.Key key) {
        Shown shown = key == null ? null : current(viewer);
        if (shown == null) {
            return false;
        }
        Optional<String> json = visibleJson(viewer, shown.id(), shown.values());
        return json.isPresent() && DialogLinks.holdsCommand(json.get(), DialogSlots.COMMAND + " " + key);
    }

    @Override
    public void close(Player viewer) {
        close(viewer, ai.resourcepack.engine.api.event.DialogCloseEvent.Reason.PLUGIN);
    }

    /** Closes the player's dialog, and says why to {@code DialogCloseEvent}. */
    public void close(Player viewer, ai.resourcepack.engine.api.event.DialogCloseEvent.Reason reason) {
        slots.forget(viewer);
        // Closed by the server, so nothing in it can be clicked any more.
        Entry entry = viewer == null ? null : lastShown.remove(viewer);
        clearScreen(viewer);
        closed(viewer, entry, reason, null);
    }

    private void clearScreen(Player viewer) {
        if (!supported || viewer == null || !viewer.isOnline()) {
            return;
        }
        // Paper's own close (1.21.6+ API, looked up by name since this compiles
        // against an older one) is silent; the command is said to every op in
        // chat as "[Server: Cleared dialog for ...]".
        try {
            viewer.getClass().getMethod("closeDialog").invoke(viewer);
            return;
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Not there: the command, as before.
        }
        dispatch(dialogCommand(viewer, "clear @s"), null, true);
    }

    /**
     * A {@code /dialog} command aimed at one player: run AS them, at
     * {@code @s}. {@code rest} is everything after {@code dialog}, starting
     * with {@code show @s} or {@code clear @s}.
     *
     * <p>Never their name. On an offline-mode server a name is whatever the
     * client said, and a player called {@code @a} would turn every dialog
     * anybody opened into one shown to the whole server.
     *
     * <p>Never their UUID in {@code /dialog} itself either, though a UUID is
     * exactly one entity. The dialog command takes PLAYERS, and the game's
     * parser refuses a UUID for a players-only argument whoever it names,
     * because it cannot know at parse time that the entity is a player
     * ({@code EntityArgument}: "Only players may be affected by this command,
     * but the provided selector includes entities"). Written that way, this
     * route never once opened a dialog. {@code execute as} takes any entity,
     * and {@code @s} is the one selector a players-only argument accepts, then
     * checks when it runs.
     */
    static String dialogCommand(Player viewer, String rest) {
        return "minecraft:execute as " + viewer.getUniqueId() + " run minecraft:dialog " + rest;
    }

    /**
     * What the game made of a command.
     *
     * <p>Three answers rather than a boolean, because the caller has two
     * routes to try and they fail for different reasons. REFUSED is the game
     * declining what it was handed - a dialog that is not in the registry, or
     * one whose JSON its own codec will not read - and is the ordinary case
     * rather than a fault. FAILED is anything else, and is logged with its
     * stack because nothing else will explain it.
     */
    private enum Outcome {
        SHOWN,
        REFUSED,
        FAILED
    }

    /**
     * The one failure that is ORDINARY, and it arrives looking like a crash.
     *
     * <p>A dialog the game will not take is a Brigadier parse error, and a
     * parse error inside {@link Bukkit#dispatchCommand} does not reach the
     * sender the way it would if a player had typed the command - Bukkit wraps
     * whatever escaped in a CommandException reading "Unhandled exception
     * executing ...". So the most common way this feature says no presented as
     * a stack trace, which reads as the plugin being broken rather than as the
     * ordinary thing it is.
     *
     * <p>Matched on the class NAME rather than by catching the type, because
     * Brigadier is the server's and this engine compiles against an API that
     * does not promise it.
     */
    private static boolean isRefusal(Throwable root) {
        return root.getClass().getName().endsWith("CommandSyntaxException");
    }

    /** What came of a "Run as console" or several-command "Run command" click ({@link #runConsole}, {@link #runAsPlayer}). */
    public enum ConsoleRun {
        /** Run, and the server knew every command. */
        RAN,
        /** The dialog the player was shown has no such click (or it expired, or was closed). */
        NOT_OFFERED,
        /** Offered, but a command failed: unknown, threw, or a placeholder filled it with something no command takes. */
        FAILED
    }

    /**
     * The command a "Run as console" click names, as the console will run it:
     * filled for this player, with what their dialog was opened with, one
     * command per line. Empty unless the dialog they were last shown (still
     * theirs: see {@link #lastShown}) holds a click running exactly {@code rp
     * click <key>} among the pieces they could see, and carries a command by
     * that key.
     *
     * <p>That check is the whole of the security: {@code /rp click} is a
     * command every player has, because their click runs it, so it must do
     * what the click would have done and nothing else. The command was never
     * sent to the client, so nobody can have changed a word of it.
     */
    public Optional<String> consoleCommand(Player viewer, String key) {
        return clickCommands(viewer, key, DialogLinks.consoleClick(key)).map(lines -> String.join("\n", lines));
    }

    /**
     * The commands the click {@code click} (an {@code rp click} or {@code rp
     * run} naming {@code key}) runs, filled for this player, in order; empty
     * unless the dialog they were shown holds exactly that click. A command
     * whose placeholders left nothing is an empty string in its place.
     */
    Optional<List<String>> clickCommands(Player viewer, String key, String click) {
        Shown shown = viewer == null || key == null || !DialogInfo.CONSOLE_KEY.matcher(key).matches() ? null : current(viewer);
        if (shown == null || !visibleJson(viewer, shown.id(), shown.values())
                .map(json -> DialogLinks.holdsCommand(json, click)).orElse(false)) {
            return Optional.empty();
        }
        return info(viewer, shown.id()).flatMap(info -> Optional.ofNullable(info.consoleCommands().get(key))
                .map(commands -> {
                    // Read as the dialog's text is: a sorted box's slots and a
                    // scrolled list's rows answer what this player was shown.
                    java.util.function.Function<String, Optional<String>> lookup = lookup(viewer, shown.values());
                    if (DialogSorts.any(info.json())) {
                        lookup = DialogSorts.apply(info.json(), lookup, permissions(viewer)).over(lookup);
                    }
                    List<String> out = new java.util.ArrayList<>();
                    for (String line : commands.split("\n")) {
                        out.add(filledCommand(line, lookup));
                    }
                    return out;
                }));
    }

    /**
     * A console command's placeholders filled exactly as its dialog's text is
     * ({@link #filled}), or empty when what they say leaves no command (a line
     * break, say): the same pass, run over the command as a JSON string.
     */
    private static String filledCommand(String command, java.util.function.Function<String, Optional<String>> lookup) {
        if (!DialogPlaceholders.any(command)) {
            return command;
        }
        com.google.gson.Gson gson = new com.google.gson.Gson();
        try {
            String filled = gson.fromJson(DialogPlaceholders.fill(gson.toJson(command), lookup, false), String.class);
            String run = DialogInfo.consoleCommand(filled);
            return run == null ? "" : run;
        } catch (RuntimeException e) {
            return "";
        }
    }

    /**
     * Runs a "Run as console" click's commands as the console, in order, when
     * the player was offered them ({@link #consoleCommand}). It stops at the
     * first that fails, which is logged with the command, since the player is
     * only told that it failed.
     */
    public ConsoleRun runConsole(Player viewer, String key) {
        return run(viewer, key, DialogLinks.consoleClick(key), "console", command -> {
            org.bukkit.plugin.Plugin owner = plugin;
            return owner == null
                    ? Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command)
                    : Regions.console(owner, command);
        });
    }

    /**
     * Runs a "Run command" click's commands (several: one is the game's own
     * {@code run_command}) as the player, with their own permissions, in
     * order, when they were offered them: {@code rp run <key>}. It stops at the
     * first that fails. A player's own command tells them why it failed, as
     * one they type does; the log has the rest.
     */
    public ConsoleRun runAsPlayer(Player viewer, String key) {
        return run(viewer, key, DialogLinks.runClick(key), "player", viewer::performCommand);
    }

    private ConsoleRun run(Player viewer, String key, String click, String who,
                           java.util.function.Predicate<String> dispatch) {
        Optional<List<String>> commands = clickCommands(viewer, key, click);
        if (commands.isEmpty()) {
            return ConsoleRun.NOT_OFFERED;
        }
        Shown clicked = current(viewer);
        long showsBefore = shows.getOrDefault(viewer, 0L);
        String named = clicked == null ? "a dialog" : clicked.id().toString();
        for (String command : commands.get()) {
            if (command.isEmpty()) {
                Bukkit.getLogger().warning(Messages.get("console.dialogs.buttons-placeholders-left-no-command",
                        "name", named, "who", who, "player", viewer.getName()));
                return ConsoleRun.FAILED;
            }
            try {
                if (!dispatch.test(command)) {
                    Bukkit.getLogger().warning(Messages.get("console.dialogs.does-not-know-a-command",
                            "name", named, "who", who, "command", command));
                    return ConsoleRun.FAILED;
                }
            } catch (RuntimeException e) {
                Bukkit.getLogger().log(java.util.logging.Level.WARNING,
                        Messages.get("console.dialogs.command-its-button-runs-failed",
                                "name", named, "who", who, "command", command), e);
                return ConsoleRun.FAILED;
            }
        }
        redrawAfterRun(viewer, clicked, showsBefore);
        return ConsoleRun.RAN;
    }

    /**
     * Draws a Stay open dialog again once its button's commands have run, so
     * what they changed shows: a placeholder's new value, a piece whose Show
     * when no longer holds. Without it the player kept looking at the dialog as
     * it was, and a button they had just lost was still there to click (and
     * refused, as no longer offered).
     *
     * <p>On the next tick, so a command that hands its work on by a tick has
     * done it, and only when nothing else has taken the screen since: no
     * dialog shown in between (a command that opens one, this engine's or
     * {@code rpe dialog}), no chest opened over it, and the player still on
     * this one. Only a dialog that stays open is redrawn ({@link #staysOpen}):
     * every other kind is gone or going once the click lands, and bringing it
     * back would undo its author's choice.
     */
    private void redrawAfterRun(Player viewer, Shown clicked, long showsBefore) {
        org.bukkit.plugin.Plugin scheduler = plugin;
        if (scheduler == null || clicked == null || !staysOpen(info(viewer, clicked.id()).orElse(null))) {
            return;
        }
        Tasks.on(scheduler, viewer, () -> {
            if (!viewer.isOnline() || shows.getOrDefault(viewer, 0L) != showsBefore || current(viewer) != clicked) {
                return;
            }
            if (containerOpen(viewer)) {
                return;
            }
            follow(viewer, clicked.id(), clicked.values());
        });
    }

    /**
     * Whether a player has a container open (a chest, a menu another plugin
     * built), not just their own inventory, which is what the server counts
     * them as having open while a dialog is up. By reflection: InventoryView
     * became an interface in 1.21, and a call compiled against either form
     * fails on the other. True when it cannot tell, so nothing is shut.
     */
    private static boolean containerOpen(Player viewer) {
        try {
            Object view = viewer.getOpenInventory();
            Object type = org.bukkit.inventory.InventoryView.class.getMethod("getType").invoke(view);
            return type != org.bukkit.event.inventory.InventoryType.CRAFTING
                    && type != org.bukkit.event.inventory.InventoryType.CREATIVE;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return true;
        }
    }

    /**
     * Whether a dialog stays on the screen after a click, as it was: its own
     * {@code after_action} is {@code none} and the engine does not close it
     * (Studio's Stay open, a hand-written {@code after: none}). Seamless is
     * also {@code none}, but closes.
     */
    static boolean staysOpen(DialogInfo info) {
        if (info == null || info.closesAfterClick() || info.json() == null || !info.json().contains("after_action")) {
            return false;
        }
        try {
            com.google.gson.JsonElement after = com.google.gson.JsonParser.parseString(info.json()).getAsJsonObject().get("after_action");
            return after != null && after.isJsonPrimitive() && "none".equals(after.getAsString());
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Runs a vanilla command from the console and says what came of it.
     *
     * <p><b>The try/catch is the whole point of this method</b>, for the
     * reason on {@link #isRefusal}. A refusal comes back as a value and the
     * caller decides what it means; only the cases nothing can explain reach
     * the log from here.
     *
     * @param explain whether a refusal is worth a line in the log. False for
     *                the inline attempt: that one has a fallback behind it, and
     *                a refusal there is the ordinary prelude to trying the
     *                registry rather than news. The caller reports it if BOTH
     *                routes are out, which is the only point at which anybody
     *                needs to hear about it.
     */
    private Outcome dispatch(String command, String named, boolean explain) {
        org.bukkit.plugin.Plugin owner = plugin;
        if (owner != null && Regions.folia() && !Tasks.global()) {
            // Folia runs the console's commands on its global region and
            // nowhere else, and a show is asked for from the viewer's region.
            // Sent there, with an optimistic answer: on Folia this is only the
            // fallback, behind DialogPackets' direct route, which a Paper
            // build new enough to have dialogs always has.
            Tasks.global(owner, () -> dispatch(command, named, explain));
            return Outcome.SHOWN;
        }
        try {
            return Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command) ? Outcome.SHOWN : Outcome.FAILED;
        } catch (RuntimeException e) {
            // The CAUSE, not the message. Bukkit wraps whatever escaped in a
            // CommandException reading "Unhandled exception executing '<the
            // command>' in VanillaCommandWrapper(minecraft:dialog)", which
            // names the command we already know and nothing about the fault -
            // logging only that cost a round trip of guessing. The chain is
            // walked because the useful frame is usually two down, and the
            // whole throwable goes to the log so the stack names the class
            // inside the game that actually threw.
            Throwable root = e;
            while (root.getCause() != null && root.getCause() != root) {
                root = root.getCause();
            }
            if (isRefusal(root)) {
                if (explain) {
                    Bukkit.getLogger().info(named == null
                            ? Messages.get("console.dialogs.game-would-not-take-that",
                                    "error", root.getMessage() == null ? root.getClass().getName() : root.getMessage())
                            : Messages.get("console.dialogs.game-would-not-take",
                                    "name", named,
                                    "error", root.getMessage() == null ? root.getClass().getName() : root.getMessage()));
                }
                return Outcome.REFUSED;
            }
            Bukkit.getLogger().log(java.util.logging.Level.WARNING,
                    root.getMessage() == null
                            ? Messages.get("console.dialogs.failed",
                                    "command", command, "name", root.getClass().getName())
                            : Messages.get("console.dialogs.failed-2",
                                    "command", command, "name", root.getClass().getName(), "error", root.getMessage()),
                    e);
            return Outcome.FAILED;
        }
    }
}
