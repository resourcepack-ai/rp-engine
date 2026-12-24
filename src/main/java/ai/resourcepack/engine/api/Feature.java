package ai.resourcepack.engine.api;

/**
 * One thing the engine can do only on a new enough server.
 *
 * <p><b>This enum is the whole version policy.</b> Nothing else in the engine
 * is allowed to compare the server's version against a literal — it asks
 * {@link #on(McVersion)} instead, or asks the {@code Compatibility} the
 * plugin builds at startup. The reason is that a version check written inline
 * is invisible: it does not appear in the startup report, it cannot be
 * explained to the server owner whose feature silently did nothing, and the
 * next person adding a version-gated feature has no list to add to.
 *
 * <p>So the contract for adding a feature that needs a newer game is: add a
 * constant here, and the startup report, the {@code /rp info} output and the
 * docs table all pick it up. Adding one is meant to be the easy part —
 * deciding what happens <em>without</em> it is the work, and that is what
 * {@link #without()} is forced to answer in words a server owner can act on.
 *
 * <p>Every floor here is a <em>degradation</em>: the engine runs, and this
 * one capability is reduced or absent. A version below
 * {@link McVersion#OLDEST_SUPPORTED} is the other thing entirely and is
 * refused at startup rather than modelled here.
 */
public enum Feature {

    /**
     * Several resource packs at once, added and removed per player by id.
     *
     * <p>The engine's bundle model rests on this: a player can hold a base
     * bundle and be handed an event bundle on top, and swapping back to a
     * bundle the client already cached costs nothing. Before 1.20.3 there is
     * one pack slot and sending a second replaces the first.
     */
    PACK_STACKING(
            McVersion.of(1, 20, 3),
            "Multiple resource packs per player",
            "Players hold one pack at a time, so a player due more than one bundle gets "
                    + "only the last of them and the rest do not arrive. Swapping bundles "
                    + "still works and costs a full download each time rather than being "
                    + "instant. A server that uses a single bundle is unaffected."),

    /**
     * Item models chosen by name, via the {@code item_model} component and the
     * {@code items/} definitions format.
     *
     * <p>The reason the id scheme has nothing to allocate: an item's id is
     * written verbatim as its model reference. Without it, models are chosen
     * by a number, and numbers have to be handed out and remembered.
     */
    ITEM_DEFINITIONS(
            McVersion.of(1, 21, 4),
            "Item models addressed by name",
            "Custom items are addressed by an allocated number instead. The engine "
                    + "keeps that allocation itself, but two packs built by different "
                    + "people can no longer be installed side by side without it."),

    /**
     * Data components on an item stack: stack size, food values, a durability
     * that is not the base material's, and a glint with no enchantment.
     *
     * <p>These are per-item settings an author writes in YAML, so the absence
     * shows up as options that parse and then do nothing, which is why they
     * are reported rather than dropped in silence.
     */
    ITEM_COMPONENTS(
            McVersion.of(1, 20, 5),
            "Per-item stack size, food and durability",
            "An item's stack size, food values and durability are whatever its base "
                    + "material's are. Those options are reported as unsupported at load "
                    + "rather than applied."),

    /**
     * Any item wearable in any armour slot, whatever its base material is.
     *
     * <p>This is what lets a wizard hat be a real helmet without also being a
     * leather cap.
     */
    EQUIPPABLE_ITEMS(
            McVersion.of(1, 21, 2),
            "Any item wearable as armour",
            "Only real armour materials can be worn, so an item's armour slot is "
                    + "honoured only when its base material already fits that slot."),

    /**
     * A tooltip box of an item's own: {@code tooltip-style:} in its definition,
     * the {@code tooltip_style} component, which draws the item's name and lore
     * inside a frame and background the pack ships.
     */
    TOOLTIP_STYLES(
            McVersion.of(1, 21, 2),
            "Tooltip styles on items",
            "An item's tooltip-style: is ignored and its tooltip is drawn in the game's own box."),

    /**
     * Per-item armour artwork, through the pack's {@code equipment/} assets.
     *
     * <p>Distinct from {@link #EQUIPPABLE_ITEMS} and one release later: 1.21.2
     * decides <em>whether</em> a thing can be worn, 1.21.4 decides what it
     * looks like on a body. A server between the two can wear a custom helmet
     * that draws as the vanilla one.
     */
    ARMOUR_ART(
            McVersion.of(1, 21, 4),
            "Per-item armour artwork",
            "Worn armour draws with vanilla artwork. Old Minecraft supports roughly "
                    + "one custom armour look for a whole server, which is not something "
                    + "the engine can allocate per item."),

