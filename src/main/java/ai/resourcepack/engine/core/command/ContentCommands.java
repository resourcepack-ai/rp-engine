package ai.resourcepack.engine.core.command;

import ai.resourcepack.engine.api.BuiltPack;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ItemInfo;
import ai.resourcepack.engine.api.Items;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.migrate.OldItemSweep;
import ai.resourcepack.engine.core.recipe.Recipes;
import ai.resourcepack.engine.core.serve.PackHost;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * What this server holds, and how to get hold of it: {@code reload},
 * {@code bundles}, {@code items}, {@code item menu}, {@code give}, {@code tooltip},
 * {@code recipes}, {@code push}.
 *
 * <p>The two verbs that <em>do</em> something — rebuilding and re-sending a
 * pack — arrive as callbacks rather than as reachable machinery. Both are the
 * plugin's own lifecycle, and a command class holding the pack builder would
 * be a command class that could half-build one.
 */
public final class ContentCommands implements Area {

    private final Items items;
    private final Supplier<List<BuiltPack>> built;
    private final PackHost host;
    private final Recipes recipes;
    private final Supplier<List<ContentId>> recipeIds;
    private final Consumer<CommandSender> rebuild;
    private final Consumer<Player> push;
    private final Consumer<Player> menu;
    /** Null below Minecraft 1.20.5, which cannot convert an item. */
    private final OldItemSweep oldItems;

    public ContentCommands(Items items, Supplier<List<BuiltPack>> built, PackHost host,
                           Recipes recipes, Supplier<List<ContentId>> recipeIds,
                           Consumer<CommandSender> rebuild, Consumer<Player> push,
                           Consumer<Player> menu, OldItemSweep oldItems) {
        this.items = items;
        this.built = built;
        this.host = host;
        this.recipes = recipes;
        this.recipeIds = recipeIds;
        this.rebuild = rebuild;
        this.push = push;
        this.menu = menu;
        this.oldItems = oldItems;
    }

    @Override
    public String title() {
        return Messages.get("help.titles.content");
    }

    @Override
    public List<Help> help() {
        return List.of(
                Help.of("reload", Messages.get("help.content.reread-content-and-rebuild")),
                Help.of("items", Messages.get("help.content.list-the-custom-items")),
                Help.of("item menu", Messages.get("help.content.take-items-from-a-chest")),
                Help.of("give", "<id> [n]", Messages.get("help.content.give-yourself-one")),
                Help.of("tooltip", "<name> [value]", Messages.get("help.content.set-a-tooltip-value")),
                Help.of("recipes", Messages.get("help.content.list-the-recipes")),
                Help.of("convert", Messages.get("help.content.convert-old-items")),
                Help.of("bundles", Messages.get("help.content.built-packs-and-their-sizes")),
                Help.of("push", Messages.get("help.content.send-the-pack-to-yourself")));
    }

    @Override
    public boolean run(CommandSender sender, String sub, String[] args) {
        switch (sub) {
            case "reload":
                rebuild.accept(sender);
                return true;
            case "bundles":
                return bundles(sender);
            case "items":
                return items(sender);
            case "item":
                return item(sender, args);
            case "tooltip":
                return tooltip(sender, args);
            case "give":
                return give(sender, args);
            case "convert":
                return convert(sender);
            case "recipes":
                return recipes(sender);
            default:
                return push(sender);
        }
    }

    @Override
    public List<String> complete(CommandSender sender, String sub, String[] args) {
        if (sub.equals("item") && args.length == 2) {
            return Completions.matching(args[1], "menu");
        }
        if (sub.equals("tooltip")) {
            return completeTooltip(sender, args);
        }
        if (sub.equals("give")) {
            if (args.length == 2) {
                return Completions.matchingIds(args[1], items.ids());
            }
            if (args.length == 3) {
                return Completions.matching(args[2], "1", "8", "16", "64");
            }
        }
        return List.of();
    }

    /** The link the sender would be sent for {@code pack}, or what stands in its place. */
    private String link(CommandSender sender, BuiltPack pack) {
        java.util.UUID who = sender instanceof org.bukkit.entity.Player player ? player.getUniqueId() : null;
        java.util.Optional<String> url = host.url(pack.bundle(), who);
        if (url.isPresent()) {
            return url.get();
        }
        if (host.pending(pack.bundle())) {
            return Messages.get("commands.content.uploading-to-the-pack-host");
        }
        if (who == null && host.mode() == PackHost.Mode.SAME_PORT && host.running()) {
            return Messages.get("commands.content.on-the-game-port-at");
        }
        return Messages.get("commands.content.not-served");
    }

    private boolean bundles(CommandSender sender) {
        List<BuiltPack> packs = built.get();
        if (packs.isEmpty()) {
            Reply.to(sender, Messages.get("commands.content.no-bundles-built-rp-reload"));
            return true;
        }
        long bytes = packs.stream().mapToLong(BuiltPack::size).sum();
        Reply.heading(sender, Messages.get("commands.content.bundles"),
                Messages.get("commands.content.bundle", "count", packs.size(), "size", Reply.size(bytes)));
        for (BuiltPack pack : packs) {
            Reply.row(sender, pack.bundle(), Messages.get("commands.content.file",
                    "count", pack.entries(), "size", Reply.size(pack.size()),
                    "hash", pack.sha1().substring(0, 8)));
            Reply.note(sender, link(sender, pack));
        }
        return true;
    }

