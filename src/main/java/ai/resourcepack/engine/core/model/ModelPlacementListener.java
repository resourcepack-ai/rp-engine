package ai.resourcepack.engine.core.model;

import ai.resourcepack.engine.core.Chat;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.Regions;
import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.Items;
import ai.resourcepack.engine.api.ModelInfo;
import ai.resourcepack.engine.api.event.ModelBreakEvent;
import ai.resourcepack.engine.api.event.ModelInteractEvent;
import ai.resourcepack.engine.api.event.ModelPlaceEvent;
import ai.resourcepack.engine.core.Host;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Makes placed model model, breakable, and able to survive a restart.
 *
 * <p>A placed piece is two entities. An {@link ItemDisplay} is what you see; an
 * {@link Interaction} is what you can hit, because a display entity cannot be
 * clicked or collided with at all. Both are tagged in persistent data, so a
 * piece is an ordinary chunk-saved entity and needs no file of its own and no
 * loading step — the world already remembers where everything is.
 *
 * <p>Solid placed model also gets a barrier block at its anchor, which is the only
 * way a display entity can stop anybody walking through it.
 *
 * <p>The key is namespaced by the plugin, which is the concrete reason this
 * plugin can never be renamed: every piece standing in somebody's world is
 * keyed to it.
 */
public final class ModelPlacementListener implements Listener {

    private final Plugin plugin;
    private final Items items;
    private final Seats seats;
    private final NamespacedKey idKey;
    private final NamespacedKey displayKey;
    private final NamespacedKey solidKey;
    /**
     * Whether this placement put a light block down.
     *
     * <p>Recorded rather than inferred from the block being a light, for the
     * same reason the barrier is: a display entity does not collide, so a
     * player can put their OWN light block in the space a model occupies, and
     * breaking the model would then delete it.
     */
    private final NamespacedKey lightKey;

    /**
     * The rig half, which a piece uses only if its model has keyframes in it.
     *
     * <p>These are the animator's own keys rather than this listener's,
     * because they are read by the animator: a placed rig is found, posed and
     * triggered by exactly the same code whether it came out of a content
     * folder or off a studio push. That is the whole point of building it this
     * way, and it is why an authored piece is not a second animation system.
     */
    private final RigStore rigs;
    private final RigAnimator animator;
    private final RigSpawn spawns;
    private final NamespacedKey rigModelKey;
    private final NamespacedKey displaysKey;
    private final NamespacedKey partKey;

    /** The placement's heading, on the hitbox — see the write in {@code place}. */
    private final NamespacedKey placedYawKey;
    /** How much bigger than its definition a plugin put it down; absent is 1. */
    private final NamespacedKey placedScaleKey;
    /** Where {@code /rp adjust} moved the picture to, and how far it turned it; see ModelAdjust. */
    private final NamespacedKey offsetKey;
    private final NamespacedKey turnedKey;

    /** Wired in at startup, so a piece that grows keeps where it was moved to. */
    private ModelAdjust adjust;

    /** The barriers through a {@code solid: shape} piece. Null until wired, and then only the anchor is solid. */
    private SolidCells solidCells;

    public void solidCells(SolidCells solidCells) {
        this.solidCells = solidCells;
    }

    public void adjust(ModelAdjust adjust) {
        this.adjust = adjust;
    }

    private volatile Map<ContentId, ModelInfo> model = Map.of();

    public ModelPlacementListener(Plugin plugin, Items items, Seats seats,
                                  Host host, RigStore rigs, RigAnimator animator) {
        this.plugin = plugin;
        this.items = items;
        this.seats = seats;
        this.idKey = new NamespacedKey(plugin, "model");
        this.displayKey = new NamespacedKey(plugin, "model-display");
        this.solidKey = new NamespacedKey(plugin, "model-solid");
        this.lightKey = new NamespacedKey(plugin, "model-light");
        this.stateKey = new NamespacedKey(plugin, "model-state");
        this.placedAtKey = new NamespacedKey(plugin, "model-placed");
        this.placedItemKey = new NamespacedKey(plugin, "placed-item");
        this.rigs = rigs;
        this.animator = animator;
        this.spawns = new RigSpawn(host, animator);
        this.rigModelKey = host.key("model-id");
        this.displaysKey = host.key("display-uuids");
        this.partKey = host.key("part-index");
        this.placedYawKey = host.key("model-yaw");
        this.placedScaleKey = host.key(RigAnimator.SCALE_KEY);
        this.offsetKey = host.key(ModelAdjust.OFFSET_KEY);
        this.turnedKey = host.key(ModelAdjust.TURNED_KEY);
        this.brewers = new PieceBrewers(plugin);
        this.furnaces = new PieceFurnaces(plugin, items);
        furnaces.onLit(this::litChanged);
        furnaces.yaws(anchor -> anchor.hitbox() == null ? 0f : yawOf(anchor.hitbox()));
        furnaces.finder(block -> hitboxAt(block).flatMap(this::furnaceAt));
        brewers.finder(block -> hitboxAt(block).flatMap(this::brewerAt));
    }

    private float yawOf(Interaction hitbox) {
        Float stored = hitbox.getPersistentDataContainer().get(placedYawKey, PersistentDataType.FLOAT);
        return stored != null ? stored : hitbox.getLocation().getYaw();
    }

    private static PieceMachines.Anchor anchorOf(Interaction hitbox) {
        return new PieceMachines.HitboxAnchor(hitbox);
    }

    /** The hitbox of a piece standing in {@code block}, for a hopper beside it. */
    private Optional<Interaction> hitboxAt(Block block) {
        for (Entity entity : block.getWorld().getNearbyEntities(block.getLocation().add(0.5, 0.5, 0.5), 0.6, 0.6, 0.6,
                found -> found instanceof Interaction && found.getLocation().getBlock().equals(block))) {
            if (entity.getPersistentDataContainer().has(idKey, PersistentDataType.STRING)) {
                return Optional.of((Interaction) entity);
            }
        }
        return Optional.empty();
    }

    private Optional<PieceMachines.Found<ModelInfo.Furnace>> furnaceAt(Interaction hitbox) {
        return idOf(hitbox).map(model::get).filter(info -> info.furnace().isPresent()).map(info ->
                new PieceMachines.Found<>(anchorOf(hitbox), info.furnace().get(), info.id(), furnaceName(info)));
    }

    private Optional<PieceMachines.Found<ContentId>> brewerAt(Interaction hitbox) {
        return idOf(hitbox).map(model::get)
                .filter(info -> info.station().filter(ModelInfo.Station.BREWING_STAND::equals).isPresent())
                .map(info -> new PieceMachines.Found<>(anchorOf(hitbox), info.stationScreen().orElse(null), info.id(),
                        stationName(info)));
    }

    /** What a furnace's screen is called: the pack's word, the item's name, or the kind's. */
    private String furnaceName(ModelInfo info) {
        ModelInfo.Furnace furnace = info.furnace().get();
        String name = furnaceTitle(info);
        return furnace.title().orElse(name == null ? furnace.kind().title() : name);
    }

    private String stationName(ModelInfo info) {
        String name = furnaceTitle(info);
        return name == null ? info.station().get().title() : name;
    }

    /** Puts a piece's burning look on or takes it off. Safe to repeat. */
    private void litChanged(PieceMachines.Anchor anchor) {
        Interaction hitbox = anchor.hitbox();
        if (hitbox == null || !hitbox.isValid()) {
            return;
        }
        ModelInfo info = idOf(hitbox).map(model::get).orElse(null);
        if (info == null || info.furnace().isEmpty()) {
            return;
        }
        refreshLook(hitbox, info);
        ModelInfo.Furnace.Effects effects = info.furnace().get().effects();
        boolean lit = furnaces.lit(anchor);
        if (effects.glow()) {
            for (String raw : displayIdsOf(hitbox)) {
                try {
                    Entity display = Bukkit.getEntity(UUID.fromString(raw));
                    if (display instanceof ItemDisplay) {
                        ((ItemDisplay) display).setBrightness(lit ? new Display.Brightness(15, 15) : null);
                    }
                } catch (IllegalArgumentException malformed) {
                    // That one display, and nothing else.
                }
            }
        }
        int state = stateOf(hitbox);
        if (effects.light() > 0 && !info.solidIn(state)) {
            anchor(hitbox, false, lit ? effects.light() : info.lightIn(state));
        }
        if (effects.animation() != null && animator != null) {
            if (lit) {
                animator.play(hitbox, effects.animation(), false);
            } else {
                animator.stop(hitbox);
            }
        }
    }

    /** Screens' art for a furnace or brewing stand, and what to say when one names art that is not there. */
    private ai.resourcepack.engine.core.font.Overlays overlays;

    public void overlays(ai.resourcepack.engine.core.font.Overlays overlays) {
        this.overlays = overlays;
        furnaces.screens(overlays::screenTitle);
        brewers.screens(overlays::screenTitle);
    }

    private void checkScreen(ContentId screen, String container, String owner,
                             List<ai.resourcepack.engine.api.Diagnostic> found) {
        if (overlays == null) {
            return;
        }
        Optional<ai.resourcepack.engine.api.OverlayInfo> art = overlays.screen(screen);
        if (art.isEmpty()) {
            found.add(ai.resourcepack.engine.api.Diagnostic.warning(owner,
                    Messages.get("console.models.screen-is-not-a-screen", "screen", screen)));
        } else if (!container.equalsIgnoreCase(art.get().container())) {
            found.add(ai.resourcepack.engine.api.Diagnostic.warning(owner,
                    Messages.get("console.models.screen-was-drawn-for-and",
                            "screen", screen, "container", art.get().container(), "opens-as", container)));
        }
    }