    /**
     * A list of strings carried on an item stack in {@code custom_model_data}.
     *
     * <p>The engine uses this as a data channel rather than for rendering: a
     * placed rig's part id, its animation choice and its size ride on it.
     * Without it the same values go in the stack's persistent data, which is
     * strictly better and older — the only thing lost is that a hand-written
     * {@code /give} cannot produce one.
     */
    ITEM_STRING_TAGS(
            McVersion.of(1, 21, 4),
            "String tags on an item stack",
            "Rig parts carry their identity in persistent data instead, which works the same "
                    + "in game. The only difference is that a rig part cannot be produced by a "
                    + "hand-written /give command on this version.",
            false),

    /**
     * Vanilla's newer rule for where a passenger sits on its vehicle.
     *
     * <p>Not an API and not something a server owner can see the name of —
     * it is arithmetic. Before 1.20.2 a passenger was drawn a fixed distance
     * above its vehicle; from 1.20.2 its position is the vehicle's attachment
     * point minus its own, and a marker armour stand's attachment point is
     * zero. The engine seats players on marker stands, so the offset it has to
     * apply is a different number on each side of that line.
     *
     * <p>It is here rather than as a bare constant because this is the class
     * of version difference that nothing catches: it compiles everywhere, and
     * being wrong looks like sitting two and a half blocks inside the floor.
     */
    MODERN_PASSENGER_OFFSET(
            McVersion.of(1, 20, 2),
            "Vanilla's newer passenger positioning",
            "Seats apply the older offset instead, so sitting on a model puts you in the "
                    + "same place. Nothing about this is visible unless it is wrong.",
            false),

    /**
     * A display entity that glides to a new position instead of appearing at
     * it, through {@code Display.setTeleportDuration}.
     *
     * <p>Display entities themselves arrived in 1.19.4 and are the engine's
     * floor. Being able to move one <em>smoothly</em> arrived three releases
     * later, which is a distinction with no visible difference until something
     * moves: a statue standing still is identical either way, and an emote
     * that walks its rig around is not.
     */
    SMOOTH_RIG_MOVEMENT(
            McVersion.of(1, 20, 2),
            "Models that glide when they move",
            "A model that moves — a walking emote, a bound model following its entity — "
                    + "jumps between positions about five times a second instead of gliding. "
                    + "Models that stay put look exactly the same."),

    /**
     * The three-slot smithing table, with a template beside the base and the
     * addition, and the armour trims that come with it.
     *
     * <p>1.19.4 had both as an experiment behind a datapack flag, and the
     * table a 1.19.4 server actually shows is the old two-slot one. So below
     * 1.20 a smithing recipe is registered the old way, without its template,
     * which is the same upgrade asked for with one item fewer.
     */
    SMITHING_TEMPLATES(
            McVersion.of(1, 20, 0),
            "Smithing templates and armour trims",
            "Smithing recipes use the old two-slot smithing table, so their template is not "
                    + "asked for, and trim recipes are not registered at all."),

    /**
     * Biome colours for tinted liquids, written as a generated datapack.
     *
     * <p>The datapack biome format is not stable across versions the way a
     * resource pack's is, so this has a floor of its own rather than riding
     * the engine's.
     */
    LIQUID_TINTING(
            McVersion.of(1, 21, 6),
            "Tinted water and lava",
            "Liquids keep their vanilla colour. Everything else about a custom liquid "
                    + "still works; only the tint needs the biome format this version writes."),

