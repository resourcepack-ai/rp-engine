package ai.resourcepack.engine.core.model;

import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.api.ModelShape;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.Interaction;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The real blocks behind a placed Studio model that players collide with or
 * that gives light: barriers where its art is, and a light block.
 *
 * <p>A display entity has neither collision nor light, which is why a content
 * folder's {@code solid:} puts a barrier at the anchor and {@code light:} a
 * light block there. A Studio model gets the same two tricks with one
 * difference: <strong>the barriers follow the model's own shape</strong>, one
 * per block its boxes fill, rather than one cube at the anchor. A pushed model
 * is not authored with a footprint in mind; a two-block sofa with one barrier
 * under its middle is a sofa you walk into at one end and through at the other.
 *
 * <p>The shape is the one vehicles already collide with
 * ({@link StudioModelShapes}), turned and sized the way the placement is, with
 * the same inverse turn {@code ModelObstacles} uses, so a car and a player stop
 * at the same art.
 *
 * <p>What it placed is recorded on the hitbox, so it only ever takes away its
 * own blocks: a barrier somebody put there themselves, or a block that has
 * since replaced one of ours, is never touched.
 */
final class PlacedBlocks {

    /** The most barriers one placement may stand up. A 4x statue is about 30. */
    static final int MAX_CELLS = 96;

    /** Sample points along each axis of a block, when asking how much of it the art fills. */
    private static final int SAMPLES = 8;

    /**
     * How much of a block the art has to fill for that block to be solid.
     *
     * <p>A 4x4-pixel post fills a sixteenth of each block it passes through and
     * has to be solid, or a lamp post is something you walk through. A 2x2 arm
     * reaching into the next block fills a sixty-fourth, and a full barrier there
     * would be a wall in thin air. One in thirty-two sits between the two.
     */
    private static final double MIN_COVER = 1.0 / 32;

    private final NamespacedKey barriersKey;
    private final NamespacedKey lightKey;
    private final NamespacedKey stateKey;

    PlacedBlocks(NamespacedKey barriersKey, NamespacedKey lightKey, NamespacedKey stateKey) {
        this.barriersKey = barriersKey;
        this.lightKey = lightKey;
        this.stateKey = stateKey;
    }

    /**
     * The blocks the shape fills, as {@code {dx, dy, dz}} from the anchor block,
     * for a placement turned {@code yaw} degrees and sized {@code scale}.
     *
     * <p>The model's origin is the middle of the anchor block's floor, which is
     * where the placement puts its hitbox.
     */
    static List<int[]> cellsOf(ModelShape shape, double yaw, double scale) {
        List<int[]> out = new ArrayList<>();
        if (shape == null || shape.isEmpty() || !(scale > 0)) {
            return out;
        }
        double radians = Math.toRadians(yaw);
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        double[] bounds = shape.bounds();
        int reach = (int) Math.ceil(shape.reach() * scale + 0.5);
        int low = (int) Math.floor(bounds[1] * scale);
        int high = (int) Math.ceil(bounds[4] * scale);
        int needed = (int) Math.ceil(MIN_COVER * SAMPLES * SAMPLES * SAMPLES);
        for (int dy = low; dy < high; dy++) {
            for (int dx = -reach; dx <= reach; dx++) {
                for (int dz = -reach; dz <= reach; dz++) {
                    int inside = 0;
                    sampling:
                    for (int i = 0; i < SAMPLES; i++) {
                        // From the model's origin, the middle of the anchor's floor.
                        double px = dx + (i + 0.5) / SAMPLES - 0.5;
                        for (int k = 0; k < SAMPLES; k++) {
                            double pz = dz + (k + 0.5) / SAMPLES - 0.5;
                            // The inverse turn, exactly as ModelObstacles.Obstacle.contains.
                            double lx = (px * cos + pz * sin) / scale;
                            double lz = (-px * sin + pz * cos) / scale;
                            for (int j = 0; j < SAMPLES; j++) {
                                double py = dy + (j + 0.5) / SAMPLES;
                                if (shape.contains(lx, py / scale, lz) && ++inside >= needed) {
                                    break sampling;
                                }
                            }
                        }
                    }
                    if (inside >= needed) {
                        out.add(new int[] {dx, dy, dz});
                        if (out.size() >= MAX_CELLS) {
                            return out;
                        }
                    }
                }
            }
        }
        return out;
    }

