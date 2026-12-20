package ai.resourcepack.engine.core.model;

import ai.resourcepack.engine.api.ModelShape;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * A placed model a player cannot walk through: barriers in every block its
 * cubes fill, rather than the one at its anchor.
 *
 * <p><strong>A display entity has no collision at all</strong>, and an
 * Interaction has none for a player either, so the only thing that stops
 * somebody walking into a statue is a real block. {@code solid: true} has
 * always been one barrier in the anchor, which is a crate at the base of a
 * two-block statue and one end of a bench. This is the rest of it, and it is
 * what {@code solid: shape} asks for.
 *
 * <h2>Which blocks</h2>
 *
 * <p>The model's own boxes ({@link ModelShape}), turned, sized and moved the
 * way the picture is, sampled at the centre of every pixel of each candidate block. A
 * block is solid when what is in it reaches across at least four pixels on
 * every axis, a quarter of a block: a table top with its legs, a chair seat with
 * its legs, a thick post. A rug, a painting, a hanging chain or a two-pixel
 * rail is not, because a barrier is a whole cube and a whole cube where a
 * sliver is drawn is a wall nobody can see. Measured once, when the piece goes
 * down or changes, never per tick.
 *
 * <h2>Only ever a block WE put there, or air</h2>
 *
 * <p>The same rule as the anchor's barrier and light: a block that is not air
 * is left alone (the piece is not solid there), a block a living thing stands
 * in is skipped (vanilla will not place a block on somebody either), and what
 * was put down is recorded on the hitbox so that taking it away touches only
 * barriers that are still where we put them. A barrier left behind is
 * invisible and permanent, which is why every path that removes or changes a
 * piece ends here.
 *
 * <h2>Clicking a barrier is clicking the piece</h2>
 *
 * <p>The client clicks whatever is nearer along the aim, and a barrier filling
 * a block is nearly always nearer than the hitbox inside it. So a click on one
 * of these barriers is handed to the piece: a right click as the entity click
 * the hitbox would have received, a left click as an attack on it, so the
 * breaking, the states, the seat and every protection plugin's check run
 * exactly as they do for a click on the hitbox itself.
 */
public final class SolidCells implements Listener {

    /** On the hitbox: the blocks this piece made solid, as dx,dy,dz triples from its anchor. */
    static final String CELLS_KEY = "model-solid-cells";

    /** Samples per axis in each block: one per pixel, at its centre, so none sits on a cube's edge. */
    static final int SAMPLES = 16;
    /** How many pixels on EVERY axis a block's art must reach across to be solid: a quarter of a block. */
    static final int MIN_SPAN = 4;
    /** At most this many blocks per piece, the lowest and nearest first. */
    static final int MAX_CELLS = 128;
    /** How far from its anchor, in blocks on any axis, a piece may make a block solid. */
    static final int MAX_REACH = 8;

    /** The anchor barrier of {@code solid: true}, written by {@link ModelPlacementListener}. */
    private final NamespacedKey anchorKey;
    private final NamespacedKey cellsKey;

    public SolidCells(Plugin plugin) {
        this.anchorKey = new NamespacedKey(plugin, "model-solid");
        this.cellsKey = new NamespacedKey(plugin, CELLS_KEY);
    }

    // ---- which blocks ----------------------------------------------------

    /**
     * Where a placed model's picture is, relative to the centre of its anchor
     * block's floor (which is where its hitbox stands).
     *
     * @param yaw     the placement's heading, as stored on the hitbox
     * @param scale   how big it is drawn, 1 for as built
     * @param moveX   where {@code /rp adjust} moved the picture, in world blocks
     * @param turn    a state's turn on top of the heading, in degrees
     * @param stateX  a state's offset in the model's own frame, at 1x
     */
    public record Pose(double yaw, double scale, double moveX, double moveY, double moveZ,
                       double turn, double stateX, double stateY, double stateZ) {

        public static Pose of(double yaw, double scale) {
            return new Pose(yaw, scale, 0, 0, 0, 0, 0, 0, 0);
        }

        public Pose moved(double[] by) {
            return by == null || by.length < 3 ? this
                    : new Pose(yaw, scale, by[0], by[1], by[2], turn, stateX, stateY, stateZ);
        }

        public Pose inState(double turn, double x, double y, double z) {
            return new Pose(yaw, scale, moveX, moveY, moveZ, turn, x, y, z);
        }
    }

