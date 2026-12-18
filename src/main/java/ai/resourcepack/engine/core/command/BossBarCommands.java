package ai.resourcepack.engine.core.command;

import ai.resourcepack.engine.api.BossBarInfo;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.core.bossbar.BossBarRuntime;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * {@code /rp bossbar}: list the boss bars, and show, hide or toggle them for
 * a player.
 *
 * <p>Each verb has its own node under {@code rpengine.bossbar}.
 * {@code toggle} is every player's by default, since it only hides or brings
 * back their own; the rest are an operator's. Pointing one at somebody else
 * needs {@code rpengine.bossbar.others} as well.
 */
public final class BossBarCommands implements Area {

    private static final List<String> VERBS = List.of("show", "hide", "auto", "toggle");

    private final BossBarRuntime bossBars;

    public BossBarCommands(BossBarRuntime bossBars) {
        this.bossBars = bossBars;
    }

    @Override
    public String title() {
        return "Boss bars";
    }

    @Override
    public List<Help> help() {
        return List.of(
                Help.of("bossbar", "list the boss bars"),
                Help.of("bossbar show", "<id> [player]", "show one"),
                Help.of("bossbar hide", "<id|all> [player]", "hide one, or all of them"),
                Help.of("bossbar auto", "[player]", "back to the usual ones"),
                Help.of("bossbar toggle", "hide yours, or bring them back"));
    }

    @Override
    public boolean run(CommandSender sender, String sub, String[] args) {
        if (args.length < 2) {
            return list(sender);
        }
        String verb = args[1].toLowerCase(Locale.ROOT);
        if (!VERBS.contains(verb)) {
            Reply.to(sender, "/rp bossbar [show <id>|hide <id|all>|auto|toggle] [player]");
            return true;
        }
        if (!sender.hasPermission("rpengine.bossbar." + verb)) {
            Reply.error(sender, "You need rpengine.bossbar." + verb + " for that.");
            return true;
        }
        boolean named = verb.equals("show") || verb.equals("hide");
        if (named && args.length < 3) {
            Reply.to(sender, verb.equals("show") ? "/rp bossbar show <id> [player]" : "/rp bossbar hide <id|all> [player]");
            return true;
        }
        int at = named ? 3 : 2;
        Player target = Targets.of(sender, verb.equals("toggle") ? null : args.length > at ? args[at] : null);
        if (target == null) {
            Reply.to(sender, verb.equals("toggle")
                    ? "Only a player has boss bars to toggle."
                    : "Name a player: /rp bossbar " + verb + (named ? " " + args[2] : "") + " <player>");
            return true;
        }
        if (!Targets.permitted(sender, "bossbar", target)) {
            Targets.refuse(sender, "bossbar", "change the boss bars of");
            return true;
        }
        switch (verb) {
            case "show":
                boolean shown = ContentId.parse(args[2]).map(id -> bossBars.show(target, id)).orElse(Boolean.FALSE);
                Reply.to(sender, shown
                        ? "Showing " + args[2] + " to " + target.getName() + ". /rp bossbar auto ends it."
                        : "No boss bar called " + args[2] + ".");
                break;
            case "hide":
                if (args[2].equalsIgnoreCase("all")) {
                    bossBars.setHidden(target, true);
                    Reply.to(sender, "Hid every boss bar for " + target.getName() + ". /rp bossbar toggle brings them back.");
                    break;
                }
                boolean hidden = ContentId.parse(args[2]).map(id -> bossBars.hide(target, id)).orElse(Boolean.FALSE);
                Reply.to(sender, hidden
                        ? "Hid " + args[2] + " for " + target.getName() + ". /rp bossbar auto ends it."
                        : "No boss bar called " + args[2] + ".");
                break;
            case "auto":
                bossBars.reset(target);
                bossBars.setHidden(target, false);
                Reply.to(sender, target.getName() + " is back on the boss bars of where they are.");
                break;
            default:
                boolean hide = !bossBars.hidden(target);
                bossBars.setHidden(target, hide);
                Reply.to(sender, hide ? "Boss bars hidden. /rp bossbar toggle brings them back." : "Boss bars shown.");
                break;
        }
        return true;
    }

    private boolean list(CommandSender sender) {
        if (bossBars.ids().isEmpty()) {
            Reply.to(sender, "No boss bars loaded. A pack declares them in bossbars/.");
            return true;
        }
        Reply.heading(sender, "Boss bars", Reply.plural(bossBars.ids().size(), "boss bar")
                + ", /rp bossbar show <id> to see one");
        for (ContentId id : bossBars.ids()) {
            BossBarInfo info = bossBars.info(id).orElse(null);
            if (info == null) {
                continue;
            }
            Reply.row(sender, id.toString(), (info.bar() ? info.color().toLowerCase(Locale.ROOT) : "text only")
                    + (!info.automatic() ? " · by command only"
                    : info.worlds().isEmpty() ? "" : " · in " + String.join(", ", info.worlds())));
        }
        if (sender instanceof Player player) {
            if (bossBars.hidden(player)) {
                Reply.to(sender, "Yours are hidden. /rp bossbar toggle brings them back.");
            } else if (!bossBars.showing(player).isEmpty()) {
                Reply.to(sender, "Showing you: " + bossBars.showing(player).stream().map(ContentId::toString)
                        .collect(Collectors.joining(", "))
                        + (bossBars.changed(player) ? " (changed by command; /rp bossbar auto ends that)" : ""));
            }
        }
        return true;
    }

    @Override
    public List<String> complete(CommandSender sender, String sub, String[] args) {
        if (args.length == 2) {
            return Completions.matching(args[1], VERBS);
        }
        String verb = args[1].toLowerCase(Locale.ROOT);
        boolean named = verb.equals("show") || verb.equals("hide");
        if (named && args.length == 3) {
            List<String> ids = new ArrayList<>(Completions.matchingIds(args[2], bossBars.ids()));
            if (verb.equals("hide")) {
                ids.addAll(Completions.matching(args[2], "all"));
            }
            return ids;
        }
        if (args.length == (named ? 4 : 3) && VERBS.contains(verb) && !verb.equals("toggle")) {
            return Completions.matching(args[args.length - 1], Targets.names(sender, "bossbar"));
        }
        return new ArrayList<>();
    }
}
