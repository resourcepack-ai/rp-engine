package ai.resourcepack.engine.core.migrate;

import ai.resourcepack.common.scheduler.Tasks;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;

/**
 * Converts what everybody online owns, now: {@code /rp convert}.
 *
 * <p>Runs whatever {@code items.convert-old-items} says, so a server can have
 * the listening off and still do it by hand.
 */
public final class OldItemSweep {

    private final Plugin plugin;
    private final OldItems old;

    public OldItemSweep(Plugin plugin, OldItems old) {
        this.plugin = plugin;
        this.old = old;
    }

    /** Whether this server has nothing an old item could be turned into. */
    public boolean idle() {
        return old.idle();
    }

    /** @param done told how many players were looked at and what came of it, once all of them have been */
    public void run(BiConsumer<Integer, OldItems.Tally> done) {
        List<Player> players = List.copyOf(Bukkit.getOnlinePlayers());
        OldItems.Tally all = new OldItems.Tally();
        if (players.isEmpty()) {
            done.accept(0, all);
            return;
        }
        // Each on the thread that owns them, which on Folia is several, and one
        // who leaves meanwhile still counts as looked at.
        AtomicInteger left = new AtomicInteger(players.size());
        for (Player player : players) {
            Tasks.onLater(plugin, player, () -> {
                OldItems.Tally own = old.own(player);
                synchronized (all) {
                    all.add(own);
                }
                finished(left, players.size(), all, done);
            }, () -> finished(left, players.size(), all, done), 1L);
        }
    }

    private static void finished(AtomicInteger left, int players, OldItems.Tally all,
                                 BiConsumer<Integer, OldItems.Tally> done) {
        if (left.decrementAndGet() == 0) {
            synchronized (all) {
                done.accept(players, all);
            }
        }
    }
}
