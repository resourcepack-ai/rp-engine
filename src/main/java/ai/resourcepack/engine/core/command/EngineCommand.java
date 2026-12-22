package ai.resourcepack.engine.core.command;

import ai.resourcepack.engine.api.BuiltPack;
import ai.resourcepack.engine.api.ContentKind;
import ai.resourcepack.engine.api.ContentRegistry;
import ai.resourcepack.engine.core.Chat;
import ai.resourcepack.engine.core.Messages;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The one command, and the two that stand beside it.
 *
 * <p>{@code /rpengine} is a router and nothing else: it decides whether
 * somebody may run a subcommand, hands it to the {@link Area} that owns it,
 * and prints the summary when nothing was asked for. Every subcommand's
 * behaviour lives in its area, which is why adding one is a change to one
 * small class rather than a case in a switch nobody can see the end of.
 *
 * <p>{@code /emote} and {@code /emotereply} are separate commands rather than
 * subcommands because most players will never type {@code /rp} at all, and
 * they are answered here so that all three share one completer.
 */
public final class EngineCommand implements CommandExecutor, TabCompleter {

    private final ContentRegistry registry;
    private final Supplier<List<BuiltPack>> built;
    private final EmoteCommands emote;

    /** Subcommand to the area that owns it, in the order they are offered. */
    private final Map<String, Area> areas = new LinkedHashMap<>();

    /** The areas themselves, in the order the help reads them out. */
    private final List<Area> groups;

    public EngineCommand(ContentRegistry registry, Supplier<List<BuiltPack>> built,
                         ContentCommands content, ModelCommands models,
                         InterfaceCommands ui, EmoteCommands emote,
                         SyncCommands sync, LiquidCommands liquid,
                         VehicleCommands vehicles, ObjectCommands objects, EditCommands edit, Armor3dCommands armor3d,
                         CosmeticCommands cosmetics,
                         TextEffectCommands textEffects, VfxCommands vfx, TransitionCommands transitions,
                         MusicCommands music, ScoreboardCommands scoreboards,
                         BossBarCommands bossBars,
                         AdjustCommands adjust) {
        this.registry = registry;
        this.built = built;
        this.emote = emote;
        this.groups = List.of(content, models, adjust, ui, scoreboards, bossBars, music, textEffects, vfx, transitions, emote, sync, liquid, vehicles, objects, edit, armor3d, cosmetics);
        for (Area area : groups) {
            for (String sub : area.subcommands()) {
                areas.put(sub, area);
            }
        }

        // What Chat needs to tell "/rp sync <code>" from "/rp sync <code>
        // first": every command there is, not every command with a line of
        // help. Areas whose help covers several verbs in one line say so in
        // signatures(); see Area.
        Set<String> known = new LinkedHashSet<>();
        for (Area area : groups) {
            known.addAll(area.signatures());
        }
        Chat.commands(known);
    }

    /**
     * Adopts a chat palette. Called on enable and on every reload.
     *
     * <p>Static, and on the router rather than on {@link Reply}, because Reply
     * is package-private: this is the command layer's one public door for it,
     * and the plugin walks through it before anything can talk.
     */
    public static void style(ChatStyle style) {
        Reply.style(style);
    }

    /**
     * The tag in front of every line, for the handful of places outside this
     * package that write to a player directly.
     */
    public static String prefix() {
        return Reply.style().prefix();
    }

    /** The whole palette, for those same places when a line needs more than the prefix. */
    public static ChatStyle chatStyle() {
        return Reply.style();
    }

    /**
     * One prefixed line, for those same places.
     *
     * <p>{@link #prefix()} plus {@code sendMessage} was what they all did, and
     * it is now the wrong way round: a line sent that way is plain text, so a
     * command in it is something to type rather than something to click. This
     * is the same door, one step further in.
     */
    public static void say(CommandSender who, String line) {
        Reply.to(who, line);
    }