    /** Brews in the pieces that are brewing stands. Registered as a listener by the plugin. */
    private final PieceBrewers brewers;

    public PieceBrewers brewers() {
        return brewers;
    }

    /** Cooks in the pieces that are furnaces. Registered as a listener by the plugin. */
    private final PieceFurnaces furnaces;

    public PieceFurnaces furnaces() {
        return furnaces;
    }

    private void openStation(Player player, Interaction hitbox, ModelInfo info) {
        ModelInfo.Station station = info.station().get();
        String name = furnaceTitle(info);
        String title = name == null ? station.title() : ai.resourcepack.engine.core.AuthoredText.of(name).legacy();
        if (station == ModelInfo.Station.BREWING_STAND) {
            brewers.open(player, anchorOf(hitbox), info.stationScreen().orElse(null), info.id(), title);
            return;
        }
        if (!StationScreens.open(player, station, hitbox.getLocation(), title)) {
            Chat.send(player, Messages.get("players.models.screen-not-supported"));
        }
    }

    /** What a furnace's screen is called when the pack did not say: the item's name. */
    private String furnaceTitle(ModelInfo info) {
        return items.info(info.item()).flatMap(ai.resourcepack.engine.api.ItemInfo::name).orElse(null);
    }

    /** Who to tell when a piece comes or goes, for players the displays do not reach. */
    private ai.resourcepack.engine.core.distribution.BedrockSupport bedrock =
            ai.resourcepack.engine.core.distribution.BedrockSupport.NONE;

    /** What a piece's own actions do when it is put down, clicked or broken. */
    private ai.resourcepack.engine.core.item.ActionRunner actions;

    public void actions(ai.resourcepack.engine.core.item.ActionRunner actions) {
        this.actions = actions;
    }

    /**
     * Runs the piece's actions for {@code trigger}.
     *
     * <p>With no stack: the click is on the piece, not on whatever the player
     * is holding, so a {@code take} step must not eat their held item.
     *
     * @return whether a {@code cancel} step asked for the click's own effect to be stopped
     */
    private boolean act(Player player, ContentId id, ai.resourcepack.engine.api.ItemAction.Trigger trigger) {
        return act(player, id, trigger, null);
    }

    /** As above, about the piece standing at {@code at}, where a particle step draws. */
    private boolean act(Player player, ContentId id, ai.resourcepack.engine.api.ItemAction.Trigger trigger,
                        Location at) {
        return actions != null && player != null && actions.run(player, modelItem(id), trigger, null,
                at == null ? null : at.clone().add(0, 0.5, 0));
    }

    /** Opens a piece that holds items. Null until wired, and then a piece is just a piece. */
    private ai.resourcepack.engine.core.storage.Storages storages;

    public void storages(ai.resourcepack.engine.core.storage.Storages storages) {
        this.storages = storages;
    }

    /**
     * Which of its {@code states:} a piece is in, on its hitbox, so a lamp left
     * on is still on after a restart. Absent is 0, the piece as defined.
     */
    private final NamespacedKey stateKey;

    /** A piece's pending {@code reset-after}, by hitbox. One per piece, replaced on every click. */
    private final Map<UUID, Tasks.Handle> resets = new java.util.concurrent.ConcurrentHashMap<>();

    /** How long a door takes to swing, in ticks. Short: it is a click, not a cutscene. */
    private static final int SWING_TICKS = 5;

    /** This server's own sounds, for a state's sound named by a content id. */
    private ai.resourcepack.engine.api.Sounds sounds;

    public void sounds(ai.resourcepack.engine.api.Sounds sounds) {
        this.sounds = sounds;
        furnaces.sounds(sounds);
    }

    /** Plays discs in a piece that is a jukebox. Null until wired. */
    private PieceJukebox jukeboxes;

    /** How this server tells a music disc from anything else; see {@link Discs}. */
    public void discs(Discs discs) {
        this.jukeboxes = discs == null ? null : new PieceJukebox(plugin, discs);
    }

    public void bedrock(ai.resourcepack.engine.core.distribution.BedrockSupport bedrock) {
        this.bedrock = bedrock == null ? ai.resourcepack.engine.core.distribution.BedrockSupport.NONE : bedrock;
    }

    /** Replaces the catalogue, as a reload does. */
    public void replace(Map<ContentId, ModelInfo> loaded) {
        this.model = loaded == null ? Map.of() : Map.copyOf(loaded);
    }

    /**
     * Whether a vehicle is stopped by a placement of {@code id}.
     *
     * <p>Takes the raw string a placed hitbox carries rather than a
     * {@link ContentId}, because the caller is holding persistent data and the
     * ids in it come from two sources — a content folder writes
     * {@code mypack:chair}, a Studio push writes a bare slug. An id this
     * catalogue has never heard of is somebody else's and answers yes, which is
     * what leaves the pushed half free to say no about its own.
     *
     * @see ai.resourcepack.engine.api.ModelInfo#vehicleCollision()
     */
    public boolean stopsVehicles(String id) {
        return byRawId(id).map(ModelInfo::vehicleCollision).orElse(Boolean.TRUE);
    }

    /**
     * What the piece with this id is shaped like, measured off its model.
     *
     * <p>Empty for anything this catalogue has never heard of, which is every
     * Studio push — those are read out of the pushed pack instead, by
     * {@link StudioModelShapes}.
     */
    public ai.resourcepack.engine.api.ModelShape shapeOf(String id) {
        return byRawId(id)
                .map(ModelInfo::shape)
                .orElse(ai.resourcepack.engine.api.ModelShape.NONE);
    }

    /** The size its own definition asks for, or 1 for anything not ours. */
    public float scaleOf(String id) {
        return byRawId(id).map(ModelInfo::scale).orElse(1f);
    }

    private Optional<ModelInfo> byRawId(String id) {
        ContentId parsed = id == null ? null : ContentId.parse(id).orElse(null);
        return parsed == null ? Optional.empty() : Optional.ofNullable(model.get(parsed));
    }

    /** The piece an item puts down, if it has a {@code place:} block. */
    public Optional<ModelInfo> forItem(ContentId item) {
        return item == null ? Optional.empty() : byItem(item);
    }

    private Optional<ModelInfo> byItem(ContentId item) {
        for (ModelInfo one : model.values()) {
            if (one.item().equals(item)) {
                return Optional.of(one);
            }
        }
        return Optional.empty();
    }

    // ---- placing -------------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onPlace(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        ItemStack held = event.getItem();
        Optional<ContentId> id = items.idOf(held);
        if (id.isEmpty()) {
            return;
        }
        Optional<ModelInfo> found = byItem(id.get());
        if (found.isEmpty()) {
            return;
        }
        Block clicked = event.getClickedBlock();
        if (clicked == null) {
            return;
        }
        // A chest keeps its vanilla click unless the player sneaks, which is
        // the same rule as placing an ordinary block. Anything else and
        // placed model would make containers unopenable while it is in hand.
        if (clicked.getType().isInteractable() && !event.getPlayer().isSneaking()) {
            return;
        }

        event.setCancelled(true);

        // A torch on a wall, a chandelier under a ceiling, a chair on neither.
        // Refused here rather than placed sideways: a lamp stuck to the
        // underside of a floor is somebody's build ruined, not a preference.
        if (!found.get().surface().accepts(event.getBlockFace())) {
            return;
        }

        Block target = clicked.getRelative(event.getBlockFace());
        if (!target.getType().isAir() || findAt(target) != null) {
            return;
        }

        Player player = event.getPlayer();
        ModelInfo info = found.get();

        // Everything above is "can this physically go here". Whether it is
        // ALLOWED to is a rule about somebody's server, which we cannot see.
        ModelPlaceEvent ask = new ModelPlaceEvent(player, info.id(), target, held);
        Bukkit.getPluginManager().callEvent(ask);
        if (ask.isCancelled()) {
            return;
        }

        // A random turn and size, rolled once here and stored where the facing
        // and the plugin multiplier already live, so everything that reads
        // those sees the piece as it went down.
        ModelInfo.Variation variation = info.variation();
        java.util.concurrent.ThreadLocalRandom roll = java.util.concurrent.ThreadLocalRandom.current();
        float yaw = variation.yaw(yawFor(player, info), roll.nextDouble());
        float multiplier = variation.scale(roll.nextDouble());
        Interaction placed = place(target, info, yaw, held, multiplier);
        if (placed != null) {
            Bukkit.getPluginManager().callEvent(
                    new ai.resourcepack.engine.api.event.ModelPlacedEvent(player, info.id(), placement(placed), held));
        }

