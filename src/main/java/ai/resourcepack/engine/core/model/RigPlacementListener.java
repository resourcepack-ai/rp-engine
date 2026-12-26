package ai.resourcepack.engine.core.model;

import ai.resourcepack.engine.api.event.ModelBreakEvent;
import ai.resourcepack.engine.api.event.ModelInteractEvent;
import ai.resourcepack.engine.api.event.ModelPlaceEvent;
import ai.resourcepack.engine.core.Host;
import ai.resourcepack.engine.core.animation.RigMath;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Makes ResourcePack AI model items placeable. The panel gives models as
 * paper with a string custom_model_data, which vanilla can't place.
 * Right-clicking a block with one spawns a "rig" in the adjacent space:
 *
 *   - Static models: one ItemDisplay holding the item itself, block-centered,
 *     yaw snapped to the placement direction.
 *   - Animated models (see {@link RigStore}): one ItemDisplay per rig part,
 *     each showing its "&lt;model&gt;__part&lt;n&gt;" item. Moving parts store
 *     placement yaw for {@link RigAnimator}; the static remainder keeps a
 *     fixed entity yaw and is excluded from animator ticks.
 *
 * Either way an Interaction entity fills the block space as the hitbox, since
 * displays aren't clickable. It dispatches click triggers; punching otherwise
 * breaks the rig and drops the item back. Everything is PDC-tagged, so rigs
 * survive restarts as ordinary chunk-saved entities.
 */
public final class RigPlacementListener implements Listener {

    /** Prefix of the custom_model_data string carrying an animation choice. */
    static final String ANIMATION_MARKER = "rpai_anim:";

    /**
     * Prefix of the custom_model_data string carrying a size multiplier. The
     * panel writes it (see Studio's carrier-scale option); an absent marker
     * means the model's own size, which is what every stack given before this
     * existed meant and must keep meaning.
     */
    static final String SCALE_MARKER = "rpai_scale:";

    /** Studio's Bedrock slot marker, at custom_model_data strings index 1. */
    static final String BEDROCK_SLOT_MARKER = "rpai_slot_";

    /** Clamped to the same range the panel offers, since this is parsed text. */
    private static final float MIN_SCALE = 0.125f;
    private static final float MAX_SCALE = 8f;

    private final Host host;
    private final NamespacedKey modelKey;
    private final NamespacedKey partKey;
    private final NamespacedKey yawKey;
    private final NamespacedKey animationKey;
    private final NamespacedKey scaleKey;
    private final NamespacedKey displayKey;
    private final NamespacedKey displaysKey;
    private final RigStore rigs;
    private final RigAnimator animator;
    private final RigSpawn spawns;
    /**
     * The tag the content folder's own placements carry.
     *
     * <p>Both kinds of placement wear the animator's {@code model-id} key,
     * because both are animated by it. Only this listener's are studio's, and
     * an authored piece broken here would drop a paper carrier instead of the
     * item it was placed from — so the two clicks below step aside when they
     * see somebody else's.
     */
    private final NamespacedKey authoredKey;

    /** The placement's heading, on the hitbox — see the write in {@link #spawn}. */
    private final NamespacedKey placedYawKey;

    /** The source stack's Bedrock slot marker, on the hitbox. See {@link #itemWithModelData}. */
    private final NamespacedKey bedrockSlotKey;

    /**
     * The size the STACK asked for, on the hitbox when a random size made the
     * placement's differ. A broken animated rig rebuilds its item from the
     * placement, and without this the roll would stick to the item and every
     * later copy would go down at that size before rolling again.
     */
    private final NamespacedKey itemScaleKey;

    /**
     * The stack an animated rig was placed from, on the hitbox. A still model's
     * display holds its stack; a rig's displays hold parts, so without this a
     * broken rig came back as a new, unnamed paper item. See {@link PlacedItem}.
     */
    private final NamespacedKey placedItemKey;

    /**
     * What a placed copy of a pushed model does for a player.
     *
     * @param solid whether players collide with it
     * @param light the light it gives, 0 for none
     * @param seat  how far above its base a player sits, in blocks at 1x, or 0 for no seat
     */
    public record Extras(boolean solid, int light, float seat) {
        public static final Extras NONE = new Extras(false, 0, 0f);
    }

    /** What a pushed model does for a player, by its bare id; wired in at startup. */
    private java.util.function.Function<String, Extras> extras = id -> Extras.NONE;

    /** A pushed model's boxes, by its bare id, for its barriers; wired in at startup. */
    private java.util.function.Function<String, ai.resourcepack.engine.api.ModelShape> shapes =
            id -> ai.resourcepack.engine.api.ModelShape.NONE;

    /** Where a placed model's player sits; wired in at startup, null before. */
    private Seats seats;

    private final PlacedBlocks placedBlocks;

    /** How a player's placement of a pushed model varies; wired in at startup. */
    private java.util.function.Function<String, ai.resourcepack.engine.api.ModelInfo.Variation> variations =
            id -> ai.resourcepack.engine.api.ModelInfo.Variation.NONE;

