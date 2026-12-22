package ai.resourcepack.engine.core.sync;

import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.Regions;
import java.util.function.IntConsumer;
import java.util.ArrayList;
import ai.resourcepack.engine.api.BuiltPack;
import ai.resourcepack.engine.api.MergeResult;
import ai.resourcepack.engine.core.command.EngineCommand;
import ai.resourcepack.engine.core.emote.EmoteStore;
import ai.resourcepack.engine.core.model.RigStore;
import ai.resourcepack.engine.core.skin.SkinApplier;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.logging.Logger;

/**
 * The four things Studio can ask a paired server to do: apply a pack, run a
 * give, put a skin on somebody, and say something in chat.
 *
 * <p>Each arrives on the websocket thread, so everything that touches a player
 * hops back to the main thread. Downloading deliberately does not: a pack is
 * megabytes, and blocking the server on it would be a lag spike every time
 * somebody clicks push in the panel. Nor does it happen on the websocket
 * thread itself — see {@link #onPush}.
 *
 * <p>All four answer the far end either way. A push that reaches nobody is a
 * failure with a reason, not a silence — the panel is a person waiting to see
 * whether the thing they clicked worked.
 */
public final class StudioRelay {

    private final Plugin plugin;
    private final Logger log;
    private final SyncClient sync;
    private final SyncGroup group;
    private final RigStore rigs;
    private final EmoteStore emotes;
    private final StudioContent content;
    private final SkinApplier skins;
    private final Path output;
    /** Serves a freshly downloaded pack. */
    private final Consumer<BuiltPack> register;
    /** Puts it on one player, stacked over whatever the server gave them. */
    private final BiConsumer<Player, BuiltPack> deliver;
    /** Puts a push's named content into the registry. Main thread. */
    private Runnable registerContent = () -> { };
    /**
     * Where pushes are fetched, off the socket's read thread.
     *
     * <p>A few at once, daemon, and shut down with the plugin. Bounded because
     * each one is a download of up to {@code StudioPush.MAX_BYTES}, and a
     * server cannot usefully fetch more than a handful of packs at a time.
     */
    private final java.util.concurrent.ExecutorService pushes =
            java.util.concurrent.Executors.newFixedThreadPool(3, task -> {
                Thread thread = new Thread(task, "rpengine-studio-push");
                thread.setDaemon(true);
                return thread;
            });

    /**
     * Held while a push's manifests are merged into the stores.
     *
     * <p>Pushes are fetched side by side now, and the stores were only ever
     * written from the one socket thread; two merges into one map at once is a
     * corrupted map.
     */
    private final Object merging = new Object();

    /** Every push still in use and who holds which. See {@link PushedPacks}. */
    private PushedPacks packs = new PushedPacks();

    /** Who is on Bedrock, and how to hand them a .mcpack. */
    private ai.resourcepack.engine.core.distribution.BedrockSupport bedrock =
            ai.resourcepack.engine.core.distribution.BedrockSupport.NONE;

    public StudioRelay(Plugin plugin, SyncClient sync, SyncGroup group, RigStore rigs,
                       EmoteStore emotes, StudioContent content, SkinApplier skins, Path output,
                       Consumer<BuiltPack> register, BiConsumer<Player, BuiltPack> deliver) {
        this.plugin = plugin;
        this.log = plugin.getLogger();
        this.sync = sync;
        this.group = group;
        this.rigs = rigs;
        this.emotes = emotes;
        this.content = content;
        this.skins = skins;
        this.output = output;
        this.register = register;
        this.deliver = deliver;
    }

    /**
     * What to run on the main thread to register a push's named content.
     *
     * <p>Set after construction because it is the plugin's registry this
     * writes into, and the plugin builds this object before it has finished
     * building itself.
     */
    public void onBedrock(ai.resourcepack.engine.core.distribution.BedrockSupport bedrock) {
        this.bedrock = bedrock == null ? ai.resourcepack.engine.core.distribution.BedrockSupport.NONE : bedrock;
    }

    public void onContent(Runnable register) {
        this.registerContent = register == null ? () -> { } : register;
    }

