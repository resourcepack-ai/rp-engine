package ai.resourcepack.engine.core.block;

import ai.resourcepack.engine.api.BlockInfo;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.SoundCategory;
import org.bukkit.Statistic;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Skull;
import org.bukkit.block.data.BlockData;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.NotePlayEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;

/**
 * Keeps ordinary note blocks ordinary on a server whose custom blocks are
 * note blocks underneath.
 *
 * <p>A custom cube is a note block in a note nobody uses (see
 * {@link BlockStates}), and the one state left to the game is the first: note
 * 0, unpowered. Which is exactly where a real note block starts, and one
 * right-click away from the next state - somebody's ruby ore. Left alone, a
 * player tunes a note block twice and mines two custom blocks out of it, and
 * a redstone line into one does the same through the powered flag.
 *
 * <p>So a real note block <strong>never leaves the first state</strong>. Its
 * note and whether it is powered are kept in the chunk's own persistent data
 * instead, and the three things the game would have done with them are done
 * here: a right-click tunes it, a left-click or a redstone signal plays it,
 * at the pitch it was tuned to. The instrument is still the game's, from the
 * block underneath, as it always was.
 *
 * <p>Only on a server that has ever given a note block state to a custom
 * block. Anywhere else nothing here does anything, and note blocks are the
 * game's own.
 *
 * <p>The same answer Nexo and Oraxen give to the same problem.
 */
public final class VanillaNoteBlocks implements Listener {

    /** Notes a note block has. */
    static final int NOTES = 25;

    /** The powered flag, beside the note in the byte kept for a block. */
    static final int POWERED = 32;

    private final Plugin plugin;
    private final CustomBlocks blocks;
    private final BlockStates states;

    public VanillaNoteBlocks(Plugin plugin, CustomBlocks blocks, BlockStates states) {
        this.plugin = plugin;
        this.blocks = blocks;
        this.states = states;
    }

    // ---- what is kept, and the arithmetic --------------------------------

    /** The note after {@code note}, wrapping as the game's does. */
    static int next(int note) {
        return (note + 1) % NOTES;
    }

    /** The pitch a note plays at, as the game works it out. */
    static float pitch(int note) {
        return (float) Math.pow(2.0, (note - 12) / 12.0);
    }

    /** A note and a powered flag as the one byte kept for a block. */
    static byte pack(int note, boolean powered) {
        return (byte) (note % NOTES | (powered ? POWERED : 0));
    }

    static int noteOf(byte kept) {
        return (kept & 31) % NOTES;
    }

    static boolean poweredOf(byte kept) {
        return (kept & POWERED) != 0;
    }

    /** One property's value out of a block's data, as Bukkit writes it. */
    static String property(String data, String name) {
        int at = data.indexOf(name + "=");
        if (at < 0) {
            return "";
        }
        int from = at + name.length() + 1;
        int end = from;
        while (end < data.length() && data.charAt(end) != ',' && data.charAt(end) != ']') {
            end++;
        }
        return data.substring(from, end);
    }

    /** Whether an instrument is one a mob head on top gives, which has one sound and no pitch. */
    static boolean fromHead(String instrument) {
        switch (instrument) {
            case "zombie":
            case "skeleton":
            case "creeper":
            case "dragon":
            case "wither_skeleton":
            case "piglin":
            case "custom_head":
                return true;
            default:
                return false;
        }
    }

    /**
     * The sound an instrument plays, or null for a player's head, whose sound
     * is the head's own.
     */
    static String soundOf(String instrument) {
        if ("custom_head".equals(instrument)) {
            return null;
        }
        if (fromHead(instrument)) {
            return "minecraft:block.note_block.imitate." + ("dragon".equals(instrument) ? "ender_dragon" : instrument);
        }
        return "minecraft:block.note_block." + instrument;
    }

    /** Whether this server has note blocks to look after at all. */
    private boolean active() {
        return states.used(BlockInfo.Base.NOTE_BLOCK);
    }

