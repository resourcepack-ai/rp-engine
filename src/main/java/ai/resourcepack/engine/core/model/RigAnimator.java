package ai.resourcepack.engine.core.model;

import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.Regions;
import ai.resourcepack.engine.api.Keyframe;
import ai.resourcepack.engine.api.Placement;
import ai.resourcepack.engine.api.event.ModelAnimationEndEvent;
import ai.resourcepack.engine.api.event.ModelAnimationEvent;
import ai.resourcepack.engine.core.Host;
import ai.resourcepack.engine.core.animation.RigMath;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Drives placed animation rigs: a repeating task samples each model's
 * animation on a per-placement clock and retimes every tracked part
 * display's transformation, letting vanilla's own display interpolation
 * tween the gaps into smooth motion — every other tick for a placed rig,
 * every tick for a carried one (see {@link #tick}). The math mirrors the editor's
 * viewport applier:
 * pose = T(pivot + position) * Rxyz * S * T(-pivot),
 * composed per program step, with the placement yaw baked in up front
 * (part displays spawn with entity yaw 0).
 *
 * A PLACED rig's part displays are ordinary persistent entities - after a
 * restart or chunk load they're re-tracked via the world scan in
 * {@link #start()} and {@link EntitiesLoadEvent}, keyed off the part-index
 * marker in their persistent data. A CARRIED one's are not: they belong to
 * something that rebuilds them, so a part that arrives out of a chunk naming a
 * yaw host is removed on the spot rather than tracked - see {@link #reaped}.
 */
public final class RigAnimator implements Listener {

    static final int PERIOD_TICKS = 2;
    /** PDC key holding a placement's chosen animation name, if it has one. */
    static final String ANIMATION_CHOICE_KEY = "rig-animation";

    /** PDC key holding a placed rig's size multiplier. See ModelPlacementListener. */
    static final String SCALE_KEY = "rig-scale";

    /**
     * PDC key marking a part that is worn by a living entity rather than
     * standing in a block space.
     *
     * <p>The one thing a bound part needs that a placed one does not: its yaw
     * is wherever its host is looking THIS tick, not the yaw somebody placed
     * it at. Everything else about animating it is identical, which is why
     * binding is a flag on a part rather than a second animator.
     */
    static final String BOUND_KEY = "rig-bound";

    /**
     * On a part display: the uuid of the {@link Interaction} its rig is
     * anchored on, which is also the marker that this part is CARRIED.
     *
     * <p>Two jobs, and the second is the load-bearing one. Its presence tells
     * {@link #yawOf} that this part is turned by its own entity yaw rather than
     * by the pose matrix — see there for why a carried rig must not bake a
     * changing yaw into a transform that is only re-sent every
     * {@link #PERIOD_TICKS} ticks.
     *
     * <p>Written by {@code RigCarrier} and by nothing else.
     *
     * <p>Its presence on a part that has just come out of a CHUNK is also what
     * makes that part garbage — see {@link #reaped}.
     */
    static final String YAW_HOST_KEY = "rig-yaw-host";

    /**
     * PDC key holding the overlays a part is playing: {@code index:startTick}
     * pairs, semicolon separated.
     *
     * <p>Its own key rather than a second copy of the base machinery, and the
     * base path is untouched. A rig with no overlays behaves byte for byte as
     * it did before layers existed \u2014 which matters, because this is the most
     * load-bearing code in the plugin and every pushed rig in the world runs
     * through it.
     */
    static final String OVERLAY_KEY = "rig-overlays";

    /**
     * On a bound part: degrees added to its host's heading, for a custom mob
     * whose model was built facing another way than the mob walks.
     */
    static final String TURN_KEY = "rig-turn";

    /**
     * On a bound part: the pivot, in model pixels as {@code x,y,z}, of a head
     * bone named by the mob rather than by an {@code h_} prefix. Its presence
     * is what makes the part look at the target; see {@code HeadLook}.
     */
    static final String HEAD_PIVOT_KEY = "rig-head-pivot";

    /**
     * On a part that has outlived its host on purpose: a custom mob's death
     * animation. Non-persistent as well, so this only matters if something
     * saved one anyway — and then it is garbage on sight (see {@link #reaped}).
     */
    static final String DYING_KEY = "rig-dying";

    /**
     * On a released part (see {@code BoundModels.release}): the ground lift it
     * had while its host was alive, in blocks, so a death animation that
     * outlives the body stays standing where the body stood. See
     * {@link #applyGroundLift}.
     */
    static final String LIFT_KEY = "rig-lift";

    /**
     * How far above a model's floor an item display draws its entity
     * position: a display renders its model centred, so pixel 8 is the
     * entity and pixel 0 is half a block below it.
     */
    private static final float HALF_BLOCK = 0.5f;
    private static final int RANGE_SCAN_INTERVAL = 5;
    /** How often a playhead somebody drives every tick is also written down. See {@link #seekParts}. */
    private static final int SEEK_WRITE_TICKS = 20;

    private final Host host;
    private final RigStore rigs;
    private final BoneParts bones;
    private final NamespacedKey modelKey;
    private final NamespacedKey partKey;
    private final NamespacedKey yawKey;
    private final NamespacedKey animationStartKey;
    private final NamespacedKey activeAnimationKey;
    private final NamespacedKey animationKey;
    private final NamespacedKey scaleKey;
    private final NamespacedKey displayKey;
    private final NamespacedKey displaysKey;
    private final NamespacedKey boundKey;
    private final NamespacedKey yawHostKey;
    private final NamespacedKey overlayKey;
    private final NamespacedKey turnKey;
    private final NamespacedKey headPivotKey;
    private final NamespacedKey dyingKey;
    private final NamespacedKey liftKey;
    private final StandingHosts standing = new StandingHosts();

    private final Map<UUID, ItemDisplay> tracked = new ConcurrentHashMap<>();
    private final Map<UUID, Interaction> hitboxes = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> rangeOccupants = new ConcurrentHashMap<>();
    // part display id -> its hitbox id. A display holds no back-reference, so
    // without this the code API's placementOf(display) has to read every
    // tracked hitbox's id list to find the one that claims it. Built from the
    // hitbox's own list when it's tracked, so it needs nothing at spawn time.
    private final Map<UUID, UUID> hitboxOfDisplay = new ConcurrentHashMap<>();

    /**
     * A crossfade in progress, per part display.
     *
     * <p><strong>In memory on purpose.</strong> A fade is a fraction of a
     * second, so a chunk unload or a restart in the middle of one costs
     * nothing worth persisting — the part arrives at the new pose the moment
     * it is tracked again, which is where it was going anyway. Writing it to
     * persistent data would be nine floats per step on every part on every
     * tick of every transition, saved to a world, to smooth something already
     * over.
     */
    private final Map<UUID, Fade> fades = new ConcurrentHashMap<>();

    /**
     * Playheads set by {@link #seek}, per part display: how far into the
     * animation it is in seconds, the tick that was said on, the animation it
     * was said of, and the tick it was last written down.
     *
     * <p><strong>In memory because a tick is not fine enough.</strong> The
     * clock every other animation runs on is a start TICK in persistent data,
     * which is exact for what it was built for - an animation that started
     * when it started. A caller driving the playhead itself is a different
     * thing: it hands over a smooth number twenty times a second, and rounding
     * each one to the nearest tick puts a fifty-millisecond stagger into
     * something that was smooth. On a wheel cycle turning eight times a
     * revolution that stagger is nearly sixty degrees of wheel, which reads as
     * wheels shaking rather than turning.
     *
     * <p>Read only while FRESH - one tick - so a rig nobody is driving any
     * more goes back to its own clock rather than freezing on the last number
     * anybody said. Losing these on a restart is the same: the rig resumes on
     * its start tick, and whoever was driving it says so again next tick.
     */
    private final Map<UUID, double[]> driven = new ConcurrentHashMap<>();

    /**
     * What each display was last posed as: which animation, so a change is
     * visible, and the values it was posed WITH, so a change can fade from
     * them. The values are the base animation's alone — overlays and the head
     * look compose on top of a fade the same way they compose on top of
     * anything else.
     */
    private final Map<UUID, Posed> posed = new ConcurrentHashMap<>();

    /** How often each part nothing carries is posed, by how far off the nearest player is. See {@link #due}. */
    private final Map<UUID, Reach> reaches = new ConcurrentHashMap<>();
    /** Where everybody is, a row of {@code x, y, z} per player by world, as of {@link #crowdAt}. */
    private final Map<UUID, double[]> crowds = new HashMap<>();
    private long crowdAt = Long.MIN_VALUE;

    /** The ids in a hitbox's list of displays, by the list as written: asked for every tick of a driven rig. */
    private final Map<String, UUID[]> idLists = new ConcurrentHashMap<>();
    private static final int ID_LISTS_KEPT = 4096;

    /**
     * Within this many blocks of somebody (times the rig's own scale) a part
     * is posed every pass; past it every second one, and past
     * {@link #REMOTE} every fourth, each tweened over the whole of the longer
     * gap. A client draws a display to 64 blocks at the game's own setting.
     */
    private static final double NEAR = 48;
    private static final double REMOTE = 80;
    /** Passes between poses where nobody is near enough to be sent the part at all: housekeeping only. */
    private static final int UNSEEN_PASSES = 20;
    /** Ticks before a part's distance is measured again. Short, so one somebody teleports to is awake at once. */
    private static final int REACH_TICKS = 10;

    /** See {@link #reaches}. */
    private static final class Reach {
        int passes = 1;
        long until;

        /** What the client is given to reach each pose: the gap to the next. */
        int glide() {
            return passes >= UNSEEN_PASSES ? PERIOD_TICKS : PERIOD_TICKS * passes;
        }
    }

    /**
     * The body attitude of each CARRIED rig, keyed by its yaw host: pitch
     * then roll, degrees. See {@link #tilt}.
     *
     * <p>A rig with no entry sits level, which is every placed rig and every
     * carried one whose carrier has never tilted it.
     */
    private final Map<UUID, float[]> tilts = new ConcurrentHashMap<>();

    /**
     * A carried rig's steering: the animation that is its steering, and how
     * far through it the wheels are, 0 full left to 1 full right. Keyed by
     * yaw host, like {@link #tilts}. See {@link #steer}.
     */
    private record Steering(String animation, double fraction) {
    }

    private final Map<UUID, Steering> steers = new ConcurrentHashMap<>();

    /**
     * A carried rig's authored parent transform, in model space.
     *
     * <p>Vehicles need only {@link #tilt}; an animated emote prop may hang
     * under a posed hand, carry an offset and have its own outer keyframes.
     * That complete matrix must wrap every model bone before ItemDisplay's
     * coordinate conversion, or the model animates at the world origin while
     * the player reaches somewhere else.
     */
    private final Map<UUID, Matrix4f> carrierPoses = new ConcurrentHashMap<>();

    /**
     * The most any one send of a crossfade turns a bone, in degrees.
     *
     * <p>The fade is composed here, about each bone's own pivot, so every pose
     * it sends is one the rig can hold — but the client still tweens between
     * consecutive sends, translation and rotation separately, and a bone
     * turning about a pivot away from the entity's origin bulges outward
     * mid-tween by {@code r(1 - cos(step/2))}. At 25 degrees that is two and
     * a half percent of the pivot distance: a third of a pixel on a wheel a
     * block and a quarter from the middle of the model, which is where a
     * go-kart's are, and less than its own drive cycle turns them between
     * sends. Half a turn, the most the short way round can be, is therefore
     * eight sends — eight ticks, since a carried rig is sent every tick — and
     * a change of twenty degrees is one, which is to say an ordinary frame.
     *
     * <p>Only a carried rig fades by this; a placed one fades over the
     * seconds its author set. The knob. Smaller is smoother and slower to
     * arrive; larger is the bulge coming back.
     */
    static final float FADE_DEGREES_PER_SEND = 25f;

    /**
     * How long the client is given to reach each pose of a CARRIED rig, which
     * is sent every tick: exactly the send rate, and NOT the tick longer that
     * {@link DisplayLatency#glideTicks} gives a moved thing.
     *
     * <p>That extra tick is right for a position and wrong for a part turning
     * about a pivot away from the entity's origin, and the go-kart showed why
     * within the hour: a tween longer than the send rate is re-armed from the
     * RENDERED pose every tick, and the client renders translation and
     * rotation as two separately smoothed quantities. Each settles a step
     * behind its target, but a lagged translation and a lagged rotation do
     * not describe the same angle — so the wheel's centre came to rest about a
     * pixel off its axle and circled it at the spin rate, which read as the
     * wheel orbiting an axis bigger than itself. With the tween finishing as
     * the next pose lands, each one runs from the last pose sent to the next,
     * the two components stay in step, and the residual is a sixth of a
     * pixel on that wheel. A pose that arrives a tick late then holds for a
     * tick rather than gliding on, which on a spinning wheel is fifteen
     * degrees late and nothing to see.
     *
     * <p>The real answer, recorded here for when someone has a day for it, is
     * for a part display to sit AT its pivot with its geometry re-centred, so
     * the transform is a rotation alone and the client has no translation to
     * tween at all — see AGENTS.md.
     */
    static final int CARRIED_GLIDE_TICKS = 1;

    /** What a display was last posed as. See {@link #posed}. */
    private static final class Posed {

        int index;
        /**
         * Whether it is carried, so the in-between tick can find the parts
         * that are posed every tick without reading every tracked display's
         * persistent data. Learned on the first full pass — see {@link #tick}.
         */
        boolean carried;
        /** A carried part's yaw host, and the text it was read from: parsed once. */
        String hostText;
        UUID host;
        /**
         * What a carried part's last finished pose was made from. Nothing of
         * it having changed, the pose has not either: a parked vehicle.
         */
        RigStore.Rig madeOf;
        double madeAt;
        float[] madeTilt;
        Steering madeSteering;
        /** Per program step, or null at rest. */
        float[][] values;
        /**
         * Per program step, the rotation a step is HOLDING because the cycle
         * playing says nothing about a bone the last one spun — or null for a
         * step that follows its cycle. Null as a whole when nothing is held,
         * which is nearly always. See {@link #heldAfter}.
         */
        float[][] held;
    }

    /** Where a part was when its animation changed, and how long it has to arrive. */
    private static final class Fade {

        /** The pose it left, per program step, or null for rest. */
        private final float[][] from;
        /** The whole turns each rotation goes by, decided when it started. See RigMath.turnsBetween. */
        private final float[][] turns;
        private final long startedTick;
        private final int ticks;

        Fade(float[][] from, float[][] turns, long startedTick, int ticks) {
            this.from = from;
            this.turns = turns;
            this.startedTick = startedTick;
            this.ticks = ticks;
        }

        /** 0 at the moment it started, 1 when it is over. */
        float progress(long now) {
            if (ticks <= 0) return 1f;
            return (float) Math.min(1, Math.max(0, (now - startedTick) / (double) ticks));
        }
    }
    private Tasks.Handle task;
    /** What is booked to say a placement's one-shot has finished, by its hitbox. */
    private final Map<UUID, Tasks.Handle> endings = new ConcurrentHashMap<>();
    /** Each part's pose and each hitbox's range scan, on the thread that owns it (its region's, on Folia). */
    private Regions.Fanout<ItemDisplay> posing;
    private Regions.Fanout<Interaction> scanning;
    /** Ticks since start. The odd ones are the carried-only passes; see tick. */
    private long clock;
    private int rangeScanCountdown;
    /**
     * How to turn a hitbox into the handle {@link ModelAnimationEvent} carries.
     *
     * <p>Set once by the library at startup rather than passed in, because the
     * thing that builds placements is itself built on top of this animator -
     * and an event nobody can listen to yet is not worth a constructor cycle.
     */
    private java.util.function.Function<Interaction, Placement> placements;

    public RigAnimator(Host host, RigStore rigs) {
        this.host = host;
        this.rigs = rigs;
        this.bones = new BoneParts(host);
        this.modelKey = host.key("model-id");
        this.partKey = host.key("part-index");
        this.yawKey = host.key("rig-yaw");
        this.animationStartKey = host.key("rig-animation-start");
        this.activeAnimationKey = host.key("rig-active-animation");
        this.animationKey = host.key(ANIMATION_CHOICE_KEY);
        this.scaleKey = host.key(SCALE_KEY);
        this.displayKey = host.key("display-uuid");
        this.displaysKey = host.key("display-uuids");
        this.boundKey = host.key(BOUND_KEY);
        this.yawHostKey = host.key(YAW_HOST_KEY);
        this.overlayKey = host.key(OVERLAY_KEY);
        this.turnKey = host.key(TURN_KEY);
        this.headPivotKey = host.key(HEAD_PIVOT_KEY);
        this.dyingKey = host.key(DYING_KEY);
        this.liftKey = host.key(LIFT_KEY);
    }

    public void placements(java.util.function.Function<Interaction, Placement> placements) {
        this.placements = placements;
    }

    public void start() {
        posing = new Regions.Fanout<>(host.plugin());
        scanning = new Regions.Fanout<>(host.plugin());
        task = Tasks.globalTimer(host.plugin(), this::tick, 1, 1);
        // Pick up rigs already standing in loaded chunks (plugin reload,
        // server restart). Unloaded ones arrive via EntitiesLoadEvent.
        java.util.concurrent.atomic.AtomicInteger orphans = new java.util.concurrent.atomic.AtomicInteger();
        Regions.loaded(host.plugin(), ItemDisplay.class, display -> {
            if (reaped(display)) {
                orphans.incrementAndGet();
                return;
            }
            track(display);
        });
        Regions.loaded(host.plugin(), Interaction.class, this::track);
        if (Regions.folia()) {
            // Each region reads its own chunks on its next tick; by two
            // seconds every one has had its say.
            Tasks.globalLater(host.plugin(), () -> reportReaped(orphans.get()), 40);
        } else {
            reportReaped(orphans.get());
        }
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        tracked.clear();
        hitboxes.clear();
        rangeOccupants.clear();
        hitboxOfDisplay.clear();
        fades.clear();
        driven.clear();
        posed.clear();
        carrierPoses.clear();
        reaches.clear();
        idLists.clear();
        crowds.clear();
    }

    /**
     * Takes out a carried rig part that has outlived whatever was carrying it,
     * and says whether it did.
     *
     * <p>A part naming a yaw host is CARRIED — it belongs to a vehicle or to an
     * emote prop, both of which rebuild their art from scratch every time they
     * are adopted. The host {@code RigCarrier} spawns to anchor it has never
     * been persistent, so a part that names one and arrives out of a chunk
     * cannot be reunited with anything: the session that owned it has ended,
     * and the owner has already spawned itself a fresh set. Nothing else in the
     * engine would ever look at it again, and nothing would ever remove it.
     *
     * <p>That is not hypothetical. Carried parts were spawned persistent until
     * 0.1.50, and each one that was saved stayed saved — a chunk unload, a
     * {@code /rpe reload} and a restart each left another full set of displays
     * standing in the same spot, invisible in the sense that nothing could find
     * them but drawn, posed every tick and written back to disk for ever. One
     * demo vehicle parked in a lobby reached fifty thousand of them and pushed
     * its entity chunk past Paper's oversized-chunk limit.
     *
     * <p>Spawning them non-persistent is what stops it happening again; this is
     * what clears up what a jar without that already wrote, and the reason it
     * is a standing rule rather than a one-off migration is that the invariant
     * it enforces — <em>a carried part out of a chunk is garbage</em> — is true
     * whatever went wrong upstream to save one.
     *
     * <p>The host is still looked up rather than assumed gone, so a live rig is
     * never eaten if the anchor is ever made to survive a restart.
     */
    private boolean reaped(Entity entity) {
        if (!(entity instanceof ItemDisplay)) {
            return false;
        }
        PersistentDataContainer marks = entity.getPersistentDataContainer();
        // A part let go for a death animation is never meant to be saved; if
        // one was, its animation ended long ago.
        if (marks.has(dyingKey, PersistentDataType.BYTE)) {
            entity.remove();
            return true;
        }
        // A BOUND part arrives out of a chunk riding its host, because a
        // passenger is saved inside its vehicle. One riding nothing is a part
        // whose host was removed under it (a respawned NPC, a mob a plugin
        // deleted, a death before 0.2.51), and nothing will ever dress a
        // bare display again.
        if (marks.has(boundKey, PersistentDataType.STRING) && entity.getVehicle() == null) {
            entity.remove();
            return true;
        }
        String anchor = entity.getPersistentDataContainer().get(yawHostKey, PersistentDataType.STRING);
        if (anchor == null) {
            return false;
        }
        Entity host;
        try {
            host = Bukkit.getEntity(UUID.fromString(anchor));
        } catch (IllegalArgumentException e) {
            // An id that is not one can never name anything, which makes this
            // the same answer for a simpler reason.
            host = null;
        }
        if (host != null) {
            return false;
        }
        entity.remove();
        return true;
    }

    /**
     * A worn part whose host has gone, removed now rather than when its chunk
     * next loads.
     *
     * <p>A removed mount EJECTS its passengers, so a mob that vanished under
     * its model (a peaceful despawn, a natural mob walked away from, another
     * plugin's {@code remove()}, {@code /kill} of the mob alone) left every
     * part standing where it was until {@link #reaped} saw it on the next
     * load. Every worn part is posed every pass anyway, so this is one
     * vehicle check there: riding nothing, not let go for a death animation,
     * and its host no longer in the world. The last is what keeps a part that
     * is only briefly unmounted (its host being teleported) where it is. A
     * host unloaded with its chunk takes the part with it, so it never gets
     * here.
     */
    private boolean orphaned(ItemDisplay display, PersistentDataContainer pdc, String bound) {
        if (bound == null || display.getVehicle() != null || pdc.has(dyingKey, PersistentDataType.BYTE)) {
            return false;
        }
        Entity host;
        try {
            host = Bukkit.getEntity(UUID.fromString(bound));
        } catch (IllegalArgumentException e) {
            host = null;
        }
        if (host != null && host.isValid()) {
            return false;
        }
        tracked.remove(display.getUniqueId());
        fades.remove(display.getUniqueId());
        posed.remove(display.getUniqueId());
        reaches.remove(display.getUniqueId());
        display.remove();
        return true;
    }

    /** Says what {@link #reaped} took out, once per sweep rather than once per part. */
    private void reportReaped(int orphans) {
        if (orphans > 0) {
            host.logger().info(Messages.get("console.models.removed-orphaned-rig-part-left", "count", orphans));
        }
    }

    /** Registers an entity if it's one of our moving rig part displays. */
    void track(Entity entity) {
        if (entity instanceof Interaction) {
            PersistentDataContainer pdc = entity.getPersistentDataContainer();
            if (pdc.has(modelKey, PersistentDataType.STRING)
                && (pdc.has(displaysKey, PersistentDataType.STRING) || pdc.has(displayKey, PersistentDataType.STRING))) {
                hitboxes.put(entity.getUniqueId(), (Interaction) entity);
                indexDisplays((Interaction) entity);
            }
            return;
        }
        if (!(entity instanceof ItemDisplay)) return;
        PersistentDataContainer pdc = entity.getPersistentDataContainer();
        if (!pdc.has(partKey, PersistentDataType.INTEGER)) return;
        String modelId = pdc.get(modelKey, PersistentDataType.STRING);
        Integer partIndex = pdc.get(partKey, PersistentDataType.INTEGER);
        RigStore.Rig rig = rigs.get(modelId);
        RigStore.Part part = rig != null && rig.parts != null && partIndex != null
                && partIndex >= 0 && partIndex < rig.parts.size()
                ? rig.parts.get(partIndex)
                : null;

        // Before the early-out below, because a bone's behaviour has nothing
        // to do with whether it animates: a seat on a still bone is a chair,
        // and a hitbox on one is most of a statue. Rebuilt rather than saved,
        // so a rig whose bones were renamed gets the right set back on the
        // next reload; attach clears before it builds.
        if (part != null) {
            bones.attach((ItemDisplay) entity, part);
        }

        boolean worn = pdc.has(boundKey, PersistentDataType.STRING);
        if (part != null && !RigAnimations.hasAnimationProgram(part) && !worn) {
            // Static remainder parts keep their entity yaw and never need
            // transformation metadata resent by the animation task. A WORN
            // one does: its host turns and walks over uneven ground, and both
            // reach the part only through its matrix (see poseWornStill).
            return;
        }
        if (worn && (entity.getLocation().getYaw() != 0f || entity.getLocation().getPitch() != 0f)) {
            // A worn part's heading is all in its matrix. One spawned by a jar
            // that left its host's yaw on the entity would turn twice.
            entity.setRotation(0f, 0f);
        }
        // In world game ticks, so parts placed in the same tick stay in phase
        // across chunk loads and restarts. Older rigs start when first tracked.
        if (!pdc.has(animationStartKey, PersistentDataType.LONG)) {
            pdc.set(animationStartKey, PersistentDataType.LONG, entity.getWorld().getGameTime());
        }
        tracked.put(entity.getUniqueId(), (ItemDisplay) entity);
    }

    /** The sub-entities bones asked for, so the listener can read them. */
    public BoneParts bones() {
        return bones;
    }

    /**
     * Tilts a carried rig: pitch nose-up and roll right-side-down, degrees,
     * composed into every moving part's matrix ahead of its animation.
     *
     * <p>This is how a vehicle's body follows the ground under it while its
     * wheels go on turning: the attitude is a rotation of the whole rig about
     * its shared anchor, so it goes in front of the animation exactly where
     * the placement yaw would for a placed rig. Level is the absence of an
     * entry rather than a zero one, so a rig that has never been tilted costs
     * nothing here — and a carried part with an entry is posed every tick
     * even when nothing animates it, because its matrix is now changing.
     *
     * @param yawHost the rig's yaw host, which is what a carried rig is
     *                keyed by everywhere else
     */
    void tilt(UUID yawHost, float pitch, float roll) {
        if (yawHost == null) return;
        if (Math.abs(pitch) < 0.05f && Math.abs(roll) < 0.05f) {
            tilts.remove(yawHost);
        } else {
            tilts.put(yawHost, new float[] {pitch, roll});
        }
    }

    /**
     * Poses a carried rig's steering animation at {@code fraction} of its
     * length, over and outside whatever it is playing; null clears it.
     *
     * <p>Outside, because the bones it moves are usually the same wheels the
     * base animation spins: a spin about the axle composed INSIDE a turn about
     * the vertical is a wheel that turns with the steering, while the other
     * order tips the spinning wheel over and it wobbles. See
     * {@code VehicleInfo.steering}.
     */
    void steer(UUID yawHost, String animation, double fraction) {
        if (yawHost == null) return;
        if (animation == null || !Double.isFinite(fraction)) {
            steers.remove(yawHost);
        } else {
            steers.put(yawHost, new Steering(animation, Math.max(0, Math.min(1, fraction))));
        }
    }

    /**
     * The steering animation's pose for this part, as a matrix to compose
     * outside everything else, or null when it does not move the part.
     */
    private static Matrix4f steeringPose(RigStore.Rig rig, RigStore.Part part, Steering steering) {
        if (steering == null) return null;
        RigStore.Animation animation = RigAnimations.animationAt(rig,
                RigAnimations.findAnimationIndexByName(rig, steering.animation()));
        if (animation == null || !RigAnimations.moves(animation, part)) return null;
        double t = steering.fraction() * Math.max(0, animation.length);
        Matrix4f s = new Matrix4f();
        for (RigStore.Step step : part.program) {
            RigMath.applyStep(s, animation.animators, step.target, step.pivot, t);
        }
        return s;
    }

    /** Sets or clears the model-space parent transform of a carried rig. */
    void carrierPose(UUID yawHost, Matrix4f pose) {
        if (yawHost == null) return;
        if (pose == null) {
            carrierPoses.remove(yawHost);
        } else {
            carrierPoses.put(yawHost, new Matrix4f(pose));
        }
    }

    /**
     * The body attitude as a rotation in a display's local frame — the
     * model's front at -z, its right at +x — nose-up a positive turn about x
     * and right-side-down a negative turn about z, roll first and pitch on
     * top. The single-display vehicle model composes the same rotation the
     * same way; the two have to look identical.
     */
    static Matrix4f tiltMatrix(float pitch, float roll) {
        return new Matrix4f()
                .rotateX((float) Math.toRadians(pitch))
                .rotateZ((float) -Math.toRadians(roll));
    }

    /** Whether this part display has an animation program, which is whether the tick poses it at all. */
    boolean animates(ItemDisplay display) {
        PersistentDataContainer pdc = display.getPersistentDataContainer();
        String modelId = pdc.get(modelKey, PersistentDataType.STRING);
        Integer partIndex = pdc.get(partKey, PersistentDataType.INTEGER);
        RigStore.Rig rig = modelId == null ? null : rigs.get(modelId);
        if (rig == null || rig.parts == null || partIndex == null
                || partIndex < 0 || partIndex >= rig.parts.size()) {
            return false;
        }
        return RigAnimations.hasAnimationProgram(rig.parts.get(partIndex));
    }

    void untrack(UUID id) {
        tracked.remove(id);
        fades.remove(id);
        driven.remove(id);
        posed.remove(id);
        reaches.remove(id);
        carrierPoses.remove(id);
    }

    void untrackHitbox(UUID id) {
        hitboxes.remove(id);
        rangeOccupants.remove(id);
        hitboxOfDisplay.values().removeIf(id::equals);
    }

    /** Records which hitbox owns each of its part displays. See hitboxOfDisplay. */
    private void indexDisplays(Interaction hitbox) {
        PersistentDataContainer pdc = hitbox.getPersistentDataContainer();
        String joined = pdc.get(displaysKey, PersistentDataType.STRING);
        if (joined == null) joined = pdc.get(displayKey, PersistentDataType.STRING);
        if (joined == null || joined.isEmpty()) return;
        for (String raw : joined.split(",")) {
            try {
                hitboxOfDisplay.put(UUID.fromString(raw), hitbox.getUniqueId());
            } catch (IllegalArgumentException ignored) {
                // A malformed or stale id costs that one part its back-reference
                // and nothing else, exactly as in displaysOf.
            }
        }
    }

    /** Immediate one-off pose - placement calls this so a freshly spawned rig never flashes unrotated. */
    void poseNow(ItemDisplay display) {
        pose(display, true);
    }

    /**
     * Starts the animation this placement plays for the event: its chosen one
     * where that claims the trigger, else the first claimant. All rig parts
     * receive the same clock.
     */
    boolean trigger(Interaction hitbox, String triggerType) {
        return trigger(hitbox, triggerType, null);
    }

    /**
     * As {@link #trigger(Interaction, String)}, naming whoever set it off.
     *
     * <p>Only so {@link ModelAnimationEvent} can say who clicked. Nothing about
     * the animation itself depends on it - a rig plays the same whoever is
     * standing in front of it.
     */
    boolean trigger(Interaction hitbox, String triggerType, Player player) {
        PersistentDataContainer pdc = hitbox.getPersistentDataContainer();
        String modelId = pdc.get(modelKey, PersistentDataType.STRING);
        RigStore.Rig rig = rigs.get(modelId);
        int animationIndex = RigAnimations.findAnimationIndex(rig, triggerType, pdc.get(animationKey, PersistentDataType.STRING));
        return animationIndex >= 0 && startAnimation(hitbox, rig, animationIndex, causeOf(triggerType), player);
    }

    /** Which cause an event should report for a trigger type. */
    private static ModelAnimationEvent.Cause causeOf(String triggerType) {
        if (RigAnimations.TRIGGER_PLACE.equals(triggerType)) return ModelAnimationEvent.Cause.PLACE;
        if (RigAnimations.TRIGGER_RIGHT_CLICK.equals(triggerType)) return ModelAnimationEvent.Cause.RIGHT_CLICK;
        if (RigAnimations.TRIGGER_LEFT_CLICK.equals(triggerType)) return ModelAnimationEvent.Cause.LEFT_CLICK;
        if (RigAnimations.TRIGGER_RANGE.equals(triggerType)) return ModelAnimationEvent.Cause.RANGE;
        return ModelAnimationEvent.Cause.API;
    }

    boolean hasTrigger(String modelId, String triggerType) {
        return RigAnimations.findAnimationIndex(rigs.get(modelId), triggerType) >= 0;
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        int orphans = 0;
        for (Entity entity : event.getEntities()) {
            if (reaped(entity)) {
                orphans++;
                continue;
            }
            track(entity);
        }
        reportReaped(orphans);
    }

    /**
     * Every tick for a CARRIED rig, every {@link #PERIOD_TICKS} for a placed
     * one.
     *
     * <p>The client tweens each send it is given, translation and rotation
     * separately, and a part turning about a pivot away from the entity's
     * origin bulges outward mid-tween by {@code r(1 - cos(step/2))}. A placed
     * rig's animations are slow enough for that to be nothing at ten sends a
     * second. A vehicle's wheels are not: a go-kart's wheels sit a block and a
     * quarter from the middle of the model and its drive cycle turns them
     * thirty degrees between sends, which is two thirds of a pixel of every
     * wheel breathing in and out ten times a second — a shimmer its driver
     * reported as the wheels being "really jittery" going forwards, and not in
     * reverse, whose cycle happens to turn them half as fast. Sending every
     * tick halves the step, which quarters the bulge, and a carried rig's
     * animated parts are few enough that the packets are nothing.
     */
    private void tick() {
        boolean everyone = (++clock & 1) == 0;
        Iterator<Map.Entry<UUID, ItemDisplay>> it = tracked.entrySet().iterator();
        while (it.hasNext()) {
            ItemDisplay display = it.next().getValue();
            // Removed (broken rig) or unloaded with its chunk - either way,
            // drop it; a chunk reload re-tracks via EntitiesLoadEvent.
            if (!display.isValid()) {
                it.remove();
                // And the bookkeeping that hangs off it. Both are keyed by
                // entity id and nothing else prunes them, so a server whose
                // rigs load and unload all day would grow two maps for ever.
                fades.remove(display.getUniqueId());
                posed.remove(display.getUniqueId());
                reaches.remove(display.getUniqueId());
                driven.remove(display.getUniqueId());
                continue;
            }
            if (!everyone) {
                // The in-between tick belongs to carried parts alone. One no
                // pose has seen yet waits for the full pass, which is where
                // it learns what it is.
                Posed was = posed.get(display.getUniqueId());
                if (was == null || !was.carried) continue;
            } else if (!due(display)) {
                continue;
            }
            posing.on(display, display, d -> pose(d, false));
        }
        if (everyone && --rangeScanCountdown <= 0) {
            rangeScanCountdown = RANGE_SCAN_INTERVAL;
            scanRanges();
        }
    }

    /**
     * Whether this pass poses the part, by how far away the nearest player is.
     *
     * <p>Every pose of a part is a packet to everybody it is tracked by, and a
     * server's models are mostly far from any one player: a tracked display is
     * sent to 128 blocks and drawn to 64. So the far ones are sent less often
     * and tweened over longer, and one nobody is sent is only looked in on.
     * A carried part is always due, for the reason {@link #tick} gives.
     */
    private boolean due(ItemDisplay display) {
        // Off Folia only: a region may not go reading where every player is.
        if (Regions.folia()) return true;
        UUID id = display.getUniqueId();
        Posed was = posed.get(id);
        if (was != null && was.carried) return true;
        Reach reach = reaches.get(id);
        if (reach == null) {
            reach = new Reach();
            reaches.put(id, reach);
        }
        if (clock >= reach.until) {
            reach.until = clock + REACH_TICKS;
            reach.passes = passes(display);
        }
        return (clock >> 1) % reach.passes == 0;
    }

    private int passes(ItemDisplay display) {
        if (clock >= crowdAt + REACH_TICKS || clock < crowdAt) {
            crowdAt = clock;
            crowds.clear();
            for (World world : Bukkit.getWorlds()) {
                List<Player> players = world.getPlayers();
                if (players.isEmpty()) continue;
                double[] at = new double[players.size() * 3];
                int i = 0;
                for (Player player : players) {
                    Location where = player.getLocation();
                    at[i++] = where.getX();
                    at[i++] = where.getY();
                    at[i++] = where.getZ();
                }
                crowds.put(world.getUID(), at);
            }
        }
        World world = display.getWorld();
        double[] crowd = crowds.get(world.getUID());
        if (crowd == null) return UNSEEN_PASSES;
        Location at = display.getLocation();
        double nearest = Double.MAX_VALUE;
        for (int i = 0; i < crowd.length; i += 3) {
            double dx = crowd[i] - at.getX();
            double dy = crowd[i + 1] - at.getY();
            double dz = crowd[i + 2] - at.getZ();
            nearest = Math.min(nearest, dx * dx + dy * dy + dz * dz);
        }
        Float scale = display.getPersistentDataContainer().get(scaleKey, PersistentDataType.FLOAT);
        return passes(Math.sqrt(nearest), scale == null ? 1 : scale, (world.getViewDistance() + 2) * 16);
    }

    /** Passes between poses for a part this far from anybody, {@code sent} being as far as a chunk ever is. */
    static int passes(double nearest, double scale, double sent) {
        double size = Double.isFinite(scale) && scale > 1 ? scale : 1;
        if (nearest <= NEAR * size) return 1;
        // Past what a client can be sent, and never nearer than the furthest tracking range.
        if (nearest > Math.max(sent, 192)) return UNSEEN_PASSES;
        return nearest <= REMOTE * size ? 2 : 4;
    }

    private int glideOf(ItemDisplay display) {
        Reach reach = reaches.get(display.getUniqueId());
        return reach == null ? PERIOD_TICKS : reach.glide();
    }

    /** The yaw host a carried part names, parsed once per part. */
    private static UUID hostOf(Posed was, String text) {
        if (!text.equals(was.hostText)) {
            was.hostText = text;
            try {
                was.host = UUID.fromString(text);
            } catch (IllegalArgumentException e) {
                was.host = null;
            }
        }
        return was.host;
    }

    private void pose(ItemDisplay display, boolean forceRestPose) {
        PersistentDataContainer pdc = display.getPersistentDataContainer();
        String boundTo = pdc.get(boundKey, PersistentDataType.STRING);
        boolean bound = boundTo != null;
        if (orphaned(display, pdc, boundTo)) {
            return;
        }
        String modelId = pdc.get(modelKey, PersistentDataType.STRING);
        Integer partIndex = pdc.get(partKey, PersistentDataType.INTEGER);
        if (modelId == null || partIndex == null) return;
        RigStore.Rig rig = rigs.get(modelId);
        if (rig == null || rig.parts == null || partIndex < 0 || partIndex >= rig.parts.size()) {
            // The rig changed shape under a placement already in the world,
            // usually a re-push that renumbered parts. Returning here left a
            // part caught mid-animation hidden or displaced forever, so put it
            // back to rest; it stays tracked and resumes if the rig returns.
            // A worn one is a still model on a mob (it has no rig at all) and
            // goes on following its host.
            if (bound) {
                poseWornStill(display, pdc);
            } else {
                applyRestPose(display, pdc);
            }
            return;
        }
        RigStore.Part part = rig.parts.get(partIndex);
        if (!RigAnimations.hasAnimationProgram(part)) {
            if (bound) {
                poseWornStill(display, pdc);
                return;
            }
            // Covers a part tracked before its rig manifest became available.
            tracked.remove(display.getUniqueId());
            return;
        }
        String carrier = pdc.get(yawHostKey, PersistentDataType.STRING);
        boolean carried = carrier != null;
        // A CARRIED part is turned by its entity, so its matrix has no yaw: see yawOf.
        Float yaw = carried ? Float.valueOf(0f) : yawOf(display, pdc, bound);
        Long animationStart = pdc.get(animationStartKey, PersistentDataType.LONG);

        Integer activeIndex = pdc.get(activeAnimationKey, PersistentDataType.INTEGER);
        double elapsed = animationStart == null
            ? 0
            : Math.max(0, display.getWorld().getGameTime() - animationStart) / 20.0;
        // A playhead somebody is driving beats the start tick, to the fraction
        // of a tick they gave. See `driven`.
        Double drivenAt = drivenElapsed(display, rig, activeIndex);
        if (drivenAt != null) {
            elapsed = drivenAt;
        }
        // The choice decides the resting loop too, not just one-shots: two
        // animations can both claim `loop`.
        // A carried rig is DRIVEN: whatever carries it decides what plays, so
        // it has no resting loop of its own to fall back to. See the overload.
        UUID id = display.getUniqueId();
        Posed was = posed.get(id);
        UUID carrying = !carried ? null : was == null ? hostOf(new Posed(), carrier) : hostOf(was, carrier);
        float[] tilt = carrying == null ? null : tilts.get(carrying);
        Matrix4f carrierPose = carrying == null ? null : carrierPoses.get(carrying);
        Steering steered = carrying == null ? null : steers.get(carrying);
        int playbackIndex = RigAnimations.playbackAnimationIndex(
            rig, activeIndex, elapsed, pdc.get(animationKey, PersistentDataType.STRING), !carried);

        long tick = display.getWorld().getGameTime();
        RigStore.Animation animation = RigAnimations.animationAt(rig, playbackIndex);
        boolean overlaid = pdc.has(overlayKey, PersistentDataType.STRING);
        // A parked vehicle: everything its pose is made of is what the last one was made of.
        boolean settled = carried && !forceRestPose && !overlaid && carrierPose == null
                && (animation == null || drivenAt != null) && !fades.containsKey(id);
        double madeAt = animation == null ? 0 : elapsed;
        if (settled && was != null && was.madeOf == rig && was.index == playbackIndex && was.madeAt == madeAt
                && java.util.Arrays.equals(was.madeTilt, tilt) && java.util.Objects.equals(was.madeSteering, steered)) {
            return;
        }
        if (was != null) was.madeOf = null;
        Matrix4f steering = steeringPose(rig, part, steered);

        // The pose the base animation asks for this tick, as the values each
        // program step composes from — or null, which is rest. Kept as values
        // rather than composed straight away because a crossfade has to be
        // done on THESE and on nothing downstream of them; see RigMath.
        int steps = part.program.size();
        float[][] target = null;
        if (animation != null && RigAnimations.moves(animation, part)) {
            double t = RigAnimations.animationTime(animation, elapsed);
            float weight = RigAnimations.weightOf(animation);
            target = new float[steps][];
            for (int i = 0; i < steps; i++) {
                RigStore.Step step = part.program.get(i);
                target[i] = RigMath.sampleStep(
                        animation.animators == null ? null : animation.animators.get(step.target), t, weight);
            }
        }

        // A change of what is playing — including to and from nothing — is
        // where a crossfade starts, FROM the pose that was last sent: what is
        // on screen, or on its way there. Reading the change off the last pose
        // rather than off the animation start means going BACK to rest eases
        // out too, which is the half a "lerp out" setting usually means, and a
        // change landing in the middle of a fade starts the next one from
        // wherever that fade had got to.
        //
        // A CARRIED rig fades on every change, for as long as it takes to
        // turn its biggest-moving bone round in steps of FADE_DEGREES_PER_SEND
        // — see there. A placed rig fades over the `blend` its author set, and
        // cuts by default, as FORMAT.md documents.
        Fade fade = fades.get(id);
        if (was == null) {
            was = new Posed();
            was.index = playbackIndex;
            posed.put(id, was);
        } else if (was.index != playbackIndex) {
            RigStore.Animation outgoing = RigAnimations.animationAt(rig, was.index);
            int ticks;
            if (carried) {
                // A bone the old cycle was SPINNING that the new one says
                // nothing about keeps the angle it has — see heldAfter. Held
                // before the fade is measured, so a wheel that is staying put
                // does not lengthen it.
                was.held = heldAfter(was, outgoing, animation, part);
                target = RigMath.holdRotations(target, was.held, steps);
                ticks = RigMath.fadeTicks(was.values, target, steps, 1, FADE_DEGREES_PER_SEND);
            } else {
                double seconds = Math.max(
                        RigAnimations.blendOf(animation),
                        RigAnimations.blendOf(outgoing));
                ticks = (int) Math.round(seconds * 20);
            }
            fade = ticks > 0 ? new Fade(was.values, RigMath.turnsBetween(was.values, target, steps), tick, ticks) : null;
            if (fade != null) {
                fades.put(id, fade);
            } else {
                fades.remove(id);
            }
            was.index = playbackIndex;
        } else if (was.held != null) {
            target = RigMath.holdRotations(target, was.held, steps);
        }

        was.carried = carried;

        // An overlay plays over a base that may itself be at rest, so
        // "nothing is animating" is not a reason to stop sending frames.
        // Event-only rigs are dormant between triggers. Resending the resting
        // transform every tick restarts the client's interpolation, which
        // looks like the animation is stuck leaving its first frame.
        //
        // A bound part is exempt: its yaw is its host's and IS in this matrix,
        // so "nothing has changed" is false the moment the mob turns.
        //
        // A CARRIED part is deliberately NOT exempt, and that is the fix rather
        // than an omission: its yaw lives on the entity now (see yawOf), so its
        // matrix holds only the animation and a dormant one genuinely has
        // nothing to re-send. Its rotation arrives with the per-tick teleport
        // that already carries its position.
        // A fade has to keep sending frames even where nothing else would:
        // the animation is not changing, the pose on the way to it is.
        // A tilted carried part is exempt too: the body under it is moving
        // whether or not its animation is. Dedupe below still drops a frame
        // whose matrix comes out identical.
        if (!bound && !overlaid && fade == null && tilt == null && carrierPose == null && steering == null
                && !RigAnimations.shouldUpdatePose(playbackIndex, activeIndex, forceRestPose)) {
            was.values = target;
            return;
        }

        if (activeIndex != null && playbackIndex != activeIndex) {
            pdc.remove(activeAnimationKey);
            if (playbackIndex < 0) pdc.remove(animationStartKey);
        }

        float[][] values = target;
        if (fade != null) {
            float progress = fade.progress(tick);
            if (progress >= 1f) {
                fades.remove(id);
            } else {
                values = RigMath.lerpProgram(fade.from, target, fade.turns, steps, progress);
            }
        }
        was.values = values;

        Matrix4f animationTransform = new Matrix4f();
        if (values != null) {
            for (int i = 0; i < steps; i++) {
                RigMath.composeStep(animationTransform, part.program.get(i).pivot, values[i]);
            }
        }
        // Layers above the base, composed on top of it in layer order. A
        // wave over a walk cycle: the arm's rotation from the wave multiplies
        // into whatever the walk had already done to it, rather than
        // replacing it.
        applyOverlays(animationTransform, rig, part, pdc, tick);

        // After the animations, not instead of them: a head bone still plays
        // whatever the walk cycle does to it, and looking around is composed
        // on top. Doing it the other way makes an idle animation drag the
        // head back off whatever it was looking at.
        HeadLook.applyTo(animationTransform, part, display,
                HeadLook.pivot(pdc.get(headPivotKey, PersistentDataType.STRING)));

        // Innermost of all: the part's rest pose, which is its anchor and any
        // fixed rotation. See RigStore.Part.applyRest for why their order is
        // the one thing about it that matters.
        part.applyRest(animationTransform);

        // Outermost of the animations: the steering, which turns whatever the
        // rest of them did. See steer.
        if (steering != null) {
            animationTransform = new Matrix4f(steering).mul(animationTransform);
        }

        Matrix4f m = new Matrix4f();
        if (yaw != null && yaw != 0f) m.rotateY((float) Math.toRadians(-yaw));
        // The carrier's body attitude, ahead of the animation and about the
        // shared anchor — where the placement yaw goes for a placed rig. A
        // wheel keeps spinning about its own axle; the axle tilts with the
        // car. See tilt.
        if (tilt != null) m.mul(tiltMatrix(tilt[0], tilt[1]));
        Matrix4f posedTransform = carrierPose == null
                ? animationTransform
                : new Matrix4f(carrierPose).mul(animationTransform);
        m.mul(RigMath.toItemDisplaySpace(posedTransform));
        applyRigScale(m, pdc);
        if (bound) applyGroundLift(m, display, pdc);
        if (settled && fade == null) {
            was.madeOf = rig;
            was.madeAt = madeAt;
            was.madeTilt = tilt;
            was.madeSteering = steered;
        }

        Transformation next = RigMath.toTransformation(m);
        // Keyframe holds sample to an identical transform - nothing to send,
        // and skipping keeps the delay toggle below from re-arming idle parts.
        if (next.equals(display.getTransformation())) return;

        // The client re-arms interpolation only when the start-delta metadata
        // item actually arrives, and an unchanged value is deduplicated out of
        // the packet: a plain setInterpolationDelay(0) is sent once, and every
        // later transform then evaluates against that long-past start tick, so
        // it snaps instead of tweening and playback steps at 10 Hz. Toggling
        // dirties the item so every packet re-arms from the rendered pose.
        display.setInterpolationDelay(1);
        display.setInterpolationDelay(0);
        // Every pose glides over the gap to the next one, a little more for a
        // carried part (see CARRIED_GLIDE_TICKS) — a
        // change of animation included, because the pose sent on that tick is
        // continuous with the last: a fade starts from it. The one cut left is
        // a PLACED rig told to stop, which is recovery rather than playback
        // and was never interpolated.
        //
        // What a carried rig must never be given is a tween between two poses
        // that are far apart. The client interpolates a Transformation
        // component by component, and a wheel mid-spin tweened to its rest
        // angle that way leaves its axle on the way — by the whole of its
        // distance from the entity's origin, for a half turn. That was every
        // visible artifact this transition ever had, and FADE_DEGREES_PER_SEND
        // is what bounds it now.
        display.setInterpolationDuration(animation == null && !carried && forceRestPose ? 0
                : carried ? CARRIED_GLIDE_TICKS : glideOf(display));
        display.setTransformation(next);
    }

    /**
     * Which way this part is facing.
     *
     * <p>For a placed rig, the yaw somebody put it down at, stored once. For a
     * bound one, whichever way its host is looking right now \u2014 read off the
     * vehicle rather than stored, because a mob turns and nothing would write
     * a new value on the tick it did.
     *
     * <p>And for a rig CARRIED by something that turns without being ridden \u2014
     * a vehicle \u2014 whichever way the entity named by {@link #YAW_HOST_KEY} is
     * facing. That is a third case rather than a reuse of the bound one for a
     * concrete reason: bound reads {@code display.getVehicle()}, and a vehicle's
     * rig parts cannot be passengers of its chassis. CraftBukkit refuses
     * {@code teleport} on an entity that is being ridden, and an exact teleport
     * of the chassis is the whole of how a vehicle moves.
     *
     * <p>The alternative was writing a fresh yaw into every part's container
     * every tick, which is a persistent-data write per part per tick per
     * vehicle for a value that is already sitting on an entity we are moving
     * anyway.
     */
    private Float yawOf(ItemDisplay display, PersistentDataContainer pdc) {
        return yawOf(display, pdc, pdc.has(boundKey, PersistentDataType.STRING));
    }

    private Float yawOf(ItemDisplay display, PersistentDataContainer pdc, boolean bound) {
        // A CARRIED part is turned by its ENTITY yaw, not by this matrix, so
        // there is no rotation to bake and baking one would apply it twice.
        //
        // <p><strong>This is the whole of why a carried rig used to feel
        // chunky.</strong> The matrix is re-sent every {@link #PERIOD_TICKS}
        // ticks and interpolated over that window; the entity is teleported
        // every tick and glides over the vehicle's own duration. Putting a
        // CONSTANTLY CHANGING yaw in the matrix meant a vehicle's position
        // updated at 20Hz and its heading at 10Hz, with two different
        // interpolation windows — so the art visibly lagged and stepped round
        // corners, and steering felt like it was not being read.
        //
        // A placed rig never turns, so baking its one fixed yaw costs nothing
        // and is what {@code RigSpawn} does. A carried one follows the rule
        // RigSpawn already states for a STILL part: keep the yaw on the entity.
        if (pdc.has(yawHostKey, PersistentDataType.STRING)) {
            return 0f;
        }
        if (bound) {
            Entity host = display.getVehicle();
            if (host == null) {
                // Its host is gone, or the chunk holding it is. The last
                // stored yaw beats snapping to north.
                return pdc.get(yawKey, PersistentDataType.FLOAT);
            }
            Float turn = pdc.get(turnKey, PersistentDataType.FLOAT);
            return host.getLocation().getYaw() + (turn == null ? 0f : turn);
        }
        return pdc.get(yawKey, PersistentDataType.FLOAT);
    }

    /** The model-space parent transform keyed by this carried part's yaw host. */
    private Matrix4f carrierPoseOf(PersistentDataContainer pdc) {
        String host = pdc.get(yawHostKey, PersistentDataType.STRING);
        if (host == null || carrierPoses.isEmpty()) return null;
        try {
            Matrix4f pose = carrierPoses.get(UUID.fromString(host));
            return pose == null ? null : new Matrix4f(pose);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // The pose a part holds when nothing is animating it: placement yaw only.
    // Sent without interpolation, since this is recovery, not playback.
    private void applyRestPose(ItemDisplay display, PersistentDataContainer pdc) {
        // yawOf, not the stored yaw: a part whose rig went missing under it
        // still belongs to something that may be turning, and freezing it at
        // the heading it was spawned at is the same defect the dormant-rig
        // exemption above exists to prevent.
        Float yaw = yawOf(display, pdc);
        Matrix4f m = new Matrix4f();
        if (yaw != null && yaw != 0f) m.rotateY((float) Math.toRadians(-yaw));
        Matrix4f carrierPose = pdc.has(yawHostKey, PersistentDataType.STRING)
                ? carrierPoseOf(pdc)
                : null;
        m.mul(RigMath.toItemDisplaySpace(carrierPose == null ? new Matrix4f() : carrierPose));
        applyRigScale(m, pdc);
        applyGroundLift(m, display, pdc);

        Transformation next = RigMath.toTransformation(m);
        if (next.equals(display.getTransformation())) return;
        display.setInterpolationDelay(0);
        display.setInterpolationDuration(0);
        display.setTransformation(next);
    }

    /**
     * A part of a worn model that has no animation of its own: a still model
     * on a mob, or the still remainder of an animated one. It still has to
     * turn with its host and stand on the ground the host stands on, and both
     * of those live in its matrix (its entity yaw is kept at zero), so it is
     * posed every pass like a moving part, glided over the same window.
     */
    private void poseWornStill(ItemDisplay display, PersistentDataContainer pdc) {
        Float yaw = yawOf(display, pdc);
        Matrix4f m = new Matrix4f();
        if (yaw != null && yaw != 0f) m.rotateY((float) Math.toRadians(-yaw));
        applyRigScale(m, pdc);
        applyGroundLift(m, display, pdc);
        Transformation next = RigMath.toTransformation(m);
        if (next.equals(display.getTransformation())) return;
        display.setInterpolationDelay(1);
        display.setInterpolationDelay(0);
        display.setInterpolationDuration(glideOf(display));
        display.setTransformation(next);
    }

    /**
     * Puts a WORN model's floor on the ground under its host.
     *
     * <p>A worn part is a passenger, and vanilla draws a passenger at its
     * vehicle's passenger attachment point: about the top of the hitbox, a
     * different height for every mob type, for every value of the
     * {@code scale} attribute, for a baby, and by a different rule before
     * 1.20.2 (a riding offset rather than an attachment point, see
     * {@link MountOffset}). Nothing took it back off, so every model on a
     * mob floated by about the height of the body it was hiding: a zombie's
     * two blocks, a ravager's two and a quarter.
     *
     * <p>{@link MountOffset}'s constants cannot answer this. They are the
     * offset for a rider on a MARKER stand or a display, whose attachment is
     * zero, and they are right because that vehicle is always the same kind of
     * thing; a worn model's vehicle is any mob at all. So the offset is not
     * predicted but MEASURED: the server positions every passenger after its
     * vehicle each tick by the same arithmetic the client uses, so the part's
     * height above its host is exactly where the client draws it, on every
     * version, at any scale, in any pose. Half a block comes back off it,
     * because a display draws its model centred on itself.
     *
     * <p>A part released for a death animation reads the lift it was given
     * when it was let go, since its host may be gone by the time it is posed.
     */
    private void applyGroundLift(Matrix4f m, ItemDisplay display, PersistentDataContainer pdc) {
        keepLevel(display, pdc);
        float lift = groundLift(display, pdc);
        if (lift != 0f) m.translateLocal(0f, lift, 0f);
    }

    /**
     * Keeps a worn part's own entity facing nowhere: yaw and pitch zero.
     *
     * <p>Everything about which way a worn part points is in its matrix (see
     * {@link #yawOf}), so a part entity that has a rotation of its own draws
     * the model turned by it as well. One does not stay at zero by itself:
     * in the first real-client test every part of one mob had a pitch of
     * forty degrees (its host's, from where it was spawned) and it stood nose
     * down for the rest of its life. Cheap: a write only when something is
     * off.
     */
    private void keepLevel(ItemDisplay display, PersistentDataContainer pdc) {
        if (!pdc.has(boundKey, PersistentDataType.STRING)) return;
        org.bukkit.Location at = display.getLocation();
        if (at.getYaw() != 0f || at.getPitch() != 0f) {
            display.setRotation(0f, 0f);
        }
    }

    /** See {@link #applyGroundLift}: blocks to move a worn part up by. Zero for anything not worn. */
    float groundLift(ItemDisplay display, PersistentDataContainer pdc) {
        if (!pdc.has(boundKey, PersistentDataType.STRING)) return 0f;
        Entity host = display.getVehicle();
        if (host == null) {
            Float stored = pdc.get(liftKey, PersistentDataType.FLOAT);
            return stored == null ? 0f : stored;
        }
        // Less whatever the client has grown the host by that the server has
        // not: a polar bear rearing up. See StandingHosts.
        return groundLift(display.getLocation().getY() - host.getLocation().getY()) - standing.rise(host);
    }

    /**
     * The lift for a part drawn {@code above} blocks over its host's feet,
     * to the thousandth of a block: the difference of two large world
     * coordinates jitters in its last digits, and a matrix that differs only
     * there is re-sent for nothing.
     */
    static float groundLift(double above) {
        return Math.round((HALF_BLOCK - above) * 1000) / 1000f;
    }

    /**
     * Grows a posed matrix by the rig's placement scale, about the block floor.
     *
     * Pre-multiplied, not appended: every part display of a rig sits at the
     * SAME block centre and carries its offset from that centre in the matrix
     * translation, so scaling the whole thing about that shared origin moves
     * the parts apart by exactly as much as it grows them. Appending instead
     * would scale each part in place and leave the rig hollow at the joints.
     *
     * Then lifted by half the growth: an item display renders centred on the
     * entity, so a 2x model would otherwise sink half a block into the floor.
     * This keeps the base of the rig on the block it was placed against, which
     * is what "bigger" means to somebody placing a statue.
     */
    private void applyRigScale(Matrix4f m, PersistentDataContainer pdc) {
        Float scale = pdc.get(scaleKey, PersistentDataType.FLOAT);
        if (scale == null || scale == 1f || !Float.isFinite(scale) || scale <= 0f) return;
        m.scaleLocal(scale);
        m.translateLocal(0f, 0.5f * (scale - 1f), 0f);
    }

    private boolean startAnimation(Interaction hitbox, RigStore.Rig rig, int animationIndex,
            ModelAnimationEvent.Cause cause, Player player) {
        return startAnimation(hitbox, rig, animationIndex, false, cause, player);
    }

    /**
     * @param restart rewinds a one-shot that is still running. Only the code
     *                API passes true: a trigger firing twice means two
     *                players clicked, which must not re-cut the animation.
     */
    private boolean startAnimation(Interaction hitbox, RigStore.Rig rig, int animationIndex, boolean restart,
            ModelAnimationEvent.Cause cause, Player player) {
        RigStore.Animation animation = RigAnimations.animationAt(rig, animationIndex);
        if (animation == null) return false;
        List<ItemDisplay> displays = displaysOf(hitbox);
        if (displays.isEmpty()) return false;
        long now = hitbox.getWorld().getGameTime();

        // Range scans and multiple players may request the same animation in
        // one moment. Do not repeatedly rewind a one-shot that is still live.
        if (!restart && isMidOneShot(displays, animation, animationIndex, now)) return true;

        // Asked after the cheap refusals and before anything moves, so a
        // listener is not woken for a start that was never going to happen.
        // An idle loop resuming on its own does not come through here.
        if (placements != null) {
            ModelAnimationEvent ask =
                new ModelAnimationEvent(placements.apply(hitbox), animation.name, cause, player);
            Bukkit.getPluginManager().callEvent(ask);
            if (ask.isCancelled()) return false;
        }

        // Read before the write, so the name is the OUTGOING animation's.
        String replaced = placements == null ? null : playingOn(hitbox);

        long start = startTickFor(displays, rig, animationIndex, now);
        for (ItemDisplay display : displays) {
            PersistentDataContainer pdc = display.getPersistentDataContainer();
            pdc.set(activeAnimationKey, PersistentDataType.INTEGER, animationIndex);
            pdc.set(animationStartKey, PersistentDataType.LONG, start);
            if (pdc.has(partKey, PersistentDataType.INTEGER)) {
                keepTicking(display);
                pose(display, false);
            }
        }

        // Booked before anybody is told, since a listener may start another.
        scheduleEnd(hitbox, animation, start, now);
        if (placements != null && replaced != null && !replaced.equals(animation.name)) {
            end(hitbox, replaced, ModelAnimationEndEvent.Cause.REPLACED);
        }
        // Bedrock viewers play the same keyframes natively: the Bedrock pack
        // carries them as a client animation under the same name.
        bedrock.animationStarted(hitbox.getUniqueId(), modelIdOf(hitbox), animation.name);
        return true;
    }

    /** Who to tell when an animation starts, for players the displays do not reach. */
    private ai.resourcepack.engine.core.distribution.BedrockSupport bedrock =
        ai.resourcepack.engine.core.distribution.BedrockSupport.NONE;

    public void bedrock(ai.resourcepack.engine.core.distribution.BedrockSupport bedrock) {
        this.bedrock = bedrock == null ? ai.resourcepack.engine.core.distribution.BedrockSupport.NONE : bedrock;
    }

    /**
     * Plays an animation on displays that have no hitbox.
     *
     * <p>For a rig bound to a living entity: there is nothing to punch, so
     * there is nothing for the trigger and event machinery above to hang off.
     * The clock and the choice live on the part displays either way \u2014 that is
     * what {@link #pose} reads \u2014 so this is the same write with the placement
     * half left out.
     *
     * @return whether anything started
     */
    boolean playOn(List<ItemDisplay> displays, String modelId, String animationName, boolean restart) {
        RigStore.Rig rig = rigs.get(modelId);
        int index = RigAnimations.findAnimationIndexByName(rig, animationName);
        RigStore.Animation animation = RigAnimations.animationAt(rig, index);
        if (animation == null || displays.isEmpty()) return false;
        if (animation.layer > 0) {
            return playOverlay(displays, modelId, animationName);
        }

        long now = displays.get(0).getWorld().getGameTime();
        if (!restart && isMidOneShot(displays, animation, index, now)) return true;

        long start = startTickFor(displays, rig, index, now);
        for (ItemDisplay display : displays) {
            PersistentDataContainer pdc = display.getPersistentDataContainer();
            if (!pdc.has(partKey, PersistentDataType.INTEGER)) continue;
            pdc.set(activeAnimationKey, PersistentDataType.INTEGER, index);
            pdc.set(animationStartKey, PersistentDataType.LONG, start);
            keepTicking(display);
            pose(display, false);
        }
        return true;
    }

    /**
     * Puts a part that is about to animate back on the tick, if it fell off.
     *
     * <p>{@link #track} only ticks a part whose rig gave it an animation
     * program at the time, and {@link #pose} drops one whose rig had none. So a
     * rig that GAINED an animation after its parts were loaded (a Studio push
     * adding one to a model already standing in the world) had parts nothing
     * ticked: a play() was accepted, posed the first frame once and then stood
     * still while {@code playing()} went on naming it. The tick put back here
     * is the one that pose reads.
     */
    private void keepTicking(ItemDisplay display) {
        if (display.isValid() && animates(display)) tracked.putIfAbsent(display.getUniqueId(), display);
    }

    /**
     * The clock a newly started animation runs on.
     *
     * <p>Now, with one exception: a CARRIED rig starting a loop joins it at
     * the point of it nearest the pose the rig is showing — which for a wheel
     * is the angle it is already at — whether what it is showing is another
     * loop, the tail of a one-shot, or rest with a wheel held where it
     * stopped. The vehicle runtime asks for a cycle by state twenty times a
     * second and every one of its cycles turns the same wheels, so starting
     * each at frame 0 meant a wheel at 170 degrees being asked for 0 on every
     * change of state: half a turn to fade through, on a wheel that had
     * nothing wrong with where it was. Joining in phase leaves the fade
     * nothing to do for the wheel and only the steering, the lean and the
     * riders to ease. See {@link RigAnimations#nearestPhase}.
     *
     * <p>Coming out of a STOP is the join that matters most, and the one this
     * first missed: a wheel held where it stopped is showing an angle no
     * cycle would read, and a cycle started from its top wound the wheel half
     * a turn to get there — which is what a bike going forwards, stopping and
     * reversing did to both wheels, every time.
     *
     * <p>A placed rig is untouched, and so is asking for the SAME animation
     * again: a loop asked for again restarts, which is what {@code restart}
     * has always meant. A one-shot starts at 0 too, since a one-shot joined
     * in the middle is one that ends early.
     */
    private long startTickFor(List<ItemDisplay> displays, RigStore.Rig rig, int index, long now) {
        RigStore.Animation next = RigAnimations.animationAt(rig, index);
        if (!RigAnimations.loops(next)) return now;
        for (ItemDisplay display : displays) {
            PersistentDataContainer pdc = display.getPersistentDataContainer();
            if (!pdc.has(partKey, PersistentDataType.INTEGER)) continue;
            if (!pdc.has(yawHostKey, PersistentDataType.STRING)) return now;
            Integer active = pdc.get(activeAnimationKey, PersistentDataType.INTEGER);
            if (active != null && active == index) return now;
            Long started = pdc.get(animationStartKey, PersistentDataType.LONG);
            RigStore.Animation current = RigAnimations.animationAt(rig, active);
            // Joined to what is on SCREEN, not to what the old cycle samples
            // to: a wheel held through an idle, or caught mid-fade, is at an
            // angle no cycle would read — and a rig at rest is showing
            // something too.
            Map<String, float[]> shown = leavingRotations(displays, rig);
            if (shown.isEmpty() && (current == null || started == null)) return now;
            double from = current == null || started == null
                    ? 0 : RigAnimations.animationTime(current, Math.max(0, now - started) / 20.0);
            double to = RigAnimations.nearestPhase(shown, current, from, next);
            // A cycle reads its time as elapsed * speed, so the start is set
            // back by the join point at this animation's own speed.
            return now - Math.round(to / RigAnimations.speedOf(next) * 20.0);
        }
        return now;
    }

    /**
     * The rotation each animator target is showing right now, read off the
     * values its parts were last posed with. A target several parts share
     * reads the same from any of them, so the first wins.
     */
    private Map<String, float[]> leavingRotations(List<ItemDisplay> displays, RigStore.Rig rig) {
        Map<String, float[]> leaving = new HashMap<>();
        for (ItemDisplay display : displays) {
            Posed was = posed.get(display.getUniqueId());
            if (was == null || was.values == null) continue;
            Integer partIndex = display.getPersistentDataContainer().get(partKey, PersistentDataType.INTEGER);
            if (partIndex == null || rig == null || rig.parts == null || partIndex < 0 || partIndex >= rig.parts.size()) {
                continue;
            }
            RigStore.Part part = rig.parts.get(partIndex);
            if (part == null || part.program == null) continue;
            for (int i = 0; i < part.program.size() && i < was.values.length; i++) {
                if (was.values[i] != null) leaving.putIfAbsent(part.program.get(i).target, was.values[i]);
            }
        }
        return leaving;
    }

    /**
     * Which of a part's steps keep their rotation across a change of
     * animation, and at what.
     *
     * <p><strong>A bone the old cycle was SPINNING that the new one says
     * nothing about keeps the angle it has.</strong> A wheel has no home
     * angle: a go-kart coasting to a stop should leave its wheels where they
     * stopped, and the alternative — every cycle beginning with the wheel at
     * 0, and the fade turning it there the short way round — was half a turn
     * backwards or forwards on every wheel on every stop. Only a bone that
     * SPUN is held (see {@link RigAnimations#spins}), so a steer, a lean or a
     * rider still returns to rest as it always did; "says nothing" is no
     * rotation track or one of zeros (see {@link RigAnimations#drivesRotation}).
     *
     * <p>The hold lasts until a cycle drives the bone again, carried across
     * any number of cycles that do not — and that cycle then joins in phase
     * with the held angle (see {@link #startTickFor}), so a wheel that stopped
     * at 200 degrees sets off again from 200.
     *
     * @return the rotation to hold per step, or null for a step that follows
     *         its cycle; null as a whole when nothing is held
     */
    private static float[][] heldAfter(Posed was, RigStore.Animation outgoing, RigStore.Animation incoming,
                                       RigStore.Part part) {
        int steps = part.program.size();
        float[][] held = null;
        for (int i = 0; i < steps; i++) {
            String target = part.program.get(i).target;
            if (RigAnimations.drivesRotation(incoming, target)) continue;
            float[] keep = null;
            if (RigAnimations.spins(outgoing, target)
                    && was.values != null && i < was.values.length && was.values[i] != null) {
                keep = new float[] {was.values[i][0], was.values[i][1], was.values[i][2]};
            } else if (was.held != null && i < was.held.length) {
                keep = was.held[i];
            }
            if (keep == null) continue;
            if (held == null) held = new float[steps][];
            held[i] = keep;
        }
        return held;
    }

    /** Puts those displays back to rest, or to their idle loop. */
    void stopOn(List<ItemDisplay> displays) {
        // Overlays go too: "stop" means stop, and a wave still playing over a
        // rig that has been told to stop is exactly the sort of thing that
        // reads as the plugin ignoring you.
        clearOverlays(displays);
        for (ItemDisplay display : displays) {
            PersistentDataContainer pdc = display.getPersistentDataContainer();
            if (!pdc.has(partKey, PersistentDataType.INTEGER)) continue;
            pdc.remove(activeAnimationKey);
            pdc.set(animationStartKey, PersistentDataType.LONG, display.getWorld().getGameTime());
            pose(display, true);
        }
    }

    /**
     * Whether a one-shot at this index is still running. Read off the first
     * display only — every part of a rig is started on one clock, so they
     * agree by construction and asking them all is the same answer N times.
     */
    private boolean isMidOneShot(List<ItemDisplay> displays, RigStore.Animation animation, int animationIndex, long now) {
        for (ItemDisplay display : displays) {
            PersistentDataContainer pdc = display.getPersistentDataContainer();
            return RigAnimations.isMidOneShot(animation, pdc.get(activeAnimationKey, PersistentDataType.INTEGER),
                pdc.get(animationStartKey, PersistentDataType.LONG), animationIndex, now);
        }
        return false;
    }

    // --- the code API (ModelAnimations / ModelPlacement) ---------------
    // Everything below is reached from RigPlacements. It lives here because
    // the PDC keys and the rig store do, and a second class reading those
    // is a second place for them to be read wrongly.

    /**
     * Plays a named animation on a placement regardless of what triggers it
     * claims — see {@link #findAnimationIndexByName}. False rather than an
     * exception for every ordinary way this fails: the name is unknown, the
     * rig has nothing that moves, or the placement was broken a tick ago.
     */
    boolean play(Interaction hitbox, String animationName, boolean restart) {
        if (hitbox == null || !hitbox.isValid()) return false;
        RigStore.Rig rig = rigOf(hitbox);
        int index = RigAnimations.findAnimationIndexByName(rig, animationName);
        if (index < 0) return false;
        List<ItemDisplay> displays = displaysOf(hitbox);
        // An animation that says which layer it belongs on is asking to play
        // OVER whatever is running, not instead of it. Routed here rather than
        // through a second method, so every caller gets it and none of them
        // has to know layers exist.
        if (RigAnimations.animationAt(rig, index).layer > 0) {
            return playOverlay(displays, modelIdOf(hitbox), animationName);
        }
        // A model with no rig parts places as one still display: it has a
        // hitbox and a model id like any rig, so without this the PDC below
        // would be written and success reported for something that cannot
        // move. Vanilla fires no event to notice that by.
        if (!hasMovingPart(displays)) return false;
        if (!restart && isMidOneShot(displays, RigAnimations.animationAt(rig, index), index, hitbox.getWorld().getGameTime())) {
            // Deliberately false where a trigger gets true: a trigger means
            // "this event is handled", an API call asks "did my request take
            // effect", and it did not.
            return false;
        }
        return startAnimation(hitbox, rig, index, restart, ModelAnimationEvent.Cause.API, null);
    }



    /**
     * Puts a placement back to rest, or to its idle loop if it has one —
     * the same place a one-shot goes when it runs out.
     *
     * The clock is restarted rather than cleared: a null start reads as
     * elapsed 0 on every later tick, which would freeze an idle loop on its
     * first frame instead of letting it run.
     */
    boolean stop(Interaction hitbox) {
        if (hitbox == null || !hitbox.isValid()) return false;
        String was = playingOn(hitbox);
        callOffEnd(hitbox);
        clearOverlays(displaysOf(hitbox));
        boolean wasPlaying = false;
        for (ItemDisplay display : displaysOf(hitbox)) {
            PersistentDataContainer pdc = display.getPersistentDataContainer();
            if (!pdc.has(partKey, PersistentDataType.INTEGER)) continue;
            if (pdc.has(activeAnimationKey, PersistentDataType.INTEGER)) wasPlaying = true;
            pdc.remove(activeAnimationKey);
            pdc.set(animationStartKey, PersistentDataType.LONG, display.getWorld().getGameTime());
            pose(display, true);
        }
        if (wasPlaying && was != null) {
            end(hitbox, was, ModelAnimationEndEvent.Cause.STOPPED);
        }
        return wasPlaying;
    }

    /**
     * Says an animation ended, once per placement.
     *
     * <p>Placement-level rather than part-level for the same reason the start
     * event is: a model is one thing to everybody outside this class, and
     * eleven events for eleven cubes is not information.
     */
    private void end(Interaction hitbox, String animation, ModelAnimationEndEvent.Cause cause) {
        if (placements == null || animation == null || animation.isEmpty()) return;
        Bukkit.getPluginManager().callEvent(
            new ModelAnimationEndEvent(placements.apply(hitbox), animation, cause));
    }

    /**
     * Books the FINISHED event for a one-shot, for when it runs out.
     *
     * <p>A timer rather than a per-tick check, because the per-tick path is
     * per PART and already the hottest code here: it would have to work out
     * which of eleven displays speaks for the model, every tick, for something
     * that happens once.
     *
     * <p>One booking per placement, in {@link #endings}: starting anything else
     * or stopping calls the old one off, so an animation replaced or stopped in
     * the meantime does not also report finishing. It is not told by reading the
     * placement's marks when the time comes, because {@link #pose} takes those
     * off as the animation runs out, and whether it had got there first turned
     * on which of every {@link #PERIOD_TICKS} ticks the animation began: half of
     * all one-shots ended without a word. A loop and a hold are never booked:
     * neither runs out.
     * Nothing is booked across a restart either — the placement resumes from
     * its own clock, but the task that was going to speak for it is gone.
     */
    private void scheduleEnd(Interaction hitbox, RigStore.Animation animation, long startedAt, long now) {
        callOffEnd(hitbox);
        if (placements == null || RigAnimations.loops(animation) || RigAnimations.holds(animation)) return;
        double speed = RigAnimations.speedOf(animation);
        if (speed <= 0 || animation.length <= 0) return;

        long totalTicks = Math.max(1L, Math.round(animation.length / speed * 20.0));
        long ticks = Math.max(1L, totalTicks - Math.max(0L, now - startedAt));
        String name = animation.name;
        UUID id = hitbox.getUniqueId();
        endings.put(id, Tasks.onLater(host.plugin(), hitbox, () -> {
            endings.remove(id);
            if (hitbox.isValid()) end(hitbox, name, ModelAnimationEndEvent.Cause.FINISHED);
        }, () -> endings.remove(id), ticks + 1));
    }

    private void callOffEnd(Interaction hitbox) {
        Tasks.Handle booked = endings.remove(hitbox.getUniqueId());
        if (booked != null) booked.cancel();
    }

    /**
     * Moves the playhead of whatever is playing to {@code seconds} in.
     *
     * <p>By moving the START rather than by keeping a second clock: the whole
     * rig reads its time as "now minus the tick it began", so winding that
     * tick back by the wanted number of seconds IS seeking, and every part,
     * every trigger and the crossfade all agree about it without knowing this
     * happened. The animation's own {@code speed} is divided out, because the
     * caller is talking about the animation's timeline and the start tick is
     * on the clock that feeds it.
     *
     * <p>Nothing is restarted and no fade begins: the active animation index
     * is untouched, so as far as {@link #pose} is concerned the same cycle is
     * simply further along than it was. {@link Placement#seek}.
     *
     * @return whether there was something playing to move
     */
    boolean seek(Interaction hitbox, double seconds) {
        if (hitbox == null || !hitbox.isValid() || !Double.isFinite(seconds)) return false;
        List<ItemDisplay> displays = displaysOf(hitbox);
        RigStore.Rig rig = rigOf(hitbox);
        if (!seekParts(displays, rig, seconds)) return false;
        // What it moved to ends at another moment than the one booked.
        for (ItemDisplay display : displays) {
            PersistentDataContainer pdc = display.getPersistentDataContainer();
            RigStore.Animation animation = RigAnimations.animationAt(rig, pdc.get(activeAnimationKey, PersistentDataType.INTEGER));
            Long start = pdc.get(animationStartKey, PersistentDataType.LONG);
            if (!pdc.has(partKey, PersistentDataType.INTEGER) || animation == null || start == null) continue;
            scheduleEnd(hitbox, animation, start, display.getWorld().getGameTime());
            break;
        }
        return true;
    }

    /** {@link #seek}, for the part displays of any rig: a placed one's or a bound one's. */
    boolean seekParts(List<ItemDisplay> displays, RigStore.Rig rig, double seconds) {
        if (displays == null || displays.isEmpty() || rig == null || !Double.isFinite(seconds)) return false;
        long now = displays.get(0).getWorld().getGameTime();
        boolean moved = false;
        for (ItemDisplay display : displays) {
            PersistentDataContainer pdc = display.getPersistentDataContainer();
            if (!pdc.has(partKey, PersistentDataType.INTEGER)) continue;
            Integer active = pdc.get(activeAnimationKey, PersistentDataType.INTEGER);
            RigStore.Animation animation = RigAnimations.animationAt(rig, active);
            if (animation == null) continue;
            double[] said = driven.get(display.getUniqueId());
            if (said != null && said[1] >= now - 1 && said[2] == active && now - said[3] < SEEK_WRITE_TICKS) {
                // Driven tick after tick, by a vehicle. The tick in persistent
                // data is for a restart, which starts the caller off again, so
                // it is not worth a write a part a tick.
                said[0] = Math.max(0, seconds);
                said[1] = now;
                moved = true;
                continue;
            }
            long start = now - Math.round(Math.max(0, seconds)
                    / RigAnimations.speedOf(animation) * 20.0);
            pdc.set(animationStartKey, PersistentDataType.LONG, start);
            // And the exact number beside it: the tick is what survives a
            // restart, this is what the next pose actually uses. See `driven`.
            driven.put(display.getUniqueId(), new double[] {Math.max(0, seconds), now, active, now});
            moved = true;
        }
        return moved;
    }

    /**
     * The elapsed time to use for {@code display} because somebody is driving
     * its playhead, or null to use its own clock.
     *
     * <p>Returned as ELAPSED rather than as the animation's own time, because
     * that is what every caller here already has: the animation's speed is
     * divided out on the way in and multiplied back on the way out, so a
     * driven rig and a running one go through exactly the same arithmetic
     * afterwards.
     */
    private Double drivenElapsed(ItemDisplay display, RigStore.Rig rig, Integer activeIndex) {
        double[] at = driven.get(display.getUniqueId());
        if (at == null) {
            return null;
        }
        if (display.getWorld().getGameTime() - at[1] > 1) {
            driven.remove(display.getUniqueId());
            return null;
        }
        RigStore.Animation animation = RigAnimations.animationAt(rig, activeIndex);
        return animation == null ? null : at[0] / RigAnimations.speedOf(animation);
    }

    /**
     * What a placement is showing, idle loop included — resolved exactly the
     * way {@link #pose} resolves it, so this reports what is on screen
     * rather than only what was last asked for. Null when at rest.
     */
    /**
     * How far into its current animation this rig is, in seconds, or null
     * when it is playing nothing.
     *
     * <p>The same resolution {@link #playingOn} makes — which animation
     * actually plays, resting loop included — and then the same clock the
     * pose pass reads, so a caller slaving something else to this rig (a
     * vehicle's occupant, see {@code VehicleRuntime}) is told the time the
     * parts are being posed at, speed and loop wrap applied.
     */
    Double playheadOn(Interaction hitbox) {
        if (hitbox == null || !hitbox.isValid()) return null;
        RigStore.Rig rig = rigOf(hitbox);
        String chosen = hitbox.getPersistentDataContainer().get(animationKey, PersistentDataType.STRING);
        for (ItemDisplay display : displaysOf(hitbox)) {
            PersistentDataContainer pdc = display.getPersistentDataContainer();
            if (!pdc.has(partKey, PersistentDataType.INTEGER)) continue;
            Integer active = pdc.get(activeAnimationKey, PersistentDataType.INTEGER);
            Long started = pdc.get(animationStartKey, PersistentDataType.LONG);
            double elapsed = started == null
                ? 0
                : Math.max(0, display.getWorld().getGameTime() - started) / 20.0;
            Double drivenAt = drivenElapsed(display, rig, active);
            if (drivenAt != null) {
                elapsed = drivenAt;
            }
            RigStore.Animation animation = RigAnimations.animationAt(rig, RigAnimations.playbackAnimationIndex(
                rig, active, elapsed, chosen, !pdc.has(yawHostKey, PersistentDataType.STRING)));
            return animation == null ? null : RigAnimations.animationTime(animation, elapsed);
        }
        return null;
    }

    String playingOn(Interaction hitbox) {
        if (hitbox == null || !hitbox.isValid()) return null;
        RigStore.Rig rig = rigOf(hitbox);
        String chosen = hitbox.getPersistentDataContainer().get(animationKey, PersistentDataType.STRING);
        for (ItemDisplay display : displaysOf(hitbox)) {
            PersistentDataContainer pdc = display.getPersistentDataContainer();
            if (!pdc.has(partKey, PersistentDataType.INTEGER)) continue;
            Integer active = pdc.get(activeAnimationKey, PersistentDataType.INTEGER);
            Long started = pdc.get(animationStartKey, PersistentDataType.LONG);
            double elapsed = started == null
                ? 0
                : Math.max(0, display.getWorld().getGameTime() - started) / 20.0;
            // The same resting-loop rule pose() uses, or this answers with an
            // animation that rig will never actually play — and a caller that
            // asks "is it still going" to decide whether to restart it (see
            // Vehicles.animate) would be told yes for ever.
            RigStore.Animation animation = RigAnimations.animationAt(rig, RigAnimations.playbackAnimationIndex(
                rig, active, elapsed, chosen, !pdc.has(yawHostKey, PersistentDataType.STRING)));
            return animation == null ? null : animation.name;
        }
        return null;
    }

    /** The rig hitbox an entity belongs to: itself, or the one owning this part display. */
    Interaction hitboxOf(Entity entity) {
        if (entity == null) return null;
        if (entity instanceof Interaction) {
            return isRigHitbox(entity) ? (Interaction) entity : null;
        }
        if (!(entity instanceof ItemDisplay)) return null;
        // Straight off the reverse index — a display holds no back-reference,
        // and searching every tracked hitbox's id list instead would make this
        // cost grow with how many rigs are standing in loaded chunks.
        UUID owner = hitboxOfDisplay.get(entity.getUniqueId());
        if (owner == null) return null;
        Interaction hitbox = hitboxes.get(owner);
        return hitbox != null && hitbox.isValid() ? hitbox : null;
    }

    boolean isRigHitbox(Entity entity) {
        if (!(entity instanceof Interaction)) return false;
        PersistentDataContainer pdc = entity.getPersistentDataContainer();
        return pdc.has(modelKey, PersistentDataType.STRING)
            && (pdc.has(displaysKey, PersistentDataType.STRING) || pdc.has(displayKey, PersistentDataType.STRING));
    }

    String modelIdOf(Interaction hitbox) {
        return hitbox == null ? null : hitbox.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING);
    }

    List<String> animationNamesOf(String modelId) {
        return RigAnimations.animationNames(rigs.get(modelId));
    }

    /** Whether this model places as a rig that can move at all, rather than one still display. */
    boolean isAnimated(String modelId) {
        return RigAnimations.anyPartAnimates(rigs.get(modelId));
    }

    private RigStore.Rig rigOf(Interaction hitbox) {
        return rigs.get(modelIdOf(hitbox));
    }

    private boolean hasMovingPart(List<ItemDisplay> displays) {
        for (ItemDisplay display : displays) {
            if (display.getPersistentDataContainer().has(partKey, PersistentDataType.INTEGER)) return true;
        }
        return false;
    }

    private void scanRanges() {
        Iterator<Map.Entry<UUID, Interaction>> it = hitboxes.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Interaction> entry = it.next();
            Interaction hitbox = entry.getValue();
            if (!hitbox.isValid()) {
                it.remove();
                rangeOccupants.remove(entry.getKey());
                continue;
            }
            scanning.on(hitbox, hitbox, this::scanRange);
        }
    }

    /** One placement's range trigger, on the thread that owns it. */
    private void scanRange(Interaction hitbox) {
        PersistentDataContainer hitboxPdc = hitbox.getPersistentDataContainer();
        String modelId = hitboxPdc.get(modelKey, PersistentDataType.STRING);
        RigStore.Rig rig = rigs.get(modelId);
        int animationIndex =
            RigAnimations.findAnimationIndex(rig, RigAnimations.TRIGGER_RANGE, hitboxPdc.get(animationKey, PersistentDataType.STRING));
        RigStore.Animation animation = RigAnimations.animationAt(rig, animationIndex);
        RigStore.Trigger trigger = RigAnimations.triggerOf(animation, RigAnimations.TRIGGER_RANGE);
        if (trigger == null) {
            rangeOccupants.remove(hitbox.getUniqueId());
            return;
        }

        double distance = trigger.distance > 0 ? Math.min(64, Math.max(0.5, trigger.distance)) : 5;
        double distanceSquared = distance * distance;
        Set<UUID> current = new HashSet<>();
        for (Player player : hitbox.getWorld().getPlayers()) {
            if (!player.isOnline() || player.isDead() || player.getGameMode() == GameMode.SPECTATOR) continue;
            if (player.getLocation().distanceSquared(hitbox.getLocation()) <= distanceSquared) {
                current.add(player.getUniqueId());
            }
        }
        Set<UUID> previous = rangeOccupants.put(hitbox.getUniqueId(), current);
        if (hasNewEntrant(previous, current)) {
            startAnimation(hitbox, rig, animationIndex, ModelAnimationEvent.Cause.RANGE, null);
        }
    }

    static boolean hasNewEntrant(Set<UUID> previous, Set<UUID> current) {
        if (current == null || current.isEmpty()) return false;
        if (previous == null || previous.isEmpty()) return true;
        for (UUID player : current) {
            if (!previous.contains(player)) return true;
        }
        return false;
    }

    private UUID[] idsIn(String joined) {
        UUID[] known = idLists.get(joined);
        if (known != null) return known;
        List<UUID> ids = new ArrayList<>();
        for (String raw : joined.split(",")) {
            try {
                ids.add(UUID.fromString(raw));
            } catch (IllegalArgumentException ignored) {
                // Ignore a malformed/stale id and keep the rest of the rig usable.
            }
        }
        // Rigs come and go for as long as the server is up, and nothing says when a list is done with.
        if (idLists.size() >= ID_LISTS_KEPT) idLists.clear();
        UUID[] read = ids.toArray(new UUID[0]);
        idLists.put(joined, read);
        return read;
    }

    private List<ItemDisplay> displaysOf(Interaction hitbox) {
        PersistentDataContainer pdc = hitbox.getPersistentDataContainer();
        String joined = pdc.get(displaysKey, PersistentDataType.STRING);
        if (joined == null) joined = pdc.get(displayKey, PersistentDataType.STRING);
        List<ItemDisplay> displays = new java.util.ArrayList<>();
        if (joined == null || joined.isEmpty()) return displays;
        for (UUID id : idsIn(joined)) {
            Entity entity = Bukkit.getEntity(id);
            if (entity instanceof ItemDisplay) displays.add((ItemDisplay) entity);
        }
        return displays;
    }

    /**
     * Composes every overlay this part is playing, in layer order.
     *
     * <p>An overlay that has run out is skipped rather than removed here:
     * this is called from the pose loop, and writing persistent data on every
     * tick of every part to tidy up something that costs one comparison is a
     * worse trade than leaving it. {@link #playOverlay} rewrites the list.
     */
    private void applyOverlays(Matrix4f m, RigStore.Rig rig, RigStore.Part part,
                               PersistentDataContainer pdc, long now) {
        String written = pdc.get(overlayKey, PersistentDataType.STRING);
        if (written == null || written.isEmpty()) {
            return;
        }
        List<long[]> playing = new ArrayList<>();
        for (String one : written.split(";")) {
            int colon = one.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            try {
                int index = Integer.parseInt(one.substring(0, colon));
                long started = Long.parseLong(one.substring(colon + 1));
                RigStore.Animation animation = RigAnimations.animationAt(rig, index);
                if (animation == null) {
                    continue;
                }
                double elapsed = Math.max(0, now - started) / 20.0;
                if (!RigAnimations.loops(animation) && !RigAnimations.holds(animation)
                        && elapsed * RigAnimations.speedOf(animation) > Math.max(0, animation.length)) {
                    continue;
                }
                playing.add(new long[]{animation.layer, index, started});
            } catch (NumberFormatException ignored) {
                // One malformed entry costs that overlay and nothing else.
            }
        }
        if (playing.isEmpty()) {
            return;
        }
        playing.sort((a, b) -> Long.compare(a[0], b[0]));

        for (long[] one : playing) {
            RigStore.Animation animation = RigAnimations.animationAt(rig, (int) one[1]);
            if (!RigAnimations.moves(animation, part)) {
                continue;
            }
            double t = RigAnimations.animationTime(animation, Math.max(0, now - one[2]) / 20.0);
            float weight = RigAnimations.weightOf(animation);
            for (RigStore.Step step : part.program) {
                RigMath.applyStep(m, animation.animators, step.target, step.pivot, t, weight);
            }
        }
    }

    /**
     * Starts an animation on its own layer, over whatever the base is doing.
     *
     * <p>One animation per layer: starting a second on the same one replaces
     * the first, which is what a layer IS. An animation on layer 0 is not an
     * overlay at all and goes through the ordinary path instead \u2014 asking for
     * one here is a caller confusing "play this as well" with "play this".
     *
     * @return whether it started
     */
    boolean playOverlay(List<ItemDisplay> displays, String modelId, String animationName) {
        RigStore.Rig rig = rigs.get(modelId);
        int index = RigAnimations.findAnimationIndexByName(rig, animationName);
        RigStore.Animation animation = RigAnimations.animationAt(rig, index);
        if (animation == null || animation.layer <= 0 || displays.isEmpty()) {
            return false;
        }
        long now = displays.get(0).getWorld().getGameTime();

        for (ItemDisplay display : displays) {
            PersistentDataContainer pdc = display.getPersistentDataContainer();
            if (!pdc.has(partKey, PersistentDataType.INTEGER)) {
                continue;
            }
            StringBuilder next = new StringBuilder();
            String written = pdc.get(overlayKey, PersistentDataType.STRING);
            if (written != null) {
                for (String one : written.split(";")) {
                    int colon = one.indexOf(':');
                    if (colon <= 0) {
                        continue;
                    }
                    try {
                        RigStore.Animation other = RigAnimations.animationAt(rig, Integer.parseInt(one.substring(0, colon)));
                        // Anything on another layer is kept; this layer is
                        // being taken over.
                        if (other != null && other.layer != animation.layer) {
                            next.append(one).append(';');
                        }
                    } catch (NumberFormatException ignored) {
                        continue;
                    }
                }
            }
            next.append(index).append(':').append(now);
            pdc.set(overlayKey, PersistentDataType.STRING, next.toString());
            pose(display, false);
        }
        return true;
    }

    /** Clears every overlay, leaving the base animation alone. */
    void clearOverlays(List<ItemDisplay> displays) {
        for (ItemDisplay display : displays) {
            PersistentDataContainer pdc = display.getPersistentDataContainer();
            if (pdc.has(overlayKey, PersistentDataType.STRING)) {
                pdc.remove(overlayKey);
                pose(display, true);
            }
        }
    }

}
