package ai.resourcepack.engine.api;

import java.util.Objects;

/**
 * What a content pack said about placing a model.
 *
 * <p>Placed model is an item you can put down. It renders as a display entity
 * rather than a block, so it is not limited to a cube and not limited to the
 * block grid — and pays for that by needing its own hitbox, because a display
 * entity cannot be clicked or collided with.
 *
 * <p>Free of Bukkit, so parsing is testable without a server.
 */
public final class ModelInfo {

    /** How a piece turns to face the player when it is put down. */
    /**
     * What a piece can be put on.
     *
     * <p>A torch goes on a wall, a chandelier hangs from a ceiling, and a
     * chair does neither. Refusing the wrong surface at placement time is the
     * difference between a lamp that reads as designed and one somebody has
     * stuck to the underside of a floor.
     */
    public enum Surface {

        /** The top of a block. Chairs, tables, statues. Everything, mostly. */
        FLOOR,

        /** The side of one. Torches, signs, brackets. */
        WALL,

        /** The underside. Chandeliers, hanging plants. */
        CEILING,

        /** Anywhere at all. */
        ANY;

        /** Whether this piece may be placed against {@code face}. */
        public boolean accepts(org.bukkit.block.BlockFace face) {
            switch (this) {
                case ANY:
                    return true;
                case WALL:
                    return face != org.bukkit.block.BlockFace.UP
                            && face != org.bukkit.block.BlockFace.DOWN;
                case CEILING:
                    return face == org.bukkit.block.BlockFace.DOWN;
                default:
                    return face == org.bukkit.block.BlockFace.UP;
            }
        }
    }

    public enum Facing {

        /** Snapped to north/east/south/west, like a placed furnace. */
        CARDINAL,

        /** Snapped to eight directions, for something that reads as angled. */
        DIAGONAL,

        /** Whatever the player was looking at. */
        FREE,

        /** Always the same way, for something with no front. */
        FIXED
    }

    /**
     * A piece that plays music discs: a gramophone, a radio, a jukebox that
     * does not look like a jukebox.
     *
     * <p>Right-click with a disc to put it in, right-click again to take it
     * out. A display entity cannot be a jukebox block, so the disc is kept on
     * the piece and the record is played at it, exactly as the barrier stands
     * in for collision and the light block for light.
     */
    public static final class Jukebox {

        private final float volume;
        private final float pitch;
        private final String permission;
        private final ContentId playingModel;

        private Jukebox(float volume, float pitch, String permission, ContentId playingModel) {
            this.volume = volume;
            this.pitch = pitch;
            this.permission = permission;
            this.playingModel = playingModel;
        }

        /**
         * @param volume       1 is a vanilla jukebox: heard about 64 blocks away
         * @param pitch        1 is the record as recorded
         * @param permission   who may put a disc in or take one out, or null for anybody
         * @param playingModel what the piece looks like while a disc is in it, or
         *                     null to look the same
         */
        public static Jukebox of(float volume, float pitch, String permission, ContentId playingModel) {
            return new Jukebox(volume, pitch,
                    permission == null || permission.isBlank() ? null : permission.trim(), playingModel);
        }

        /** How loud, relative to a vanilla jukebox. */
        public float volume() {
            return volume;
        }

        /** How fast, 1 being as recorded. */
        public float pitch() {
            return pitch;
        }

        /** The permission a player needs to use it, or empty for anybody. */
        public java.util.Optional<String> permission() {
            return java.util.Optional.ofNullable(permission);
        }

        /**
         * The item (or model) whose model the piece wears while a disc is in
         * it — the gramophone with its horn turning — or empty to stay as it
         * is.
         */
        public java.util.Optional<ContentId> playingModel() {
            return java.util.Optional.ofNullable(playingModel);
        }
    }

    /**
     * A piece that cooks: an oven, a stove, a forge that does not look like a
     * furnace.
     *
     * <p>Right-click opens the game's own furnace screen, with its fuel, input
     * and result slots and its flame and arrow, and the piece smelts with the
     * server's own recipes and the game's fuel times. A display entity cannot
     * be a furnace block, so the slots and the progress are kept on the piece,
     * exactly as the barrier stands in for collision and the light block for
     * light.
     */
    public static final class Furnace {

