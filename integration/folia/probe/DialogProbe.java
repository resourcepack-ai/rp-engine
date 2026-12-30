package probe;

import ai.resourcepack.engine.RPEnginePlugin;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.DialogOpening;
import ai.resourcepack.engine.api.Dialogs;
import ai.resourcepack.engine.api.event.DialogClickEvent;
import ai.resourcepack.engine.api.event.DialogCloseEvent;
import ai.resourcepack.engine.api.event.DialogControlEvent;
import ai.resourcepack.engine.api.event.DialogPageChangeEvent;
import ai.resourcepack.engine.api.event.DialogSettingChangeEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Logs every dialog event a plugin hears, one line each, and does with a
 * {@link DialogOpening} what a plugin would: the session (dialogs.cjs) reads
 * the lines. Built by run.mjs.
 */
public final class DialogProbe extends JavaPlugin implements Listener {

    /** Openings held on to, as a plugin waiting for an answer would hold one: by the name the session gives it. */
    private final Map<String, DialogOpening> kept = new ConcurrentHashMap<>();
    /** What to do about the next control and page: {@code handle}, {@code silent}, {@code refuse}, {@code stay} or nothing. */
    private volatile String answer = "";

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    private static Dialogs dialogs() {
        return ((RPEnginePlugin) Bukkit.getPluginManager().getPlugin("RPEngine")).dialogs();
    }

    /**
     * {@code probe open <player> <dialog> [k=v]...}, {@code keep <player> <name>},
     * {@code answer <what>}, and {@code refresh|replace|close|look <name> [k=v|dialog]...}
     * on a kept opening. All but {@code open} run on a thread of their own, as
     * the answer to a database would arrive.
     */
    @Override
    public boolean onCommand(org.bukkit.command.CommandSender sender, org.bukkit.command.Command command, String label, String[] args) {
        if (command.getName().equals("buy")) {
            log("bought " + String.join(" ", args));
            return true;
        }
        String name = args[1];
        Map<String, String> values = new LinkedHashMap<>();
        for (String arg : args) if (arg.indexOf('=') > 0) values.put(arg.substring(0, arg.indexOf('=')), arg.substring(arg.indexOf('=') + 1));
        if (args[0].equals("answer")) {
            answer = name;
            log("answering " + name);
            return true;
        }
        if (args[0].equals("open")) {
            Player player = Bukkit.getPlayerExact(name);
            onOwnThread(player, () -> log("opened " + dialogs().show(player, args[2], values)));
            return true;
        }
        new Thread(() -> {
            if (args[0].equals("keep")) {
                dialogs().opening(Bukkit.getPlayerExact(name)).ifPresent(o -> kept.put(args[2], o));
                look(args[2]);
                return;
            }
            DialogOpening o = kept.get(name);
            switch (args[0]) {
                case "refresh" -> log("refresh " + name + " " + o.refresh(values));
                case "replace" -> log("replace " + name + " " + o.replace(ContentId.parse(args[2]).orElseThrow(), values));
                case "close" -> log("shut " + name + " " + o.close());
                default -> look(name);
            }
        }, "probe").start();
        return true;
    }

    /** On Folia a player's dialog is shown from their own region, which the console is not on. */
    private void onOwnThread(Player player, Runnable work) {
        try {
            Class<?> type = Class.forName("io.papermc.paper.threadedregions.scheduler.EntityScheduler");
            Object scheduler = org.bukkit.entity.Entity.class.getMethod("getScheduler").invoke(player);
            java.util.function.Consumer<Object> task = t -> work.run();
            type.getMethod("run", org.bukkit.plugin.Plugin.class, java.util.function.Consumer.class, Runnable.class)
                    .invoke(scheduler, this, task, null);
        } catch (ReflectiveOperationException e) {
            work.run();
        }
    }

    private void look(String name) {
        DialogOpening o = kept.get(name);
        log("look " + name + " current=" + o.isCurrent() + " revision=" + o.revision()
                + " page=" + o.page().map(ContentId::toString).orElse("-")
                + " dropdown=" + o.openDropdown().orElse("-") + " values=" + new TreeMap<>(o.values()));
    }

    private void log(String line) {
        getLogger().info("EVENT " + line);
    }

    private static String thread(Player player) {
        try {
            Object owned = Bukkit.class.getMethod("isOwnedByCurrentRegion", org.bukkit.entity.Entity.class).invoke(null, player);
            return Boolean.TRUE.equals(owned) ? "owner" : "WRONG-THREAD";
        } catch (ReflectiveOperationException e) {
            return Bukkit.isPrimaryThread() ? "owner" : "WRONG-THREAD";
        }
    }

    @EventHandler
    public void onClick(DialogClickEvent e) {
        log("click dialog=" + e.dialog() + " command=" + e.command() + " outdated=" + e.outdated()
                + " current=" + e.opening().isCurrent() + " on=" + thread(e.getPlayer()));
    }

    @EventHandler
    public void onClose(DialogCloseEvent e) {
        log("close dialog=" + e.dialog() + " reason=" + e.reason() + " current=" + e.opening().isCurrent() + " on=" + thread(e.getPlayer()));
    }

    @EventHandler
    public void onSetting(DialogSettingChangeEvent e) {
        log("setting dialog=" + e.dialog() + " name=" + e.name() + " old=" + e.oldValue() + " new=" + e.newValue());
        if (answer.equals("refuse")) e.setCancelled(true);
    }

    @EventHandler
    public void onControl(DialogControlEvent e) {
        log("control dialog=" + e.dialog() + " name=" + e.name() + " previous=" + e.previous() + " selected=" + e.selected()
                + " repeated=" + e.repeated() + " next=" + e.nextPage() + " outdated=" + e.outdated()
                + " current=" + e.opening().isCurrent() + " on=" + thread(e.getPlayer()));
        if (answer.equals("handle") || answer.equals("silent")) e.setHandled(true);
        if (answer.equals("handle")) log("turned " + e.opening().turnTo(e.nextPage(), Map.of("sort", e.selected())));
    }

    @EventHandler
    public void onPage(DialogPageChangeEvent e) {
        log("page from=" + e.from() + " to=" + e.to() + " on=" + thread(e.getPlayer()));
        if (answer.equals("stay")) e.setCancelled(true);
    }
}
