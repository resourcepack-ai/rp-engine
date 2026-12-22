package ai.resourcepack.engine.core.block;

import ai.resourcepack.engine.api.BlockInfo;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.core.Messages;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;

/**
 * Which vanilla block state each custom block is.
 *
 * <p><strong>This file is the one thing in the plugin that must never be lost
 * or reordered.</strong> A custom block standing in somebody's world is a note
 * block in a particular state; this says which id that state was. Lose it and
 * every custom block on the server becomes a different block — not broken, not
 * missing, but visibly the wrong thing, in a way no reload can repair.
 *
 * <p>So: <strong>append-only</strong>. An id gets a number the first time it is
 * seen and keeps it for ever. A block deleted from a pack keeps its number
 * reserved rather than freeing it, because the world may still be full of them
 * and a pack is often deleted by accident. Numbers are handed out in the order
 * ids are first seen, never sorted, because sorting is exactly the thing that
 * would renumber everybody when a pack is added.
 *
 * <p>This is the file the item scheme was designed to avoid — an id-to-number
 * mapping that has to survive for ever. It exists here because a custom block
 * genuinely cannot work without one: the number is IN the world, in every
 * chunk somebody has built with.
 */
public final class BlockStates {

    /**
     * The instruments a note block can be in, minus the ones the game picks
     * from a mob head above it.
     *
     * <p>Order is fixed for ever: it is what turns a number into a state.
     */
    private static final List<String> INSTRUMENTS = List.of(
            "harp", "basedrum", "snare", "hat", "bass", "flute", "bell", "guitar",
            "chime", "xylophone", "iron_xylophone", "cow_bell", "didgeridoo", "bit",
            "banjo", "pling");

    /** Notes per instrument. */
    private static final int NOTES = 25;

    /**
     * How many identities a note block has: note and powered, and NOT the
     * instrument.
     *
     * <p>This is the whole design, and it was learned the hard way. A note
     * block recomputes its instrument from the block beneath it whenever that
     * block changes, and <strong>cancelling {@code BlockPhysicsEvent} does not
     * stop it</strong> on 1.21.8 — the recompute happens in the block's own
     * shape update, which no event can refuse. A custom block identified by
     * its instrument therefore turned into a different custom block the moment
     * somebody put hay under it, which the integration harness caught by doing
     * exactly that.
     *
     * <p>So the instrument is not part of the identity. Every instrument for a
     * given note and powered flag points at the same model, and the game may
     * change it as often as it likes without changing what the block is. The
     * cost is the pool: fifty rather than eight hundred per base, which is why
     * {@link BlockInfo.Base#MUSHROOM_STEM} is there and why a server with
     * hundreds of blocks should use it.
     */
    private static final int NOTE_IDENTITIES = NOTES * 2;

    /** Faces of a mushroom stem, in the order the state string writes them. */
    private static final List<String> FACES = List.of("north", "east", "south", "west", "up", "down");

    /**
     * The first note-block state, which is what a player placing an ordinary
     * note block gets. Never handed out, so a vanilla note block stays one.
     */
    private static final int FIRST = 1;

    /**
     * Whether this server has frozen tripwire, with Paper's
     * {@code block-updates.disable-tripwire-updates}.
     *
     * <p>A tripwire's four connections follow the string beside it, and its
     * powered flag follows whoever walks through it - on an ordinary server,
     * in a shape update nothing can refuse, exactly like a note block's
     * instrument. So, as with the instrument, they are not part of what a
     * plant is: a plant is a <em>disarmed</em> tripwire (no string is ever
     * left disarmed) told apart by {@code attached} alone, which is two plants.
     * With updates frozen the connections stay as they were set, so they are
     * part of it too, and there are thirty-two. Powered never is: nothing says
     * the freeze reaches somebody walking through.
     *
     * <p>Static because it is a fact about the server, read once at start.
     * The numbers mean the same in both modes - the first two are the two
     * that need no freeze - so a server can turn the freeze on later and
     * keep every plant.
     */
    private static volatile boolean tripwireFrozen;

    /** Says whether this server freezes tripwire updates. Called once at start, before anything loads. */
    public static void tripwireFrozen(boolean frozen) {
        tripwireFrozen = frozen;
    }

    /** Whether this server freezes tripwire updates. */
    public static boolean tripwireFrozen() {
        return tripwireFrozen;
    }

    /** How many plants tripwire holds with updates frozen. */
    static final int FROZEN_TRIPWIRES = 32;

    /** And without. */
    static final int LOOSE_TRIPWIRES = 2;

