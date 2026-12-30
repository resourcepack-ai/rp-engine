package ai.resourcepack.engine.core.command;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.font.IconsImpl;
import ai.resourcepack.engine.core.font.Overlays;
import ai.resourcepack.engine.core.sound.SoundsImpl;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * What a player hears and sees that is not the world: {@code sounds},
 * {@code sound}, {@code icons}, {@code say}, {@code screens}, {@code screen},
 * {@code hud}, {@code shaders}, {@code shader}, and the dialogs with their two
 * player-run halves, {@code var} and {@code page}.
 *
 * <p>The listing halves are here rather than beside the content commands
 * because they exist to be used with the playing halves — you run
 * {@code /rp icons} to find the one you are about to put in a {@code /rp say}.
 *
 * <p>The three that draw something take an optional player, because they have
 * two callers: somebody testing their own pack, and Studio relaying the same
 * command through the console. See {@link Targets}.
 */
public final class InterfaceCommands implements Area {

    /** The ones that draw something on one client, and so take a player. */
    private static final List<String> DRAWS = List.of("sound", "screen", "hud", "shader", "dialog");

    private final SoundsImpl sounds;
    private final IconsImpl icons;
    private final Overlays overlays;
    private final ai.resourcepack.engine.api.Dialogs dialogs;
    private final ai.resourcepack.engine.core.font.OverlayRuntime runtime;

    public InterfaceCommands(SoundsImpl sounds, IconsImpl icons, Overlays overlays,
                             ai.resourcepack.engine.core.font.OverlayRuntime runtime,
                             ai.resourcepack.engine.api.Dialogs dialogs) {
        this.sounds = sounds;
        this.icons = icons;
        this.overlays = overlays;
        this.runtime = runtime;
        this.dialogs = dialogs;
    }

    @Override
    public String title() {
        return Messages.get("help.titles.sound-and-interface");
    }

    @Override
    public List<Help> help() {
        return List.of(
                Help.of("sounds", Messages.get("help.interface.list-the-custom-sounds")),
                Help.of("sound", "<id> [player]", Messages.get("help.interface.play-one")),
                Help.of("sound stop", "<id|all> [player]", Messages.get("help.interface.stop-one")),
                Help.of("icons", Messages.get("help.interface.list-icons-and-their-characters")),
                Help.of("say", "<text>", Messages.get("help.interface.pack-icon-and-fx-name")),
                Help.of("screens", Messages.get("help.interface.list-the-screens-and-huds")),
                Help.of("screen", "<id> [player]", Messages.get("help.interface.open-a-screen")),
                Help.of("hud", "<id|clear> [player]", Messages.get("help.interface.show-or-clear-one")),
                Help.of("shaders", Messages.get("help.interface.list-the-shader-objects")),
                Help.of("shader", "<id|clear> [player]", Messages.get("help.interface.show-one")),
                Help.of("dialogs", Messages.get("help.interface.list-the-dialogs")),
                Help.of("dialog", "<id> [k=v] [player]", Messages.get("help.interface.open-1-21-6")),
                Help.of("var", "<name> <value>", Messages.get("help.interface.set-a-dialog-setting")),
                Help.of("page", "<id|close>", Messages.get("help.interface.turn-or-close-a-dialog")),
                Help.of("slot", "<slot>", Messages.get("help.interface.move-an-item-in-a")),
                Help.of("click", "<key>", Messages.get("help.interface.dialogs-console-button")),
                Help.of("run", "<key>", Messages.get("help.interface.dialogs-button-of-commands")),
                Help.of("quick", "<id>", Messages.get("help.interface.open-a-quick-action-g")));
    }

    @Override
    public boolean run(CommandSender sender, String sub, String[] args) {
        switch (sub) {
            case "sounds":
                return sounds(sender);
            case "sound":
                return sound(sender, args);
            case "icons":
                return icons(sender);
            case "say":
                return say(sender, args);
            case "screens":
                return screens(sender);
            case "screen":
                return screen(sender, args);
            case "dialogs":
                return dialogs(sender);
            case "dialog":
                return dialog(sender, args);
            case "var":
                return var(sender, args);
            case "page":
                return page(sender, args);
            case "slot":
                return slot(sender, args);
            case "click":
                return click(sender, args);
            case "run":
                return run(sender, args);
            case "quick":
                return quick(sender, args);
            case "shaders":
                return shaders(sender);
            case "shader":
                return shader(sender, args);
            default:
                return hud(sender, args);
        }
    }

    /**
     * {@code /rp click <key>} — what a "Run as console" button in a dialog
     * runs, as the player who clicked it. The engine then runs the command
     * that key names AS THE CONSOLE, filled for that player.
     *
     * <p>Every player may run it, for {@code /rp page}'s reason: it runs a
     * command only when the dialog they were last shown holds a click running
     * exactly this, and the command itself never left the server — see
     * {@link ai.resourcepack.engine.core.dialog.DialogsImpl#consoleCommand}. So
     * a dialog is the only way to it, which is what a server owner wants from
     * it: {@code warp spawn {player}} from a menu without granting
     * {@code /warp} to everybody.
     *
     * <p>Silent when it works: whatever the command does is the answer.
     */
    private boolean click(CommandSender sender, String[] args) {
        if (!(dialogs instanceof ai.resourcepack.engine.core.dialog.DialogsImpl impl)) {
            Reply.to(sender, Messages.get("commands.interface.dialogs-are-not-available-on"));
            return true;
        }
        if (!(sender instanceof Player player)) {
            Reply.to(sender, Messages.get("commands.interface.only-a-player-clicks-a"));
            return true;
        }
        if (args.length != 2) {
            Reply.to(sender, Messages.get("commands.interface.rp-click-key"));
            return true;
        }
        switch (impl.runConsole(player, args[1].toLowerCase(Locale.ROOT))) {
            case NOT_OFFERED:
                Reply.to(sender, Messages.get("commands.interface.dialog-you-were-shown-has"));
                break;
            case FAILED:
                Reply.to(sender, Messages.get("commands.interface.that-buttons-command-did-not"));
                break;
            default:
                break;
        }
        return true;
    }