    /**
     * The blocks a model standing like this fills, as {@code {dx, dy, dz}}
     * from its anchor block. Empty for a model with no readable shape.
     *
     * <p>Pure, for the test. The yaw convention is vehicle collision's
     * ({@code ModelObstacles.Obstacle}): the model's +x runs along
     * {@code (cos, sin)} and its +z along {@code (-sin, cos)}. A state's turn
     * adds to the heading, and its offset is in the frame of the heading
     * alone, because that is how {@code pose} composes the display's
     * transformation: translation outside the turn.
     */
    public static List<int[]> cells(ModelShape shape, Pose pose) {
        if (shape == null || shape.isEmpty()) {
            return List.of();
        }
        double scale = pose.scale() > 0 && Double.isFinite(pose.scale()) ? pose.scale() : 1;
        double headingRad = Math.toRadians(pose.yaw());
        double hc = Math.cos(headingRad);
        double hs = Math.sin(headingRad);
        double totalRad = Math.toRadians(pose.yaw() + pose.turn());
        double tc = Math.cos(totalRad);
        double ts = Math.sin(totalRad);
        // The state's offset into the world, the forward of the inverse below.
        double shiftX = pose.moveX() + (pose.stateX() * hc - pose.stateZ() * hs) * scale;
        double shiftZ = pose.moveZ() + (pose.stateX() * hs + pose.stateZ() * hc) * scale;
        double shiftY = pose.moveY() + pose.stateY() * scale;

        double own = shape.reach() * scale;
        double reach = own + Math.hypot(shiftX, shiftZ);
        double[] bounds = shape.bounds();
        int fromX = clamp((int) Math.ceil(-reach - 0.5));
        int toX = clamp((int) Math.floor(reach + 0.5));
        int fromY = clamp((int) Math.floor(bounds[1] * scale + shiftY));
        int toY = clamp((int) Math.ceil(bounds[4] * scale + shiftY) - 1);

        List<int[]> found = new ArrayList<>();
        for (int cy = fromY; cy <= toY; cy++) {
            for (int cx = fromX; cx <= toX; cx++) {
                for (int cz = fromX; cz <= toX; cz++) {
                    // However it is turned, no art is further from where the
                    // picture stands than its own reach: a block wholly outside
                    // that circle cannot hold any.
                    double nearX = Math.max(cx - 0.5, Math.min(cx + 0.5, shiftX)) - shiftX;
                    double nearZ = Math.max(cz - 0.5, Math.min(cz + 0.5, shiftZ)) - shiftZ;
                    if (nearX * nearX + nearZ * nearZ > own * own) {
                        continue;
                    }
                    if (filled(shape, scale, tc, ts, shiftX, shiftY, shiftZ, cx, cy, cz)) {
                        found.add(new int[] {cx, cy, cz});
                    }
                }
            }
        }
        if (found.size() > MAX_CELLS) {
            found.sort(Comparator.<int[]>comparingInt(c -> c[1])
                    .thenComparingInt(c -> Math.abs(c[0]) + Math.abs(c[2])));
            found = new ArrayList<>(found.subList(0, MAX_CELLS));
        }
        return found;
    }

    private static int clamp(int value) {
        return Math.max(-MAX_REACH, Math.min(MAX_REACH, value));
    }