    /** What the file holds. A wrapper so a later field has somewhere to go. */
    private static final class Saved {
        Map<String, Integer> noteBlock;
        Map<String, Integer> mushroomStem;
        Map<String, Integer> tripwire;
        /** Block id to the vanilla block it took over, for every shape but a cube. */
        Map<String, String> shaped;
    }

    /**
     * The vanilla blocks each shape may take over, in the order they are
     * handed out.
     *
     * <p>Waxed copper because it never changes on its own and almost nobody
     * builds with every one of the four ages of it; the slab pool starts with
     * the petrified oak slab, which survival cannot obtain at all and so costs
     * nobody anything. Within the copper, weathered and exposed go first:
     * fresh and fully green copper are what builders actually choose, so they
     * are the last given away.
     *
     * <p><strong>Order is fixed for ever</strong>, for the same reason the note
     * block numbering is - though here it only decides what is handed out
     * NEXT. What has been handed out is saved by name.
     */
    private static final Map<BlockInfo.Shape, List<String>> POOLS = Map.of(
            BlockInfo.Shape.STAIRS, copper("cut_copper_stairs"),
            BlockInfo.Shape.SLAB, prepend("petrified_oak_slab", copper("cut_copper_slab")),
            BlockInfo.Shape.DOOR, copper("copper_door"),
            BlockInfo.Shape.TRAPDOOR, copper("copper_trapdoor"),
            BlockInfo.Shape.GRATE, copper("copper_grate"),
            // Bulbs by brightness, brightest first: a bulb's light is its
            // age's, and a lamp is what somebody wants one for.
            BlockInfo.Shape.BULB, List.of("waxed_copper_bulb", "waxed_exposed_copper_bulb",
                    "waxed_weathered_copper_bulb", "waxed_oxidized_copper_bulb"));

    private static List<String> copper(String kind) {
        return List.of("waxed_weathered_" + kind, "waxed_exposed_" + kind,
                "waxed_oxidized_" + kind, "waxed_" + kind);
    }

    private static List<String> prepend(String first, List<String> rest) {
        List<String> out = new ArrayList<>();
        out.add(first);
        out.addAll(rest);
        return List.copyOf(out);
    }

    private final Gson gson = new Gson();
    private final File file;

    /** id -> state number, per base. Insertion-ordered, and never re-sorted. */
    private final Map<String, Integer> noteBlock = new LinkedHashMap<>();
    private final Map<String, Integer> mushroomStem = new LinkedHashMap<>();
    private final Map<String, Integer> tripwire = new LinkedHashMap<>();
    private final Map<String, String> shaped = new LinkedHashMap<>();

    public BlockStates(File dataFolder) {
        this.file = new File(dataFolder, "blocks.json");
    }

    /** Namespaces of the packs stacked on the shared one, which take their states from the far end. */
    private volatile java.util.Set<String> extras = java.util.Set.of();

    /**
     * Whose blocks are given states from the far end of what is free, so that
     * they never move the next one a shared pack's block gets. Only what is
     * handed out next: nothing already given moves. See {@code Bundles.extras}.
     */
    public void extras(java.util.Set<String> namespaces) {
        this.extras = java.util.Set.copyOf(namespaces);
    }

    /** How many blocks a base can hold, minus the one state left to vanilla. */
    public static int capacity(BlockInfo.Base base) {
        if (base == BlockInfo.Base.TRIPWIRE) {
            // No state of a disarmed tripwire is vanilla's, so none is held back.
            return tripwireFrozen ? FROZEN_TRIPWIRES : LOOSE_TRIPWIRES;
        }
        return (base == BlockInfo.Base.MUSHROOM_STEM ? 64 : NOTE_IDENTITIES) - FIRST;
    }

    /**
     * The state a block is, allocating one if this is the first time.
     *
     * @return empty only when the base has run out of states
     */
    public Optional<Integer> numberFor(BlockInfo block) {
        return numberFor(block, block.defaultState());
    }

    /**
     * The spare state one of a block's own states is, allocating it if this is
     * the first time.
     *
     * <p>A block's placed state is filed under the block's id alone, which is
     * what every block was filed under before blocks had states: one that
     * gains a property later keeps its number for the state it was always in,
     * and every one already standing in a world stays what it was.
     *
     * @return empty only when the base has run out of states
     */
    public Optional<Integer> numberFor(BlockInfo block, String state) {
        Map<String, Integer> allocated = mapFor(block.base());
        String key = keyOf(block, state);
        Integer already = allocated.get(key);
        if (already != null) {
            return Optional.of(already);
        }
        boolean extra = extras.contains(block.id().namespace());
        int room = capacity(block.base());
        for (int i = 0; i < room; i++) {
            int next = FIRST + (extra ? room - 1 - i : i);
            if (!allocated.containsValue(next)) {
                allocated.put(key, next);
                return Optional.of(next);
            }
        }
        return Optional.empty();
    }

