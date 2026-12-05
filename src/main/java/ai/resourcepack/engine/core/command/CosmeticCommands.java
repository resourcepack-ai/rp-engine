package ai.resourcepack.engine.core.command;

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
        return "Cosmetics";
    }

    @Override
    public List<Help> help() {
        return List.of(
                Help.of("cosmetic", "list the cosmetics you can wear"),
                Help.of("cosmetic", "wear <cosmetic> [player]", "put one on, in its slot"),
                Help.of("cosmetic", "remove <slot|all> [player]", "take one off"),
                Help.of("cosmetic", "self", "see your own, in F5"));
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
            Reply.note(sender, "No cosmetics yet. Add one to a content folder's cosmetics/.");
            return true;
        }
        if (shown.isEmpty()) {
            Reply.note(sender, "You don't have any cosmetics to wear yet.");
            return true;
        }
        Map<String, String> on = sender instanceof Player player ? cosmetics.worn(player) : Map.of();
        Reply.heading(sender, "Cosmetics", Reply.plural(shown.size(), "cosmetic"));
        for (Cosmetic cosmetic : shown) {
            boolean wearing = cosmetic.id().equals(on.get(cosmetic.slot()));
            Reply.row(sender, cosmetic.id(), cosmetic.name() + " (" + cosmetic.slot() + ")"
                    + (wearing ? ", wearing" : ""));
        }
        return true;
    }

    private boolean wear(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Reply.error(sender, "Which one? /rp cosmetic wear <cosmetic> [player]");
            return true;
        }
        Cosmetic cosmetic = cosmetics.find(args[2]);
        if (cosmetic == null) {
            Reply.error(sender, "No cosmetic called " + Reply.accent(args[2]) + ". /rp cosmetic lists them.");
            return true;
        }
        Player player = Targets.of(sender, args.length >= 4 ? args[3] : null);
        if (player == null) {
            Reply.error(sender, args.length >= 4 ? "Nobody called " + args[3] + " is online." : "Name a player.");
            return true;
        }
        if (!Targets.permitted(sender, "cosmetic", player)) {
            Targets.refuse(sender, "cosmetic", "dress");
            return true;
        }
        // Putting it on yourself needs the cosmetic's own node; staff dressing
        // somebody else, and the console, do not.
        boolean self = sender instanceof Player acting && acting.getUniqueId().equals(player.getUniqueId());
        if (self && !Cosmetics.mayWear(sender, cosmetic)) {
            Reply.error(sender, "You don't have " + Reply.accent(cosmetic.name()) + ".");
            return true;
        }
        String was = cosmetics.wear(player, cosmetic);
        Cosmetic replaced = was == null || was.equals(cosmetic.id()) ? null : cosmetics.find(was);
        Reply.to(player, "You're wearing " + Reply.accent(cosmetic.name())
                + (replaced != null ? " instead of " + replaced.name() : "") + ".");
        if (!worn.showsSelf(player)) {
            Reply.note(player, "Everyone else sees it. /rp cosmetic self shows it to you too, in F5.");
        }
        if (sender != player) {
            Reply.to(sender, "Dressed " + player.getName() + " in " + cosmetic.name() + ".");
        }
        return true;
    }

    private boolean remove(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Reply.error(sender, "Which slot? /rp cosmetic remove <slot|all> [player]");
            return true;
        }
        Player player = Targets.of(sender, args.length >= 4 ? args[3] : null);
        if (player == null) {
            Reply.error(sender, args.length >= 4 ? "Nobody called " + args[3] + " is online." : "Name a player.");
            return true;
        }
        if (!Targets.permitted(sender, "cosmetic", player)) {
            Targets.refuse(sender, "cosmetic", "undress");
            return true;
        }
        String which = args[2].toLowerCase(java.util.Locale.ROOT);
        List<String> gone = which.equals("all") ? cosmetics.clear(player) : listOf(cosmetics.remove(player, which));
        if (gone.isEmpty()) {
            Reply.note(sender, (sender == player ? "You have" : player.getName() + " has")
                    + " nothing on in " + Reply.accent(which) + ".");
            return true;
        }
        List<String> names = new ArrayList<>();
        for (String id : gone) {
            Cosmetic cosmetic = cosmetics.find(id);
            names.add(cosmetic == null ? id : cosmetic.name());
        }
        Reply.to(player, "Took off " + String.join(", ", names) + ".");
        if (sender != player) {
            Reply.to(sender, "Took " + String.join(", ", names) + " off " + player.getName() + ".");
        }
        return true;
    }

    private static List<String> listOf(String id) {
        return id == null ? List.of() : List.of(id);
    }

    private boolean self(CommandSender sender) {
        if (!(sender instanceof Player)) {
            Reply.error(sender, "Only a player has a self to see.");
            return true;
        }
        // The same switch as /rp armor self: both are drawn by one loop.
        boolean now = worn.toggleSelf((Player) sender);
        Reply.to(sender, now
                ? "You'll see your own cosmetics and 3D armour now, in F5. /rp cosmetic self hides them again."
                : "Your own cosmetics and 3D armour are hidden from you again. Everyone else still sees them.");
        return true;
    }
}
