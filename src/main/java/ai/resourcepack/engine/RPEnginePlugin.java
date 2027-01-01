package ai.resourcepack.engine;

import ai.resourcepack.engine.core.Chat;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.Regions;
import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.common.host.PackUploader;
import ai.resourcepack.engine.api.BuildReport;
import ai.resourcepack.engine.api.BuiltPack;
import ai.resourcepack.engine.api.BlockInfo;
import ai.resourcepack.engine.api.ItemInfo;
import ai.resourcepack.engine.api.EntityInfo;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentRegistration;
import ai.resourcepack.engine.api.ContentRegistry;
import ai.resourcepack.engine.api.ContentSource;
import ai.resourcepack.engine.api.Diagnostic;
import ai.resourcepack.engine.api.Emotes;
import ai.resourcepack.engine.api.Icons;
import ai.resourcepack.engine.api.Items;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.api.Models;
import ai.resourcepack.engine.api.Namespace;
import ai.resourcepack.engine.api.OverlayInfo;
import ai.resourcepack.engine.api.SoundInfo;
import ai.resourcepack.engine.api.Sounds;
import ai.resourcepack.engine.api.McVersion;
import ai.resourcepack.engine.core.Host;
import ai.resourcepack.engine.core.bedrock.GeyserBridge;
import ai.resourcepack.engine.core.command.ChatStyle;
import ai.resourcepack.engine.core.command.CommandWithdrawal;
import ai.resourcepack.engine.core.command.ContentCommands;
import ai.resourcepack.engine.core.command.EditCommands;
import ai.resourcepack.engine.core.command.EmoteCommands;
import ai.resourcepack.engine.core.command.EngineCommand;
import ai.resourcepack.engine.core.command.InterfaceCommands;
import ai.resourcepack.engine.api.event.ContentLoadEvent;
import ai.resourcepack.engine.core.block.BlockAssets;
import ai.resourcepack.engine.core.block.BlockDefinitions;
import ai.resourcepack.engine.core.block.BlockStates;
import ai.resourcepack.engine.core.block.CustomBlocks;
import ai.resourcepack.engine.core.command.LiquidCommands;
import ai.resourcepack.engine.core.command.VehicleCommands;
import ai.resourcepack.engine.core.command.ModelCommands;
import ai.resourcepack.engine.core.command.SyncCommands;
import ai.resourcepack.engine.core.content.ContentFolderLoader;
import ai.resourcepack.engine.core.edit.EditSessions;
import ai.resourcepack.engine.core.distribution.BedrockSupport;
import ai.resourcepack.engine.core.distribution.DistributionManager;
import ai.resourcepack.engine.core.distribution.ProtocolResolver;
import ai.resourcepack.engine.core.emote.AuthoredEmotes;
import ai.resourcepack.engine.core.emote.EmoteDirector;
import ai.resourcepack.engine.core.emote.RigAssets;
import ai.resourcepack.engine.core.emote.SkinCache;
import ai.resourcepack.engine.core.emote.EmoteInvites;
import ai.resourcepack.engine.core.emote.EmoteStore;
import ai.resourcepack.engine.core.emote.EmoteWording;
import ai.resourcepack.engine.core.emote.EmotesImpl;
import ai.resourcepack.engine.core.entity.CustomEntities;
import ai.resourcepack.engine.core.entity.EntityDefinitions;
import ai.resourcepack.engine.core.vehicle.VehicleDefinitions;
import ai.resourcepack.engine.core.vehicle.PlacedModels;
import ai.resourcepack.engine.core.vehicle.VehicleRuntime;
import ai.resourcepack.engine.core.font.ChatIcons;
import ai.resourcepack.engine.core.font.FontAssets;
import ai.resourcepack.engine.core.hook.CitizensTrait;
import ai.resourcepack.engine.core.hook.MythicHook;
import ai.resourcepack.engine.core.hook.Placeholders;
import ai.resourcepack.engine.core.hook.WorldGuardHook;
import ai.resourcepack.engine.core.font.IconDefinitions;
import ai.resourcepack.engine.core.font.IconsImpl;
import ai.resourcepack.engine.core.font.OverlayDefinitions;
import ai.resourcepack.engine.core.font.Overlays;
import ai.resourcepack.engine.core.item.Geometry;
import ai.resourcepack.engine.core.item.ActionRunner;
import ai.resourcepack.engine.core.item.ItemAssets;
import ai.resourcepack.engine.core.item.ItemDefinitions;
import ai.resourcepack.engine.core.item.ModelNumbers;
import ai.resourcepack.engine.core.item.ItemListener;
import ai.resourcepack.engine.core.item.ItemsImpl;
import ai.resourcepack.engine.core.liquid.LiquidBiomes;
import ai.resourcepack.engine.core.liquid.LiquidBuckets;
import ai.resourcepack.engine.core.liquid.LiquidDefinitions;
import ai.resourcepack.engine.core.liquid.LiquidPools;
import ai.resourcepack.engine.core.liquid.Liquids;
import ai.resourcepack.engine.core.migrate.OldItemListener;
import ai.resourcepack.engine.core.migrate.OldItemSweep;
import ai.resourcepack.engine.core.migrate.OldItems;
import ai.resourcepack.engine.core.model.ModelDefinitions;
import ai.resourcepack.engine.core.model.ModelPlacementListener;
import ai.resourcepack.engine.core.model.ModelsImpl;
import ai.resourcepack.engine.core.model.RigAnimator;
import ai.resourcepack.engine.api.ModelShape;
import ai.resourcepack.engine.core.model.RigPlacementListener;
import ai.resourcepack.engine.core.model.StudioModelShapes;
import ai.resourcepack.engine.api.MergeResult;
import ai.resourcepack.engine.core.model.BoneListener;
import ai.resourcepack.engine.core.model.BoundModels;
import ai.resourcepack.engine.core.model.ModelRigs;
import ai.resourcepack.engine.core.model.RigCarrier;
import ai.resourcepack.engine.core.model.RigStore;
import ai.resourcepack.engine.core.model.Seats;
import ai.resourcepack.engine.core.pack.PackBuilder;
import ai.resourcepack.engine.core.pack.PlainPack;
import ai.resourcepack.engine.core.version.Compatibility;
import ai.resourcepack.engine.core.recipe.RecipeDefinitions;
import ai.resourcepack.engine.core.recipe.Recipes;
import ai.resourcepack.engine.core.registry.ContentRegistryImpl;
import ai.resourcepack.engine.core.serve.BundleRules;
import ai.resourcepack.engine.core.serve.BundleSessions;
import ai.resourcepack.engine.core.serve.PackClears;
import ai.resourcepack.engine.core.serve.PackDelivery;
import ai.resourcepack.engine.core.serve.PackRetries;
import ai.resourcepack.engine.core.serve.RaiseRules;
import ai.resourcepack.engine.core.serve.PackSending;
import ai.resourcepack.engine.core.serve.PaperPreJoin;
import ai.resourcepack.engine.core.serve.ServerStack;
import ai.resourcepack.engine.core.serve.LoginAddresses;
import ai.resourcepack.engine.core.serve.PackHost;
import ai.resourcepack.engine.core.skin.SkinApplier;
import ai.resourcepack.engine.core.sound.SoundAssets;
import ai.resourcepack.engine.core.sound.SoundDefinitions;
import ai.resourcepack.engine.core.sound.SoundsImpl;
import ai.resourcepack.engine.core.sync.StudioContent;
import ai.resourcepack.engine.core.sync.StudioPush;
import ai.resourcepack.engine.core.sync.StudioRelay;
import ai.resourcepack.engine.core.sync.SyncClient;
import ai.resourcepack.engine.core.sync.SyncGroup;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/**
 * The plugin: loads the content folder, builds a pack per bundle, serves them,
 * and hands players the bundle they should be holding.
 *
 * <p>Thin on purpose. Everything it does is assembled from pieces that work
 * without a server, so this class is wiring and console output rather than
 * logic. If something here starts making decisions, that is the signal it
 * belongs one layer down where it can be tested.
 *
 * <p><strong>The plugin name is load-bearing and cannot change.</strong>
 * Persistent-data keys are namespaced by it, so a rename would orphan
 * everything placed in every world by every earlier version.
 */
public final class RPEnginePlugin extends JavaPlugin implements Listener {

    /** So the output folder can answer "is this mine?" without anybody asking. */
    private static final String OUTPUT_README = """
            Everything in this folder is generated by RP Engine.

            Your content goes in ../content/, one folder per pack. This folder holds
            the resource packs built from it, one zip per bundle. Editing a zip here
            does nothing: the next reload overwrites it.

            Safe to delete. It is rebuilt on the next start.
            """;

    /**
     * What this server's Minecraft version lets the engine do. Resolved first
     * thing in {@link #onEnable()} and never re-read: a capability that can
     * answer differently in two places is worse than one that is wrong.
     */
    private Compatibility compatibility;

    /**
     * Numbers for content ids, on the versions that need them. Loaded at
     * startup and saved after every content load, because a load is when new
     * ids appear and an assignment that is not on disk is an assignment that
     * changes on the next restart.
     */
    private ModelNumbers modelNumbers;

    private final ContentRegistryImpl registry = new ContentRegistryImpl();
    private final BundleSessions sessions = new BundleSessions();
    private ItemsImpl items;
    /** Null below Minecraft 1.20.5. */
    private OldItems oldItems;
    private ai.resourcepack.engine.core.item.ItemMenu itemMenu;
    private ModelPlacementListener placements;
    /** {@code /rp adjust}: moving a placed model after it is down. */
    private ai.resourcepack.engine.core.model.ModelAdjust modelAdjust;
    private ai.resourcepack.engine.core.storage.Storages storages;
    private ai.resourcepack.engine.core.model.ModelGrowth growth;
    private Recipes recipes;
    private SyncClient sync;
    private StudioRelay studio;
    private StudioContent pushed;
    /**
     * Every push still in use, and which one each player holds. {@link #pushed}
     * is the LAST push, kept on disk; this is what lets the push before it
     * outlive it for the people still holding it. See {@link PushedPacks}.
     */
    private final ai.resourcepack.engine.core.sync.PushedPacks pushedPacks =
            new ai.resourcepack.engine.core.sync.PushedPacks();
    /**
     * Every live push as one catalogue: what is listed, registered, parked and
     * worn. Rebuilt by {@link #registerPushedContent}.
     */
    private volatile StudioContent pushedAll = StudioContent.union(List.of());
    /** 3D armour: the pieces, and the displays on whoever has them on. See core/armor3d. */
    private ai.resourcepack.engine.core.armor3d.Armor3dItems armor3dItems;
    /** Items whose own definition draws their 3D armour piece with a gui: icon on top; see ItemAssets.armourLooks. */
    private volatile java.util.Set<ContentId> armourOwnLooks = java.util.Set.of();
    private ai.resourcepack.engine.core.armor3d.WornArmour wornArmour;
    private ai.resourcepack.engine.core.armor3d.Wardrobe armor3dWardrobe;
    /** Hats, backpacks and wings: 3D armour models worn in no armour slot. Made in onEnable. */
    private ai.resourcepack.engine.core.cosmetic.Cosmetics cosmetics;
    /** The content folder's cosmetics, kept until the next load for the catalogue made in onEnable. */
    private Map<String, ai.resourcepack.engine.core.cosmetic.Cosmetic> authoredCosmetics = Map.of();
    /**
     * Every 3D armour set: the content folder's, replaced on each load, and
     * every live push's. One catalogue, so the command, the API and the
     * displays never disagree about what exists.
     */
    private final ai.resourcepack.engine.core.armor3d.Armor3dCatalogue armor3dSets =
            new ai.resourcepack.engine.core.armor3d.Armor3dCatalogue(() -> pushedAll.armor3d());
    /**
     * 3D shader objects: the pushes' and the content folder's, and the
     * runtime that places and drives them. See core/object.
     */
    private final ai.resourcepack.engine.core.object.ObjectCatalogue objectCatalogue =
            new ai.resourcepack.engine.core.object.ObjectCatalogue(() -> pushedAll.objects());
    private ai.resourcepack.engine.core.object.ObjectRuntime objectRuntime;
    private final ai.resourcepack.engine.core.vfx.VfxCatalogue vfxCatalogue =
            new ai.resourcepack.engine.core.vfx.VfxCatalogue(() -> pushedAll.vfx());
    private ai.resourcepack.engine.core.vfx.VfxRuntime vfxRuntime;
    /** Transitions: every live push's, and the runtime that times their titles. See core/transition. */
    private final ai.resourcepack.engine.core.transition.TransitionCatalogue transitionCatalogue =
            new ai.resourcepack.engine.core.transition.TransitionCatalogue(() -> pushedAll.transitions());
    private ai.resourcepack.engine.core.transition.TransitionRuntime transitionRuntime;

    /**
     * Text effects: the pushes' and the content folder's, by name, and which
     * colour each of the folder's is. See core/textfx.
     */
    private final ai.resourcepack.engine.core.textfx.TextEffectCatalogue textEffects =
            new ai.resourcepack.engine.core.textfx.TextEffectCatalogue(() -> pushedAll.textEffects());
    private ai.resourcepack.engine.core.textfx.TextEffectIds textEffectIds;

    /**
     * What a PUSHED model is shaped like, read out of the pack on disk.
     *
     * <p>Beside {@link #pushed} rather than inside it: that holds a manifest
     * Studio sends, and this reads the zip Studio sends. Same push, two
     * different files, and only one of them has geometry in it.
     */
    private final StudioModelShapes studioShapes = new StudioModelShapes();
    private EmoteStore emoteStore;

    /**
     * The skins this server has seen, for the rigs it bakes itself. See
     * {@link SkinCache} for why a new face waits for the next build.
     */
    private SkinCache skinCache;
    private EmoteDirector emotes;
    private ai.resourcepack.engine.core.emote.PuppetRuntime puppets;
    private EmoteInvites invites;
    /**
     * The pack id the content folder's own rigs are stored under.
     *
     * <p>Not a namespace and deliberately not one: the store scopes by the
     * pack that supplied a rig, and every content pack on this server is one
     * supplier as far as it is concerned — they are all replaced together
     * because they are all rebuilt together.
     */
    private static final String AUTHORED_RIGS = "content-folder";

    private BoundModels boundModels;
    private RigStore rigs;
    private RigAnimator animator;
    private RigPlacementListener rigPlacement;
    private ModelsImpl models;
    private Seats seats;
    private CustomEntities creatures;
    /** Custom mobs' skills: MythicMobs-style lines and metaskills. */
    private ai.resourcepack.engine.core.skill.SkillRuntime skills;
    /** Fixed-point mob spawners: the content folder's and /rp spawner's. */
    private ai.resourcepack.engine.core.entity.Spawners mobSpawners;
    private VehicleRuntime vehicles;
    /** Whether a rebuild has finished once, which is what tells the two causes apart. */
    private boolean started;
    /**
     * Whether the server has ticked once since this plugin enabled. Until it
     * has, nobody can be online, so a rebuild (an addon's {@link #reload} from
     * its onEnable) builds its zips there and then; after, they are built off
     * the main thread. See {@link #rebuild(CommandSender, ContentLoadEvent.Cause, boolean)}.
     */
    private volatile boolean ticking;
    /** Whether a rebuild's zips are being built off the main thread right now. */
    private boolean building;
    /**
     * A rebuild asked for while one was building, run when it finishes: who
     * asked, and whether anybody wanted the result sent. Several collapse into
     * one, since each would read the same folder.
     */
    private CommandSender rebuildNextFor;
    private ContentLoadEvent.Cause rebuildNextWhy;
    private boolean rebuildNextResend;
    /** A later shader scan found something new while a rebuild was building. */
    private boolean remergeAfterBuild;

    private CustomBlocks blocks;
    private ai.resourcepack.engine.core.block.BlockGrowth blockGrowth;
    private BlockStates blockStates;

    private LiquidPools pools;
    private Liquids liquids;
    private LiquidBiomes liquidBiomes;
    private LiquidCommands liquidCommands;
    /**
     * Editor sessions opened in a browser from {@code /rp edit}.
     *
     * <p>Held here rather than inside the command area because it owns a
     * repeating task and a set of live sessions, and both have to be shut down
     * with the plugin. A command area is a place for verbs, not for state that
     * outlives one.
     */
    private EditSessions edits;
    /** The usage heartbeat; null when {@code telemetry.enabled} is off. */
    private ai.resourcepack.engine.core.telemetry.Heartbeat heartbeat;

    /** This plugin's SpigotMC resource id: the number in its page's URL, and what the update check asks about. */
    private static final int SPIGOT_RESOURCE = 138740;

    /** Tells the console and joining ops when SpigotMC has a newer RP Engine; {@code update-check} turns it off. */
    private ai.resourcepack.common.update.UpdateCheck updates;
    /** The startup banner while onEnable runs, then null: see {@link #startup}. */
    private ai.resourcepack.common.banner.StartupBanner banner;
    private final List<String> hooks = new ArrayList<>();
    private SkinApplier skins;
    private DistributionManager distribution;
    private BedrockSupport bedrock = BedrockSupport.NONE;

    /**
     * Players whose next quit is a Geyser transfer rather than a departure.
     *
     * <p>Serving a Bedrock pack reconnects them, which reaches the server as a
     * disconnect. Without this their sync pairing is dropped mid-apply.
     */
    private final Set<UUID> reconnecting = ConcurrentHashMap.newKeySet();

    /**
     * When each online player's session began, for the presence announcement.
     *
     * <p>Kept here rather than read from the server because a Geyser transfer
     * (above) is a disconnect that is not the end of a session, and because a
     * player announced again after the socket to studio reconnects has been
     * standing there all along — dating them from the re-announcement would
     * have studio push them a pack they are already wearing.
     */
    private final Map<UUID, Long> joinedAt = new ConcurrentHashMap<>();

    /**
     * The studio pack each player has been pushed, so it survives a rebuild.
     *
     * <p>A push is not a one-off send: it is a bundle the player goes on
     * holding until the sync ends. Anything that re-applies a stack —
     * a content reload, a skin bake, another player joining and provoking one
     * — asks {@link #desiredFor} what somebody should be wearing, and an
     * answer that left the push out took it back off them. That is exactly
     * what happened: one player syncs, a stranger joins with a skin the pack
     * has no rig for, the rebuild that provokes re-applies everybody's stack,
     * and the pack under test vanishes from the client of the person watching
     * it.
     *
     * <p>Keyed by uuid and emptied on quit, like every other per-player map
     * here; a client drops its packs on disconnect, so a returning player is
     * pushed to again rather than believed.
     */
    private final Map<UUID, BuiltPack> studioPacks = new ConcurrentHashMap<>();

    /**
     * Each player's own rig, in a pack of its own stacked on the server's,
     * for somebody whose skin arrived after the build they were sent. See
     * {@link #offerOwnRig}. Emptied on quit, like {@link #studioPacks}.
     */
    private final Map<UUID, BuiltPack> ownRigs = new ConcurrentHashMap<>();

    /**
     * Players who have joined and not been sent their packs yet, because
     * their skin is on its way and the pack that shows it to them can go in
     * the same send. See {@link #onJoin}.
     */
    private final Set<UUID> holdingPacks = ConcurrentHashMap.newKeySet();
    /** When a pack a client could not load is sent again. */
    private final PackRetries packRetries = new PackRetries();

    /** send.on-join: whether a join sends the packs a player does not already hold. */
    private volatile boolean sendOnJoin = true;
    /** send.on-reload: whether /rp reload sends everybody online the new builds. */
    private volatile boolean sendOnReload = true;
    /** send.delay, in ticks: how long after joining the packs go out. */
    private volatile long sendDelayTicks = 0L;
    /** Player -> the moment send.delay lets their packs go, in millis. */
    private final Map<UUID, Long> sendNotBefore = new ConcurrentHashMap<>();
    /** proxy.enabled: the link to RPE Proxy. Null when off. */
    private ai.resourcepack.engine.core.serve.ProxyBridge proxyBridge;
    /** Players whose join is waiting to learn whether RPE Proxy carries them. */
    private final Set<UUID> awaitingProxy = ConcurrentHashMap.newKeySet();
    /** Said once a run. */
    private boolean warnedNoProxy;

    /** The rigs the last build baked, so a newcomer's own can be stacked on exactly that build. */
    private RigAssets currentRigs;

    /**
     * The rigs as a pack of their own, stacked on the server's bundle, or null
     * where they ride inside it. See {@link #rigsApart}.
     */
    private volatile BuiltPack rigPack;

    /** Says when another plugin's pack replaces a core shader one of ours does. See {@link #checkShaderClashes}. */
    private final ai.resourcepack.engine.core.pack.ShaderClashWatch shaderClashes =
            new ai.resourcepack.engine.core.pack.ShaderClashWatch(this, new ai.resourcepack.engine.core.pack.ShaderClashWatch.Host() {
                @Override
                public boolean mergeEnabled() {
                    return getConfig().getBoolean("shaders.merge", true);
                }

                @Override
                public boolean notifyPlayers() {
                    return getConfig().getBoolean("shaders.notify-players", true);
                }
            });

    /** The bundles as the last build wrote them, before any shader was merged into them. */
    private List<BuiltPack> builtUnmerged = List.of();
    /**
     * The bundles with shaders merged, before PackSquash. What anything that
     * READS a bundle's files uses (the shader clash check, the Bedrock
     * conversion): a squashed zip may be one only the game can open.
     */
    private volatile List<BuiltPack> builtMerged = List.of();
    /** pack.packsquash. */
    private final ai.resourcepack.engine.core.pack.PackSquash packSquash =
            new ai.resourcepack.engine.core.pack.PackSquash(getLogger());
    /** The merged copies of Studio pushes already handed to the pack host, by bundle name. */
    private final Set<String> servedMerges = ConcurrentHashMap.newKeySet();

    /** Per player, the other plugins' packs RP Engine's have already been sent again above. */
    private final Map<UUID, Set<UUID>> raisedOver = new ConcurrentHashMap<>();
    /** The same for a pack that is not one of our plugins': whether to answer it again. */
    private final RaiseRules raises = new RaiseRules();
    /**
     * Players whose join send waits for another plugin's pack to reach them
     * first, so ours land above it. See {@link #OTHERS_WAIT_TICKS}.
     */
    private final Set<UUID> awaitingOthers = ConcurrentHashMap.newKeySet();
    /** Players held only by {@link #awaitingOthers}: everything else they waited for has arrived. */
    private final Set<UUID> heldOnlyForOthers = ConcurrentHashMap.newKeySet();
    private final SyncGroup group = new SyncGroup();
    /** Recipes are outside the id space, so this is the only list of them. */
    private List<ContentId> recipeIds = List.of();
    private final SoundsImpl sounds = new SoundsImpl();
    private final ai.resourcepack.engine.core.music.MusicRuntime music =
            new ai.resourcepack.engine.core.music.MusicRuntime(this, sounds);

    /**
     * Runs content actions, for an item in hand and for a placed model or a
     * custom block in the world alike. One runner, so a cooldown is one
     * cooldown whichever of them started it.
     */
    private ActionRunner actionRunner;
    /**
     * What the content folder said, kept apart from what a push added.
     *
     * <p>Both end up in one catalogue, and a reload has to be able to rebuild
     * that catalogue without losing the pushed half or keeping a stale one.
     */
    private Map<ContentId, SoundInfo> authoredSounds = Map.of();
    /** The content folder's icons, which a push's are listed beside (see {@link #replaceIcons}). */
    private Map<ContentId, ai.resourcepack.engine.api.IconInfo> authoredIcons = Map.of();
    /** The content folder's own vehicles, kept so a push can be merged over them. */
    private Map<ContentId, ai.resourcepack.engine.api.VehicleInfo> authoredVehicles = Map.of();
    /** The content folder's mobs, kept apart so a push can lay its own over them. */
    private Map<ContentId, ai.resourcepack.engine.api.EntityInfo> authoredEntities = Map.of();
    /** The content folder's skills, kept so a push can add its own to them without a reload. */
    private ai.resourcepack.engine.core.skill.SkillDefinitions.Result authoredSkills;
    /**
     * How far above its floor each content-folder mob's model reaches, by the
     * model's item id, measured at reload. Where a mob's name goes; see
     * CustomEntities.nameHeight.
     */
    private volatile Map<ContentId, Float> mobModelTops = Map.of();
    private Map<ContentId, OverlayInfo> authoredScreens = Map.of();
    private Map<ContentId, OverlayInfo> authoredHuds = Map.of();
    private final IconsImpl icons = new IconsImpl();
    /** Which rank tag a player wears, by permission. See RankTagWearers. */
    private final ai.resourcepack.engine.core.font.RankTagWearers rankTagWearers =
            new ai.resourcepack.engine.core.font.RankTagWearers();
    /** The tag nodes the last load registered, so the next one can take away those it no longer has. */
    private final java.util.Set<String> rankTagNodes = new java.util.HashSet<>();
    private final Overlays overlays = new Overlays();

    /**
     * The dialogs, and the datapack they live in.
     *
     * <p>Built lazily against {@link #compatibility} rather than as a field
     * initialiser, because whether dialogs work at all is a version question
     * and the version is not known until {@code onEnable}.
     */
    private ai.resourcepack.engine.core.dialog.DialogsImpl dialogs;
    private Map<ContentId, ai.resourcepack.engine.api.DialogInfo> authoredDialogs = Map.of();
    /**
     * Who is wearing which overlay, and the loop that keeps it on screen.
     *
     * <p>Separate from {@code overlays}, which is the catalogue: a reload
     * replaces what the pack HOLDS without disturbing what players are
     * currently wearing.
     */
    private final ai.resourcepack.engine.core.font.OverlayRuntime overlayRuntime =
            new ai.resourcepack.engine.core.font.OverlayRuntime(overlays);
    private final ai.resourcepack.engine.api.Overlays overlayApi =
            new ai.resourcepack.engine.core.font.OverlaysImpl(overlays, overlayRuntime);