    /**
     * {@code /rp run <key>} — what a "Run command" button in a dialog with
     * several commands runs, as the player who clicked it. The engine then runs
     * each command that key names, in order, as that player and with their own
     * permissions (a click event holds one command; this is how a button holds
     * more).
     *
     * <p>Every player may run it, for {@code /rp click}'s reason and under its
     * check: only a click the dialog they were last shown holds runs anything
     * (see {@link ai.resourcepack.engine.core.dialog.DialogsImpl#runAsPlayer}).
     * It can never run anything as the console, so the worst a player can do
     * with it is what they could type themselves.
     *
     * <p>Silent when it works; a command that fails has already told them why.
     */
    private boolean run(CommandSender sender, String[] args) {
        if (!(dialogs instanceof ai.resourcepack.engine.core.dialog.DialogsImpl impl)) {
            Reply.to(sender, Messages.get("commands.interface.dialogs-are-not-available-on"));
            return true;
        }
        if (!(sender instanceof Player player)) {
            Reply.to(sender, Messages.get("commands.interface.only-a-player-clicks-a-dialogs"));
            return true;
        }
        if (args.length != 2) {
            Reply.to(sender, Messages.get("commands.interface.rp-run-key"));
            return true;
        }
        if (impl.runAsPlayer(player, args[1].toLowerCase(Locale.ROOT))
                == ai.resourcepack.engine.core.dialog.DialogsImpl.ConsoleRun.NOT_OFFERED) {
            Reply.to(sender, Messages.get("commands.interface.dialog-you-were-shown-has"));
        }
        return true;
    }

    /**
     * {@code /rp var <name> <value> [player]} — what a click on a bound control
     * in a Studio dialog runs, as the player who clicked it.
     *
     * <p>Every player may run it, because the click is theirs; so it sets only
     * a variable the dialog they were last shown declares (or a page their
     * client turned to from it), and only to a value that dialog lists — see
     * {@link ai.resourcepack.dialogruntime.DialogVariables}. A name only
     * some other dialog on the server declares is refused: it was never
     * offered to them.
     * Then it opens the dialog they were looking at again, which reads their
     * values as it opens and so shows the control in its new state. Silent when
     * it works, because the answer is on their screen; a line when it does not,
     * because a click that does nothing is otherwise a mystery.
     *
     * <p><b>It opens the dialog again at once, in the tick the click arrived
     * in</b>, as {@code /rp page} does and for its reasons. It used to wait a
     * tick, and that broke every bound control in a Seamless dialog: the engine
     * closes one on the next tick when the click opened nothing
     * ({@link ai.resourcepack.engine.core.dialog.DialogsImpl#answerClick}), that
     * close was queued first, and it forgets what the player was shown — so
     * the reopen behind it found nothing, and a click on a slider's arrow shut
     * the dialog instead of moving the slider.
     *
     * <p>Naming another player is for staff and tests, and needs
     * {@code rpengine.var.others}.
     */
    private boolean var(CommandSender sender, String[] args) {
        if (!(dialogs instanceof ai.resourcepack.engine.core.dialog.DialogsImpl impl) || impl.variables() == null) {
            Reply.to(sender, Messages.get("commands.interface.dialog-settings-are-not-available"));
            return true;
        }
        if (args.length < 3) {
            Reply.to(sender, Messages.get("commands.interface.rp-var-name-value-player"));
            return true;
        }
        if (args.length > 3 && args[3].indexOf(':') > 0) {
            return pick(sender, args);
        }
        Player target;
        if (args.length > 3) {
            target = org.bukkit.Bukkit.getPlayerExact(args[3]);
            if (target == null) {
                Reply.to(sender, Messages.get("commands.interface.not-online", "player", args[3]));
                return true;
            }
            if (!Targets.permitted(sender, "var", target)) {
                Targets.refuse(sender, "var", Messages.get("commands.interface.change-the-dialog-settings-of"));
                return true;
            }
        } else if (sender instanceof Player player) {
            target = player;
        } else {
            Reply.to(sender, Messages.get("commands.interface.name-a-player-rp-var"));
            return true;
        }
        String name = args[1].toLowerCase(Locale.ROOT);
        String value = args[2];
        // A player setting their own: only what the dialog in front of them
        // offers. Staff setting somebody else's: anything a dialog declares.
        boolean own = sender == target;
        if (own ? !impl.declaresShown(target, name, value) : !impl.declares(name, value)) {
            Reply.to(sender, own
                    ? Messages.get("commands.interface.dialog-you-were-shown-has-no",
                            "name", name, "value", value)
                    : Messages.get("commands.interface.no-dialog-has-a-setting",
                            "name", name, "value", value));
            return true;
        }
        // A player's own click: a plugin may refuse it, and then the dialog is
        // drawn again as it was, moving the control the client already moved back.
        // Or answer it itself, and then nothing here is done at all.
        if (own) {
            switch (impl.control(target, name, value, null)) {
                case HANDLED:
                    return true;
                case REFUSED:
                    impl.reopen(target);
                    return true;
                default:
                    break;
            }
        }
        if (!impl.variables().set(target, name, value)) {
            Reply.to(sender, Messages.get("commands.interface.that-setting-could-not-be",
                    "player", target.getName()));
            return true;
        }
        impl.reopen(target);
        if (sender != target) {
            Reply.to(sender, Messages.get("commands.interface.set-to-for",
                    "name", name, "value", value, "player", target.getName()));
        }
        return true;
    }

