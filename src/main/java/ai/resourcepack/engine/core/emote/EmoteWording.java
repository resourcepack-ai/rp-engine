package ai.resourcepack.engine.core.emote;

import ai.resourcepack.engine.api.EmoteMessages;
import ai.resourcepack.engine.api.EmoteResult;

import ai.resourcepack.engine.core.Chat;
import ai.resourcepack.engine.core.Messages;

import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.chat.hover.content.Text;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * Everything an emote says, in this plugin's voice.
 *
 * <p>The library answers with a typed {@link EmoteResult} and no sentence,
 * deliberately: it runs on servers that are not ours, and a library that
 * returned the wording would be choosing the palette and the language for
 * every one of them. So this is the one place in this jar that knows what a
 * refusal means, which also makes it the one file to open if these ever want
 * translating.
 *
 * <p>It is both halves of that: {@link #of} for a refusal somebody is waiting
 * on, and the {@link EmoteMessages} methods for the three things an emote has
 * to say to somebody who did not run the command.
 */
public final class EmoteWording implements EmoteMessages {

    /**
     * The node that lets a player pull others into an emote, named here
     * because the sentence that gets them unstuck is the one that says which
     * node to ask an admin for. Declared in plugin.yml and handed to the
     * library at startup; see PresencePlugin.
     */
    public static final String MULTI_PERMISSION = "rpengine.emote.cast";

    /**
     * The node that skips the asking.
     *
     * <p>Consent exists because an emote with a cast moves the people it names
     * — but a staff member setting up a shot, or an owner testing a duet on
     * their own alt, is not a stranger grabbing somebody, and making them wait
     * for a click they are about to make themselves is friction with no
     * safety in it. Default op, like every other node here, so a server hands
     * it out on purpose.
     *
     * <p>NOT a child of {@link #MULTI_PERMISSION}: holding one is being
     * allowed to ask, holding this is not having to, and a grant of the first
     * must never quietly confer the second.
     */
    public static final String FORCE_PERMISSION = "rpengine.emote.force";

    /**
     * A refusal, in words, for the player who asked.
     *
     * <p>Every reason gets its own sentence because every reason has its own
     * fix - re-sync, pick another name, get out of combat, ask an admin - and
     * "that didn't work" would leave them guessing at which.
     */
    public static String of(EmoteResult result) {
        String subject = result.subject() == null ? "" : result.subject();
        String named = subject;
        switch (result.reason()) {
            case STARTED:
                return result.borrowedSkin()
                        ? Messages.get("players.emotes.playing-in-default-skin",
                                "emote", result.emote())
                        : Messages.get("players.emotes.playing", "emote", result.emote());
            case LEAD_OFFLINE:
                return Messages.get("players.emotes.have-to-be-online");
            case ALREADY_EMOTING:
                return Messages.get("players.emotes.already-playing");
            case NO_EMOTES:
                return Messages.get("players.emotes.none-synced-yet");
            case UNKNOWN_EMOTE:
                return Messages.get("players.emotes.unknown-emote-try",
                        "name", named, "options", String.join(", ", result.options()));
            case COOLDOWN:
                return Messages.get("players.emotes.slow-down");
            case NO_RIG_FOR_PLAYER:
                // Three faults wear one symptom, and this is the one that is
                // ours rather than theirs: the pack ships a fallback Steve on
                // every push that has emotes, so having none is a bug here.
                return Messages.get("players.emotes.pack-has-no-rig-for-you");
            case NO_RIGS_IN_PACK:
                return Messages.get("players.emotes.pack-synced-without-rigs");
            case INCOMPLETE_EMOTE_DATA:
                return Messages.get("players.emotes.pack-incomplete");
            // IN_COMBAT and CAST_IN_COMBAT have no branch here on purpose: the
            // library stopped returning them in 2.1.0 when the combat gate was
            // removed, and a sentence for a refusal that cannot happen is a
            // sentence nobody will ever check again. The constants outlive
            // them, because that enum only grows.
            case IN_SPECTATOR:
                return Messages.get("players.emotes.not-in-spectator");
            case RIDING:
                return Messages.get("players.emotes.not-while-youre-riding");
            case GLIDING:
                return Messages.get("players.emotes.not-while-youre-gliding");
            case FLYING:
                return Messages.get("players.emotes.not-while-youre-flying");
            case IN_WATER:
                return Messages.get("players.emotes.not-while-youre-in-water");
            case IN_BLOCK:
                return Messages.get("players.emotes.not-while-youre-in-there");
            case NOT_ON_GROUND:
                return Messages.get("players.emotes.have-to-be-on-the-ground");
            case SOLO_EMOTE:
                return Messages.get("players.emotes.solo-emote", "name", named);
            case CAST_NOT_PERMITTED:
                // Named rather than "you don't have permission": the node is
                // op-default and the person to ask is the server owner, so the
                // sentence that gets them unstuck is the one that says which.
                return Messages.get("players.emotes.cannot-start-group-emote",
                        "permission", MULTI_PERMISSION);
            case CAST_WRONG_SIZE:
                return Messages.get("players.emotes.takes-other-players",
                        "name", named, "count", result.options().size(), "subject", subject,
                        "players", String.join("> <", result.options()));
            case CAST_NOT_ONLINE:
                return Messages.get("players.emotes.nobody-online-called", "name", named);
            case CAST_IS_LEAD:
                return Messages.get("players.emotes.you-are-the-lead");
            case CAST_DUPLICATED:
                return Messages.get("players.emotes.only-once-each", "name", named);
            case CAST_BUSY:
                return Messages.get("players.emotes.player-already-in-an-emote", "name", named);
            case CAST_NO_RIG:
                return Messages.get("players.emotes.player-has-no-rig", "name", named);
            case CAST_IN_SPECTATOR:
                return Messages.get("players.emotes.player-in-spectator", "name", named);
            case CAST_NOT_ON_GROUND:
                return Messages.get("players.emotes.player-not-on-the-ground", "name", named);
            case NO_ROOM:
                return Messages.get("players.emotes.no-room-for-player", "name", named);
            case CANCELLED:
                // Something on this server refused it and did not say why,
                // which is its right - it may well have said something itself.
                return Messages.get("players.emotes.refused-here");
            default:
                return Messages.get("players.emotes.did-not-work");
        }
    }

    @Override
    public void pulledIn(Player member, Player lead, String emote) {
        Chat.send(member, Messages.get("players.emotes.pulled-in",
                "player", lead.getName(), "emote", emote));
    }

    @Override
    public void stopped(Player player, boolean alone) {
        Chat.send(player, alone
                ? Messages.get("players.emotes.emote-stopped")
                : Messages.get("players.emotes.emote-stopped-and-back"));
    }

    @Override
    public void restoredAfterInterruption(Player player) {
        Chat.send(player, Messages.get("players.emotes.interrupted"));
    }

    // ---- Invitations -------------------------------------------------------
    //
    // An emote with a cast teleports the people it names and holds them for its
    // length, so they are asked first. These are the words either side of that
    // question; EmoteInvites owns when they are said. The reply arrives as
    // /emotereply, which is a command of its own rather than a word on /emote:
    // Bukkit refuses a command on its `permission:` before onCommand runs, and
    // resourcepackai.emote is default-op, so a guest who can be NAMED in an
    // emote could otherwise be shown two buttons neither of which does anything.

    /**
     * The question itself, with the two buttons that answer it.
     *
     * <p>A component rather than a line of text because the answer has to be
     * clickable: the alternative is telling somebody to type a token they can
     * see but not copy, which on Bedrock is not possible at all.
     */
    public static TextComponent invitation(String leadName, String emote, String token, int seconds) {
        TextComponent line = new TextComponent(Messages.get("players.emotes.invitation",
                "player", leadName, "emote", emote));

        TextComponent accept = new TextComponent(Messages.get("players.emotes.invitation-accept"));
        accept.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/emotereply accept " + token));
        accept.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
            new Text(Messages.get("players.emotes.invitation-accept-hover", "emote", emote))));
        line.addExtra(" ");
        line.addExtra(accept);

        line.addExtra(" ");

        TextComponent deny = new TextComponent(Messages.get("players.emotes.invitation-deny"));
        deny.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/emotereply deny " + token));
        deny.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
            new Text(Messages.get("players.emotes.invitation-deny-hover"))));
        line.addExtra(deny);

        line.addExtra(new TextComponent(" " + Messages.get("players.emotes.invitation-time-left", "seconds", seconds)));
        return line;
    }

    /** Told to the lead once the invitations are out. */
    public static String inviteSent(List<String> names, int seconds) {
        return Messages.get("players.emotes.invitation-sent",
                "names", String.join(", ", names), "seconds", seconds);
    }

    /** Told to the lead as each answer comes in, while others are still to reply. */
    public static String inviteAccepted(String name, int waitingOn) {
        return waitingOn <= 0
                ? Messages.get("players.emotes.invitation-accepted", "name", name)
                : Messages.get("players.emotes.invitation-accepted-waiting",
                        "name", name, "waiting-on", waitingOn);
    }

    /** Told to the lead when somebody turns it down. The emote is off. */
    public static String inviteDenied(String name) {
        return Messages.get("players.emotes.invitation-denied", "name", name);
    }

    /** Told to the lead when nobody answered in time. */
    public static String inviteExpired(List<String> names) {
        return Messages.get("players.emotes.invitation-expired", "names", String.join(", ", names));
    }

    /**
     * Told to everyone still holding the question when it stops mattering -
     * somebody said no, the lead left, or it ran out. Silence here would leave
     * two buttons in their chat that do nothing.
     */
    public static String inviteOff(String leadName, String emote) {
        return Messages.get("players.emotes.invitation-called-off", "player", leadName, "emote", emote);
    }

    /** Told to whoever just accepted, before the emote starts. */
    public static String replyAccepted(String emote) {
        return Messages.get("players.emotes.you-accepted", "emote", emote);
    }

    /** Told to whoever just declined. */
    public static String replyDenied(String emote) {
        return Messages.get("players.emotes.you-turned-down", "emote", emote);
    }

    /** The invitation was answered, withdrawn or timed out before the click landed. */
    public static String inviteGone() {
        return Messages.get("players.emotes.invitation-gone");
    }

    /** The lead already has one out; two at once would double-book the cast. */
    public static String inviteAlreadyOut() {
        return Messages.get("players.emotes.invitation-already-out");
    }

    /** Somebody named is already holding a question from somebody else. */
    public static String castAlreadyInvited(String name) {
        return Messages.get("players.emotes.player-already-invited", "name", name);
    }
}