    /**
     * Scoreboards. A Bedrock player is sent the lines and no panel, which is
     * font glyphs their client has no pictures for, and so is everybody on a
     * server too old to put one behind the lines.
     */
    private final ai.resourcepack.engine.core.scoreboard.ScoreboardRuntime scoreboards =
            new ai.resourcepack.engine.core.scoreboard.ScoreboardRuntime(this, icons, overlayRuntime,
                    id -> bedrock.isBedrock(id),
                    () -> compatibility == null
                            || compatibility.has(ai.resourcepack.engine.api.Feature.SCOREBOARD_BACKGROUNDS));

    /** Boss bars: text at the top of the screen, each player's filled in for them. */
    private final ai.resourcepack.engine.core.bossbar.BossBarRuntime bossBars =
            new ai.resourcepack.engine.core.bossbar.BossBarRuntime(this, icons, overlayRuntime, overlays,
                    id -> bedrock.isBedrock(id) || compatibility != null
                            && !compatibility.has(ai.resourcepack.engine.api.Feature.BOSS_BAR_BACKGROUNDS));

    private PackHost packHost;
    private PackDelivery delivery;
    /** Whose HUD, scoreboard and boss bars wait for the packs their join sends. */
    private final ai.resourcepack.engine.core.serve.FirstPacks firstPacks =
            new ai.resourcepack.engine.core.serve.FirstPacks(
                    id -> holdingPacks.contains(id) || delivery != null && delivery.awaitingHost(id),
                    id -> delivery != null && delivery.loads().waiting(id));
    private volatile List<BuiltPack> built = List.of();
    private volatile String defaultBundle = "";
    /** {@code bundles:}: what is stacked on the default bundle, and for whom. */
    private volatile BundleRules bundleRules = BundleRules.NONE;
    /** Player -> the extra bundles their last send was worked out with, so a check that changes nothing sends nothing. */
    private final Map<UUID, List<String>> extraBundles = new ConcurrentHashMap<>();
    /** The permissions {@link #registerBundlePermissions} declared. */
    private final java.util.Set<String> bundleNodes = new java.util.HashSet<>();
    /** Bundles players already have from a pack another plugin sent them. See {@link #packs()}. */
    private final ai.resourcepack.engine.core.serve.HeldElsewhere heldElsewhere =
            new ai.resourcepack.engine.core.serve.HeldElsewhere();
    private final ai.resourcepack.engine.core.serve.PacksImpl packs =
            new ai.resourcepack.engine.core.serve.PacksImpl(new ai.resourcepack.engine.core.serve.PacksImpl.Host() {
                @Override
                public List<BuiltPack> sent() {
                    List<BuiltPack> all = new ArrayList<>(built);
                    BuiltPack rigs = rigPack;
                    if (rigs != null) {
                        all.add(rigs);
                    }
                    return List.copyOf(all);
                }

                @Override
                public List<BuiltPack> readable() {
                    return builtMerged;
                }

                @Override
                public String defaultBundle() {
                    return defaultBundle;
                }

                @Override
                public void marksChanged(UUID id) {
                    Player player = getServer().getPlayer(id);
                    if (player == null || !isEnabled()) {
                        // Still logging in: the join's own send reads the mark.
                        return;
                    }
                    Tasks.on(RPEnginePlugin.this, player, () -> {
                        if (delivery == null || !player.isOnline() || stale(player)
                                || holdingPacks.contains(id)
                                || !(sendOnJoin || !sessions.held(id).isEmpty())) {
                            return;
                        }
                        delivery.apply(player, desiredFor(player));
                    });
                }
            }, heldElsewhere);
    /** Typing icons in chat; null until enable, which is after the first load. */
    private ChatIcons chatIcons;

    @Override
    public void onLoad() {
        // Before anything can log: what it says comes out of messages.yml.
        ai.resourcepack.engine.core.config.MessagesFile.load(getDataFolder().toPath(), getLogger()::warning);
        // Asked before the worlds load, so the answer is back for the startup banner.
        ai.resourcepack.common.update.UpdateCheck.early(this, SPIGOT_RESOURCE);
        // Before onEnable, and it has to be: WorldGuard parses its regions
        // between the two, and a flag registered after that is not merely
        // ignored — every region that set it has already dropped the value.
        //
        // Guarded from OUT HERE rather than inside the hook. See `optional`:
        // this exact call took the whole plugin down on a server with no
        // WorldGuard, and the null check inside registerFlags was correct and
        // never got to run.
        optional("WorldGuard", () -> {
            WorldGuardHook.registerFlags(this);
            return true;
        });
    }

    /**
     * Starts an optional plugin's integration, if that plugin is installed.
     *
     * <p><b>The presence check has to be here, at the call site, and not
     * inside the hook class.</b> Each hook in {@code core.hook} names its
     * plugin's types in its field types and its exception tables, so merely
     * CALLING a method on one makes the JVM resolve, load and verify that
     * class — which throws {@link NoClassDefFoundError} on a server that does
     * not have the plugin, before a single line of the hook's own guard can
     * execute. A check inside the hook can only ever run on a server that did
     * not need it.
     *
     * <p>That is not a hypothetical. {@code WorldGuardHook.registerFlags}
     * opened with exactly the right null check and the plugin still died in
     * {@code onLoad} with {@code NoClassDefFoundError:
     * .../FlagConflictException} on a server with no WorldGuard — taking every
     * other plugin on the box with it, because a plugin that throws from
     * onLoad is never enabled. The hooks keep their internal checks; they are
     * the second belt, for a plugin that is present but the wrong version.
     *
     * <p>Deliberately a {@link BooleanSupplier} rather than a direct call:
     * the lambda's body is not executed until it is invoked below, which is
     * after the plugin has been found, so the hook class is never touched on a
     * server that lacks it.
     */
    private boolean optional(String pluginName, BooleanSupplier start) {
        if (getServer().getPluginManager().getPlugin(pluginName) == null) {
            return false;
        }
        try {
            return start.getAsBoolean();
        } catch (NoClassDefFoundError | RuntimeException e) {
            // Present but not usable — a version whose classes moved. Said once
            // and otherwise ignored: an optional integration is optional, and
            // it must not be the reason a server loses its whole plugin.
            getLogger().info(Messages.get("console.general.present-but-its-integration-could",
                    "plugin-name", pluginName));
            return false;
        }
    }