    /**
     * What a subcommand needs: {@code rpengine.<subcommand>}, without
     * exception.
     *
     * <p>A node per command rather than three buckets. Buckets are somebody
     * else's guess about which permissions belong together, and the guess is
     * always wrong for some server: the person who may reload content is not
     * necessarily the person who may purge every model in a hundred blocks.
     * The parents in {@code plugin.yml} are how a server that does not care
     * grants them in one line — which is the convenience buckets were reaching
     * for, without the guess.
     */
    public static String permissionFor(String sub) {
        return "rpengine." + sub;
    }

    /**
     * What pointing a subcommand at SOMEBODY ELSE needs:
     * {@code rpengine.<subcommand>.others}, on top of {@link #permissionFor}.
     *
     * <p>Every command that takes a {@code [player]} — a sound, a screen, a
     * HUD, a shader, a dialog, a dialog setting, a set of armour, a model bound
     * onto a player — checks it when the player named is not the one running
     * it (see {@code Targets.permitted}). The emote's cast has its own pair,
     * {@code rpengine.emote.cast} and {@code .force}, because a cast is asked
     * first; an invitation to share a sync is answered by the person invited,
     * and so needs nothing more than the sync itself.
     */
    public static String othersPermissionFor(String sub) {
        return permissionFor(sub) + ".others";
    }

    /** Every subcommand there is. The plugin's own {@code plugin.yml} mirrors it. */
    public List<String> subcommands() {
        return List.copyOf(areas.keySet());
    }

    private boolean allowed(CommandSender sender, String sub) {
        return areas.containsKey(sub) && sender.hasPermission(permissionFor(sub));
    }

    /**
     * The subcommands a dialog's buttons run, which nobody types.
     *
     * <p>Every player holds their nodes, because a click on a dialog runs them
     * as that player — so they stay runnable. But completing them, or listing
     * them in the help of somebody who only came to see what they can do, is
     * six lines of machinery between a player and the two commands they
     * wanted. Staff, who hold {@code rpengine.info}, still see them in the help.
     */
    static final Set<String> PLUMBING = Set.of("var", "page", "slot", "click", "run", "quick");

    /**
     * Answering an invitation, which nobody needs permission to do.
     *
     * <p>The permission is checked on the first word, which is the subcommand
     * the router dispatches on — and that is right everywhere except here.
     * {@code rpengine.sync} means "may live-test a pack from Studio", defaults
     * to op, and is exactly the right gate on {@code /rp sync <code>} and
     * {@code /rp sync add}. But {@code accept} and {@code deny} are not that
     * command: they are the reply to it, run by the ordinary player somebody
     * just invited, and the blanket check meant the plugin sent them a message
     * saying "/rp sync accept, or deny" and then refused them.
     *
     * <p>Same reasoning as {@code /emotereply}, which is ungated in
     * {@code plugin.yml} for the identical reason: a player who cannot reply
     * is a player who cannot refuse. Neither can do anything except answer
     * something already addressed to them — there is nothing here to abuse
     * without an invitation, and an invitation is somebody else's decision.
     */
    private static boolean ungated(String sub, String[] args) {
        if (!sub.equals("sync") || args.length < 2) {
            return false;
        }
        String verb = args[1].toLowerCase(Locale.ROOT);
        return verb.equals("accept") || verb.equals("deny");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        org.bukkit.plugin.Plugin plugin = org.bukkit.plugin.java.JavaPlugin.getProvidingPlugin(EngineCommand.class);
        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "emote": {
                if (!ai.resourcepack.engine.core.Regions.folia()) {
                    return emote.perform(sender, args);
                }
                // The emote's words, after the subcommand slot CommandThreads skips.
                String[] words = new String[args.length + 1];
                words[0] = "emote";
                System.arraycopy(args, 0, words, 1, args.length);
                CommandThreads.run(plugin, sender, "emote", words, () -> emote.perform(sender, args));
                return true;
            }
            case "emotereply":
                return emote.reply(sender, args);
            default:
                break;
        }

