package ai.resourcepack.engine.core.command;

import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.distribution.DistributionManager;
import ai.resourcepack.engine.core.sync.SyncClient;
import ai.resourcepack.engine.core.sync.SyncCodes;
import ai.resourcepack.engine.core.sync.SyncGroup;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Live-testing a pack from Studio: {@code sync} and {@code distribute}.
 *
 * <p>{@code sync} is one verb group rather than a party system beside it,
 * because the feature is "who else receives my pushes" — a property of a sync,
 * not a social structure. That is also why there is no disband and no
 * ownership transfer: the group lives exactly as long as the sync does.
 *
 * <p>{@code distribute} is the other end of the same idea, and the reason it
 * sits here: one binds a pack to a person for as long as they are testing, the
 * other binds one to the server for everybody who joins.
 */
public final class SyncCommands implements Area {

    private static final List<String> VERBS =
            List.of("add", "accept", "deny", "remove", "leave", "who", "stop");

    /** The two that name somebody. Everything else takes no argument. */
    private static final List<String> TAKES_PLAYER = List.of("add", "remove");

    private final Server server;
    private final SyncClient sync;
    private final SyncGroup group;
    private final DistributionManager distribution;
    /** Tells studio the roster of a code, which it wants whole on every change. */
    private final Consumer<String> announce;
    /** Takes a pushed pack back off one player, leaving the server's own content. */
    private final Consumer<String> unpush;

    /** Whether a player joined through Geyser, which studio needs to build them the right pack. */
    private final java.util.function.Predicate<java.util.UUID> isBedrock;

    /**
     * When each player last tried codes, and how many: {@link #CODE_TRIES} a
     * {@link #CODE_WINDOW_MS}. The far end counts misses per server ADDRESS,
     * so on a server many people share, one player guessing used to spend
     * everybody's budget, and each try is a blocking connect when the socket
     * is down.
     */
    private final java.util.Map<java.util.UUID, long[]> tries = new java.util.concurrent.ConcurrentHashMap<>();

    static final int CODE_TRIES = 5;
    static final long CODE_WINDOW_MS = 10 * 60 * 1000L;

    public SyncCommands(Server server, SyncClient sync, SyncGroup group,
                        DistributionManager distribution,
                        Consumer<String> announce, Consumer<String> unpush,
                        java.util.function.Predicate<java.util.UUID> isBedrock) {
        this.server = server;
        this.sync = sync;
        this.group = group;
        this.distribution = distribution;
        this.announce = announce;
        this.unpush = unpush;
        this.isBedrock = isBedrock == null ? id -> false : isBedrock;
    }

    @Override
    public String title() {
        return Messages.get("help.titles.studio");
    }

    @Override
    public List<Help> help() {
        return List.of(
                Help.of("sync", "<code>", Messages.get("help.sync.pair-with-a-pack-in")),
                Help.of("sync add", "<player>", Messages.get("help.sync.share-your-pushes")),
                Help.of("sync", "who|leave|stop", Messages.get("help.sync.see-or-end-a-sync")),
                Help.of("distribute", "<code|off>", Messages.get("help.sync.serve-it-to-everyone")));
    }

    /**
     * Every verb, not just the four the help has room to spell.
     *
     * <p>The help is width-limited, so {@code who|leave|stop} is one line for
     * three commands and {@code accept}, {@code deny} and {@code remove} have
     * no line at all — they are answers to something, reached from the message
     * that asks. Chat needs all of them anyway, or the invitation that says
     * "/rp sync accept, or deny" gets linked as far as "/rp sync" and runs
     * that instead.
     */
    @Override
    public List<String> signatures() {
        List<String> all = new ArrayList<>();
        all.add(Messages.get("commands.sync.sync-code"));
        all.add(Messages.get("commands.sync.distribute-code-off"));
        for (String verb : VERBS) {
            all.add(TAKES_PLAYER.contains(verb)
                    ? Messages.get("commands.sync.sync-player", "verb", verb)
                    : Messages.get("commands.sync.sync", "verb", verb));
        }
        return all;
    }

    @Override
    public boolean run(CommandSender sender, String sub, String[] args) {
        if (sub.equals("distribute")) {
            return distribute(sender, args);
        }
        if (!(sender instanceof Player)) {
            Reply.to(sender, Messages.get("commands.sync.rp-sync-as-a-player"));
            return true;
        }
        return sync((Player) sender, args);
    }