    @Override
    public void onEnable() {
        // The drawn-dialog runtime (ai.resourcepack:dialog-runtime) logs as this
        // plugin and asks this engine's version table what the server can do.
        ai.resourcepack.dialogruntime.DialogHost.configure(getLogger(), "",
                () -> ai.resourcepack.engine.api.McVersion.parse(ai.resourcepack.engine.core.version.Compatibility.readServerVersion())
                        .map(ai.resourcepack.engine.api.Feature.TEXT_OBJECTS::on).orElse(false),
                () -> ai.resourcepack.engine.core.version.Vanilla.maxHealth().orElse(null));
        banner = ai.resourcepack.common.banner.StartupBanner.begin(this)
                .name("RP Engine")
                .tagline(Messages.get("console.general.custom-items-models-emotes-and"))
                .docs("https://resourcepack.ai/docs/rp-engine");
        hooks.clear();
        // Who shows an audience-scoped spawn to its viewers; see Spawning.forAudience.
        ai.resourcepack.engine.core.version.Spawning.owner(this);
        saveDefaultConfig();
        // Before anything reads it: a file from an older release gets the
        // settings added since, written in, so its owner can see them.
        try {
            if (ai.resourcepack.engine.core.config.ConfigMigrations.run(
                    getDataFolder().toPath().resolve("config.yml"), getLogger()::info) > 0) {
                reloadConfig();
            }
        } catch (IOException | IllegalArgumentException e) {
            getLogger().warning(Messages.get("console.general.could-not-update-config-yml", "error", e.getMessage()));
        }
        // Asks SpigotMC, not us: see UpdateCheck for why, and for exactly what
        // the request carries (nothing about this server). Asked now, so the
        // answer is usually back in time for the startup banner.
        if (updates != null) {
            updates.stop();
        }
        updates = ai.resourcepack.common.update.UpdateCheck.spigot(this, SPIGOT_RESOURCE)
                .name("RP Engine")
                .permission("rpengine.update")
                .enabledWhen(() -> getConfig().getBoolean("update-check", true))
                .player((player, update) -> {
                    ai.resourcepack.engine.core.command.ChatStyle style = EngineCommand.chatStyle();
                    // The store first, then our Discord, which is where release
                    // notes and help are: one line, because every op sees it on
                    // every join.
                    ai.resourcepack.engine.core.Chat.links(player, style.prefix()
                                    + Messages.get("commands.general.update-out",
                                    "latest", update.latest(), "running", update.running()) + " ",
                            " §8· ",
                            new String[] {Messages.get("commands.general.update-link"), update.url()},
                            new String[] {Messages.get("commands.general.discord-link"),
                                    ai.resourcepack.common.banner.StartupBanner.DISCORD});
                });
        banner.updates(updates);

        // First, because what the rest of startup is allowed to do depends on
        // the answer, and because a server below the floor should be told so
        // before the engine has built anything it cannot use.
        if (!resolveCompatibility()) {
            banner = null;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        // Before anything can talk, including the load diagnostics below.
        EngineOptions.chatStyle(getConfig());
        EngineOptions.emotes(getConfig(), compatibility, this);
        overlays.shadowColors(compatibility.has(ai.resourcepack.engine.api.Feature.HUD_TEXT_WITHOUT_SHADOW));
        // The allocator is only touched on versions that address models by
        // number, but it is loaded either way: a server that upgrades past
        // 1.21.4 and later comes back down must find the numbers it had.
        modelNumbers = new ModelNumbers(getDataFolder());
        modelNumbers.load(getLogger());
        // Before the first build, which is what hands a colour to each of the
        // content folder's effects and has to hand out the same ones as last time.
        textEffectIds = new ai.resourcepack.engine.core.textfx.TextEffectIds(
                getDataFolder().toPath().resolve("text-effect-ids.properties"),
                ai.resourcepack.engine.core.textfx.TextEffectShaders.get().maxEffects());
        textEffectIds.load(getLogger());
        textEffects.install();
        icons.install();
        items = new ItemsImpl(this, compatibility, modelNumbers);
        // Reads and writes whole components, which 1.20.5 brought.
        oldItems = compatibility.has(ai.resourcepack.engine.api.Feature.ITEM_COMPONENTS) ? new OldItems(this, items) : null;
        // An item's tooltip: names a Studio Tooltip, looked up in every Studio
        // pack in use as each stack is made (the latest first, as the union
        // ranks them). Straight from the packs rather than the registered
        // union, so a stack made while the content folder loads (a recipe's
        // result) already finds a push the server kept from before a restart.
        items.tooltips(id -> {
            List<StudioContent> live = pushedPacks.live();
            for (int i = live.size() - 1; i >= 0; i--) {
                ai.resourcepack.engine.core.item.ItemTooltip found = live.get(i).tooltips().get(id);
                if (found != null) {
                    return found;
                }
            }
            return null;
        });
        actionRunner = new ActionRunner(items, sounds);
        // Emotes come over from the previous engine whole: the store, the
        // director and the maths. Host is the seam they were written against,
        // so it is what they get.
        // Animated rigs: studio's own placement path, beside ours. A studio
        // model is a carrier item dispatched by custom_model_data, so it is
        // identified and placed differently from a content-folder item — two
        // paths because there are genuinely two kinds of thing.
        // One Host for everything that borrows this plugin's scheduler,
        // listeners and key namespace. The rig side never asks for the emote
        // wording or the cast permission, but two Hosts differing only in the
        // fields one of them ignores is a thing to keep in step for no reason.
        Host library = new Host(this, getDataFolder(), new EmoteWording(),
                getConfig().getString("emotes.cast-permission", EmoteWording.MULTI_PERMISSION));
        skins = new SkinApplier(this);

        // Geyser is a plugin a server may not have, and its classes are simply
        // not there when it does not. Probed once, and everything that asks
        // about Bedrock asks through the seam.
        if (getServer().getPluginManager().getPlugin("Geyser-Spigot") != null) {
            try {
                bedrock = new GeyserBridge(this, reconnecting::add);
                overlays.bedrockViewers(bedrock::isBedrock);
                hooks.add("Geyser");
            } catch (RuntimeException | NoClassDefFoundError e) {
                getLogger().warning(Messages.get("console.general.geyser-is-here-but-the", "error", e.getMessage()));
            }
        }
        distribution = new DistributionManager(this, bedrock, new ProtocolResolver(getLogger()),
                getConfig().getString("distribution.api-url", "https://studio.resourcepack.ai"),
                PackSending.forServer(compatibility));
        // The published pack goes in content/ and rides in the engine's own
        // pack, unless the owner asked for the CDN. See StudioPackMirror.
        if (!"cdn".equalsIgnoreCase(getConfig().getString("distribution.mode", "content"))) {
            distribution.mirrorInto(
                    new ai.resourcepack.engine.core.distribution.StudioPackMirror(
                            getDataFolder().toPath().resolve("content"), getDataFolder().toPath()),
                    () -> rebuild(getServer().getConsoleSender()),
                    (player, pack) -> delivery != null && delivery.sentHere(player, pack));
        } else {
            // Where a player holds one pack, or nothing goes at join, it is
            // sent by itself as before; through RPE Proxy too, which would ask
            // this server for a file it does not have.
            distribution.sendWith(
                    player -> delivery != null && delivery.stacks() && sendOnJoin && proxyBridge == null
                            && (player == null || !bedrock.isBedrock(player.getUniqueId())),
                    player -> {
                        if (!holdingPacks.contains(player.getUniqueId())) {
                            delivery.apply(player, desiredFor(player));
                        }
                    });
        }
        // The published pack's content (shader objects, screens, dialogs),
        // fetched once per release, so a published pack works without anybody
        // also pressing Sync on it. See PushedPacks#publishedArrived.
        distribution.onContent(json -> {
            if (json == null) {
                pushedPacks.releaseHasNoContent();
                registerPushedContent();
                return;
            }
            StudioContent read = StudioContent.read(json,
                    Messages.get("console.general.published-packs-content"), getLogger());
            if (read != null) {
                pushedPacks.publishedArrived(read);
                registerPushedContent();
            }
        });
        rigs = new RigStore(getDataFolder());
        rigs.load(getLogger());
        if (rigs.loaded() > 0) {
            banner.ok("Rigs", Messages.get("console.general.animation-rig-from-rigs-json", "count", rigs.loaded()));
        }
        animator = new RigAnimator(library, rigs);
        animator.bedrock(bedrock);
        rigPlacement = new RigPlacementListener(library, rigs, animator);
        rigPlacement.bedrock(bedrock);
        // Read at each placement, so a push that changes a model's random turn
        // or size reaches the next one without a restart.
        rigPlacement.variations(id -> pushedAll.modelVariation(id));
        rigPlacement.behaviours(id -> pushedAll.modelWorks(id));
        models = new ModelsImpl(animator, rigs, rigPlacement);

        emoteStore = new EmoteStore(getDataFolder());
        emoteStore.load(getLogger());
        if (emoteStore.loadedEmotes() > 0 || emoteStore.loadedGroups() > 0) {
            banner.ok("Emotes", Messages.get("console.general.emote-and-group-from-emotes",
                    "loaded-emotes", emoteStore.loadedEmotes(), "loaded-groups", emoteStore.loadedGroups()));
        }
        skinCache = new SkinCache(this);
        bakeOnJoin = getConfig().getBoolean("emotes.bake-on-join", true);
        skinCache.onNewSkin(player -> {
            offerOwnRig(player);
            rebakeSoon();
        });
        // A rig drawn from the player's own skin exists the moment their profile is read.
        skinCache.onSeen(player -> {
            if (ai.resourcepack.engine.core.emote.ProfileRigs.enabled()) {
                emoteStore.addProfileRig(SkinCache.keyOf(player.getUniqueId()));
            }
        });
        // A pushed screen's player heads are drawn from the same kept skins.
        overlays.faces(skinCache::face);
        // What a pushed pack holds that a command can name. Loaded here rather
        // than built on the first push, because a player is still wearing the
        // last one after a restart.
        pushed = new StudioContent(getDataFolder());
        // Read as the push it was: a server holding the token (the public
        // test server) never trusts one; see StudioRelay.trusts.
        pushed.load(getLogger(), getConfig().getString("sync.server-token", "").isBlank());
        if (!pushed.isEmpty()) {
            pushedPacks.arrived(pushed.snapshot());
        }
        // Dialogs need 1.21.6. Below it the definitions still load and still
        // list — a server owner should see the content they wrote and be told
        // why it does nothing, rather than watch a command fail.
        ai.resourcepack.engine.core.dialog.DialogDatapack dialogDatapack =
                new ai.resourcepack.engine.core.dialog.DialogDatapack(getLogger());
        // While starting, its one note is a line of the banner's report.
        dialogDatapack.notes(note -> {
            if (banner != null) {
                banner.ok("Dialogs", note);
            } else {
                getLogger().info(Messages.get("console.general.dialogs-rp-dialogs-lists-them", "note", note));
            }
        });
        dialogs = new ai.resourcepack.engine.core.dialog.DialogsImpl(
                dialogDatapack,
                compatibility.has(ai.resourcepack.engine.api.Feature.DIALOGS),
                // Each player's own dialog settings: what a Studio dialog's
                // bound switches and sliders show, and what /rp var sets.
                new ai.resourcepack.dialogruntime.DialogVariables(this),
                // What plugins publish for a player. The overlays' own store:
                // one set of values per player, printed by a HUD and a dialog.
                overlayRuntime);
        // The keys a backpack's and a player's dialog storage are kept under.
        dialogs.attach(this);
        // The icons a Studio dialog's picture can name by id (DialogIcons).
        dialogs.icons(icons);
        // An item's `dialog:` action opens one, and its slots can show the item.
        actionRunner.dialogs(dialogs);
        // The rig carrier, so anything whose model animates wears the rig
        // rather than one still display: a vehicle, and an emote carrying a
        // model only part of which moves. ONE of them, built here rather than
        // inside either — everything it needs (the store, the animator, the
        // placement handles) was assembled above, and a second copy would be a
        // second animator fighting over the same entities.
        RigCarrier rigCarrier = new RigCarrier(library, rigs, animator, models);
        // EmoteWording rather than nothing. Three things an emote has to say
        // happen to somebody who did not run the command — being pulled in, an
        // emote ending, and finding on join that the one you were in did not
        // survive a crash — and EmoteMessages' own doc says silence there
        // reads as a bug.
        emotes = new EmoteDirector(library, emoteStore, rigCarrier);
        // A hand-authored emote may carry one of the pack's own items as a
        // prop (a pair of skates on the shins); the director cannot make that
        // stack itself because how a model is put on an item is the item
        // service's version fork.
        EmoteDirector.propItems((id, part) -> {
            ItemStack stack = ContentId.parse(id).flatMap(items::create).orElse(null);
            if (stack != null && part != null) {
                // One part of an animated prop: the item wearing that part's
                // model, the same way a vehicle's rig parts are made.
                ContentId.parse(part).ifPresent(model -> items.wearModel(stack, model));
            }
            return stack;
        });
        seats = new Seats(this, compatibility);
        models.seats(seats);
        creatures = new CustomEntities(this, items,
                ai.resourcepack.engine.core.model.RigTags.forServer(compatibility, this), sounds);
        // A hurt model's red tint and a shooter's hidden bow are 1.21.4 item
        // calls; below it the flash is an outline and the engine shoots.
        creatures.modernItems(compatibility.has(ai.resourcepack.engine.api.Feature.ITEM_DEFINITIONS));
        // emotes() is a fresh facade each call and holds no state of its own —
        // it is a view of the director, which is what actually owns a session.
        // So handing one to VehicleRuntime is handing it the same director everything
        // else uses rather than a second emote system.
        vehicles = new VehicleRuntime(this, items, compatibility,
                rigCarrier, emotes(), sounds);
        // Driven through an item's custom_model_data colour, which is 1.21.4
        // API; an older server gets a runtime that places nothing.
        objectRuntime = new ai.resourcepack.engine.core.object.ObjectRuntime(this, objectCatalogue,
                compatibility.has(ai.resourcepack.engine.api.Feature.ITEM_DEFINITIONS)
                        ? new ai.resourcepack.engine.core.object.ObjectItems()
                        : null);
        getServer().getPluginManager().registerEvents(objectRuntime, this);
        getServer().getPluginManager().registerEvents(music, this);
        getServer().getPluginManager().registerEvents(scoreboards, this);
        getServer().getPluginManager().registerEvents(bossBars, this);
        // A Studio effect's sprites are only in the packs of the players
        // holding that push, so its displays are shown to them alone: the
        // same per-player lookup a pushed screen is answered by.
        vfxRuntime = new ai.resourcepack.engine.core.vfx.VfxRuntime(this, vfxCatalogue,
                compatibility.has(ai.resourcepack.engine.api.Feature.VFX),
                (player, id) -> pushedPacks.contentFor(player.getUniqueId(), distribution.serving(player.getUniqueId()))
                        .map(content -> content.vfx().containsKey(id)).orElse(false),
                // A loop's condition reads what an overlay's does: what a plugin
                // set for the player, the engine's own, then PlaceholderAPI.
                (player, name) -> ai.resourcepack.dialogruntime.Placeholders.lookup(player, name,
                        player == null ? Map.of() : overlayRuntime.values(player)));
        vfxRuntime.maxSprites(getConfig().getInt("vfx.max-sprites",
                ai.resourcepack.engine.core.vfx.VfxRuntime.DEFAULT_MAX_SPRITES));
        // A transition's glyph and shader are only in the pack it came in, so it
        // plays for the players holding that pack: the VFX's lookup.
        transitionRuntime = new ai.resourcepack.engine.core.transition.TransitionRuntime(this, transitionCatalogue,
                (player, id) -> pushedPacks.contentFor(player.getUniqueId(), distribution.serving(player.getUniqueId()))
                        .map(content -> content.transitions().containsKey(id)).orElse(false));
        getServer().getPluginManager().registerEvents(transitionRuntime, this);
        // After the vehicles exist, or the first call has nothing to configure.
        EngineOptions.seatOffset(getConfig(), seats, vehicles);
        // Before anything reads a plant's state: how many plants tripwire
        // holds depends on whether Paper freezes it. See BlockStates.
        BlockStates.tripwireFrozen(tripwireFrozen());
        blockStates = new BlockStates(getDataFolder());
        blockStates.load(getLogger());
        blocks = new CustomBlocks(this, items, blockStates, getLogger());
        blocks.actions(actionRunner);
        getServer().getPluginManager().registerEvents(blocks, this);
        // Waxed copper of a kind a shaped block took over stays the builder's.
        getServer().getPluginManager().registerEvents(
                new ai.resourcepack.engine.core.block.VanillaCopper(this, items, blocks), this);
        // And a real note block stays one, beside the custom blocks made of them.
        getServer().getPluginManager().registerEvents(
                new ai.resourcepack.engine.core.block.VanillaNoteBlocks(this, blocks, blockStates), this);
        // Crops and saplings: blocks with grow:, remembered in their chunks.
        blockGrowth = new ai.resourcepack.engine.core.block.BlockGrowth(this, blocks);
        getServer().getPluginManager().registerEvents(blockGrowth, this);
        blockGrowth.start();

        pools = new LiquidPools(getDataFolder());
        pools.load(getLogger());
        liquids = new Liquids(this, pools);
        liquidBiomes = new LiquidBiomes(getLogger(),
                compatibility.has(ai.resourcepack.engine.api.Feature.LIQUID_TINTING));
        placements = new ModelPlacementListener(this, items, seats, library, rigs, animator);
        modelAdjust = new ai.resourcepack.engine.core.model.ModelAdjust(this, library, animator, placements, id -> {
            ModelShape authored = placements.shapeOf(id);
            return authored.isEmpty() ? studioShapes.shapeOf(id) : authored;
        });
        placements.adjust(modelAdjust);
        // Barriers through every block a content folder piece's cubes fill
        // (`solid: shape`). A pushed Studio model's Players collide switch is
        // the rig listener's own PlacedBlocks; adjust rebuilds both.
        ai.resourcepack.engine.core.model.SolidCells solidCells =
                new ai.resourcepack.engine.core.model.SolidCells(this);
        placements.solidCells(solidCells);
        modelAdjust.afterChange(hitbox -> {
            placements.refreshSolid(hitbox);
            rigPlacement.refreshSolid(hitbox);
        });
        getServer().getPluginManager().registerEvents(solidCells, this);
        // Models.place(Location, ContentId, ...) puts these down for a plugin.
        models.authored(placements);
        placements.placements(models::handleFor);
        placements.bedrock(bedrock);
        placements.actions(actionRunner);
        // Containers. One service for everything that holds items, so a custom
        // block that grows a `storage:` later goes through the same save and
        // duplication rules as a placed cabinet does now.
        storages = new ai.resourcepack.engine.core.storage.Storages(this, sounds);
        placements.storages(storages);
        blocks.storages(storages);
        placements.overlays(overlays);
        blocks.machines(placements.furnaces(), placements.brewers());
        rigPlacement.machines(this, placements.furnaces(), placements.brewers());
        // A pushed model's Players collide, Light and Sit on it, read at each
        // placement, click and chunk load, so a push reaches the next of each.
        rigPlacement.extras(id -> {
            StudioContent.Placed placed = pushedAll.modelPlaced(id);
            return new ai.resourcepack.engine.core.model.RigPlacementListener.Extras(
                    placed.solid(), placed.light(), placed.seat());
        }, studioShapes::shapeOf, seats);
        placements.sounds(sounds);
        // A piece that is a jukebox asks this what a disc plays: a material
        // on every version, a data component from 1.21. See Discs.
        placements.discs(ai.resourcepack.engine.core.model.Discs.forServer(compatibility, sounds, getLogger()));
        // The loaded pieces that `grow:` into others. Filled from the world by
        // every load (see rebuild), so it is never the source of truth.
        growth = new ai.resourcepack.engine.core.model.ModelGrowth(this, placements);
        placements.growth(growth);
        // What a placed model is to a vehicle: whether it stops one, what it is
        // shaped like, and how big its own definition draws it.
        //
        // Wired once and never re-wired: every answer reads through to live
        // state — the content folder's is replaced on every reload, the pushed
        // flags on every sync, and the shapes come out of whichever pack is on
        // disk — so a second call after any of those would be a second copy of
        // an answer that had already changed itself.
        //
        // An id is one or the other and never both: a content folder writes
        // `mypack:chair` and a Studio push writes a bare slug, and each side
        // answers "not mine" for the other's — collidable, no shape, size 1 —
        // so the two compose without either knowing about the other.
        vehicles.modelCollision(new PlacedModels() {

            @Override
            public boolean stops(String id) {
                return placements.stopsVehicles(id) && pushedAll.modelStopsVehicles(id);
            }

            @Override
            public ModelShape shapeOf(String id) {
                ModelShape authored = placements.shapeOf(id);
                return authored.isEmpty() ? studioShapes.shapeOf(id) : authored;
            }

            @Override
            public double scaleOf(String id) {
                return placements.scaleOf(id);
            }
        });
        recipes = new Recipes(this, items, compatibility);
        // The action bar fades, so an overlay somebody is wearing has to be
        // re-sent. Started here rather than lazily on the first show: a loop
        // over an empty map costs nothing, and a lazy start is one more thing
        // that can fail to happen.
        overlayRuntime.period(getConfig().getLong("overlays.refresh-ticks",
                ai.resourcepack.engine.core.font.OverlayRuntime.DEFAULT_PERIOD_TICKS));
        overlayRuntime.triggerPeriod(getConfig().getLong("overlays.trigger-ticks",
                ai.resourcepack.engine.core.font.OverlayRuntime.DEFAULT_TRIGGER_TICKS));
        overlayRuntime.waitFor(player -> firstPacks.waiting(player.getUniqueId(), System.currentTimeMillis()));
        overlayRuntime.start(this);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(placements, this);
        getServer().getPluginManager().registerEvents(storages, this);
        getServer().getPluginManager().registerEvents(placements.furnaces(), this);
        getServer().getPluginManager().registerEvents(placements.brewers(), this);
        growth.start();
        getServer().getPluginManager().registerEvents(seats, this);
        // Separately, because the event it wants is in a different package on
        // older servers and so cannot be an annotated method. See Seats.
        seats.registerDismount(this);
        getServer().getPluginManager().registerEvents(creatures, this);
        skills = new ai.resourcepack.engine.core.skill.SkillRuntime(this,
                new ai.resourcepack.engine.core.skill.SkillRuntime.Host() {
                    @Override
                    public ai.resourcepack.engine.api.Mobs mobs() {
                        return creatures;
                    }

                    @Override
                    public ai.resourcepack.engine.api.Vfx vfx() {
                        return vfxRuntime;
                    }

                    @Override
                    public ai.resourcepack.engine.api.Sounds sounds() {
                        return sounds;
                    }

                    @Override
                    public ai.resourcepack.engine.api.Items items() {
                        return items;
                    }

                    @Override
                    public boolean tint(org.bukkit.entity.Entity entity, int rgb, long ticks) {
                        return creatures.tint(entity, rgb, ticks);
                    }

                    @Override
                    public int level(org.bukkit.entity.Entity entity) {
                        return creatures.level(entity);
                    }

                    @Override
                    public double levelPower(org.bukkit.entity.Entity entity) {
                        return creatures.idOf(entity).map(creatures::optionsOf)
                                .map(options -> options.levelPower(creatures.level(entity))).orElse(1.0);
                    }

                    @Override
                    public String faction(org.bukkit.entity.Entity entity) {
                        return creatures.factionOf(entity);
                    }

                    @Override
                    public java.util.Optional<org.bukkit.entity.Entity> spawn(org.bukkit.Location where,
                                                                             ContentId id, int level) {
                        return creatures.spawn(where, id, level);
                    }

                    @Override
                    public boolean boneVisible(org.bukkit.entity.Entity entity, String bone, boolean visible) {
                        return creatures.boneVisible(entity, bone, visible);
                    }

                    @Override
                    public boolean swapModel(org.bukkit.entity.Entity entity, ContentId model) {
                        return creatures.swapModel(entity, model);
                    }

                    @Override
                    public boolean defaultState(org.bukkit.entity.Entity entity,
                                                ai.resourcepack.engine.api.MobState state, String animation) {
                        return creatures.defaultState(entity, state, animation);
                    }
                });
        creatures.hooks(skills);
        mobSpawners = new ai.resourcepack.engine.core.entity.Spawners(this, creatures);
        getServer().getPluginManager().registerEvents(skills, this);
        // Smithing results and anvil recipes are decided in events; see
        // RecipeStations. Registered once, holding whatever the last load gave.
        getServer().getPluginManager().registerEvents(recipes.stations(), this);
        recipes.watchReloads();
        // /rp item menu's chest: cancels every click that would take from it
        // or put into it. See ItemMenu.
        itemMenu = new ai.resourcepack.engine.core.item.ItemMenu(this, items);
        getServer().getPluginManager().registerEvents(itemMenu, this);
        // A custom tomato on paper is paper to vanilla's recipes; see
        // VanillaRecipeGuard.
        recipes.allowVanillaRecipes(getConfig().getBoolean("items.vanilla-recipes", false));
        for (Listener guard : recipes.vanillaGuards()) {
            getServer().getPluginManager().registerEvents(guard, this);
        }
        getServer().getPluginManager().registerEvents(vehicles, this);
        // The control arm is a listener of its own on the click fallback and
        // has nothing to handle on the Paper one. Registered either way, so
        // nothing here has to know which arm it got.
        getServer().getPluginManager().registerEvents(vehicles.controls(), this);
        // Separately, for the same reason Seats does it: the dismount event
        // is in a different package on older servers, so it cannot be an
        // annotated method without failing the whole registration.
        vehicles.registerDismount(this);
        vehicles.start();
        objectRuntime.start();
        vfxRuntime.start();
        liquids.start();
        // 3D armour. Only where a set's art can be named (a string
        // custom_model_data, 1.21.4) — below that the loop never starts and
        // the command says why, rather than dressing people in blank paper.
        armor3dItems = new ai.resourcepack.engine.core.armor3d.Armor3dItems(this, compatibility);
        armor3dWardrobe = new ai.resourcepack.engine.core.armor3d.Wardrobe(armor3dItems);
        wornArmour = new ai.resourcepack.engine.core.armor3d.WornArmour(this, compatibility, armor3dItems,
                armor3dSets::all, compatibility.has(ai.resourcepack.engine.api.Feature.ITEM_STRING_TAGS),
                ai.resourcepack.engine.core.armor3d.ClientProtocols.forServer(new ProtocolResolver(getLogger())));
        getServer().getPluginManager().registerEvents(wornArmour, this);
        cosmetics = new ai.resourcepack.engine.core.cosmetic.Cosmetics(this);
        cosmetics.replace(authoredCosmetics);
        getServer().getPluginManager().registerEvents(cosmetics, this);
        wornArmour.cosmetics(cosmetics::setsOn);
        if (compatibility.has(ai.resourcepack.engine.api.Feature.ITEM_STRING_TAGS)) {
            ai.resourcepack.engine.core.armor3d.Armor3dItems dresser = armor3dItems;
            items.armor3d((meta, item, typed, slot) -> {
                String written = typed.contains(":") ? typed : item.namespace() + ":" + typed;
                ai.resourcepack.engine.core.armor3d.Armor3dSet set = armor3dSets.find(written);
                if (set == null) {
                    return Messages.get("console.general.armor3d-there-is-no-3d", "value", written);
                }
                ai.resourcepack.engine.core.armor3d.Armor3dSet.Piece piece =
                        ai.resourcepack.engine.core.armor3d.Armor3dSet.Piece.forArmor(slot)
                                .orElse(ai.resourcepack.engine.core.armor3d.Armor3dSet.Piece.BOOTS);
                // Not Optional.map: a null from it is an empty Optional, which
                // reported "has no boots" for every piece it had just dressed.
                java.util.Optional<ai.resourcepack.engine.core.armor3d.Armor3dSet.Worn> worn = set.piece(piece);
                if (worn.isEmpty()) {
                    return Messages.get("console.general.armor3d-has-no",
                            "value", written, "piece", piece.wire());
                }
                dresser.dress(meta, set, worn.get(), armourOwnLooks.contains(item));
                return null;
            });
        }
        // A page the client turned to by itself is only heard of through the next
        // command clicked on it, and a click on a picture sounds only if we play
        // it: see DialogClicks.
        if (dialogs != null) {
            getServer().getPluginManager().registerEvents(
                    new ai.resourcepack.engine.core.dialog.DialogClicks(dialogs, this::dialogClickSound), this);
        }
        wornArmour.start();
        getServer().getPluginManager().registerEvents(
                new ItemListener(this, items, actionRunner,
                        new LiquidBuckets(liquids, pools, liquidBiomes, getLogger())), this);
        if (oldItems != null) {
            getServer().getPluginManager().registerEvents(new OldItemListener(this, oldItems,
                    () -> getConfig().getBoolean("items.convert-old-items", true)), this);
        }
        // Off unless a server asks for it: a plugin that starts rewriting
        // what people type in chat the moment it is installed is a plugin
        // somebody has to find the setting for in a hurry.
        chatIcons = new ChatIcons(this, icons, () -> getConfig().getBoolean("chat.icons", false));
        getServer().getPluginManager().registerEvents(chatIcons, this);
        // Players already online (a /reload, PlugMan) get theirs now; anybody
        // later gets them as they join.
        chatIcons.offerAll();
        // On by default, unlike icons: nothing happens until somebody with
        // a permission types <fx:...>, which nobody types by accident.
        getServer().getPluginManager().registerEvents(
                new ai.resourcepack.engine.core.textfx.ChatTextEffects(textEffects,
                        () -> getConfig().getBoolean("chat.text-effects", true)), this);
        // The client and the relay each need the other: the client dispatches
        // to the relay, the relay answers down the client. Nothing fires until
        // open() below, so the lambdas can read a field set on the next line.
        sync = new SyncClient(
                getConfig().getString("sync.url", "wss://sync.resourcepack.ai/connect"),
                getConfig().getString("sync.server-token", ""),
                getLogger(),
                (code, payload) -> studio.onPush(code, payload),
                (code, payload) -> studio.onGive(code, payload),
                (code, payload) -> studio.onSkin(code, payload),
                (code, payload) -> studio.onTell(code, payload),
                // Who holds which code, kept so a restart relinks them rather
                // than ending everybody's sync. See SyncClient.
                getDataFolder().toPath().resolve("sync-claims.txt"));
        Path pushOutput = getDataFolder().toPath().resolve("output");
        // The pack a previous run was pushed is still the pack this server is
        // serving, and the models standing in its world are still that pack's —
        // so the shapes have to come back on a restart rather than waiting for
        // somebody to press Sync again.
        studioShapes.loadExisting(pushOutput.resolve(StudioPush.BUNDLE + ".zip"));
        studio = new StudioRelay(this, sync, group, rigs, emoteStore, pushed, skins,
                pushOutput,
                pack -> {
                    // Before the host, so nothing can be served off a pack the
                    // shapes have not been pointed at.
                    studioShapes.usePack(pack.file());
                    packHost.register(pack);
                }, this::pushTo);
        studio.onContent(this::registerPushedContent);
        studio.onPacks(pushedPacks);
        studio.onBedrock(bedrock);
        boundModels = new BoundModels(library, items, rigs, animator);
        boundModels.bedrock(bedrock);
        models.bound(boundModels);
        creatures.bound(boundModels);
        // Where a mob's name goes: its model's top, off the content folder's
        // files or, for a pushed mob, off the pack Studio pushed.
        creatures.modelTops(info -> info.carrier().isPresent()
                ? studioShapes.shapeOf(info.carrier().get()).height()
                : info.model().map(model -> (double) mobModelTops.getOrDefault(model, 0f)).orElse(0.0));
        invites = new EmoteInvites(this, emotes());
        // Optional, and the only place PlaceholderAPI is named. A server
        // without it loads this plugin exactly as before.
        // All four go through `optional`, which is what keeps a server that
        // has none of them from ever loading their classes. See its note.
        if (optional("PlaceholderAPI",
                () -> Placeholders.register(this, registry, emotes(), items, icons, seats, sessions, group,
                        (player, name) -> dialogs.variables() == null ? java.util.Optional.empty() : dialogs.variables().get(player, name),
                        rankTagWearers,
                        () -> creatures.ids().size()))) {
            hooks.add("PlaceholderAPI");
        }
        if (optional("WorldGuard", () -> WorldGuardHook.listen(this))) {
            hooks.add("WorldGuard");
        }
        // Every protection plugin, through the block events they all hear; see ProtectionCheck.
        ai.resourcepack.engine.core.hook.ProtectionCheck.listen(this);
        if (optional("Citizens", () -> CitizensTrait.register(this, boundModels))) {
            // So a bind on an NPC survives it being despawned and respawned,
            // which Citizens does on every chunk unload and restart.
            boundModels.remembersWith(CitizensTrait::remember);
            hooks.add("Citizens");
        }
        if (optional("MythicMobs", () -> MythicHook.register(this, boundModels))) {
            hooks.add("MythicMobs");
        }
        // The handle an event carries, wired both ways at startup exactly as
        // the library does it.
        animator.placements(models::handleFor);
        rigPlacement.placements(models::handleFor);
        getServer().getPluginManager().registerEvents(rigPlacement, this);
        getServer().getPluginManager().registerEvents(
                new BoneListener(animator.bones(), seats, models::at), this);
        // Its EntitiesLoadEvent handler is what tracks a rig whose chunk loads
        // after startup and reaps orphaned parts as they load. It was
        // registered by user-plugin and the registration did not survive the
        // move to a standalone jar, so until 0.2.51 a rig out of a chunk loaded
        // later stood still and orphans were only ever reaped at startup.
        getServer().getPluginManager().registerEvents(animator, this);
        animator.start();
        creatures.start();
        skills.start();
        mobSpawners.start();

        getServer().getPluginManager().registerEvents(emotes, this);
        emotes.start();
        // Player rigs a plugin owns (a cutscene's actors): the emote store's rigs,
        // posed without a player behind them. See Puppets.
        puppets = new ai.resourcepack.engine.core.emote.PuppetRuntime(this, emoteStore, skinCache,
                () -> getConfig().getBoolean("emotes.rigs", true)
                        && compatibility.has(ai.resourcepack.engine.api.Feature.BAKED_EMOTE_RIGS),
                this::reloadRigs);
        getServer().getPluginManager().registerEvents(puppets, this);
        puppets.start();
        getServer().getPluginManager().registerEvents(distribution, this);
        distribution.start();
        // WHO MAY BE SHOWN A PUSHED OVERLAY, AND WHICH VERSION OF IT.
        //
        // Its picture is a glyph that only exists in a Studio pack, so drawing
        // one for somebody who has not got that pack is a row of missing-glyph
        // boxes over their hotbar. And the pushed manifest outlives the push —
        // it is saved and reloaded — so one sync used to hand every player who
        // ever joined afterwards an overlay they could not see.
        //
        // And not "anybody holding a Studio pack" either, which is what this
        // asked until 2026-10-03: on a server where several people sync, the
        // last push's always-on shader object went up on every screen that held
        // ANY pushed pack (or the published one), and the person who pushed
        // before them lost their own dialogs. So each player is looked up in
        // the push they hold — or, holding none, in the pack this server
        // publishes if they were served it, which is the "the server publishes
        // it for everyone" case. See PushedPacks.
        java.util.function.Function<org.bukkit.entity.Player, Optional<StudioContent>> theirs = player -> {
            if (pushedPacks.published(distribution.publishedPackId())) {
                Tasks.global(this, this::registerPushedContent);
            }
            return pushedPacks.contentFor(player.getUniqueId(), distribution.serving(player.getUniqueId()));
        };
        overlays.pushedView(new Overlays.PushedView() {

            @Override
            public Optional<OverlayInfo> screen(Player viewer, ContentId id) {
                return theirs.apply(viewer).map(content -> content.screens().get(id));
            }

            @Override
            public Optional<OverlayInfo> hud(Player viewer, ContentId id) {
                return theirs.apply(viewer).map(content -> content.huds().get(id));
            }
        });
        // A pushed dialog's picture is a glyph in the pushed pack, so the same
        // rule applies one screen further on.
        dialogs.pushedView((viewer, id) -> theirs.apply(viewer).map(content -> content.dialogs().get(id)));
        // A trusted server holds the socket open from startup: it announces
        // who is online rather than waiting for somebody to type a code, and
        // an announcement down a socket that is not there is nothing at all.
        // The socket reopens itself when lost, and every open re-announces
        // whoever is here, so a /reload or a reconnect leaves nobody unseen.
        sync.whenOpen(() -> {
            announceEveryone();
            relinkEveryone();
        });
        sync.onDropped(this::syncEnded);
        if (sync.announcesPresence() && !sync.open()) {
            getLogger().warning(Messages.get("console.general.could-not-reach-studio-so"));
        }
        // Codes a previous run held are claimed back once the socket is up,
        // each as its player joins. Off this thread: a Studio that is down
        // must not hold up the server's start.
        sync.resume();

        startHost();
        Tasks.globalTimer(this, this::checkBundles, BUNDLE_CHECK_TICKS, BUNDLE_CHECK_TICKS);
        registerCommands();
        rebuild(getServer().getConsoleSender());
        // The first tick comes after every plugin has enabled.
        Tasks.global(this, () -> ticking = true);

        // A random id every thirty seconds and nothing else, so we know how
        // many servers run this. See Heartbeat for exactly what goes.
        if (getConfig().getBoolean("telemetry.enabled", true)) {
            heartbeat = new ai.resourcepack.engine.core.telemetry.Heartbeat(this,
                    getConfig().getString("telemetry.url", "https://studio.resourcepack.ai"));
            heartbeat.start();
        }

        updates.start();

        if (!hooks.isEmpty()) {
            banner.ok("Hooks", String.join(", ", hooks));
        }
        banner.print();
        banner = null;
    }

    /**
     * Says something about the start: in the startup banner's report while
     * onEnable runs, and as a plain log line after (a /rp reload, a rebuild).
     */
    private void startup(String key, String text) {
        if (banner != null) {
            banner.ok(key, text);
        } else {
            getLogger().info(text);
        }
    }

    /**
     * What a click on a dialog's picture sounds like when the dialog does not
     * say: {@code dialogs.click-sound}, {@code click-volume} and {@code
     * click-pitch} in config.yml, blank for none. A sound that is not an event
     * name is the game's click.
     */
    private ai.resourcepack.engine.api.DialogInfo.ClickSound dialogClickSound() {
        ai.resourcepack.engine.api.DialogInfo.ClickSound game = ai.resourcepack.engine.api.DialogInfo.ClickSound.GAME;
        ai.resourcepack.engine.api.DialogInfo.ClickSound read = ai.resourcepack.engine.api.DialogInfo.ClickSound.of(
                getConfig().getString("dialogs.click-sound", game.sound()),
                getConfig().getDouble("dialogs.click-volume", game.volume()),
                getConfig().getDouble("dialogs.click-pitch", game.pitch()));
        return read == null ? game : read;
    }

    /**
     * Hands every command to {@link EngineCommand}.
     *
     * <p>After {@link #startHost()}, because two of the areas need the pack host
     * and the delivery it makes. The areas take the services they use and
     * nothing else; what they cannot be given is this plugin's own lifecycle,
     * which arrives as the four callbacks below.
     */
    private void registerCommands() {
        liquidCommands = new LiquidCommands(liquids, pools, liquidBiomes, getLogger());
        // Editing in a browser. The sessions object exists whatever the config
        // says — it holds nothing until a command opens one — and the switch is
        // handed to the command area, so a server that has turned it off gets
        // the setting's name back rather than an unknown command.
        boolean editing = getConfig().getBoolean("edit.enabled", true);
        edits = new EditSessions(this, getDataFolder().toPath().resolve("content"),
                getConfig().getString("edit.url", "https://studio.resourcepack.ai"),
                this::reloadContent);
        if (editing) {
            edits.start();
        }
        EngineCommand commands = new EngineCommand(registry, () -> built,
                new ContentCommands(items, () -> built, packHost, recipes, () -> recipeIds,
                        this::reloadContent, this::sendPack, itemMenu::open,
                        oldItems == null ? null : new OldItemSweep(this, oldItems)),
                new ModelCommands(placements, models, creatures, boundModels, items, blocks, blockStates,
                        mobSpawners),
                new InterfaceCommands(sounds, icons, overlays, overlayRuntime, dialogs),
                new EmoteCommands(emotes, invites),
                new SyncCommands(getServer(), sync, group, distribution,
                        this::announceMembers, this::unpush, id -> bedrock.isBedrock(id)),
                liquidCommands,
                new VehicleCommands(vehicles),
                new ai.resourcepack.engine.core.command.ObjectCommands(objectRuntime),
                new EditCommands(edits, registry, items, vehicles, dialogs, editing,
                        getConfig().getString("edit.url", "https://studio.resourcepack.ai"),
                        distribution::boundPackId),
                new ai.resourcepack.engine.core.command.Armor3dCommands(armor3dSets, armor3dWardrobe,
                        wornArmour, compatibility.has(ai.resourcepack.engine.api.Feature.ITEM_STRING_TAGS)
                                ? null
                                : Messages.get("console.general.3d-armour-needs-minecraft-1")),
                new ai.resourcepack.engine.core.command.CosmeticCommands(cosmetics, wornArmour,
                        compatibility.has(ai.resourcepack.engine.api.Feature.ITEM_STRING_TAGS)
                                ? null
                                : Messages.get("console.general.cosmetics-need-minecraft-1-21")),
                new ai.resourcepack.engine.core.command.TextEffectCommands(textEffects),
                new ai.resourcepack.engine.core.command.VfxCommands(vfxCatalogue, vfxRuntime),
                new ai.resourcepack.engine.core.command.TransitionCommands(transitionRuntime),
                new ai.resourcepack.engine.core.command.MusicCommands(music),
                new ai.resourcepack.engine.core.command.ScoreboardCommands(scoreboards),
                new ai.resourcepack.engine.core.command.BossBarCommands(bossBars),
                new ai.resourcepack.engine.core.command.AdjustCommands(modelAdjust));

        // /emote is optional. A server that wants everything under /rp —
        // because /emote collides with something it already has, or because it
        // simply does not want a second command — turns it off and loses
        // nothing: /rp emote is the same code.
        //
        // /emotereply is NOT optional and is deliberately left out of this.
        // Nobody types it: it is what an invitation's [accept] and [deny]
        // buttons run, so withdrawing it would leave an invited player unable
        // to accept OR decline being pulled into an emote. Same reasoning as
        // the note in plugin.yml about it carrying no permission.
        boolean players = getConfig().getBoolean("emotes.player-commands", true);

        for (String name : List.of("rpengine", "emote", "emotereply")) {
            PluginCommand registered = getCommand(name);
            if (registered == null) {
                // plugin.yml and this list disagreeing is a packaging mistake,
                // and a silent one: the command simply does nothing in game.
                getLogger().warning(Messages.get("console.general.plugin-yml-declares-no", "name", name));
                continue;
            }
            if (!players && name.equals("emote")) {
                CommandWithdrawal.withdraw(this, registered);
                continue;
            }
            registered.setExecutor(commands);
            registered.setTabCompleter(commands);
        }
    }

    /**
     * {@code /rp reload}: config.yml as well as the content.
     *
     * <p>Reloading the content but not the settings is the sort of half-reload
     * that has somebody restarting the server anyway and wondering why the
     * command exists.
     */
    private void reloadContent(CommandSender to) {
        reloadConfig();
        ai.resourcepack.engine.core.config.MessagesFile.load(getDataFolder().toPath(), problem -> {
            getLogger().warning(problem);
            if (to instanceof Player) {
                EngineCommand.say(to, problem);
            }
        });
        EngineOptions.chatStyle(getConfig());
        EngineOptions.emotes(getConfig(), compatibility, this);
        EngineOptions.seatOffset(getConfig(), seats, vehicles);
        recipes.allowVanillaRecipes(getConfig().getBoolean("items.vanilla-recipes", false));
        readBundles();
        readSendSettings();
        if (vfxRuntime != null) {
            vfxRuntime.maxSprites(getConfig().getInt("vfx.max-sprites",
                    ai.resourcepack.engine.core.vfx.VfxRuntime.DEFAULT_MAX_SPRITES));
        }
        rebuild(to);
    }

    /**
     * Puts a pushed pack's named content into the registry, and into the
     * catalogues the commands read.
     *
     * <p>Merged over the content folder's own rather than replacing it: a
     * server has its own sounds and screens, and a pack under test does not
     * take them away. The two cannot collide, because {@code studio} is a
     * namespace the folder loader is not allowed to hand out twice.
     */
    /**
     * The Studio content manifests of the content folder's resource packs,
     * handed to {@link #pushedPacks} as everybody's: their art is in the pack
     * the engine builds, so every player who has that pack can be shown them.
     * They are registered with the pushed content, under {@code studio:}, so
     * a shader object from a dropped-in export is {@code /rp shader
     * studio:<id>} exactly as a synced one is.
     */
    private void readFolderStudioContent(Path content, CommandSender to) {
        List<StudioContent> found = new ArrayList<>();
        List<Path> roots = new ArrayList<>();
        for (Map.Entry<String, Path> entry
                : PlainPack.studioManifests(content, StudioContent.IN_PACK).entrySet()) {
            roots.add(entry.getValue().getParent());
            String where = entry.getKey() + "/" + StudioContent.IN_PACK;
            try {
                StudioContent read = StudioContent.read(Files.readString(entry.getValue()), where, getLogger());
                if (read != null && !read.isEmpty()) {
                    found.add(read);
                    getLogger().info(Messages.get("console.general.studio-pack-shader-object-s",
                            "key", entry.getKey(), "huds", read.huds().size(), "dialogs", read.dialogs().size(),
                            "screens", read.screens().size(), "sounds", read.sounds().size(),
                            "icons", read.icons().size()));
                }
            } catch (IOException e) {
                report(to, "content", List.of(ai.resourcepack.engine.api.Diagnostic.warning(where,
                        Messages.get("console.general.could-not-be-read", "error", e.getMessage()))));
            }
        }
        pushedPacks.local(found);
        // Their models' shapes, for a solid one and for vehicles.
        studioShapes.useFolders(roots);
    }

    /**
     * A vehicle's sounds play from its chassis, and a stereo file cannot: the
     * game plays it flat, at full volume, to everybody in range. Said once
     * per vehicle and sound, because the fix is re-exporting the file as mono.
     */
    private static List<ai.resourcepack.engine.api.Diagnostic> stereoVehicleSounds(
            java.util.Collection<ai.resourcepack.engine.api.VehicleInfo> vehicles, Map<ContentId, SoundInfo> known) {
        List<ai.resourcepack.engine.api.Diagnostic> out = new java.util.ArrayList<>();
        for (ai.resourcepack.engine.api.VehicleInfo vehicle : vehicles) {
            for (String name : new java.util.TreeSet<>(vehicle.sounds().values())) {
                ContentId.parse(name).map(known::get).filter(SoundInfo::stereo).ifPresent(sound ->
                        out.add(ai.resourcepack.engine.api.Diagnostic.warning(vehicle.id().toString(),
                                Messages.get("console.general.stereo-file-so-it-will",
                                        "name", name))));
            }
        }
        return out;
    }

    private void registerPushedContent() {
        if (pushed == null) {
            return;
        }
        // Every push still in use, not only the last: somebody else pressing
        // Sync used to take a player's own screens and dialogs out of the
        // catalogue while they were still wearing the pack they came in.
        StudioContent all = StudioContent.union(pushedPacks.live());
        pushedAll.release();
        pushedAll = all;
        // Models already standing take up a changed Players collide or Light.
        if (rigPlacement != null) {
            ai.resourcepack.engine.core.Regions.global(this, rigPlacement::refreshExtras);
        }
        // A Tooltip an item names may have arrived or gone with them.
        items.tooltipsChanged();
        all.register(registry, getLogger());

        Map<ContentId, SoundInfo> allSounds =
                new LinkedHashMap<>(authoredSounds);
        allSounds.putAll(all.sounds());
        sounds.replace(allSounds);

        Map<ContentId, OverlayInfo> allScreens =
                new LinkedHashMap<>(authoredScreens);
        allScreens.putAll(all.screens());
        Map<ContentId, OverlayInfo> allHuds =
                new LinkedHashMap<>(authoredHuds);
        allHuds.putAll(all.huds());
        overlays.replace(allScreens, allHuds);
        overlays.replaceHeads(pushed.screenHeads());

        Map<ContentId, ai.resourcepack.engine.api.DialogInfo> allDialogs =
                new LinkedHashMap<>(authoredDialogs);
        allDialogs.putAll(all.dialogs());
        // Rewrites the datapack with both halves, which is the only way a
        // pushed dialog can exist at all — see DialogDatapack.
        dialogs.replace(allDialogs);

        Map<ContentId, ai.resourcepack.engine.api.VehicleInfo> allVehicles =
                new LinkedHashMap<>(authoredVehicles);
        allVehicles.putAll(all.vehicles());
        vehicles.replace(allVehicles);
        creatures.replace(withPushedMobs());
        replaceSkills();
        replaceIcons();
        // A vehicle already parked from a previous push of the same pack gets
        // its seats and its model back the moment its definition returns.
        // Without this, re-syncing leaves a chassis in the world that the
        // catalogue no longer knows how to dress until its chunk reloads.
        vehicles.adoptLoaded();
        if (objectRuntime != null) {
            objectRuntime.start();
        }
    }

    /**
     * The icon catalogue: the content folder's, and every live push's under
     * {@code studio:}. A pushed icon is drawn by the pack it came in, so this
     * only makes it listable and typeable ({@code :studio:heart:}); the engine
     * never builds one into its own pack, nor into its Bedrock pack.
     */
    private void replaceIcons() {
        Map<ContentId, ai.resourcepack.engine.api.IconInfo> all = new LinkedHashMap<>(authoredIcons);
        pushedAll.icons().forEach(all::putIfAbsent);
        icons.replace(all);
        if (chatIcons != null) {
            // New icons, the setting or permissions may have changed: what
            // chat suggests follows them.
            chatIcons.offerAll();
        }
    }

    /**
     * A colour for each of the content folder's text effects, the one it had
     * before where it had one, and the catalogue told. Avoids the colours
     * Studio's live effects are drawn in, so the two sets never share one.
     */
    private Map<ContentId, Integer> assignTextEffects(
            ai.resourcepack.engine.core.textfx.TextEffectDefinitions.Result parsed, Set<String> extras, CommandSender to) {
        ai.resourcepack.engine.core.textfx.TextEffectShaders shaders =
                ai.resourcepack.engine.core.textfx.TextEffectShaders.get();
        Set<Integer> studio = new java.util.HashSet<>();
        for (ai.resourcepack.engine.api.TextEffectInfo effect : pushedAll.textEffects().values()) {
            for (int i = 0; i < shaders.maxEffects(); i++) {
                if (shaders.color(i).equalsIgnoreCase(effect.color())) {
                    studio.add(i);
                }
            }
        }
        Map<ContentId, Integer> indices = textEffectIds.assign(parsed.effects().keySet(), studio, extras);
        textEffectIds.save(getLogger());
        Map<ContentId, ai.resourcepack.engine.api.TextEffectInfo> named = new LinkedHashMap<>();
        for (ai.resourcepack.engine.core.textfx.TextEffectDefinitions.Authored effect : parsed.effects().values()) {
            Integer index = indices.get(effect.id());
            if (index == null) {
                EngineCommand.say(to, Messages.get("commands.general.text-effects-was-left-out",
                        "id", effect.id(), "max-effects", shaders.maxEffects()));
                continue;
            }
            named.put(effect.id(), new ai.resourcepack.engine.api.TextEffectInfo(effect.id(), effect.name(),
                    shaders.color(index), ai.resourcepack.engine.api.TextEffectInfo.Source.CONTENT,
                    effect.preset().orElse(null)));
        }
        textEffects.replaceAuthored(named);
        return indices;
    }

    /**
     * One file out of the content folder, as text, or null.
     *
     * <p>For the {@code json:} door on a dialog — the escape hatch that lets
     * somebody ship a dialog this engine has never heard the fields of. The
     * path is resolved inside the content root and checked to still be inside
     * it, because it comes out of a YAML file somebody wrote and {@code ../}
     * is a thing people type.
     */
    private static String readContentFile(Path content, String name) {
        try {
            Path root = content.toRealPath();
            Path file = root.resolve(name).normalize();
            if (!file.startsWith(root) || !java.nio.file.Files.isRegularFile(file)) {
                return null;
            }
            return new String(java.nio.file.Files.readAllBytes(file), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * Reads the chat palette out of the config.
     *
     * <p>Here rather than inside {@link ChatStyle} because that class is free
     * of Bukkit — it turns hex into section signs and nothing else, which is
     * what lets it be tested without a server.
     */
    /**
     * Teaches the animator about the rigs in the content folder.
     *
     * <p>A hand-authored model with keyframes in it is placed and played by
     * exactly the machinery a pushed one is — the only difference is where
     * the rig came from, and by the time it reaches the store there is no
     * difference left at all. Until this existed a {@code .bbmodel}'s
     * animations were carried into the pack and played by nothing, which is
     * the one place studio was the contract rather than a content source.
     */
    private void registerAuthoredRigs(java.util.Map<String, ModelRigs.Rig> found) {
        if (rigs == null) {
            return;
        }
        MergeResult merged = rigs.updateFromJson(ModelRigs.manifest(AUTHORED_RIGS, found).toString());
        if (!merged.ok()) {
            getLogger().warning(Messages.get("console.general.content-rigs", "error", merged.error()));
        }
    }

    /**
     * Works out what this server can do, says what it cannot, and refuses to
     * run at all below the floor.
     *
     * <p>The refusal is the easy half. The half worth care is the reporting:
     * everything below the newest version runs with something reduced, and a
     * reduction nobody was told about looks exactly like a bug in the pack.
     * So the report is printed at startup, unprompted, and it names the
     * version each missing thing would need.
     *
     * @return whether the engine can run here at all
     */
    private boolean resolveCompatibility() {
        String raw = Compatibility.readServerVersion();
        Optional<McVersion> parsed = McVersion.parse(raw);
        if (!parsed.isPresent()) {
            // Not a guess: every decision downstream is version-shaped, and
            // picking a version for a server that reported something
            // unreadable would silently put it in a mode nobody chose.
            getLogger().severe(Messages.get("console.general.could-not-read-this-servers", "value", raw));
            return false;
        }

        // The config value is an override rather than the source. It exists
        // for one case: a Minecraft released after this jar, whose format the
        // table cannot know. Absent is the normal state.
        Integer configured = getConfig().isSet("pack.format")
                ? getConfig().getInt("pack.format")
                : null;
        compatibility = Compatibility.of(parsed.get(), configured);

        if (!compatibility.supported()) {
            getLogger().severe(Messages.get("console.general.rp-engine-needs-minecraft-or",
                    "oldest-supported", McVersion.OLDEST_SUPPORTED, "version", compatibility.version()));
            return false;
        }

        List<String> reduced = compatibility.report();
        for (String line : reduced) {
            getLogger().info(line);
        }
        if (banner != null) {
            banner.ok("Minecraft", reduced.isEmpty()
                    ? compatibility.version().toString()
                    : Messages.get("console.general.with-some-features-reduced-listed",
                            "version", compatibility.version()));
        }
        return true;
    }

    /**
     * Reloads the content folder and rebuilds every bundle, as {@code /rp
     * reload} does — for a plugin that has just put content of its own into
     * the folder. See API.md, "Shipping a content folder in your jar".
     *
     * <p>Main thread only, and not cheap: every pack is rebuilt and re-sent
     * to everybody online. Call it once, after your files are in place, not
     * per file.
     *
     * <p>The content (items, models, dialogs, everything the API answers) is
     * replaced before this returns. Once the server is running, the packs are
     * then built off the main thread and sent when they are ready, and
     * {@link ContentLoadEvent} fires at that point; from an onEnable, before
     * the first tick, all of it happens before this returns.
     */
    public void reload() {
        reloadContent(getServer().getConsoleSender());
    }

    /**
     * Whether a rebuild is already booked, so a rush of joins costs one.
     */
    private boolean rebaking;

    /**
     * How long after a rebuild another one waits, in milliseconds.
     *
     * <p>Not a delay before the FIRST one - that fires at once, because a
     * player who joined alone should not stand about as a default skin
     * waiting out a window that exists for crowds. This is the window after
     * it: anybody who arrives while that rebuild is running, or in the few
     * seconds after it, is covered by a single follow-up instead of costing a
     * rebuild each. A server filling up at the start of an evening therefore
     * pays two, not twenty, and the person who walked in on their own pays
     * nothing at all.
     *
     * <p><b>Wall-clock time, not the world's.</b> It was measured with the
     * first world's {@code getFullTime}, which is its time of day and stands
     * still wherever {@code doDaylightCycle} is off - a lobby, typically, and
     * the test server's - so after the first rebake the window never closed
     * and every later one waited the whole five seconds.
     */
    private static final long REBAKE_COOLDOWN_MS = 5_000L;

    /** {@code emotes.bake-on-join}. See {@link #rebakeSoon}. */
    private volatile boolean bakeOnJoin = true;
    private boolean warnedRigSkins;

    /** When the last rebuild for a new skin ran, epoch milliseconds. See {@link #rebakeSoon}. */
    private long lastRebake = Long.MIN_VALUE / 2;

    /**
     * Rebuilds the packs shortly, because somebody is here whose rig is not in
     * them.
     *
     * <p><strong>A player's rig is pack content.</strong> It is a model per
     * bone wearing their skin, so a player the server has never seen has no
     * rig to wear until the pack is built again and the clients have it - and
     * until then they ride, sit and dance as the shared default, which is the
     * "why is my friend Steve" everybody asks the first time. Waiting for a
     * reload was the honest answer and a bad one: the first thing a new player
     * does is the thing they see it on.
     *
     * <p>Delayed and coalesced rather than immediate: a server filling up at
     * the start of an evening would otherwise rebuild once per arrival, and
     * the rebuild is the expensive half. One booking covers everybody who
     * turns up while it is pending.
     *
     * <p><strong>The new build is not pushed onto anybody who already has a
     * working pack.</strong> The rig is baked into the default bundle, so every
     * rebake is a new build of it for every player online, and re-sending it
     * reloaded every client on the server each time a stranger walked in -
     * which on a busy server was every few minutes, and was reported as
     * "everybody's pack reloads when somebody joins". It goes to whoever joins
     * from now on, and to anybody here the next time they are sent a pack
     * anyway (a push, {@code /rp push}, coming back). The one exception is a
     * player whose download has not finished: the rebuild has just replaced
     * the file their URL pointed at, so they are sent the new build rather
     * than left with a failure. See {@link PackDelivery#resendUnfinished}.
     *
     * <p>{@code emotes.bake-on-join: false} turns it off for a server that
     * would rather choose its own moment - a big pack, a busy lobby - and
     * {@code /rp reload} still bakes whatever has arrived since.
     */
    private void rebakeSoon() {
        if (!bakeOnJoin || rebaking || !isEnabled()) {
            return;
        }
        long since = System.currentTimeMillis() - lastRebake;
        // NEXT TICK rather than this instant: this is reached from inside the
        // join, and rebuilding every pack on the server halfway through
        // somebody's PlayerJoinEvent is a reentrancy nobody wants. One tick is
        // fifty milliseconds and reads as immediate.
        long wait = since >= REBAKE_COOLDOWN_MS ? 1L : Math.max(1L, (REBAKE_COOLDOWN_MS - since + 49) / 50);
        rebaking = true;
        long booked = System.currentTimeMillis();
        Tasks.globalLater(this, () -> rebakeWhenQuiet(booked), wait);
    }

    /** The longest a rebuild for a new skin waits for downloads to finish before running anyway. */
    private static final long REBAKE_QUIET_LIMIT_MS = 30_000L;

    /**
     * Runs the rebuild {@link #rebakeSoon} booked, once nobody is mid-download.
     *
     * <p>A rebuild replaces the file every download in flight is reading, so
     * the player it was booked FOR - who joined a moment ago and is usually
     * still downloading - would have that download fail and be sent the whole
     * new build again: two loading screens for one join. Their own rig is
     * already in front of them (see {@link #offerOwnRig}), and the rebuild is
     * only for whoever joins next, so it can wait a few seconds. Not for
     * ever: a client that never answers would hold it off indefinitely.
     */
    private void rebakeWhenQuiet(long booked) {
        if (!isEnabled()) {
            rebaking = false;
            return;
        }
        if (System.currentTimeMillis() - booked < REBAKE_QUIET_LIMIT_MS) {
            for (Player player : getServer().getOnlinePlayers()) {
                if (holdingPacks.contains(player.getUniqueId()) || delivery.loads().waiting(player.getUniqueId())) {
                    Tasks.globalLater(this, () -> rebakeWhenQuiet(booked), 20L);
                    return;
                }
            }
        }
        rebaking = false;
        lastRebake = System.currentTimeMillis();
        if (rigsApart()) {
            // Only the rigs changed, and they are a pack of their own: the
            // server's bundle is not touched, so nobody's copy of it goes stale.
            rebuildRigs(false);
            return;
        }
        // The content only, not config.yml as well: a skin arriving is not
        // somebody asking for their edited settings to take effect.
        // Its finish re-sends only the downloads it cut short.
        rebuild(getServer().getConsoleSender(), ContentLoadEvent.Cause.RELOAD, false);
    }

    /**
     * Whether the emote rigs are served as a pack of their own on top of the
     * server's bundle, rather than baked into it.
     *
     * <p>They are wherever a client can hold more than one pack (1.20.3+) and
     * this server serves its own packs. A rig is a copy of a player's skin, so
     * inside the bundle every newcomer changed the bundle's SHA-1 and the next
     * send was the whole bundle again; apart, the bundle stays byte-identical
     * and only the small rigs pack is rebuilt. With one pack slot there is
     * nowhere to put a second pack, and with hosting off the owner publishes
     * the bundle zip themselves, so in both cases the rigs stay inside it.
     */
    private boolean rigsApart() {
        return delivery != null && delivery.stacks() && packHost != null && packHost.running();
    }

    /**
     * Rebakes the rigs from every skin the server has kept and rebuilds the
     * rigs pack, without touching the content or the server's bundle.
     *
     * <p>Only where the rigs are apart; anywhere else they are inside the
     * bundle, and the caller rebuilds that instead.
     *
     * @param resend whether everybody online is sent the new rigs. False for
     *               the automatic rebake after a join, which only re-sends to
     *               a player whose download of the old rigs pack had not
     *               finished - see {@link #rebakeSoon}
     */
    private void rebuildRigs(boolean resend) {
        RigAssets rigAssets = bakeRigs();
        publishRigs(rigAssets, true);
        getLogger().info(rigPack == null
                ? Messages.get("console.general.rebuilt-the-emote-rigs-pack", "count", rigAssets.count())
                : Messages.get("console.general.rebuilt-the-emote-rigs-pack-rig",
                        "count", rigAssets.count(), "hash", rigPack.sha1().substring(0, 8)));
        getServer().getPluginManager().callEvent(packs.rebuilt());
        for (Player player : getServer().getOnlinePlayers()) {
            if (resend) {
                delivery.apply(player, desiredFor(player));
            } else {
                delivery.resendUnfinished(player, RigAssets.BUNDLE, desiredFor(player));
            }
        }
        getServer().getPluginManager().callEvent(
                new ai.resourcepack.engine.api.event.RigPackBuildEvent(rigAssets.count(), rigPack != null, true));
    }

    /**
     * Rebakes the emote rigs and sends everybody online the result.
     *
     * <p>For a plugin that needs every player to see every other player's own
     * skin on their rig now, rather than whenever each is next sent a pack: a
     * minigame dressing its players in emotes, say. Where the rigs are a pack
     * of their own (1.20.3+, with the engine serving its packs) only that
     * small pack is rebuilt and re-sent, and the server's bundle - which the
     * clients keep cached - is not touched; content is not reloaded and no
     * {@link ContentLoadEvent} fires, a
     * {@link ai.resourcepack.engine.api.event.RigPackBuildEvent} does. Anywhere
     * else the rigs are inside the bundle and this is {@link #reload()}.
     *
     * <p>Main thread only. Each client that receives the new rigs reloads its
     * resources, so call it when that is wanted, not on a timer.
     */
    public void reloadRigs() {
        if (!rigsApart()) {
            reload();
            return;
        }
        rebuildRigs(true);
    }

    /**
     * Bakes every kept skin into rigs and hands them to the emote store, on
     * any server new enough to name an item model; see RigAssets.
     */
    /**
     * Whether a player's emote rig is a copy of their skin in the pack, which
     * a client only has once it has loaded a pack built after they joined.
     * False when rigs are drawn from each player's own skin
     * ({@code emotes.rig-skins: player}): then everybody's rig is there for
     * everybody from the moment they join, and nothing waits on a pack.
     */
    public boolean rigSkinsInPack() {
        return !ai.resourcepack.engine.core.emote.ProfileRigs.enabled();
    }

    private RigAssets bakeRigs() {
        boolean rigsOn = getConfig().getBoolean("emotes.rigs", true)
                && compatibility.has(ai.resourcepack.engine.api.Feature.BAKED_EMOTE_RIGS);
        boolean fromPlayers = "player".equalsIgnoreCase(getConfig().getString("emotes.rig-skins", "pack"));
        boolean drawable = ai.resourcepack.engine.core.emote.ProfileRigs.supports(compatibility.packFormat());
        if (rigsOn && fromPlayers && !drawable && !warnedRigSkins) {
            warnedRigSkins = true;
            getLogger().warning(Messages.get("console.general.emotes-rig-skins-is-player"));
        }
        ai.resourcepack.engine.core.emote.ProfileRigs.enable(rigsOn && fromPlayers && drawable);
        RigAssets rigAssets = RigAssets.bake(skinCache, rigsOn);
        emoteStore.setNativeRigs(rigAssets.players());
        currentRigs = rigAssets;
        // Somebody whose own rig pack was keeping them company until now
        // still wears their rig: it is in the build, under the same names.
        for (UUID owner : List.copyOf(ownRigs.keySet())) {
            Player online = getServer().getPlayer(owner);
            if (online == null) {
                dropOwnRig(owner);
            } else if (!rigAssets.has(SkinCache.keyOf(owner))) {
                RigAssets.Self self = rigAssets.self(skinCache, owner);
                if (self != null) {
                    emoteStore.addNativeRig(self.key(), self.rig());
                }
            }
        }
        return rigAssets;
    }

    /**
     * Writes and serves the rigs pack, or stops serving one when the rigs went
     * into the bundle instead (or nothing was baked).
     */
    private void publishRigs(RigAssets rigAssets, boolean apart) {
        BuiltPack written = null;
        if (apart) {
            try {
                written = rigAssets.writePack(
                        getDataFolder().toPath().resolve("output").resolve("rigs").resolve(RigAssets.BUNDLE + ".zip"),
                        compatibility.packFormat(),
                        getConfig().getString("pack.description", "RP Engine") + " - emote rigs");
            } catch (IOException e) {
                getLogger().warning(Messages.get("console.general.could-not-write-the-emote", "error", e.getMessage()));
            }
        }
        rigPack = written;
        if (written != null) {
            packHost.register(written);
        } else if (packHost != null) {
            packHost.unregister(RigAssets.BUNDLE);
        }
    }

    /**
     * Lets one player see their own rig now, rather than after the rebuild
     * their skin has just booked reaches them.
     *
     * <p>A rig is pack content and the pack is shared, so the rebuild that
     * bakes a newcomer's skin is only ever sent to whoever joins next - sending
     * it to everybody online reloads everybody online. That left the newcomer
     * themselves riding and dancing as Steve until they rejoined, which is the
     * first thing anybody notices. So THEY get a small pack of their own, on top
     * of the build they hold: their sheet, their models, and the shared bone
     * definitions with their case added (see RigAssets.self). Everybody else
     * sees them as Steve until their own next pack, which the definitions'
     * fallback makes a Steve rather than a missing model.
     *
     * <p>Stacked on THIS build and no other, and only while this build lacks
     * them: once a rebuild has baked their skin, {@link #desiredFor} stops
     * asking for it, because the next pack they are sent has it already.
     */
    private void offerOwnRig(Player player) {
        if (stale(player)) {
            // A session that has ended, reached through a fetch or timer it
            // booked. Its player is back (isOnline() asks by UUID, so says
            // yes) and their new session books its own; acting for the old
            // object would send packs down a dead connection.
            return;
        }
        if (player == null || !player.isOnline() || currentRigs == null || defaultBundle.isEmpty()
                || !packHost.running() || !delivery.stacks() || bedrock.isBedrock(player.getUniqueId())) {
            releasePacks(player);
            return;
        }
        RigAssets.Self self = currentRigs.self(skinCache, player.getUniqueId());
        BuiltPack pack = self == null ? null : writeOwnRig(self);
        if (pack != null) {
            packHost.register(pack);
            ownRigs.put(player.getUniqueId(), pack);
            emoteStore.addNativeRig(self.key(), self.rig());
        }
        if (!releasePacks(player) && pack != null
                && (sendOnJoin || !sessions.held(player.getUniqueId()).isEmpty())) {
            delivery.apply(player, desiredFor(player));
        }
    }

    /** Where a player's own rig pack is written, beside the bundles but never mistaken for one. */
    private Path ownRigFolder() {
        return getDataFolder().toPath().resolve("output").resolve("rigs");
    }

    private BuiltPack writeOwnRig(RigAssets.Self self) {
        try {
            return RigAssets.write(self.files(), "rig-" + self.key(), ownRigFolder().resolve(self.key() + ".zip"),
                    compatibility.packFormat(), "RP Engine - your rig");
        } catch (IOException e) {
            getLogger().warning(Messages.get("console.general.could-not-write-a-rig",
                    "key", self.key(), "error", e.getMessage()));
            return null;
        }
    }

    /**
     * Sends a player held at join their packs.
     *
     * @return whether they were being held, and so have now been sent them
     */
    private boolean releasePacks(Player player) {
        // A stale session must not take the hold its successor is under: the
        // join-wait timer and the skin fetch both outlive a quit, and a
        // rejoin inside those two seconds had its hold released into the old
        // connection, leaving the new one with no pack at all.
        if (player == null || stale(player) || !holdingPacks.contains(player.getUniqueId())) {
            return false;
        }
        if (awaitingOthers.contains(player.getUniqueId())) {
            // Still waiting for another plugin's pack; releaseForOthers sends.
            heldOnlyForOthers.add(player.getUniqueId());
            return true;
        }
        if (awaitingProxy.contains(player.getUniqueId())) {
            // Still finding out whether RPE Proxy carries them; waitForProxy releases.
            return true;
        }
        Long notBefore = sendNotBefore.get(player.getUniqueId());
        if (notBefore != null && System.currentTimeMillis() < notBefore) {
            // send.delay has not run out; its own timer releases them.
            return true;
        }
        sendNotBefore.remove(player.getUniqueId());
        holdingPacks.remove(player.getUniqueId());
        if (player.isOnline()) {
            delivery.apply(player, desiredFor(player));
        }
        return true;
    }

    /**
     * The longest a join waits for another plugin's pack before sending ours
     * anyway: three seconds. Where a shader of ours shares a name with another
     * plugin's, ours have to be above theirs, and a plugin that sends with
     * {@code setResourcePack} (BetterHud) takes every pack off the player
     * first. Sending ours after theirs is one loading screen; sending ours
     * first is ours wiped and sent again. A plugin slower than this gets the
     * second, from {@link #keepOursOnTop}.
     */
    private static final long OTHERS_WAIT_TICKS = 60L;

    /** Ends a join's wait for the other plugins' packs, sending ours if nothing else holds them. */
    private void releaseForOthers(Player player) {
        if (player == null || stale(player) || !awaitingOthers.remove(player.getUniqueId())) {
            return;
        }
        if (heldOnlyForOthers.remove(player.getUniqueId()) && holdingPacks.remove(player.getUniqueId())
                && player.isOnline()) {
            delivery.apply(player, desiredFor(player));
        }
    }

    /**
     * Whether this is a Player object from a session that has ended while
     * somebody with the same UUID is online now. {@code isOnline()} cannot
     * tell: it asks the server by UUID, so the old object answers yes.
     */
    private boolean stale(Player player) {
        if (player == null) {
            return false;
        }
        Player current = getServer().getPlayer(player.getUniqueId());
        return current != null && current != player;
    }

    /** Drops a player's own rig pack: they left, or the build they would stack it on has them now. */
    private void dropOwnRig(UUID player) {
        BuiltPack pack = ownRigs.remove(player);
        if (pack == null) {
            return;
        }
        packHost.unregister(pack.bundle());
        try {
            Files.deleteIfExists(pack.file());
        } catch (IOException ignored) {
            // A few kilobytes left in output/rigs, overwritten if they come back.
        }
    }

    /** {@code /rp push}: forget what they are holding and send it again. */
    private void sendPack(Player player) {
        sessions.forget(player.getUniqueId());
        EngineCommand.say(player, delivery.apply(player, desiredFor(player))
                ? Messages.get("commands.general.sent")
                : Messages.get("commands.general.nothing-to-send"));
    }

    /**
     * Every custom mob: the content folder's and every push still held, the
     * push winning an id they share, exactly as vehicles are merged.
     */
    private Map<ContentId, ai.resourcepack.engine.api.EntityInfo> withPushedMobs() {
        Map<ContentId, ai.resourcepack.engine.api.EntityInfo> all = new LinkedHashMap<>(authoredEntities);
        if (pushedAll != null) {
            all.putAll(pushedAll.mobs());
        }
        return all;
    }

    /**
     * Every mob's skills: the content folder's and every push still held,
     * read by one loader, the push winning a mob id they share as the mobs
     * themselves do. A pushed line that cannot run is said in the console.
     */
    private void replaceSkills() {
        if (skills == null || authoredSkills == null) {
            return;
        }
        Map<ContentId, List<String>> lines = new LinkedHashMap<>();
        Map<ContentId, String> stances = new LinkedHashMap<>();
        Map<String, Map<String, Object>> metaskills = new LinkedHashMap<>();
        if (pushedAll != null) {
            ai.resourcepack.engine.core.skill.SkillDefinitions.Names names = skills.names();
            List<String> refused = new ArrayList<>();
            pushedAll.mobSkills().forEach((id, pushedSkills) -> {
                // A stranger's push is held to what a stranger may run; see
                // SkillDefinitions.strangerRefusal and StudioRelay.trusts.
                boolean trusted = pushedSkills.trusted();
                lines.put(id, trusted ? pushedSkills.lines()
                        : strangerLines(pushedSkills.lines(), false, names, id.toString(), refused));
                if (pushedSkills.stance() != null) {
                    stances.put(id, pushedSkills.stance());
                }
                pushedSkills.metaskills().forEach((name, body) -> {
                    if (trusted) {
                        metaskills.put(name, body);
                        return;
                    }
                    Map<String, Object> held = new LinkedHashMap<>(body);
                    for (String key : List.of("Skills", "Conditions", "TargetConditions")) {
                        if (body.get(key) instanceof List<?> written) {
                            List<String> all = new ArrayList<>();
                            written.forEach(entry -> all.add(String.valueOf(entry)));
                            held.put(key, strangerLines(all, !key.equals("Skills"), names, "studio:" + name, refused));
                        }
                    }
                    metaskills.put(name, held);
                });
            });
            if (!refused.isEmpty()) {
                getLogger().warning(refused.size() > 5
                        ? Messages.get("console.general.left-out-pushed-skill-line",
                                "count", refused.size(),
                                "permission", ai.resourcepack.engine.core.sync.StudioRelay.CONSOLE_PERMISSION,
                                "lines", String.join("; ", refused.subList(0, Math.min(5, refused.size()))))
                        : Messages.get("console.general.left-out-pushed-skill-line-s",
                                "count", refused.size(),
                                "permission", ai.resourcepack.engine.core.sync.StudioRelay.CONSOLE_PERMISSION,
                                "lines", String.join("; ", refused.subList(0, Math.min(5, refused.size())))));
            }
            // A pushed mob with no skills still replaces an authored one's.
            pushedAll.mobs().keySet().forEach(id -> lines.putIfAbsent(id, List.of()));
        }
        ai.resourcepack.engine.core.skill.SkillDefinitions.Result all =
                ai.resourcepack.engine.core.skill.SkillDefinitions.withPushed(authoredSkills, "studio", lines, stances,
                        metaskills, Messages.get("console.general.studio-push"), skills.names());
        List<ai.resourcepack.engine.api.Diagnostic> pushedProblems =
                all.diagnostics().subList(authoredSkills.diagnostics().size(), all.diagnostics().size());
        report(getServer().getConsoleSender(), Messages.get("console.general.pushed-skills"), pushedProblems);
        skills.replace(all);
    }

    /** {@code written} without the lines a stranger may not run, each refusal said in {@code refused}. */
    private static List<String> strangerLines(List<String> written, boolean conditions,
                                              ai.resourcepack.engine.core.skill.SkillDefinitions.Names names,
                                              String where, List<String> refused) {
        List<String> kept = new ArrayList<>();
        for (String line : written) {
            String why = ai.resourcepack.engine.core.skill.SkillDefinitions.strangerRefusal(line, conditions, names);
            if (why == null) {
                kept.add(line);
            } else {
                refused.add(where + ": " + why);
            }
        }
        return kept;
    }

    /** The custom mobs this server holds: spawn one, animate one, make an egg. */
    public ai.resourcepack.engine.api.Mobs mobs() {
        return creatures;
    }

    /** Custom mobs' skills: register a mechanic, a condition or a targeter; cast a metaskill. */
    public ai.resourcepack.engine.api.MobSkills skills() {
        return skills;
    }

    /** The studio models this server holds, and the rigs standing in its worlds. */
    public Models models() {
        return models;
    }

    /** Player rigs with nobody behind them, for a plugin to stand up and pose. Since 0.2.92. */
    public ai.resourcepack.engine.api.Puppets puppets() {
        return puppets;
    }

    /** The emotes this server holds. */
    public Emotes emotes() {
        return new EmotesImpl(emotes, emoteStore);
    }

    /** The vehicles this server holds, and the ones standing in its worlds. */
    public ai.resourcepack.engine.api.Vehicles vehicles() {
        return new ai.resourcepack.engine.core.vehicle.VehiclesImpl(vehicles);
    }

    /** The text effects this server can name: colours that make text drawn in them move, burn or shine. */
    public ai.resourcepack.engine.api.TextEffects textEffects() {
        return textEffects;
    }

    /** The VFX this server can play, and playing them. */
    public ai.resourcepack.engine.api.Vfx vfx() {
        return vfxRuntime;
    }

    /** The transitions this server can play, and playing them: cover a screen, do something, uncover it. */
    public ai.resourcepack.engine.api.Transitions transitions() {
        return transitionRuntime;
    }

    /** The 3D shader objects this server holds, and the ones standing in its worlds. */
    public ai.resourcepack.engine.api.ShaderObjects shaderObjects() {
        return new ai.resourcepack.engine.core.object.ShaderObjectsImpl(objectRuntime);
    }

    /** The cosmetics this server holds (hats, backpacks, wings), and putting them on people. */
    public ai.resourcepack.engine.api.Cosmetics cosmetics() {
        return new ai.resourcepack.engine.core.cosmetic.CosmeticsImpl(cosmetics,
                compatibility != null && compatibility.has(ai.resourcepack.engine.api.Feature.ITEM_STRING_TAGS));
    }

    /** The 3D armour sets this server holds, and putting them on people. */
    public ai.resourcepack.engine.api.Armor armor() {
        return new ai.resourcepack.engine.core.armor3d.ArmorImpl(armor3dSets, armor3dItems, armor3dWardrobe,
                compatibility != null && armor3dItems != null
                        && compatibility.has(ai.resourcepack.engine.api.Feature.ITEM_STRING_TAGS));
    }

    @Override
    public void onDisable() {
        packSquash.shutdown();
        // Folia disables plugins only as the server stops, after every region
        // has stopped ticking, and from a thread that owns none of them: an
        // entity cannot be removed there at all (Folia throws from inside its
        // own entity tracking). Everything below that only takes away what
        // this plugin spawned non-persistent is therefore skipped there — it
        // goes with the server regardless — and anything that still writes to
        // the world is guarded, so one refusal cannot cost the steps after it.
        boolean worldStopped = Regions.folia();
        ai.resourcepack.engine.core.textfx.TextEffectCatalogue.uninstall();
        IconsImpl.uninstall();
        music.shutdown();
        scoreboards.shutdown();
        bossBars.shutdown();
        if (heartbeat != null) {
            heartbeat.stop();
        }
        if (updates != null) {
            updates.stop();
        }
        if (dialogs != null) {
            // The commands dialogs are opened with (/shop) were put into the
            // server's command map by hand, so they come out by hand: a reload
            // would otherwise leave each one calling a disabled plugin.
            dialogs.detach();
        }
        if (blockGrowth != null) {
            blockGrowth.stop();
        }
        if (objectRuntime != null) {
            guarded("3D objects", objectRuntime::stop);
        }
        if (vfxRuntime != null && !worldStopped) {
            vfxRuntime.stop();
        }
        if (transitionRuntime != null) {
            transitionRuntime.stopAll();
        }
        if (vehicles != null && !worldStopped) {
            vehicles.stop();
        }
        // The redraw loop goes with the plugin, and so does who was wearing
        // what: an overlay is held in memory rather than on the player, so
        // there is nothing to persist and nothing to leak.
        overlayRuntime.stop();
        if (edits != null) {
            // The watch loop goes with the plugin, and each open session is
            // told so its storage is released now rather than at its own
            // expiry. Nothing on disk is touched: an edit that was never sent
            // was never going to be.
            edits.stop();
        }
        if (invites != null) {
            // An invitation nobody can answer is worse than none: the task
            // that would have expired it goes with the plugin.
            invites.clear();
        }
        if (emotes != null && !worldStopped) {
            // Everybody mid-emote is put back before the plugin goes, or they
            // stay invisible with a rig standing where they were. (On Folia,
            // where that cannot happen here, they are put back as they next
            // join: see EmoteDirector.restoreIfStranded.)
            emotes.stop();
        }
        if (puppets != null) {
            puppets.stop(worldStopped);
        }
        if (emoteStore != null) {
            emoteStore.save(getLogger());
        }
        if (wornArmour != null && !worldStopped) {
            // Every display off every body. None of them is persistent, so a
            // crash leaves nothing behind either; this is so a /reload does not
            // leave a second suit standing beside the first for a tick.
            wornArmour.stop();
        }
        if (pushed != null) {
            pushed.save(getLogger());
        }
        if (liquids != null) {
            liquids.stop();
        }
        if (pools != null) {
            pools.save(getLogger());
        }
        if (storages != null) {
            // Every open container is written back and closed while the
            // entities it is written onto still exist: onDisable runs before
            // the server saves its worlds, so this lands in the save.
            guarded("containers", storages::closeAll);
        }
        if (placements != null) {
            // Every furnace written back the same way, cooking state and all.
            guarded("furnaces", placements.furnaces()::closeAll);
            guarded(Messages.get("console.general.brewing-stands"), placements.brewers()::closeAll);
        }
        if (growth != null) {
            growth.stop();
        }
        if (placements != null) {
            // Pending door-shuts. A piece left open stays open over a restart
            // and is booked again when its chunk loads.
            placements.stop();
        }
        if (seats != null && !worldStopped) {
            // Everybody gets up before the plugin goes. A marker stand is not
            // persistent, so one left behind would survive until its chunk
            // unloaded — long enough to be a bug report.
            seats.clear();
        }
        if (vehicles != null && !worldStopped) {
            // Same reasoning, one level up: everybody gets out, and every
            // derived part goes. The chassis stays — it is the parked vehicle,
            // and it is the only thing here that is meant to survive.
            vehicles.clear();
        }
        if (distribution != null) {
            distribution.shutdown();
        }
        if (bedrock instanceof GeyserBridge) {
            // Unsubscribes from Geyser's event bus. Without it a reload leaves
            // a dead listener wired to a live bus.
            ((GeyserBridge) bedrock).shutdown();
        }
        if (creatures != null) {
            creatures.stop();
        }
        if (skills != null) {
            skills.stop();
        }
        if (mobSpawners != null) {
            mobSpawners.stop();
        }
        if (animator != null) {
            animator.stop();
        }
        if (rigs != null) {
            rigs.save(getLogger());
        }
        // Recipes live in the server's registry rather than ours, so leaving
        // them behind would outlast the plugin that made them.
        if (recipes != null) {
            recipes.clear();
        }
        if (studio != null) {
            // Pushes still downloading are abandoned: there is nobody left to
            // hand them to.
            studio.close();
        }
        if (sync != null) {
            sync.close();
        }
        if (packHost != null) {
            packHost.stop();
        }
    }

    /** One step of {@link #onDisable} that touches the world, which a refusal must not cut short. */
    private void guarded(String what, Runnable step) {
        try {
            step.run();
        } catch (RuntimeException e) {
            getLogger().warning(Messages.get("console.general.could-not-tidy-up-while", "what", what, "error", e));
        }
    }

    /** What this server holds. The supported way in for another plugin. */
    public ContentRegistry registry() {
        return registry;
    }

    /**
     * The way a third-party plugin puts content of its own into this server.
     *
     * <p>Separate from {@link #registry()} because reading what a server holds
     * and adding to it are different privileges, and the great majority of
     * callers only want the first. Claim a namespace, define into the handle,
     * and release it when your plugin disables — see {@link Namespace}.
     */
    public ContentRegistration registration() {
        return registry;
    }

    /** The icons this server holds, and the way to put one into text. */
    public Icons icons() {
        return icons;
    }

    /**
     * The overlays this server holds, and how to put one on somebody's screen.
     *
     * <p>See {@link ai.resourcepack.engine.api.Overlays} — in particular that
     * showing one is a thing a player WEARS rather than a message sent, and
     * that a live value can drive an overlay's text and never its shapes.
     */
    public ai.resourcepack.engine.api.Overlays overlays() {
        return overlayApi;
    }

    /**
     * The dialogs this server holds, how to open one, and the values it prints.
     *
     * <p>See {@link ai.resourcepack.engine.api.Dialogs} — in particular that a
     * dialog needs Minecraft 1.21.6, and that the values a plugin publishes for
     * a player are one set shared with {@link #overlays()}.
     */
    public ai.resourcepack.engine.api.Dialogs dialogs() {
        return dialogs;
    }

    /**
     * The custom blocks this server holds: which one stands somewhere, putting
     * one down, changing the state it is in.
     */
    public ai.resourcepack.engine.api.Blocks blocks() {
        return blocks.api();
    }

    /** The custom liquids this server holds, and which one a place or a player is in. */
    public ai.resourcepack.engine.api.Liquids liquids() {
        return liquids.api();
    }

    /** Background music: playlists of the pack's sounds, by place or on request. */
    public ai.resourcepack.engine.api.Music music() {
        return music;
    }

    /** Scoreboards: the sidebar each player is shown, with the pack's own panel behind it. */
    public ai.resourcepack.engine.api.Scoreboards scoreboards() {
        return scoreboards;
    }

    /** Boss bars: the lines of text at the top of each player's screen. */
    public ai.resourcepack.engine.api.BossBars bossBars() {
        return bossBars;
    }

    /** The custom sounds this server holds. */
    public Sounds sounds() {
        return sounds;
    }

    /** The custom items this server holds. */
    public Items items() {
        return items;
    }

    /** The packs this server builds, and which players already have them from another plugin's pack. */
    public ai.resourcepack.engine.api.Packs packs() {
        return packs;
    }

    /** What host.public-address says when nobody has changed it. */
    private static final String DEFAULT_PUBLIC_ADDRESS = "http://127.0.0.1:8181";
    /** How often uploaded packs are touched to keep them on the pack host: every six hours. */
    private static final long PACK_REFRESH_TICKS = 20L * 60 * 60 * 6;

    /** The send: section and the prompt, which /rp reload reads again (all but send.before-join). */
    private void readSendSettings() {
        sendOnJoin = getConfig().getBoolean("send.on-join", true);
        sendOnReload = getConfig().getBoolean("send.on-reload", true);
        sendDelayTicks = Math.max(0L, getConfig().getLong("send.delay", 0L));
        if (delivery != null) {
            delivery.prompt(getConfig().getString("prompt.message", ""), getConfig().getBoolean("prompt.force", false));
        }
    }

    /** pack.packsquash, read at every build so /rp reload takes a change. */
    private ai.resourcepack.engine.core.pack.PackSquash.Settings packSquashSettings() {
        Path folder = getDataFolder().toPath();
        return new ai.resourcepack.engine.core.pack.PackSquash.Settings(
                getConfig().getBoolean("pack.packsquash.enabled", false),
                folder.resolve(getConfig().getString("pack.packsquash.executable", "packsquash/packsquash")),
                folder.resolve(getConfig().getString("pack.packsquash.options", "packsquash/packsquash.toml")));
    }

    /** How often each player's extra bundles are looked at again, for a permission given or taken: a second. */
    private static final long BUNDLE_CHECK_TICKS = 20L;

    /** {@code default-bundle} and {@code bundles:}, which /rp reload reads again. */
    private void readBundles() {
        defaultBundle = getConfig().getString("default-bundle", "");
        if (defaultBundle.isEmpty()) {
            // Meant by somebody who sends packs themselves, and a mystery to
            // somebody whose config.yml has merely lost the line.
            getLogger().info(Messages.get("console.hosting.default-bundle-is-empty"));
        }
        BundleRules rules = BundleRules.read(getConfig().getConfigurationSection("bundles"), defaultBundle,
                getLogger()::warning);
        if (!rules.isEmpty() && !compatibility.has(ai.resourcepack.engine.api.Feature.PACK_STACKING)) {
            // One pack slot: the extra would take the shared pack off.
            getLogger().warning(Messages.get("console.hosting.bundle-rules-need-stacking",
                    "since", ai.resourcepack.engine.api.Feature.PACK_STACKING.since()));
            rules = BundleRules.NONE;
        }
        bundleRules = rules;
        registerBundlePermissions();
    }

    /**
     * Declares the permissions {@code bundles:} asks for, defaulting to nobody,
     * where no plugin has declared them: an undeclared node is granted to every
     * op, who would then hold every bundle there is.
     */
    private void registerBundlePermissions() {
        org.bukkit.plugin.PluginManager manager = getServer().getPluginManager();
        java.util.Set<String> wanted = bundleRules.permissions();
        for (String node : wanted) {
            if (manager.getPermission(node) == null) {
                manager.addPermission(new org.bukkit.permissions.Permission(node,
                        org.bukkit.permissions.PermissionDefault.FALSE));
                bundleNodes.add(node);
            }
        }
        bundleNodes.removeIf(node -> {
            if (wanted.contains(node)) {
                return false;
            }
            manager.removePermission(node);
            return true;
        });
    }

    /** The bundles stacked in order, bottom first, or empty when players only ever hold the one. */
    private List<String> bundleStack() {
        BundleRules rules = bundleRules;
        if (rules.isEmpty()) {
            return List.of();
        }
        List<String> stack = new ArrayList<>();
        if (!defaultBundle.isEmpty()) {
            stack.add(defaultBundle);
        }
        stack.addAll(rules.bundles());
        return stack;
    }

    /** The extra bundles {@code player} gets where they are now. Null is somebody still connecting. */
    private List<String> extrasFor(Player player) {
        return player == null ? bundleRules.wanted(null, null)
                : bundleRules.wanted(player.getWorld().getName(), player::hasPermission);
    }

    /** Looks at everybody's extra bundles again. A world change is also seen at once, by its event. */
    private void checkBundles() {
        if (bundleRules.isEmpty()) {
            return;
        }
        for (Player player : getServer().getOnlinePlayers()) {
            Tasks.on(this, player, () -> checkBundles(player));
        }
    }

    /** Sends {@code player} the difference, when the extra bundles they should hold are not the ones they were sent. */
    private void checkBundles(Player player) {
        UUID id = player.getUniqueId();
        // Nothing before the join's own send, which reads the rules itself, and
        // nothing to somebody this server was told not to send packs to.
        if (delivery == null || !player.isOnline() || stale(player) || holdingPacks.contains(id)
                || !(sendOnJoin || !sessions.held(id).isEmpty())
                || extrasFor(player).equals(extraBundles.get(id))) {
            return;
        }
        delivery.apply(player, desiredFor(player));
    }

    @EventHandler
    public void onChangedWorld(org.bukkit.event.player.PlayerChangedWorldEvent event) {
        if (!bundleRules.isEmpty()) {
            checkBundles(event.getPlayer());
        }
    }

    private void startHost() {
        readBundles();
        String address = getConfig().getString("host.public-address", DEFAULT_PUBLIC_ADDRESS);
        PackHost.Mode mode = hostMode();
        PackUploader uploader = new PackUploader(
                getConfig().getString("host.upload-url", PackUploader.HOST),
                "RPEngine/" + getDescription().getVersion(), UPLOAD_RETRY_MILLIS);
        packHost = PackHost.create(mode, address, uploader, runnable -> {
            // A finished upload's follow-up, onto the server thread; nothing to
            // follow up once the plugin is going away.
            if (isEnabled()) {
                Tasks.global(this, runnable);
            }
        }, getLogger());
        packHost.keepBuildsIn(getDataFolder().toPath().resolve("output").resolve("serving"));
        LoginAddresses addresses = new LoginAddresses(getServer()::getPlayer, getServer().getPort());
        if (LoginAddresses.needsLoginEvent()) {
            getServer().getPluginManager().registerEvents(addresses, this);
        }
        packHost.playerAddresses(addresses);
        boolean proxied = behindProxy();
        packHost.gamePortReachable(!proxied);
        delivery = new PackDelivery(sessions, packHost,
                getConfig().getString("prompt.message", ""),
                getConfig().getBoolean("prompt.force", false),
                PackSending.forServer(compatibility), getLogger());
        readSendSettings();
        // Read at startup: the plugin channel is registered once.
        if (getConfig().getBoolean("proxy.enabled", false)) {
            proxyBridge = new ai.resourcepack.engine.core.serve.ProxyBridge(this, delivery.loads(), getLogger());
            proxyBridge.register();
            proxyBridge.identity(packSquash::sourceOf);
            delivery.proxy(proxyBridge);
            startup("Proxy", Messages.get("console.general.packs-go-through-rpe-proxy"));
        }
        // Read here and only here: the listener is registered once.
        if (getConfig().getBoolean("send.before-join", false) && mode != PackHost.Mode.NONE
                && proxyBridge != null) {
            getLogger().warning(Messages.get("console.general.send-before-join-is-ignored"));
        } else if (getConfig().getBoolean("send.before-join", false) && mode != PackHost.Mode.NONE) {
            boolean hooked = delivery.stacks() && PaperPreJoin.register(this, new PaperPreJoin.Source() {
                @Override
                public List<PackDelivery.PreJoin> plan(UUID player) {
                    if (!isEnabled() || bedrock.isBedrock(player) || proxyBridge != null) {
                        return List.of();
                    }
                    if (distribution != null) {
                        distribution.connecting(player);
                    }
                    return delivery.preJoinPlan(player, heldElsewhere.without(player, desiredFor(null)));
                }

                @Override
                public void done(UUID player, List<PackDelivery.PreJoin> sent, Map<UUID, String> statuses) {
                    delivery.preJoined(player, sent, statuses);
                    // The bottom of the stack is the server's own pack, which the published one is inside.
                    if (distribution != null && !sent.isEmpty()) {
                        distribution.answeredBeforeJoin(player, sent.get(0).pack().bundle(),
                                statuses.get(sent.get(0).pack().uuid()));
                    }
                }

                @Override
                public String prompt() {
                    return delivery.prompt();
                }

                @Override
                public boolean force() {
                    return delivery.force();
                }
            });
            if (hooked) {
                startup("Sending", Messages.get("console.general.before-join-send-before-join"));
            } else {
                getLogger().warning(Messages.get("console.general.send-before-join-needs-paper"));
            }
        }
        // So our other plugins (Dialog Engine, MC GUI) know a pack of ours
        // when it reaches a player and do not send theirs again over it.
        ai.resourcepack.common.shader.SiblingPacks.register(this, id -> {
            for (Player p : getServer().getOnlinePlayers()) {
                if (delivery.sentHere(p, id)) {
                    return true;
                }
            }
            return false;
        });
        // And that it leaves them drawing: their shaders are merged into ours.
        ai.resourcepack.common.shader.SiblingPacks.carry(this, (id, plugin) -> carriesFor(plugin));
        // One of them built its pack again: ours is merged with what it holds now.
        ai.resourcepack.common.shader.SiblingPacks.listen(this, () -> Tasks.global(this, () -> {
            if (isEnabled() && started && shaderClashes.scanNow()) {
                remergeShaders();
                checkShaderClashes();
            }
        }));

        switch (mode) {
            case NONE:
                startup("Hosting", Messages.get("console.general.off-host-mode-none-packs",
                        "name", getDataFolder().getName()));
                // Nobody is sent a pack from here, so no other plugin of ours
                // may count on ours carrying its shaders.
                servesPacks = false;
                tellSiblings();
                return;
            case UPLOAD:
                startup("Hosting", Messages.get("console.general.uploaded-to-host-mode-upload",
                        "base", uploader.base()));

                // Read here and only here, like the rest of host: the listener
                // it needs is started once, so a reload could not honour it.
                if (getConfig().getBoolean("host.fallback-on-download-failure", false)) {
                    int port = getConfig().getInt("host.port", 8181);

                    try {
                        int boundPort = packHost.start(port);
                        delivery.fallBackLocally();

                        startup("Fallback", Messages.get("console.general.port-as-host-fallback-on",
                                "bound-port", boundPort, "address", address));

                        for (String problem : PackHost.addressProblems(address, boundPort)) {
                            getLogger().warning(Messages.get("console.general.host-fallback-on-download-failure",
                                    "error", problem));
                        }
                    } catch (IOException e) {
                        getLogger().warning(Messages.get("console.general.could-not-listen-on-port",
                                "port", port, "error", e.getMessage()));
                    }
                }

                Tasks.globalTimer(this, packHost::refresh, PACK_REFRESH_TICKS, PACK_REFRESH_TICKS);
                return;
            case SAME_PORT:
                if (proxied) {
                    getLogger().warning(Messages.get("console.general.host-mode-is-same-port"));
                }
                if (packHost.startSamePort()) {
                    startup("Hosting", Messages.get("console.general.game-port-host-mode-same"));
                } else {
                    getLogger().warning(Messages.get("console.general.packs-are-built-but-not"));
                }
                return;
            default:
                break;
        }
        try {
            int port = packHost.start(getConfig().getInt("host.port", 8181));
            startup("Hosting", Messages.get("console.general.port-as-host-mode-own",
                    "port", port, "address", address));
            for (String problem : PackHost.addressProblems(address, port)) {
                getLogger().warning(problem);
            }
        } catch (IOException e) {
            getLogger().warning(Messages.get("console.general.could-not-listen-on-port-packs",
                    "port", getConfig().getInt("host.port", 8181), "error", e.getMessage()));
        }
    }

    /**
     * {@code host.mode}, or for a config written before it existed, what that
     * config meant: hosting off stays off, and an address somebody typed in is
     * somebody who set up their own port and keeps it. Only a config still
     * holding the default address, which never worked for anybody but the
     * server's own machine, moves to uploading.
     */
    private PackHost.Mode hostMode() {
        if (getConfig().contains("host.mode", true)) {
            String said = getConfig().getString("host.mode");
            return PackHost.Mode.parse(said).orElseGet(() -> {
                getLogger().warning(Messages.get("console.general.host-mode-is-not-upload", "said", said));
                return PackHost.Mode.UPLOAD;
            });
        }
        if (!getConfig().getBoolean("host.enabled", true)) {
            return PackHost.Mode.NONE;
        }
        String address = getConfig().getString("host.public-address", DEFAULT_PUBLIC_ADDRESS);
        if (getConfig().contains("host.public-address", true) && !DEFAULT_PUBLIC_ADDRESS.equals(address)) {
            return PackHost.Mode.OWN_PORT;
        }
        return PackHost.Mode.UPLOAD;
    }

    /**
     * Whether players reach this server through Velocity or BungeeCord, read
     * from the two files that turn forwarding on. A proxy passes Minecraft
     * through and nothing else, so a link to the game port reaches the proxy.
     */
    private boolean behindProxy() {
        try {
            if (getServer().spigot().getConfig().getBoolean("settings.bungeecord", false)) {
                return true;
            }
        } catch (RuntimeException | LinkageError ignored) {
            // No spigot.yml to ask: Paper 26.4 folded it into paper-global.yml
            // and took Server.Spigot#getConfig away with it.
        }
        java.io.File paper = new java.io.File(getServer().getWorldContainer(), "config/paper-global.yml");
        if (!paper.isFile()) {
            return false;
        }
        org.bukkit.configuration.file.YamlConfiguration global =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(paper);
        return global.getBoolean("proxies.velocity.enabled", false)
                || global.getBoolean("proxies.bungee-cord.enabled", false);
    }

    /**
     * Reads the content folder, builds every bundle, and re-serves them.
     *
     * <p>Everything is rebuilt rather than diffed. A namespace is replaced
     * whole or not at all, and the same reasoning applies here: a partial
     * rebuild is how the registry ends up disagreeing with the zip somebody is
     * holding.
     */
    /**
     * Whether this server freezes tripwire, which decides how many plants it
     * holds: {@code blocks.tripwire-frozen} if it says, otherwise Paper's own
     * {@code block-updates.disable-tripwire-updates}, read from the file
     * because no API answers it on every version this runs on.
     */
    private boolean tripwireFrozen() {
        String said = getConfig().getString("blocks.tripwire-frozen", "auto").trim().toLowerCase(java.util.Locale.ROOT);
        if (said.equals("true") || said.equals("false")) {
            return Boolean.parseBoolean(said);
        }
        java.io.File paper = new java.io.File(getServer().getWorldContainer(), "config/paper-global.yml");
        if (!paper.isFile()) {
            return false;
        }
        boolean frozen = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(paper)
                .getBoolean("block-updates.disable-tripwire-updates", false);
        if (frozen) {
            getLogger().info(Messages.get("console.general.paper-freezes-tripwire-so-plants"));
        }
        return frozen;
    }

    private void rebuild(CommandSender to) {
        rebuild(to, started ? ContentLoadEvent.Cause.RELOAD : ContentLoadEvent.Cause.STARTUP, true);
    }

    /**
     * As above, saying why, which is the one thing the event carries.
     *
     * @param resend whether everybody online is sent the new builds. True for
     *               anything somebody asked for; false for a rebake nobody did,
     *               whose caller decides who needs one - see {@link #rebakeSoon}
     */
    private void rebuild(CommandSender to, ContentLoadEvent.Cause why, boolean resend) {
        if (building) {
            // The registry is replaced below while the last build is still
            // writing zips from it, so this one waits its turn.
            boolean queued = rebuildNextFor != null;
            rebuildNextFor = to;
            rebuildNextWhy = why;
            rebuildNextResend |= resend;
            if (!queued && !(to instanceof ConsoleCommandSender)) {
                EngineCommand.say(to, Messages.get("commands.general.rebuild-is-already-running-this"));
            }
            return;
        }
        // content/ is yours and output/ is ours. The names are doing real work
        // here: a folder called packs/ reads as "put your packs in me", which is
        // the one mistake a new user is most likely to make on day one.
        Path content = getDataFolder().toPath().resolve("content");
        Path output = getDataFolder().toPath().resolve("output");
        try {
            Files.createDirectories(content);
            Files.createDirectories(output);
            Files.writeString(output.resolve("README.txt"), OUTPUT_README);
        } catch (IOException e) {
            EngineCommand.say(to, Messages.get("commands.general.could-not-prepare",
                    "data-folder", getDataFolder(), "error", e.getMessage()));
            return;
        }

        // A resource pack zip dropped into content/ becomes a folder first. See PlainPack.
        PlainPack.Unpacked unpacked = PlainPack.unpackZips(content, getDataFolder().toPath().resolve(PlainPack.UNPACKED));
        for (String zip : unpacked.unpacked()) {
            String line = Messages.get("console.general.unpacked-in-content-the-zip",
                    "zip", zip, "unpacked", PlainPack.UNPACKED);
            getLogger().info(line);
            if (!(to instanceof ConsoleCommandSender)) {
                EngineCommand.say(to, line);
            }
        }
        report(to, "content", unpacked.diagnostics());

        // Everything goes, then the folder is read again. See clear().
        registry.clear();

        // pack.merge: other plugins' packs, built in with the content.
        ai.resourcepack.engine.core.pack.ExternalPacks.Resolved merging =
                ai.resourcepack.engine.core.pack.ExternalPacks.resolve(getConfig().getStringList("pack.merge"),
                        getDataFolder().toPath().toAbsolutePath().getParent(),
                        getDataFolder().toPath().resolve("cache").resolve("merge"));
        List<Diagnostic> mergeProblems = new ArrayList<>();
        for (String problem : merging.problems()) {
            mergeProblems.add(Diagnostic.warning("pack.merge", problem));
        }
        report(to, "config", mergeProblems);

        ContentFolderLoader loader = new ContentFolderLoader(registry,
                compatibility == null ? null : compatibility.version());
        LoadReport loaded = loader.load(content, ContentSource.AUTHORED, merging.packs());
        report(to, "content", loaded.diagnostics());
        // Before anything is given a number: what is stacked on the shared
        // bundle never moves the shared bundle's own.
        Set<String> extras = ai.resourcepack.engine.core.pack.Bundles.extras(loaded.packs(),
                bundleRules.isEmpty() ? "" : defaultBundle);
        blockStates.extras(extras);
        modelNumbers.extras(extras);

        ItemDefinitions.Result parsedItems = ItemDefinitions.parse(loaded);
        report(to, "items", parsedItems.diagnostics());
        // Needs a running server, so it lives out here rather than in parse().
        report(to, "items", ItemDefinitions.checkGivable(parsedItems));

        // A block is an item too: the thing you hold and place. Made here
        // rather than asked of the author, because a block you cannot obtain
        // is not a block anybody can use, and writing the same id out twice is
        // the sort of tax that makes a format feel like paperwork.
        BlockDefinitions.Result parsedBlocks = BlockDefinitions.parse(loaded);
        report(to, "blocks", parsedBlocks.diagnostics());
        // Allocated before the items are made, because a shaped block's item
        // IS the vanilla block it was handed: a stair is placed by a stair.
        blocks.replace(parsedBlocks.blocks());
        blocks.allocate();
        Map<ContentId, ItemInfo> withBlocks = new LinkedHashMap<>(parsedItems.items());
        List<ItemInfo> blockItems = new ArrayList<>();
        for (BlockInfo block : parsedBlocks.blocks().values()) {
            withBlocks.computeIfAbsent(block.id(), id -> ItemInfo.of(id,
                    blocks.itemMaterial(block),
                    block.name().orElse(null), block.lore(), block.itemTexture().orElse(""),
                    block.itemTexture().isPresent() ? null : block.model(),
                    null, null, null, 0, false, false)
                    .withActions(block.actions()));
            if (!parsedItems.items().containsKey(block.id())) {
                blockItems.add(withBlocks.get(block.id()));
            }
        }
        items.replace(withBlocks);
        if (oldItems != null) {
            oldItems.replace(loader.formerIds());
        }
        // Numbers before anything asks for one, and all at once, so the
        // allocation order is the sorted id order rather than whatever order
        // the build happens to reach things in. On 1.21.4 and up this is a
        // few map writes nobody reads; keeping it unconditional means the
        // numbers exist and are stable if the server is ever moved back.
        modelNumbers.assignAll(withBlocks.keySet());

        ModelDefinitions.Result parsedModels = ModelDefinitions.parse(loaded, parsedItems.items(),
                Geometry.measure(content, parsedItems.items().values(), getLogger()::fine));
        report(to, "model", parsedModels.diagnostics());
        placements.replace(parsedModels.model());
        placements.furnaces().adoptLoadedBlocks();
        placements.brewers().adoptLoadedBlocks();
        rigPlacement.adoptMachines();
        placementCatalogue = parsedModels.model();
        // Which loaded pieces grow, and which are mid-way through a reset,
        // asked of the world again: this load may have changed both, and the
        // chunks round spawn loaded before this plugin did.
        growth.rescan();

        // Templates first: the entity and skill readers each see one merged
        // body per mob and know nothing of extends:. See MobTemplates.
        ai.resourcepack.engine.core.entity.MobTemplates.Result templated =
                ai.resourcepack.engine.core.entity.MobTemplates.resolve(loaded);
        report(to, "entities", templated.diagnostics());
        LoadReport mobsLoaded = templated.report();
        EntityDefinitions.Result parsedEntities = EntityDefinitions.parse(mobsLoaded, withBlocks.keySet());
        report(to, "entities", parsedEntities.diagnostics());
        authoredEntities = parsedEntities.entities();
        ai.resourcepack.engine.core.entity.MobLoot.Tables dropTables =
                ai.resourcepack.engine.core.entity.MobLoot.tables(loaded);
        report(to, Messages.get("console.general.drop-tables"), dropTables.diagnostics());
        creatures.options(parsedEntities.options(), dropTables.tables());
        ai.resourcepack.engine.core.entity.Spawners.Result parsedSpawners =
                ai.resourcepack.engine.core.entity.Spawners.parse(loaded);
        report(to, "spawners", parsedSpawners.diagnostics());
        mobSpawners.replace(parsedSpawners);
        Map<ContentId, Float> tops = new java.util.HashMap<>();
        for (ai.resourcepack.engine.api.EntityInfo entity : authoredEntities.values()) {
            entity.model().filter(model -> !tops.containsKey(model)).ifPresent(model -> {
                ai.resourcepack.engine.api.ItemInfo item = withBlocks.get(model);
                tops.put(model, item == null ? 0f : Geometry.topOf(content, item, getLogger()::fine));
            });
        }
        mobModelTops = Map.copyOf(tops);
        creatures.replace(withPushedMobs());
        // After the mobs: a skill line names mobs (summon) and metaskills,
        // and the names it is checked against are the live registry's.
        ai.resourcepack.engine.core.skill.SkillDefinitions.Result parsedSkills =
                ai.resourcepack.engine.core.skill.SkillDefinitions.parse(mobsLoaded, skills.names());
        report(to, "skills", parsedSkills.diagnostics());
        authoredSkills = parsedSkills;
        replaceSkills();

        VehicleDefinitions.Result parsedVehicles = VehicleDefinitions.parse(loaded);
        report(to, "vehicles", parsedVehicles.diagnostics());
        authoredVehicles = parsedVehicles.vehicles();
        vehicles.replace(authoredVehicles);
        // Anything already parked in a loaded chunk gets its seats and its
        // model now. A reload can bring back a vehicle whose pack had failed
        // to load, and this is the moment that chassis becomes usable again.
        vehicles.adoptLoaded();
        if (objectRuntime != null) {
            objectRuntime.start();
        }

        LiquidDefinitions.Result parsedLiquids = LiquidDefinitions.parse(loaded);
        report(to, "liquids", parsedLiquids.diagnostics());
        liquids.replace(parsedLiquids.liquids());
        // Written on every load, applied on the next start: a biome is
        // registered when the server boots and nothing can add one after.
        liquidBiomes.write(parsedLiquids.liquids().values());

        // With the content folder, so each file's channels and length come
        // from the audio itself rather than from somebody typing them.
        SoundDefinitions.Result parsedSounds = SoundDefinitions.parse(loaded,
                ai.resourcepack.engine.core.pack.PackFiles.folder(content));
        report(to, "sounds", parsedSounds.diagnostics());
        authoredSounds = parsedSounds.sounds();
        sounds.replace(authoredSounds);
        report(to, "vehicles", stereoVehicleSounds(authoredVehicles.values(), authoredSounds));

        ai.resourcepack.engine.core.music.MusicDefinitions.Result parsedMusic =
                ai.resourcepack.engine.core.music.MusicDefinitions.parse(loaded, authoredSounds);
        report(to, "music", parsedMusic.diagnostics());
        music.replace(parsedMusic);

        // Before anything takes a glyph: scoreboards, icons, screens and HUDs
        // share one number line, and this is where it starts.
        ai.resourcepack.engine.core.font.GlyphAllocator.start(glyphStart());
        ai.resourcepack.engine.core.font.GlyphAllocator.shared(bundleRules.isEmpty() ? "" : defaultBundle);
        ai.resourcepack.engine.core.scoreboard.ScoreboardDefinitions.Result parsedScoreboards =
                ai.resourcepack.engine.core.scoreboard.ScoreboardDefinitions.parse(loaded);
        report(to, "scoreboards", parsedScoreboards.diagnostics());
        scoreboards.replace(parsedScoreboards);

        ai.resourcepack.engine.core.bossbar.BossBarDefinitions.Result parsedBossBars =
                ai.resourcepack.engine.core.bossbar.BossBarDefinitions.parse(loaded);
        report(to, "bossbars", parsedBossBars.diagnostics());
        bossBars.replace(parsedBossBars);

        // With the content folder, because a GIF icon's frame count is its
        // number of codepoints and only the GIF knows it. The build reads the
        // same files the same way, so the two agree.
        IconDefinitions.Result parsedIcons = IconDefinitions.parse(loaded,
                ai.resourcepack.engine.core.pack.PackFiles.folder(content));
        report(to, "icons", parsedIcons.diagnostics());
        authoredIcons = parsedIcons.icons();
        replaceIcons();
        rankTagWearers.replace(parsedIcons);
        registerRankTagPermissions();

        // Hand-authored emotes, and the rigs to play them on. The rigs are
        // baked from every skin the server has kept, on any server new
        // enough to name an item model; see RigAssets. Both are the engine's
        // own answer to "emotes without Studio", which the folder format was
        // always meant to have.
        AuthoredEmotes.Result parsedEmotes = AuthoredEmotes.parse(loaded);
        report(to, "emotes", parsedEmotes.diagnostics());
        emoteStore.replaceAuthored(parsedEmotes);
        RigAssets rigAssets = bakeRigs();
        // A pack of their own where packs stack, so the bundle below does not
        // change every time a skin arrives; inside the bundle otherwise.
        boolean rigsApart = rigsApart();

        OverlayDefinitions.Result parsedScreens = OverlayDefinitions.screens(loaded);
        // A HUD naming a `json:` file (one drawn in Studio and exported into a
        // content folder) is read out of the folder its definition came from,
        // as a dialog's is.
        OverlayDefinitions.Result parsedHuds = OverlayDefinitions.huds(loaded, name -> readContentFile(content, name));
        report(to, "screens", parsedScreens.diagnostics());
        report(to, "huds", parsedHuds.diagnostics());
        authoredScreens = parsedScreens.overlays();
        authoredHuds = parsedHuds.overlays();
        overlays.replace(authoredScreens, authoredHuds);

        // A dialog naming a `json:` file reads it out of the same content
        // folder the definition came from — the loader keeps the bytes, so
        // this is a lookup rather than a second walk of the disk.
        ai.resourcepack.engine.core.dialog.DialogDefinitions.Result parsedDialogs =
                ai.resourcepack.engine.core.dialog.DialogDefinitions.parse(loaded, name -> readContentFile(content, name));
        report(to, "dialogs", parsedDialogs.diagnostics());
        authoredDialogs = parsedDialogs.dialogs();
        dialogs.replace(authoredDialogs);

        // Hand-authored 3D armour: each set's .bbmodel read and baked now,
        // because which pieces a set has and where a turned part stands are in
        // its cubes. The build writes what this baked, below.
        boolean armourDrawn = compatibility.has(ai.resourcepack.engine.api.Feature.ITEM_STRING_TAGS);
        ai.resourcepack.engine.core.armor3d.Armor3dDefinitions.Result parsedArmour =
                ai.resourcepack.engine.core.armor3d.Armor3dDefinitions.parse(loaded,
                        ai.resourcepack.engine.core.pack.PackFiles.folder(content));
        report(to, "armor3d", parsedArmour.diagnostics());
        armor3dSets.replaceAuthored(parsedArmour.sets());

        // Cosmetics: the same models, baked with the head as displays too, and
        // written into the pack beside the armour.
        ai.resourcepack.engine.core.cosmetic.CosmeticDefinitions.Result parsedCosmetics =
                ai.resourcepack.engine.core.cosmetic.CosmeticDefinitions.parse(loaded,
                        ai.resourcepack.engine.core.pack.PackFiles.folder(content));
        report(to, "cosmetics", parsedCosmetics.diagnostics());
        authoredCosmetics = parsedCosmetics.cosmetics();
        if (cosmetics != null) {
            cosmetics.replace(authoredCosmetics);
        }
        Map<String, ai.resourcepack.engine.core.armor3d.Armor3dSet> drawnSets = new LinkedHashMap<>(parsedArmour.sets());
        Map<String, ai.resourcepack.engine.core.armor3d.Armor3dBaker.Baked> drawnBaked =
                new LinkedHashMap<>(parsedArmour.baked());
        Map<String, String> drawnModels = new LinkedHashMap<>(parsedArmour.models());
        parsedCosmetics.baked().forEach((id, baked) -> {
            drawnSets.put("cosmetic:" + id, baked.set());
            drawnBaked.put("cosmetic:" + id, baked);
        });
        // By the set's id, which is what Armor3dAssets looks the model up by.
        parsedCosmetics.models().forEach((id, model) ->
                drawnModels.put(parsedCosmetics.baked().get(id).set().id(), model));
        ai.resourcepack.engine.core.armor3d.Armor3dDefinitions.Result drawnArmour =
                new ai.resourcepack.engine.core.armor3d.Armor3dDefinitions.Result(drawnSets, drawnBaked, drawnModels,
                        List.of());

        // 3D shader objects and their sequences. Nothing to build: the art is
        // the pack's, and this only names it.
        ai.resourcepack.engine.core.object.ObjectDefinitions.Result parsedObjects =
                ai.resourcepack.engine.core.object.ObjectDefinitions.parse(loaded);
        report(to, "objects", parsedObjects.diagnostics());
        objectCatalogue.replaceAuthored(parsedObjects);

        // Text effects: a preset or GLSL each, given the colour they had last
        // time (TextEffectIds), and built into the bundles below as the text
        // shader that draws them.
        ai.resourcepack.engine.core.textfx.TextEffectDefinitions.Result parsedEffects =
                ai.resourcepack.engine.core.textfx.TextEffectDefinitions.parse(loaded, name -> readContentFile(content, name));
        report(to, "text-effects", parsedEffects.diagnostics());
        Map<ContentId, Integer> effectIndices = assignTextEffects(parsedEffects, extras, to);

        // VFX: a preset or a recipe each, played by core/vfx and built into
        // the bundles below as the sprites they draw.
        ai.resourcepack.engine.core.vfx.VfxDefinitions.Result parsedVfx =
                ai.resourcepack.engine.core.vfx.VfxDefinitions.parse(loaded, name -> readContentFile(content, name));
        report(to, "vfx", parsedVfx.diagnostics());
        vfxCatalogue.replaceAuthored(parsedVfx.effects());
        if (armor3dItems != null) {
            armor3dItems.forgetArt();
        }

        // The allocator only on the versions that address models by number;
        // null tells the writer this server names them instead.
        ItemAssets itemAssets = new ItemAssets(
                compatibility.itemEra().needsNumbers() ? modelNumbers : null,
                compatibility.has(ai.resourcepack.engine.api.Feature.ARMOUR_ART))
                .withBlockItems(blockItems)
                .withArmor3d(parsedArmour.sets());
        PackBuilder builder = new PackBuilder(
                compatibility.packFormat(),
                getConfig().getString("pack.description", "RP Engine"))
                .with(itemAssets)
                .with(new SoundAssets())
                .with(new FontAssets(getConfig().getBoolean("pack.fast-fonts", false), !overlays.canDropShadows()))
                .with(new BlockAssets(blockStates))
                .with(new ai.resourcepack.engine.core.bossbar.BossBarAssets())
                .with(new ai.resourcepack.engine.core.item.TooltipStyleAssets())
                .merging(merging.packs())
                .stacked(bundleStack());
        if (!rigsApart) {
            builder.with(rigAssets);
        }
        builder.with(new ai.resourcepack.engine.core.armor3d.Armor3dAssets(drawnArmour, armourDrawn))
                .with(new ai.resourcepack.engine.core.textfx.TextEffectAssets(parsedEffects.effects(), effectIndices,
                        compatibility.packFormat()))
                .with(new ai.resourcepack.engine.core.vfx.VfxAssets(parsedVfx.effects(),
                        compatibility.has(ai.resourcepack.engine.api.Feature.VFX)))
                .with(new ai.resourcepack.engine.core.dialog.HiddenButtonAssets(parsedDialogs.hiddenButtons()));

        // A Studio export dropped in as a resource pack carries what its art
        // is (shader objects, screens, dialogs); read before the push
        // content is registered, because it is registered with it, and
        // before the recipes, whose results are stacks made now and may wear
        // one of its Tooltips.
        readFolderStudioContent(content, to);

        // After the items exist, because a recipe's ingredients and result are
        // resolved against them.
        RecipeDefinitions.Result parsedRecipes = RecipeDefinitions.parse(loaded);
        report(to, "recipes", parsedRecipes.diagnostics());
        recipeIds = List.copyOf(parsedRecipes.recipes().keySet());
        for (String problem : recipes.replace(parsedRecipes.recipes())) {
            getLogger().warning(Messages.get("console.general.recipe", "error", problem));
        }

        // The content folder has just replaced the registry wholesale, which
        // knows nothing about the pack somebody is already wearing. Before the
        // zips are built, so a reload's build never leaves a pushed pack's
        // sounds and screens unnameable while it runs.
        registerPushedContent();

        // The other plugins' packs are read on every build, since a reload is
        // often how somebody tries a fix, and BEFORE the bundles are served:
        // a text shader of theirs is merged into the bundle itself, so a player
        // is sent the one pack they always were.
        shaderClashes.scanNow();

        // The zips: every file of every pack read, deflated and written, then
        // merged with other plugins' text shaders and squashed. Seconds on a
        // big folder (a reported 11 on 26.2 with a vehicle pack merged in),
        // which on the main thread is a frozen server and Paper's watchdog
        // dumping threads. So once the server is ticking it runs off it, and
        // everything above, which is what commands and the API read, is
        // already in place; players keep the last build until this one is
        // sent. At startup nobody is waiting, and a first squash is waited for.
        ai.resourcepack.engine.core.pack.PackSquash.Settings squashSettings = packSquashSettings();
        long squashWait = started ? 20_000L : 600_000L;
        java.util.function.Supplier<BuiltZips> makeZips = () -> {
            BuildReport report = builder.build(content, output, loaded);
            List<BuiltPack> merged = withMergedShaders(report.packs());
            return new BuiltZips(report, merged, packSquash.squash(merged, squashSettings, squashWait));
        };
        java.util.function.Consumer<BuiltZips> finish = zips -> {
            report(to, "build", zips.report().diagnostics());
            // After the build, because the build is the last thing that can ask
            // for a number. An assignment that is not on disk is one that changes
            // on the next restart, and a changed number is a changed item.
            modelNumbers.save(getLogger());

            // The rigs the build found, handed to the same store a studio push
            // fills. Under one pack id, so a reload REPLACES them: a model whose
            // animation somebody deleted stops being animated, which a per-key
            // merge would not do. Studio's rigs are keyed by their own pack ids
            // and are untouched by this.
            registerAuthoredRigs(itemAssets.rigs());
            // Items with armor3d: and a gui: icon keep their own item_model,
            // which this build made draw the armour piece outside the inventory.
            armourOwnLooks = itemAssets.armourLooks();
            // Only now is it known which placed pieces animate, and a few
            // `place:` settings mean nothing on one that does.
            report(to, "model", placements.rigDiagnostics());

            builtUnmerged = zips.report().packs();
            builtMerged = zips.merged();
            built = zips.squashed();
            for (BuiltPack pack : built) {
                packHost.register(pack);
            }
            for (String bundle : bundleRules.bundles()) {
                if (built.stream().noneMatch(pack -> pack.bundle().equals(bundle))) {
                    getLogger().warning(Messages.get("console.hosting.bundle-rule-not-built", "bundle", bundle));
                }
            }
            tellSiblings();
            publishRigs(rigAssets, rigsApart);
            buildBedrockContent(output);

            String summary = Messages.get("console.general.pack-definition-bundle-built-recipe",
                    "packs", loaded.packs().size(), "definitions", loaded.definitions().size(),
                    "built", built.size(), "recipes", recipes.size(),
                    "replaced", (recipes.replacedCount() > 0 ? Messages.get("console.general.replacing-vanillas",
                            "replaced-count", recipes.replacedCount()) : ""),
                    "rigs", (rigAssets.count() > 0 ? rigPack != null
                    ? Messages.get("console.general.emote-rig-a-pack-of", "count", rigAssets.count())
                    : Messages.get("console.general.emote-rig", "count", rigAssets.count()) : ""));
            if (banner != null && to instanceof ConsoleCommandSender) {
                banner.ok("Content", summary);
            } else {
                EngineCommand.say(to, summary + ".");
            }

            // Before the send below, so a listener's Packs.markExternal is
            // honoured by it rather than undone after it.
            getServer().getPluginManager().callEvent(packs.rebuilt());

            // Everybody online is holding a pack that may no longer exist, so they
            // are re-sent before they notice. Nothing is sent to a player whose
            // stack is already right.
            for (Player player : getServer().getOnlinePlayers()) {
                if (resend && (sendOnReload || !started)) {
                    delivery.apply(player, desiredFor(player));
                } else {
                    // send.on-reload off, or a rebake nobody asked for: only
                    // somebody whose download of the old build was cut short
                    // by this one, which they cannot finish now its file is gone.
                    List<BuiltPack> desired = desiredFor(player);
                    for (BuiltPack pack : builtFor(player)) {
                        // An extra they were never sent is not a download this cut short.
                        if ((pack.bundle().equals(defaultBundle)
                                || sessions.holds(player.getUniqueId(), pack.bundle()))
                                && delivery.resendUnfinished(player, pack.bundle(), desired)) {
                            break;
                        }
                    }
                }
            }

            checkShaderClashes();
            // At startup, again a while later: a plugin that builds its pack as it
            // enables (after this one) may have changed what the first read found.
            if (!started) {
                shaderClashes.scanLater(ai.resourcepack.engine.core.pack.ShaderClashWatch.SECOND_SCAN_DELAY_TICKS,
                        changed -> {
                            if (changed) {
                                remergeShaders();
                            }
                            checkShaderClashes();
                        });
            }

            // Last, and that is the whole contract: a listener runs once every
            // question the API can answer is answerable. A plugin holding anything
            // resolved rather than an id needs this on a reload as much as it
            // needs it at startup, which is why one event carries both.
            started = true;
            getServer().getPluginManager().callEvent(
                    new ai.resourcepack.engine.api.event.RigPackBuildEvent(rigAssets.count(), rigPack != null, false));
            getServer().getPluginManager().callEvent(new ContentLoadEvent(
                    why, loaded.packs().size(), loaded.definitions().size()));
        };

        if (!ticking) {
            finish.accept(makeZips.get());
            return;
        }
        building = true;
        if (!(to instanceof ConsoleCommandSender)) {
            EngineCommand.say(to, Messages.get("commands.general.content-reloaded-building-the-packs"));
        }
        Tasks.async(this, () -> {
            BuiltZips made = null;
            RuntimeException failed = null;
            try {
                made = makeZips.get();
            } catch (RuntimeException e) {
                failed = e;
            }
            BuiltZips zips = made;
            RuntimeException problem = failed;
            try {
                Tasks.global(this, () -> {
                    building = false;
                    if (!isEnabled()) {
                        return;
                    }
                    if (problem != null) {
                        getLogger().log(java.util.logging.Level.SEVERE,
                                Messages.get("console.general.building-the-packs-failed"), problem);
                        EngineCommand.say(to, Messages.get("commands.general.building-the-packs-failed-players",
                                "error", problem));
                    } else {
                        finish.accept(zips);
                    }
                    afterBuild();
                });
            } catch (IllegalStateException | org.bukkit.plugin.IllegalPluginAccessException e) {
                // Disabled while it built: nothing is left to hand the zips to.
            }
        });
    }

    /** What a rebuild's zips came to: the build, merged with other plugins' shaders, then squashed. */
    private record BuiltZips(BuildReport report, List<BuiltPack> merged, List<BuiltPack> squashed) {
    }

    /** Whatever waited for a build that has just finished. */
    private void afterBuild() {
        if (remergeAfterBuild) {
            remergeAfterBuild = false;
            remergeShaders();
        }
        if (rebuildNextFor != null) {
            CommandSender to = rebuildNextFor;
            ContentLoadEvent.Cause why = rebuildNextWhy;
            boolean resend = rebuildNextResend;
            rebuildNextFor = null;
            rebuildNextWhy = null;
            rebuildNextResend = false;
            rebuild(to, why, resend);
        }
    }

    /**
     * Puts a pushed pack on one player.
     *
     * <p>Stacked ON TOP of whatever the server's own content gave THEM — their
     * bundle, not the claimer's, since somebody sharing a sync may be in a
     * different world with different content — so a pack under test is tried
     * against the server it will actually run on.
     */
    private void pushTo(Player player, BuiltPack pack) {
        // Recorded BEFORE the send, because desiredFor is what the send is
        // built from now. A second push replaces the first, which is the same
        // rule the single `studio` bundle already imposed.
        studioPacks.put(player.getUniqueId(), pack);
        delivery.apply(player, desiredFor(player));
        // A push is where a Studio shader object arrives, which is the usual
        // side of a clash with a HUD plugin, so it is checked as it lands.
        checkShaderClashes();
    }

    /**
     * Every pack of ours a player can be holding, checked against what the
     * last scan found in the other plugins' folders.
     */
    private void checkShaderClashes() {
        List<Map.Entry<String, BuiltPack>> ours = new ArrayList<>();
        for (BuiltPack pack : builtMerged) {
            ours.add(Map.entry(Messages.get("console.general.rp-engines-bundle", "bundle", pack.bundle()), pack));
        }
        if (rigPack != null) {
            ours.add(Map.entry(Messages.get("console.general.rp-engines-emote-rigs-pack"), rigPack));
        }
        for (BuiltPack pack : studioPacks.values()) {
            ours.add(Map.entry(Messages.get("console.general.pack-pushed-from-studio"), pack));
        }
        shaderClashes.check(ours);
    }

    /**
     * The bundles merged again with what the other plugins' packs hold now,
     * after a later read found them changed, and sent to whoever is online.
     */
    private void remergeShaders() {
        if (building) {
            // The build running now merged against the last read; this one's
            // turn is when it finishes.
            remergeAfterBuild = true;
            return;
        }
        builtMerged = withMergedShaders(builtUnmerged);
        built = packSquash.squash(builtMerged, packSquashSettings(), 20_000L);
        for (BuiltPack pack : built) {
            packHost.register(pack);
        }
        tellSiblings();
        getServer().getPluginManager().callEvent(packs.rebuilt());
        if (delivery != null) {
            for (Player player : getServer().getOnlinePlayers()) {
                if (!holdingPacks.contains(player.getUniqueId())) {
                    delivery.apply(player, desiredFor(player));
                }
            }
        }
    }

    /** Whether this server sends our packs to players at all (host.mode is not none). */
    private boolean servesPacks = true;

    /** Whether the packs players are sent from here draw everything {@code plugin}'s pack does. */
    private boolean carriesFor(String plugin) {
        return servesPacks && shaderClashes.carries(plugin);
    }

    /**
     * Whether a join holds our packs back for another plugin's to arrive
     * first: ours took in the shaders of a pack that would otherwise land
     * above ours and cost a second loading screen to get back over. Not for a
     * plugin of ours whose own pack went without its shaders once ours had
     * them (Dialog Engine's), which is as good above ours as below.
     */
    private boolean waitsForOthers() {
        for (String name : shaderClashes.mergedWithAll()) {
            org.bukkit.plugin.Plugin other = getServer().getPluginManager().getPlugin(name);
            if (ai.resourcepack.common.shader.SiblingPacks.rank(name) == 0
                    || !ai.resourcepack.common.shader.SiblingPacks.harmless(this, other)) {
                return true;
            }
        }
        return false;
    }

    /** Which of our other plugins were last told their shaders are in our packs. */
    private Set<String> carriedSaid = Set.of();

    /**
     * Tells our other plugins when which of them our packs carry the shaders
     * of has changed: one that is carried keeps out of the way (it does not
     * send its own pack again over ours), and one that no longer is goes back
     * to looking after itself.
     */
    private void tellSiblings() {
        Set<String> now = new java.util.TreeSet<>();
        for (org.bukkit.plugin.Plugin other : getServer().getPluginManager().getPlugins()) {
            if (other != this && other.isEnabled() && carriesFor(other.getName())) {
                now.add(other.getName());
            }
        }
        if (!now.equals(carriedSaid)) {
            carriedSaid = now;
            ai.resourcepack.common.shader.SiblingPacks.changed(this);
        }
    }

    /** Takes a pushed pack back off somebody, leaving the server's own content. */
    private void unpush(String name) {
        Player player = getServer().getPlayerExact(name);
        if (player == null) {
            return;
        }
        // Forgotten first, or desiredFor would ask for the pack this is
        // taking off and nothing would move.
        studioPacks.remove(player.getUniqueId());
        delivery.apply(player, desiredFor(player));
        if (pushedPacks.release(player.getUniqueId())) {
            registerPushedContent();
        }
    }

    /**
     * Tells studio the roster, which it wants whole on every change.
     *
     * <p>Each entry gained a fourth colon-separated field, the cape hash, for
     * the reason {@code PlayerCape} gives: this server holds the only
     * uncached copy of which cape somebody is wearing, and studio bakes that
     * into a pack people then wear. Positional and last, so a sync that has
     * never heard of it reads the first three and drops it.
     */
    private void announceMembers(String code) {
        List<String> entries = new ArrayList<>();
        for (String name : group.recipients(code)) {
            Player player = getServer().getPlayerExact(name);
            if (player != null) {
                entries.add(player.getUniqueId().toString().replace("-", "")
                        + ":" + player.getName()
                        + ":" + (bedrock.isBedrock(player.getUniqueId()) ? "bedrock" : "java")
                        + ":" + ai.resourcepack.engine.core.sync.PlayerCape.token(player));
            }
        }
        sync.members(code, entries);
    }

    /**
     * Declares a node per rank tag, {@code rpengine.tag.<namespace>.<path>},
     * defaulting to nobody, and takes away the ones whose tag has gone.
     *
     * <p>Declared rather than merely checked because an undeclared node is
     * granted to every op, and an op holding every tag would wear whichever
     * ranked highest. Declared here rather than in plugin.yml because the tags
     * are the server's content, which plugin.yml cannot know.
     */
    private void registerRankTagPermissions() {
        if (!Tasks.global()) {
            Tasks.global(this, this::registerRankTagPermissions);
            return;
        }
        org.bukkit.plugin.PluginManager manager = getServer().getPluginManager();
        java.util.Set<String> wanted = new java.util.HashSet<>();
        for (java.util.Map.Entry<String, ContentId> node : rankTagWearers.permissions()) {
            wanted.add(node.getKey());
            if (manager.getPermission(node.getKey()) == null) {
                manager.addPermission(new org.bukkit.permissions.Permission(node.getKey(),
                        Messages.get("console.general.wears-the-rank-tag-rpengine",
                                "name", node.getValue()),
                        org.bukkit.permissions.PermissionDefault.FALSE));
            }
        }
        for (String gone : rankTagNodes) {
            if (!wanted.contains(gone)) {
                manager.removePermission(gone);
            }
        }
        rankTagNodes.clear();
        rankTagNodes.addAll(wanted);
    }

    private void report(CommandSender to, String stage, List<Diagnostic> diagnostics) {
        for (Diagnostic diagnostic : diagnostics) {
            // The logger adds its own [RPEngine], so this one does not.
            String line = Messages.get("console.general.in",
                    "severity", diagnostic.severity().name().toLowerCase(Locale.ROOT), "stage", stage,
                    "diagnostic", diagnostic);
            if (diagnostic.severity() == Diagnostic.Severity.ERROR) {
                getLogger().warning(line);
            } else {
                getLogger().info(line);
            }
            if (!(to instanceof ConsoleCommandSender)) {
                EngineCommand.say(to, line);
            }
        }
    }

    /**
     * The default bundle again, for Bedrock players: only on a server running
     * Geyser, since nobody else could be served it. See BedrockContent for
     * what crosses and what cannot.
     */
    /** The content folder's placeable pieces, as last loaded; the Bedrock build draws these. */
    private Map<ContentId, ai.resourcepack.engine.api.ModelInfo> placementCatalogue = Map.of();

    /** The game's own textures, for Bedrock models that paint with them. */
    private ai.resourcepack.engine.core.bedrock.VanillaTextures vanillaTextures;

    /** Bedrock's own button glyphs fill the pages E0 and E1; a pack that ships either replaces them. */
    private static final int BEDROCK_OWN_GLYPHS_END = 0xE200;

    private void buildBedrockContent(Path output) {
        // Built for Geyser on this server, or for one on the proxy, which takes
        // the pack and the item mappings as files (bedrock-export).
        boolean export = getConfig().getBoolean("bedrock-export.enabled", false);
        if (!bedrock.available() && !export) {
            return;
        }
        if (vanillaTextures == null) {
            vanillaTextures = new ai.resourcepack.engine.core.bedrock.VanillaTextures(
                    getDataFolder().toPath().resolve("cache").resolve("vanilla-textures"), getLogger());
        }
        BuiltPack main = null;
        for (BuiltPack pack : builtMerged) {
            if (pack.bundle().equals(defaultBundle)) {
                main = pack;
                break;
            }
        }
        if (main == null) {
            bedrock.serverContent(null);
            if (export) {
                exportBedrock(null);
            }
            return;
        }
        boolean numbered = compatibility.itemEra().needsNumbers();
        List<ai.resourcepack.engine.core.bedrock.BedrockContent.Item> bedrockItems = new ArrayList<>();
        for (ContentId id : items.ids()) {
            ItemInfo info = items.info(id).orElse(null);
            if (info == null) {
                continue;
            }
            // A copy renders through somebody else's model, so its sprite is theirs.
            ItemInfo source = info.copiedFrom().flatMap(items::info).orElse(info);
            Integer number = numbered ? modelNumbers.existing(info.modelId()).orElse(null) : null;
            if (numbered && number == null) {
                continue;
            }
            bedrockItems.add(new ai.resourcepack.engine.core.bedrock.BedrockContent.Item(
                    id, info.material(), bedrockName(info), source.texture(), info.modelId(), number,
                    info.armor().orElse(null)));
        }
        // Placeable pieces, drawn from the model their item is shaped by. A
        // flat item placed as a piece has no block model and is left out.
        List<ai.resourcepack.engine.core.bedrock.BedrockContent.Model> bedrockModels = new ArrayList<>();
        for (Map.Entry<ContentId, ai.resourcepack.engine.api.ModelInfo> entry : placementCatalogue.entrySet()) {
            ItemInfo item = items.info(entry.getValue().item()).orElse(null);
            if (item == null) {
                continue;
            }
            ContentId shape = item.modelId();
            bedrockModels.add(new ai.resourcepack.engine.core.bedrock.BedrockContent.Model(entry.getKey(),
                    "assets/" + shape.namespace() + "/models/item/" + shape.path() + ".json",
                    entry.getValue().scale()));
        }
        // Models mobs wear, under the item id a worn part carries, so a
        // Bedrock player sees the mob as its model (GeyserBridge's mob half).
        // After the placeable ones, so a model that is both keeps its place: scale.
        // A Studio mob's model is in Studio's pack, not this one.
        for (EntityInfo mob : authoredEntities.values()) {
            ContentId worn = mob.model().orElse(null);
            ItemInfo item = worn == null ? null : items.info(worn).orElse(null);
            if (item == null) {
                continue;
            }
            ContentId shape = item.modelId();
            bedrockModels.add(ai.resourcepack.engine.core.bedrock.BedrockContent.Model.worn(worn,
                    "assets/" + shape.namespace() + "/models/item/" + shape.path() + ".json", mob.turn()));
        }
        List<ai.resourcepack.engine.core.bedrock.BedrockContent.Icon> bedrockIcons = new ArrayList<>();
        for (ContentId id : authoredIcons.keySet()) {
            // One Bedrock glyph per frame, each its own cell of the strip. A
            // Bedrock player is sent the same characters a Java one is, so a
            // scoreboard showing frame five to both has to have a frame five
            // here too, or it is a missing-glyph box on every other redraw.
            icons.info(id).ifPresent(icon -> {
                for (int frame = 0; frame < icon.frames(); frame++) {
                    bedrockIcons.add(new ai.resourcepack.engine.core.bedrock.BedrockContent.Icon(
                            icon.codepoint(frame),
                            ai.resourcepack.engine.core.item.Geometry.zipPathOf(
                                    ai.resourcepack.engine.core.font.FontAssets.textureOf(icon)),
                            icon.rows(), icon.columns(), icon.cell() + frame));
                }
            });
        }
        try {
            ai.resourcepack.engine.core.bedrock.BedrockContent.Result result =
                    ai.resourcepack.engine.core.bedrock.BedrockContent.build(main.file(),
                            new ai.resourcepack.engine.core.bedrock.BedrockContent.Inputs(bedrockItems, bedrockIcons,
                                    bedrockModels, vanillaTextures::cached, bedrock.soundAlias()),
                            output, defaultBundle, getConfig().getString("pack.description", "RP Engine"),
                            new ai.resourcepack.engine.core.bedrock.BedrockVersions(getDataFolder().toPath()
                                    .resolve("cache").resolve("bedrock-version-" + defaultBundle + ".txt")));
            bedrock.serverContent(result);
            long onButtons = bedrockIcons.stream().filter(icon -> icon.codepoint() < BEDROCK_OWN_GLYPHS_END).count();
            if (onButtons > 0) {
                getLogger().warning(Messages.get("console.general.icon-in-the-bedrock-pack",
                        "count", (int) onButtons, "on-buttons", onButtons));
            }
            if (!result.empty()) {
                getLogger().info(Messages.get("console.general.bedrock-pack-built-items-models",
                        "count", result.items().size(), "models", result.models(), "sounds", result.sounds(),
                        "icons", result.icons(), "armour", result.armour()));
            }
            if (export) {
                exportBedrock(result);
            }
            // A model that paints with the game's own textures needs them baked
            // in, and the first build had only what was on disk. Fetched off
            // the main thread, then built once more.
            if (vanillaTextures.hasMissing()) {
                Tasks.async(this, () -> {
                    if (vanillaTextures.fetchMissing()) {
                        Tasks.global(this, () -> buildBedrockContent(output));
                    }
                });
            }
        } catch (java.io.IOException | RuntimeException e) {
            getLogger().warning(Messages.get("console.general.could-not-build-the-bedrock", "error", e.getMessage()));
        }
    }

    /** glyphs.first: where the content folder's glyphs start, the start of the Private Use Area unless moved. */
    private int glyphStart() {
        Object raw = getConfig().get("glyphs.first");
        int first = ai.resourcepack.engine.core.font.GlyphAllocator.FIRST_CODEPOINT;
        if (raw == null) {
            return first;
        }
        // 0xE200 unquoted is a number to YAML; E200 is a string.
        java.util.OptionalInt parsed = raw instanceof Number number
                && number.intValue() >= first
                && number.intValue() <= ai.resourcepack.engine.core.font.GlyphAllocator.LAST_CODEPOINT
                ? java.util.OptionalInt.of(number.intValue())
                : ai.resourcepack.engine.core.font.GlyphAllocator.parseStart(String.valueOf(raw));
        if (parsed.isEmpty()) {
            getLogger().warning(Messages.get("console.general.glyphs-first-in-config-yml", "value", raw));
            return first;
        }
        return parsed.getAsInt();
    }

    /** Writes the Bedrock build where bedrock-export says, for a Geyser on the proxy. */
    private void exportBedrock(ai.resourcepack.engine.core.bedrock.BedrockContent.Result result) {
        Path data = getDataFolder().toPath();
        Path packs = data.resolve(getConfig().getString("bedrock-export.packs", "bedrock-export/packs"));
        Path mappings = data.resolve(getConfig().getString("bedrock-export.mappings", "bedrock-export/custom_mappings"));
        try {
            ai.resourcepack.engine.core.bedrock.BedrockExport.Written written =
                    ai.resourcepack.engine.core.bedrock.BedrockExport.write(result, packs, mappings, defaultBundle);
            if (written.pack() != null && (written.packChanged() || written.mappingsChanged())) {
                getLogger().info(Messages.get("console.general.bedrock-export-geyser-reads-both",
                        "pack", written.pack(),
                        "mappings", (written.mappings() != null ? Messages.get("console.general.and",
                                "mappings", written.mappings()) : ""),
                        "version", (result != null && result.version() != null ? Messages.get("console.general.version",
                                "version", result.version()) : "")));
            }
            getServer().getPluginManager().callEvent(new ai.resourcepack.engine.api.event.BedrockExportEvent(
                    written.pack(), written.mappings(), result == null ? null : result.version(),
                    written.packChanged(), written.mappingsChanged()));
        } catch (java.io.IOException | RuntimeException e) {
            getLogger().warning(Messages.get("console.general.could-not-write-the-bedrock", "error", e.getMessage()));
        }
    }

    /** An item's name without its colour codes, or its id made readable. */
    private static String bedrockName(ItemInfo info) {
        String raw = info.name().orElse(null);
        if (raw != null) {
            // Legacy codes and MiniMessage tags (<red>, <#ff0000>, <gradient:...>):
            // a Bedrock item name is plain text.
            String plain = raw.replaceAll("(?i)&#[0-9a-f]{6}", "").replaceAll("(?i)[&§][0-9a-fk-or]", "")
                    .replaceAll("</?[a-zA-Z#!][^<>]*>", "").trim();
            if (!plain.isEmpty()) {
                return plain;
            }
        }
        String path = info.id().path();
        String last = path.substring(path.lastIndexOf('/') + 1).replace('_', ' ');
        StringBuilder out = new StringBuilder(last.length());
        boolean upper = true;
        for (char c : last.toCharArray()) {
            out.append(upper ? Character.toUpperCase(c) : c);
            upper = c == ' ';
        }
        return out.toString();
    }

    /**
     * The server's own bundles for a player, bottom first: the default one,
     * then the extras {@code bundles:} gives them. Null is somebody still
     * connecting, who has no world or permissions yet.
     */
    private List<BuiltPack> builtFor(Player player) {
        List<String> names = new ArrayList<>();
        if (!defaultBundle.isEmpty()) {
            names.add(defaultBundle);
        }
        names.addAll(extrasFor(player));
        List<BuiltPack> packs = new ArrayList<>(names.size());
        for (String name : names) {
            for (BuiltPack pack : built) {
                if (pack.bundle().equals(name)) {
                    packs.add(pack);
                    break;
                }
            }
        }
        return packs;
    }

    /** Every pack a player should be holding from this server, bottom first. */
    private List<BuiltPack> desiredFor(Player player) {
        if (player != null) {
            extraBundles.put(player.getUniqueId(), extrasFor(player));
        }
        // Their own rig, while the build under it lacks them: see offerOwnRig.
        BuiltPack ownRig = player == null ? null : ownRigs.get(player.getUniqueId());
        if (ownRig != null && (currentRigs == null || currentRigs.has(SkinCache.keyOf(player.getUniqueId())))) {
            ownRig = null;
        }
        // A pushed pack goes on top of the server's own content, and on top of
        // THEIR bundle rather than the claimer's, since somebody sharing a sync
        // may be in a different world - so a pack under test is tried against
        // the server it will actually run on.
        BuiltPack pushedPack = player == null ? null : mergedPush(studioPacks.get(player.getUniqueId()));
        List<BuiltPack> stack = ServerStack.of(builtFor(player), rigPack, ownRig, pushedPack);
        // Published from Studio and served apart (distribution.mode: cdn): under all of it.
        BuiltPack published = distribution == null ? null : distribution.published(player);
        if (published != null) {
            List<BuiltPack> under = new ArrayList<>(stack.size() + 1);
            under.add(published);
            under.addAll(stack);
            stack = under;
        }
        // Whatever another plugin's pack already gave them (Packs.markExternal)
        // is left out; the rest sits on top of that pack instead of ours.
        return player == null ? stack : heldElsewhere.without(player.getUniqueId(), stack);
    }

    /**
     * A Studio push with another plugin's text shader merged into it, served
     * from here, or the push itself when there is nothing to merge. Studio's
     * signed copy cannot carry the merge, so the merged one is a copy this
     * server hosts, sent in its place: still one pack.
     */
    private BuiltPack mergedPush(BuiltPack pushed) {
        if (pushed == null || packHost == null || !packHost.running()) {
            return pushed;
        }
        String bundle = "studio-merged-" + pushed.sha1().substring(0, Math.min(12, pushed.sha1().length()));
        BuiltPack merged = shaderClashes.merged(pushed, Messages.get("console.general.pack-pushed-from-studio"), bundle,
                mergedFolder().resolve(bundle + ".zip"));
        if (merged != pushed && servedMerges.add(merged.bundle() + "|" + merged.sha1())) {
            packHost.register(merged);
        }
        return merged;
    }

    /** Where our packs with another plugin's text shader merged in are written. */
    private java.nio.file.Path mergedFolder() {
        return getDataFolder().toPath().resolve("output").resolve("merged");
    }

    /** {@code packs} with another plugin's text shader merged into each that has one of its own. */
    private List<BuiltPack> withMergedShaders(List<BuiltPack> packs) {
        List<BuiltPack> out = new ArrayList<>(packs.size());
        for (BuiltPack pack : packs) {
            out.add(shaderClashes.merged(pack,
                    Messages.get("console.general.rp-engines-bundle", "bundle", pack.bundle()), pack.bundle(),
                    mergedFolder().resolve(pack.bundle() + ".zip")));
        }
        return out;
    }

    /**
     * Tells studio who is here, on a server that holds the trusted token.
     *
     * <p>What it buys: a push addressed to a player by uuid, with nobody
     * typing a code. A server without the token announces nothing and pairs
     * the ordinary way.
     */
    private void announcePresence(Player player, boolean here) {
        if (sync == null || !sync.announcesPresence()) {
            return;
        }
        if (here) {
            sync.present(player.getUniqueId(), player.getName(),
                    bedrock.isBedrock(player.getUniqueId()),
                    ai.resourcepack.engine.core.sync.PlayerCape.token(player),
                    joinedAt.getOrDefault(player.getUniqueId(), 0L));
        } else {
            sync.gone(player.getUniqueId());
        }
    }

    /**
     * Everybody online, announced again.
     *
     * <p>Run each time the socket to studio comes up. The far end keys presence
     * to the socket that announced it, so a reconnect — studio redeployed, an
     * idle close, a blip — silently forgot every player here, and a permalinked
     * player was told to join a server they were standing on until this server
     * restarted. Scheduled onto the main thread because the socket's thread
     * is the one calling.
     */
    private void announceEveryone() {
        Tasks.global(this, () -> {
            for (Player player : getServer().getOnlinePlayers()) {
                announcePresence(player, true);
            }
        });
    }

    /**
     * Everybody online who holds a code, claimed back down a socket that has
     * just opened. See {@link #relinkSync}.
     */
    private void relinkEveryone() {
        Tasks.global(this, () -> {
            for (Player player : getServer().getOnlinePlayers()) {
                relinkSync(player);
            }
        });
    }

    /**
     * Picks a player's sync back up: on a socket that has just opened, and as
     * they join.
     *
     * <p>A claim outlives a quit (see {@code SyncClient}), but the sync group
     * does not: it ends when its owner leaves, which is what takes the pack
     * back off everybody they were sharing with. So the group is started
     * again here, owner only, and its roster told to studio. The code goes
     * down the socket again only if this socket has not said it yet, which is
     * after a drop or a restart; studio's pairing service then hands it back
     * to the same player.
     *
     * <p>On the global region, where every other touch of the group happens
     * ({@code /rp sync} runs there too).
     */
    private void relinkSync(Player player) {
        List<String> codes = sync.codesOf(player.getName());
        if (codes.isEmpty()) {
            return;
        }
        sync.relink(player.getName(), bedrock.isBedrock(player.getUniqueId()));
        for (String code : codes) {
            if (!group.owner(code).isPresent()) {
                group.claim(code, player.getName()).ifPresent(old -> {
                    // A uuid row (a trusted server's) is not unlinkable; its
                    // roster is emptied instead, as /rp sync does.
                    if (ai.resourcepack.engine.core.sync.SyncCodes.isUuid(old)) {
                        announceMembers(old);
                    }
                });
            }
            announceMembers(code);
        }
    }

    /**
     * Studio's pairing service says {@code code} is over for good: ended in
     * Studio, or lost too long ago to claim back. The group goes with it, and
     * its owner is told how to start again rather than waiting on pushes that
     * will never come.
     */
    private void syncEnded(String code, String name) {
        Tasks.global(this, () -> {
            if (group.owner(code).filter(owner -> owner.equalsIgnoreCase(name)).isPresent()) {
                group.stop(name);
            }
            Player player = getServer().getPlayerExact(name);
            if (player != null) {
                EngineCommand.say(player, Messages.get("commands.general.your-studio-sync-on-code", "code", code));
            }
        });
    }

    /**
     * Between tries of a pack host that is busy or broken. Short, because
     * nobody has our packs until it settles; a failed upload is served from
     * here and tried again later. See {@link PackHost}.
     */
    private static final long UPLOAD_RETRY_MILLIS = 1_500L;

    /** The longest a join waits for its skin before sending the packs without it: two seconds. */
    private static final long JOIN_SKIN_WAIT_TICKS = 40L;

    /** How many times, two ticks apart, a join looks for RPE Proxy before sending the packs itself. */
    private static final int PROXY_WAIT_TRIES = 20;

    private void waitForProxy(Player player, int tries) {
        Tasks.onLater(this, player, () -> {
            if (stale(player) || !player.isOnline() || !awaitingProxy.contains(player.getUniqueId())) {
                return;
            }
            boolean carried = proxyBridge.carries(player);
            if (!carried && tries < PROXY_WAIT_TRIES) {
                waitForProxy(player, tries + 1);
                return;
            }
            if (!carried && !warnedNoProxy) {
                warnedNoProxy = true;
                getLogger().warning(Messages.get("console.general.connection-does-not-run-through",
                        "player", player.getName()));
            }
            awaitingProxy.remove(player.getUniqueId());
            releasePacks(player);
        }, 2L);
    }

    /** What a join sends, which send.on-join turns off. */
    private void sendAtJoin(Player joined) {
        // Held for a moment while their skin is fetched, when it is one this
        // server's pack has no rig for: the pack that shows them their own rig
        // can then go in the same send as everything else, one loading screen
        // rather than two. offerOwnRig releases them; the timer is for a fetch
        // that is slow or fails.
        holdingPacks.add(joined.getUniqueId());
        if (proxyBridge != null && !proxyBridge.carries(joined) && !bedrock.isBedrock(joined.getUniqueId())) {
            // The proxy says it is there by adding its channel to the ones the
            // player's game listens on, which reaches this server a moment
            // after the join. Sending before it does would send them here.
            awaitingProxy.add(joined.getUniqueId());
            waitForProxy(joined, 0);
        }
        if (sendDelayTicks > 0) {
            // send.delay: nothing goes before it has run out, whatever else
            // would have released them sooner; this timer releases them then.
            sendNotBefore.put(joined.getUniqueId(), System.currentTimeMillis() + sendDelayTicks * 50L);
            Tasks.onLater(this, joined, () -> {
                // Said to be over rather than left to the clock: ticks and
                // milliseconds do not agree to the millisecond, and a timer
                // that came in just short of it released nobody, ever.
                if (!stale(joined)) {
                    sendNotBefore.remove(joined.getUniqueId());
                }
                releasePacks(joined);
            }, sendDelayTicks);
        }
        // Only when a bundle actually carries a merged shader, or another
        // plugin here has been seen sending a pack of its own at join:
        // everywhere else (nearly every server) a join sends at once, as it
        // always did.
        if ((waitsForOthers() || joinOrder().waits()) && delivery.stacks() && !bedrock.isBedrock(joined.getUniqueId())) {
            awaitingOthers.add(joined.getUniqueId());
            Tasks.onLater(this, joined, () -> {
                if (!stale(joined) && awaitingOthers.contains(joined.getUniqueId()) && joinOrder().waited(false)) {
                    getLogger().info(Messages.get("console.general.no-other-plugin-has-sent"));
                }
                releaseForOthers(joined);
            }, OTHERS_WAIT_TICKS);
        }
        SkinCache.Noticed skin = skinCache == null ? SkinCache.Noticed.SETTLED : skinCache.noticed(joined);
        announcePresence(joined, true);
        if (skin == SkinCache.Noticed.FETCHING && currentRigs != null && currentRigs.count() > 0
                && !currentRigs.has(SkinCache.keyOf(joined.getUniqueId()))
                && rigSkinsInPack()
                && delivery.stacks() && !bedrock.isBedrock(joined.getUniqueId())) {
            Tasks.onLater(this, joined, () -> releasePacks(joined), JOIN_SKIN_WAIT_TICKS);
        } else {
            releasePacks(joined);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        // putIfAbsent: a Geyser transfer skips onQuit, so the entry it left is
        // the real start of that session and this join is not.
        joinedAt.putIfAbsent(event.getPlayer().getUniqueId(), System.currentTimeMillis());
        Player joined = event.getPlayer();
        if (delivery != null && delivery.stacks()) {
            PackClears.watch(joined, pack -> delivery.sentHere(joined, pack)
                    || ai.resourcepack.common.shader.SiblingPacks.fromSibling(this, pack), at -> {
                if (isEnabled()) {
                    Tasks.on(this, joined, () -> sendAfterClear(joined, at));
                }
            });
        }
        if (!sendOnJoin) {
            // send.on-join off: nothing goes at join. Whatever went before it
            // (send.before-join) is what they hold until a plugin or a command
            // sends more. The skin is still noticed, for everybody's rigs.
            if (skinCache != null) {
                skinCache.noticed(joined);
            }
            announcePresence(joined, true);
        } else {
            sendAtJoin(joined);
            // Not behind RPE Proxy: on a server switch they hold the packs already, and nothing says so here.
            if (!bedrock.isBedrock(joined.getUniqueId()) && !awaitingProxy.contains(joined.getUniqueId())
                    && !delivery.viaProxy(joined)) {
                firstPacks.joined(joined.getUniqueId(), System.currentTimeMillis());
            }
        }
        // Their Studio sync, if they had one when they left (or before a
        // restart): the group back, and the code relinked if the socket to
        // Studio dropped in the meantime.
        if (sync != null && !sync.codesOf(joined.getName()).isEmpty()) {
            Tasks.global(this, () -> {
                if (joined.isOnline()) {
                    relinkSync(joined);
                }
            });
        }
        // JOIN-triggered overlays, a tick later, to be after the join. The pack
        // is still being applied at this moment (`sendAtJoin` above is what
        // starts it), and an overlay drawn before the client has the font is a
        // run of missing-glyph boxes: `firstPacks` keeps it off the screen
        // until the client says it has loaded.
        Tasks.on(this, event.getPlayer(), () -> {
            if (event.getPlayer().isOnline()) {
                overlayRuntime.onJoin(event.getPlayer());
                shaderClashes.onJoin(event.getPlayer());
            }
        });
    }

    /**
     * Sends a player our packs again, on top, when another plugin's pack
     * reaches them after ours.
     *
     * <p>Two plugins send packs here and only one of them knows about the
     * other. A plugin that sends with {@code setResourcePack} (BetterHud does)
     * clears every pack the player holds from this server first, ours
     * included, so they vanish from the client with nothing to say so; one
     * that stacks its pack on ours wins every file both replace, the merged
     * text shader among them. Either way, ours go back on top, unless theirs is
     * only ever an answer to ours ({@link RaiseRules}), so two plugins doing
     * the same cannot take turns forever.
     */
    private void keepOursOnTop(Player player, UUID pack, String status) {
        if (pack == null || !status.equals("ACCEPTED") || delivery.sentHere(player, pack)) {
            return;
        }
        org.bukkit.plugin.Plugin sibling = ai.resourcepack.common.shader.SiblingPacks.owner(this, pack);
        if (sibling != null && !shaderClashes.mergedWith(sibling.getName())) {
            // Another plugin of ours stacks its pack beside ours and never
            // takes ours off, so there is nothing to put back. Unless ours
            // carries its shaders (MC GUI's, Dialog Engine's): then ours on
            // top draws both, and theirs on top draws only theirs.
            return;
        }
        // A release of one of our plugins that knows ours carries its shaders,
        // all of them, never sends its own again to get above ours, only when it has built
        // a new one, so ours goes back above it every time. One from before
        // does (MC GUI before 0.9 as a page opens), and is answered once.
        if (sibling != null && ai.resourcepack.common.shader.SiblingPacks.carriedBy(this, pack).orElse(false)) {
            // It says it replaces nothing ours does: as good above ours as below.
            return;
        }
        boolean speaks = ai.resourcepack.common.shader.SiblingPacks.speaks(sibling);
        long now = System.currentTimeMillis();
        if (sibling == null
                ? !raises.allows(player.getUniqueId(), pack, now)
                : !raisedOver.computeIfAbsent(player.getUniqueId(), k -> ConcurrentHashMap.newKeySet()).add(pack)
                        && !speaks) {
            return;
        }
        if (awaitingOthers.contains(player.getUniqueId())) {
            // The case the join waited for: theirs first, then ours, on top.
            // Now, not a tick later: a client that has their pack cached loads
            // it at once, and ours have to reach it before it does to share
            // the one reload.
            if (sibling == null) {
                joinOrder().waited(true);
            } else if (joinOrder().waits()) {
                // One of ours has arrived, and a stranger's is still to come:
                // its arrival, or the end of the wait, sends ours.
                return;
            }
            // With send.before-join they came in holding ours already, and
            // theirs has just taken them off or gone on top of them. Believed
            // to be still there, nothing was sent, and everything of ours was
            // black and pink until they rejoined. Whatever releases them next
            // now sends the lot, be it this or the skin they are also held for.
            delivery.retract(player);
            releaseForOthers(player);
            return;
        }
        if (sibling != null && !speaks) {
            // Sent again by a release that would only send its own again over
            // ours the next time its screen opens: left where it is.
            return;
        }
        if (sibling != null && !shaderClashes.carries(sibling.getName())) {
            // Ours has only some of its shaders, the rest having been refused,
            // so it did send its own again to draw its screen. Ours going back
            // on top would close that screen, every time it is opened.
            return;
        }
        // A tick later, so their pack is in the client's list before ours go above it.
        Tasks.on(this, player, () -> {
            if (!player.isOnline() || stale(player)) {
                return;
            }
            if (holdingPacks.contains(player.getUniqueId())) {
                // Still held for their skin: that sends ours in a moment, all
                // of them, and not only what send.before-join left out.
                delivery.retract(player);
                return;
            }
            if (delivery.restack(player, desiredFor(player))) {
                raises.raised(player.getUniqueId(), System.currentTimeMillis());
                getLogger().info(Messages.get("console.general.another-plugin-sent-a-resource",
                        "player", player.getName()));
                // Sent as they joined, by a plugin that is not ours: the next
                // join can wait for it. One sent later (a world change, a
                // menu opening) is nothing a join could have waited for.
                Long joined = joinedAt.get(player.getUniqueId());
                if (sibling == null && joined != null && System.currentTimeMillis() - joined < JOIN_WINDOW_MILLIS
                        && joinOrder().sawLate()) {
                    getLogger().info(Messages.get("console.general.from-the-next-join-on"));
                }
            }
        });
    }

    /** The id {@link RaiseRules} knows "every pack taken off" by. */
    private static final UUID EVERY_PACK = new UUID(0, 0);

    /** Another plugin took every pack off a player, ours included, and put none of its own on. */
    private void sendAfterClear(Player player, long at) {
        UUID id = player.getUniqueId();
        if (!player.isOnline() || stale(player) || delivery.viaProxy(player) || sessions.held(id).isEmpty()
                || raises.raisedSince(id, at) || !raises.allows(id, EVERY_PACK, System.currentTimeMillis())) {
            return;
        }
        if (holdingPacks.contains(id)) {
            delivery.retract(player);
        } else if (delivery.restack(player, desiredFor(player))) {
            raises.raised(id, System.currentTimeMillis());
        }
    }

    /** How long after a join another plugin's pack still counts as one it sends at join. */
    private static final long JOIN_WINDOW_MILLIS = 20_000L;

    /** Whether joins wait for another plugin's pack first: learned from one arriving after ours. */
    private ai.resourcepack.common.host.JoinOrder joinOrder;

    private synchronized ai.resourcepack.common.host.JoinOrder joinOrder() {
        if (joinOrder == null) {
            joinOrder = new ai.resourcepack.common.host.JoinOrder(
                    getDataFolder().toPath().resolve("cache").resolve("waits-for-other-packs.txt"));
        }
        return joinOrder;
    }

    /**
     * What a client said about a pack, so a rebake can tell a player whose
     * download is still running from one who already has a working pack. See
     * {@link PackDelivery#resendUnfinished}.
     */
    @EventHandler
    public void onPackStatus(org.bukkit.event.player.PlayerResourcePackStatusEvent event) {
        if (delivery == null) {
            return;
        }
        UUID player = event.getPlayer().getUniqueId();
        UUID pack = delivery.statusId(event);
        // By name, for the reason DistributionManager.onPackStatus gives: an
        // enum switch naming a constant this server lacks fails the class.
        keepOursOnTop(event.getPlayer(), pack, event.getStatus().name());
        if (delivery.sentHere(event.getPlayer(), pack)) {
            raises.heard(player, System.currentTimeMillis());
        }
        // Every status, not only failures: which send a failure is about is
        // told by what the client said before it. See DownloadFallback.
        boolean fellBack = delivery.fallBack(event.getPlayer(), pack, event.getStatus().name());
        switch (event.getStatus().name()) {
            case "SUCCESSFULLY_LOADED":
                delivery.loads().confirmed(player, pack);
                drawAfterLoad(event.getPlayer());
                break;
            case "DECLINED":
                delivery.loads().declined(player, pack);
                drawAfterLoad(event.getPlayer());
                break;
            case "FAILED_DOWNLOAD":
            case "INVALID_URL":
                // Settles nothing either, but the client is the only one who
                // saw it fail, and without this the console stays silent.
                if (!fellBack) {
                    delivery.failed(event.getPlayer(), pack, event.getStatus().name());
                    sendFailedAgain(event.getPlayer(), pack);
                }
                break;
            case "FAILED_RELOAD":
            case "DISCARDED":
                // A client that fails to download one pack throws away every
                // other it was still loading, another plugin's failure taking
                // ours with it, and says DISCARDED for each.
                if (!fellBack) {
                    sendFailedAgain(event.getPlayer(), pack);
                }
                break;
            default:
                // Progress - settles nothing.
                firstPacks.heard(player, System.currentTimeMillis());
        }
    }

    /**
     * Sends a player the packs their client could not load once more, a little
     * later. Nothing ever did: one download that broke off, ours or another
     * plugin's, and everything of ours was black and pink until they rejoined.
     */
    private void sendFailedAgain(Player player, UUID pack) {
        UUID id = player.getUniqueId();
        if (pack != null && !delivery.sentHere(player, pack)) {
            // Somebody else's. Ours, if it took them with it, are answered for themselves.
            return;
        }
        delivery.loads().failed(id, pack);
        long wait = packRetries.next(id, System.currentTimeMillis());
        if (wait < 0) {
            if (wait == PackRetries.GIVE_UP) {
                firstPacks.done(id);
            }
            return;
        }
        Tasks.onLater(this, player, () -> {
            packRetries.fired(id);
            if (!isEnabled() || stale(player) || !player.isOnline() || holdingPacks.contains(id)) {
                return;
            }
            delivery.resendFailed(player, desiredFor(player));
        }, wait);
    }

    /** Draws a HUD the moment the last pack of a join has loaded; the scoreboard and boss bars look every tick or two. */
    private void drawAfterLoad(Player player) {
        if (!overlayRuntime.waiting(player)) {
            overlayRuntime.draw(player);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        // The Bedrock session ends either way — a transfer reconnects as a new
        // one, with none of the rigs the old one was drawing.
        bedrock.forget(event.getPlayer().getUniqueId());
        if (reconnecting.remove(event.getPlayer().getUniqueId())) {
            // A Geyser transfer, not a departure. Everything below would undo
            // an apply that is still in flight.
            return;
        }
        joinedAt.remove(event.getPlayer().getUniqueId());
        firstPacks.done(event.getPlayer().getUniqueId());
        raisedOver.remove(event.getPlayer().getUniqueId());
        raises.forget(event.getPlayer().getUniqueId());
        announcePresence(event.getPlayer(), false);
        overlays.clear(event.getPlayer());
        if (liquidCommands != null) {
            liquidCommands.forget(event.getPlayer().getUniqueId());
        }
        if (liquids != null) {
            // Dropped rather than reported as leaving: they did not come out
            // of the acid, they left, and a listener told otherwise would
            // undo something for somebody who is not here.
            liquids.forget(event.getPlayer().getUniqueId());
        }
        // A client drops its packs on disconnect, so believing otherwise would
        // mean sending nothing to somebody who has nothing.
        sessions.forget(event.getPlayer().getUniqueId());
        heldElsewhere.forget(event.getPlayer().getUniqueId());
        extraBundles.remove(event.getPlayer().getUniqueId());
        delivery.loads().forget(event.getPlayer().getUniqueId());
        packRetries.forget(event.getPlayer().getUniqueId());
        delivery.forget(event.getPlayer().getUniqueId());
        studioPacks.remove(event.getPlayer().getUniqueId());
        holdingPacks.remove(event.getPlayer().getUniqueId());
        sendNotBefore.remove(event.getPlayer().getUniqueId());
        awaitingProxy.remove(event.getPlayer().getUniqueId());
        awaitingOthers.remove(event.getPlayer().getUniqueId());
        heldOnlyForOthers.remove(event.getPlayer().getUniqueId());
        dropOwnRig(event.getPlayer().getUniqueId());
        // A push nobody holds any more leaves the catalogue, unless it is the
        // last one (kept on disk) or the one this server publishes.
        if (pushedPacks.release(event.getPlayer().getUniqueId())) {
            registerPushedContent();
        }
        if (distribution != null) {
            distribution.forget(event.getPlayer().getUniqueId());
        }
        if (sync != null) {
            // If they owned a sync it ends and everybody on it loses the pack,
            // because nobody inherits one. That is the whole reason this is a
            // sync rather than a party.
            for (String name : group.forget(event.getPlayer().getName())) {
                unpush(name);
            }
            // The CLAIM stays, so the pairing is still theirs when they come
            // back (relinkSync): a push meanwhile fails as player-offline,
            // which is the truth. It used to be unlinked here, which ended the
            // sync on every quit. Its roster is emptied, since the friends on
            // it have just lost the pack.
            for (String code : sync.codesOf(event.getPlayer().getName())) {
                announceMembers(code);
            }
        }
    }

}