        String sub = args.length == 0 ? "info" : args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("info") || sub.equals("help")) {
            return info(sender);
        }
        if (!areas.containsKey(sub)) {
            Reply.error(sender, Messages.get("commands.general.no-such-command-rp-for"));
            return true;
        }
        if (!ungated(sub, args) && !allowed(sender, sub)) {
            Reply.error(sender, Messages.get("commands.general.you-need-for-that", "permission", permissionFor(sub)));
            return true;
        }
        if (!ai.resourcepack.engine.core.Regions.folia()) {
            return areas.get(sub).run(sender, sub, args);
        }
        // On Folia, on the thread that owns what the command is about; its
        // usage line, if it wants one, is printed from there.
        CommandThreads.run(plugin, sender, sub, args, () -> {
            if (!areas.get(sub).run(sender, sub, args)) {
                Reply.to(sender, Messages.get("commands.general.usage", "label", label, "sub", sub));
            }
        });
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "emote":
                return emote.completePerform(sender, args);
            case "emotereply":
                return emote.completeReply(args);
            default:
                break;
        }

        if (args.length <= 1) {
            // Only what they can actually run. Completing a command that then
            // refuses is worse than not completing it.
            List<String> theirs = new ArrayList<>();
            for (String sub : areas.keySet()) {
                if (allowed(sender, sub) && !PLUMBING.contains(sub)) {
                    theirs.add(sub);
                }
            }
            if (sender.hasPermission(permissionFor("info"))) {
                theirs.add("info");
            }
            return Completions.matching(args.length == 0 ? "" : args[0], theirs);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        return allowed(sender, sub) ? areas.get(sub).complete(sender, sub, args) : List.of();
    }

    /**
     * What this server holds, and every command that reaches it.
     *
     * <p>One subcommand per line, in named groups, with the arguments and a
     * sentence about what it does. It used to be eight lines of pipe-separated
     * names — six unrelated commands crammed onto one row because they
     * happened to fit — which told you what existed and nothing else.
     *
     * <p>Only what the reader can actually run, for the same reason the
     * completer offers only that: a help listing a command that then refuses
     * is worse than one that leaves it out. That is also why the command list
     * is not behind {@code rpengine.info} — a player who may only emote is
     * still told so — and only the counts of what is loaded are.
     */
    private boolean info(CommandSender sender) {
        boolean staff = sender.hasPermission(permissionFor("info"));
        if (staff) {
            Reply.to(sender, Messages.get("commands.general.id-across-namespace-bundle",
                    "ids", registry.ids().size(), "namespaces", registry.namespaces().size(),
                    "bundles", built.get().size()));

            List<String> kinds = new ArrayList<>();
            for (ContentKind kind : ContentKind.values()) {
                int count = registry.ids(kind).size();
                if (count > 0) {
                    kinds.add(Messages.get("commands.general.kind-"
                            + kind.name().toLowerCase(Locale.ROOT).replace('_', '-'), "count", count));
                }
            }
            Reply.to(sender, kinds.isEmpty()
                    ? Messages.get("commands.general.nothing-loaded")
                    : String.join(", ", kinds));
        }

        boolean any = false;
        for (Area area : groups) {
            List<Help> lines = area.help().stream()
                    .filter(line -> allowed(sender, line.command()))
                    .filter(line -> staff || !PLUMBING.contains(line.command()))
                    .toList();
            if (lines.isEmpty()) {
                continue;
            }
            any = true;
            sender.sendMessage("");
            sender.sendMessage(Reply.style().heading() + area.title());
            for (Help line : lines) {
                // Deliberately NOT through Chat: the help is a list of
                // commands, and a list where every line is a link is a wall of
                // underlines rather than a page somebody can read. The links
                // are for a command named in the middle of a sentence, where
                // one stands out because the rest of the line is prose.
                sender.sendMessage(line.render(sender));
            }
        }
        if (!any && !staff) {
            Reply.to(sender, sender.hasPermission(permissionFor("emote"))
                    ? Messages.get("commands.general.nothing-here-for-you-to")
                    : Messages.get("commands.general.nothing-here-for-you-to-run"));
        }
        return true;
    }
}