    private boolean items(CommandSender sender) {
        if (items.ids().isEmpty()) {
            Reply.to(sender, Messages.get("commands.content.no-items-loaded-a-pack"));
            return true;
        }
        Reply.heading(sender, Messages.get("commands.content.items"),
                Messages.get("commands.content.item-rp-give-id-for", "count", items.ids().size()));
        for (ContentId id : items.ids()) {
            ItemInfo info = items.info(id).orElseThrow();
            Reply.row(sender, id.toString(), describe(info));
        }
        return true;
    }

    /** {@code item menu}: the chest of every custom item. {@code menu} is the only verb so far. */
    private boolean item(CommandSender sender, String[] args) {
        if (args.length < 2 || !args[1].equalsIgnoreCase("menu")) {
            Reply.to(sender, "/rp item menu");
            return true;
        }
        if (!(sender instanceof Player)) {
            Reply.to(sender, Messages.get("commands.content.only-a-player-can-open"));
            return true;
        }
        if (items.ids().isEmpty()) {
            Reply.to(sender, Messages.get("commands.content.no-items-loaded-a-pack"));
            return true;
        }
        menu.accept((Player) sender);
        return true;
    }

    /** "diamond - model chair - armour head", with the empty parts left out. */
    private static String describe(ItemInfo item) {
        StringBuilder said = new StringBuilder(item.material().toLowerCase(Locale.ROOT));
        item.model().ifPresent(model -> said.append(Messages.get("commands.content.model")).append(model));
        item.armor().ifPresent(slot -> said.append(Messages.get("commands.content.armour")).append(slot));
        item.liquid().ifPresent(liquid -> said.append(Messages.get("commands.content.bucket-of")).append(liquid));
        if (!item.actions().isEmpty()) {
            said.append(" · ").append(Messages.get("commands.content.trigger", "count", item.actions().size()));
        }
        return said.toString();
    }

    /** How many ids nothing is loaded for are read out before "and more". */
    private static final int UNKNOWN_SHOWN = 10;

    /** {@code convert}: everybody online's ItemsAdder, Nexo and Oraxen items into the ones loaded here. */
    private boolean convert(CommandSender sender) {
        if (oldItems == null) {
            Reply.to(sender, Messages.get("commands.content.convert-needs-a-newer-minecraft"));
            return true;
        }
        if (oldItems.idle()) {
            Reply.to(sender, Messages.get("commands.content.convert-nothing-loaded"));
            return true;
        }
        oldItems.run((players, tally) -> {
            Reply.to(sender, Messages.get("commands.content.converted",
                    "count", tally.converted(), "players", players));
            if (!tally.unknown().isEmpty()) {
                List<String> shown = tally.unknown().stream().limit(UNKNOWN_SHOWN).toList();
                int more = tally.unknown().size() - shown.size();
                Reply.note(sender, more > 0
                        ? Messages.get("commands.content.convert-not-loaded-and-more",
                                "ids", String.join(", ", shown), "count", more)
                        : Messages.get("commands.content.convert-not-loaded", "ids", String.join(", ", shown)));
            }
            Reply.note(sender, Messages.get("commands.content.convert-chests-later"));
        });
        return true;
    }

    private boolean give(CommandSender sender, String[] args) {
        if (args.length < 2) {
            Reply.to(sender, Messages.get("commands.content.rp-give-id-amount"));
            return true;
        }
        if (!(sender instanceof Player)) {
            Reply.to(sender, Messages.get("commands.content.only-a-player-can-be"));
            return true;
        }
        int amount = args.length > 2 ? Args.amount(args[2]) : 1;
        Optional<ItemStack> stack = ContentId.parse(args[1]).flatMap(id -> items.create(id, amount));
        if (stack.isEmpty()) {
            Reply.to(sender, Messages.get("commands.content.no-item-called", "name", args[1]));
            return true;
        }
        ((Player) sender).getInventory().addItem(stack.get());
        Reply.to(sender, Messages.get("commands.content.gave", "amount", amount, "name", args[1]));
        return true;
    }

    /** The word that points {@code /rp tooltip} at somebody else's held item. */
    private static final String FOR = "for";

