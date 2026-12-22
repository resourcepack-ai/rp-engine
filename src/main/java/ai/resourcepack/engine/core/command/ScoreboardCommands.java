package ai.resourcepack.engine.core.command;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ScoreboardInfo;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.scoreboard.ScoreboardRuntime;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /rp scoreboard}: list the scoreboards, and show, hide or toggle one
 * for a player.
 *
 * <p>Each verb has its own node under {@code rpengine.scoreboard}.
 * {@code toggle} is every player's by default, since it only hides or brings
 * back their own; the rest are an operator's. Pointing one at somebody else
 * needs {@code rpengine.scoreboard.others} as well.
 */
public final class ScoreboardCommands implements Area {

    private static final List<String> VERBS = List.of("show", "hide", "auto", "toggle");

    private final ScoreboardRuntime scoreboards;

    public ScoreboardCommands(ScoreboardRuntime scoreboards) {
        this.scoreboards = scoreboards;
    }

    @Override
    public String title() {
        return Messages.get("help.titles.scoreboards");
    }

    @Override
    public List<Help> help() {
        return List.of(
                Help.of("scoreboard", Messages.get("help.scoreboards.list-the-scoreboards")),
                Help.of("scoreboard show", "<id> [player]", Messages.get("help.scoreboards.show-one")),
                Help.of("scoreboard hide", "[player]", Messages.get("help.scoreboards.hide-it")),
                Help.of("scoreboard auto", "[player]", Messages.get("help.scoreboards.back-to-the-usual-one")),
                Help.of("scoreboard toggle", Messages.get("help.scoreboards.hide-yours-or-bring-it")));
    }

    @Override
    public boolean run(CommandSender sender, String sub, String[] args) {
        if (args.length < 2) {
            return list(sender);
        }
        String verb = args[1].toLowerCase(Locale.ROOT);
        if (!VERBS.contains(verb)) {
            Reply.to(sender, Messages.get("commands.scoreboards.rp-scoreboard-show-id-hide"));
            return true;
        }
        if (!sender.hasPermission("rpengine.scoreboard." + verb)) {
            Reply.error(sender, Messages.get("commands.scoreboards.you-need-rpengine-scoreboard-for", "verb", verb));
            return true;
        }
        if (verb.equals("show")) {
            return show(sender, args);
        }
        Player target = Targets.of(sender, verb.equals("toggle") ? null : args.length > 2 ? args[2] : null);
        if (target == null) {
            Reply.to(sender, verb.equals("toggle")
                    ? Messages.get("commands.scoreboards.only-a-player-has-a")
                    : Messages.get("commands.scoreboards.name-a-player-rp-scoreboard", "verb", verb));
            return true;
        }
        if (!Targets.permitted(sender, "scoreboard", target)) {
            Targets.refuse(sender, "scoreboard", Messages.get("commands.scoreboards.change-the-scoreboard-of"));
            return true;
        }
        switch (verb) {
            case "hide":
                scoreboards.setHidden(target, true);
                Reply.to(sender, Messages.get("commands.scoreboards.hid-the-scoreboard-for-rp",
                        "player", target.getName()));
                break;
            case "auto":
                scoreboards.reset(target);
                scoreboards.setHidden(target, false);
                Reply.to(sender, Messages.get("commands.scoreboards.back-on-the-scoreboard-of",
                        "player", target.getName()));
                break;
            default:
                boolean hide = !scoreboards.hidden(target);
                scoreboards.setHidden(target, hide);
                Reply.to(sender, hide
                        ? Messages.get("commands.scoreboards.scoreboard-hidden-rp-scoreboard-toggle")
                        : Messages.get("commands.scoreboards.scoreboard-shown"));
                break;
        }
        return true;
    }

    private boolean list(CommandSender sender) {
        if (scoreboards.ids().isEmpty()) {
            Reply.to(sender, Messages.get("commands.scoreboards.no-scoreboards-loaded-a-pack"));
            return true;
        }
        Reply.heading(sender, Messages.get("commands.scoreboards.scoreboards"),
                Messages.get("commands.scoreboards.scoreboard-rp-scoreboard-show-id",
                "count", scoreboards.ids().size()));
        for (ContentId id : scoreboards.ids()) {
            ScoreboardInfo info = scoreboards.info(id).orElse(null);
            if (info == null) {
                continue;
            }
            Reply.row(sender, id.toString(), Messages.get("commands.scoreboards.line",
                    "count", info.lines().size(),
                    "background", (info.background() ? Messages.get("commands.scoreboards.own-background") : ""),
                    "by-command", (!info.automatic() ? Messages.get("commands.scoreboards.by-command-only") : info.worlds().isEmpty()
                    ? ""
                    : Messages.get("commands.scoreboards.in", "worlds", String.join(", ", info.worlds())))));
        }
        if (sender instanceof Player player) {
            if (scoreboards.hidden(player)) {
                Reply.to(sender, Messages.get("commands.scoreboards.yours-is-hidden-rp-scoreboard"));
            } else {
                scoreboards.showing(player).ifPresent(id -> Reply.to(sender, scoreboards.pinned(player)
                        ? Messages.get("commands.scoreboards.showing-you-set-by-command", "id", id)
                        : Messages.get("commands.scoreboards.showing-you", "id", id)));
            }
        }
        return true;
    }

    private boolean show(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Reply.to(sender, Messages.get("commands.scoreboards.rp-scoreboard-show-id-player"));
            return true;
        }
        Player target = Targets.of(sender, args.length > 3 ? args[3] : null);
        if (target == null) {
            Reply.to(sender, Messages.get("commands.scoreboards.name-a-player-rp-scoreboard-show"));
            return true;
        }
        if (!Targets.permitted(sender, "scoreboard", target)) {
            Targets.refuse(sender, "scoreboard", Messages.get("commands.scoreboards.change-the-scoreboard-of"));
            return true;
        }
        boolean shown = ContentId.parse(args[2]).map(id -> scoreboards.show(target, id)).orElse(Boolean.FALSE);
        Reply.to(sender, shown
                ? Messages.get("commands.scoreboards.showing-to-rp-scoreboard-auto",
                        "name", args[2], "player", target.getName())
                : Messages.get("commands.scoreboards.no-scoreboard-called", "name", args[2]));
        return true;
    }

    @Override
    public List<String> complete(CommandSender sender, String sub, String[] args) {
        if (args.length == 2) {
            return Completions.matching(args[1], VERBS);
        }
        String verb = args[1].toLowerCase(Locale.ROOT);
        boolean show = verb.equals("show");
        if (show && args.length == 3) {
            return Completions.matchingIds(args[2], scoreboards.ids());
        }
        if (args.length == (show ? 4 : 3) && VERBS.contains(verb) && !verb.equals("toggle")) {
            return Completions.matching(args[args.length - 1], Targets.names(sender, "scoreboard"));
        }
        return new ArrayList<>();
    }
}