        /** Which of the game's three cooking blocks it works like. */
        public enum Kind {
            /** Everything a furnace smelts, at a furnace's speed. */
            FURNACE("Furnace"),
            /** Food only, twice as fast, burning fuel twice as fast. */
            SMOKER("Smoker"),
            /** Ores, armour and tools only, twice as fast, burning fuel twice as fast. */
            BLAST_FURNACE("Blast Furnace");

            private final String title;

            Kind(String title) {
                this.title = title;
            }

            /** The name the format writes, {@code blast_furnace} for {@link #BLAST_FURNACE}. */
            public String key() {
                return name().toLowerCase(java.util.Locale.ROOT);
            }

            /** What the screen is called when nothing else names it. */
            public String title() {
                return title;
            }
        }

        private final Kind kind;
        private final String title;
        private final ContentId litModel;
        private float speed = 1f;
        private java.util.Set<String> recipes = java.util.Set.of();
        private Effects effects = Effects.DEFAULT;
        private ContentId screen;

        private Furnace(Kind kind, String title, ContentId litModel) {
            this.kind = kind;
            this.title = title;
            this.litModel = litModel;
        }

        /**
         * @param kind     null for a furnace
         * @param title    what the screen is called, or null for the item's name
         * @param litModel what the piece looks like while it burns, or null to
         *                 look the same
         */
        public static Furnace of(Kind kind, String title, ContentId litModel) {
            return new Furnace(kind == null ? Kind.FURNACE : kind,
                    title == null || title.isBlank() ? null : title, litModel);
        }

        private Furnace copy() {
            Furnace made = new Furnace(kind, title, litModel);
            made.speed = speed;
            made.recipes = recipes;
            made.effects = effects;
            made.screen = screen;
            return made;
        }

        /**
         * The same furnace, tuned.
         *
         * @param speed   how much faster than the recipes say, 1 being as written
         * @param recipes the only recipes it cooks, by id; empty for all of its kind's
         */
        public Furnace withTuning(float speed, java.util.Collection<String> recipes) {
            Furnace changed = copy();
            changed.speed = speed > 0f ? speed : 1f;
            changed.recipes = recipes == null ? java.util.Set.of() : java.util.Set.copyOf(recipes);
            return changed;
        }

        /** The same furnace, with other effects while it burns. */
        public Furnace withEffects(Effects effects) {
            Furnace changed = copy();
            changed.effects = effects == null ? Effects.DEFAULT : effects;
            return changed;
        }

        /** The same furnace, with a screen's art over its window — or not, for null. */
        public Furnace withScreen(ContentId screen) {
            Furnace changed = copy();
            changed.screen = screen;
            return changed;
        }

        /** Which recipes it cooks, and how fast. */
        public Kind kind() {
            return kind;
        }

        /** What the screen is called, {@code &} colour codes and all, or empty for the item's name. */
        public java.util.Optional<String> title() {
            return java.util.Optional.ofNullable(title);
        }

        /**
         * The item (or model) whose model the piece wears while it burns, the
         * oven with its door glowing, or empty to stay as it is.
         */
        public java.util.Optional<ContentId> litModel() {
            return java.util.Optional.ofNullable(litModel);
        }

        /** How much faster than its recipes it cooks. 1 is as written. */
        public float speed() {
            return speed;
        }

        /** The only recipes it cooks, by id. Empty for every recipe of its kind. */
        public java.util.Set<String> recipes() {
            return recipes;
        }

        /** What it does while it burns. */
        public Effects effects() {
            return effects;
        }

        /** The screen whose art it opens with, or empty for the game's own. */
        public java.util.Optional<ContentId> screen() {
            return java.util.Optional.ofNullable(screen);
        }

        /** Where particles come from while one burns, and what they are. */
        public record Particles(String type, int count, int every, double spread, boolean positioned, double right,
                                double up, double forward) {
        }

        /**
         * What a furnace does while it burns. Everything is the author's to
         * change or turn off.
         *
         * @param particles null for none
         * @param soundKey  a sound key, null for the kind's own, "" for silence
         * @param glow      whether the model is drawn fully lit while it burns
         * @param light     real light while it burns, 0 for none
         * @param animation an animated piece's animation while it burns, or null
         */
        public record Effects(Particles particles, String soundKey, boolean glow, int light, String animation) {

            /** Smoke rising from the top and the kind's own crackle. */
            public static final Effects DEFAULT = new Effects(
                    new Particles("smoke", 1, 10, 0.08, false, 0, 0, 0), null, false, 0, null);