    /** What a block was allocated, without allocating one. */
    public Optional<Integer> existing(BlockInfo block) {
        return existing(block, block.defaultState());
    }

    /** What one of a block's states was allocated, without allocating one. */
    public Optional<Integer> existing(BlockInfo block, String state) {
        return Optional.ofNullable(mapFor(block.base()).get(keyOf(block, state)));
    }

    /**
     * What a state of a block is filed under: the id for its placed state,
     * {@code id[state]} for the rest.
     */
    public static String keyOf(BlockInfo block, String state) {
        String id = block.id().toString();
        return state == null || state.isEmpty() || state.equals(block.defaultState()) ? id : id + "[" + state + "]";
    }

    /** Which block a state belongs to, for a block being broken or clicked. */
    public Optional<ContentId> at(BlockInfo.Base base, int number) {
        for (Map.Entry<String, Integer> entry : mapFor(base).entrySet()) {
            if (entry.getValue() == number) {
                String key = entry.getKey();
                int bracket = key.indexOf('[');
                return ContentId.parse(bracket < 0 ? key : key.substring(0, bracket));
            }
        }
        return Optional.empty();
    }

    // ---- shapes ----------------------------------------------------------

    /** The vanilla blocks {@code shape} may take, in the order they are handed out. */
    public static List<String> pool(BlockInfo.Shape shape) {
        return POOLS.getOrDefault(shape, List.of());
    }

    /** Every vanilla block any shape may take. */
    public static java.util.Set<String> everyPooled() {
        java.util.Set<String> all = new java.util.LinkedHashSet<>();
        POOLS.values().forEach(all::addAll);
        return all;
    }

