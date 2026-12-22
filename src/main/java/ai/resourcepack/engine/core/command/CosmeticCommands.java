package ai.resourcepack.engine.core.command;

import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.armor3d.WornArmour;
import ai.resourcepack.engine.core.cosmetic.Cosmetic;
import ai.resourcepack.engine.core.cosmetic.Cosmetics;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Cosmetics: {@code cosmetic}.
 *
 * <p>Meant for players as much as staff, so it asks twice: {@code rpengine.cosmetic}
 * to use the command at all, and for putting one on yourself, that cosmetic's
 * own {@code rpengine.cosmetic.wear.<namespace>.<path>} (or
 * {@code rpengine.cosmetic.all}). A rank or a store grants the second. Dressing
 * somebody else takes {@code rpengine.cosmetic.others} and no per-cosmetic
 * node: that is staff, or a shop plugin running the command from the console.
 */
public final class CosmeticCommands implements Area {

    private final Cosmetics cosmetics;
    private final WornArmour worn;
    /** Null where the server cannot draw one; the command then says why. */
    private final String unsupported;

    public CosmeticCommands(Cosmetics cosmetics, WornArmour worn, String unsupported) {
        this.cosmetics = cosmetics;
        this.worn = worn;
        this.unsupported = unsupported;
    }

    @Override
    public String title() {
        return Messages.get("help.titles.cosmetics");
    }

    @Override
    public List<Help> help() {
        return List.of(
                Help.of("cosmetic", Messages.get("help.cosmetics.list-the-cosmetics-you-can")),
                Help.of("cosmetic", "wear <cosmetic> [player]", Messages.get("help.cosmetics.put-one-on-in-its")),
                Help.of("cosmetic", "remove <slot|all> [player]", Messages.get("help.cosmetics.take-one-off")),
                Help.of("cosmetic", "self", Messages.get("help.cosmetics.see-your-own-in-f5")));
    }

    @Override
    public List<String> signatures() {
        return List.of("cosmetic", "cosmetic wear <cosmetic>", "cosmetic remove <slot>", "cosmetic self");
    }

    @Override
    public boolean run(CommandSender sender, String sub, String[] args) {
        if (unsupported != null) {
            Reply.error(sender, unsupported);
            return true;
        }
        String verb = args.length >= 2 ? args[1].toLowerCase(java.util.Locale.ROOT) : "list";
        switch (verb) {
            case "wear":
                return wear(sender, args);
            case "remove":
            case "off":
                return remove(sender, args);
            case "self":
                return self(sender);
            case "list":
            default:
                return list(sender);
        }
    }

    @Override
    public List<String> complete(CommandSender sender, String sub, String[] args) {
        if (args.length == 2) {
            return Completions.matching(args[1], "wear", "remove", "self", "list");
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("wear")) {
            List<String> ids = new ArrayList<>();
            boolean staff = Targets.mayTargetOthers(sender, "cosmetic");
            for (Cosmetic cosmetic : cosmetics.all().values()) {
                if (staff || Cosmetics.mayWear(sender, cosmetic)) {
                    ids.add(cosmetic.id());
                }
            }
            return Completions.matching(args[2], ids);
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("remove")) {
            List<String> slots = new ArrayList<>();
            slots.add("all");
            if (sender instanceof Player player) {
                slots.addAll(cosmetics.worn(player).keySet());
            } else {
                for (Cosmetic cosmetic : cosmetics.all().values()) {
                    if (!slots.contains(cosmetic.slot())) {
                        slots.add(cosmetic.slot());
                    }
                }
            }
            return Completions.matching(args[2], slots);
        }
        if (args.length == 4) {
            return Completions.matching(args[3], Targets.names(sender, "cosmetic"));
        }
        return List.of();
    }

    private boolean list(CommandSender sender) {
        boolean staff = Targets.mayTargetOthers(sender, "cosmetic");
        List<Cosmetic> shown = new ArrayList<>();
        for (Cosmetic cosmetic : cosmetics.all().values()) {
            if (staff || Cosmetics.mayWear(sender, cosmetic)) {
                shown.add(cosmetic);
            }
        }
        if (cosmetics.all().isEmpty()) {
            Reply.note(sender, Messages.get("commands.cosmetics.no-cosmetics-yet-add-one"));
            return true;
        }
        if (shown.isEmpty()) {
            Reply.note(sender, Messages.get("commands.cosmetics.you-dont-have-any-cosmetics"));
            return true;
        }
        Map<String, String> on = sender instanceof Player player ? cosmetics.worn(player) : Map.of();
        Reply.heading(sender, Messages.get("commands.cosmetics.cosmetics"),
                Messages.get("commands.cosmetics.cosmetic", "count", shown.size()));
        for (Cosmetic cosmetic : shown) {
            boolean wearing = cosmetic.id().equals(on.get(cosmetic.slot()));
            Reply.row(sender, cosmetic.id(), wearing
                    ? Messages.get("commands.cosmetics.wearing",
                            "cosmetic", cosmetic.name(), "slot", cosmetic.slot())
                    : cosmetic.name() + " (" + cosmetic.slot() + ")");
        }
        return true;
    }