    /**
     * Makes the blocks behind {@code hitbox} what its model's settings ask for.
     *
     * @param force rebuild even when the settings, turn and size are what they
     *              were last time; a push passes true, because the shape may
     *              have changed with the art
     */
    void apply(Interaction hitbox, boolean solid, int light, ModelShape shape, float yaw, float scale, boolean force) {
        PersistentDataContainer data = hitbox.getPersistentDataContainer();
        String state = solid + "|" + light + "|" + yaw + "|" + scale;
        boolean anything = solid || light > 0 || data.has(barriersKey, PersistentDataType.STRING)
                || data.has(lightKey, PersistentDataType.STRING);
        if (!anything || (!force && state.equals(data.get(stateKey, PersistentDataType.STRING)))) {
            return;
        }
        Block anchor = hitbox.getLocation().getBlock();

        // The light first, since it may stand where a barrier is about to go.
        int[] litAt = parse(data.get(lightKey, PersistentDataType.STRING));
        if (litAt != null) {
            Block lit = at(anchor, litAt);
            if (lit != null && lit.getType() == Material.LIGHT) {
                lit.setType(Material.AIR, false);
            }
            data.remove(lightKey);
        }

        Set<String> desired = new LinkedHashSet<>();
        if (solid) {
            List<int[]> cells = cellsOf(shape, yaw, scale);
            if (cells.isEmpty()) {
                // No shape to be had (no pack on disk yet, or a model the zip
                // does not carry): the content folder's one barrier.
                cells = List.of(new int[] {0, 0, 0});
            }
            for (int[] cell : cells) {
                desired.add(key(cell));
            }
        }

        Set<String> kept = new LinkedHashSet<>();
        for (String recorded : split(data.get(barriersKey, PersistentDataType.STRING))) {
            int[] cell = parse(recorded);
            if (cell == null) {
                continue;
            }
            Block block = at(anchor, cell);
            if (block == null) {
                // In a chunk this thread cannot touch now: still ours, still there.
                kept.add(recorded);
                continue;
            }
            if (block.getType() != Material.BARRIER) {
                continue;
            }
            if (desired.contains(recorded)) {
                kept.add(recorded);
            } else {
                block.setType(Material.AIR, false);
            }
        }
        for (String wanted : desired) {
            if (kept.contains(wanted)) {
                continue;
            }
            Block block = at(anchor, Objects.requireNonNull(parse(wanted)));
            if (block != null && block.getType().isAir()) {
                block.setType(Material.BARRIER, false);
                kept.add(wanted);
            }
        }
        if (kept.isEmpty()) {
            data.remove(barriersKey);
        } else {
            data.set(barriersKey, PersistentDataType.STRING, String.join(";", kept));
        }

        if (light > 0) {
            // The anchor when it is free; on a solid piece, the first free block
            // straight up from it, which on a lamp post is its top.
            int top = 0;
            for (String cell : kept) {
                int[] c = parse(cell);
                if (c != null && c[0] == 0 && c[2] == 0) {
                    top = Math.max(top, c[1] + 1);
                }
            }
            for (int dy = 0; dy <= top; dy++) {
                Block block = at(anchor, new int[] {0, dy, 0});
                if (block == null || !block.getType().isAir() || kept.contains(key(new int[] {0, dy, 0}))) {
                    continue;
                }
                block.setType(Material.LIGHT, false);
                BlockData blockData = block.getBlockData();
                if (blockData instanceof Levelled) {
                    ((Levelled) blockData).setLevel(light);
                    block.setBlockData(blockData, false);
                }
                data.set(lightKey, PersistentDataType.STRING, key(new int[] {0, dy, 0}));
                break;
            }
        }

        fitHitbox(hitbox, kept, scale);
        data.set(stateKey, PersistentDataType.STRING, state);
    }

    /** Takes away every block this placement put down. */
    void clear(Interaction hitbox) {
        apply(hitbox, false, 0, ModelShape.NONE, 0f, 1f, true);
        hitbox.getPersistentDataContainer().remove(stateKey);
    }

    /**
     * Grows the hitbox past its barriers, or back to the placement's size.
     *
     * <p>The client clicks whichever is nearer along the player's aim, and an
     * entity has to be strictly nearer than the block: a hitbox inside its own
     * barriers could never be clicked again, so the model could not be broken,
     * sat on or used. See {@code ModelPlacementListener.reachPastBarrier}, the
     * same fix for one barrier.
     */
    private static void fitHitbox(Interaction hitbox, Set<String> barriers, float scale) {
        double half = 0;
        double tall = 0;
        for (String cell : barriers) {
            int[] c = parse(cell);
            if (c == null) {
                continue;
            }
            half = Math.max(half, Math.max(Math.abs(c[0]), Math.abs(c[2])) + 0.5);
            tall = Math.max(tall, c[1] + 1);
        }
        float width = barriers.isEmpty() ? scale : (float) Math.max(scale, half * 2 + 0.02);
        float height = barriers.isEmpty() ? scale : (float) Math.max(scale, tall + 0.01);
        if (hitbox.getInteractionWidth() != width) {
            hitbox.setInteractionWidth(width);
        }
        if (hitbox.getInteractionHeight() != height) {
            hitbox.setInteractionHeight(height);
        }
    }

    /** The block at an offset, or null where this thread may not touch it now. */
    private static Block at(Block anchor, int[] cell) {
        int x = anchor.getX() + cell[0];
        int y = anchor.getY() + cell[1];
        int z = anchor.getZ() + cell[2];
        World world = anchor.getWorld();
        if (y < world.getMinHeight() || y >= world.getMaxHeight()) {
            return null;
        }
        if (!world.isChunkLoaded(x >> 4, z >> 4) || !Tasks.owns(world, x >> 4, z >> 4)) {
            return null;
        }
        return world.getBlockAt(x, y, z);
    }

    private static String key(int[] cell) {
        return cell[0] + "," + cell[1] + "," + cell[2];
    }

    private static List<String> split(String stored) {
        return stored == null || stored.isEmpty() ? List.of() : List.of(stored.split(";"));
    }

    private static int[] parse(String cell) {
        if (cell == null) {
            return null;
        }
        String[] parts = cell.split(",");
        if (parts.length != 3) {
            return null;
        }
        try {
            return new int[] {Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2])};
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