    @Override
    public List<String> complete(CommandSender sender, String sub, String[] args) {
        if (sub.equals("distribute")) {
            // The code comes off a web page, so only the one word can be
            // offered — but "off" is the one somebody has to guess otherwise.
            if (args.length == 3 && args[1].equalsIgnoreCase("off")) {
                return Completions.matching(args[2], "--keep");
            }
            return args.length == 2 ? Completions.matching(args[1], "off") : List.of();
        }
        if (args.length == 2) {
            // A code cannot be completed — it comes off a web page — so the
            // words are offered and the code is simply typed.
            return Completions.matching(args[1], VERBS);
        }
        if (args.length != 3) {
            return List.of();
        }
        String verb = args[1].toLowerCase(Locale.ROOT);
        if (verb.equals("add")) {
            // Only people who could actually accept: somebody already on a sync
            // cannot be added to a second one, so offering them is offering a
            // command that will refuse.
            List<String> free = new ArrayList<>();
            for (Player online : server.getOnlinePlayers()) {
                if (group.receiving(online.getName()).isEmpty()) {
                    free.add(online.getName());
                }
            }
            return Completions.matching(args[2], free);
        }
        if (verb.equals("remove")) {
            return Completions.matching(args[2],
                    group.codeOf(sender.getName()).map(group::recipients).orElse(List.of()));
        }
        return List.of();
    }

    private boolean distribute(CommandSender sender, String[] args) {
        if (args.length < 2) {
            Reply.to(sender, Messages.get("commands.sync.rp-distribute-code-serve-a"));
            Reply.to(sender, Messages.get("commands.sync.rp-distribute-off-stop"));
            Reply.to(sender, Messages.get("commands.sync.rp-distribute-off-keep-stop"));
            return true;
        }
        if (args[1].equalsIgnoreCase("off")) {
            boolean keep = args.length > 2 && args[2].equalsIgnoreCase("--keep");
            distribution.unbind(sender, keep);
            return true;
        }
        distribution.claim(sender, args[1]);
        return true;
    }

    private boolean sync(Player player, String[] args) {
        String verb = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "who";
        switch (verb) {
            case "add":
                return add(player, args);
            case "accept":
                return accept(player);
            case "deny":
                return deny(player);
            case "remove":
                return remove(player, args);
            case "leave":
                return leave(player);
            case "stop":
                return stop(player);
            case "who":
                return who(player);
            default:
                return claim(player, args[1]);
        }
    }

    /**
     * The ref {@code player}'s pushes arrive under, claiming one if they have
     * none and this server can vouch for them.
     *
     * <p>On an ordinary server that is the code they typed, and nothing else
     * counts. On a trusted server nobody types a code: studio reaches a
     * permalinked player by uuid, off the presence this server announces, so
     * their sync exists whether or not the plugin has a row for it. The row
     * is what {@code /rp sync add} needs, so it is made here, keyed by the
     * same uuid studio addresses - which is also what the roster then goes
     * out under, and the far end accepts a roster by uuid only from the
     * socket that announced that player. Until 2026-09-04 a permalinked
     * player was told "You are not synced" by a server that was telling studio
     * they were.
     */
    private Optional<String> own(Player player) {
        Optional<String> code = group.codeOf(player.getName());
        if (code.isPresent() || !sync.announcesPresence()) {
            return code;
        }
        String ref = player.getUniqueId().toString().replace("-", "");
        group.claim(ref, player.getName());
        return Optional.of(ref);
    }

    /** How a ref reads in chat: a code as itself, a uuid as what it stands for. */
    private static String describe(String ref) {
        return SyncCodes.isUuid(ref)
                ? Messages.get("commands.sync.your-account")
                : ref;
    }

    private boolean add(Player player, String[] args) {
        if (args.length < 3) {
            Reply.to(player, Messages.get("commands.sync.rp-sync-add-player"));
            return true;
        }
        own(player);
        Player target = server.getPlayerExact(args[2]);
        if (target == null) {
            Reply.to(player, Messages.get("commands.sync.not-online", "player", args[2]));
            return true;
        }
        switch (group.invite(player.getName(), target.getName())) {
            case OK:
                Reply.to(player, Messages.get("commands.sync.asked", "player", target.getName()));
                // Both commands written out in full, because only a full one
                // is clickable — "or deny" on its own is a word in a sentence
                // and the player would have to type the rest of it. The emote
                // invitation solves the same problem with [accept] [deny]
                // buttons; this is the same idea with less machinery.
                Reply.to(target, Messages.get("commands.sync.wants-to-share-a-pack", "player", player.getName()));
                return true;
            case NOT_SYNCED:
                Reply.to(player, Messages.get("commands.sync.you-are-not-synced-rp"));
                return true;
            case SELF:
                Reply.to(player, Messages.get("commands.sync.you-already-get-your-own"));
                return true;
            default:
                Reply.to(player, Messages.get("commands.sync.already-on-a-sync", "player", target.getName()));
                return true;
        }
    }

