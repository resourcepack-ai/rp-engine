package ai.resourcepack.engine.core.command;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.TransitionInfo;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.transition.TransitionRuntime;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Transitions: {@code transitions}, and
 * {@code transition <name> [player|selector] [holdTicks]}.
 *
 * <p>Plays the whole transition, in, hold, out, which is what Studio's "Play in
 * game" relays (as the console, naming {@code @p}). A plugin that wants to do
 * something while the screen is covered uses the API instead.
 */
public final class TransitionCommands implements Area {

    /** The longest hold a command may ask for: a minute. */
    private static final int MAX_HOLD = 1200;

    private final TransitionRuntime runtime;

    public TransitionCommands(TransitionRuntime runtime) {
        this.runtime = runtime;
    }

    @Override
    public String title() {
        return Messages.get("help.titles.transitions");
    }

    @Override
    public List<Help> help() {
        return List.of(
                Help.of("transitions", Messages.get("help.transitions.each-transition-this-server-can")),
                Help.of("transition", "<name> [player] [holdTicks]",
                        Messages.get("help.transitions.cover-a-players-screen-hold")));
    }

    @Override
    public boolean run(CommandSender sender, String sub, String[] args) {
        if ("transitions".equals(sub)) {
            return list(sender);
        }
        return play(sender, args);
    }

    private boolean list(CommandSender sender) {
        List<ContentId> ids = runtime.ids();
        if (ids.isEmpty()) {
            Reply.to(sender, Messages.get("commands.transitions.no-transitions-make-one-in"));
            return true;
        }
        Reply.heading(sender, Messages.get("commands.transitions.transitions"),
                Messages.get("commands.transitions.transition-play-one-with-rp", "count", ids.size()));
        for (ContentId id : ids) {
            runtime.info(id).ifPresent(info -> Reply.row(sender, id.toString(),
                    Messages.get("commands.transitions.in-hold-out",
                    "info", info.name(), "in", seconds(info.inTicks()), "hold", seconds(info.holdTicks()),
                    "out", seconds(info.outTicks()))));
        }
        return true;
    }

    private boolean play(CommandSender sender, String[] args) {
        if (args.length < 2) {
            Reply.to(sender, Messages.get("commands.transitions.rp-transition-name-player-holdticks"));
            return true;
        }
        Optional<TransitionInfo> found = runtime.find(args[1]);
        if (found.isEmpty()) {
            Reply.to(sender, Messages.get("commands.transitions.no-transition-called-rp-transitions",
                    "name", args[1]));
            return true;
        }
        TransitionInfo info = found.get();

        String who = null;
        String holdWord = null;
        if (args.length >= 4) {
            who = args[2];
            holdWord = args[3];
        } else if (args.length == 3) {
            // One word: a hold when it is a number nobody online is called.
            if (isWhole(args[2]) && Bukkit.getPlayerExact(args[2]) == null) {
                holdWord = args[2];
            } else {
                who = args[2];
            }
        }
        int hold = info.holdTicks();
        if (holdWord != null) {
            if (!isWhole(holdWord)) {
                Reply.to(sender, Messages.get("commands.transitions.hold-is-a-whole-number"));
                return true;
            }
            hold = Math.min(MAX_HOLD, Integer.parseInt(holdWord));
        }

        List<Player> targets = targets(sender, who);
        if (targets.isEmpty()) {
            Reply.to(sender, who != null
                    ? Messages.get("commands.transitions.no-player-matches", "who", who)
                    : Messages.get("commands.transitions.rp-transition-name-player-from"));
            return true;
        }
        int played = 0;
        List<String> without = new ArrayList<>();
        for (Player target : targets) {
            if (!Targets.permitted(sender, "transition", target)) {
                Targets.refuse(sender, "transition", Messages.get("commands.transitions.play-a-transition-on"));
                return true;
            }
            if (runtime.play(target, info.id(), hold, null).isPresent()) {
                played++;
            } else {
                without.add(target.getName());
            }
        }
        if (!without.isEmpty()) {
            Reply.to(sender, Messages.get("commands.transitions.pack-does-not-have-it",
                    "without", String.join(", ", without), "count", without.size(), "id", info.id()));
        }
        // Said only when it is not the sender's own screen, which shows it.
        if (played > 0 && !(targets.size() == 1 && targets.get(0) == sender)) {
            Reply.to(sender, Messages.get("commands.transitions.playing-on-player",
                    "id", info.id(), "count", played));
        }
        return true;
    }

    /** A name, a selector ({@code @a}, {@code @p}), or the sender. */
    private static List<Player> targets(CommandSender sender, String token) {
        if (token == null || !token.startsWith("@")) {
            Player one = Targets.of(sender, token);
            return one == null ? List.of() : List.of(one);
        }
        Set<Player> out = new LinkedHashSet<>();
        try {
            for (Entity found : Bukkit.selectEntities(sender, token)) {
                if (found instanceof Player player) {
                    out.add(player);
                }
            }
        } catch (IllegalArgumentException ignored) {
            // Not a selector this server reads; fall back to whoever ran it.
        }
        if (out.isEmpty() && sender instanceof Player self) {
            out.add(self);
        }
        return new ArrayList<>(out);
    }

    private static boolean isWhole(String word) {
        return word != null && !word.isEmpty() && word.length() <= 6 && word.chars().allMatch(Character::isDigit);
    }

    private static String seconds(int ticks) {
        double s = ticks / 20.0;
        return (s == Math.floor(s) ? String.valueOf((int) s) : String.format(Locale.ROOT, "%.1f", s)) + "s";
    }

    @Override
    public List<String> complete(CommandSender sender, String sub, String[] args) {
        if (!"transition".equals(sub)) {
            return List.of();
        }
        if (args.length == 2) {
            List<String> names = new ArrayList<>();
            for (ContentId id : runtime.ids()) {
                names.add(id.toString());
            }
            return startingWith(names, args[1]);
        }
        if (args.length == 3) {
            List<String> out = new ArrayList<>(Targets.names(sender, "transition"));
            if (Targets.mayTargetOthers(sender, "transition")) {
                out.addAll(List.of("@a", "@p"));
            }
            return startingWith(out, args[2]);
        }
        if (args.length == 4) {
            return runtime.find(args[1]).map(info -> List.of(String.valueOf(info.holdTicks()))).orElse(List.of());
        }
        return List.of();
    }

    private static List<String> startingWith(List<String> options, String typed) {
        String prefix = typed.toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
}