        if (player.getGameMode() != GameMode.CREATIVE) {
            held.setAmount(held.getAmount() - 1);
        }
        player.swingMainHand();
        act(player, info.id(), ai.resourcepack.engine.api.ItemAction.Trigger.PLACE,
                target.getLocation().add(0.5, 0, 0.5));
    }

    /** Snaps the player's yaw the way this piece asked to be faced. */
    private static float yawFor(Player player, ModelInfo info) {
        float yaw = player.getLocation().getYaw();
        switch (info.facing()) {
            case CARDINAL:
                return Math.round(yaw / 90f) * 90f;
            case DIAGONAL:
                return Math.round(yaw / 45f) * 45f;
            case FIXED:
                return 0f;
            default:
                return yaw;
        }
    }

    /** Puts a piece into a block space. Main thread only. */
    public Interaction place(Block target, ModelInfo info, float yaw, ItemStack source) {
        return place(target, info, yaw, source, 1f);
    }

    /**
     * Puts a piece down for a plugin, as a player's placement would, and runs
     * the item's {@code place} actions as {@code placer} when there is one.
     * The caller has already asked {@code ModelPlaceEvent}. Main thread only.
     *
     * @param multiplier how much bigger than its own {@code place: scale}
     */
    public Interaction placeFor(Block target, ModelInfo info, float yaw, float multiplier, Player placer) {
        Interaction hitbox = place(target, info, yaw, null, multiplier);
        act(placer, info.id(), ai.resourcepack.engine.api.ItemAction.Trigger.PLACE,
                target.getLocation().add(0.5, 0, 0.5));
        return hitbox;
    }

    /**
     * As {@link #place(Block, ModelInfo, float, ItemStack)}, {@code multiplier}
     * times the size the piece's own definition asks for.
     *
     * <p>A multiplier other than 1 is written on the hitbox under the same key
     * a Studio rig's placement scale uses, which is where vehicle collision
     * already looks, and the seat and a state's offset are scaled by it too.
     */
    private Interaction place(Block target, ModelInfo info, float yaw, ItemStack source, float multiplier) {
        World world = target.getWorld();
        final float scale = info.scale() * multiplier;
        ItemStack shown = source != null && source.getType() != Material.AIR
                ? asOne(source)
                : items.create(info.item()).orElse(null);
        // A shulker-style piece put down from an item that was carrying its
        // contents: the bytes move onto the hitbox as they are, and the stack
        // the display shows is stripped of them. Left on the display, they
        // would come back out on the next break as a second copy of everything.
        // Only when this piece keeps contents of its own: a pack that changed
        // the type since leaves them on the stack, which a break hands back.
        byte[] carried = storages == null
                || !info.storage().map(one -> one.type().keepsContents()).orElse(false)
                ? null
                : storages.carried(shown);
        if (carried != null) {
            storages.withoutContents(shown);
        }

        // An animated piece is several displays the server retimes rather than
        // one still one. Everything below — the hitbox, the barrier, the
        // persistent data — is the same either way, which is why this is a
        // branch over what to spawn rather than a second place().
        RigStore.Rig rig = rigs == null ? null : rigs.get(info.id().toString());
        List<String> partIds = rig != null && rig.parts != null && !rig.parts.isEmpty()
                ? spawns.parts(target, info.id().toString(), rig, yaw, null, scale,
                                part -> partStack(info, part))
                        .stream().map(display -> display.getUniqueId().toString()).toList()
                : null;

        // Block centre, because an item display renders its model centred on
        // the entity position: a model built from y=0 upward then sits exactly
        // on the block floor.
        Location centre = target.getLocation().add(0.5, 0.5, 0.5);
        centre.setYaw(yaw);
        ItemDisplay display = partIds != null ? null : ai.resourcepack.engine.core.version.Spawning.spawn(world, centre, ItemDisplay.class, d -> {
            d.setItemStack(shown);
            // NONE, and this is load-bearing. Every other transform applies the
            // model's own `display` block, and the vanilla block/block parent
            // that generated models inherit sets `fixed` to scale 0.5 with a
            // translation — so a two-block statue renders one block tall and
            // slightly off the ground. NONE applies nothing, leaving 16 model
            // units to the block, which is the only scale a placed model can
            // honestly be.
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setRotation(yaw, 0f);
            if (scale != 1f) {
                // Scaled about the model's centre, half a block up: lifted by
                // the same half block times (scale - 1) so its floor stays on
                // the block's floor, as an animated piece's parts already are
                // (RigMath.scaledTransformation). Without it a piece twice the
                // size stood half a block in the ground.
                d.setTransformation(ai.resourcepack.engine.core.animation.RigMath.scaledTransformation(scale));
            }
            // Culled otherwise: a large piece disappears when its anchor block
            // leaves the frustum, which reads as flickering model.
            d.setViewRange(1.5f);
            d.setDisplayWidth(Math.max(1f, info.width() * scale));
            d.setDisplayHeight(Math.max(1f, info.height() * scale));
            d.setBillboard(Display.Billboard.FIXED);
        });

        // An Interaction anchors at its feet rather than its centre, so this
        // one sits on the block floor and grows upward.
        Location base = target.getLocation().add(0.5, 0.0, 0.5);
        Interaction hitbox = ai.resourcepack.engine.core.version.Spawning.spawn(world, base, Interaction.class, i -> {
            i.setInteractionWidth(info.width() * scale);
            i.setInteractionHeight(info.height() * scale);
            i.setResponsive(true);
            i.getPersistentDataContainer().set(idKey, PersistentDataType.STRING, info.id().toString());
            // On the HITBOX as well as on the parts, for the reason the studio
            // placement writes it: vehicle collision turns the model's own
            // boxes by this, and the hitbox is the only entity it looks at.
            i.getPersistentDataContainer().set(placedYawKey, PersistentDataType.FLOAT, yaw);
            if (multiplier != 1f) {
                i.getPersistentDataContainer().set(placedScaleKey, PersistentDataType.FLOAT, multiplier);
            }
            i.getPersistentDataContainer().set(displayKey, PersistentDataType.STRING,
                    partIds != null ? String.join(",", partIds) : display.getUniqueId().toString());
            if (partIds != null) {
                // What the animator looks for. The id it wants is the model's,
                // and the list is the same list under its own name — written
                // twice rather than sharing a key, because this listener's
                // break path and the animator's tick both have to keep working
                // if the other one changes.
                i.getPersistentDataContainer().set(rigModelKey, PersistentDataType.STRING, info.id().toString());
                i.getPersistentDataContainer().set(displaysKey, PersistentDataType.STRING,
                        String.join(",", partIds));
            }
            if (carried != null) {
                i.getPersistentDataContainer().set(storages.contentsKey(), PersistentDataType.BYTE_ARRAY, carried);
            }
            if (partIds != null) {
                // An animated piece's displays hold parts, so the stack it was
                // placed from is kept here for the break to give back.
                PlacedItem.keep(i.getPersistentDataContainer(), placedItemKey, shown);
            }
            // When it went down, on every piece and not only the ones that
            // grow: a pack that gives a piece `grow:` later then counts from
            // the real placement. The game's tick count rather than its clock,
            // because /time set and a frozen daylight cycle both move or stop
            // the clock, and a crop on a server with the sun turned off would
            // never grow.
            i.getPersistentDataContainer().set(placedAtKey, PersistentDataType.LONG, world.getGameTime());
        });
        if (growth != null && info.grow().isPresent()) {
            growth.track(hitbox);
        }

        // Before the place trigger, so its animation reaches the Bedrock copy.
        bedrock.rigPlaced(hitbox, info.id().toString());
        if (partIds != null) {
            animator.track(hitbox);
            animator.trigger(hitbox, RigAnimations.TRIGGER_PLACE, null);
        }

        settle(hitbox, info, 0);
        if (!info.connects().isEmpty()) {
            // It and the pieces it now joins take their places in the row.
            rejoin(target);
        }
        return hitbox;
    }

    /**
     * Makes a piece as solid and as lit as it is in state {@code index}: its
     * anchor through {@link #anchor}, and for a {@code solid: shape} piece every
     * other block its cubes fill through {@link SolidCells}.
     *
     * <p>A shape piece whose anchor block is not among the blocks it fills (an
     * arch, a lamp post that is all post above a thin base) is not solid there,
     * so its anchor may carry its light after all. One whose model could not be
     * measured falls back to the anchor alone, which is what {@code solid: true}
     * gives.
     */
    private void settle(Interaction hitbox, ModelInfo info, int index) {
        boolean solid = info.solidIn(index);
        if (!solid || !info.solidShape() || solidCells == null || info.shape().isEmpty()) {
            anchor(hitbox, solid, solid ? 0 : info.lightIn(index));
            if (solidCells != null) {
                solidCells.clear(hitbox);
            }
            return;
        }
        List<int[]> cells = SolidCells.cells(info.shape(), poseOf(hitbox, info, index));
        boolean anchorSolid = SolidCells.includesAnchor(cells);
        anchor(hitbox, anchorSolid, anchorSolid ? 0 : info.lightIn(index));
        solidCells.fill(hitbox, SolidCells.withoutAnchor(cells));
    }

    /**
     * Where a piece's picture is, for {@link SolidCells}: its heading and size,
     * where {@code /rp adjust} moved it, and a still piece's state turn and
     * offset (an animated one's states do not move it; see {@link #pose}).
     */
    private SolidCells.Pose poseOf(Interaction hitbox, ModelInfo info, int index) {
        SolidCells.Pose pose = SolidCells.Pose.of(yawOf(hitbox), info.scale() * multiplierOf(hitbox))
                .moved(ModelAdjust.offsetOf(hitbox.getPersistentDataContainer(), offsetKey));
        ModelInfo.State state = index == 0 ? null : info.state(index).orElse(null);
        if (state != null && !isRig(info)) {
            pose = pose.inState(state.turn(), state.offsetX(), state.offsetY(), state.offsetZ());
        }
        return pose;
    }

    /**
     * Works a piece's solid blocks out again, after {@code /rp adjust} moved,
     * turned or resized it. Nothing for a piece that is not ours.
     */
    public void refreshSolid(Interaction hitbox) {
        ModelInfo info = idOf(hitbox).map(model::get).orElse(null);
        if (info != null && info.solidShape()) {
            settle(hitbox, info, stateOf(hitbox));
        }
    }

    /**
     * Makes the block a piece stands in what it should be: a barrier, a light
     * of some level, or nothing of ours.
     *
     * <p>One method for placing a piece and for every state it is clicked
     * into, because a lamp switched on after it was placed has to get its light
     * the same way one placed lit does, and lose it the same way when it is
     * switched off.
     *
     * <p><strong>Only ever a block WE put there, or air.</strong> A display
     * entity does not collide, so a player can put their own light or block in
     * the space a model occupies, and a state change that wrote over it would
     * delete it. So what is ours is recorded on the hitbox (the solid and light
     * keys), a recorded block that is not there any more is forgotten rather
     * than trusted, and anything else standing there is left alone — at the
     * cost of the piece not being solid or lit in that state.
     *
     * <p>A barrier and a light would have to be the same block, so a solid
     * state gives no light: the barrier wins.
     */
    private void anchor(Interaction hitbox, boolean solid, int light) {
        org.bukkit.persistence.PersistentDataContainer data = hitbox.getPersistentDataContainer();
        Block block = hitbox.getLocation().getBlock();
        boolean ourBarrier = data.has(solidKey, PersistentDataType.BYTE) && block.getType() == Material.BARRIER;
        boolean ourLight = data.has(lightKey, PersistentDataType.BYTE) && block.getType() == Material.LIGHT;
        if (!ourBarrier) {
            data.remove(solidKey);
        }
        if (!ourLight) {
            data.remove(lightKey);
        }
        boolean free = block.getType().isAir() || ourBarrier || ourLight;

        if (solid) {
            if (ourBarrier) {
                reachPastBarrier(hitbox);
                return;
            }
            if (!free) {
                return;
            }
            // A display entity has no collision whatsoever. This is the only
            // way to make a table something you cannot walk through.
            data.remove(lightKey);
            block.setType(Material.BARRIER, false);
            data.set(solidKey, PersistentDataType.BYTE, (byte) 1);
            reachPastBarrier(hitbox);
        } else if (light > 0) {
            if (!free) {
                return;
            }
            // A display entity emits nothing either, so a lamp needs a real
            // light block standing in its anchor.
            data.remove(solidKey);
            if (!ourLight) {
                block.setType(Material.LIGHT, false);
            }
            org.bukkit.block.data.BlockData blockData = block.getBlockData();
            if (blockData instanceof org.bukkit.block.data.Levelled) {
                ((org.bukkit.block.data.Levelled) blockData).setLevel(light);
                block.setBlockData(blockData, false);
            }
            data.set(lightKey, PersistentDataType.BYTE, (byte) 1);
        } else {
            if (ourBarrier || ourLight) {
                block.setType(Material.AIR, false);
            }
            data.remove(solidKey);
            data.remove(lightKey);
        }
    }

    /**
     * Makes a solid piece's hitbox stand a hair outside its barrier.
     *
     * <p>The client clicks whichever is nearer along the player's aim, and an
     * entity has to be strictly nearer than the block to win. A one-block
     * hitbox has its faces exactly on the barrier's, so which of the two got
     * the click came down to rounding: most clicks landed on the barrier and
     * did nothing. Only ever grows it, so a larger piece keeps its own size.
     */
    private static void reachPastBarrier(Interaction hitbox) {
        if (hitbox.getInteractionWidth() < BARRIER_HITBOX_WIDTH) {
            hitbox.setInteractionWidth(BARRIER_HITBOX_WIDTH);
        }
        if (hitbox.getInteractionHeight() < BARRIER_HITBOX_HEIGHT) {
            hitbox.setInteractionHeight(BARRIER_HITBOX_HEIGHT);
        }
    }

    /** A barrier's size and a hundredth of a block past each face a player can aim at. */
    private static final float BARRIER_HITBOX_WIDTH = 1.02f;
    private static final float BARRIER_HITBOX_HEIGHT = 1.01f;

    /**
     * What one part of an authored piece renders as.
     *
     * <p>The piece's own material wearing the part's item model, which the
     * pack builder wrote beside the whole one. Studio's parts are paper with a
     * {@code custom_model_data} string instead — it has no plugin to define an
     * item and has to borrow a vanilla one. We are the plugin, so we do not.
     */
    private ItemStack partStack(ModelInfo info, RigStore.Part part) {
        ItemStack stack = items.create(info.item()).orElse(null);
        if (stack == null) {
            return null;
        }
        stack.setAmount(1);
        // Through the service rather than setItemModel directly, because how
        // a model is addressed depends on the server's version — see
        // Items.wearModel. A part id that is not a content id is left alone,
        // which is the same tolerance the old code had for a missing colon.
        ContentId.parse(part.item).ifPresent(model -> items.wearModel(stack, model));
        return stack;
    }

    private static ItemStack asOne(ItemStack stack) {
        ItemStack one = stack.clone();
        one.setAmount(1);
        return one;
    }

    @EventHandler(ignoreCancelled = true)
    public void onRightClick(org.bukkit.event.player.PlayerInteractAtEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !(event.getRightClicked() instanceof Interaction)) {
            return;
        }
        Interaction hitbox = (Interaction) event.getRightClicked();
        Optional<ContentId> id = idOf(hitbox);
        if (id.isEmpty()) {
            // Somebody else's Interaction entity. Not ours to speak for.
            return;
        }
        ModelInteractEvent clicked = new ModelInteractEvent(event.getPlayer(), id.get(), hitbox,
                placement(hitbox), event.getClickedPosition());
        Bukkit.getPluginManager().callEvent(clicked);
        if (clicked.isCancelled()) {
            return;
        }

        // The pack's own click actions come first, and a cancel in them is
        // the author saying this piece is a button rather than a chair.
        if (act(event.getPlayer(), id.get(), ai.resourcepack.engine.api.ItemAction.Trigger.INTERACT,
                hitbox.getLocation())) {
            event.setCancelled(true);
            return;
        }

        ModelInfo piece = model.get(id.get());
        Player clicker = event.getPlayer();
        // Sneaking on a piece that is also a seat sits; everything a plain
        // click does below gives way to that. A cabinet you keep sitting in
        // and a chair you can never open are both broken, and the sneak is how
        // a player says which one they meant.
        boolean sitInstead = piece != null && piece.sittable() && clicker.isSneaking();

        // A container takes a plain click, and nothing after it runs: a
        // storage piece that also seated people on the same click would open
        // and sit at once.
        if (piece != null && piece.storage().isPresent() && storages != null && !sitInstead) {
            event.setCancelled(true);
            openStorage(clicker, hitbox, piece);
            return;
        }

        // A furnace opens on a plain click too, and is the game's own furnace
        // screen: an oven that smelts like the block it stands in for.
        if (piece != null && piece.furnace().isPresent() && !sitInstead) {
            event.setCancelled(true);
            furnaces.open(clicker, anchorOf(hitbox), piece.furnace().get(), piece.id(), furnaceName(piece));
            return;
        }

        // A work block opens the game's own screen for it, and the game does
        // the rest.
        if (piece != null && piece.station().isPresent() && !sitInstead) {
            event.setCancelled(true);
            openStation(clicker, hitbox, piece);
            return;
        }

        // A disc in hand goes in; a disc already in comes out. Anything else
        // is not a jukebox click and carries on down the chain.
        if (piece != null && piece.jukebox().isPresent() && jukeboxes != null && !sitInstead
                && jukeboxes.click(clicker, hitbox, piece.jukebox().get())) {
            event.setCancelled(true);
            refreshLook(hitbox, piece);
            return;
        }

        // The next state: the lamp goes on, the door swings. An animated
        // piece's own right-click animation plays as well, because that is
        // how a rig door shows itself opening — a rig cannot be turned or
        // re-modelled whole the way a still piece can.
        if (piece != null && !piece.states().isEmpty() && !sitInstead) {
            event.setCancelled(true);
            int next = piece.nextState(stateOf(hitbox));
            enterState(hitbox, piece, next);
            scheduleReset(hitbox, piece, next);
            if (animator != null && animator.hasTrigger(id.get().toString(), RigAnimations.TRIGGER_RIGHT_CLICK)) {
                animator.trigger(hitbox, RigAnimations.TRIGGER_RIGHT_CLICK, clicker);
            }
            return;
        }

        // A right-click animation gets the click before sitting does. An
        // author who gave a piece both asked for a chair that does something
        // when you use it, and a seat is what SHIFT-clicking a seat still is.
        if (animator != null && animator.hasTrigger(id.get().toString(), RigAnimations.TRIGGER_RIGHT_CLICK)
                && !event.getPlayer().isSneaking()) {
            event.setCancelled(true);
            animator.trigger(hitbox, RigAnimations.TRIGGER_RIGHT_CLICK, event.getPlayer());
            return;
        }

        // Sitting is the one behaviour the engine does provide, because the
        // model already said it is a seat and there is exactly one sensible
        // thing to do about that. Everything else a click might mean is still
        // a decision about somebody's server, which is what the event is for —
        // and a listener that cancels gets its way before this runs.
        if (piece != null && piece.sittable()) {
            seats.sit(clicker, seatOf(hitbox, piece, multiplierOf(hitbox), ModelAdjust.offsetOf(
                    hitbox.getPersistentDataContainer(), offsetKey), turnedOf(hitbox)), placement(hitbox));
        }
    }

    // ---- what it looks like --------------------------------------------

    /**
     * Whether anything can put a different model on this piece's display
     * after it is placed.
     */
    private static boolean changesLook(ModelInfo info) {
        if (info.jukebox().flatMap(ModelInfo.Jukebox::playingModel).isPresent() || !info.connects().isEmpty()
                || info.furnace().flatMap(ModelInfo.Furnace::litModel).isPresent()) {
            return true;
        }
        for (ModelInfo.State state : info.states()) {
            if (state.model().isPresent()) {
                return true;
            }
        }
        return false;
    }

    /**
     * The item (or model) whose model this piece should be wearing right now.
     *
     * <p>Worked out from what the piece holds and nothing else, rather than
     * remembered: a playing gramophone is the playing model however it came to
     * be playing, and restoring after the disc comes out is the same question
     * asked again.
     */
    private ContentId lookOf(Interaction hitbox, ModelInfo info) {
        Optional<ContentId> playing = info.jukebox().flatMap(ModelInfo.Jukebox::playingModel);
        if (playing.isPresent() && jukeboxes != null && jukeboxes.holding(hitbox)) {
            return playing.get();
        }
        Optional<ContentId> lit = info.furnace().flatMap(ModelInfo.Furnace::litModel);
        if (lit.isPresent() && furnaces.lit(anchorOf(hitbox))) {
            return lit.get();
        }
        Optional<ContentId> stated = info.state(stateOf(hitbox)).flatMap(ModelInfo.State::model);
        if (stated.isPresent()) {
            return stated.get();
        }
        Connection joined = connection(hitbox, info);
        if (joined != null) {
            return info.connects().getOrDefault(joined.shape, info.item());
        }
        return info.item();
    }

    // ---- joining the pieces beside it ----------------------------------

    /** A shape in a row of joining pieces, and the quarter turns its look takes on top of the piece's own. */
    private record Connection(String shape, int quarterTurns) {
    }

    /**
     * Where a joining piece is in its row, or null when it stands alone.
     *
     * <p>The rule is the game's own for stairs, so a corner model drawn as the
     * game draws its inner and outer stairs turns the right way: a piece whose
     * front or back touches one of its kind turned a quarter is a corner - the
     * back an inner one, the front an outer one - turned back a quarter when
     * that neighbour faces its left. Otherwise it is the middle of a row with
     * one of its kind on each side, the {@code left} end with one only on its
     * right, the {@code right} end with one only on its left. Facing is the way
     * the piece was put down (its stored yaw), not any turn a state adds.
     */
    private Connection connection(Interaction hitbox, ModelInfo info) {
        if (info.connects().isEmpty()) {
            return null;
        }
        Block at = hitbox.getLocation().getBlock();
        BlockFace facing = facingOf(hitbox);
        BlockFace front = neighbourFacing(at.getRelative(facing), info);
        if (front != null && axisOf(front) != axisOf(facing)) {
            return new Connection("outer", front == counterClockwise(facing) ? -1 : 0);
        }
        BlockFace back = neighbourFacing(at.getRelative(facing.getOppositeFace()), info);
        if (back != null && axisOf(back) != axisOf(facing)) {
            return new Connection("inner", back == counterClockwise(facing) ? -1 : 0);
        }
        boolean left = sameRow(at.getRelative(counterClockwise(facing)), info, facing);
        boolean right = sameRow(at.getRelative(clockwise(facing)), info, facing);
        if (left && right) {
            return new Connection("straight", 0);
        }
        if (right) {
            return new Connection("left", 0);
        }
        if (left) {
            return new Connection("right", 0);
        }
        return null;
    }

    /** Whether a piece of the same kind, facing the same way, stands in {@code block}. */
    private boolean sameRow(Block block, ModelInfo info, BlockFace facing) {
        return neighbourFacing(block, info) == facing;
    }

    /** Which way the piece of {@code info}'s kind standing in {@code block} faces, or null. */
    private BlockFace neighbourFacing(Block block, ModelInfo info) {
        Interaction other = findAt(block);
        if (other == null || idOf(other).filter(info.id()::equals).isEmpty()) {
            return null;
        }
        return facingOf(other);
    }

    /** The way a piece faces, from the yaw it was placed with. Yaw 0 faces south. */
    private BlockFace facingOf(Interaction hitbox) {
        Float yaw = hitbox.getPersistentDataContainer().get(placedYawKey, PersistentDataType.FLOAT);
        int quarter = Math.floorMod(Math.round((yaw == null ? hitbox.getLocation().getYaw() : yaw) / 90f), 4);
        switch (quarter) {
            case 1:
                return BlockFace.WEST;
            case 2:
                return BlockFace.NORTH;
            case 3:
                return BlockFace.EAST;
            default:
                return BlockFace.SOUTH;
        }
    }

    private static BlockFace clockwise(BlockFace face) {
        switch (face) {
            case NORTH:
                return BlockFace.EAST;
            case EAST:
                return BlockFace.SOUTH;
            case SOUTH:
                return BlockFace.WEST;
            default:
                return BlockFace.NORTH;
        }
    }

    private static BlockFace counterClockwise(BlockFace face) {
        return clockwise(clockwise(clockwise(face)));
    }

    private static boolean axisOf(BlockFace face) {
        return face == BlockFace.NORTH || face == BlockFace.SOUTH;
    }

    /**
     * Re-reads the shape of every joining piece in and around {@code block},
     * after one was put down or taken away there.
     */
    private void rejoin(Block block) {
        for (BlockFace face : new BlockFace[] {BlockFace.SELF, BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH,
                BlockFace.WEST}) {
            Interaction piece = findAt(block.getRelative(face));
            if (piece == null) {
                continue;
            }
            ModelInfo info = idOf(piece).map(model::get).orElse(null);
            if (info != null && !info.connects().isEmpty()) {
                refreshLook(piece, info);
            }
        }
    }

    /**
     * The model id an item renders through, or the id itself if it is not an
     * item — which is how a pack names a model with no item of its own.
     */
    private ContentId modelOf(ContentId itemOrModel) {
        return items.info(itemOrModel).map(ai.resourcepack.engine.api.ItemInfo::modelId).orElse(itemOrModel);
    }

    /**
     * Puts on the display whatever {@link #lookOf} says.
     *
     * <p>Only on a still piece. An animated one is several displays each
     * wearing a part, and a whole-piece model swapped onto every part would
     * be the whole model drawn once per bone.
     */
    private void refreshLook(Interaction hitbox, ModelInfo info) {
        ItemDisplay display = stillDisplay(hitbox);
        if (display == null || !changesLook(info)) {
            return;
        }
        ItemStack stack = display.getItemStack();
        if (stack == null || stack.getType().isAir()) {
            return;
        }
        items.wearModel(stack, modelOf(lookOf(hitbox, info)));
        display.setItemStack(stack);
        if (!info.connects().isEmpty() && info.state(stateOf(hitbox)).flatMap(ModelInfo.State::model).isEmpty()) {
            // A corner is its model turned a quarter more or less than the
            // piece; anything else wears the piece's own heading.
            Connection joined = connection(hitbox, info);
            Float yaw = hitbox.getPersistentDataContainer().get(placedYawKey, PersistentDataType.FLOAT);
            float base = yaw == null ? hitbox.getLocation().getYaw() : yaw;
            display.setRotation(base + 90f * (joined == null ? 0 : joined.quarterTurns), 0f);
        }
    }

    /** The one display of a still piece, or null for an animated one or a missing one. */
    private ItemDisplay stillDisplay(Interaction hitbox) {
        if (hitbox.getPersistentDataContainer().has(rigModelKey, PersistentDataType.STRING)) {
            return null;
        }
        List<String> ids = displayIdsOf(hitbox);
        if (ids.size() != 1) {
            return null;
        }
        try {
            Entity display = Bukkit.getEntity(UUID.fromString(ids.get(0)));
            return display instanceof ItemDisplay ? (ItemDisplay) display : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Whether this piece is an animated one, several displays the animator poses. */
    private boolean isRig(ModelInfo info) {
        RigStore.Rig rig = rigs == null ? null : rigs.get(info.id().toString());
        return rig != null && rig.parts != null && !rig.parts.isEmpty();
    }

    /**
     * What a pack asked of an animated piece that only a still one can do.
     *
     * <p>Run after a reload has registered the rigs, which is the first moment
     * anybody knows which pieces animate — the definition parser does not.
     */
    public List<ai.resourcepack.engine.api.Diagnostic> rigDiagnostics() {
        List<ai.resourcepack.engine.api.Diagnostic> found = new ArrayList<>();
        for (ModelInfo info : model.values()) {
            info.furnace().ifPresent(furnace -> {
                furnace.screen().ifPresent(screen -> checkScreen(screen, "furnace", info.id().toString(), found));
                if (furnace.effects().light() > 0 && info.solid()) {
                    found.add(ai.resourcepack.engine.api.Diagnostic.warning(info.id().toString(),
                            Messages.get("console.models.furnace-effects-light-does-nothing")));
                }
                if (furnace.effects().animation() != null && !isRig(info)) {
                    found.add(ai.resourcepack.engine.api.Diagnostic.warning(info.id().toString(),
                            Messages.get("console.models.furnace-effects-animation-does-nothing")));
                }
            });
            info.stationScreen().ifPresent(screen -> checkScreen(screen, "brewing", info.id().toString(), found));
            if (info.station().filter(ModelInfo.Station.BREWING_STAND::equals).isPresent() && !brewers.available()) {
                found.add(ai.resourcepack.engine.api.Diagnostic.warning(info.id().toString(),
                        Messages.get("console.models.station-brewing-stand-needs-paper")));
            }
            if (info.station().filter(one -> one != ModelInfo.Station.BREWING_STAND).isPresent()
                    && !StationScreens.available(info.station().get())) {
                found.add(ai.resourcepack.engine.api.Diagnostic.warning(info.id().toString(),
                        Messages.get("console.models.station-needs-paper-or-spigot",
                                "key", info.station().get().key())));
            }
            if (!isRig(info)) {
                continue;
            }
            if (info.jukebox().flatMap(ModelInfo.Jukebox::playingModel).isPresent()) {
                found.add(ai.resourcepack.engine.api.Diagnostic.warning(info.id().toString(),
                        Messages.get("console.models.jukebox-playing-model-does-nothing")));
            }
            if (info.furnace().flatMap(ModelInfo.Furnace::litModel).isPresent()) {
                found.add(ai.resourcepack.engine.api.Diagnostic.warning(info.id().toString(),
                        Messages.get("console.models.furnace-lit-model-does-nothing")));
            }
            for (int i = 0; i < info.states().size(); i++) {
                ModelInfo.State state = info.states().get(i);
                if (state.model().isPresent() || state.moves()) {
                    found.add(ai.resourcepack.engine.api.Diagnostic.warning(info.id().toString(),
                            Messages.get("console.models.state-model-turn-and-offset", "i", i + 1)));
                }
            }
        }
        return found;
    }

    // ---- states ----------------------------------------------------------

    /** Which state a piece is in. 0, the piece as defined, if it never said. */
    private int stateOf(Interaction hitbox) {
        Integer stored = hitbox.getPersistentDataContainer().get(stateKey, PersistentDataType.INTEGER);
        return stored == null ? 0 : stored;
    }

    /**
     * Puts a piece into state {@code index}: its block, its model, its angle
     * and position, and the sound of getting there.
     *
     * <p>Everything is set from the state rather than changed from the last
     * one, so going from any state to any other is the same call and a piece
     * whose pack changed under it lands somewhere coherent.
     */
    private void enterState(Interaction hitbox, ModelInfo info, int index) {
        if (index == 0) {
            hitbox.getPersistentDataContainer().remove(stateKey);
        } else {
            hitbox.getPersistentDataContainer().set(stateKey, PersistentDataType.INTEGER, index);
        }
        settle(hitbox, info, index);
        refreshLook(hitbox, info);
        pose(hitbox, info, info.state(index).orElse(null));
        String sound = index == 0
                ? info.baseSound().orElse(null)
                : info.state(index).flatMap(ModelInfo.State::sound).orElse(null);
        ai.resourcepack.engine.core.sound.SoundAt.play(sounds, hitbox.getLocation().add(0, 0.5, 0), sound,
                org.bukkit.SoundCategory.BLOCKS, 1f, 1f);
    }

    /**
     * Turns and moves a still piece's display for a state.
     *
     * <p>Through the display's transformation rather than its yaw, for two
     * reasons. The translation of a transformation is in the display's OWN
     * frame — right, up, forward of the piece as placed — which is exactly the
     * frame a state's offset is written in, so a sliding door slides along
     * itself whichever way it was put down; and a transformation change is
     * interpolated by the client, so a door swings rather than teleporting
     * open. The turn goes in the left rotation, after the translation, so a
     * piece turns about its own centre and THEN moves — which is how a hinge is
     * written: a quarter turn, and an offset to put the edge back on the hinge.
     *
     * <p>The yaw stored on the hitbox is left alone. It is what vehicles turn
     * the model's boxes by, and the hitbox does not swing with the door.
     */
    private void pose(Interaction hitbox, ModelInfo info, ModelInfo.State state) {
        boolean anyMoves = false;
        for (ModelInfo.State one : info.states()) {
            anyMoves |= one.moves();
        }
        if (!anyMoves) {
            // Never touched, so a plain lamp's display is exactly what place()
            // made of it.
            return;
        }
        ItemDisplay display = stillDisplay(hitbox);
        if (display == null) {
            return;
        }
        Transformation now = display.getTransformation();
        float scale = info.scale() * multiplierOf(hitbox);
        org.joml.Vector3f translation = state == null
                ? new org.joml.Vector3f()
                : new org.joml.Vector3f(state.offsetX(), state.offsetY(), state.offsetZ()).mul(scale);
        // The lift that keeps a scaled piece's floor on the block's floor (see place()).
        translation.y += 0.5f * (scale - 1f);
        // Adding to a yaw is a NEGATIVE turn about y: the display is drawn
        // turned by -yaw, so this composes into -(yaw + turn).
        org.joml.Quaternionf turn = state == null
                ? new org.joml.Quaternionf()
                : new org.joml.Quaternionf().rotateY((float) Math.toRadians(-state.turn()));
        display.setInterpolationDelay(0);
        display.setInterpolationDuration(SWING_TICKS);
        display.setTransformation(new Transformation(translation, turn, now.getScale(), now.getRightRotation()));
    }

    /**
     * Books the piece's return to the piece as defined, replacing any return
     * already booked. A door clicked twice shuts after the second click, not
     * the first.
     */
    private void scheduleReset(Interaction hitbox, ModelInfo info, int index) {
        UUID uuid = hitbox.getUniqueId();
        Tasks.Handle pending = resets.remove(uuid);
        if (pending != null) {
            pending.cancel();
        }
        if (index == 0 || info.stateResetTicks() <= 0) {
            return;
        }
        ContentId id = info.id();
        // On the piece's own thread, which on Folia is its region's.
        resets.put(uuid, Tasks.onLater(plugin, hitbox, () -> {
            resets.remove(uuid);
            Entity entity = Bukkit.getEntity(uuid);
            ModelInfo current = model.get(id);
            // Gone, unloaded, or already back: nothing to do. An unloaded one
            // is booked again when its chunk comes back; see onLoad.
            if (entity instanceof Interaction && entity.isValid() && current != null
                    && stateOf((Interaction) entity) != 0) {
                enterState((Interaction) entity, current, 0);
            }
        }, info.stateResetTicks()));
    }

    /**
     * A piece left in a state that resets itself, coming back with its chunk,
     * gets its reset booked again — from now, because how long it was away is
     * not something an unloaded chunk counted.
     */
    @EventHandler
    public void onLoad(org.bukkit.event.world.EntitiesLoadEvent event) {
        for (Entity entity : event.getEntities()) {
            adopt(entity);
        }
    }

    /**
     * Everything already standing in a loaded chunk, as {@link #onLoad} would
     * have seen it. For startup and reload: the chunks round spawn are loaded
     * before this plugin is, so their load events have been and gone.
     */
    public void adoptLoaded() {
        Regions.loaded(plugin, Interaction.class, this::adopt);
    }

    private void adopt(Entity entity) {
        if (!(entity instanceof Interaction)) {
            return;
        }
        Interaction hitbox = (Interaction) entity;
        ModelInfo info = idOf(hitbox).map(model::get).orElse(null);
        if (info == null) {
            return;
        }
        if (info.stateResetTicks() > 0) {
            int state = stateOf(hitbox);
            if (state != 0 && !resets.containsKey(hitbox.getUniqueId())) {
                scheduleReset(hitbox, info, state);
            }
        }
        if (growth != null && info.grow().isPresent()) {
            growth.track(hitbox);
        }
        if (info.furnace().isPresent()) {
            furnaces.adopt(anchorOf(hitbox), info.furnace().get(), info.id(), furnaceName(info));
        }
        if (info.station().filter(ModelInfo.Station.BREWING_STAND::equals).isPresent()) {
            brewers.adopt(anchorOf(hitbox), info.stationScreen().orElse(null), info.id(), stationName(info));
        }
        // Pieces put down before the hitbox was made to clear its barrier.
        if (hitbox.getPersistentDataContainer().has(solidKey, PersistentDataType.BYTE)) {
            reachPastBarrier(hitbox);
        }
    }

    /** Every booked reset forgotten. The plugin is going, and its tasks with it. */
    public void stop() {
        for (Tasks.Handle task : resets.values()) {
            task.cancel();
        }
        resets.clear();
    }

    // ---- storage -------------------------------------------------------

    /**
     * Where a piece's own contents live: on its hitbox.
     *
     * <p>Keyed by the hitbox's uuid, which is what makes every player who
     * opens this piece share one live inventory, and what the unload handler
     * closes by.
     */
    private ai.resourcepack.engine.core.storage.StorageHolder storageOf(Interaction hitbox) {
        return new ai.resourcepack.engine.core.storage.PdcStorage(storageKey(hitbox.getUniqueId()),
                hitbox.getPersistentDataContainer(), storages.contentsKey(), plugin.getLogger());
    }

    private static String storageKey(UUID hitbox) {
        return "piece/" + hitbox;
    }

    private void openStorage(Player player, Interaction hitbox, ModelInfo info) {
        // The item's own name when the pack did not give the screen one, so a
        // cabinet called "Oak Cabinet" in your hand is called that when open.
        String title = items.info(info.item()).flatMap(ai.resourcepack.engine.api.ItemInfo::name)
                .orElse("Storage");
        storages.open(player, info.storage().get(), info.item(), storageOf(hitbox), title,
                hitbox.getLocation().add(0, 0.5, 0));
    }

    /**
     * Whatever a piece's chunk is taking away is saved and closed while it is
     * still there to save onto.
     *
     * <p>Reachable only by a viewer who has wandered off — opening needs a
     * click within reach — but a teleport with a screen open is exactly that,
     * and the save after this would land on an entity that no longer exists.
     */
    @EventHandler
    public void onUnload(org.bukkit.event.world.EntitiesUnloadEvent event) {
        for (Entity entity : event.getEntities()) {
            if (entity instanceof Interaction
                    && entity.getPersistentDataContainer().has(idKey, PersistentDataType.STRING)) {
                if (storages != null) {
                    storages.close(storageKey(entity.getUniqueId()));
                }
                furnaces.unload(anchorOf((Interaction) entity));
                brewers.unload(anchorOf((Interaction) entity));
                // Not checked while its chunk is away. The time still counts,
                // so it may grow at the first check after it comes back — one
                // stage, because what it grows into starts its own clock then.
                if (growth != null) {
                    growth.forget(entity.getUniqueId());
                }
            }
        }
    }

    /**
     * Where somebody sits on this piece.
     *
     * <p>The seat's sideways and forward offsets are turned to match the piece
     * rather than the world, so a bench placed facing east seats people ALONG
     * itself. Turning them with the yaw is the whole reason they are stated as
     * side and forward rather than as x and z in the world.
     */
    /**
     * @param offset where {@code /rp adjust} moved the picture, which the seat
     *               goes with: a chair nudged a few pixels sideways is sat on
     *               where it is drawn, not where it was put down
     * @param turned how far {@code /rp adjust} turned it, for the same reason
     */
    private static Location seatOf(Interaction hitbox, ModelInfo info, float multiplier,
                                   double[] offset, float turned) {
        Location at = hitbox.getLocation().add(offset[0], offset[1], offset[2]);
        float yaw = at.getYaw() + turned;
        double radians = Math.toRadians(yaw);
        double sin = Math.sin(radians);
        double cos = Math.cos(radians);

        // Minecraft's yaw: 0 faces south (+z), and +x is to the west of that.
        double scale = info.scale() * multiplier;
        double side = info.seatSide() * scale;
        double forward = info.seatForward() * scale;

        Location seat = at.clone().add(
                side * cos - forward * sin,
                info.seat() * scale,
                side * sin + forward * cos);
        seat.setYaw(yaw);
        return seat;
    }

    private float turnedOf(Interaction hitbox) {
        Float turned = hitbox.getPersistentDataContainer().get(turnedKey, PersistentDataType.FLOAT);
        return turned == null || !Float.isFinite(turned) ? 0f : turned;
    }

    /** How much bigger than its definition a plugin put this piece down: 1 for anything placed by hand. */
    private float multiplierOf(Interaction hitbox) {
        Float stored = hitbox.getPersistentDataContainer().get(placedScaleKey, PersistentDataType.FLOAT);
        return stored == null || !(stored > 0f) || !Float.isFinite(stored) ? 1f : stored;
    }

    /** The model standing as {@code hitbox}, or empty if that is not one of ours. */
    /** The handle an event carries. Wired in at startup; see RigPlacementListener. */
    private java.util.function.Function<Interaction, ai.resourcepack.engine.api.Placement> placements;

    public void placements(java.util.function.Function<Interaction, ai.resourcepack.engine.api.Placement> placements) {
        this.placements = placements;
    }

    private ai.resourcepack.engine.api.Placement placement(Interaction hitbox) {
        return placements == null ? null : placements.apply(hitbox);
    }

    public Optional<ContentId> idOf(Interaction hitbox) {
        if (hitbox == null) {
            return Optional.empty();
        }
        return ContentId.parse(hitbox.getPersistentDataContainer().get(idKey, PersistentDataType.STRING));
    }

    // ---- breaking ------------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onPunch(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Interaction)) {
            return;
        }
        Interaction hitbox = (Interaction) event.getEntity();
        Optional<ContentId> id = idOf(hitbox);
        if (id.isEmpty()) {
            // Somebody else's Interaction entity. Not ours to remove.
            return;
        }
        event.setCancelled(true);

        Player player = event.getDamager() instanceof Player ? (Player) event.getDamager() : null;
        boolean drop = player == null || player.getGameMode() != GameMode.CREATIVE;
        remove(hitbox, id.get(), player, drop);
    }

    /**
     * Takes a piece apart, dropping its item unless told otherwise.
     *
     * @return false if a listener refused
     */
    public boolean remove(Interaction hitbox, ContentId id, Player breaker, boolean dropItem) {
        ModelBreakEvent ask = new ModelBreakEvent(id, hitbox, placement(hitbox), hitbox.getLocation(),
                breaker, dropItem);
        Bukkit.getPluginManager().callEvent(ask);
        if (ask.isCancelled()) {
            return false;
        }

        Location where = hitbox.getLocation();
        World world = where.getWorld();
        Dismantled gone = dismantle(hitbox, model.get(id));
        if (model.get(id) != null && !model.get(id).connects().isEmpty()) {
            // The pieces it was joined to close up behind it.
            rejoin(where.getBlock());
        }
        // After it is gone, so an action that gives something back or runs a
        // command about the space finds it empty, as a broken piece is.
        act(breaker, id, ai.resourcepack.engine.api.ItemAction.Trigger.REMOVE, where);

        if (world == null) {
            return true;
        }
        if (!ask.isDropItem()) {
            // The piece is not given back — a creative break, or a plugin that
            // said so — but what was IN it was never the piece's to lose. It
            // spills, as a chest's contents do whoever breaks the chest.
            spill(world, where, gone.contents);
            return true;
        }
        // A configured drop beats what it was holding: a piece that gives
        // back something other than itself is a decision the pack made, and
        // the display's own stack is only the default answer.
        ItemStack configured = model.containsKey(id)
                ? model.get(id).drop().flatMap(items::create).orElse(null)
                : null;
        ItemStack fallback = configured != null
                ? configured
                : gone.shown != null ? gone.shown : items.create(modelItem(id)).orElse(null);
        List<ItemStack> contents = gone.contents;
        if (gone.keepInside && fallback != null) {
            // A shulker-style piece goes back into the item, contents and all.
            storages.keepInside(fallback, contents);
            contents = List.of();
        }
        if (fallback != null) {
            world.dropItemNaturally(where.clone().add(0, 0.5, 0), fallback);
        }
        spill(world, where, contents);
        return true;
    }

    /**
     * Takes a piece out of the world and hands back what it leaves: every
     * display, the hitbox, the block it put down, anybody sitting on it, a
     * pending reset, a disc (dropped at once) and a container's contents
     * (returned, for the caller to spill or pack).
     *
     * <p>Shared by breaking and growing, which differ only in what is given
     * back afterwards and which events are fired — neither of which is here.
     */
    private Dismantled dismantle(Interaction hitbox, ModelInfo info) {
        Location where = hitbox.getLocation();

        // What it was holding, taken out FIRST: every view of it is closed and
        // emptied before anything else happens, so nobody can take something
        // out of a cabinet whose contents are about to be on the floor. After
        // the cancel check above, so a break somebody refused spills nothing.
        // A piece that has contents but whose definition no longer says it is
        // a container (the pack changed) spills them like a chest rather than
        // taking them away with it.
        ai.resourcepack.engine.api.StorageSpec storage = info == null ? null : info.storage().orElse(null);
        if (storage == null && storages != null
                && hitbox.getPersistentDataContainer().has(storages.contentsKey(), PersistentDataType.BYTE_ARRAY)) {
            storage = ai.resourcepack.engine.api.StorageSpec.chest();
        }
        List<ItemStack> contents = storage == null || storages == null
                ? List.of()
                : storages.removed(storage, storageOf(hitbox));
        boolean keepInside = storage != null
                && storage.type() == ai.resourcepack.engine.api.StorageSpec.Type.SHULKER;
        // A disc is never broken with its jukebox, and the music stops with
        // it. Whatever the pack now says, because the disc is somebody's.
        if (jukeboxes != null && jukeboxes.holding(hitbox)) {
            jukeboxes.eject(hitbox, info == null ? 1f
                    : info.jukebox().map(ModelInfo.Jukebox::volume).orElse(1f));
        }

        // A furnace's slots go on the ground and its experience with them,
        // whatever the pack now says, because what is in them is somebody's.
        if (furnaces.holdsAnything(anchorOf(hitbox)) || (info != null && info.furnace().isPresent())) {
            spill(hitbox.getWorld(), where, furnaces.removed(anchorOf(hitbox)));
        }

        // Likewise a brewing stand's bottles, reagent and fuel.
        if (brewers.holdsAnything(anchorOf(hitbox))
                || (info != null && info.station().filter(ModelInfo.Station.BREWING_STAND::equals).isPresent())) {
            spill(hitbox.getWorld(), where, brewers.removed(anchorOf(hitbox)));
        }

        // A door due to shut itself has nothing to shut.
        Tasks.Handle reset = resets.remove(hitbox.getUniqueId());
        if (reset != null) {
            reset.cancel();
        }

        // Every display, because an animated piece is several and one left
        // behind is a limb standing in an empty block.
        ItemStack drop = null;
        for (String raw : displayIdsOf(hitbox)) {
            Entity display;
            try {
                display = Bukkit.getEntity(UUID.fromString(raw));
            } catch (IllegalArgumentException e) {
                // A malformed id costs that one display and nothing else.
                continue;
            }
            if (!(display instanceof ItemDisplay)) {
                continue;
            }
            animator.untrack(display.getUniqueId());
            // Drops what it was placed holding, so a renamed or enchanted
            // piece comes back as itself rather than as a fresh one — but
            // never a PART, which is a sub-model with no inventory form. An
            // animated piece kept its stack on the hitbox instead, and one
            // placed before that was kept falls through to items.create.
            if (drop == null && !display.getPersistentDataContainer().has(partKey, PersistentDataType.INTEGER)) {
                drop = ((ItemDisplay) display).getItemStack();
            }
            // A bone's hitbox or name tag rides the display as a passenger,
            // and removing a vehicle only dismounts what it carries: left to
            // that, an invisible hitbox stays behind where the piece stood.
            animator.bones().detach((ItemDisplay) display);
            display.remove();
        }
        animator.untrackHitbox(hitbox.getUniqueId());
        if (drop == null) {
            drop = PlacedItem.read(hitbox.getPersistentDataContainer(), placedItemKey);
        }
        if (drop != null && info != null && changesLook(info)) {
            // The display may be wearing a lamp's lit model or a gramophone's
            // playing one. What goes back in a hand is the piece as it is
            // sold, so it is put back in its own model first.
            items.wearModel(drop, modelOf(info.item()));
        }

        // Anybody sitting on it stands up first. A seat that outlives its
        // chair is an invisible thing a player can stand on for ever.
        for (Entity rider : hitbox.getWorld().getNearbyEntities(where, 1.5, 2.5, 1.5)) {
            if (rider instanceof Player && seats.isSeated((Player) rider)) {
                seats.stand((Player) rider);
            }
        }

        // The barrier and the light are both blocks WE put there, and a
        // block left behind is invisible and permanent — the single worst way
        // this feature can rot.
        Block anchor = where.getBlock();
        if (hitbox.getPersistentDataContainer().has(solidKey, PersistentDataType.BYTE)
                && anchor.getType() == Material.BARRIER) {
            anchor.setType(Material.AIR, false);
        } else if (hitbox.getPersistentDataContainer().has(lightKey, PersistentDataType.BYTE)
                && anchor.getType() == Material.LIGHT) {
            anchor.setType(Material.AIR, false);
        }
        // And every barrier past the anchor, for the same reason.
        if (solidCells != null) {
            solidCells.clear(hitbox);
        }
        bedrock.rigRemoved(hitbox.getUniqueId());
        if (growth != null) {
            growth.forget(hitbox.getUniqueId());
        }
        hitbox.remove();
        return new Dismantled(drop, contents, keepInside);
    }

    /** What taking a piece apart left over, for the caller to give back or spill. */
    private static final class Dismantled {

        /** What it was placed from, back in its own model; null for a rig placed before that was kept. */
        final ItemStack shown;
        /** What was in it, for a container whose contents were its own. */
        final List<ItemStack> contents;
        /** Whether those go back inside the item rather than on the ground. */
        final boolean keepInside;

        Dismantled(ItemStack shown, List<ItemStack> contents, boolean keepInside) {
            this.shown = shown;
            this.contents = contents;
            this.keepInside = keepInside;
        }
    }

    // ---- growing --------------------------------------------------------

    /** When a piece was put down, in the game's own tick count, on its hitbox. */
    private final NamespacedKey placedAtKey;

    /** The stack an animated piece was placed from, on its hitbox. See {@link PlacedItem}. */
    private final NamespacedKey placedItemKey;

    /** Keeps the set of pieces that can grow. Null until wired. */
    private ModelGrowth growth;

    public void growth(ModelGrowth growth) {
        this.growth = growth;
    }

    /** The piece standing as {@code hitbox}, as the loaded content defines it. */
    public Optional<ModelInfo> infoOf(Interaction hitbox) {
        return idOf(hitbox).map(model::get);
    }

    /** The piece {@code id} as the loaded content defines it. */
    public Optional<ModelInfo> info(ContentId id) {
        return Optional.ofNullable(id == null ? null : model.get(id));
    }

    /**
     * When {@code hitbox} was put down, in game ticks, recording now for a
     * piece placed before anybody wrote that down — so a piece that was given
     * {@code grow:} by a later version of its pack starts counting from the
     * first time it is asked rather than growing at once.
     */
    long placedAt(Interaction hitbox) {
        Long stored = hitbox.getPersistentDataContainer().get(placedAtKey, PersistentDataType.LONG);
        if (stored != null) {
            return stored;
        }
        long now = hitbox.getWorld().getGameTime();
        hitbox.getPersistentDataContainer().set(placedAtKey, PersistentDataType.LONG, now);
        return now;
    }

    /**
     * Replaces a piece with the one it grows into, in the same block and
     * facing the same way.
     *
     * <p><strong>Not a break.</strong> No {@code ModelBreakEvent}, no
     * {@code remove} actions, no item given back, and no {@code ModelPlaceEvent}
     * or {@code place} actions for what replaces it: a sapling becoming a tree
     * is not somebody breaking a sapling and planting a tree, and a protection
     * plugin that answered either event would be answering a question nobody
     * asked. What the piece was HOLDING is a different matter — a disc, a
     * container's contents — and those are given back on the ground, because
     * they were never the piece's to lose.
     *
     * @return the new piece's hitbox
     */
    Interaction grow(Interaction hitbox, ModelInfo from, ModelInfo into) {
        Float stored = hitbox.getPersistentDataContainer().get(placedYawKey, PersistentDataType.FLOAT);
        float yaw = stored != null ? stored : hitbox.getLocation().getYaw();
        // A piece a plugin put down bigger grows into something as much bigger.
        float multiplier = multiplierOf(hitbox);
        Location where = hitbox.getLocation();
        Block block = where.getBlock();
        // Where it had been moved to, which the next stage keeps.
        double[] offset = ModelAdjust.offsetOf(hitbox.getPersistentDataContainer(), offsetKey);
        float turned = turnedOf(hitbox);
        Dismantled gone = dismantle(hitbox, from);
        if (where.getWorld() != null) {
            spill(where.getWorld(), where, gone.contents);
        }
        Interaction grown = place(block, into, yaw, null, multiplier);
        if (grown != null && adjust != null) {
            adjust.carry(grown, offset, turned);
        }
        return grown;
    }

    /** Puts a container's contents on the ground where it stood. */
    private static void spill(World world, Location where, List<ItemStack> contents) {
        for (ItemStack stack : contents) {
            world.dropItemNaturally(where.clone().add(0, 0.5, 0), stack);
        }
    }

    /** The displays a placement owns: several for a rig, one for a still piece. */
    private List<String> displayIdsOf(Interaction hitbox) {
        String joined = hitbox.getPersistentDataContainer().get(displayKey, PersistentDataType.STRING);
        if (joined == null || joined.isEmpty()) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        java.util.Collections.addAll(ids, joined.split(","));
        return ids;
    }

    private ContentId modelItem(ContentId id) {
        ModelInfo info = model.get(id);
        return info == null ? id : info.item();
    }

    /**
     * Every model placed within {@code radius} blocks of {@code centre}.
     *
     * <p>There is no index of placed models and deliberately never will be:
     * they are chunk-saved entities, so the world IS the index and cannot
     * drift out of step with itself. The cost is that finding them means
     * asking the world, which is why this takes a radius rather than
     * pretending a whole-server list is cheap.
     */
    public java.util.List<Interaction> near(Location centre, double radius) {
        java.util.List<Interaction> found = new java.util.ArrayList<>();
        if (centre == null || centre.getWorld() == null) {
            return found;
        }
        for (Entity entity : centre.getWorld().getNearbyEntities(centre, radius, radius, radius)) {
            if (entity instanceof Interaction && idOf((Interaction) entity).isPresent()) {
                found.add((Interaction) entity);
            }
        }
        return found;
    }

    /**
     * Whether a placed model is one the loaded content still knows about.
     *
     * <p>Deleting a content pack does not delete what was placed from it, and
     * should not: reinstalling the pack brings somebody's build back rather
     * than leaving a hole in it. But it does leave models standing that
     * nothing can explain, and being able to ask is the difference between a
     * mystery and a decision.
     */
    public boolean isOrphan(Interaction hitbox) {
        return idOf(hitbox).filter(model::containsKey).isEmpty();
    }

    /** The hitbox of the piece standing in {@code block}, or null. */
    public Interaction findAt(Block block) {
        Location centre = block.getLocation().add(0.5, 0.5, 0.5);
        for (Entity entity : block.getWorld().getNearbyEntities(centre, 0.5, 0.5, 0.5)) {
            // The piece standing IN this block, not any piece whose hitbox
            // reaches over it: a wide piece's box spans its neighbours, and
            // counting that refused a chair a block away from a wide wall.
            Location at = entity.getLocation();
            if (entity instanceof Interaction
                    && entity.getPersistentDataContainer().has(idKey, PersistentDataType.STRING)
                    && at.getBlockX() == block.getX() && at.getBlockY() == block.getY()
                    && at.getBlockZ() == block.getZ()) {
                return (Interaction) entity;
            }
        }
        return null;
    }
}