    /**
     * {@code /rp var <name> <value> <namespace:id>} — a pick from a dropdown's
     * OPEN list. A Studio dropdown that opens is two dialogs: the screen, and
     * the same screen drawn with the list hanging under the dropdown. An option
     * on the list sets the value and turns back to the screen, closed, with what
     * it was opened with.
     *
     * <p>Gated like {@code /rp page}: only when the dialog the player was last
     * shown holds a click running exactly this command, so a player can pick
     * only what the list they were shown offered, and go back only where it
     * goes back to.
     */
    private boolean pick(CommandSender sender, String[] args) {
        ai.resourcepack.engine.core.dialog.DialogsImpl impl = (ai.resourcepack.engine.core.dialog.DialogsImpl) dialogs;
        if (!(sender instanceof Player player)) {
            Reply.to(sender, Messages.get("commands.interface.only-a-player-picks-from"));
            return true;
        }
        String name = args[1].toLowerCase(Locale.ROOT);
        String value = args[2];
        String back = args[3].toLowerCase(Locale.ROOT);
        String command = "rp var " + args[1] + " " + args[2] + " " + args[3];
        java.util.Optional<ContentId> parsed = ContentId.parse(back);
        java.util.Optional<ai.resourcepack.engine.core.dialog.DialogsImpl.Shown> shown = impl.lastShown(player);
        boolean held = shown.isPresent() && impl.visibleJson(player, shown.get().id(), shown.get().values())
                .map(json -> ai.resourcepack.engine.core.dialog.DialogLinks.holdsCommand(json, command))
                .orElse(false);
        if (parsed.isEmpty() || !held || !impl.declares(name, value)) {
            Reply.to(sender, Messages.get("commands.interface.dialog-you-were-shown-has-no-such"));
            return true;
        }
        ai.resourcepack.engine.core.dialog.DialogsImpl.Control answer = impl.control(player, name, value, parsed.get());
        if (answer == ai.resourcepack.engine.core.dialog.DialogsImpl.Control.HANDLED) {
            return true;
        }
        // Refused, the list still closes: back to the page, showing the old value.
        if (answer == ai.resourcepack.engine.core.dialog.DialogsImpl.Control.APPLY && !impl.variables().set(player, name, value)) {
            Reply.to(sender, Messages.get("commands.interface.that-setting-could-not-be-saved"));
            return true;
        }
        if (!impl.follow(player, parsed.get(), shown.get().values())) {
            Reply.to(player, Messages.get("commands.interface.game-would-not-open-the", "parsed", parsed.get()));
        }
        return true;
    }

    /**
     * {@code /rp page <id>} — what a click on a paged dialog runs, as the player
     * who clicked it: a sidebar button, a tab, a "Next" arrow.
     *
     * <p>A page is a dialog of its own (a Studio dialog's second page is
     * {@code studio:<id>.<page>}), so this opens a dialog — but only one the
     * dialog the player was last shown turns to, with a click running exactly
     * this command; see {@link ai.resourcepack.engine.core.dialog.DialogLinks}.
     * That is why every player may run it while {@code /rp dialog} is staff's:
     * it does what the click did and nothing else. The page opens with the
     * values the first one was opened with, so a punish menu about Steve is
     * still about Steve on its second page.
     *
     * <p>Silent when it works, like {@code /rp var}: the answer is the page on
     * their screen. A line when it does not, because a click that does nothing
     * is otherwise a mystery.
     *
     * <p><b>It opens the page at once, in the tick the click arrived in.</b> A
     * paged dialog from Studio is sent with {@code after_action: none}, so the
     * client keeps the page it was on in front of the player until this one
     * replaces it — and every tick spent here is a tick of a dead click. (Under
     * {@code close} the client shut the page before the command even left it,
     * and the player watched the world and their cursor jump to the middle for
     * a round trip; nothing on the server side was waiting on that either.)
     *
     * <p>{@code /rp page close} is the footer button of such a dialog: under
     * {@code none} the game's own button no longer closes anything, so Studio
     * gives it this, which closes whatever dialog the player has open — their
     * own, and nothing anybody could mind them closing.
     */
    /**
     * {@code /rp quick <id>} — what the button on a quick action's launcher
     * runs, as the player who pressed G. Every player may run it, because the
     * press is theirs; it opens only a dialog that is on the Quick Actions key,
     * and that dialog's own permission still applies.
     */
    private boolean quick(CommandSender sender, String[] args) {
        if (!(dialogs instanceof ai.resourcepack.engine.core.dialog.DialogsImpl impl) || !(sender instanceof Player player)) {
            Reply.to(sender, Messages.get("commands.interface.only-a-player-opens-a"));
            return true;
        }
        java.util.Optional<ContentId> id = args.length < 2 ? java.util.Optional.empty()
                : ContentId.parse(args[1].toLowerCase(Locale.ROOT));
        java.util.Optional<String> permission = id.flatMap(dialogs::info).flatMap(ai.resourcepack.engine.api.DialogInfo::permission);
        if (id.isEmpty() || (permission.isPresent() && !player.hasPermission(permission.get())) || !impl.openQuick(player, id.get())) {
            impl.close(player);
            Reply.to(player, Messages.get("commands.interface.that-is-not-something-the"));
        }
        return true;
    }