    /**
     * Reading which movement keys a player is holding, through Paper's
     * {@code Player#getCurrentInput}.
     *
     * <p>The client has always sent this while riding something — that part is
     * as old as boats — but until 1.21.2 it was a packet with no API in front
     * of it, and the accessor arrived in Paper 1.21.4. So the floor here is
     * about what a plugin can <em>ask</em>, not about what the client sends.
     *
     * <p>Two things follow, and both are honest rather than grudging. It is
     * <strong>Paper's</strong>, so a Spigot server of any version is on the
     * other arm; the engine compiles against Spigot and looks this up
     * reflectively rather than taking a second Bukkit onto the classpath for
     * one method. And what the other arm loses is only the THROTTLE — steering
     * is the driver's look on every version, so a vehicle handles the same
     * either way and is merely driven with a different finger.
     */
    /**
     * Dialogs — the screens a server opens on a client as data.
     *
     * <p>A floor with no degradation worth the name, which is why it is here
     * rather than being quietly checked somewhere: below 1.21.6 the game has
     * no dialog registry, no {@code /dialog} command and nothing a plugin can
     * substitute for one. The engine still loads the definitions and still
     * lists them, so a server owner sees the content they wrote and is told
     * why it does nothing, rather than watching a command fail.
     */
    DIALOGS(
            McVersion.of(1, 21, 6),
            "Dialogs",
            "Dialogs do not open. The game has no dialog screen before this version and there "
                    + "is nothing to stand in for one — a container wearing a picture (a screen) "
                    + "is the older way to do the same job, and works everywhere."),

    PLAYER_INPUT(
            McVersion.of(1, 21, 4),
            "Reading a driver's movement keys",
            "Vehicles are driven with the mouse instead of the keyboard: look where you "
                    + "want to go, right-click to speed up a notch and left-click to slow "
                    + "down or reverse. The cost is that steering is your head, so the "
                    + "driver turns with the vehicle and cannot look around while driving. "
                    + "Needs Paper; a Spigot server gets this arm whatever its version."),

    /**
     * The {@code player} text component: a player's face, drawn by the game from
     * their own skin, anywhere text is.
     *
     * <p>What uses it is a Studio dialog's live head, the face of whoever the
     * dialog is about in a slot on a profile card. The pack sends a blank marker
     * where the face goes, and the engine swaps the face in only on a server
     * whose codec knows the component: one it does not know would refuse the
     * whole dialog, so below this the slot simply stays empty.
     */
    TEXT_OBJECTS(
            McVersion.of(1, 21, 9),
            "Player heads in dialogs",
            "A Studio dialog's live player head is left empty. The rest of the dialog, "
                    + "its live words included, works as usual."),

    /**
     * Emote rigs baked on this server, from the skins of the players who join.
     *
     * <p>A baked rig is addressed by item model name, which below 1.21.4 would
     * cost an allocated number per bone per player, renumbered as players come
     * and go. So below it nothing is baked, and a hand-authored emote has no
     * body to play on: only rigs a Studio push carries work there.
     */
    BAKED_EMOTE_RIGS(
            McVersion.of(1, 21, 4),
            "Emotes from the content folder",
            "No emote rigs are baked from players' skins, so a hand-authored emote plays on "
                    + "nobody and /rp emote says so. Rigs pushed from Studio still work."),

    /**
     * VFX: spell effects drawn in the world out of sprites on item displays.
     *
     * <p>A sprite picks its picture by a {@code custom_model_data} float through
     * an item model definition, both of which are 1.21.4's, and that is how a
     * fade or an age plays as a sequence of pictures on one entity.
     */
    VFX(
            McVersion.of(1, 21, 4),
            "VFX",
            "VFX do not play: /rp cast says so, the API's play() returns empty, and the "
                    + "pack carries none of their sprites."),

    /**
     * A HUD run drawn without the game's drop shadow: {@code "shadow": false} on
     * a run of a {@code json:} HUD.
     *
     * <p>The run goes out with {@code shadow_color: 0}, a text component field
     * 1.21.4 added. An older server's component codec has no such field, so
     * there the run is sent as it always was, shadow and all. Needs Paper too,
     * since Spigot's chat components cannot carry the field either.
     */
    HUD_TEXT_WITHOUT_SHADOW(
            McVersion.of(1, 21, 4),
            "HUD text without a drop shadow",
            "A HUD run written with \"shadow\": false still draws the game's drop shadow "
                    + "under it. Everything else about the HUD is unchanged."),

    /**
     * A designed tooltip from a Studio pack on an item: {@code tooltip:} in its
     * definition.
     *
     * <p>The picture is font glyphs in the item's lore, and showing it as
     * drawn needs three things the game added one at a time: an empty tooltip
     * box ({@code tooltip_style}, 1.21.2), lore with no shadow
     * ({@code shadow_color}, 1.21.4) and the game's own lines hidden under it
     * ({@code tooltip_display}, 1.21.5). Studio ships no tooltip in a pack for
     * a version below that, so there is nothing to show.
     */
    ITEM_TOOLTIPS(
            McVersion.of(1, 21, 5),
            "Studio Tooltips on items",
            "An item's tooltip: is ignored and the item shows its own name and lore."),