    private boolean wear(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Reply.error(sender, Messages.get("commands.cosmetics.which-one-rp-cosmetic-wear"));
            return true;
        }
        Cosmetic cosmetic = cosmetics.find(args[2]);
        if (cosmetic == null) {
            Reply.error(sender, Messages.get("commands.cosmetics.no-cosmetic-called-rp-cosmetic", "name", args[2]));
            return true;
        }
        Player player = Targets.of(sender, args.length >= 4 ? args[3] : null);
        if (player == null) {
            Reply.error(sender, args.length >= 4
                    ? Messages.get("commands.cosmetics.nobody-called-is-online", "player", args[3])
                    : Messages.get("commands.cosmetics.name-a-player"));
            return true;
        }
        if (!Targets.permitted(sender, "cosmetic", player)) {
            Targets.refuse(sender, "cosmetic", Messages.get("commands.cosmetics.dress"));
            return true;
        }
        // Putting it on yourself needs the cosmetic's own node; staff dressing
        // somebody else, and the console, do not.
        boolean self = sender instanceof Player acting && acting.getUniqueId().equals(player.getUniqueId());
        if (self && !Cosmetics.mayWear(sender, cosmetic)) {
            Reply.error(sender, Messages.get("commands.cosmetics.you-dont-have", "cosmetic", cosmetic.name()));
            return true;
        }
        String was = cosmetics.wear(player, cosmetic);
        Cosmetic replaced = was == null || was.equals(cosmetic.id()) ? null : cosmetics.find(was);
        Reply.to(player, replaced != null
                ? Messages.get("commands.cosmetics.youre-wearing-instead-of",
                        "cosmetic", cosmetic.name(), "replaced", replaced.name())
                : Messages.get("commands.cosmetics.youre-wearing", "cosmetic", cosmetic.name()));
        if (!worn.showsSelf(player)) {
            Reply.note(player, Messages.get("commands.cosmetics.everyone-else-sees-it-rp"));
        }
        if (sender != player) {
            Reply.to(sender, Messages.get("commands.cosmetics.dressed-in",
                    "player", player.getName(), "cosmetic", cosmetic.name()));
        }
        return true;
    }

    private boolean remove(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Reply.error(sender, Messages.get("commands.cosmetics.which-slot-rp-cosmetic-remove"));
            return true;
        }
        Player player = Targets.of(sender, args.length >= 4 ? args[3] : null);
        if (player == null) {
            Reply.error(sender, args.length >= 4
                    ? Messages.get("commands.cosmetics.nobody-called-is-online", "player", args[3])
                    : Messages.get("commands.cosmetics.name-a-player"));
            return true;
        }
        if (!Targets.permitted(sender, "cosmetic", player)) {
            Targets.refuse(sender, "cosmetic", Messages.get("commands.cosmetics.undress"));
            return true;
        }
        String which = args[2].toLowerCase(java.util.Locale.ROOT);
        List<String> gone = which.equals("all") ? cosmetics.clear(player) : listOf(cosmetics.remove(player, which));
        if (gone.isEmpty()) {
            Reply.note(sender, sender == player
                    ? Messages.get("commands.cosmetics.you-have-nothing-on-in", "which", which)
                    : Messages.get("commands.cosmetics.has-nothing-on-in",
                            "player", player.getName(), "which", which));
            return true;
        }
        List<String> names = new ArrayList<>();
        for (String id : gone) {
            Cosmetic cosmetic = cosmetics.find(id);
            names.add(cosmetic == null ? id : cosmetic.name());
        }
        Reply.to(player, Messages.get("commands.cosmetics.took-off", "names", String.join(", ", names)));
        if (sender != player) {
            Reply.to(sender, Messages.get("commands.cosmetics.took-off-2",
                    "names", String.join(", ", names), "player", player.getName()));
        }
        return true;
    }

    private static List<String> listOf(String id) {
        return id == null ? List.of() : List.of(id);
    }

    private boolean self(CommandSender sender) {
        if (!(sender instanceof Player)) {
            Reply.error(sender, Messages.get("commands.cosmetics.only-a-player-has-a"));
            return true;
        }
        // The same switch as /rp armor self: both are drawn by one loop.
        boolean now = worn.toggleSelf((Player) sender);
        Reply.to(sender, now
                ? Messages.get("commands.cosmetics.youll-see-your-own-cosmetics")
                : Messages.get("commands.cosmetics.your-own-cosmetics-and-3d"));
        return true;
    }
}