    public RigPlacementListener(Host host, RigStore rigs, RigAnimator animator) {
        this.host = host;
        this.modelKey = host.key("model-id");
        this.partKey = host.key("part-index");
        this.yawKey = host.key("rig-yaw");
        this.animationKey = host.key(RigAnimator.ANIMATION_CHOICE_KEY);
        this.scaleKey = host.key(RigAnimator.SCALE_KEY);
        this.displayKey = host.key("display-uuid");
        this.displaysKey = host.key("display-uuids");
        this.rigs = rigs;
        this.animator = animator;
        this.spawns = new RigSpawn(host, animator);
        this.authoredKey = host.key("model");
        this.placedYawKey = host.key("model-yaw");
        this.bedrockSlotKey = host.key("bedrock-slot");
        this.itemScaleKey = host.key("rig-item-scale");
        this.placedItemKey = host.key("placed-item");
        this.placedBlocks = new PlacedBlocks(host.key("rig-barriers"), host.key("rig-light"), host.key("rig-placed"));
    }

    /**
     * Wires in what a pushed model does for a player (collide, light, seat),
     * its shape, and the seats it is sat on with.
     */
    public void extras(java.util.function.Function<String, Extras> extras,
            java.util.function.Function<String, ai.resourcepack.engine.api.ModelShape> shapes, Seats seats) {
        this.extras = extras == null ? id -> Extras.NONE : extras;
        this.shapes = shapes == null ? id -> ai.resourcepack.engine.api.ModelShape.NONE : shapes;
        this.seats = seats;
    }

    /** A pushed model's extras, asked by the id a stack carries and then its lower-case form. */
    private Extras extrasOf(String modelId) {
        Extras found = extras.apply(modelId);
        if (found == null || found.equals(Extras.NONE)) {
            found = extras.apply(modelId.toLowerCase(java.util.Locale.ROOT));
        }
        return found == null ? Extras.NONE : found;
    }

    /**
     * Stands up (or takes down) the barriers and the light behind one placed
     * Studio model, to match what its model asks for now.
     *
     * @param force rebuild even if nothing about the placement moved, for a
     *              push that may have redrawn the model
     */
    private void applyExtras(Interaction hitbox, boolean force) {
        org.bukkit.persistence.PersistentDataContainer data = hitbox.getPersistentDataContainer();
        if (data.has(authoredKey, PersistentDataType.STRING) || isCarriedAnchor(hitbox)) return;
        String modelId = data.get(modelKey, PersistentDataType.STRING);
        if (modelId == null || modelId.contains("__part")) return;
        Extras wanted = extrasOf(modelId);
        Float yaw = data.get(placedYawKey, PersistentDataType.FLOAT);
        Float scale = data.get(scaleKey, PersistentDataType.FLOAT);
        float size = scale == null || !(scale > 0f) ? 1f : scale;
        ai.resourcepack.engine.api.ModelShape shape = wanted.solid()
                ? shapeOf(modelId) : ai.resourcepack.engine.api.ModelShape.NONE;
        placedBlocks.apply(hitbox, wanted.solid(), wanted.light(), shape, yaw == null ? 0f : yaw, size, force);
    }

    private ai.resourcepack.engine.api.ModelShape shapeOf(String modelId) {
        ai.resourcepack.engine.api.ModelShape shape = shapes.apply(modelId);
        if (shape == null || shape.isEmpty()) {
            shape = shapes.apply(modelId.toLowerCase(java.util.Locale.ROOT));
        }
        return shape == null ? ai.resourcepack.engine.api.ModelShape.NONE : shape;
    }

    /**
     * Every placed Studio model in a loaded chunk, brought in line with its
     * model after a push: a model ticked solid in Studio becomes solid where it
     * already stands, and one unticked stops being.
     */
    public void refreshExtras() {
        if (machinesPlugin != null) {
            ai.resourcepack.engine.core.Regions.loaded(machinesPlugin, Interaction.class, hitbox -> applyExtras(hitbox, true));
        }
    }

    private org.bukkit.plugin.Plugin machinesPlugin;
    private PieceFurnaces furnaces;
    private PieceBrewers brewers;

    /** What a pushed model works as, by its bare id: a furnace kind, a station, or null. */
    private java.util.function.Function<String, String> behaviours = id -> null;

    public void behaviours(java.util.function.Function<String, String> behaviours) {
        this.behaviours = behaviours == null ? id -> null : behaviours;
    }

    /** Where a pushed model that is a furnace or brewing stand runs. */
    public void machines(org.bukkit.plugin.Plugin plugin, PieceFurnaces furnaces, PieceBrewers brewers) {
        this.machinesPlugin = plugin;
        this.furnaces = furnaces;
        this.brewers = brewers;
        furnaces.finder(block -> studioHitboxAt(block).flatMap(this::furnaceOf));
        brewers.finder(block -> studioHitboxAt(block).flatMap(this::brewerOf));
    }

    /** Pushed models already standing in a loaded chunk, at startup and after a push. */
    public void adoptMachines() {
        if (machinesPlugin != null) {
            ai.resourcepack.engine.core.Regions.loaded(machinesPlugin, Interaction.class, this::adoptMachine);
        }
    }

