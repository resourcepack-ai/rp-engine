package ai.resourcepack.engine.core.command;

import ai.resourcepack.engine.api.BossBarInfo;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.bossbar.BossBarRuntime;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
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

    private static final List<String> VERBS = List.of("show", "announce", "hide", "auto", "toggle");

    private final BossBarRuntime bossBars;

    public BossBarCommands(BossBarRuntime bossBars) {
        this.bossBars = bossBars;
    }

    @Override
    public String title() {
        return Messages.get("help.titles.boss-bars");
    }

    @Override
    public List<Help> help() {
        return List.of(
                Help.of("bossbar", Messages.get("help.boss-bars.list-the-boss-bars")),
                Help.of("bossbar show", "<id> [player] [seconds]", Messages.get("help.boss-bars.show-one")),
                Help.of("bossbar announce", "<id> <seconds>", Messages.get("help.boss-bars.show-one-to-everybody")),
                Help.of("bossbar hide", "<id|all> [player]", Messages.get("help.boss-bars.hide-one-or-all-of")),
                Help.of("bossbar auto", "[player]", Messages.get("help.boss-bars.back-to-the-usual-ones")),
                Help.of("bossbar toggle", Messages.get("help.boss-bars.hide-yours-or-bring-them")));
    }

    @Override
    public boolean run(CommandSender sender, String sub, String[] args) {
        if (args.length < 2) {
            return list(sender);
        }
        String verb = args[1].toLowerCase(Locale.ROOT);
        if (!VERBS.contains(verb)) {
            Reply.to(sender, Messages.get("commands.boss-bars.rp-bossbar-show-id-hide"));
            return true;
        }
        if (!sender.hasPermission("rpengine.bossbar." + verb)) {
            Reply.error(sender, Messages.get("commands.boss-bars.you-need-rpengine-bossbar-for", "verb", verb));
            return true;
        }
        if (verb.equals("announce")) {
            return announce(sender, args);
        }
        boolean named = verb.equals("show") || verb.equals("hide");
        if (named && args.length < 3) {
            Reply.to(sender, verb.equals("show")
                    ? Messages.get("commands.boss-bars.rp-bossbar-show-id-player")
                    : Messages.get("commands.boss-bars.rp-bossbar-hide-id-all"));
            return true;
        }
        int seconds = 0;
        if (verb.equals("show") && args.length > 3) {
            // Seconds go last. A lone number is seconds for yourself, unless somebody of that name is on.
            String last = args[args.length - 1];
            if (args.length > 4 || last.matches("\\d+") && Bukkit.getPlayerExact(last) == null) {
                seconds = seconds(last);
                if (seconds < 1) {
                    Reply.to(sender, Messages.get("commands.boss-bars.not-a-number-of-seconds",
                            "value", last, "most", MAX_SECONDS));
                    return true;
                }
                args = Arrays.copyOf(args, args.length - 1);
            }
        }
        String name = named ? args[2] : "";
        int at = named ? 3 : 2;
        Player target = Targets.of(sender, verb.equals("toggle") ? null : args.length > at ? args[at] : null);
        if (target == null) {
            Reply.to(sender, verb.equals("toggle")
                    ? Messages.get("commands.boss-bars.only-a-player-has-boss")
                    : named
                    ? Messages.get("commands.boss-bars.name-a-player-rp-bossbar",
                            "verb", verb, "name", args[2])
                    : Messages.get("commands.boss-bars.name-a-player-rp-bossbar-player", "verb", verb));
            return true;
        }
        if (!Targets.permitted(sender, "bossbar", target)) {
            Targets.refuse(sender, "bossbar", Messages.get("commands.boss-bars.change-the-boss-bars-of"));
            return true;
        }
        switch (verb) {
            case "show":
                int ticks = seconds * 20;
                boolean shown = ContentId.parse(name).map(id -> ticks > 0
                        ? bossBars.show(target, id, ticks) : bossBars.show(target, id)).orElse(Boolean.FALSE);
                Reply.to(sender, shown && ticks > 0
                        ? Messages.get("commands.boss-bars.showing-to-for", "name", name,
                                "player", target.getName(), "count", seconds)
                        : shown ? Messages.get("commands.boss-bars.showing-to-rp-bossbar-auto",
                                "name", args[2], "player", target.getName())
                        : Messages.get("commands.boss-bars.no-boss-bar-called", "name", args[2]));
                break;
            case "hide":
                if (args[2].equalsIgnoreCase("all")) {
                    bossBars.setHidden(target, true);
                    Reply.to(sender, Messages.get("commands.boss-bars.hid-every-boss-bar-for",
                            "player", target.getName()));
                    break;
                }
                boolean hidden = ContentId.parse(name).map(id -> bossBars.hide(target, id)).orElse(Boolean.FALSE);
                Reply.to(sender, hidden
                        ? Messages.get("commands.boss-bars.hid-for-rp-bossbar-auto",
                                "name", args[2], "player", target.getName())
                        : Messages.get("commands.boss-bars.no-boss-bar-called", "name", args[2]));
                break;
            case "auto":
                bossBars.reset(target);
                bossBars.setHidden(target, false);
                Reply.to(sender, Messages.get("commands.boss-bars.back-on-the-boss-bars",
                        "player", target.getName()));
                break;
            default:
                boolean hide = !bossBars.hidden(target);
                bossBars.setHidden(target, hide);
                Reply.to(sender, hide
                        ? Messages.get("commands.boss-bars.boss-bars-hidden-rp-bossbar")
                        : Messages.get("commands.boss-bars.boss-bars-shown"));
                break;
        }
        return true;
    }

    /** {@code /rp bossbar announce <id> <seconds|stop>}: one for everybody, for a time. */
    private boolean announce(CommandSender sender, String[] args) {
        if (args.length < 4) {
            Reply.to(sender, Messages.get("commands.boss-bars.rp-bossbar-announce-id-seconds"));
            return true;
        }
        boolean stop = args[3].equalsIgnoreCase("stop");
        int seconds = stop ? 0 : seconds(args[3]);
        if (!stop && seconds < 1) {
            Reply.to(sender, Messages.get("commands.boss-bars.not-a-number-of-seconds",
                    "value", args[3], "most", MAX_SECONDS));
            return true;
        }
        boolean found = ContentId.parse(args[2]).map(id -> bossBars.announce(id, seconds * 20)).orElse(Boolean.FALSE);
        Reply.to(sender, !found ? Messages.get("commands.boss-bars.no-boss-bar-called", "name", args[2])
                : stop ? Messages.get("commands.boss-bars.stopped-announcing", "name", args[2])
                : Messages.get("commands.boss-bars.announcing-for", "name", args[2], "count", seconds));
        return true;
    }

    /** The most a time can be: a day. */
    private static final int MAX_SECONDS = 86400;

    /** A number of seconds, or 0 for what is not one. */
    private static int seconds(String written) {
        try {
            int seconds = Integer.parseInt(written);
            return seconds < 1 || seconds > MAX_SECONDS ? 0 : seconds;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private boolean list(CommandSender sender) {
        if (bossBars.ids().isEmpty()) {
            Reply.to(sender, Messages.get("commands.boss-bars.no-boss-bars-loaded-a"));
            return true;
        }
        Reply.heading(sender, Messages.get("commands.boss-bars.boss-bars"),
                Messages.get("commands.boss-bars.boss-bar-rp-bossbar-show",
                "count", bossBars.ids().size()));
        for (ContentId id : bossBars.ids()) {
            BossBarInfo info = bossBars.info(id).orElse(null);
            if (info == null) {
                continue;
            }
            Reply.row(sender, id.toString(), (info.bar() ? info.color().toLowerCase(Locale.ROOT) : Messages.get("commands.boss-bars.text-only"))
                    + (!info.automatic() ? Messages.get("commands.boss-bars.by-command-only")
                    : info.worlds().isEmpty() ? "" : Messages.get("commands.boss-bars.in-worlds", "worlds", String.join(", ", info.worlds()))));
        }
        if (sender instanceof Player player) {
            if (bossBars.hidden(player)) {
                Reply.to(sender, Messages.get("commands.boss-bars.yours-are-hidden-rp-bossbar"));
            } else if (!bossBars.showing(player).isEmpty()) {
                Reply.to(sender, bossBars.changed(player)
                        ? Messages.get("commands.boss-bars.showing-you-changed-by-command",
                                "ids", bossBars.showing(player).stream().map(ContentId::toString)
                                .collect(Collectors.joining(", ")))
                        : Messages.get("commands.boss-bars.showing-you",
                                "ids", bossBars.showing(player).stream().map(ContentId::toString)
                                .collect(Collectors.joining(", "))));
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
        boolean named = verb.equals("show") || verb.equals("hide") || verb.equals("announce");
        if (named && args.length == 3) {
            List<String> ids = new ArrayList<>(Completions.matchingIds(args[2], bossBars.ids()));
            if (verb.equals("hide")) {
                ids.addAll(Completions.matching(args[2], "all"));
            }
            return ids;
        }
        if (args.length == 4 && verb.equals("announce")) {
            return Completions.matching(args[3], List.of("30", "60", "300", "stop"));
        }
        if (args.length == (named ? 4 : 3) && VERBS.contains(verb) && !verb.equals("toggle")) {
            return Completions.matching(args[args.length - 1], Targets.names(sender, "bossbar"));
        }
        return new ArrayList<>();
    }
}