    /** A note block that is nobody's custom block. */
    private boolean ordinary(Block block) {
        return block != null && block.getType() == Material.NOTE_BLOCK && blocks.at(block).isEmpty();
    }

    private NamespacedKey key(int x, int y, int z) {
        return new NamespacedKey(plugin, "block-note/" + x + "_" + y + "_" + z);
    }

    /** What is kept for a block, or null when nothing is. */
    private Byte kept(Block block) {
        return block.getChunk().getPersistentDataContainer().get(
                key(block.getX(), block.getY(), block.getZ()), PersistentDataType.BYTE);
    }

    private void keep(Block block, int note, boolean powered) {
        PersistentDataContainer data = block.getChunk().getPersistentDataContainer();
        NamespacedKey key = key(block.getX(), block.getY(), block.getZ());
        if (note == 0 && !powered) {
            // Nothing to say about it: the state in the world is the truth.
            data.remove(key);
        } else {
            data.set(key, PersistentDataType.BYTE, pack(note, powered));
        }
    }

    private void forget(Block block) {
        block.getChunk().getPersistentDataContainer().remove(key(block.getX(), block.getY(), block.getZ()));
    }

    private static int worldNote(String data) {
        try {
            return Integer.parseInt(property(data, "note")) % NOTES;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * The note a block is tuned to: what was kept for it, or for one nothing
     * has been kept for, the note it stands in.
     */
    private int noteOf(Block block, String data) {
        Byte kept = kept(block);
        return kept == null ? worldNote(data) : noteOf(kept);
    }

    // ---- tuning ----------------------------------------------------------

    /**
     * A right-click tunes it, here rather than in the game, which would move
     * it into the next state.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || !active() || !ordinary(event.getClickedBlock())) {
            return;
        }
        ItemStack main = event.getPlayer().getInventory().getItemInMainHand();
        ItemStack off = event.getPlayer().getInventory().getItemInOffHand();
        boolean holding = !main.getType().isAir() || !off.getType().isAir();
        if (event.getPlayer().isSneaking() && holding) {
            // Placing against it, which the game does without touching the note.
            return;
        }
        ItemStack held = event.getItem();
        if (held != null && event.getBlockFace() == BlockFace.UP && isHead(held.getType())) {
            // A head goes on top of a note block rather than tuning it.
            return;
        }
        // The game's own tuning never happens, and neither does whatever the
        // held item would have done instead: a block in hand tunes, as it
        // always has, rather than being placed against it.
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block block = event.getClickedBlock();
        String data = block.getBlockData().getAsString();
        int note = next(noteOf(block, data));
        Byte kept = kept(block);
        keep(block, note, kept != null && poweredOf(kept));
        settle(block, data);
        play(block);
        try {
            event.getPlayer().incrementStatistic(Statistic.NOTEBLOCK_TUNED);
        } catch (IllegalArgumentException ignored) {
            // A statistic is not worth a failed click.
        }
    }

    private static boolean isHead(Material material) {
        String name = material.name();
        return name.endsWith("_HEAD") || name.endsWith("_SKULL");
    }

    /**
     * Puts a note block that was left in some other spare state (tuned before
     * the server had custom blocks) back into the first, now that its note is
     * kept here.
     */
    private void settle(Block block, String data) {
        if (worldNote(data) == 0 && !"true".equals(property(data, "powered"))) {
            return;
        }
        String instrument = property(data, "instrument");
        BlockData first = plugin.getServer().createBlockData("minecraft:note_block["
                + (instrument.isEmpty() ? "" : "instrument=" + instrument + ",") + "note=0,powered=false]");
        block.setBlockData(first, false);
    }

    // ---- playing ---------------------------------------------------------

    /**
     * A left-click plays it. The game plays the note of the state, which is
     * the first; a block tuned to anything else is played here instead.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onNote(NotePlayEvent event) {
        Block block = event.getBlock();
        if (!active() || !ordinary(block)) {
            return;
        }
        String data = block.getBlockData().getAsString();
        if (fromHead(property(data, "instrument")) || noteOf(block, data) == worldNote(data)) {
            return;
        }
        event.setCancelled(true);
        play(block);
    }

    /**
     * Redstone plays it, without the powered flag the game would set: that
     * flag is half of what says which custom block a note block is.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPhysics(BlockPhysicsEvent event) {
        Block block = event.getBlock();
        if (block.getType() != Material.NOTE_BLOCK || !active() || !ordinary(block)) {
            return;
        }
        boolean powered = block.isBlockIndirectlyPowered();
        String data = block.getBlockData().getAsString();
        boolean inWorld = "true".equals(property(data, "powered"));
        Byte kept = kept(block);
        boolean was = kept == null ? inWorld : poweredOf(kept);
        if (powered != was) {
            keep(block, noteOf(block, data), powered);
            if (powered) {
                play(block);
            }
        }
        if (powered && !inWorld) {
            // The game is about to set the flag. Coming back off it is left
            // to the game, which is how a block powered before this existed
            // finds its way home.
            event.setCancelled(true);
        }
    }

    /**
     * Plays a note block as the game does: its instrument at its note, with
     * the note particle, and only with air above it unless a head is what
     * makes the sound.
     */
    private void play(Block block) {
        String data = block.getBlockData().getAsString();
        String instrument = property(data, "instrument");
        if (instrument.isEmpty()) {
            instrument = "harp";
        }
        Block above = block.getRelative(BlockFace.UP);
        boolean head = fromHead(instrument);
        if (!head && !above.getType().isAir()) {
            return;
        }
        String sound = soundOf(instrument);
        if (sound == null) {
            sound = headSound(above);
            if (sound == null) {
                return;
            }
        }
        int note = noteOf(block, data);
        Location centre = block.getLocation().add(0.5, 0.5, 0.5);
        block.getWorld().playSound(centre, sound, SoundCategory.RECORDS, 3f, head ? 1f : pitch(note));
        if (!head) {
            // No particles and an offset: the game's way of saying "one note,
            // in this colour".
            block.getWorld().spawnParticle(Particle.NOTE, block.getLocation().add(0.5, 1.2, 0.5),
                    0, note / 24.0, 0, 0, 1);
        }
    }

    /** The sound a player's head was given, if it was given one. */
    private static String headSound(Block above) {
        BlockState state = above.getState();
        if (!(state instanceof Skull)) {
            return null;
        }
        NamespacedKey sound = ((Skull) state).getNoteBlockSound();
        return sound == null ? null : sound.toString();
    }

    // ---- keeping what is kept honest -------------------------------------

    /** A note block put down starts from nothing, whatever stood there before. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (active() && event.getBlockPlaced().getType() == Material.NOTE_BLOCK) {
            forget(event.getBlockPlaced());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (active() && event.getBlock().getType() == Material.NOTE_BLOCK) {
            forget(event.getBlock());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        forget(event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        forget(event.blockList());
    }

    private void forget(List<Block> gone) {
        if (!active()) {
            return;
        }
        for (Block block : gone) {
            if (block.getType() == Material.NOTE_BLOCK) {
                forget(block);
            }
        }
    }

    /** A note block pushed by a piston takes its note with it. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        carry(event.getBlocks(), event.getDirection());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        carry(event.getBlocks(), event.getDirection());
    }

    private void carry(List<Block> moved, BlockFace direction) {
        if (!active()) {
            return;
        }
        // Every one read before any is written: a row of them moves into
        // each other's places.
        List<Block> from = new ArrayList<>();
        List<Byte> notes = new ArrayList<>();
        for (Block block : moved) {
            if (block.getType() != Material.NOTE_BLOCK) {
                continue;
            }
            Byte kept = kept(block);
            if (kept != null) {
                from.add(block);
                notes.add(kept);
            }
        }
        for (Block block : from) {
            forget(block);
        }
        for (int i = 0; i < from.size(); i++) {
            Block to = from.get(i).getRelative(direction);
            // Unpowered where it lands: the signal there is the next update's to say.
            keep(to, noteOf(notes.get(i)), false);
        }
    }
}
