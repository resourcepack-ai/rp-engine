package ai.resourcepack.engine.api;

/**
 * What a piece of content is.
 *
 * <p>One flat enum rather than a class hierarchy, because the registry's job
 * is to answer "what exists" for every kind uniformly and the kinds do not
 * share behaviour, only an id. Behaviour lives on the per-kind service
 * ({@code Items}, {@code Blocks}, {@code Models}, ...) that reads this
 * registry.
 *
 * <p><strong>This enum only grows.</strong> A constant is never removed or
 * renamed once released: the ordinal is not persisted anywhere, but the name
 * appears in every authored YAML file on every server that runs this, and a
 * rename turns those into load errors on somebody else's machine.
 */
public enum ContentKind {

    /** A custom item: a base material plus an {@code item_model}. */
    ITEM,

    /** A custom block. */
    BLOCK,

    /** A display-entity prop with a hitbox. */
    FURNITURE,

    /** A model, animated or still, that can be placed or bound to an entity. */
    MODEL,

    /** A player emote. */
    EMOTE,

    /** A sound shipped by the pack. */
    SOUND,

    /** A font, and the glyphs it carries. */
    FONT,

    /** A full-screen GUI background. */
    SCREEN,

    /** A HUD overlay, including meters with fill steps. */
    HUD,

    /**
     * A dialog — the data-driven screen added in Minecraft 1.21.6.
     *
     * <p>Unlike every other kind here, what a pack ships is not something the
     * engine composes: it is the game's own JSON, transported. See
     * {@link DialogInfo}.
     */
    DIALOG,

    /** A crafting, cooking or stonecutting recipe. */
    RECIPE,

    /** A real mob wearing a model. */
    ENTITY,

    /** A pool of liquid somebody can swim in. */
    LIQUID,

    /** A model people ride, with an ordered list of seats. */
    VEHICLE,

    /**
     * A 3D armour set: a Blockbench model whose groups are the body's bones,
     * worn as four pieces. See {@link Armor}.
     */
    ARMOR3D,

    /**
     * A 3D shader object (a picture a core shader draws in the world), or
     * sequences for one. See {@link ShaderObjects}.
     */
    OBJECT,

    /**
     * A text effect: a colour that makes any text drawn in it move, burn or
     * shine, by a function in the pack's text shader. See {@link TextEffects}.
     */
    TEXT_EFFECT,

    /**
     * A VFX: a spell or ability effect drawn in the world out of glowing
     * sprites, played from a recipe (a preset, or Studio's JSON). See
     * {@link Vfx}.
     */
    VFX,

    /**
     * Music: a playlist of the pack's sounds, played to each player while they
     * are somewhere it belongs, or when a command or plugin starts it. See
     * {@link Music}.
     */
    MUSIC,

    /**
     * A mob skill: a named list of skill lines (MythicMobs' metaskill), cast
     * from a mob's {@code skills:} with {@code skill{s=Name}}. See
     * {@link MobSkills}.
     */
    SKILL,

    /**
     * A drop table (MythicMobs' DropTable): weighted or chanced loot lines a
     * mob's {@code drops:} names with {@code droptable <name>}. Engine data,
     * read in {@code drop-tables/}.
     */
    DROP_TABLE,

    /**
     * A fixed-point mob spawner: which mob, where, how many and how often.
     * Read in {@code spawners/}; {@code /rp spawner create} keeps its own in
     * the plugin's data folder.
     */
    SPAWNER,

    /**
     * A scoreboard: the sidebar on the right of the screen, with lines of the
     * server's own and, if it asks for one, a panel drawn behind them. Read in
     * {@code scoreboards/}. See {@link Scoreboards}.
     */
    SCOREBOARD,

    /**
     * A boss bar: a line of text at the top of the screen with a bar under
     * it, filled in for each player. Read in {@code bossbars/}. See
     * {@link BossBars}.
     */
    BOSS_BAR,

    /**
     * A cosmetic: a hat, a backpack, wings, worn in a slot of its own rather
     * than an armour slot. A 3D armour model, read in {@code cosmetics/}. See
     * {@link Cosmetics}.
     */
    COSMETIC
}