    /**
     * {@code /rp tooltip}: the values in the Tooltip of the item in a player's
     * main hand.
     *
     * <pre>
     * /rp tooltip                         what it can say, and what it says now
     * /rp tooltip damage 14               set one
     * /rp tooltip damage                  back to its default
     * /rp tooltip for Steve damage 14     the same, on the item Steve holds
     * </pre>
     *
     * A value is everything after the name, spaces included, which is why
     * somebody else is named FIRST and by a word of its own: a trailing
     * {@code [player]} could not be told from the last word of a value.
     */
    private boolean tooltip(CommandSender sender, String[] args) {
        if (!(items instanceof ai.resourcepack.engine.core.item.ItemsImpl impl)) {
            Reply.to(sender, Messages.get("commands.content.tooltips-are-not-available-on"));
            return true;
        }
        int at = 1;
        Player target;
        if (args.length > 1 && args[1].equalsIgnoreCase(FOR)) {
            if (args.length < 3) {
                Reply.to(sender, Messages.get("commands.content.rp-tooltip-for-player-name"));
                return true;
            }
            target = Targets.of(sender, args[2]);
            if (target == null || (!args[2].startsWith("@") && !target.getName().equalsIgnoreCase(args[2]))) {
                Reply.to(sender, Messages.get("commands.content.not-online", "player", args[2]));
                return true;
            }
            if (!Targets.permitted(sender, "tooltip", target)) {
                Targets.refuse(sender, "tooltip", Messages.get("commands.content.change-the-tooltip-of-an"));
                return true;
            }
            at = 3;
        } else if (sender instanceof Player player) {
            target = player;
        } else {
            Reply.to(sender, Messages.get("commands.content.name-a-player-rp-tooltip"));
            return true;
        }
        boolean own = sender == target;
        String whose = own
                ? Messages.get("commands.content.you-are-holding")
                : Messages.get("commands.content.holding", "player", target.getName());
        ItemStack held = target.getInventory().getItemInMainHand();
        ai.resourcepack.engine.core.item.ItemTooltip worn = impl.wornTooltip(held);
        if (worn == null) {
            Reply.to(sender, Messages.get("commands.content.item-has-no-studio-tooltip", "whose", whose));
            return true;
        }
        List<String> names = worn.placeholders();
        if (names.isEmpty()) {
            Reply.to(sender, Messages.get("commands.content.tooltip-has-no-placeholders-write",
                    "path", worn.id().path()));
            return true;
        }
        if (args.length <= at) {
            List<String> lines = impl.describeTooltipValues(held, worn);
            Reply.to(sender, Messages.get("commands.content.tooltip",
                    "path", worn.id().path(), "lines", String.join(", ", lines)));
            return true;
        }
        String name = null;
        for (String known : names) {
            if (known.equalsIgnoreCase(args[at])) {
                name = known;
            }
        }
        if (name == null) {
            Reply.to(sender, Messages.get("commands.content.tooltip-has-no-it-has",
                    "path", worn.id().path(), "name", args[at], "names", String.join(", ", names)));
            return true;
        }
        String value = args.length > at + 1 ? String.join(" ", java.util.Arrays.copyOfRange(args, at + 1, args.length)) : null;
        java.util.Map<String, String> change = new java.util.HashMap<>();
        change.put(name, value);
        Optional<ItemStack> changed = impl.withTooltipValues(held, change);
        if (changed.isEmpty()) {
            Reply.to(sender, Messages.get("commands.content.server-would-not-take-the"));
            return true;
        }
        target.getInventory().setItemInMainHand(changed.get());
        Reply.to(sender, value == null
                ? Messages.get("commands.content.back-to-its-default", "name", name)
                : Messages.get("commands.content.now", "name", name, "value", value));
        return true;
    }

    private List<String> completeTooltip(CommandSender sender, String[] args) {
        boolean others = args.length > 1 && args[1].equalsIgnoreCase(FOR);
        if (others && args.length == 3) {
            return Completions.matching(args[2], Targets.names(sender, "tooltip"));
        }
        int at = others ? 3 : 1;
        if (args.length != at + 1 || !(items instanceof ai.resourcepack.engine.core.item.ItemsImpl impl)) {
            return List.of();
        }
        Player target = others ? org.bukkit.Bukkit.getPlayerExact(args[2]) : sender instanceof Player player ? player : null;
        List<String> names = new java.util.ArrayList<>();
        if (target != null) {
            ai.resourcepack.engine.core.item.ItemTooltip worn = impl.wornTooltip(target.getInventory().getItemInMainHand());
            if (worn != null) {
                names.addAll(worn.placeholders());
            }
        }
        if (!others && Targets.mayTargetOthers(sender, "tooltip")) {
            names.add(FOR);
        }
        return Completions.matching(args[at], names);
    }

    private boolean recipes(CommandSender sender) {
        if (recipes.size() == 0) {
            Reply.to(sender, Messages.get("commands.content.no-recipes-registered-a-pack"));
            return true;
        }
        Reply.heading(sender, Messages.get("commands.content.recipes"),
                Messages.get("commands.content.recipe", "count", recipes.size()));
        for (ContentId id : recipeIds.get()) {
            Reply.row(sender, id.toString(), "");
        }
        return true;
    }

    private boolean push(CommandSender sender) {
        if (!(sender instanceof Player)) {
            Reply.to(sender, Messages.get("commands.content.only-a-player-can-be-pushed"));
            return true;
        }
        push.accept((Player) sender);
        return true;
    }
}