    private void adoptMachine(Interaction hitbox) {
        furnaceOf(hitbox).ifPresent(found -> furnaces.adopt(found.anchor(), found.spec(), found.piece(), found.title()));
        brewerOf(hitbox).ifPresent(found -> brewers.adopt(found.anchor(), found.spec(), found.piece(), found.title()));
    }

    private java.util.Optional<Interaction> studioHitboxAt(Block block) {
        for (Entity entity : block.getWorld().getNearbyEntities(block.getLocation().add(0.5, 0.5, 0.5), 0.6, 0.6, 0.6,
                found -> found instanceof Interaction && found.getLocation().getBlock().equals(block))) {
            if (entity.getPersistentDataContainer().has(modelKey, PersistentDataType.STRING)
                    && !entity.getPersistentDataContainer().has(authoredKey, PersistentDataType.STRING)) {
                return java.util.Optional.of((Interaction) entity);
            }
        }
        return java.util.Optional.empty();
    }

    private static ai.resourcepack.engine.api.ContentId studioId(String modelId) {
        return ai.resourcepack.engine.api.ContentId.of("studio", modelId.toLowerCase(java.util.Locale.ROOT)).orElse(null);
    }

    private String behaviourOf(Interaction hitbox) {
        if (hitbox.getPersistentDataContainer().has(authoredKey, PersistentDataType.STRING)) return null;
        String modelId = hitbox.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING);
        return modelId == null ? null : behaviours.apply(modelId);
    }

    private static ai.resourcepack.engine.api.ModelInfo.Furnace furnaceSpec(String behaviour) {
        if (behaviour == null) return null;
        try {
            return ai.resourcepack.engine.api.ModelInfo.Furnace.of(ai.resourcepack.engine.api.ModelInfo.Furnace.Kind
                    .valueOf(behaviour.toUpperCase(java.util.Locale.ROOT)), null, null);
        } catch (IllegalArgumentException notAFurnace) {
            return null;
        }
    }

    private static ai.resourcepack.engine.api.ModelInfo.Station stationSpec(String behaviour) {
        if (behaviour == null) return null;
        try {
            return ai.resourcepack.engine.api.ModelInfo.Station.valueOf(behaviour.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException notAStation) {
            return null;
        }
    }

    private java.util.Optional<PieceMachines.Found<ai.resourcepack.engine.api.ModelInfo.Furnace>> furnaceOf(Interaction hitbox) {
        ai.resourcepack.engine.api.ModelInfo.Furnace spec = furnaceSpec(behaviourOf(hitbox));
        if (spec == null) return java.util.Optional.empty();
        String modelId = hitbox.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING);
        return java.util.Optional.of(new PieceMachines.Found<>(new PieceMachines.HitboxAnchor(hitbox), spec,
                studioId(modelId), spec.kind().title()));
    }

    private java.util.Optional<PieceMachines.Found<ai.resourcepack.engine.api.ContentId>> brewerOf(Interaction hitbox) {
        if (stationSpec(behaviourOf(hitbox)) != ai.resourcepack.engine.api.ModelInfo.Station.BREWING_STAND) {
            return java.util.Optional.empty();
        }
        String modelId = hitbox.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING);
        return java.util.Optional.of(new PieceMachines.Found<>(new PieceMachines.HitboxAnchor(hitbox), null,
                studioId(modelId), ai.resourcepack.engine.api.ModelInfo.Station.BREWING_STAND.title()));
    }

    /** Opens what a pushed model works as. @return whether it works as anything */
    private boolean useMachine(Player player, Interaction hitbox) {
        String behaviour = behaviourOf(hitbox);
        if (behaviour == null || furnaces == null) return false;
        java.util.Optional<PieceMachines.Found<ai.resourcepack.engine.api.ModelInfo.Furnace>> furnace = furnaceOf(hitbox);
        if (furnace.isPresent()) {
            PieceMachines.Found<ai.resourcepack.engine.api.ModelInfo.Furnace> found = furnace.get();
            furnaces.open(player, found.anchor(), found.spec(), found.piece(), found.title());
            return true;
        }
        java.util.Optional<PieceMachines.Found<ai.resourcepack.engine.api.ContentId>> brewer = brewerOf(hitbox);
        if (brewer.isPresent()) {
            PieceMachines.Found<ai.resourcepack.engine.api.ContentId> found = brewer.get();
            brewers.open(player, found.anchor(), found.spec(), found.piece(), found.title());
            return true;
        }
        ai.resourcepack.engine.api.ModelInfo.Station station = stationSpec(behaviour);
        if (station == null) return false;
        StationScreens.open(player, station, hitbox.getLocation(), station.title());
        return true;
    }

    @EventHandler
    public void onMachinesLoad(org.bukkit.event.world.EntitiesLoadEvent event) {
        for (Entity entity : event.getEntities()) {
            if (!(entity instanceof Interaction)) continue;
            // A setting changed while this chunk was away reaches it as it
            // comes back. Nothing is done when nothing about it moved.
            applyExtras((Interaction) entity, false);
            if (furnaces != null) adoptMachine((Interaction) entity);
        }
    }

    @EventHandler
    public void onMachinesUnload(org.bukkit.event.world.EntitiesUnloadEvent event) {
        if (furnaces == null) return;
        for (Entity entity : event.getEntities()) {
            if (entity instanceof Interaction && behaviourOf((Interaction) entity) != null) {
                PieceMachines.Anchor anchor = new PieceMachines.HitboxAnchor((Interaction) entity);
                furnaces.unload(anchor);
                brewers.unload(anchor);
            }
        }
    }

    /** Where a pushed model's random turn and size come from, by its bare id. */
    public void variations(java.util.function.Function<String, ai.resourcepack.engine.api.ModelInfo.Variation> variations) {
        this.variations = variations == null
                ? id -> ai.resourcepack.engine.api.ModelInfo.Variation.NONE
                : variations;
    }

    /** The model id a panel-given item carries, or null if it's not one of ours. */
    private static String modelIdOf(ItemStack item) {
        List<String> strings = customModelStrings(item);
        return strings.isEmpty() ? null : strings.get(0);
    }

    /**
     * The animation a panel-given item asks for, or null. Several animations
     * can claim one trigger and only one may run, so the panel writes the
     * choice onto the stack as a "rpai_anim:&lt;name&gt;" custom_model_data
     * string. Only index 0 drives the model select, so it can't affect
     * rendering.
     */
    static String animationOf(ItemStack item) {
        for (String value : customModelStrings(item)) {
            if (value != null && value.startsWith(ANIMATION_MARKER)) {
                String name = value.substring(ANIMATION_MARKER.length());
                return name.isEmpty() ? null : name;
            }
        }
        return null;
    }

    /**
     * The size multiplier a panel-given item asks for, or 1. Unparseable and
     * out-of-range values fall back to the model's own size rather than
     * refusing the placement: the stack is otherwise valid, and a rig that
     * does not appear is a worse answer than one that appears as built.
     */
    static float scaleOf(ItemStack item) {
        for (String value : customModelStrings(item)) {
            if (value == null || !value.startsWith(SCALE_MARKER)) continue;
            try {
                float parsed = Float.parseFloat(value.substring(SCALE_MARKER.length()));
                if (!Float.isFinite(parsed) || parsed <= 0f) return 1f;
                return Math.max(MIN_SCALE, Math.min(MAX_SCALE, parsed));
            } catch (NumberFormatException ignored) {
                return 1f;
            }
        }
        return 1f;
    }

    private static List<String> customModelStrings(ItemStack item) {
        if (item == null || item.getType() != Material.PAPER || !item.hasItemMeta()) return Collections.emptyList();
        return tags.read(item);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(PlayerInteractEvent event) {
        // Offhand fires a second, redundant event for the same click.
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) return;
        ItemStack item = event.getItem();
        String modelId = modelIdOf(item);
        if (modelId == null) return;
        // Part items shouldn't be placeable on their own (a player could
        // fish one out of the creative inventory or a broken rig edge case).
        if (modelId.contains("__part")) return;

        Player player = event.getPlayer();
        Block clicked = event.getClickedBlock();
        if (clicked == null) return;
        // Chests/doors/etc. keep their vanilla click behavior unless the
        // player sneaks - same rule as placing an ordinary block.
        if (clicked.getType().isInteractable() && !player.isSneaking()) return;

        // Ours from here on: never also run the vanilla use.
        event.setCancelled(true);

        Block target = clicked.getRelative(event.getBlockFace());
        if (!target.getType().isAir()) return;
        if (findRig(target) != null) return;

        // Everything above is "can a rig physically go here". Whether one is
        // allowed to is not ours to decide - see ModelPlaceEvent.
        // A studio model has a slug rather than a content id, so it is
        // announced under the namespace it came from — which is true, reads
        // correctly in a listener, and cannot collide with a content pack.
        ModelPlaceEvent ask = new ModelPlaceEvent(player,
                ai.resourcepack.engine.api.ContentId.of("studio", modelId.toLowerCase(java.util.Locale.ROOT))
                        .orElse(null), target, item);
        Bukkit.getPluginManager().callEvent(ask);
        if (ask.isCancelled()) return;

        // Nearest cardinal, so the model fronts the player like a placed
        // furnace would — and then the model's own random turn and size, when
        // Studio gave it one, rolled once and stored like any other placement.
        ai.resourcepack.engine.api.ModelInfo.Variation variation = variation(modelId);
        java.util.concurrent.ThreadLocalRandom roll = java.util.concurrent.ThreadLocalRandom.current();
        float yaw = variation.yaw(Math.round(player.getLocation().getYaw() / 90f) * 90f, roll.nextDouble());
        float stackScale = scaleOf(item);
        float scale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, stackScale * variation.scale(roll.nextDouble())));

        // The stack's choice becomes the placement's, stored on the entities
        // so it survives restarts and two copies of one model can stand side
        // by side playing different animations.
        Interaction placed = spawn(target, modelId, item, yaw, animationOf(item), scale, player);
        if (scale != stackScale) {
            placed.getPersistentDataContainer().set(itemScaleKey, PersistentDataType.FLOAT, stackScale);
        }
        Bukkit.getPluginManager().callEvent(new ai.resourcepack.engine.api.event.ModelPlacedEvent(
                player, ask.model(), placement(placed), item));

        if (player.getGameMode() != GameMode.CREATIVE) {
            item.setAmount(item.getAmount() - 1);
        }
        player.swingMainHand();
    }

    /**
     * A pushed model's random turn and size. Asked by the id the stack
     * carries and, failing that, its lower-case form, since a push names a
     * model by slug and a stack written by hand may not match its case.
     */
    private ai.resourcepack.engine.api.ModelInfo.Variation variation(String modelId) {
        ai.resourcepack.engine.api.ModelInfo.Variation found = variations.apply(modelId);
        if (found == null || found.isNone()) {
            found = variations.apply(modelId.toLowerCase(java.util.Locale.ROOT));
        }
        return found == null ? ai.resourcepack.engine.api.ModelInfo.Variation.NONE : found;
    }

    /**
     * Puts a rig into a block space and returns its hitbox.
     *
     * <p>The shared half of placing a model: the entities, their persistent
     * data, the Bedrock mirror and the place trigger. Everything ABOVE it
     * differs by who asked - a player click has an item to take and an event to
     * ask first, a call from code has neither - so those stay with their
     * callers and this stays the one description of what a placed rig is.
     *
     * @return the hitbox that anchors the new rig.
     */
    Interaction spawn(Block target, String modelId, ItemStack sourceItem, float yaw,
            String animation, float scale, Player placer) {
        RigStore.Rig rig = rigs.get(modelId);
        boolean animated = rig != null && rig.parts != null && !rig.parts.isEmpty();
        List<String> displayIds =
            animated
                ? spawnAnimatedRig(target, modelId, rig, yaw, animation, scale)
                : Collections.singletonList(
                    spawnStaticDisplay(target, modelId, sourceItem, yaw, scale).getUniqueId().toString());

        World world = target.getWorld();
        // Interaction hitboxes anchor at their feet, not their center.
        Location base = target.getLocation().add(0.5, 0.0, 0.5);
        Interaction hitbox = ai.resourcepack.engine.core.version.Spawning.spawn(world, base, Interaction.class, i -> {
            // The hitbox grows with the rig. Without this a 4x statue is only
            // punchable in the one block it was placed in, so most of what you
            // can see cannot be broken or right-clicked — and the part you can
            // hit is buried inside it.
            i.setInteractionWidth(scale);
            i.setInteractionHeight(scale);
            i.setResponsive(true);
            i.getPersistentDataContainer().set(modelKey, PersistentDataType.STRING, modelId);
            i.getPersistentDataContainer().set(displaysKey, PersistentDataType.STRING, String.join(",", displayIds));
            // On the HITBOX as well as on the parts. Vehicle collision reads
            // the model's own boxes and has to turn them the way the placement
            // is turned, and the hitbox is the only entity it looks at — see
            // ModelObstacles.Sensor.yawOf, which recovers this the slow way for
            // anything placed before it was written here.
            i.getPersistentDataContainer().set(placedYawKey, PersistentDataType.FLOAT, yaw);
            if (scale != 1f) i.getPersistentDataContainer().set(scaleKey, PersistentDataType.FLOAT, scale);
            // Set here rather than after spawn: the place trigger fires below
            // and resolves the choice off this container.
            if (animation != null) {
                i.getPersistentDataContainer().set(animationKey, PersistentDataType.STRING, animation);
            }
            // The stack's Bedrock slot marker, so a broken animated rig gives
            // back an item Geyser still maps. See itemWithModelData.
            String slot = sourceItem == null ? null : bedrockSlotOf(sourceItem);
            if (slot != null) i.getPersistentDataContainer().set(bedrockSlotKey, PersistentDataType.STRING, slot);
            // A rig's displays hold parts, so the stack itself is kept here
            // for the break to give back, name and all.
            if (animated) PlacedItem.keep(i.getPersistentDataContainer(), placedItemKey, sourceItem);
        });
        animator.track(hitbox);
        // Before the trigger, so the place animation reaches the Bedrock copy.
        bedrock.rigPlaced(hitbox, modelId);
        animator.trigger(hitbox, RigAnimations.TRIGGER_PLACE, placer);
        applyExtras(hitbox, true);
        return hitbox;
    }

    /**
     * Rebuilds one placed Studio model's barriers and light where it now
     * stands; wired to {@code /rp adjust}, which can turn and resize it.
     */
    public void refreshSolid(Interaction hitbox) {
        applyExtras(hitbox, true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onUse(PlayerInteractAtEntityEvent event) {
        if (!(event.getRightClicked() instanceof Interaction)) return;
        Interaction hitbox = (Interaction) event.getRightClicked();
        if (hitbox.getPersistentDataContainer().has(authoredKey, PersistentDataType.STRING)) return;
        String modelId = hitbox.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING);
        if (modelId == null) return;
        if (isCarriedAnchor(hitbox)) {
            event.setCancelled(true);
            return;
        }
        // Bukkit fires this once per hand; the event is announced once.
        if (event.getHand() != EquipmentSlot.HAND) {
            if (animator.hasTrigger(modelId, RigAnimations.TRIGGER_RIGHT_CLICK)) event.setCancelled(true);
            return;
        }
        // The same event a content-folder piece fires, so a plugin listening
        // for clicks on placed models hears about a Studio model too. It used
        // to fire for those only, which left a plugin built on Studio models
        // matching Interaction entities by hand.
        ModelInteractEvent clicked = new ModelInteractEvent(event.getPlayer(),
                ai.resourcepack.engine.api.ContentId.of("studio", modelId.toLowerCase(java.util.Locale.ROOT))
                        .orElse(null),
                hitbox, placement(hitbox), event.getClickedPosition());
        Bukkit.getPluginManager().callEvent(clicked);
        // A machine that is also a seat opens on a plain click and sits on a
        // sneaking one, as a content folder's piece does.
        boolean sitInstead = event.getPlayer().isSneaking() && extrasOf(modelId).seat() > 0f;
        if (!clicked.isCancelled() && !sitInstead && useMachine(event.getPlayer(), hitbox)) {
            event.setCancelled(true);
            return;
        }
        if (clicked.isCancelled()) return;
        // A right-click animation gets the click before sitting does, as on a
        // content folder's piece: shift-right-click still sits.
        boolean animates = animator.hasTrigger(modelId, RigAnimations.TRIGGER_RIGHT_CLICK);
        if (animates && !event.getPlayer().isSneaking()) {
            event.setCancelled(true);
            animator.trigger(hitbox, RigAnimations.TRIGGER_RIGHT_CLICK, event.getPlayer());
            return;
        }
        Extras extra = extrasOf(modelId);
        if (extra.seat() > 0f && seats != null) {
            event.setCancelled(true);
            seats.sit(event.getPlayer(), seatOf(hitbox, extra.seat()), placement(hitbox));
            return;
        }
        if (!animates) return;
        event.setCancelled(true);
        animator.trigger(hitbox, RigAnimations.TRIGGER_RIGHT_CLICK, event.getPlayer());
    }

    /**
     * Where a player sits on a placed Studio model: over its anchor, {@code seat}
     * blocks up at 1x, scaled with the placement, facing the way the model's
     * front does. A placement fronts the player who put it down, so the sitter
     * faces back the way they were looking.
     */
    private Location seatOf(Interaction hitbox, float seat) {
        Float yaw = hitbox.getPersistentDataContainer().get(placedYawKey, PersistentDataType.FLOAT);
        Float scale = hitbox.getPersistentDataContainer().get(scaleKey, PersistentDataType.FLOAT);
        float size = scale == null || !(scale > 0f) ? 1f : scale;
        Location at = hitbox.getLocation().add(0, seat * size, 0);
        at.setYaw((yaw == null ? 0f : yaw) + 180f);
        at.setPitch(0f);
        return at;
    }

    private ItemDisplay spawnStaticDisplay(Block target, String modelId, ItemStack sourceItem, float yaw, float scale) {
        ItemStack displayItem = sourceItem.clone();
        displayItem.setAmount(1);
        // Item displays render the model centered on the entity position,
        // so block-center puts a 16px cube exactly in the block space.
        Location center = target.getLocation().add(0.5, 0.5, 0.5);
        center.setYaw(yaw);
        return ai.resourcepack.engine.core.version.Spawning.spawn(target.getWorld(), center, ItemDisplay.class, d -> {
            d.setItemStack(displayItem);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.getPersistentDataContainer().set(modelKey, PersistentDataType.STRING, modelId);
            if (scale != 1f) {
                d.getPersistentDataContainer().set(scaleKey, PersistentDataType.FLOAT, scale);
                d.setTransformation(RigMath.scaledTransformation(scale));
            }
        });
    }

    /**
     * The studio half of placing a rig: paper parts wearing a
     * {@code custom_model_data} string. Everything that is not the part item
     * is {@link RigSpawn}, which the content folder's own placement shares.
     */
    private List<String> spawnAnimatedRig(Block target, String modelId, RigStore.Rig rig, float yaw, String animation, float scale) {
        return spawns.parts(target, modelId, rig, yaw, animation, scale,
                        part -> itemWithModelData(part.item))
                .stream().map(display -> display.getUniqueId().toString()).toList();
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Interaction)) return;
        Interaction hitbox = (Interaction) event.getEntity();
        if (hitbox.getPersistentDataContainer().has(authoredKey, PersistentDataType.STRING)) return;
        String modelId = hitbox.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING);
        if (modelId == null) return;
        event.setCancelled(true);
        if (isCarriedAnchor(hitbox)) return;
        if (!(event.getDamager() instanceof Player)) return;
        Player player = (Player) event.getDamager();

        // A left-click trigger consumes the hit permanently: choosing it makes
        // the placement an unbreakable prop rather than overloading punch.
        if (animator.hasTrigger(modelId, RigAnimations.TRIGGER_LEFT_CLICK)) {
            animator.trigger(hitbox, RigAnimations.TRIGGER_LEFT_CLICK, player);
            return;
        }

        // Same question the place path asks, from the other end: a rig is
        // entities, so taking one apart fires none of the events breaking a
        // block would, and nothing could refuse it.
        ModelBreakEvent ask = new ModelBreakEvent(
                ai.resourcepack.engine.api.ContentId.of("studio", modelId.toLowerCase(java.util.Locale.ROOT))
                        .orElse(null),
                hitbox, placement(hitbox), hitbox.getLocation(), player,
                player.getGameMode() != GameMode.CREATIVE);
        Bukkit.getPluginManager().callEvent(ask);
        if (ask.isCancelled()) return;

        breakRig(hitbox, modelId, ask.isDropItem());
    }

    /**
     * Whether {@code hitbox} is a carried rig's anchor (a vehicle's, or an emote
     * prop's) rather than a placed model's hitbox. {@link RigCarrier} gives the
     * anchor the model id too and makes it zero-sized so no client can click it,
     * but a forged packet still names it: a bot punching the sleds in a race
     * removed their anchors and dropped an item of the sled's art for each one,
     * and the event it fired had no model to name. A placed rig's hitbox is
     * never smaller than its scale.
     */
    static boolean isCarriedAnchor(Interaction hitbox) {
        return hitbox.getInteractionWidth() <= 0f || hitbox.getInteractionHeight() <= 0f;
    }

    /**
     * Takes a rig apart, with no event and no opinion about who asked.
     *
     * <p>The shared half of breaking a model, for the same reason
     * {@link #spawn} is shared: a punch has an event to ask and a game mode to
     * read, a call from code has its own answer to both.
     */
    void breakRig(Interaction hitbox, String modelId, boolean dropItem) {
        if (furnaces != null) {
            PieceMachines.Anchor anchor = new PieceMachines.HitboxAnchor(hitbox);
            Location spillAt = hitbox.getLocation().add(0, 0.5, 0);
            List<ItemStack> inside = new java.util.ArrayList<>();
            if (furnaces.holdsAnything(anchor) || furnaceSpec(behaviours.apply(modelId)) != null) {
                inside.addAll(furnaces.removed(anchor));
            }
            if (brewers.holdsAnything(anchor)
                    || stationSpec(behaviours.apply(modelId)) == ai.resourcepack.engine.api.ModelInfo.Station.BREWING_STAND) {
                inside.addAll(brewers.removed(anchor));
            }
            for (ItemStack stack : inside) {
                hitbox.getWorld().dropItemNaturally(spillAt, stack);
            }
        }
        // The exact item it was placed from: a static display holds it, and an
        // animated rig, whose displays hold part items, keeps it on the hitbox.
        // Only a rig placed before that was kept is rebuilt from its model id.
        ItemStack drop = null;
        for (String raw : displayIdsOf(hitbox)) {
            Entity display;
            try {
                display = Bukkit.getEntity(UUID.fromString(raw));
            } catch (IllegalArgumentException e) {
                continue;
            }
            if (!(display instanceof ItemDisplay)) continue;
            animator.untrack(display.getUniqueId());
            if (drop == null && !display.getPersistentDataContainer().has(partKey, PersistentDataType.INTEGER)) {
                ItemStack held = ((ItemDisplay) display).getItemStack();
                if (held != null && held.getType() != Material.AIR) {
                    drop = held.clone();
                    drop.setAmount(1);
                }
            }
            // A bone's hitbox rides the display as a passenger, and removing
            // a vehicle only dismounts it: without this an invisible hitbox
            // stays where the model stood.
            animator.bones().detach((ItemDisplay) display);
            display.remove();
        }
        if (drop == null) drop = PlacedItem.read(hitbox.getPersistentDataContainer(), placedItemKey);
        // The rebuild has to carry the animation choice, or breaking and
        // replacing a model resets it to the rig's first animation.
        String animation = hitbox.getPersistentDataContainer().get(animationKey, PersistentDataType.STRING);
        // The stack's own size, not the placement's: a random size is the
        // placement's and goes back to being rolled.
        Float itemScale = hitbox.getPersistentDataContainer().get(itemScaleKey, PersistentDataType.FLOAT);
        Float placedScale = itemScale != null
                ? itemScale
                : hitbox.getPersistentDataContainer().get(scaleKey, PersistentDataType.FLOAT);
        float scale = placedScale != null ? placedScale : 1f;
        String slot = hitbox.getPersistentDataContainer().get(bedrockSlotKey, PersistentDataType.STRING);
        Location where = hitbox.getLocation().add(0, 0.5, 0);
        World world = hitbox.getWorld();
        animator.untrackHitbox(hitbox.getUniqueId());
        bedrock.rigRemoved(hitbox.getUniqueId());
        placedBlocks.clear(hitbox);
        hitbox.remove();

        if (!dropItem) return;
        world.dropItemNaturally(where, drop != null ? drop : carrierItem(modelId, slot, animation, scale));
    }

    /**
     * The item a model is given as, rebuilt from its id for a rig placed before
     * its own stack was kept: the tags of {@link #itemWithModelData} and the
     * name Studio gives it, so it reads as the model and not as "Paper".
     */
    static ItemStack carrierItem(String modelId, String bedrockSlot, String animation, float scale) {
        return tags.carrier(tagsOf(modelId, bedrockSlot, animation, scale), carrierName(modelId));
    }

    /**
     * A model id as the name Studio gives its item: "claw_machine" is
     * "Claw Machine". The same rule as Studio's, so a rebuilt item and a given
     * one carry the same name.
     */
    static String carrierName(String modelId) {
        StringBuilder name = new StringBuilder();
        for (String word : (modelId == null ? "" : modelId).split("[_\\s]+")) {
            if (word.isEmpty()) continue;
            if (name.length() > 0) name.append(' ');
            name.append(word.substring(0, 1).toUpperCase(java.util.Locale.ROOT)).append(word.substring(1));
        }
        return name.toString();
    }

    /** Who to tell when a rig comes or goes, for players the displays do not reach. */
    private ai.resourcepack.engine.core.distribution.BedrockSupport bedrock =
        ai.resourcepack.engine.core.distribution.BedrockSupport.NONE;

    public void bedrock(ai.resourcepack.engine.core.distribution.BedrockSupport bedrock) {
        this.bedrock = bedrock == null ? ai.resourcepack.engine.core.distribution.BedrockSupport.NONE : bedrock;
    }

    /** The "rpai_slot_<n>" marker on a panel-given stack, or null. */
    static String bedrockSlotOf(ItemStack item) {
        for (String value : customModelStrings(item)) {
            if (value != null && value.startsWith(BEDROCK_SLOT_MARKER)) return value;
        }
        return null;
    }

    /** The handle an event carries. Set by the library at startup; see RigAnimator. */
    private java.util.function.Function<Interaction, ai.resourcepack.engine.api.Placement> placements;

    public void placements(java.util.function.Function<Interaction, ai.resourcepack.engine.api.Placement> placements) {
        this.placements = placements;
    }

    private ai.resourcepack.engine.api.Placement placement(Interaction hitbox) {
        return placements == null ? null : placements.apply(hitbox);
    }

    private List<String> displayIdsOf(Interaction hitbox) {
        String joined = hitbox.getPersistentDataContainer().get(displaysKey, PersistentDataType.STRING);
        // Rigs placed by the pre-animation plugin build stored a single id
        // under the old key.
        if (joined == null) joined = hitbox.getPersistentDataContainer().get(displayKey, PersistentDataType.STRING);
        if (joined == null || joined.isEmpty()) return Collections.emptyList();
        List<String> ids = new ArrayList<>();
        Collections.addAll(ids, joined.split(","));
        return ids;
    }

    static ItemStack itemWithModelData(String modelData) {
        return itemWithModelData(modelData, null, null, 1f);
    }

    static ItemStack itemWithModelData(String modelData, String animation, float scale) {
        return itemWithModelData(modelData, null, animation, scale);
    }

    /**
     * @param bedrockSlot the "rpai_slot_&lt;n&gt;" marker the stack was placed
     *                    from, or null. It goes back at index 1, which is the
     *                    index Geyser's item mapping matches on; without it a
     *                    Bedrock player who breaks an animated model picks up
     *                    plain paper. Only the placement knows it: the number
     *                    is studio's, and nothing here can derive it.
     */
    static ItemStack itemWithModelData(String modelData, String bedrockSlot, String animation, float scale) {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            // Where these end up is the server's version, not this method's
            // business — see RigTags.
            tags.write(meta, tagsOf(modelData, bedrockSlot, animation, scale));
            item.setItemMeta(meta);
        }
        return item;
    }

    /** The tags a model's item carries, in the order Studio's own give writes them. */
    private static List<String> tagsOf(String modelData, String bedrockSlot, String animation, float scale) {
        List<String> values = new ArrayList<>(4);
        values.add(modelData);
        if (bedrockSlot != null) values.add(bedrockSlot);
        // The animation marker is found by prefix, not position, so it
        // survives with or without the slot before it.
        if (animation != null) values.add(ANIMATION_MARKER + animation);
        // And the size, for the same reason: breaking a 4x statue and
        // putting it back down must not quietly return it to 1x.
        if (scale != 1f) values.add(SCALE_MARKER + trimFloat(scale));
        return values;
    }

    /**
     * Where a part item's tags live on this server.
     *
     * <p>Static because both readers and the writer above are, and they are
     * static because they are reached from the animator and the emote
     * director as well as from here. Starts inert so that a stack inspected
     * before the plugin has resolved its compatibility answers "no tags"
     * rather than throwing.
     */
    private static volatile RigTags tags = RigTags.NONE;

    /** Set from the plugin once the server's version is known. */
    public static void tags(RigTags resolved) {
        if (resolved != null) {
            tags = resolved;
        }
    }

    /** "2.0" reads as 2 on the item; the panel writes whole numbers where it can. */
    private static String trimFloat(float value) {
        if (value == Math.rint(value)) return String.valueOf((long) value);
        return String.valueOf(value);
    }

    /** An existing rig hitbox occupying this block space, if any. */
    Interaction findRig(Block block) {
        Location center = block.getLocation().add(0.5, 0.5, 0.5);
        for (Entity e : block.getWorld().getNearbyEntities(center, 0.45, 0.55, 0.45)) {
            if (e instanceof Interaction && e.getPersistentDataContainer().has(modelKey, PersistentDataType.STRING)) {
                return (Interaction) e;
            }
        }
        return null;
    }
}