    /** Whether the art in block {@code (cx, cy, cz)} reaches across enough of it on every axis. */
    private static boolean filled(ModelShape shape, double scale, double cos, double sin,
                                  double shiftX, double shiftY, double shiftZ, int cx, int cy, int cz) {
        int minI = SAMPLES;
        int maxI = -1;
        int minJ = SAMPLES;
        int maxJ = -1;
        int minK = SAMPLES;
        int maxK = -1;
        for (int i = 0; i < SAMPLES; i++) {
            // The block (cx, cz) runs from cx - 0.5 to cx + 0.5 about the anchor's centre.
            double dx = cx - 0.5 + (i + 0.5) / SAMPLES - shiftX;
            for (int k = 0; k < SAMPLES; k++) {
                double dz = cz - 0.5 + (k + 0.5) / SAMPLES - shiftZ;
                double lx = (dx * cos + dz * sin) / scale;
                double lz = (-dx * sin + dz * cos) / scale;
                for (int j = 0; j < SAMPLES; j++) {
                    double ly = (cy + (j + 0.5) / SAMPLES - shiftY) / scale;
                    if (shape.contains(lx, ly, lz)) {
                        minI = Math.min(minI, i);
                        maxI = Math.max(maxI, i);
                        minJ = Math.min(minJ, j);
                        maxJ = Math.max(maxJ, j);
                        minK = Math.min(minK, k);
                        maxK = Math.max(maxK, k);
                        if (maxI - minI + 1 >= MIN_SPAN && maxJ - minJ + 1 >= MIN_SPAN
                                && maxK - minK + 1 >= MIN_SPAN) {
                            return true;
                        }
                    }
                }
            }
        }
        return maxI - minI + 1 >= MIN_SPAN && maxJ - minJ + 1 >= MIN_SPAN && maxK - minK + 1 >= MIN_SPAN;
    }

    /** Whether the anchor block itself is among {@code cells}. */
    public static boolean includesAnchor(List<int[]> cells) {
        for (int[] cell : cells) {
            if (cell[0] == 0 && cell[1] == 0 && cell[2] == 0) {
                return true;
            }
        }
        return false;
    }

    /** {@code cells} without the anchor block, for a caller that keeps the anchor itself. */
    public static List<int[]> withoutAnchor(List<int[]> cells) {
        List<int[]> out = new ArrayList<>(cells.size());
        for (int[] cell : cells) {
            if (cell[0] != 0 || cell[1] != 0 || cell[2] != 0) {
                out.add(cell);
            }
        }
        return out;
    }

    // ---- the world -------------------------------------------------------

    /**
     * Makes exactly {@code wanted} solid around {@code hitbox}: barriers this
     * piece put down that are no longer wanted go, wanted blocks that are air
     * and empty of anybody get one, and the record on the hitbox says which.
     */
    public void fill(Interaction hitbox, List<int[]> wanted) {
        PersistentDataContainer data = hitbox.getPersistentDataContainer();
        Block anchor = hitbox.getLocation().getBlock();
        World world = hitbox.getWorld();
        List<int[]> before = recorded(data);
        List<int[]> kept = new ArrayList<>();

        for (int[] cell : before) {
            if (contains(wanted, cell)) {
                continue;
            }
            Block block = anchor.getRelative(cell[0], cell[1], cell[2]);
            if (block.getType() == Material.BARRIER) {
                block.setType(Material.AIR, false);
            }
        }
        for (int[] cell : wanted) {
            Block block = anchor.getRelative(cell[0], cell[1], cell[2]);
            if (block.getY() < world.getMinHeight() || block.getY() >= world.getMaxHeight()) {
                continue;
            }
            if (contains(before, cell) && block.getType() == Material.BARRIER) {
                kept.add(cell);
                continue;
            }
            if (!block.getType().isAir() || occupied(world, block)) {
                continue;
            }
            block.setType(Material.BARRIER, false);
            kept.add(cell);
        }

        if (kept.isEmpty()) {
            data.remove(cellsKey);
        } else {
            int[] packed = new int[kept.size() * 3];
            for (int i = 0; i < kept.size(); i++) {
                packed[i * 3] = kept.get(i)[0];
                packed[i * 3 + 1] = kept.get(i)[1];
                packed[i * 3 + 2] = kept.get(i)[2];
            }
            data.set(cellsKey, PersistentDataType.INTEGER_ARRAY, packed);
        }
    }