            /** Nothing at all. */
            public static final Effects NONE = new Effects(null, "", false, 0, null);

            public boolean soundOn() {
                return soundKey == null || !soundKey.isEmpty();
            }

            public java.util.Optional<String> sound() {
                return soundKey == null || soundKey.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(soundKey);
            }

            public Effects withoutParticles() {
                return new Effects(null, soundKey, glow, light, animation);
            }
        }
    }

    /**
     * One of the game's work blocks a piece can stand in for. Right-click
     * opens that block's own screen, and the game does the rest.
     */
    public enum Station {
        CRAFTING_TABLE("Crafting"),
        ENCHANTING_TABLE("Enchant"),
        ANVIL("Repair & Name"),
        STONECUTTER("Stonecutter"),
        SMITHING_TABLE("Upgrade Gear"),
        GRINDSTONE("Repair & Disenchant"),
        LOOM("Loom"),
        CARTOGRAPHY_TABLE("Cartography Table"),
        BREWING_STAND("Brewing Stand");

        private final String title;

        Station(String title) {
            this.title = title;
        }

        /** The name the format writes, {@code crafting_table} for {@link #CRAFTING_TABLE}. */
        public String key() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }

        /** The game's own English name for the screen. */
        public String title() {
            return title;
        }
    }

    /**
     * One look a click cycles a piece into: a lamp switched on, a door swung
     * open, a television showing something.
     *
     * <p>Everything in one is a CHANGE from the piece as defined, and anything
     * left out is the piece as defined — so a state that only says
     * {@code light: 14} keeps the model, the collision and the angle it had.
     * The piece as defined is state 0 and is not one of these.
     */
    public static final class State {

        private final ContentId model;
        private final Integer light;
        private final Boolean solid;
        private final float turn;
        private final float offsetX;
        private final float offsetY;
        private final float offsetZ;
        private final String sound;

        private State(ContentId model, Integer light, Boolean solid, float turn,
                      float offsetX, float offsetY, float offsetZ, String sound) {
            this.model = model;
            this.light = light;
            this.solid = solid;
            this.turn = turn;
            this.offsetX = offsetX;
            this.offsetY = offsetY;
            this.offsetZ = offsetZ;
            this.sound = sound;
        }

        /**
         * @param model  the item (or model) whose model to wear, or null to keep it
         * @param light  0&ndash;15 in this state, or null for the piece's own
         * @param solid  whether a barrier stands in it in this state, or null
         *               for the piece's own
         * @param turn   degrees added to the piece's facing
         * @param offsetX blocks to the piece's right, as a seat's {@code x}
         * @param offsetY blocks up
         * @param offsetZ blocks forward, as a seat's {@code z}
         * @param sound  played on entering this state, or null for silence
         */
        public static State of(ContentId model, Integer light, Boolean solid, float turn,
                               float offsetX, float offsetY, float offsetZ, String sound) {
            return new State(model,
                    light == null ? null : Math.max(0, Math.min(15, light)),
                    solid, turn, offsetX, offsetY, offsetZ,
                    sound == null || sound.isBlank() ? null : sound.trim());
        }

        /** What it looks like in this state, or empty to look as defined. */
        public java.util.Optional<ContentId> model() {
            return java.util.Optional.ofNullable(model);
        }

        /** The light it gives off in this state, or empty for the piece's own. */
        public java.util.Optional<Integer> light() {
            return java.util.Optional.ofNullable(light);
        }

        /** Whether it is solid in this state, or empty for the piece's own. */
        public java.util.Optional<Boolean> solid() {
            return java.util.Optional.ofNullable(solid);
        }

        /** Degrees added to the piece's yaw: a hinged door's swing. */
        public float turn() {
            return turn;
        }

        /** Blocks to the piece's right. A sliding door's slide. */
        public float offsetX() {
            return offsetX;
        }

        /** Blocks up. */
        public float offsetY() {
            return offsetY;
        }

        /** Blocks forward. */
        public float offsetZ() {
            return offsetZ;
        }

        /** The sound it makes arriving in this state. */
        public java.util.Optional<String> sound() {
            return java.util.Optional.ofNullable(sound);
        }

        /** Whether the piece is drawn turned or moved in this state. */
        public boolean moves() {
            return turn != 0f || offsetX != 0f || offsetY != 0f || offsetZ != 0f;
        }
    }

    /**
     * A piece that becomes another piece over time: a sapling into a tree, a
     * crop through its stages. What Nexo and Oraxen call evolution.
     */
    public static final class Grow {

        private final ContentId into;
        private final long afterTicks;
        private final double chance;
        private final int minimumLight;

        private Grow(ContentId into, long afterTicks, double chance, int minimumLight) {
            this.into = into;
            this.afterTicks = afterTicks;
            this.chance = chance;
            this.minimumLight = minimumLight;
        }

        /**
         * @param into         the item whose placed piece replaces this one
         * @param afterTicks   how long it must have stood first
         * @param chance       0&ndash;1, the chance per check once that long has passed
         * @param minimumLight the light it needs at its block, or 0 for none
         */
        public static Grow of(ContentId into, long afterTicks, double chance, int minimumLight) {
            return new Grow(java.util.Objects.requireNonNull(into, "into"),
                    Math.max(0L, afterTicks),
                    Double.isFinite(chance) ? Math.max(0d, Math.min(1d, chance)) : 1d,
                    Math.max(0, Math.min(15, minimumLight)));
        }

        /** What it grows into. */
        public ContentId into() {
            return into;
        }

        /** The least time it stands before it may grow, in ticks. */
        public long afterTicks() {
            return afterTicks;
        }

        /** The chance it grows on any one check once it may. */
        public double chance() {
            return chance;
        }

        /** The light it needs at its own block to grow, 0 for any. */
        public int minimumLight() {
            return minimumLight;
        }

        /**
         * Whether a check grows it.
         *
         * <p>The whole rule, here rather than in the task that asks, so it is
         * one tested method rather than three conditions in a loop.
         *
         * @param ticksStanding how long since it was placed
         * @param light         the light level at its block now
         * @param roll          a uniform random number in [0, 1)
         */
        public boolean ready(long ticksStanding, int light, double roll) {
            return ticksStanding >= afterTicks && light >= minimumLight && roll < chance;
        }
    }

    /**
     * How much a piece differs from the last one put down: a turn and a size
     * picked at random each time a player places it, so a field of rocks or a
     * shelf of pots does not read as one model stamped out.
     *
     * <p>Rolled ONCE, at placement, and stored on the placement under the keys
     * its facing and size already live in, so everything that reads those
     * (seats, states, growing, vehicle collision, the Bedrock copy) sees the
     * piece as it was put down and a restart does not reshuffle it. Only a
     * player's placement rolls; a plugin's {@code Models.place} is exact.
     */
    public static final class Variation {

        /** Nothing random: every piece goes down as defined. */
        public static final Variation NONE = new Variation(0f, 0f, 1f, 1f);

        /** The widest a turn can be, either side: any direction at all. */
        public static final float MAX_ROTATION = 180f;

        /** The smallest and largest a random size may be, as a multiplier. */
        public static final float MIN_SCALE = 0.1f;
        public static final float MAX_SCALE = 10f;

        private final float rotation;
        private final float rotationStep;
        private final float scaleMin;
        private final float scaleMax;

        private Variation(float rotation, float rotationStep, float scaleMin, float scaleMax) {
            this.rotation = rotation;
            this.rotationStep = rotationStep;
            this.scaleMin = scaleMin;
            this.scaleMax = scaleMax;
        }

        /**
         * @param rotation     degrees either side of the way the piece would
         *                     have faced, 0&ndash;180; 180 is any direction
         * @param rotationStep the turn is a whole number of these, in degrees,
         *                     or 0 for any angle; 90 keeps a piece on the grid
         * @param scaleMin     the smallest size, as a multiplier of its own
         * @param scaleMax     the largest; the two are swapped if given backwards
         */
        public static Variation of(float rotation, float rotationStep, float scaleMin, float scaleMax) {
            float turn = finite(rotation, 0f);
            float step = finite(rotationStep, 0f);
            float low = clampScale(finite(scaleMin, 1f));
            float high = clampScale(finite(scaleMax, 1f));
            if (low > high) {
                float swap = low;
                low = high;
                high = swap;
            }
            turn = Math.max(0f, Math.min(MAX_ROTATION, turn));
            step = Math.max(0f, Math.min(360f, step));
            if (turn == 0f && low == 1f && high == 1f) {
                return NONE;
            }
            return new Variation(turn, step, low, high);
        }

        private static float finite(float value, float fallback) {
            return Float.isFinite(value) ? value : fallback;
        }

        private static float clampScale(float value) {
            return Math.max(MIN_SCALE, Math.min(MAX_SCALE, value));
        }

        /** Degrees either side of the piece's facing a placement may turn. */
        public float rotation() {
            return rotation;
        }

        /** What a turn is a whole number of, in degrees; 0 for any angle. */
        public float rotationStep() {
            return rotationStep;
        }

        /** The smallest random size, as a multiplier. */
        public float scaleMin() {
            return scaleMin;
        }

        /** The largest random size, as a multiplier. */
        public float scaleMax() {
            return scaleMax;
        }

        /** Whether this varies anything at all. */
        public boolean isNone() {
            return rotation == 0f && scaleMin == 1f && scaleMax == 1f;
        }

        /**
         * The way a piece faces, {@code yaw} being the way it would have
         * without this.
         *
         * <p>A stepped turn picks one of its steps evenly. A full circle
         * (180 either side) counts its steps round the circle rather than
         * from -180 to 180, or the half-turn would be picked twice as often
         * as every other.
         *
         * @param roll a uniform random number in [0, 1)
         */
        public float yaw(float yaw, double roll) {
            if (rotation == 0f) {
                return yaw;
            }
            double r = Math.max(0d, Math.min(Math.nextDown(1d), roll));
            if (rotationStep <= 0f) {
                return (float) (yaw + (r * 2d - 1d) * rotation);
            }
            if (rotation >= MAX_ROTATION) {
                int around = Math.max(1, Math.round(360f / rotationStep));
                return yaw + (int) Math.floor(r * around) * (360f / around);
            }
            int each = (int) Math.floor(rotation / rotationStep + 1e-4);
            int picked = (int) Math.floor(r * (each * 2 + 1)) - each;
            return yaw + picked * rotationStep;
        }

        /**
         * The size multiplier a placement gets.
         *
         * @param roll a uniform random number in [0, 1)
         */
        public float scale(double roll) {
            if (scaleMin == scaleMax) {
                return scaleMin;
            }
            double r = Math.max(0d, Math.min(1d, roll));
            return (float) (scaleMin + r * (scaleMax - scaleMin));
        }
    }

    private final ContentId id;
    private final ContentId item;
    private final Facing facing;
    private final float scale;
    private final float width;
    private final float height;
    private final boolean solid;
    private final float seat;
    private float seatSide;
    private float seatForward;
    private boolean vehicleCollision = true;
    private boolean solidShape;
    private Variation variation = Variation.NONE;
    private ModelShape shape = ModelShape.NONE;
    private StorageSpec storage;
    private Jukebox jukebox;
    private Furnace furnace;
    private Station station;
    private ContentId stationScreen;
    private java.util.List<State> states = java.util.List.of();
    private long stateResetTicks;
    private String baseSound;
    private Grow grow;
    private java.util.Map<String, ContentId> connects = java.util.Map.of();
    private final int light;
    private final Surface surface;
    private final ContentId drop;

    private ModelInfo(ContentId id, ContentId item, Facing facing,
                          float scale, float width, float height, boolean solid, float seat,
                       int light, Surface surface, ContentId drop) {
        this.id = id;
        this.item = item;
        this.facing = facing;
        this.scale = scale;
        this.width = width;
        this.height = height;
        this.solid = solid;
        this.seat = seat;
        this.light = light;
        this.surface = surface;
        this.drop = drop;
    }

    /**
     * The light level it gives off, 0\u201315.
     *
     * <p>A display entity emits nothing, so this is a real vanilla light block
     * placed at the anchor and removed when the piece is broken \u2014 the same
     * trick as the barrier behind a solid piece, and the same cleanup problem
     * if it is ever skipped.
     */
    public int light() {
        return light;
    }

    /** Where it may be placed. */
    public Surface surface() {
        return surface;
    }

    /** What breaking it gives back, or empty for the item it was placed from. */
    public java.util.Optional<ContentId> drop() {
        return java.util.Optional.ofNullable(drop);
    }

    /** Engine internal; built by the model loader. */
    public static ModelInfo of(ContentId id, ContentId item, Facing facing,
                                   float scale, float width, float height, boolean solid, float seat) {
        return of(id, item, facing, scale, width, height, solid, seat, 0, Surface.FLOOR, null);
    }

    /**
     * @param light   0\u201315, the light level it gives off. 0 is none.
     * @param surface where it may be put: the floor, a wall, a ceiling, or any
     * @param drop    what breaking it gives back, or null for the item it was
     *                placed from
     */
    public static ModelInfo of(ContentId id, ContentId item, Facing facing,
                                   float scale, float width, float height, boolean solid, float seat,
                                   int light, Surface surface, ContentId drop) {
        return new ModelInfo(
                Objects.requireNonNull(id, "id"),
                Objects.requireNonNull(item, "item"),
                facing == null ? Facing.CARDINAL : facing,
                scale, width, height, solid, seat,
                Math.max(0, Math.min(15, light)),
                surface == null ? Surface.FLOOR : surface,
                drop);
    }

    /** Its id. */
    public ContentId id() {
        return id;
    }

    /**
     * The custom item that places it, and that it drops when broken.
     *
     * <p>Placed model does not define its own look. It names an item, and the item
     * carries the model — so the thing in your hand and the thing on the floor
     * cannot disagree, and a pack that wants both only writes the model once.
     */
    public ContentId item() {
        return item;
    }

    /** How it turns to face a player putting it down. */
    public Facing facing() {
        return facing;
    }

    /** Size multiplier applied to the display. */
    public float scale() {
        return scale;
    }

    /** Hitbox width in blocks. */
    public float width() {
        return width;
    }

    /** Hitbox height in blocks. */
    public float height() {
        return height;
    }

    /**
     * How high off the block floor somebody sits on it, or 0 for a model
     * nobody sits on.
     *
     * <p>A chair, a bench, a car seat. Sitting is a right-click rather than a
     * separate kind of content: the model is already a model, and needing a
     * second id to make one of them sittable is the sort of tax that makes a
     * format feel like paperwork.
     */
    public float seat() {
        return seat;
    }

    /**
     * How far the seat is to the RIGHT of the model's centre, in blocks.
     *
     * <p>Right as the piece faces, not as the world does: a bench turned east
     * seats people along itself rather than along the x axis. Negative is
     * left.
     */
    public float seatSide() {
        return seatSide;
    }

    /** How far the seat is IN FRONT of the model's centre. Negative is behind. */
    public float seatForward() {
        return seatForward;
    }

    /**
     * The same model, with the seat moved off centre.
     *
     * <p>A copy for the same reason the rest are, and mutable-in-place would
     * be worse: this is read on a click, from a map shared by every placement
     * of this model.
     */
    public ModelInfo withSeatOffset(float side, float forward) {
        ModelInfo moved = copy();
        moved.seatSide = side;
        moved.seatForward = forward;
        return moved;
    }

    /**
     * The same model, with vehicles stopped by it or driven through it.
     *
     * <p>A copy, for the reason {@link #withSeatOffset} gives.
     */
    public ModelInfo withVehicleCollision(boolean collides) {
        ModelInfo changed = copy();
        changed.vehicleCollision = collides;
        return changed;
    }

    /**
     * The same model, put down a little differently each time, or exactly as
     * defined for {@link Variation#NONE} or null.
     *
     * <p>A copy, for the reason {@link #withSeatOffset} gives.
     */
    public ModelInfo withVariation(Variation variation) {
        ModelInfo changed = copy();
        changed.variation = variation == null ? Variation.NONE : variation;
        return changed;
    }

    /** The same model, knowing what it is shaped like. */
    public ModelInfo withShape(ModelShape shape) {
        ModelInfo changed = copy();
        changed.shape = shape == null ? ModelShape.NONE : shape;
        return changed;
    }

    /**
     * The same model, holding items — or not, for null.
     *
     * <p>A copy, for the reason {@link #withSeatOffset} gives.
     */
    public ModelInfo withStorage(StorageSpec storage) {
        ModelInfo changed = copy();
        changed.storage = storage;
        return changed;
    }

    /** The same model, playing music discs — or not, for null. */
    public ModelInfo withJukebox(Jukebox jukebox) {
        ModelInfo changed = copy();
        changed.jukebox = jukebox;
        return changed;
    }

    /** The same model, opening one of the game's work screens — or not, for null. */
    public ModelInfo withStation(Station station) {
        return withStation(station, null);
    }

    /** As above, with a screen's art over a brewing stand's window. */
    public ModelInfo withStation(Station station, ContentId screen) {
        ModelInfo changed = copy();
        changed.station = station;
        changed.stationScreen = screen;
        return changed;
    }

    /** The same model, cooking like a furnace — or not, for null. */
    public ModelInfo withFurnace(Furnace furnace) {
        ModelInfo changed = copy();
        changed.furnace = furnace;
        return changed;
    }

    /**
     * The same model, with looks a click cycles through.
     *
     * @param states     the states after the piece as defined; empty for none
     * @param resetTicks how long after the last click it goes back to the piece
     *                   as defined, in ticks; 0 for never
     * @param baseSound  played on going back to the piece as defined, or null
     */
    public ModelInfo withStates(java.util.List<State> states, long resetTicks, String baseSound) {
        ModelInfo changed = copy();
        changed.states = states == null ? java.util.List.of() : java.util.List.copyOf(states);
        changed.stateResetTicks = Math.max(0L, resetTicks);
        changed.baseSound = baseSound == null || baseSound.isBlank() ? null : baseSound.trim();
        return changed;
    }

    /** The same model, growing into another — or not, for null. */
    public ModelInfo withGrow(Grow grow) {
        ModelInfo changed = copy();
        changed.grow = grow;
        return changed;
    }

    /**
     * Everything {@link #of} cannot carry, moved across.
     *
     * <p>The `with` methods each rebuild through {@code of}, which resets
     * whatever the others set — so every one of them has to bring the rest
     * along, and doing that by hand in each is how one of them ends up
     * quietly dropping a seat offset. This is the one place that list lives,
     * and a new field that is not added here is a field the next {@code with}
     * call throws away.
     */
    private ModelInfo copy() {
        ModelInfo made = of(id, item, facing, scale, width, height, solid, seat,
                light, surface, drop);
        made.solidShape = solidShape;
        made.seatSide = seatSide;
        made.seatForward = seatForward;
        made.vehicleCollision = vehicleCollision;
        made.variation = variation;
        made.shape = shape;
        made.storage = storage;
        made.jukebox = jukebox;
        made.furnace = furnace;
        made.station = station;
        made.stationScreen = stationScreen;
        made.states = states;
        made.stateResetTicks = stateResetTicks;
        made.baseSound = baseSound;
        made.grow = grow;
        made.connects = connects;
        return made;
    }

    /** Whether anybody can sit on it at all. */
    public boolean sittable() {
        return seat > 0f;
    }

    /**
     * Whether a player can walk through it.
     *
     * <p>A display entity has no collision at all, so a solid model needs a
     * real block behind it. That is a barrier at the anchor: invisible, solid,
     * and removed when the model is broken.
     */
    public boolean solid() {
        return solid;
    }

    /**
     * Whether a solid piece is solid through its whole shape ({@code solid: shape})
     * rather than only in its anchor block.
     *
     * <p>Then every block the model's own cubes fill gets a barrier, measured
     * off the model as it is turned, sized and moved, so a bench is solid along
     * its length and a statue up its height, while a rug or a thin rail stays
     * something you walk over. Always false when {@link #solid()} is.
     */
    public boolean solidShape() {
        return solid && solidShape;
    }

    /**
     * The same model, solid through its whole shape or only in its anchor.
     * Means nothing unless it is also {@link #solid()}.
     *
     * <p>A copy, for the reason {@link #withSeatOffset} gives.
     */
    public ModelInfo withSolidShape(boolean whole) {
        ModelInfo changed = copy();
        changed.solidShape = whole;
        return changed;
    }

    /**
     * Whether a vehicle is stopped by this piece.
     *
     * <p><strong>Not the same question as {@link #solid()}, and deliberately
     * not the same answer.</strong> Solid is about a WALKING player, and it is
     * bought with a barrier block at the anchor — one cube, wherever the model
     * happens to be anchored, which a pack opts into because it changes the
     * world. This is about a DRIVING one, it covers the piece's whole hitbox
     * rather than one block of it, and it costs nothing: the vehicle asks the
     * placed pieces around it where they are, and no block is placed.
     *
     * <p><strong>True unless a pack says otherwise</strong>, which is the
     * opposite default from {@code solid}. A bollard that a car drives through
     * is a bug in every pack that has one, and the exception — a rug, a
     * manhole cover, a painted road marking — is the thing worth writing down.
     * Anything low enough to be a kerb is driven OVER rather than refused, so
     * the default costs a flat piece nothing either way.
     */
    public boolean vehicleCollision() {
        return vehicleCollision;
    }

    /** How a player's placement turns and sizes it at random; {@link Variation#NONE} for not at all. */
    public Variation variation() {
        return variation;
    }

    /**
     * The boxes the model is actually made of, or
     * {@link ModelShape#NONE} if it could not be measured.
     *
     * <p>What {@link #width()} and {@link #height()} throw away. Those answer
     * "how big is it", which is the right question for a hitbox you punch — one
     * square column is easy to click and being generous around a statue is a
     * feature. It is the wrong question for driving into something: a chair is
     * not a crate, and a vehicle stopped by the empty air beside a chair leg
     * reads as a bug in a way a generous click target never does.
     */
    public ModelShape shape() {
        return shape;
    }

    /**
     * The container it is, or empty for a piece that holds nothing.
     *
     * <p>Opened by right-clicking it. A piece that is also a seat opens on a
     * plain click and is sat on with a sneaking one, because a chair you cannot
     * open and a cabinet you keep sitting in are both broken.
     */
    public java.util.Optional<StorageSpec> storage() {
        return java.util.Optional.ofNullable(storage);
    }

    /** The jukebox it is, or empty for a piece that plays nothing. */
    public java.util.Optional<Jukebox> jukebox() {
        return java.util.Optional.ofNullable(jukebox);
    }

    /** The work block it stands in for, or empty for a piece that is none. */
    public java.util.Optional<Station> station() {
        return java.util.Optional.ofNullable(station);
    }

    /** The screen whose art a brewing stand opens with, or empty for the game's own. */
    public java.util.Optional<ContentId> stationScreen() {
        return java.util.Optional.ofNullable(stationScreen);
    }

    /** The furnace it is, or empty for a piece that cooks nothing. */
    public java.util.Optional<Furnace> furnace() {
        return java.util.Optional.ofNullable(furnace);
    }

    /**
     * The looks a click cycles it through, after the piece as defined.
     *
     * <p>Index 0 is the piece as defined and is not in this list; state
     * {@code n} is {@code states().get(n - 1)}. Empty for a piece a click does
     * not change.
     */
    public java.util.List<State> states() {
        return states;
    }

    /** State {@code index}, or empty for 0 (the piece as defined) and anything out of range. */
    public java.util.Optional<State> state(int index) {
        return index < 1 || index > states.size()
                ? java.util.Optional.empty()
                : java.util.Optional.of(states.get(index - 1));
    }

    /**
     * The state a click moves a piece in {@code current} to: the next one,
     * and round to the piece as defined after the last.
     *
     * <p>An index this piece no longer has — its pack lost a state since — goes
     * back to the start, rather than off the end of a list.
     */
    public int nextState(int current) {
        if (states.isEmpty() || current < 0 || current >= states.size()) {
            return 0;
        }
        return current + 1;
    }

    /** The light it gives off in state {@code index}, 0&ndash;15. */
    public int lightIn(int index) {
        return state(index).flatMap(State::light).orElse(light);
    }

    /**
     * Whether it is solid in state {@code index}.
     *
     * <p>A solid state gives no light whatever {@link #lightIn} says: the
     * barrier and the light would have to be the same block.
     */
    public boolean solidIn(int index) {
        return state(index).flatMap(State::solid).orElse(solid);
    }

    /**
     * How long after the last click a piece goes back to the piece as
     * defined, in ticks, or 0 for never. A door that shuts itself.
     */
    public long stateResetTicks() {
        return stateResetTicks;
    }

    /** The sound it makes going back to the piece as defined, or empty. */
    public java.util.Optional<String> baseSound() {
        return java.util.Optional.ofNullable(baseSound);
    }

    /** What it grows into and when, or empty for a piece that stays as it is. */
    public java.util.Optional<Grow> grow() {
        return java.util.Optional.ofNullable(grow);
    }

    /**
     * The shapes a piece takes beside others of its own kind, as a sofa does:
     * {@code straight} with one either side, {@code left} and {@code right} at
     * the ends, {@code inner} and {@code outer} at a corner - each the item
     * (or model) it wears then. Empty for a piece that stands alone.
     */
    public java.util.Map<String, ContentId> connects() {
        return connects;
    }

    /** The same model, joining its neighbours. */
    public ModelInfo withConnects(java.util.Map<String, ContentId> connects) {
        ModelInfo changed = copy();
        changed.connects = connects == null ? java.util.Map.of() : java.util.Map.copyOf(connects);
        return changed;
    }

    @Override
    public String toString() {
        return id + " (" + item + ", " + facing + ")";
    }
}
