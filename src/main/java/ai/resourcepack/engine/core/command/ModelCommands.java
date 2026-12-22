package ai.resourcepack.engine.core.command;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.EntityInfo;
import ai.resourcepack.engine.api.Items;
import ai.resourcepack.engine.api.Models;
import ai.resourcepack.engine.api.Placement;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.block.BlockStates;
import ai.resourcepack.engine.core.block.CustomBlocks;
import ai.resourcepack.engine.core.entity.CustomEntities;
import ai.resourcepack.engine.core.model.BoundModels;
import ai.resourcepack.engine.core.model.ModelPlacementListener;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Things standing in the world: {@code models}, {@code purge},
 * {@code entities}, {@code spawn}, {@code bind}, {@code unbind}.
 *
 * <p>Every one of them is about a place, so a console is refused unless it
 * names one: "around you" has no meaning typed from a terminal, and
 * answering with the world spawn would be answering a different question.
 * {@code spawn} takes coordinates, so it works from the console.
 */
public final class ModelCommands implements Area {

    /** How far ahead {@code bind} will look for something to bind to. */
    private static final double REACH = 12;

    private final ModelPlacementListener placements;
    /** Studio's models, which {@link #placements} only knows the content folder's half of. */
    private final Models models;
    private final CustomEntities creatures;
    private final BoundModels bound;
    private final Items items;
    private final CustomBlocks customBlocks;
    private final BlockStates states;
    /** {@code spawner <verb>}, answered here so that mobs' commands sit together in the help. */
    private final SpawnerCommands spawners;

    public ModelCommands(ModelPlacementListener placements, Models models, CustomEntities creatures,
                         BoundModels bound, Items items, CustomBlocks customBlocks,
                         BlockStates states, ai.resourcepack.engine.core.entity.Spawners spawners) {
        this.spawners = new SpawnerCommands(spawners, creatures);
        this.placements = placements;
        this.models = models;
        this.creatures = creatures;
        this.bound = bound;
        this.items = items;
        this.customBlocks = customBlocks;
        this.states = states;
    }

    @Override
    public String title() {
        return Messages.get("help.titles.in-the-world");
    }

    @Override
    public List<Help> help() {
        return List.of(
                Help.of("models", "[radius]", Messages.get("help.models.placed-models-near-you")),
                Help.of("blocks", Messages.get("help.models.every-custom-block-and-states")),
                Help.of("purge", "[radius]", Messages.get("help.models.remove-orphaned-ones")),
                Help.of("entities", Messages.get("help.models.list-the-custom-entities")),
                Help.of("spawn", "<id> [x y z] [n] [lvl]", Messages.get("help.models.spawn-mobs")),
                Help.of("egg", "<id> [player] [n]", Messages.get("help.models.spawn-egg")),
                Help.of("spawner", "create <name> <mob>", Messages.get("help.models.spawner-here")),
                Help.of("spawner", "set <name> <key> <value>", Messages.get("help.models.tune-it")),
                Help.of("spawner", "list|info|remove [name]", Messages.get("help.models.spawners")),
                Help.of("bind", "<id>", Messages.get("help.models.put-a-model-on-the")),
                Help.of("unbind", Messages.get("help.models.take-it-off-again")));
    }

    @Override
    public List<String> signatures() {
        List<String> out = new ArrayList<>();
        for (Help line : help()) {
            if (!line.command().equals("spawner")) {
                out.add(line.signature());
            }
        }
        out.addAll(spawners.signatures());
        return out.stream().distinct().toList();
    }

    @Override
    public boolean run(CommandSender sender, String sub, String[] args) {
        switch (sub) {
            case "spawner":
                return spawners.run(sender, sub, args);
            case "blocks":
                return blocks(sender);
            case "models":
                return models(sender, args);
            case "purge":
                return purge(sender, args);
            case "entities":
                return entities(sender);
            case "bind":
                return bind(sender, args);
            case "unbind":
                return unbind(sender);
            case "egg":
                return egg(sender, args);
            default:
                return spawn(sender, args);
        }
    }