    private boolean page(CommandSender sender, String[] args) {
        if (!(dialogs instanceof ai.resourcepack.engine.core.dialog.DialogsImpl impl)) {
            Reply.to(sender, Messages.get("commands.interface.dialog-pages-are-not-available"));
            return true;
        }
        if (!(sender instanceof Player player)) {
            Reply.to(sender, Messages.get("commands.interface.only-a-player-turns-a"));
            return true;
        }
        if (args.length < 2) {
            Reply.to(sender, Messages.get("commands.interface.rp-page-id-close"));
            return true;
        }
        if (args[1].equalsIgnoreCase("close")) {
            // A Studio dialog's Close, which Escape presses too.
            impl.close(player, ai.resourcepack.engine.api.event.DialogCloseEvent.Reason.EXIT);
            return true;
        }
        java.util.Optional<ContentId> parsed = ContentId.parse(args[1].toLowerCase(Locale.ROOT));
        if (parsed.isEmpty() || !impl.links(player, parsed.get())) {
            // Said the same way whether the id is malformed, unknown or simply
            // not linked: from here all three are "no page of what you were
            // shown", and naming which would tell a player what exists.
            Reply.to(sender, impl.lastShown(player).isPresent()
                    ? Messages.get("commands.interface.dialog-you-were-shown-has-no-page", "name", args[1])
                    : Messages.get("commands.interface.open-a-dialog-first-rp"));
            return true;
        }
        ContentId id = parsed.get();
        if (!impl.mayTurn(player, id)) {
            return true;
        }
        java.util.Map<String, String> values = impl.lastShown(player)
                .map(ai.resourcepack.engine.core.dialog.DialogsImpl.Shown::values)
                .orElse(java.util.Map.of());
        if (!impl.follow(player, id, values)) {
            Reply.to(player, !impl.canShow(player, id)
                    ? Messages.get("commands.interface.that-page-is-drawn-in")
                    : Messages.get("commands.interface.game-would-not-open-the-console", "id", id));
        }
        return true;
    }

    /**
     * {@code /rp slot <container/index>} — what a click on a slot of a dialog
     * whose items move runs, as the player who clicked it: the first picks a
     * stack up, the second puts it down. See
     * {@link ai.resourcepack.dialogruntime.DialogSlots}.
     *
     * <p>Every player may run it, for {@code /rp page}'s reason: it acts only on
     * a slot the dialog the player was last shown has a click for, and only on
     * the player's own containers, so typing it does what the click did and
     * nothing more. Then it opens that dialog again at once, items where they
     * now are — Studio sends such a dialog with {@code after_action: none}, so
     * the old one stays up until this replaces it. Silent when it works, a line
     * when it does not.
     */
    private boolean slot(CommandSender sender, String[] args) {
        if (!(dialogs instanceof ai.resourcepack.engine.core.dialog.DialogsImpl impl)) {
            Reply.to(sender, Messages.get("commands.interface.dialogs-are-not-available-on"));
            return true;
        }
        if (!(sender instanceof Player player)) {
            Reply.to(sender, Messages.get("commands.interface.only-a-player-moves-an"));
            return true;
        }
        if (args.length < 2) {
            Reply.to(sender, Messages.get("commands.interface.rp-slot-slot"));
            return true;
        }
        java.util.Optional<ai.resourcepack.dialogruntime.DialogSlots.Key> key =
                ai.resourcepack.dialogruntime.DialogSlots.Key.parse(args[1]);
        java.util.Optional<ai.resourcepack.engine.core.dialog.DialogsImpl.Shown> shown = impl.lastShown(player);
        if (key.isEmpty() || shown.isEmpty() || !impl.holdsSlot(player, key.get())) {
            Reply.to(sender, shown.isPresent()
                    ? Messages.get("commands.interface.dialog-you-were-shown-has-no-slot", "name", args[1])
                    : Messages.get("commands.interface.open-a-dialog-first-rp-slot"));
            return true;
        }
        boolean wasHolding = impl.slots().held(player, shown.get().id()).isPresent();
        ai.resourcepack.dialogruntime.DialogSlots.Result result =
                impl.slots().click(player, shown.get().id(), key.get());
        if (result == ai.resourcepack.dialogruntime.DialogSlots.Result.NO_SUCH_SLOT) {
            Reply.to(sender, Messages.get("commands.interface.there-is-no-slot-to", "name", args[1]));
            return true;
        }
        // Picked up, put down or put back — or a move refused, which puts the
        // light out — so the dialog again, as things now are. A click on an empty
        // slot with nothing picked up changes nothing on screen, and costs nothing.
        if (result != ai.resourcepack.dialogruntime.DialogSlots.Result.NOTHING || wasHolding) {
            impl.reopen(player);
        }
        return true;
    }