    /** Where each push's own content is kept, and who is holding it. Set once at start-up. */
    public void onPacks(PushedPacks packs) {
        this.packs = packs == null ? new PushedPacks() : packs;
    }

    /**
     * A pack: fetch it, serve it, put it on whoever is on the ref.
     *
     * <p><strong>Returns at once; the push happens on a worker.</strong> This is
     * called on the websocket's one read thread, and a push used to download
     * right here — so on a server where several people sync, one person's tens
     * of megabytes held up everybody else's push, give and skin until it
     * finished, long enough for the far end to report theirs as timed out and
     * for the socket's keep-alive to go unanswered.
     */
    public void onPush(String code, String payload) {
        try {
            pushes.execute(() -> {
                try {
                    push(code, payload);
                } catch (RuntimeException e) {
                    log.log(java.util.logging.Level.WARNING, Messages.get("console.sync.studio-push-failed"), e);
                    sync.failed(code, "exception");
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException closed) {
            // The plugin is going away.
            sync.failed(code, "exception");
        }
    }

    /** Stops taking pushes. Called when the plugin disables. */
    public void close() {
        pushes.shutdownNow();
    }

    private void push(String code, String payload) {
        if (!known(code)) {
            sync.failed(code, "unknown-code");
            return;
        }
        // <strong>All four downloads at once, and that is about a clock rather
        // than about throughput.</strong> The far end holds the HTTP request
        // that started this push open until the ack below goes back, and
        // reports a failure to the person watching if it does not arrive in
        // time. Fetched one after another, the three small manifests put three
        // full round trips in front of the pack — which is itself tens of
        // megabytes once a pack carries emote rigs — and the sum ran past that
        // window on an ordinary connection. A push that had worked was then
        // reported as having timed out, and the retry it provoked raced the
        // first one.
        //
        // Nothing here shares state: three different stores, three different
        // URLs, and a pack that lands in a file of its own. The MERGES are
        // still done in order on this thread once everything is in hand, so
        // what is registered does not depend on which download finished first.
        CompletableFuture<Optional<String>> rigsJson =
                fetchAsync(StudioPush.rigsUrl(payload));
        CompletableFuture<Optional<String>> emotesJson =
                fetchAsync(StudioPush.emotesUrl(payload));
        CompletableFuture<Optional<String>> contentJson =
                fetchAsync(StudioPush.contentUrl(payload));

        StudioPush.Fetch fetched = StudioPush.fetch(payload, output);

        // The manifests first: a pack whose art arrives without its keyframes
        // is a pack somebody can wear and not emote in, and the two came down
        // the same push. Different slots of it — see StudioPush.
        Optional<String> rigsText = joined(rigsJson);
        Optional<String> emotesText = joined(emotesJson);
        Optional<String> contentText = joined(contentJson);
        // Console commands only from somebody trusted with them, and never on
        // the public test server; see trusts and StudioContent.withoutConsole.
        // An untrusted push is then READ untrusted too (updateFromJson below),
        // which also leaves out what would reach every player.
        Player owner = syncOwner(code);
        boolean trusted = trusts(owner);
        int removed = 0;
        if (contentText.isPresent() && !trusted) {
            StudioContent.Stripped stripped = StudioContent.withoutConsole(contentText.get());
            if (stripped.removed() > 0) {
                contentText = Optional.of(stripped.json());
                removed = stripped.removed();
            }
        }
        StudioContent[] arrived = new StudioContent[1];
        int[] dropped = {removed};
        synchronized (merging) {
            rigsText.ifPresent(json -> merged("Rigs", rigs.updateFromJson(json), () -> rigs.save(log)));
            emotesText.ifPresent(json -> merged("Emotes", emotes.updateFromJson(json), () -> emotes.save(log)));
            // What the pack holds that a command can name. Registered on the main
            // thread below with everything else that touches shared state.
            //
            // Snapshotted here, under the lock, because the store is the LAST
            // push and the next one may already be waiting to replace it. The
            // snapshot is what the recipients of THIS push are shown.
            contentText.ifPresent(json -> {
                MergeResult result = content.updateFromJson(json, log, trusted);
                merged(Messages.get("console.sync.pushed-content"), result, () -> content.save(log));
                if (result.ok()) {
                    arrived[0] = content.snapshot();
                    dropped[0] += content.droppedCommands();
                }
            });
        }
        StudioContent own = arrived[0];

        // The Bedrock twin, for recipients who joined through Geyser. Studio
        // builds one whenever any recipient might be Bedrock; a Bedrock player
        // cannot load the Java zip, so for them this slot IS the push.
        Optional<String> bedrockUrl = StudioPush.bedrockUrl(payload);
        BuiltPack pack = fetched.pack().orElse(null);
        if (pack == null && bedrockUrl.isEmpty()) {
            sync.failed(code, fetched.reason());
            return;
        }
        // A push with no content manifest still holds its recipients to it:
        // they are wearing a pack with nothing in it a command can name, and
        // somebody else's pushed screens are no more theirs than before.
        String packId = own == null ? "" : own.packId();
        onMainThread(() -> {
            if (own != null) {
                packs.arrived(own);
            }
            if (pack != null) register.accept(pack);
            if (dropped[0] > 0) {
                log.warning(Messages.get("console.sync.left-console-command-s-out",
                        "dropped", dropped[0],
                        "owner", (owner == null ? Messages.get("console.sync.player-who-is-not-online") : owner.getName()),
                        "reason", (sync.announcesPresence() ? Messages.get("console.sync.this-server-never-runs-a") : Messages.get("console.sync.who-does-not-have",
                                "permission", CONSOLE_PERMISSION))));
                if (owner != null) {
                    Player tell = owner;
                    Tasks.on(plugin, tell, () -> EngineCommand.say(tell, sync.announcesPresence()
                            ? Messages.get("commands.sync.console-commands-in-your-pack")
                            : Messages.get("commands.sync.console-commands-in-your-pack-dialog",
                                    "permission", CONSOLE_PERMISSION)));
                }
            }
            eachRecipient(code, player -> {
                boolean reachedThem = deliverTo(player, pack, bedrockUrl);
                if (reachedThem) {
                    packs.hold(player.getUniqueId(), packId);
                }
                return reachedThem;
            }, reached -> {
                // After the recipients are recorded, since who holds what is what
                // decides which pushes are still in the catalogue.
                registerContent.run();
                answer(reached, () -> sync.applied(code),
                        why -> sync.failed(code, pack == null ? fetched.reason() : why));
            });
        });
    }

    /** Puts one push on one player: the Bedrock twin for a Geyser player, the zip for everybody else. */
    private boolean deliverTo(Player player, BuiltPack pack, Optional<String> bedrockUrl) {
        if (bedrock.isBedrock(player.getUniqueId())) {
            if (bedrockUrl.isEmpty()) {
                EngineCommand.say(player, Messages.get("commands.sync.studio-pushed-a-pack-but"));
                return false;
            }
            // A Bedrock client only loads packs while joining, so this
            // reconnects them; see GeyserBridge.applyPack.
            EngineCommand.say(player, Messages.get("commands.sync.studio-pushed-a-pack-reconnecting"));
            return bedrock.applyPack(player, bedrockUrl.get());
        }
        if (pack == null) return false;
        deliver.accept(player, pack);
        EngineCommand.say(player, Messages.get("commands.sync.studio-pushed-a-pack"));
        return true;
    }

    /** A give-command, run as the console against whoever the ref names. */
    public void onGive(String code, String command) {
        if (!known(code)) {
            sync.giveFailed(code, "unknown-code");
            return;
        }
        onMainThread(() -> {
            Player player = addressee(code);
            if (player == null) {
                sync.giveFailed(code, "player-offline");
                return;
            }
            // The console runs this, so only the handful of shapes Studio
            // actually sends get through; see GiveCommands.
            Optional<String> refused = GiveCommands.refusal(command, player.getName());
            if (refused.isPresent()) {
                log.warning(Messages.get("console.sync.refused-a-studio-give-for",
                        "player", player.getName(), "refused", refused.get(), "command", command));
                sync.giveFailed(code, "not-allowed");
                return;
            }
            try {
                // "execute at" so that @p in the command resolves against the
                // player's own position rather than the console's, which is
                // nowhere.
                String resolved = command.startsWith("/") ? command.substring(1) : command;
                plugin.getServer().dispatchCommand(plugin.getServer().getConsoleSender(),
                        "execute at " + player.getName() + " run " + resolved);
                sync.given(code);
            } catch (RuntimeException e) {
                log.warning(Messages.get("console.sync.studio-give-failed", "error", e.getMessage()));
                sync.giveFailed(code, "exception");
            }
        });
    }

    /**
     * A signed skin: the player wears it.
     *
     * <p>The value and signature are Mojang's own, fetched and signed by
     * studio. Nothing here validates them beyond their shape — the game does
     * that when the profile is applied, and a second opinion invented here
     * would be a guess about somebody else's cryptography.
     */
    public void onSkin(String code, String payload) {
        String[] texture = payload.split(" ", 2);
        if (texture.length < 2 || texture[0].isEmpty() || texture[1].isEmpty()) {
            sync.skinFailed(code, "bad-payload");
            return;
        }
        onMainThread(() -> {
            eachRecipient(code, player -> skins.apply(player, texture[0], texture[1]).ok,
                    worn -> answer(worn, () -> sync.skinned(code), why -> sync.skinFailed(code, why)));
        });
    }

    /**
     * A line of chat — usually that a model somebody walked away from has
     * finished.
     *
     * <p>The payload is JSON because a notification is prose and its fields
     * contain spaces. The shape is the plugin's to own, which is why the
     * wording is here and not in the protocol.
     */
    public void onTell(String code, String json) {
        String title = string(json, "title");
        if (title == null) {
            sync.tellFailed(code, "bad-payload");
            return;
        }
        String body = string(json, "body");
        String url = string(json, "url");
        onMainThread(() -> {
            eachRecipient(code, player -> {
                for (String line : List.of(title, body == null ? "" : body, url == null ? "" : url)) {
                    // Plain text: a notification quotes other people (an
                    // inviter's name, a pack's), and a colour code in one
                    // could dress it up as a line from the server.
                    String plain = line.replace('§', ' ').replaceAll("\\p{Cntrl}", " ").trim();
                    if (!plain.isEmpty()) {
                        EngineCommand.say(player, plain);
                    }
                }
                return true;
            }, told -> answer(told, () -> sync.told(code), why -> sync.tellFailed(code, why)));
        });
    }

    /** On the main thread, or Folia's global region; anything per player goes through {@link #eachRecipient}. */
    private void onMainThread(Runnable work) {
        Tasks.global(plugin, work);
    }

    /**
     * Starts one manifest download, or answers immediately when the push
     * carried no such slot.
     *
     * <p>On the common pool rather than a pool of our own: there are at most
     * three of these in flight per push, they are pure I/O, and a plugin that
     * spawns an executor for something this small is a thread nobody shuts
     * down. Nothing here touches Bukkit — the results are merged back on the
     * websocket thread and applied on the main one.
     */
    private static CompletableFuture<Optional<String>> fetchAsync(Optional<String> url) {
        if (url.isEmpty()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        String address = url.get();
        return CompletableFuture.supplyAsync(() -> StudioPush.fetchText(address));
    }

    /**
     * What a manifest download came back with, or empty if it could not be
     * had.
     *
     * <p>A failed one costs its own manifest and nothing else, which is the
     * rule {@link StudioPush#fetchText} already follows for a bad response —
     * the pack is still worth delivering without one of the three, and the
     * next push replaces it.
     */
    private Optional<String> joined(CompletableFuture<Optional<String>> pending) {
        try {
            return pending.join();
        } catch (CompletionException | CancellationException e) {
            log.warning(Messages.get("console.sync.pushed-manifest-could-not-be", "error", e.getMessage()));
            return Optional.empty();
        }
    }

    /**
     * Whether a ref names anybody at all, which is the whole of
     * {@code unknown-code}.
     *
     * <p><strong>A uuid always does.</strong> It is not checked against the
     * claimed codes, because reaching a player who never typed one is the
     * point of it: studio addresses a party by uuid the moment there is more
     * than one person on a sync, and it addresses a notification or a skin by
     * uuid always. Answering {@code unknown-code} for somebody standing right
     * there is what this shape used to do.
     */
    private boolean known(String ref) {
        return SyncCodes.isUuid(ref) || sync.claimant(ref) != null;
    }

    /** What a push's owner needs for its console commands to be kept. */
    public static final String CONSOLE_PERMISSION = "rpengine.sync.console";

    /**
     * Whose Studio account a push came from: the player who claimed the sync
     * it is on. A uuid ref names a recipient, so it is traced back to the
     * owner of the sync that player is receiving, and is its own owner only
     * when it is on none. Null if that player is not here.
     */
    private Player syncOwner(String ref) {
        UUID direct = SyncCodes.uuidOf(ref);
        if (direct == null) {
            return addressee(ref);
        }
        Player player = plugin.getServer().getPlayer(direct);
        if (player == null) {
            return null;
        }
        Optional<String> owner = group.receiving(player.getName()).flatMap(group::owner);
        return owner.isEmpty() ? player : plugin.getServer().getPlayerExact(owner.get());
    }

    /**
     * Whether a push from {@code owner} ({@link #syncOwner}) is trusted: to
     * keep its console commands, and what reaches every player (a dialog's
     * {@code /command} and Quick Actions key, a mob's natural spawning); see
     * {@link StudioContent#updateFromJson(String, java.util.logging.Logger,
     * boolean)}. Only when they hold {@link #CONSOLE_PERMISSION}, and never on
     * a server that announces presence: that is ResourcePack AI's own test
     * server, where anybody may sync, so nobody's permissions there are
     * evidence of anything (a LuckPerms wildcard is enough to grant this).
     */
    private boolean trusts(Player owner) {
        return !sync.announcesPresence() && owner != null && owner.hasPermission(CONSOLE_PERMISSION);
    }

    /**
     * The one player a ref is aimed at — the uuid itself, or the claimer of a
     * code. Null if they are not here.
     */
    private Player addressee(String ref) {
        UUID direct = SyncCodes.uuidOf(ref);
        if (direct != null) {
            return plugin.getServer().getPlayer(direct);
        }
        String claimant = sync.claimant(ref);
        return claimant == null ? null : plugin.getServer().getPlayerExact(claimant);
    }

    /**
     * Runs {@code work} for every online recipient of a ref: the whole sync
     * group for a code, and exactly that player for a uuid.
     *
     * <p>Each player's part runs on that player's thread, and {@code then}
     * after all of them on the main one (on Folia: their regions', then the
     * global region's; see {@link Regions#each}).
     *
     * @param then handed how many it counted, {@code work} deciding whether it counts
     */
    private void eachRecipient(String code, Predicate<Player> work, IntConsumer then) {
        List<Player> players = new ArrayList<>();
        UUID direct = SyncCodes.uuidOf(code);
        if (direct != null) {
            Player player = plugin.getServer().getPlayer(direct);
            if (player != null) {
                players.add(player);
            }
        } else {
            for (String name : group.recipients(code)) {
                Player player = plugin.getServer().getPlayerExact(name);
                if (player != null) {
                    players.add(player);
                }
            }
        }
        Regions.each(plugin, players, work, then);
    }

    /** Nobody reached is a failure with a reason, never a silence. */
    private static void answer(int reached, Runnable ok, Consumer<String> failed) {
        if (reached == 0) {
            failed.accept("player-offline");
        } else {
            ok.run();
        }
    }

    private void merged(String what, MergeResult result, Runnable save) {
        if (result.ok()) {
            save.run();
            log.info(Messages.get("console.sync.from",
                    "what", what, "count", result.count(), "pack-id", result.packId()));
        } else {
            log.warning(Messages.get("console.sync.manifest", "what", what, "error", result.error()));
        }
    }

    /**
     * One string field out of a small, known JSON object.
     *
     * <p>Gson would do this properly and is already on the classpath, but the
     * payload is three fields written by us and read by us, and a parse that
     * throws on a field somebody adds later is worse here than one that simply
     * does not find it.
     */
    private static String string(String json, String field) {
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                return null;
            }
            JsonElement value = parsed.getAsJsonObject().get(field);
            return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }
}