    /**
     * Answering an invitation tells BOTH people.
     *
     * <p>Only the person who typed the command heard anything until 0.42.0,
     * so from the other end an invitation went out and nothing ever came
     * back \u2014 no accept, no decline, no way to tell the difference between
     * being turned down and being ignored. Every message in this class is
     * paired for that reason: the whole feature is two players, and a reply
     * that reaches one of them is half a reply.
     */
    private boolean accept(Player player) {
        // Asked before accepting, because accepting consumes the invite and
        // there is then nobody left to tell.
        Optional<String> owner = group.invitedBy(player.getName());
        Optional<String> joined = group.accept(player.getName());
        if (joined.isEmpty()) {
            Reply.to(player, Messages.get("commands.sync.nobody-has-asked-you"));
            return true;
        }
        announce.accept(joined.get());
        Reply.to(player, Messages.get("commands.sync.you-will-get-their-pushes"));
        owner.ifPresent(name -> tell(name,
                Messages.get("commands.sync.accepted-they-will-get-your", "player", player.getName())));
        return true;
    }

    private boolean deny(Player player) {
        Optional<String> owner = group.invitedBy(player.getName());
        if (group.deny(player.getName()) != SyncGroup.Result.OK) {
            Reply.to(player, Messages.get("commands.sync.nobody-has-asked-you"));
            return true;
        }
        Reply.to(player, Messages.get("commands.sync.declined"));
        owner.ifPresent(name -> tell(name, Messages.get("commands.sync.turned-it-down", "player", player.getName())));
        return true;
    }

    /**
     * Says something to a player by name, if they are still here.
     *
     * <p>Silent when they are not: everything this reports is about a session
     * that ends when somebody leaves, so there is nothing to save for later.
     */
    private void tell(String name, String line) {
        Player who = server.getPlayerExact(name);
        if (who != null) {
            Reply.to(who, line);
        }
    }

    private boolean remove(Player player, String[] args) {
        if (args.length < 3) {
            Reply.to(player, Messages.get("commands.sync.rp-sync-remove-player"));
            return true;
        }
        own(player);
        Optional<String> code = group.remove(player.getName(), args[2]);
        if (code.isEmpty()) {
            Reply.to(player, Messages.get("commands.sync.not-on-your-sync", "player", args[2]));
            return true;
        }
        // A removal that only stopped FUTURE pushes would leave them holding
        // what they already had, which is not what remove means.
        unpush.accept(args[2]);
        announce.accept(code.get());
        Reply.to(player, Messages.get("commands.sync.removed", "name", args[2]));
        // And they are told, because the pack coming off their client is
        // something they can SEE happen. Unexplained, it reads as the plugin
        // breaking rather than as somebody's decision.
        tell(args[2], Messages.get("commands.sync.took-you-off-their-sync", "player", player.getName()));
        return true;
    }

    private boolean leave(Player player) {
        Optional<String> code = group.leave(player.getName());
        if (code.isEmpty()) {
            Reply.to(player, Messages.get("commands.sync.you-are-not-on-anybodys"));
            return true;
        }
        unpush.accept(player.getName());
        announce.accept(code.get());
        Reply.to(player, Messages.get("commands.sync.left"));
        group.owner(code.get())
                .ifPresent(name -> tell(name, Messages.get("commands.sync.left-your-sync", "player", player.getName())));
        return true;
    }