    @Override
    public List<String> complete(CommandSender sender, String sub, String[] args) {
        if (sub.equals("page") && dialogs instanceof ai.resourcepack.engine.core.dialog.DialogsImpl impl) {
            // Only the pages a click on what they are looking at could open —
            // the only ones this would open anyway.
            if (args.length != 2 || !(sender instanceof Player player)) {
                return List.of();
            }
            List<String> options = new ArrayList<>(Completions.matchingIds(args[1], impl.linked(player)));
            options.addAll(Completions.matching(args[1], "close"));
            return options;
        }
        if (sub.equals("var") && dialogs instanceof ai.resourcepack.engine.core.dialog.DialogsImpl impl) {
            java.util.Map<String, List<String>> declared = impl.declared();
            if (args.length == 2) {
                return Completions.matching(args[1], new ArrayList<>(declared.keySet()));
            }
            if (args.length == 3) {
                return Completions.matching(args[2], declared.getOrDefault(args[1].toLowerCase(Locale.ROOT), List.of()));
            }
            return List.of();
        }
        // After a dialog's id: its values — the one nearly every dialog about
        // somebody wants, offered for every player online — and then, LAST
        // and only to somebody who may open one on somebody else, who to
        // open it for. Nobody else is offered a name at all: the player is
        // always them.
        if (sub.equals("dialog") && args.length >= 3) {
            List<String> options = new ArrayList<>();
            for (Player player : org.bukkit.Bukkit.getOnlinePlayers()) {
                options.add("target=" + player.getName());
            }
            boolean named = false;
            for (int i = 2; i < args.length - 1; i++) {
                named |= !args[i].contains("=");
            }
            if (!named && Targets.mayTargetOthers(sender, "dialog")) {
                options.addAll(Targets.names(sender, "dialog"));
            }
            return Completions.matching(args[args.length - 1], options);
        }
        if (sub.equals("sound") && args.length >= 3 && args[1].equalsIgnoreCase("stop")) {
            if (args.length == 3) {
                List<String> options = new ArrayList<>(Completions.matchingIds(args[2], sounds.ids()));
                options.addAll(Completions.matching(args[2], "all"));
                return options;
            }
            return args.length == 4 ? Completions.matching(args[3], Targets.names(sender, sub)) : List.of();
        }
        if (args.length == 3 && DRAWS.contains(sub)) {
            return Completions.matching(args[2], Targets.names(sender, sub));
        }
        if (args.length != 2) {
            return List.of();
        }
        switch (sub) {
            case "sound": {
                List<String> options = new ArrayList<>(Completions.matchingIds(args[1], sounds.ids()));
                options.addAll(Completions.matching(args[1], "stop"));
                return options;
            }
            case "screen":
                return Completions.matchingIds(args[1], overlays.screenIds());
            case "dialog":
                return Completions.matchingIds(args[1], dialogs.ids());
            case "hud": {
                List<String> options = new ArrayList<>(Completions.matchingIds(args[1], plainHudIds()));
                options.addAll(Completions.matching(args[1], "clear"));
                return options;
            }
            case "shader": {
                List<String> options = new ArrayList<>(Completions.matchingIds(args[1], overlays.shaderIds()));
                options.addAll(Completions.matching(args[1], "clear"));
                return options;
            }
            case "say":
                // Every icon as a ready-made placeholder, because the colons
                // are the part people get wrong.
                return Completions.matchingIds(args[1], icons.ids()).stream()
                        .map(id -> ":" + id + ":").toList();
            default:
                return List.of();
        }
    }

    private boolean sounds(CommandSender sender) {
        if (sounds.ids().isEmpty()) {
            Reply.to(sender, Messages.get("commands.interface.no-sounds-loaded-a-pack"));
            return true;
        }
        Reply.heading(sender, Messages.get("commands.interface.sounds"),
                Messages.get("commands.interface.sound-rp-sound-id-to", "count", sounds.ids().size()));
        for (ContentId id : sounds.ids()) {
            Reply.row(sender, id.toString(), sounds.info(id)
                    .map(sound -> sound.category()
                            + (sound.channels() == 0 ? "" : sound.stereo() ? Messages.get("commands.interface.stereo") : Messages.get("commands.interface.mono"))
                            + (sound.length() > 0 ? " · " + String.format(Locale.ROOT, "%.1fs", sound.length()) : "")
                            + sound.subtitle().map(text -> " · \"" + text + "\"").orElse(""))
                    .orElse(""));
        }
        return true;
    }

    private boolean sound(CommandSender sender, String[] args) {
        if (args.length < 2) {
            Reply.to(sender, Messages.get("commands.interface.rp-sound-id-player"));
            return true;
        }
        if (args[1].equalsIgnoreCase("stop")) {
            return stopSound(sender, args);
        }
        Player target = Targets.of(sender, args.length > 2 ? args[2] : null);
        if (target == null) {
            Reply.to(sender, Messages.get("commands.interface.name-a-player-rp-sound"));
            return true;
        }
        if (!Targets.permitted(sender, "sound", target)) {
            Targets.refuse(sender, "sound", Messages.get("commands.interface.play-a-sound-to"));
            return true;
        }
        boolean played = ContentId.parse(args[1]).map(id -> sounds.play(target, id))
                .orElse(Boolean.FALSE);
        if (!played) {
            Reply.to(sender, Messages.get("commands.interface.no-sound-called", "name", args[1]));
            return true;
        }
        // The client silently drops a sound it does not have, so a bare
        // "played" is a half-truth worth completing.
        Reply.to(sender, Messages.get("commands.interface.played-to-heard-nothing-the",
                "name", args[1], "player", target.getName()));
        return true;
    }