    /** Takes away every barrier this piece put down beyond its anchor. */
    public void clear(Interaction hitbox) {
        if (hitbox.getPersistentDataContainer().has(cellsKey, PersistentDataType.INTEGER_ARRAY)) {
            fill(hitbox, List.of());
        }
    }

    private List<int[]> recorded(PersistentDataContainer data) {
        int[] packed = data.get(cellsKey, PersistentDataType.INTEGER_ARRAY);
        List<int[]> out = new ArrayList<>();
        if (packed == null) {
            return out;
        }
        for (int i = 0; i + 2 < packed.length; i += 3) {
            out.add(new int[] {packed[i], packed[i + 1], packed[i + 2]});
        }
        return out;
    }

    private static boolean contains(List<int[]> cells, int[] cell) {
        for (int[] one : cells) {
            if (one[0] == cell[0] && one[1] == cell[1] && one[2] == cell[2]) {
                return true;
            }
        }
        return false;
    }

    /** Whether something alive stands in the block, which a barrier would trap. */
    private static boolean occupied(World world, Block block) {
        BoundingBox box = BoundingBox.of(block);
        return !world.getNearbyEntities(box, entity -> entity instanceof LivingEntity && !entity.isDead()).isEmpty();
    }

    /**
     * The piece a barrier belongs to, if it is one of ours: one this class put
     * down, or the anchor barrier of a {@code solid: true} piece.
     */
    public Optional<Interaction> ownerOf(Block block) {
        if (block.getType() != Material.BARRIER) {
            return Optional.empty();
        }
        double r = MAX_REACH + 1;
        for (Entity entity : block.getWorld().getNearbyEntities(block.getLocation().add(0.5, 0.5, 0.5), r, r, r,
                found -> found instanceof Interaction)) {
            Interaction hitbox = (Interaction) entity;
            PersistentDataContainer data = hitbox.getPersistentDataContainer();
            Block anchor = hitbox.getLocation().getBlock();
            if (anchor.equals(block) && data.has(anchorKey, PersistentDataType.BYTE)) {
                return Optional.of(hitbox);
            }
            if (!data.has(cellsKey, PersistentDataType.INTEGER_ARRAY)) {
                continue;
            }
            int[] cell = {block.getX() - anchor.getX(), block.getY() - anchor.getY(), block.getZ() - anchor.getZ()};
            if (contains(recorded(data), cell)) {
                return Optional.of(hitbox);
            }
        }
        return Optional.empty();
    }

    // ---- clicks ----------------------------------------------------------

    /**
     * A click on one of our barriers, handed to the piece it belongs to.
     *
     * <p>Not {@code ignoreCancelled}: a protection plugin that refuses
     * interacting with a block has no opinion about the piece, and the click
     * forwarded to the piece is asked again in its own terms. Cancelled
     * either way, so nothing is placed against the barrier and a creative
     * player does not break it.
     */
    @EventHandler(priority = EventPriority.LOW)
    public void onClick(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_BLOCK && action != Action.LEFT_CLICK_BLOCK) {
            return;
        }
        Block clicked = event.getClickedBlock();
        if (clicked == null || clicked.getType() != Material.BARRIER) {
            return;
        }
        Optional<Interaction> owner = ownerOf(clicked);
        if (owner.isEmpty()) {
            return;
        }
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) {
            // The off hand fires a second event for the same click; it only
            // needs stopping, or it places a block against the barrier.
            return;
        }
        Player player = event.getPlayer();
        Interaction hitbox = owner.get();
        if (action == Action.LEFT_CLICK_BLOCK) {
            // The same path a punch on the hitbox takes, damage event and all.
            player.attack(hitbox);
            return;
        }
        Vector at = clicked.getLocation().add(0.5, 0.5, 0.5).toVector()
                .subtract(hitbox.getLocation().toVector());
        Bukkit.getPluginManager().callEvent(new PlayerInteractAtEntityEvent(player, hitbox, at, EquipmentSlot.HAND));
    }

    /** Nothing but our own code takes one of our barriers away. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (event.getBlock().getType() == Material.BARRIER && ownerOf(event.getBlock()).isPresent()) {
            event.setCancelled(true);
        }
    }
}
