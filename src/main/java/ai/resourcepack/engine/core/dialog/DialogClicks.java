package ai.resourcepack.engine.core.dialog;

import ai.resourcepack.dialogruntime.DialogStamps;
import ai.resourcepack.engine.api.DialogInfo;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.util.function.Supplier;

/**
 * Keeps up with a player whose client turned a dialog's page by itself, and
 * gives a click on a dialog's picture its sound. Internal.
 *
 * <p>A page link that is a {@code show_dialog} opens the next page out of the
 * client's own registry, and the server hears nothing about it — so the engine
 * would go on believing the player was on the page it sent, and a plugin's
 * {@code reopen} after a click on the new one would put the old one back. A
 * click that runs a command is the first thing the server hears from the new
 * page, and {@link DialogsImpl#noteCommand} works out from it which page that
 * was.
 *
 * <p>It also answers a click on a dialog the server has to take away
 * ({@link DialogsImpl#answerClick}): a seamless one, still on the screen, or
 * one the client is waiting on. Watched at LOWEST, before the command runs and
 * before any other plugin has acted on it, so a close that has to come first
 * does — and whether something cancels the command later changes nothing: the
 * player clicked, and the click is answered either way.
 */
public final class DialogClicks implements Listener {

    private final DialogsImpl dialogs;
    /** The server's click: {@code dialogs.click-sound} in config.yml, read on every click so a reload takes. */
    private final Supplier<DialogInfo.ClickSound> serverClick;

    public DialogClicks(DialogsImpl dialogs) {
        this(dialogs, () -> DialogInfo.ClickSound.GAME);
    }

    public DialogClicks(DialogsImpl dialogs, Supplier<DialogInfo.ClickSound> serverClick) {
        this.dialogs = dialogs;
        this.serverClick = serverClick;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        // Which drawing it came from, taken off before anything reads the
        // command. A click made in a dialog that another was opened over while
        // it was on its way is not a click on the new one.
        DialogStamps.Click stamped = DialogStamps.read(event.getMessage());
        if (stamped.stamped()) {
            event.setMessage(stamped.command());
            if (dialogs.fromAnotherOpening(event.getPlayer(), stamped)) {
                event.setCancelled(true);
                return;
            }
        }
        // Then: a click on the player's own copy of a quick action, which the
        // key opened without telling us, makes that the dialog they were shown.
        dialogs.adoptQuick(event.getPlayer(), event.getMessage());
        dialogs.noteCommand(event.getPlayer(), event.getMessage());
        dialogs.noteClick(event.getPlayer(), stamped);
        // A server's own rules about a click: the API's event, once the
        // engine knows which page the click was on. A refused click runs
        // nothing, here or in any other plugin.
        java.util.Optional<DialogsImpl.Shown> clicked = dialogs.clicked(event.getPlayer(), event.getMessage());
        if (clicked.isPresent()) {
            String command = event.getMessage().startsWith("/") ? event.getMessage().substring(1) : event.getMessage();
            ai.resourcepack.engine.api.event.DialogClickEvent click = new ai.resourcepack.engine.api.event.DialogClickEvent(
                    event.getPlayer(), clicked.get().id(), clicked.get().values(), command,
                    dialogs.opening(event.getPlayer()).orElse(null), dialogs.clickedOutdated(event.getPlayer(), event.getMessage()));
            org.bukkit.Bukkit.getPluginManager().callEvent(click);
            if (click.isCancelled()) {
                event.setCancelled(true);
                dialogs.refuseClick(event.getPlayer());
                return;
            }
        }
        // The game's own click, which a click on a dialog's picture does not
        // make by itself: its buttons click, a run of its body's text does not.
        // The dialog may have asked for another sound, or for none.
        dialogs.pictureClickSound(event.getPlayer(), event.getMessage(), serverClick.get())
                .filter(sound -> !sound.silent())
                .ifPresent(sound -> play(event.getPlayer(), sound));
        // Last: an answer may close the dialog, after which nothing above
        // would find it.
        dialogs.answerClick(event.getPlayer(), event.getMessage());
        // The very last, since everything above knows the click as it was
        // written: a drawn dialog says /rp, and that may be another plugin's.
        if (clicked.isPresent()) {
            event.setMessage(ours(event.getMessage(), DialogClicks::isOurs));
        }
    }

    /**
     * A click's command under the name that is always this plugin's. Drawn
     * dialogs turn their pages and set their values with {@code /rp}, an alias
     * another plugin (a roleplay one, say) may have on this server, and the
     * click then went to that plugin and did nothing.
     */
    static String ours(String message, java.util.function.Predicate<String> isOurs) {
        java.util.regex.Matcher written = ALIAS.matcher(message);
        return written.find() && !isOurs.test(written.group(1).toLowerCase(java.util.Locale.ROOT))
                ? "/rpengine:rpengine" + message.substring(written.end()) : message;
    }

    private static final java.util.regex.Pattern ALIAS =
            java.util.regex.Pattern.compile("^/(rp|rpe|rpengine)(?= |$)", java.util.regex.Pattern.CASE_INSENSITIVE);

    private static boolean isOurs(String label) {
        org.bukkit.command.PluginCommand command = org.bukkit.Bukkit.getPluginCommand(label);
        return command != null && command.getPlugin().getClass().getName().equals("ai.resourcepack.engine.RPEnginePlugin");
    }

    private static void play(Player player, DialogInfo.ClickSound sound) {
        try {
            player.playSound(player.getLocation(), sound.sound(), SoundCategory.MASTER, sound.volume(), sound.pitch());
        } catch (RuntimeException e) {
            // A key the server will not take: no sound, rather than no click.
        }
    }
}