    /**
     * The vanilla block a shaped block takes over, handing one out if this is
     * the first time.
     *
     * <p>A block that names its own ({@code base: minecraft:spruce_stairs})
     * gets exactly that, if nothing else has it; anything else is given the
     * first of its shape's pool nobody has. Whatever it was given is kept by
     * name, so a later pack, or a server moved to an older version where some
     * of the pool does not exist, never reshuffles what is standing in a world.
     *
     * @param exists whether this server has a block by that name
     * @return empty when the pool is used up, the named block is taken or
     *         missing, or what was given before does not exist on this server
     */
    public Optional<String> shapedFor(BlockInfo block, java.util.function.Predicate<String> exists) {
        String id = block.id().toString();
        String already = shaped.get(id);
        if (already != null) {
            return exists.test(already) ? Optional.of(already) : Optional.empty();
        }
        if (block.takes().isPresent()) {
            String wanted = bare(block.takes().get());
            if (shaped.containsValue(wanted) || !exists.test(wanted)) {
                return Optional.empty();
            }
            shaped.put(id, wanted);
            return Optional.of(wanted);
        }
        List<String> pool = new ArrayList<>(pool(block.shape()));
        if (extras.contains(block.id().namespace())) {
            java.util.Collections.reverse(pool);
        }
        for (String candidate : pool) {
            if (!shaped.containsValue(candidate) && exists.test(candidate)) {
                shaped.put(id, candidate);
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    /** What a shaped block was given, without giving it anything. */
    public Optional<String> existingShaped(BlockInfo block) {
        return Optional.ofNullable(shaped.get(block.id().toString()));
    }

    /** Every vanilla block taken over, by the id that took it. */
    public Map<String, String> shaped() {
        return Map.copyOf(shaped);
    }

    /** How many of a shape's pool are still free, counting only what this server has. */
    public int remaining(BlockInfo.Shape shape, java.util.function.Predicate<String> exists) {
        int free = 0;
        for (String candidate : pool(shape)) {
            if (!shaped.containsValue(candidate) && exists.test(candidate)) {
                free++;
            }
        }
        return free;
    }

    /** {@code minecraft:spruce_stairs} or {@code SPRUCE_STAIRS} to {@code spruce_stairs}. */
    static String bare(String name) {
        String lower = name.trim().toLowerCase(java.util.Locale.ROOT);
        return lower.startsWith("minecraft:") ? lower.substring("minecraft:".length()) : lower;
    }

    /**
     * What a taken-over block looks like to somebody who builds with the real
     * thing: the same copper without its wax (which looks identical), or for
     * the petrified slab an ordinary oak one. Null for a block with no such
     * twin, which is every block a pack named for itself.
     */
    public static String vanillaTwin(String taken) {
        if (taken.equals("petrified_oak_slab")) {
            return "oak_slab";
        }
        return taken.startsWith("waxed_") ? taken.substring("waxed_".length()) : null;
    }

    /** Every id allocated on a base, in the order they were allocated. */
    public Map<String, Integer> allocated(BlockInfo.Base base) {
        return Map.copyOf(mapFor(base));
    }

    /** Whether a base has ever had a state given out, which is for good. */
    public boolean used(BlockInfo.Base base) {
        return !mapFor(base).isEmpty();
    }

    /** How many are left. */
    public int remaining(BlockInfo.Base base) {
        return capacity(base) - mapFor(base).size();
    }

    private Map<String, Integer> mapFor(BlockInfo.Base base) {
        if (base == BlockInfo.Base.TRIPWIRE) {
            return tripwire;
        }
        return base == BlockInfo.Base.MUSHROOM_STEM ? mushroomStem : noteBlock;
    }

    // ---- turning a number into a state ----------------------------------

    /**
     * What identifies a block, as a blockstate fragment.
     *
     * <p>For a note block this is the note and the powered flag and nothing
     * else — see {@link #NOTE_IDENTITIES}. Notes are handed out before powered
     * ones, so the first twenty-four blocks a server defines are the half
     * redstone has no opinion about.
     */
    public static String identityOf(BlockInfo.Base base, int number) {
        if (base == BlockInfo.Base.TRIPWIRE) {
            // Number n is the bits of n - 1: attached, then east, north,
            // south and west. The first two have no connections, which is
            // what makes them the two a server without the freeze can hold.
            int bits = number - FIRST;
            String identity = "attached=" + ((bits & 1) == 1) + ",disarmed=true";
            if (!tripwireFrozen) {
                return identity;
            }
            return "attached=" + ((bits & 1) == 1) + ",disarmed=true,east=" + ((bits >> 1 & 1) == 1)
                    + ",north=" + ((bits >> 2 & 1) == 1) + ",south=" + ((bits >> 3 & 1) == 1)
                    + ",west=" + ((bits >> 4 & 1) == 1);
        }
        if (base == BlockInfo.Base.MUSHROOM_STEM) {
            StringBuilder state = new StringBuilder();
            for (int i = 0; i < FACES.size(); i++) {
                state.append(i == 0 ? "" : ",").append(FACES.get(i)).append('=')
                        .append((number >> i & 1) == 1);
            }
            return state.toString();
        }
        return "note=" + number % NOTES + ",powered=" + (number / NOTES > 0);
    }

    /**
     * Every full blockstate that means this block, for the resource pack.
     *
     * <p>Sixteen for a note block, one per instrument, all pointing at the
     * same model — which is what makes the game's own instrument changes
     * invisible.
     */
    public static List<String> statesFor(BlockInfo.Base base, int number) {
        if (base == BlockInfo.Base.TRIPWIRE) {
            // Every state that agrees with the identity, written as the game
            // writes a tripwire's: attached, disarmed, east, north, powered,
            // south, west. Without the freeze that is all thirty-two of its
            // connections and both its powered states.
            List<String> states = new ArrayList<>();
            for (String state : everyState(base)) {
                if (identityOfData(base, "[" + state + "]").equals(identityOf(base, number))) {
                    states.add(state);
                }
            }
            return states;
        }
        if (base == BlockInfo.Base.MUSHROOM_STEM) {
            return List.of(identityOf(base, number));
        }
        List<String> states = new ArrayList<>();
        for (String instrument : INSTRUMENTS) {
            states.add("instrument=" + instrument + "," + identityOf(base, number));
        }
        return states;
    }

    /** Every state of a base, for writing a variants map that covers them all. */
    public static List<String> everyState(BlockInfo.Base base) {
        if (base == BlockInfo.Base.TRIPWIRE) {
            List<String> tripwires = new ArrayList<>();
            for (int bits = 0; bits < 128; bits++) {
                tripwires.add("attached=" + ((bits & 1) == 1) + ",disarmed=" + ((bits >> 1 & 1) == 1)
                        + ",east=" + ((bits >> 2 & 1) == 1) + ",north=" + ((bits >> 3 & 1) == 1)
                        + ",powered=" + ((bits >> 4 & 1) == 1) + ",south=" + ((bits >> 5 & 1) == 1)
                        + ",west=" + ((bits >> 6 & 1) == 1));
            }
            return tripwires;
        }
        List<String> all = new ArrayList<>();
        for (int number = 0; number < capacity(base) + FIRST; number++) {
            all.addAll(statesFor(base, number));
        }
        return all;
    }

    /**
     * The identity of a block standing in the world, from its own data.
     *
     * <p>Bukkit writes {@code minecraft:note_block[instrument=harp,note=1,
     * powered=false]}; this is the part of that which says what the block is.
     */
    public static String identityOfData(BlockInfo.Base base, String data) {
        int open = data.indexOf('[');
        int close = data.lastIndexOf(']');
        String inside = open < 0 || close < open ? "" : data.substring(open + 1, close);
        if (base == BlockInfo.Base.MUSHROOM_STEM) {
            // Bukkit writes the faces alphabetically (down, east, north...);
            // the identity names them in FACES order, so they are put back
            // in that order rather than compared as written.
            Map<String, String> faces = new HashMap<>();
            for (String part : inside.split(",")) {
                int equals = part.indexOf('=');
                if (equals > 0) {
                    faces.put(part.substring(0, equals).trim(), part.substring(equals + 1).trim());
                }
            }
            StringBuilder identity = new StringBuilder();
            for (String face : FACES) {
                String value = faces.get(face);
                if (value != null) {
                    identity.append(identity.length() == 0 ? "" : ",").append(face).append('=').append(value);
                }
            }
            return identity.toString();
        }
        if (base == BlockInfo.Base.TRIPWIRE) {
            List<String> kept = tripwireFrozen
                    ? List.of("attached=", "disarmed=", "east=", "north=", "south=", "west=")
                    : List.of("attached=", "disarmed=");
            StringBuilder identity = new StringBuilder();
            for (String part : inside.split(",")) {
                for (String prefix : kept) {
                    if (part.startsWith(prefix)) {
                        identity.append(identity.length() == 0 ? "" : ",").append(part);
                    }
                }
            }
            return identity.toString();
        }
        StringBuilder identity = new StringBuilder();
        for (String part : inside.split(",")) {
            if (part.startsWith("note=") || part.startsWith("powered=")) {
                identity.append(identity.length() == 0 ? "" : ",").append(part);
            }
        }
        return identity.toString();
    }

    // ---- the file --------------------------------------------------------

    /** Reads what was saved. A missing file is a server with no blocks yet. */
    public void load(Logger logger) {
        if (!file.isFile()) {
            return;
        }
        try {
            Saved saved = gson.fromJson(
                    new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8), Saved.class);
            if (saved == null) {
                return;
            }
            copyInto(saved.noteBlock, noteBlock);
            copyInto(saved.mushroomStem, mushroomStem);
            copyInto(saved.tripwire, tripwire);
            if (saved.shaped != null) {
                shaped.putAll(saved.shaped);
            }
        } catch (IOException | JsonSyntaxException e) {
            // Deliberately loud, and deliberately not overwritten. Every custom
            // block in every world depends on this file, so a server owner has
            // to see this rather than find out by walking past a wall that used
            // to be one thing and is now another.
            logger.severe(Messages.get("console.blocks.blocks-json-could-not-be", "error", e.getMessage()));
            logger.severe(Messages.get("console.blocks.custom-blocks-already-placed-in"));
        }
    }

    private static void copyInto(Map<String, Integer> from, Map<String, Integer> to) {
        if (from == null) {
            return;
        }
        // Order matters and a JSON object preserves it, so this is a straight
        // copy rather than anything that sorts.
        to.putAll(from);
    }

    /** Writes them out. Called whenever an allocation happened. */
    public void save(Logger logger) {
        Saved saved = new Saved();
        saved.noteBlock = new LinkedHashMap<>(noteBlock);
        saved.mushroomStem = new LinkedHashMap<>(mushroomStem);
        saved.tripwire = tripwire.isEmpty() ? null : new LinkedHashMap<>(tripwire);
        // Absent rather than empty when nothing has been taken, so a server
        // with no shaped blocks writes the same file it always did.
        saved.shaped = shaped.isEmpty() ? null : new LinkedHashMap<>(shaped);
        try {
            Files.createDirectories(file.getParentFile().toPath());
            Files.write(file.toPath(), gson.toJson(saved).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            logger.severe(Messages.get("console.blocks.could-not-write-blocks-json", "error", e.getMessage()));
        }
    }
}