    /**
     * {@code /rp sound stop <id|all> [player]}: ends a track early. Under the
     * same permission as playing one, since it undoes no more than that did.
     * {@code all} is every custom sound and never vanilla's, so a player's
     * own music and the world around them keep going.
     */
    private boolean stopSound(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Reply.to(sender, Messages.get("commands.interface.rp-sound-stop-id-all"));
            return true;
        }
        Player target = Targets.of(sender, args.length > 3 ? args[3] : null);
        if (target == null) {
            Reply.to(sender, Messages.get("commands.interface.name-a-player-rp-sound-stop"));
            return true;
        }
        if (!Targets.permitted(sender, "sound", target)) {
            Targets.refuse(sender, "sound", Messages.get("commands.interface.stop-a-sound-for"));
            return true;
        }
        if (args[2].equalsIgnoreCase("all")) {
            for (ContentId id : sounds.ids()) {
                sounds.stop(target, id);
            }
            Reply.to(sender, Messages.get("commands.interface.stopped-every-custom-sound-for",
                    "player", target.getName()));
            return true;
        }
        boolean stopped = ContentId.parse(args[2]).map(id -> sounds.stop(target, id))
                .orElse(Boolean.FALSE);
        Reply.to(sender, stopped
                ? Messages.get("commands.interface.stopped-for",
                        "name", args[2], "player", target.getName())
                : Messages.get("commands.interface.no-sound-called", "name", args[2]));
        return true;
    }

    private boolean icons(CommandSender sender) {
        if (icons.ids().isEmpty()) {
            Reply.to(sender, Messages.get("commands.interface.no-icons-loaded-a-pack"));
            return true;
        }
        Reply.heading(sender, Messages.get("commands.interface.icons"),
                Messages.get("commands.interface.icon-write-one-as-namespace",
                "count", icons.ids().size()));
        for (ContentId id : icons.ids()) {
            // The character itself, so somebody can see it rendered right
            // there beside the id it came from.
            Reply.row(sender, id.toString(),
                    icons.character(id).orElse("?") + " · :" + id + ":");
        }
        return true;
    }

    private boolean say(CommandSender sender, String[] args) {
        // Proof the placeholder works in ordinary text, which is the whole
        // point of putting the glyphs in the default font.
        if (args.length < 2) {
            Reply.to(sender, Messages.get("commands.interface.rp-say-text-with-namespace"));
            return true;
        }
        // And text effects, so <fx:fire> can be tried the same way.
        sender.sendMessage(ai.resourcepack.engine.core.textfx.TextEffectCatalogue.formatInstalled(
                icons.format(String.join(" ", Arrays.copyOfRange(args, 1, args.length)))));
        return true;
    }

    private boolean screens(CommandSender sender) {
        for (ContentId id : overlays.screenIds()) {
            Reply.to(sender, id + "  " + overlays.screen(id).map(o -> o.container()).orElse("?"));
        }
        for (ContentId id : plainHudIds()) {
            Reply.to(sender, id + "  "
                    + overlays.hud(id).map(o -> o.slot().name().toLowerCase(Locale.ROOT)).orElse("?"));
        }
        if (overlays.screenIds().isEmpty() && plainHudIds().isEmpty()) {
            Reply.to(sender, Messages.get("commands.interface.no-screens-or-huds-loaded"));
        }
        return true;
    }

    /**
     * The HUDs that are not shader objects.
     *
     * <p>A shader object is a HUD to the runtime and not to the person typing:
     * they made it in Studio's shader editor, and finding it under
     * {@code /rp hud} is finding it under a name they never used. So each
     * command lists only its own.
     */
    private List<ContentId> plainHudIds() {
        List<ContentId> ids = new ArrayList<>(overlays.hudIds());
        ids.removeAll(overlays.shaderIds());
        return ids;
    }

    private boolean isShader(ContentId id) {
        return overlays.hud(id).map(o -> o.isShader()).orElse(Boolean.FALSE);
    }

    private boolean shaders(CommandSender sender) {
        java.util.Collection<ContentId> ids = overlays.shaderIds();
        if (ids.isEmpty()) {
            Reply.to(sender, Messages.get("commands.interface.no-shader-objects-loaded-make"));
            return true;
        }
        Reply.heading(sender, Messages.get("commands.interface.shaders"),
                Messages.get("commands.interface.shader-object-rp-shader-id", "count", ids.size()));
        // Whether the sender would see each one, for the same reason /rp
        // dialogs says it: a shader's picture is in one pushed pack, and
        // somebody not holding it gets a success and a blank screen.
        Player self = sender instanceof Player ? (Player) sender : null;
        for (ContentId id : ids) {
            String slot = overlays.hud(id).map(o -> o.slot() == ai.resourcepack.engine.api.OverlayInfo.Slot.BOSS_BAR
                    ? Messages.get("commands.interface.boss-bar")
                    : Messages.get("commands.interface.action-bar")).orElse("?");
            String note = self == null
                    ? slot
                    : runtime.isShowing(self, id)
                    ? Messages.get("commands.interface.showing", "slot", slot)
                    : overlays.canShow(self, id)
                    ? slot
                    : Messages.get("commands.interface.you-are-not-holding-its", "slot", slot);
            Reply.row(sender, id.toString(), note);
        }
        return true;
    }

    private boolean shader(CommandSender sender, String[] args) {
        if (args.length < 2) {
            Reply.to(sender, Messages.get("commands.interface.rp-shader-id-clear-player"));
            return true;
        }
        Player target = Targets.of(sender, args.length > 2 ? args[2] : null);
        if (target == null) {
            Reply.to(sender, Messages.get("commands.interface.name-a-player-rp-shader"));
            return true;
        }
        if (!Targets.permitted(sender, "shader", target)) {
            Targets.refuse(sender, "shader", Messages.get("commands.interface.show-or-clear-a-shader"));
            return true;
        }
        if (args[1].equalsIgnoreCase("clear")) {
            // Only the shaders. A plain HUD somebody else put up is not this
            // command's to take down; /rp hud clear is the one that clears all.
            for (ContentId id : overlays.shaderIds()) {
                runtime.hide(target, id);
            }
            Reply.to(sender, Messages.get("commands.interface.cleared"));
            return true;
        }
        java.util.Optional<ContentId> parsed = ContentId.parse(args[1]).filter(this::isShader);
        if (parsed.isEmpty()) {
            boolean isHud = ContentId.parse(args[1]).flatMap(overlays::hud).isPresent();
            Reply.to(sender, isHud
                    ? Messages.get("commands.interface.hud-not-a-shader-rp", "name", args[1])
                    : Messages.get("commands.interface.no-shader-called-rp-shaders", "name", args[1]));
            return true;
        }
        if (!overlays.canShow(target, parsed.get())) {
            Reply.to(sender, Messages.get("commands.interface.not-holding-the-pack-is",
                    "player", target.getName(), "name", args[1]));
            return true;
        }
        runtime.show(target, parsed.get());
        return true;
    }

    private boolean screen(CommandSender sender, String[] args) {
        if (args.length < 2) {
            Reply.to(sender, Messages.get("commands.interface.rp-screen-id-player"));
            return true;
        }
        Player target = Targets.of(sender, args.length > 2 ? args[2] : null);
        if (target == null) {
            Reply.to(sender, Messages.get("commands.interface.name-a-player-rp-screen"));
            return true;
        }
        if (!Targets.permitted(sender, "screen", target)) {
            Targets.refuse(sender, "screen", Messages.get("commands.interface.open-a-screen-on"));
            return true;
        }
        if (ContentId.parse(args[1]).flatMap(id -> overlays.open(target, id)).isEmpty()) {
            Reply.to(sender, Messages.get("commands.interface.no-screen-called", "name", args[1]));
        }
        return true;
    }

    private boolean dialogs(CommandSender sender) {
        if (dialogs.ids().isEmpty()) {
            Reply.to(sender, Messages.get("commands.interface.no-dialogs-loaded-a-pack"));
            return true;
        }
        Reply.heading(sender, Messages.get("commands.interface.dialogs"),
                Messages.get("commands.interface.dialog-rp-dialog-id-to", "count", dialogs.ids().size()));
        // Whether the sender could be shown each one, when the sender is
        // somebody who could be. It is the question that is otherwise only
        // answerable by trying: a pushed dialog belongs to one pack, and a
        // listing that does not say so reads as a menu of screens that all
        // work.
        org.bukkit.entity.Player self = sender instanceof org.bukkit.entity.Player
                ? (org.bukkit.entity.Player) sender
                : null;
        boolean slowPages = false;
        for (ContentId id : dialogs.ids()) {
            String name = dialogs.info(id).map(d -> d.name()).orElse("");
            boolean pushed = dialogs.info(id).map(d -> d.fromPushedPack()).orElse(Boolean.FALSE);
            String note = !pushed
                    ? name
                    : self == null
                    ? name.isEmpty()
                    ? Messages.get("commands.interface.pushed")
                    : Messages.get("commands.interface.pushed-2", "name", name)
                    : dialogs.canShow(self, id)
                    ? name.isEmpty()
                    ? Messages.get("commands.interface.pushed-you-hold-it")
                    : Messages.get("commands.interface.pushed-you-hold-it-2", "name", name)
                    : name.isEmpty()
                    ? Messages.get("commands.interface.pushed-you-are-not-holding")
                    : Messages.get("commands.interface.pushed-you-are-not-holding-it", "name", name);
            // Whether its pages turn on the client or wait for the server: the
            // difference somebody notices as a delay, and fixes with a restart.
            Boolean instant = dialogs instanceof ai.resourcepack.engine.core.dialog.DialogsImpl impl
                    ? impl.pagesTurnInstantly(id) : null;
            if (instant != null) {
                slowPages |= !instant;
                note = (note.isEmpty() ? "" : note + " · ") + (instant
                        ? Messages.get("commands.interface.pages-turn-instantly")
                        : Messages.get("commands.interface.pages-wait-for-the-server"));
            }
            // The command players open it with, or why it has none it asked for.
            if (dialogs instanceof ai.resourcepack.engine.core.dialog.DialogsImpl impl) {
                java.util.Optional<String> command = impl.commandOf(id);
                java.util.Optional<ai.resourcepack.engine.api.DialogInfo> info = dialogs.info(id);
                if (command.isPresent()) {
                    note = note.isEmpty()
                            ? Messages.get("commands.interface.opens-with",
                                    "command", command.get(),
                                    "permission", info.flatMap(d -> d.permission()).map(p -> " (" + p + ")").orElse(""))
                            : Messages.get("commands.interface.opens-with-2",
                                    "note", note, "command", command.get(),
                                    "permission", info.flatMap(d -> d.permission()).map(p -> " (" + p + ")").orElse(""));
                } else if (info.isPresent() && impl.commandTaken(info.get())) {
                    note = note.isEmpty()
                            ? Messages.get("commands.interface.taken-by-another-plugin",
                                    "command", info.get().command().orElse(""))
                            : Messages.get("commands.interface.taken-by-another-plugin-2",
                                    "note", note, "command", info.get().command().orElse(""));
                }
            }
            Reply.row(sender, id.toString(), note);
        }
        if (slowPages && dialogs.supported()) {
            Reply.to(sender, Messages.get("commands.interface.pages-turn-instantly-once-the"));
        }
        // Both of these are things somebody would otherwise find out by a
        // command doing nothing, which is the failure this whole listing
        // exists to prevent.
        if (!dialogs.supported()) {
            Reply.to(sender, Messages.get("commands.interface.this-server-is-older-than"));
        }
        return true;
    }

    private boolean dialog(CommandSender sender, String[] args) {
        // The player is only offered to somebody who may open one on somebody
        // else: for everybody else it is always themselves.
        boolean others = Targets.mayTargetOthers(sender, "dialog");
        if (args.length < 2) {
            Reply.to(sender, others
                    ? Messages.get("commands.interface.rp-dialog-id-name-value")
                    : Messages.get("commands.interface.rp-dialog-id-name-value-2"));
            return true;
        }
        // Values are name=value; the one word without "=" is the player. It is
        // written LAST ("/rp dialog punish target=Steve Admin") and found
        // wherever it is, because the order it replaced ("/rp dialog punish
        // Admin target=Steve") is in command blocks and other plugins, and
        // should go on working. With none it opens for whoever typed it.
        String named = null;
        java.util.Map<String, String> values = new java.util.LinkedHashMap<>();
        for (int i = 2; i < args.length; i++) {
            int eq = args[i].indexOf('=');
            if (eq > 0) {
                values.put(args[i].substring(0, eq), args[i].substring(eq + 1));
                continue;
            }
            if (eq == 0 || named != null) {
                Reply.to(sender, others
                        ? Messages.get("commands.interface.not-name-value-a-dialogs", "name", args[i])
                        : Messages.get("commands.interface.not-name-value-a-dialogs-values",
                                "name", args[i]));
                return true;
            }
            named = args[i];
        }
        Player target = Targets.of(sender, named);
        if (target == null) {
            Reply.to(sender, named == null
                    ? Messages.get("commands.interface.name-a-player-rp-dialog")
                    : Messages.get("commands.interface.nobody-called-is-online", "name", named));
            return true;
        }
        // Opening one ABOUT somebody (target=Steve) is opening it on yourself;
        // only putting it on another player's screen is the others node.
        if (!Targets.permitted(sender, "dialog", target)) {
            Targets.refuse(sender, "dialog", Messages.get("commands.interface.open-a-dialog-on"));
            return true;
        }
        java.util.Optional<ContentId> parsed = ContentId.parse(args[1]);
        if (parsed.map(id -> dialogs.show(target, id, values)).orElse(Boolean.FALSE)) {
            return true;
        }
        // FOUR ways to fail and they want different answers — a version, a
        // name, a pack, or the dialog itself. Saying "no dialog called that"
        // to somebody on 1.21.5 sends them looking for a typo that is not
        // there, and saying anything about the pack to somebody whose JSON is
        // malformed sends them re-pushing for ever.
        //
        // The fourth used to be "restart the server", which was the single
        // most common answer this command gave and is now never the right one:
        // a dialog travels inside the command that opens it, so reaching here
        // means the GAME would not take it. That is a fault in the dialog, and
        // the console has the game's own words for it.
        if (!dialogs.supported()) {
            Reply.to(sender, Messages.get("commands.interface.dialogs-need-minecraft-1-21"));
        } else if (parsed.flatMap(dialogs::info).isEmpty()) {
            Reply.to(sender, Messages.get("commands.interface.no-dialog-called", "name", args[1]));
        } else if (!parsed.map(id -> dialogs.canShow(target, id)).orElse(Boolean.FALSE)) {
            Reply.to(sender, Messages.get("commands.interface.not-holding-the-pack-s",
                    "player", target.getName(), "name", args[1]));
        } else {
            Reply.to(sender, Messages.get("commands.interface.game-would-not-open-the-console-says",
                    "name", args[1]));
        }
        return true;
    }

    private boolean hud(CommandSender sender, String[] args) {
        if (args.length < 2) {
            Reply.to(sender, Messages.get("commands.interface.rp-hud-id-clear-player"));
            return true;
        }
        Player target = Targets.of(sender, args.length > 2 ? args[2] : null);
        if (target == null) {
            Reply.to(sender, Messages.get("commands.interface.name-a-player-rp-hud"));
            return true;
        }
        if (!Targets.permitted(sender, "hud", target)) {
            Targets.refuse(sender, "hud", Messages.get("commands.interface.show-or-clear-a-hud"));
            return true;
        }
        if (args[1].equalsIgnoreCase("clear")) {
            // Both halves: the boss bar this engine may be holding, and
            // whatever the player is WEARING on the action bar.
            runtime.hideAll(target);
            overlays.clear(target);
            Reply.to(sender, Messages.get("commands.interface.cleared"));
            return true;
        }
        // Shown rather than sent. The action bar fades after about three
        // seconds, so a one-shot draw is a picture that vanishes — which is
        // what this command used to do, against an enum whose javadoc has
        // always said an overlay is "redrawn while shown". `clear` is how it
        // comes off.
        // A shader id still draws here although nothing lists or completes it:
        // Studio relayed `/rp hud <shader>` before `/rp shader` existed, and a
        // Studio talking to an engine that predates it still has to.
        boolean drawn = ContentId.parse(args[1]).map(id -> runtime.show(target, id))
                .orElse(Boolean.FALSE);
        if (!drawn) {
            Reply.to(sender, Messages.get("commands.interface.no-hud-called", "name", args[1]));
        }
        return true;
    }
}