    private boolean stop(Player player) {
        // Taken before the stop, because afterwards there is no ref left to
        // announce under - and the far end keeps the last roster it was sent
        // until told otherwise. A code's roster dies with its UNLINK below; a
        // uuid's has no such moment, so the empty roster has to be said.
        Optional<String> ref = group.codeOf(player.getName());
        List<String> were = group.stop(player.getName());
        if (were.isEmpty()) {
            Reply.to(player, Messages.get("commands.sync.you-are-not-synced"));
            return true;
        }
        boolean permanent = ref.isPresent() && SyncCodes.isUuid(ref.get());
        for (String name : were) {
            // A permalinked owner keeps their own pack: stopping ends the
            // sharing, not the link, which is not this server's to end.
            if (permanent && name.equalsIgnoreCase(player.getName())) {
                continue;
            }
            unpush.accept(name);
            // Everybody except the person who typed it: they get "Stopped."
            // below, and being told twice reads as a bug.
            if (!name.equalsIgnoreCase(player.getName())) {
                tell(name, Messages.get("commands.sync.stopped-sharing-their-pack-with",
                        "player", player.getName()));
            }
        }
        ref.ifPresent(announce);
        sync.forget(player.getName());
        Reply.to(player, permanent
                ? Messages.get("commands.sync.stopped-sharing")
                : Messages.get("commands.sync.stopped"));
        return true;
    }

    private boolean who(Player player) {
        Optional<String> code = group.receiving(player.getName());
        if (code.isEmpty()) {
            code = own(player);
        }
        if (code.isEmpty()) {
            Reply.to(player, Messages.get("commands.sync.you-are-not-synced-rp-sync"));
            return true;
        }
        Reply.to(player, describe(code.get()) + ": " + String.join(", ", group.recipients(code.get())));
        return true;
    }

    /** Whether {@code player} may try another code now, counting this one. */
    boolean mayTry(java.util.UUID player, long now) {
        long[] seen = tries.compute(player, (id, was) ->
                was == null || now - was[0] > CODE_WINDOW_MS ? new long[]{now, 1} : new long[]{was[0], was[1] + 1});
        return seen[1] <= CODE_TRIES;
    }

    /**
     * Anything that is not a verb is meant to be a code, because that is what
     * somebody types first and asking them to write "sync code 48213097" would
     * be a word that earns nothing.
     *
     * <p>But it has to LOOK like one: a typo landing here used to be claimed
     * and reported as synced, which is a lie about a thing that will never
     * arrive.
     */
    private boolean claim(Player player, String code) {
        if (!SyncCodes.isValid(code)) {
            Reply.to(player, Messages.get("commands.sync.not-a-pairing-code-codes", "code", code));
            Reply.to(player, Messages.get("commands.sync.rp-sync-code-or-add"));
            return true;
        }
        // A code somebody else here has claimed is theirs: claiming it again
        // used to move it to whoever typed it last, here, while the far end
        // (rightly) kept it with the first, so their next push came to you.
        String holder = sync.claimant(code);
        if (holder != null && !holder.equalsIgnoreCase(player.getName())) {
            Reply.to(player, Messages.get("commands.sync.that-code-is-already-in"));
            return true;
        }
        if (holder == null && !mayTry(player.getUniqueId(), System.currentTimeMillis())) {
            Reply.to(player, Messages.get("commands.sync.too-many-codes-tried-wait"));
            return true;
        }
        if (!sync.link(code, player.getName(), isBedrock.test(player.getUniqueId()))) {
            // The player cannot fix the address and should not be shown the
            // config; whoever can is reading the console.
            Reply.error(player, Messages.get("commands.sync.couldnt-reach-studio-just-now"));
            org.bukkit.plugin.java.JavaPlugin.getProvidingPlugin(SyncCommands.class).getLogger().warning(Messages.get("console.sync.could-not-sync-studios-sync",
                    "player", player.getName()));
            return true;
        }
        // Anybody already on this player's sync comes across to the new code
        // (see SyncGroup.claim). The code it replaced is taken down at the far
        // end, since nothing here routes a push on it any more; a uuid ref is
        // not unlinkable, so its roster is emptied instead.
        group.claim(code, player.getName()).ifPresent(old -> {
            if (SyncCodes.isUuid(old)) {
                announce.accept(old);
            } else {
                sync.unlink(old);
            }
        });
        announce.accept(code);
        // "Waiting", not "synced". Nothing here can tell whether a well-formed
        // code was ever issued — the far end silently ignores one it does not
        // know and sends nothing back — so the most that can honestly be said
        // is that we are listening.
        List<String> others = group.recipients(code).stream()
                .filter(name -> !name.equalsIgnoreCase(player.getName()))
                .toList();
        Reply.to(player, others.isEmpty()
                ? Messages.get("commands.sync.waiting-for-your-pack-on", "code", code)
                : Messages.get("commands.sync.waiting-for-your-pack-on-code",
                        "code", code, "others", String.join(", ", others)));
        return true;
    }
}
