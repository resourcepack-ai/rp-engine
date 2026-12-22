package ai.resourcepack.engine.core.command;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.MusicInfo;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.music.MusicRuntime;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /rp music}: list the music, and start, stop or skip it for a player.
 *
 * <p>Each verb has its own node under {@code rpengine.music}, so a server can
 * let players stop or skip their own music without letting them start any.
 * Pointing one at somebody else needs {@code rpengine.music.others} as well.
 */
public final class MusicCommands implements Area {

    private static final List<String> VERBS = List.of("play", "stop", "skip");

    private final MusicRuntime music;

    public MusicCommands(MusicRuntime music) {
        this.music = music;
    }

    @Override
    public String title() {
        return Messages.get("help.titles.music");
    }

    @Override
    public List<Help> help() {
        return List.of(
                Help.of("music", Messages.get("help.music.list-the-music")),
                Help.of("music play", "<id> [player]", Messages.get("help.music.start-some")),
                Help.of("music stop", "[player]", Messages.get("help.music.stop-it")),
                Help.of("music skip", "[player]", Messages.get("help.music.next-track")));
    }

    @Override
    public boolean run(CommandSender sender, String sub, String[] args) {
        if (args.length < 2) {
            return list(sender);
        }
        String verb = args[1].toLowerCase(Locale.ROOT);
        if (!VERBS.contains(verb)) {
            Reply.to(sender, Messages.get("commands.music.rp-music-play-id-stop"));
            return true;
        }
        if (!sender.hasPermission("rpengine.music." + verb)) {
            Reply.error(sender, Messages.get("commands.music.you-need-rpengine-music-for", "verb", verb));
            return true;
        }
        if (verb.equals("play")) {
            return play(sender, args);
        }
        Player target = Targets.of(sender, args.length > 2 ? args[2] : null);
        if (target == null) {
            Reply.to(sender, Messages.get("commands.music.name-a-player-rp-music", "verb", verb));
            return true;
        }
        if (!Targets.permitted(sender, "music", target)) {
            Targets.refuse(sender, "music", Messages.get("commands.music.music-for", "verb", verb));
            return true;
        }
        if (verb.equals("stop")) {
            music.stop(target);
            Reply.to(sender, Messages.get("commands.music.stopped-the-music-for", "player", target.getName()));
            return true;
        }
        Reply.to(sender, music.skip(target)
                ? Messages.get("commands.music.skipped-to-the-next-track", "player", target.getName())
                : Messages.get("commands.music.nothing-is-playing-for", "player", target.getName()));
        return true;
    }

    private boolean list(CommandSender sender) {
        if (music.ids().isEmpty()) {
            Reply.to(sender, Messages.get("commands.music.no-music-loaded-a-pack"));
            return true;
        }
        Reply.heading(sender, Messages.get("commands.music.music"),
                Messages.get("commands.music.piece-rp-music-play-id", "count", music.ids().size()));
        for (ContentId id : music.ids()) {
            MusicInfo info = music.info(id).orElse(null);
            if (info == null) {
                continue;
            }
            Reply.row(sender, id.toString(), Messages.get("commands.music.track",
                    "count", info.tracks().size(),
                    "shuffled", (info.shuffle() ? Messages.get("commands.music.shuffled") : ""),
                    "by-command", (info.placed() ? "" : Messages.get("commands.music.by-command-only"))));
        }
        if (sender instanceof Player player) {
            music.playing(player).ifPresent(id -> Reply.to(sender, Messages.get("commands.music.playing-for-you",
                    "id", id, "track", music.track(player).map(track -> " (" + track + ")").orElse(""))));
        }
        return true;
    }

    private boolean play(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Reply.to(sender, Messages.get("commands.music.rp-music-play-id-player"));
            return true;
        }
        Player target = Targets.of(sender, args.length > 3 ? args[3] : null);
        if (target == null) {
            Reply.to(sender, Messages.get("commands.music.name-a-player-rp-music-play"));
            return true;
        }
        if (!Targets.permitted(sender, "music", target)) {
            Targets.refuse(sender, "music", Messages.get("commands.music.start-music-for"));
            return true;
        }
        boolean played = ContentId.parse(args[2]).map(id -> music.play(target, id)).orElse(Boolean.FALSE);
        Reply.to(sender, played
                ? Messages.get("commands.music.playing-for-rp-music-stop",
                        "name", args[2], "player", target.getName())
                : Messages.get("commands.music.no-music-called", "name", args[2]));
        return true;
    }

    @Override
    public List<String> complete(CommandSender sender, String sub, String[] args) {
        if (args.length == 2) {
            return Completions.matching(args[1], VERBS);
        }
        boolean play = args[1].equalsIgnoreCase("play");
        if (play && args.length == 3) {
            return Completions.matchingIds(args[2], music.ids());
        }
        if (args.length == (play ? 4 : 3) && VERBS.contains(args[1].toLowerCase(Locale.ROOT))) {
            return Completions.matching(args[args.length - 1], Targets.names(sender, "music"));
        }
        return new ArrayList<>();
    }
}
