package ai.resourcepack.engine.core.model;

import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.api.ModelInfo;
import ai.resourcepack.engine.api.ModelShape;
import ai.resourcepack.engine.core.Host;
import ai.resourcepack.engine.core.animation.RigMath;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Moves, turns and resizes a model that is already standing in the world.
 *
 * <p>A placed model goes down at the centre of the block it was put on,
 * facing the nearest side, which is right for most of them and wrong for a
 * model whose cubes were not built in the middle of their block: it then sits
 * to one side of where it was put. Fixing that in the editor means a round trip
 * through Studio and a push; this fixes it where it stands.
 *
 * <p><strong>Only what you see moves.</strong> The hitbox stays in the block
 * the model was placed in, and so do its barrier, its light and everything a
 * block lookup finds it by, because every one of those is keyed to that block.
 * That is why the offset is limited to {@link #MAX_OFFSET} on each axis: far
 * enough to centre any model the format allows (its cubes can overhang their
 * block by a block on every side), not so far that the thing you click is
 * somewhere else.
 *
 * <p>Everything is stored on the hitbox, so it survives a restart the way the
 * placement itself does: the offset under {@link #OFFSET_KEY}, the turn in the
 * placement's own heading (which vehicle collision and a connected piece
 * already read) plus a running total under {@link #TURNED_KEY} for the seat,
 * and the size in the placement's own scale key.
 */
public final class ModelAdjust {

    /** How far, in blocks, the picture may move from its block on each axis. */
    public static final double MAX_OFFSET = 1.0;

    /** The smallest and largest size, the same range the Get in-game card offers. */
    public static final float MIN_SIZE = 0.125f;
    public static final float MAX_SIZE = 8f;

    /** On the hitbox: where the picture sits relative to its block, "x,y,z" in blocks. */
    static final String OFFSET_KEY = "model-offset";

    /** On the hitbox: every turn this class has given it, in degrees, for the seat. */
    static final String TURNED_KEY = "model-turned";

    /** On the hitbox: the size it was placed at, kept so a reset can put it back. */
    private static final String PLACED_SIZE_KEY = "model-placed-size";

    /** How far ahead the model to adjust is looked for. */
    private static final double REACH = 8;

    private final Plugin plugin;
    private final RigAnimator animator;
    private final ModelPlacementListener pieces;
    private final Function<String, ModelShape> shapes;

    private final NamespacedKey offsetKey;
    private final NamespacedKey turnedKey;
    private final NamespacedKey placedSizeKey;
    private final NamespacedKey rigModelKey;
    private final NamespacedKey pieceKey;
    private final NamespacedKey placedYawKey;
    private final NamespacedKey scaleKey;
    private final NamespacedKey itemScaleKey;
    private final NamespacedKey partYawKey;
    private final NamespacedKey displaysKey;
    private final NamespacedKey pieceDisplayKey;
    private final NamespacedKey legacyDisplayKey;
    private final NamespacedKey entityKey;

    public ModelAdjust(Plugin plugin, Host host, RigAnimator animator, ModelPlacementListener pieces,
                       Function<String, ModelShape> shapes) {
        this.plugin = plugin;
        this.animator = animator;
        this.pieces = pieces;
        this.shapes = shapes;
        this.offsetKey = host.key(OFFSET_KEY);
        this.turnedKey = host.key(TURNED_KEY);
        this.placedSizeKey = host.key(PLACED_SIZE_KEY);
        this.rigModelKey = host.key("model-id");
        this.pieceKey = host.key("model");
        this.placedYawKey = host.key("model-yaw");
        this.scaleKey = host.key(RigAnimator.SCALE_KEY);
        this.itemScaleKey = host.key("rig-item-scale");
        this.partYawKey = host.key("rig-yaw");
        this.displaysKey = host.key("display-uuids");
        this.pieceDisplayKey = host.key("model-display");
        this.legacyDisplayKey = host.key("display-uuid");
        this.entityKey = host.key("entity");
    }

    /** Where a placed model stands now: its offset in blocks, its heading and its size. */
    public record Adjustment(double x, double y, double z, float yaw, float size) {
    }

    // ---- finding one ---------------------------------------------------

    /** The placed model under the player's crosshair, if there is one within reach. */
    public Optional<Interaction> lookedAt(Player player) {
        RayTraceResult hit = player.getWorld().rayTraceEntities(
                player.getEyeLocation(), player.getEyeLocation().getDirection(), REACH, 0.1,
                entity -> entity instanceof Interaction && isPlaced((Interaction) entity));
        return hit == null ? Optional.empty() : Optional.of((Interaction) hit.getHitEntity());
    }

    /**
     * Whether this is the hitbox of a model somebody placed, as opposed to a
     * vehicle's anchor, a bone's sub-hitbox or a custom mob, all of which are
     * Interactions too and none of which stand on a block.
     */
    public boolean isPlaced(Interaction hitbox) {
        if (hitbox == null || !hitbox.isValid()) return false;
        PersistentDataContainer data = hitbox.getPersistentDataContainer();
        if (!data.has(rigModelKey, PersistentDataType.STRING) && !data.has(pieceKey, PersistentDataType.STRING)) {
            return false;
        }
        if (data.has(entityKey, PersistentDataType.STRING)) return false;
        if (hitbox.getVehicle() != null) return false;
        return !RigPlacementListener.isCarriedAnchor(hitbox);
    }

    /** What to call it in chat: its content id, or Studio's model id. */
    public String nameOf(Interaction hitbox) {
        PersistentDataContainer data = hitbox.getPersistentDataContainer();
        String piece = data.get(pieceKey, PersistentDataType.STRING);
        if (piece != null) return piece;
        String studio = data.get(rigModelKey, PersistentDataType.STRING);
        return studio == null ? "model" : "studio:" + studio;
    }

    // ---- reading -------------------------------------------------------

    public Adjustment of(Interaction hitbox) {
        double[] offset = offsetOf(hitbox.getPersistentDataContainer(), offsetKey);
        return new Adjustment(offset[0], offset[1], offset[2], yawOf(hitbox), sizeOf(hitbox));
    }

    /** The offset stored on a hitbox, or zero. Shared with the seat, which moves with it. */
    static double[] offsetOf(PersistentDataContainer data, NamespacedKey key) {
        String raw = data.get(key, PersistentDataType.STRING);
        double[] out = new double[3];
        if (raw == null) return out;
        String[] parts = raw.split(",");
        if (parts.length != 3) return out;
        try {
            for (int i = 0; i < 3; i++) {
                double value = Double.parseDouble(parts[i].trim());
                out[i] = Double.isFinite(value) ? clampOffset(value) : 0;
            }
        } catch (NumberFormatException malformed) {
            return new double[3];
        }
        return out;
    }

    private float yawOf(Interaction hitbox) {
        Float stored = hitbox.getPersistentDataContainer().get(placedYawKey, PersistentDataType.FLOAT);
        if (stored != null && Float.isFinite(stored)) return stored;
        // Placed before the heading was written on the hitbox: a still
        // display carries it as its own yaw.
        for (Entity display : displaysOf(hitbox)) {
            if (!display.getPersistentDataContainer().has(partYawKey, PersistentDataType.FLOAT)) {
                return display.getLocation().getYaw();
            }
            Float part = display.getPersistentDataContainer().get(partYawKey, PersistentDataType.FLOAT);
            if (part != null) return part;
        }
        return 0f;
    }

    /**
     * Its size: how many times bigger than its own definition. For a Studio
     * model that is its scale, for a content-folder piece the multiplier on top
     * of its {@code place: scale}. The same key either way.
     */
    private float sizeOf(Interaction hitbox) {
        Float stored = hitbox.getPersistentDataContainer().get(scaleKey, PersistentDataType.FLOAT);
        return stored == null || !(stored > 0f) || !Float.isFinite(stored) ? 1f : stored;
    }

    /** What a content-folder piece is defined as, or null for a Studio model. */
    private ModelInfo pieceOf(Interaction hitbox) {
        return pieces == null ? null : pieces.infoOf(hitbox).orElse(null);
    }

    // ---- changing ------------------------------------------------------

    /** Moves the picture by this much, in blocks along the world's axes. */
    public Adjustment move(Interaction hitbox, double dx, double dy, double dz) {
        Adjustment now = of(hitbox);
        return set(hitbox, now.x() + dx, now.y() + dy, now.z() + dz, now.yaw(), now.size());
    }

    /** Turns it by this many degrees; positive is clockwise seen from above. */
    public Adjustment turn(Interaction hitbox, float degrees) {
        Adjustment now = of(hitbox);
        return set(hitbox, now.x(), now.y(), now.z(), now.yaw() + degrees, now.size());
    }

    /** Makes it this size, clamped to the range a placement may be. */
    public Adjustment size(Interaction hitbox, float size) {
        Adjustment now = of(hitbox);
        return set(hitbox, now.x(), now.y(), now.z(), now.yaw(), size);
    }

    /**
     * Moves it so its cubes are centred over its block, leaving its height
     * alone. Empty when the model's shape cannot be read, which is a pack the
     * server has not got or a model with nothing in it.
     */
    public Optional<Adjustment> centre(Interaction hitbox) {
        ModelShape shape = shapeOf(hitbox);
        if (shape == null || shape.isEmpty()) return Optional.empty();
        double[] bounds = shape.bounds();
        double mx = (bounds[0] + bounds[3]) / 2;
        double mz = (bounds[2] + bounds[5]) / 2;
        Adjustment now = of(hitbox);
        double scale = displayScale(hitbox, now.size());
        double radians = Math.toRadians(now.yaw());
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        // An item display draws its model half a turn round from the model
        // file, so at a heading of 0 the model's own +x lands on the world's
        // -x: its +x runs along (-cos, -sin) and its +z along (sin, -cos).
        // Seen in a client, not derived: a model built to the right of its
        // block, placed facing north, stood to the east.
        double wx = -(mx * cos - mz * sin) * scale;
        double wz = -(mx * sin + mz * cos) * scale;
        return Optional.of(set(hitbox, -wx, now.y(), -wz, now.yaw(), now.size()));
    }

    /** Back to how it was placed: no offset, its first heading, its first size. */
    public Adjustment reset(Interaction hitbox) {
        PersistentDataContainer data = hitbox.getPersistentDataContainer();
        Adjustment now = of(hitbox);
        Float turned = data.get(turnedKey, PersistentDataType.FLOAT);
        Float placedSize = data.get(placedSizeKey, PersistentDataType.FLOAT);
        float yaw = now.yaw() - (turned == null ? 0f : turned);
        float size = placedSize == null ? now.size() : placedSize;
        Adjustment done = set(hitbox, 0, 0, 0, yaw, size);
        data.remove(offsetKey);
        data.remove(turnedKey);
        data.remove(placedSizeKey);
        return done;
    }

    /**
     * Gives a piece that replaced another (a crop growing a stage) the offset
     * the old one had been moved to. Its heading came across already, since
     * the new piece is placed facing the old one's.
     */
    void carry(Interaction into, double[] offset, float turned) {
        if (turned != 0f) into.getPersistentDataContainer().set(turnedKey, PersistentDataType.FLOAT, turned);
        if (offset[0] == 0 && offset[1] == 0 && offset[2] == 0) return;
        Adjustment now = of(into);
        set(into, offset[0], offset[1], offset[2], now.yaw(), now.size());
    }

    private ModelShape shapeOf(Interaction hitbox) {
        if (shapes == null) return null;
        PersistentDataContainer data = hitbox.getPersistentDataContainer();
        String piece = data.get(pieceKey, PersistentDataType.STRING);
        String id = piece != null ? piece : data.get(rigModelKey, PersistentDataType.STRING);
        return id == null ? null : shapes.apply(id);
    }

    /** How big the displays are drawn: the size, times a piece's own {@code place: scale}. */
    private float displayScale(Interaction hitbox, float size) {
        ModelInfo info = pieceOf(hitbox);
        return info == null ? size : info.scale() * size;
    }

    private static double clampOffset(double value) {
        return Math.max(-MAX_OFFSET, Math.min(MAX_OFFSET, value));
    }

    /** Rounds to a sixty-fourth of a block, so stepping back and forth lands where it started. */
    private static double tidy(double value) {
        return Math.round(value * 64.0) / 64.0;
    }

    private static float wrap(float degrees) {
        float wrapped = degrees % 360f;
        if (wrapped > 180f) wrapped -= 360f;
        if (wrapped <= -180f) wrapped += 360f;
        return wrapped;
    }

    private Adjustment set(Interaction hitbox, double x, double y, double z, float yaw, float size) {
        PersistentDataContainer data = hitbox.getPersistentDataContainer();
        Adjustment before = of(hitbox);
        x = tidy(clampOffset(x));
        y = tidy(clampOffset(y));
        z = tidy(clampOffset(z));
        yaw = wrap(yaw);
        size = Float.isFinite(size) ? Math.max(MIN_SIZE, Math.min(MAX_SIZE, size)) : before.size();
        float turn = wrap(yaw - before.yaw());

        // What it was placed as, kept the first time it changes: a reset goes
        // back to it, and a broken Studio rig gives back the item it came from
        // rather than one at whatever size it was last left at.
        if (size != before.size() && !data.has(placedSizeKey, PersistentDataType.FLOAT)) {
            data.set(placedSizeKey, PersistentDataType.FLOAT, before.size());
            if (pieceOf(hitbox) == null && !data.has(itemScaleKey, PersistentDataType.FLOAT)) {
                data.set(itemScaleKey, PersistentDataType.FLOAT, before.size());
            }
        }

        if (x == 0 && y == 0 && z == 0) {
            data.remove(offsetKey);
        } else {
            data.set(offsetKey, PersistentDataType.STRING, x + "," + y + "," + z);
        }
        if (turn != 0f) {
            Float turned = data.get(turnedKey, PersistentDataType.FLOAT);
            float total = wrap((turned == null ? 0f : turned) + turn);
            if (total == 0f) data.remove(turnedKey);
            else data.set(turnedKey, PersistentDataType.FLOAT, total);
        }
        data.set(placedYawKey, PersistentDataType.FLOAT, yaw);
        if (size == 1f) data.remove(scaleKey);
        else data.set(scaleKey, PersistentDataType.FLOAT, size);

        apply(hitbox, before, x, y, z, turn, size);
        return new Adjustment(x, y, z, yaw, size);
    }

    /**
     * Puts every display where the hitbox now says it goes.
     *
     * <p>Each part keeps whatever it already had that is not ours to change -
     * a corner piece's extra quarter turn, a door's swing - by applying the
     * CHANGE in heading and size rather than writing either afresh.
     */
    private void apply(Interaction hitbox, Adjustment before, double x, double y, double z,
                       float turn, float size) {
        ModelInfo info = pieceOf(hitbox);
        float oldScale = displayScale(hitbox, before.size());
        float newScale = displayScale(hitbox, size);
        boolean resized = oldScale != newScale;

        // Every part of a placed model shares one anchor, the centre of its
        // block, and carries its own offset inside its matrix.
        Location hitboxAt = hitbox.getLocation();
        Location anchor = new Location(hitbox.getWorld(),
                hitboxAt.getBlockX() + 0.5 + x, hitboxAt.getBlockY() + 0.5 + y, hitboxAt.getBlockZ() + 0.5 + z);

        for (Entity entity : displaysOf(hitbox)) {
            if (!(entity instanceof ItemDisplay display)) continue;
            PersistentDataContainer part = display.getPersistentDataContainer();
            Float partYaw = part.get(partYawKey, PersistentDataType.FLOAT);
            boolean moving = partYaw != null;
            Location to = anchor.clone();
            if (moving) {
                // Its heading is in its pose, not on the entity.
                part.set(partYawKey, PersistentDataType.FLOAT, partYaw + turn);
                to.setYaw(display.getLocation().getYaw());
            } else {
                to.setYaw(display.getLocation().getYaw() + turn);
                if (resized) display.setTransformation(rescaled(display.getTransformation(), oldScale, newScale));
            }
            if (resized) {
                if (newScale == 1f) part.remove(scaleKey);
                else part.set(scaleKey, PersistentDataType.FLOAT, newScale);
                if (info != null) {
                    display.setDisplayWidth(Math.max(1f, info.width() * newScale));
                    display.setDisplayHeight(Math.max(1f, info.height() * newScale));
                }
            }
            moveDisplay(display, to, moving);
        }

        if (resized) {
            // The hitbox grows with it, as it does when a bigger one is placed.
            float width = info == null ? newScale : info.width() * newScale;
            float height = info == null ? newScale : info.height() * newScale;
            if (info != null && info.solid()) {
                width = Math.max(width, 1.02f);
                height = Math.max(height, 1.01f);
            }
            hitbox.setInteractionWidth(width);
            hitbox.setInteractionHeight(height);
        }
        // A piece solid through its shape is solid where the picture now is.
        afterChange.accept(hitbox);
    }

    /** Told about every piece once it has been moved, turned or resized; see {@link #afterChange}. */
    private java.util.function.Consumer<Interaction> afterChange = hitbox -> { };

    /**
     * What to run on a piece after it changed: wired at startup to work its
     * solid blocks out again, which are measured off where the picture is.
     */
    public void afterChange(java.util.function.Consumer<Interaction> afterChange) {
        this.afterChange = afterChange == null ? hitbox -> { } : afterChange;
    }

    /**
     * The same matrix at another size, its floor kept on the block's floor.
     *
     * <p>A still display's translation is the lift that keeps a scaled model
     * standing on its block, plus whatever a state moved it by, which scales
     * with the model. So: take the lift off, scale what is left, put the new
     * lift on. A display at its default is the plain {@link RigMath#scaledTransformation}.
     */
    private static Transformation rescaled(Transformation now, float oldScale, float newScale) {
        Vector3f translation = new Vector3f(now.getTranslation());
        translation.y -= 0.5f * (oldScale - 1f);
        translation.mul(newScale / oldScale);
        translation.y += 0.5f * (newScale - 1f);
        Vector3f scale = new Vector3f(now.getScale()).mul(newScale / oldScale);
        return new Transformation(translation, now.getLeftRotation(), scale, now.getRightRotation());
    }

    /**
     * Moves one display, carrying whatever rides it.
     *
     * <p>A bone's seat and sub-hitbox are passengers of its display, and an
     * entity with passengers refuses to be teleported on Spigot, so they get
     * off, it moves, and they get back on.
     */
    private void moveDisplay(ItemDisplay display, Location to, boolean moving) {
        List<Entity> riders = new ArrayList<>(display.getPassengers());
        for (Entity rider : riders) display.removePassenger(rider);
        Tasks.teleport(display, to).whenComplete((moved, failed) -> Tasks.on(plugin, display, () -> {
            for (Entity rider : riders) {
                if (rider.isValid()) display.addPassenger(rider);
            }
            if (moving) animator.poseNow(display);
        }));
    }

    /** The displays a hitbox is drawn by, whichever key the placement wrote them under. */
    private List<Entity> displaysOf(Interaction hitbox) {
        PersistentDataContainer data = hitbox.getPersistentDataContainer();
        String joined = data.get(displaysKey, PersistentDataType.STRING);
        if (joined == null) joined = data.get(pieceDisplayKey, PersistentDataType.STRING);
        if (joined == null) joined = data.get(legacyDisplayKey, PersistentDataType.STRING);
        List<Entity> out = new ArrayList<>();
        if (joined == null || joined.isEmpty()) return out;
        for (String raw : joined.split(",")) {
            try {
                Entity found = Bukkit.getEntity(UUID.fromString(raw.trim()));
                if (found != null && found.isValid()) out.add(found);
            } catch (IllegalArgumentException malformed) {
                // One bad id costs that part, not the model.
            }
        }
        return out;
    }
}