    @Override
    public List<String> complete(CommandSender sender, String sub, String[] args) {
        if (sub.equals("spawner")) {
            return spawners.complete(sender, sub, args);
        }
        if (sub.equals("egg") && args.length == 3) {
            return Completions.matching(args[2], Targets.names(sender, sub));
        }
        if (sub.equals("egg") && args.length == 4) {
            return Completions.matching(args[3], "1", "16", "64");
        }
        if (args.length != 2) {
            return List.of();
        }
        switch (sub) {
            case "models":
            case "purge":
                // The radii somebody actually wants, rather than nothing at all
                // because the argument happens to be a number.
                return Completions.matching(args[1], "8", "16", "32", "64", "128");
            case "spawn":
            case "egg":
                return Completions.matchingIds(args[1], creatures.ids());
            case "bind":
                // Every item id, because any of them may carry a model. The
                // ones that do not are refused by bind itself, which can say
                // why; a completion list that quietly omitted them could not.
                return Completions.matchingIds(args[1], items.ids());
            default:
                return List.of();
        }
    }

    /**
     * Puts a model on whatever the player is looking at.
     *
     * <p>The mob under the crosshair rather than a selector, because this is a
     * command somebody uses to try a model on a thing they can see. A plugin
     * driving this for real uses {@code Models.bind}, and MythicMobs uses the
     * mechanic — both of which take the entity directly and neither of which
     * needs anybody to be looking anywhere.
     */
    private boolean bind(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            Reply.to(sender, Messages.get("commands.models.only-a-player-can-look"));
            return true;
        }
        if (args.length < 2) {
            Reply.to(sender, Messages.get("commands.models.rp-bind-id"));
            return true;
        }
        Player player = (Player) sender;
        Optional<ContentId> id = ContentId.parse(args[1]);
        if (id.isEmpty() || items.info(id.get()).isEmpty()) {
            Reply.error(player, Messages.get("commands.models.not-an-item-on-this", "name", args[1]));
            return true;
        }
        Entity target = lookingAt(player);
        if (target == null) {
            Reply.error(player, Messages.get("commands.models.look-at-a-mob-within", "distance", (int) REACH));
            return true;
        }
        // A mob is the world's; another PLAYER is a person, and dressing them
        // in a model is acting on somebody else.
        if (target instanceof Player other && !Targets.permitted(sender, "bind", other)) {
            Targets.refuse(sender, "bind", Messages.get("commands.models.put-a-model-on"));
            return true;
        }
        if (bound.bind(target, id.get(), 1f)) {
            Reply.to(player, Messages.get("commands.models.that-is-wearing-now",
                    "type", target.getType().name().toLowerCase(java.util.Locale.ROOT), "id", id.get()));
        } else {
            // The one ordinary way this fails: an id that is an item but has
            // no model behind it, so there is nothing to put on anything.
            Reply.error(player, Messages.get("commands.models.nothing-to-wear-has-no", "name", args[1]));
        }
        return true;
    }

    private boolean unbind(CommandSender sender) {
        if (!(sender instanceof Player)) {
            Reply.to(sender, Messages.get("commands.models.only-a-player-can-look"));
            return true;
        }
        Player player = (Player) sender;
        Entity target = lookingAt(player);
        if (target == null) {
            Reply.error(player, Messages.get("commands.models.look-at-a-mob-within", "distance", (int) REACH));
            return true;
        }
        if (target instanceof Player other && !Targets.permitted(sender, "unbind", other)) {
            Targets.refuse(sender, "unbind", Messages.get("commands.models.take-a-model-off"));
            return true;
        }
        Reply.to(player, bound.unbind(target)
                ? Messages.get("commands.models.took-it-off")
                : Messages.get("commands.models.that-one-is-not-wearing"));
        return true;
    }

    /**
     * The living entity under the crosshair.
     *
     * <p>Deliberately skips our own displays: a bound model's parts are
     * standing in exactly the place the ray goes, so without this the second
     * {@code bind} looks at the model rather than at the mob wearing it.
     */
    private Entity lookingAt(Player player) {
        RayTraceResult hit = player.getWorld().rayTraceEntities(
                player.getEyeLocation(), player.getEyeLocation().getDirection(), REACH, 0.4,
                entity -> entity instanceof LivingEntity && !entity.equals(player));
        return hit == null ? null : hit.getHitEntity();
    }

    private boolean models(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            Reply.to(sender, Messages.get("commands.models.only-a-player-can-look-around"));
            return true;
        }
        Player looking = (Player) sender;
        double radius = args.length > 1 ? Args.radius(args[1]) : Args.DEFAULT_RADIUS;
        List<Interaction> found = new ArrayList<>(placements.near(looking.getLocation(), radius));
        // A Studio model carries no content id, so the listener above cannot
        // see it. Missing them told an owner standing beside one that nothing
        // was there. An animated content-folder piece is in both lists.
        Set<UUID> listed = new HashSet<>();
        for (Interaction hitbox : found) {
            listed.add(hitbox.getUniqueId());
        }
        for (Placement placement : models.near(looking.getLocation(), radius)) {
            if (listed.add(placement.hitbox().getUniqueId())) {
                found.add(placement.hitbox());
            }
        }
        if (found.isEmpty()) {
            Reply.to(sender, Messages.get("commands.models.no-models-within-blocks", "distance", (int) radius));
            return true;
        }
        // Nearest first, because the one somebody is asking about is almost
        // always the one they are standing in front of.
        found.sort(Comparator.comparingDouble(
                hitbox -> hitbox.getLocation().distanceSquared(looking.getLocation())));

        Reply.heading(sender, Messages.get("commands.models.models"), Messages.get("commands.models.model-within-blocks",
                "count", found.size(), "distance", (int) radius));
        for (Interaction hitbox : found) {
            Location at = hitbox.getLocation();
            int away = (int) Math.round(at.distance(looking.getLocation()));
            Optional<ContentId> piece = placements.idOf(hitbox);
            Reply.row(sender, piece.map(Object::toString).orElseGet(() -> studioLabel(hitbox)),
                    piece.isEmpty()
                            ? Messages.get("commands.models.m-studio",
                                    "x", at.getBlockX(), "y", at.getBlockY(), "z", at.getBlockZ(), "away", away)
                            : placements.isOrphan(hitbox)
                            ? Messages.get("commands.models.m-orphan",
                                    "x", at.getBlockX(), "y", at.getBlockY(), "z", at.getBlockZ(), "away", away)
                            : Messages.get("commands.models.m",
                                    "x", at.getBlockX(), "y", at.getBlockY(), "z", at.getBlockZ(), "away", away));
        }
        return true;
    }

    /**
     * {@code studio:<id>}, the id the model events name a Studio model by.
     * There is no orphan mark for these: a still Studio model has no rig on
     * record, so a model the server knows and one it has forgotten look alike.
     */
    private String studioLabel(Interaction hitbox) {
        String model = models.at(hitbox).map(Placement::modelId).orElse(null);
        if (model == null) {
            return "unknown";
        }
        return ContentId.of("studio", model.toLowerCase(Locale.ROOT)).map(Object::toString).orElse(model);
    }

    private boolean purge(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            Reply.to(sender, Messages.get("commands.models.only-a-player-can-purge"));
            return true;
        }
        Player around = (Player) sender;
        double radius = args.length > 1 ? Args.radius(args[1]) : Args.DEFAULT_RADIUS;
        int removed = 0;
        for (Interaction hitbox : placements.near(around.getLocation(), radius)) {
            // Orphans only. Purging models a pack still defines would be a
            // demolition command wearing a cleanup command's name.
            if (!placements.isOrphan(hitbox)) {
                continue;
            }
            placements.idOf(hitbox).ifPresent(id -> placements.remove(hitbox, id, around, false));
            removed++;
        }
        Reply.to(sender, Messages.get("commands.models.removed-orphan-within-blocks-models",
                "count", removed, "distance", (int) radius));
        return true;
    }

    /**
     * {@code /rp blocks}: what is defined, and how much of the pool is left.
     *
     * <p>The remaining count is the point of the command. A custom block takes
     * one of a finite number of vanilla states, and an owner should be able to
     * see how close they are to the end before a block silently fails to be
     * placeable.
     */
    private boolean blocks(CommandSender sender) {
        if (customBlocks.ids().isEmpty()) {
            Reply.to(sender, Messages.get("commands.models.no-custom-blocks-loaded-a"));
            return true;
        }
        Reply.heading(sender, Messages.get("commands.models.custom-blocks"),
                Messages.get("commands.models.block", "count", customBlocks.ids().size()));
        for (ContentId id : customBlocks.ids()) {
            customBlocks.info(id).ifPresent(block -> Reply.row(sender, id.toString(),
                    block.shape() == ai.resourcepack.engine.api.BlockInfo.Shape.CUBE
                            ? block.states().size() > 1
                            ? Messages.get("commands.models.states-hardness",
                                    "base", block.base().name().toLowerCase(Locale.ROOT), "count", block.states().size(),
                                    "hardness", block.hardness(),
                                    "tool", block.tool().map(tool -> " · " + tool).orElse(""))
                            : Messages.get("commands.models.hardness",
                                    "base", block.base().name().toLowerCase(Locale.ROOT), "hardness", block.hardness(),
                                    "tool", block.tool().map(tool -> " · " + tool).orElse(""))
                            : Messages.get("commands.models.hardness-2",
                                    "shape", block.shape().name().toLowerCase(Locale.ROOT),
                                    "existing-shaped", states.existingShaped(block).orElse(Messages.get("commands.models.none-left")),
                                    "hardness", block.hardness(),
                                    "tool", block.tool().map(tool -> " · " + tool).orElse(""))));
        }
        for (ai.resourcepack.engine.api.BlockInfo.Base base
                : ai.resourcepack.engine.api.BlockInfo.Base.values()) {
            Reply.note(sender, Messages.get("commands.models.of-states-left",
                    "base", base.name().toLowerCase(Locale.ROOT), "remaining", states.remaining(base),
                    "capacity", BlockStates.capacity(base)));
        }
        for (ai.resourcepack.engine.api.BlockInfo.Shape shape
                : ai.resourcepack.engine.api.BlockInfo.Shape.values()) {
            if (shape == ai.resourcepack.engine.api.BlockInfo.Shape.CUBE) {
                continue;
            }
            int left = states.remaining(shape, name -> {
                org.bukkit.Material material = org.bukkit.Material.matchMaterial(name);
                return material != null && material.isBlock();
            });
            Reply.note(sender, Messages.get("commands.models.left",
                    "shape", shape.name().toLowerCase(Locale.ROOT), "left", left));
        }
        return true;
    }

    private boolean entities(CommandSender sender) {
        if (creatures.ids().isEmpty()) {
            Reply.to(sender, Messages.get("commands.models.no-entities-loaded-a-pack"));
            return true;
        }
        Reply.heading(sender, Messages.get("commands.models.entities"),
                Messages.get("commands.models.kind-spawn-one-with-rp", "count", creatures.ids().size()));
        for (ContentId id : creatures.ids()) {
            Reply.row(sender, id.toString(), creatures.info(id).map(ModelCommands::describe).orElse(""));
        }
        return true;
    }

    /** "ZOMBIE - 40 hp - 1.2x - wearing mypack:golem", with the empty parts left out. */
    private static String describe(EntityInfo entity) {
        StringBuilder said = new StringBuilder(entity.type().toLowerCase(Locale.ROOT));
        if (entity.health() > 0) {
            said.append(" · ").append(trim(entity.health())).append(Messages.get("commands.models.hp"));
        }
        if (entity.scale() != 1f) {
            said.append(" · ").append(trim(entity.scale())).append("x");
        }
        entity.model().ifPresent(model -> said.append(" · ").append(model));
        return said.toString();
    }

    /** 40 rather than 40.0, since a whole number of hearts is the usual case. */
    private static String trim(double value) {
        return value == Math.rint(value)
                ? String.valueOf((long) value)
                : String.valueOf(Math.round(value * 10) / 10.0);
    }

    /**
     * {@code /rp egg <id> [player] [amount]}: a spawn egg that hatches the
     * custom mob. Giving one to somebody else needs {@code rpengine.egg.others},
     * as every {@code [player]} command does.
     */
    private boolean egg(CommandSender sender, String[] args) {
        if (args.length < 2) {
            Reply.to(sender, Messages.get("commands.models.rp-egg-id-player-amount"));
            return true;
        }
        Optional<ContentId> id = ContentId.parse(args[1]);
        if (id.isEmpty() || creatures.info(id.get()).isEmpty()) {
            Reply.to(sender, Messages.get("commands.models.no-entity-called", "name", args[1]));
            return true;
        }
        Player target = Targets.of(sender, args.length > 2 ? args[2] : null);
        if (target == null) {
            Reply.to(sender, args.length > 2
                    ? Messages.get("commands.models.nobody-called-is-online", "player", args[2])
                    : Messages.get("commands.models.name-a-player"));
            return true;
        }
        if (!Targets.permitted(sender, "egg", target)) {
            Targets.refuse(sender, "egg", Messages.get("commands.models.give-an-egg-to"));
            return true;
        }
        int amount = args.length > 3 ? Args.amount(args[3]) : 1;
        creatures.egg(id.get(), amount).ifPresent(egg -> target.getInventory().addItem(egg));
        Reply.to(sender, Messages.get("commands.models.gave-egg",
                "player", target.getName(), "count", amount, "name", args[1]));
        return true;
    }

    /**
     * {@code /rp spawn <id> [x y z [world]] [count] [level]}, or with the world
     * first ({@code [world x y z]}). From a player with no place it is where
     * they stand; from the console a place is required.
     */
    private boolean spawn(CommandSender sender, String[] args) {
        if (args.length < 2) {
            Reply.to(sender, Messages.get("commands.models.rp-spawn-id-x-y"));
            return true;
        }
        Optional<ContentId> id = ContentId.parse(args[1]);
        if (id.isEmpty() || creatures.info(id.get()).isEmpty()) {
            Reply.to(sender, Messages.get("commands.models.no-entity-called", "name", args[1]));
            return true;
        }
        Location at = null;
        int next = 2;
        if (args.length >= 5 && org.bukkit.Bukkit.getWorld(args[2]) != null && coordinates(sender, args, 3) != null) {
            at = coordinates(sender, args, 3);
            at.setWorld(org.bukkit.Bukkit.getWorld(args[2]));
            next = 6;
        } else if (args.length >= 5 && coordinates(sender, args, 2) != null) {
            at = coordinates(sender, args, 2);
            next = 5;
            if (args.length > 5 && org.bukkit.Bukkit.getWorld(args[5]) != null) {
                at.setWorld(org.bukkit.Bukkit.getWorld(args[5]));
                next = 6;
            }
        } else if (sender instanceof Entity) {
            at = ((Entity) sender).getLocation();
        } else if (sender instanceof org.bukkit.command.BlockCommandSender) {
            at = ((org.bukkit.command.BlockCommandSender) sender).getBlock().getLocation().add(0.5, 1, 0.5);
        }
        if (at == null || at.getWorld() == null) {
            Reply.to(sender, Messages.get("commands.models.from-the-console-rp-spawn"));
            return true;
        }
        int count = 1;
        int level = 0;
        try {
            if (args.length > next) {
                count = Math.max(1, Math.min(64, Integer.parseInt(args[next])));
            }
            if (args.length > next + 1) {
                level = Math.max(1, Math.min(1000, Integer.parseInt(args[next + 1])));
            }
        } catch (NumberFormatException e) {
            Reply.to(sender, Messages.get("commands.models.count-and-the-level-are"));
            return true;
        }
        String name = args[1];
        int asked = count;
        creatures.spawnAt(at, id.get(), level, count, made -> Reply.to(sender, made == 0
                ? Messages.get("commands.models.could-not-spawn-there", "name", name)
                : asked == 1
                ? Messages.get("commands.models.spawned", "name", name)
                : Messages.get("commands.models.spawned-x", "made", made, "name", name)));
        return true;
    }

    /** Three numbers (or {@code ~}, {@code ~2}) from {@code args[from]}, in the sender's world; null if not. */
    private static Location coordinates(CommandSender sender, String[] args, int from) {
        if (args.length < from + 3) {
            return null;
        }
        Location base = sender instanceof Entity ? ((Entity) sender).getLocation()
                : sender instanceof org.bukkit.command.BlockCommandSender
                ? ((org.bukkit.command.BlockCommandSender) sender).getBlock().getLocation()
                : new Location(org.bukkit.Bukkit.getWorlds().isEmpty() ? null : org.bukkit.Bukkit.getWorlds().get(0), 0, 0, 0);
        double[] out = new double[3];
        double[] origin = {base.getX(), base.getY(), base.getZ()};
        for (int i = 0; i < 3; i++) {
            String word = args[from + i];
            try {
                if (word.startsWith("~")) {
                    out[i] = origin[i] + (word.length() > 1 ? Double.parseDouble(word.substring(1)) : 0);
                } else {
                    out[i] = Double.parseDouble(word);
                }
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return new Location(base.getWorld(), out[0], out[1], out[2]);
    }
}