    /**
     * Any item made playable in a jukebox by the {@code jukebox_playable}
     * component, rather than only the vanilla discs.
     *
     * <p>Not visible: there is no such component before 1.21, so every disc an
     * older server can hold IS a vanilla one, and those play in a placed
     * jukebox on every version. Nothing is missing; the fork is only which way
     * the engine asks an item what it plays.
     */
    JUKEBOX_SONGS(
            McVersion.of(1, 21, 0),
            "Custom music discs in placed jukeboxes",
            "Handled: there are no custom discs before this version, and every vanilla disc "
                    + "plays in a placed jukebox as usual.",
            false),

    /**
     * The crafter, the block that crafts on a redstone pulse, and the event it
     * fires. Not visible: there is no crafter before 1.21, so there is nothing
     * on an older server for a custom item to be crafted in.
     */
    CRAFTER(
            McVersion.of(1, 21, 0),
            "Keeping custom items out of the crafter's vanilla recipes",
            "Handled: there is no crafter before this version.",
            false),

    /**
     * A scoreboard's own background, and its numbers hidden.
     *
     * <p>The background is part of the sidebar's title, which only lands
     * behind the lines because the game draws the title before them. Before
     * 1.20.3 it drew the title last, so the same picture would cover every
     * line; and that is also the version a server could first hide the red
     * numbers down the right.
     */
    SCOREBOARD_BACKGROUNDS(
            McVersion.of(1, 20, 3),
            "A scoreboard's own background",
            "A scoreboard is shown in the game's own grey box, with the red numbers "
                    + "down its right. Its title, lines, icons and placeholders are unchanged."),

    /**
     * A boss bar with {@code bar: false}: its text and no bar under it.
     *
     * <p>The pack blanks the white bar's two pictures, which have been
     * sprites of their own since 1.20.2. Before that every boss bar was drawn
     * from one sheet the pack does not replace.
     */
    BOSS_BAR_WITHOUT_BAR(
            McVersion.of(1, 20, 2),
            "A boss bar's text with no bar under it",
            "A boss bar with bar: false keeps its bar, white and empty. Its text is unchanged."),

    /**
     * The boxes behind a boss bar's words.
     *
     * <p>1.19.4 draws the glyphs that share a font's sheet furthest from the
     * corner of the screen first, whatever order the text has them in, so
     * the right half of every box landed on top of the words it is behind.
     */
    BOSS_BAR_BACKGROUNDS(
            McVersion.of(1, 20, 0),
            "The boxes behind a boss bar's words",
            "A boss bar's words are shown with no box behind them, spaced apart as they were.");

    private final McVersion since;
    private final String label;
    private final String without;
    private final boolean visible;

    Feature(McVersion since, String label, String without) {
        this(since, label, without, true);
    }

    Feature(McVersion since, String label, String without, boolean visible) {
        this.since = since;
        this.label = label;
        this.without = without;
        this.visible = visible;
    }

    /** The oldest version that has this. */
    public McVersion since() {
        return since;
    }

    /** A few words naming the capability, for a table or a status line. */
    public String label() {
        return label;
    }

    /**
     * What a server owner actually gets on a version without this, in their
     * terms rather than the game's.
     *
     * <p>Required of every constant, and the reason this enum is worth having:
     * a feature nobody can describe the absence of is a feature that will go
     * missing silently on somebody's server.
     */
    public String without() {
        return without;
    }

    /**
     * Whether a server owner should be told when this is missing.
     *
     * <p>False for the ones the engine handles completely: the seat offset and
     * the rig tags are both version differences with a working answer on the
     * other side, and nothing about the server is worse for taking it. They
     * are still features — the code forks on them, and the fork is worth
     * having a name and a floor — but listing them in a startup report would
     * pad a list whose whole value is that every line on it matters.
     *
     * <p>The test for adding one: if the honest sentence starts with "handled",
     * it does not belong in the report.
     */
    public boolean visible() {
        return visible;
    }

    /** Whether a server on {@code version} has this. */
    public boolean on(McVersion version) {
        return version != null && version.atLeast(since);
    }
}
