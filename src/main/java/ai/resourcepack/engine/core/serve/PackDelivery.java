package ai.resourcepack.engine.core.serve;

import ai.resourcepack.engine.api.BuiltPack;
import ai.resourcepack.engine.api.Feature;
import ai.resourcepack.engine.api.event.PackSendEvent;
import ai.resourcepack.engine.core.Messages;

import org.bukkit.entity.Player;

import java.util.List;
import java.util.Optional;
import java.util.logging.Logger;

/**
 * Turns a {@link BundleSessions.Delta} into the calls Bukkit understands.
 *
 * <p>The only Bukkit-facing class in {@code core/serve}, and deliberately the
 * thinnest thing that could work. Every decision about what to send lives in
 * {@link BundleSessions} (and, for host.fallback-on-download-failure,
 * {@link DownloadFallback}), which is testable without a server; this does the
 * sending and nothing else, so there is very little here that can be wrong in
 * a way a test would have caught.
 */
public final class PackDelivery {

    private final BundleSessions sessions;
    private final PackHost host;
    private volatile String prompt;
    private volatile boolean force;
    private final PackSending sending;
    private final Logger logger;
    /** Who has finished loading what. See {@link PackLoads}. */
    private final PackLoads loads = new PackLoads();

    /** Said once rather than on every join, which is where this would land. */
    private boolean warnedAboutStacking;
    /** Pack id -> the address our own host gave it, so a failure can say where the client was sent. */
    private final java.util.Map<java.util.UUID, String> hosted = new java.util.concurrent.ConcurrentHashMap<>();
    /** Said once a run: a wrong address fails every join, and one line says it as well as a thousand. */
    private boolean warnedAboutFailure;
    /** Player -> the stack they are waiting on an upload for. */
    private final java.util.Map<java.util.UUID, List<BuiltPack>> waiting = new java.util.concurrent.ConcurrentHashMap<>();
    /** host.fallback-on-download-failure, once this server is serving its own copies; null while it is not. */
    private DownloadFallback fallback;
    /** Player -> the stack last applied, which a fallback sends again. Kept only with the fallback on. */
    private final java.util.Map<java.util.UUID, List<BuiltPack>> applied = new java.util.concurrent.ConcurrentHashMap<>();
    /** Said once a run, like {@link #warnedAboutFailure}. */
    private boolean warnedAboutFallback;
    /** proxy.enabled: RPE Proxy, for the players whose connection runs through it. Null when off. */
    private volatile ProxyBridge proxy;

    public PackDelivery(BundleSessions sessions, PackHost host, String prompt, boolean force,
                        PackSending sending, Logger logger) {
        this.sessions = sessions;
        this.host = host;
        prompt(prompt, force);
        this.sending = sending;
        this.logger = logger;
    }

    /**
     * Sets {@code prompt.message} and {@code prompt.force}. The message may be
     * MiniMessage, {@code &} codes or both; see {@link PromptText}.
     */
    public void prompt(String message, boolean force) {
        String legacy = PromptText.toLegacy(message);
        this.prompt = legacy.isEmpty() ? null : legacy;
        this.force = force;
    }

    /** Hands players whose connection runs through RPE Proxy to it. Null turns that off. */
    public void proxy(ProxyBridge bridge) {
        this.proxy = bridge;
    }

    /** Whether {@code player}'s packs go through RPE Proxy. */
    public boolean viaProxy(Player player) {
        ProxyBridge bridge = proxy;
        return bridge != null && bridge.carries(player);
    }

    /** The accept screen's message as a legacy string, or null for the client's own wording. */
    public String prompt() {
        return prompt;
    }

    /** Whether declining disconnects the player. */
    public boolean force() {
        return force;
    }

    /** One pack sent while a player is still connecting: which, and the link it went out with. */
    public record PreJoin(BuiltPack pack, String url) {
    }

    /**
     * What to send {@code player} while they are still connecting
     * ({@code send.before-join}), bottom of the stack first. Empty when any of
     * it is still on its way to the pack host: the join sends the lot then,
     * rather than half now and half later.
     *
     * <p>A connection starts holding nothing from us, so whatever was recorded
     * for this player before (a session that ended without a quit, which a
     * connection dropped mid-configuration is) goes first.
     */
    public List<PreJoin> preJoinPlan(java.util.UUID player, List<BuiltPack> desired) {
        sessions.forget(player);
        loads.forget(player);
        java.util.List<PreJoin> out = new java.util.ArrayList<>();
        for (BuiltPack pack : desired) {
            if (pack.url().isEmpty() && host.pending(pack.bundle())) {
                return List.of();
            }
            Optional<String> url = pack.url().isEmpty() ? host.url(pack.bundle(), player) : Optional.of(pack.url());
            if (url.isEmpty()) {
                continue;
            }
            if (pack.url().isEmpty()) {
                hosted.put(pack.uuid(), url.get());
            }
            out.add(new PreJoin(pack, url.get()));
        }
        return out;
    }

    /**
     * Records what the client said about the packs {@link #preJoinPlan} sent.
     * A pack it loaded, or declined, is held; one it failed to download or
     * never answered for is not, so the join sends it again the ordinary way.
     *
     * @param statuses pack id to the client's last answer, by Adventure's name
     *                 for it ({@code SUCCESSFULLY_LOADED}, {@code DECLINED}...)
     */
    public void preJoined(java.util.UUID player, List<PreJoin> sent, java.util.Map<java.util.UUID, String> statuses) {
        java.util.List<BuiltPack> held = new java.util.ArrayList<>();
        for (PreJoin item : sent) {
            String status = statuses.get(item.pack().uuid());
            if ("SUCCESSFULLY_LOADED".equals(status)) {
                loads.sent(player, item.pack().uuid());
                loads.confirmed(player, item.pack().uuid());
                held.add(item.pack());
            } else if ("DECLINED".equals(status)) {
                loads.sent(player, item.pack().uuid());
                loads.declined(player, item.pack().uuid());
                held.add(item.pack());
            } else {
                // Everything above it has to follow it, to keep the stack's order.
                break;
            }
        }
        sessions.applied(player, held);
    }

    /**
     * Sends {@code player} whatever it takes to be holding exactly
     * {@code desired}, in stack order, bottom first.
     *
     * @return whether anything was sent
     */
    public boolean apply(Player player, List<BuiltPack> desired) {
        if (player == null) {
            return false;
        }
        // Whatever was waiting for an upload on this player's behalf is
        // superseded by this call, which is the newer wish.
        waiting.remove(player.getUniqueId());
        BundleSessions.Delta delta = sessions.plan(player.getUniqueId(), desired);
        if (delta.isEmpty()) {
            return false;
        }
        // On a server with one pack slot, only the last one sent survives, so
        // sending the whole stack would leave the player holding the top of it
        // and nothing else — with the earlier sends wasted downloads. Sending
        // only the top is the same outcome without the waste, and it is said
        // out loud because a bundle silently not arriving is the worst
        // version of this.
        List<BuiltPack> adding = delta.add();
        if (!sending.stacks() && adding.size() > 1) {
            BuiltPack top = adding.get(adding.size() - 1);
            if (!warnedAboutStacking) {
                warnedAboutStacking = true;
                logger.warning(Messages.get("console.hosting.this-servers-minecraft-holds-one",
                        "count", adding.size(), "bundle", top.bundle(), "since", Feature.PACK_STACKING.since()));
            }
            adding = List.of(top);
        }
        // A pack still on its way to the pack host has no link yet. Nothing is
        // sent until it has one, rather than the rest of the stack now and that
        // one later: a stack is sent bottom first, and a second send is a
        // second loading screen. Nothing is recorded either, so the retry
        // plans from scratch.
        for (BuiltPack pack : adding) {
            if (pack.url().isEmpty() && host.pending(pack.bundle()) && localCopy(player, pack).isEmpty()) {
                java.util.UUID id = player.getUniqueId();
                waiting.put(id, desired);
                host.whenSettled(pack.bundle(), () -> retry(player, id));
                return false;
            }
        }
        ProxyBridge bridge = proxy;
        if (bridge != null && bridge.carries(player)) {
            // The proxy is told the whole stack and works out the difference
            // against what the player holds from ANY server, which is what
            // keeps a server switch from sending anything.
            bridge.sendStack(player, desired, pack -> {
                if (!pack.url().isEmpty()) {
                    return pack.url();
                }
                return host.url(pack.bundle(), player.getUniqueId()).orElse("");
            }, host::fileOf, prompt, force);
            for (BuiltPack pack : adding) {
                loads.sent(player.getUniqueId(), pack.uuid());
                player.getServer().getPluginManager().callEvent(new PackSendEvent(player, pack.bundle(),
                        pack.url().isEmpty() ? host.url(pack.bundle(), player.getUniqueId()).orElse("") : pack.url(),
                        pack));
            }
            sessions.applied(player.getUniqueId(), desired);
            return true;
        }
        for (BundleSessions.Held held : delta.remove()) {
            sending.remove(player, held.uuid());
            if (fallback != null) {
                fallback.removed(player.getUniqueId(), held.uuid());
            }
        }
        for (BuiltPack pack : adding) {
            // A pushed pack is already served, at an address Studio signed and
            // the client can reach. Ours are served by us. Asking the host for
            // a pushed pack's address is how a working push became "failed to
            // download" on every server whose host.public-address is still the
            // default — which is every server nobody has configured.
            Optional<String> local = localCopy(player, pack);
            Optional<String> url = local.isPresent() ? local
                    : pack.url().isEmpty()
                    ? host.url(pack.bundle(), player.getUniqueId())
                    : Optional.of(pack.url());
            if (url.isEmpty()) {
                // Built but not being served, which happens when hosting is
                // turned off and the owner publishes the zips themselves. Not
                // an error, and not something to spam a console over.
                continue;
            }
            if (pack.url().isEmpty() && local.isEmpty()) {
                hosted.put(pack.uuid(), url.get());
            }
            sending.send(player, pack.uuid(), url.get(), hash(pack.sha1()), prompt, force);
            loads.sent(player.getUniqueId(), pack.uuid());
            if (fallback != null) {
                fallback.sent(player.getUniqueId(), sending.stacks() ? pack.uuid() : null,
                        host.onPackHost(url.get()));
            }
            player.getServer().getPluginManager().callEvent(
                    new PackSendEvent(player, pack.bundle(), url.get(), pack));
        }
        // Recorded once the sends have gone out, never at plan time. See
        // BundleSessions for why the two are separate.
        sessions.applied(player.getUniqueId(), desired);
        if (fallback != null) {
            applied.put(player.getUniqueId(), List.copyOf(desired));
        }
        return true;
    }

    /** This server's own copy of {@code pack}, for a player the pack host has failed. */
    private Optional<String> localCopy(Player player, BuiltPack pack) {
        return fallback != null && pack.url().isEmpty() && fallback.local(player.getUniqueId())
                ? host.localUrl(pack)
                : Optional.empty();
    }

    /**
     * Turns on host.fallback-on-download-failure, once {@link PackHost#start}
     * has a listener up to serve this server's own copies.
     */
    public void fallBackLocally() {
        fallback = new DownloadFallback();
    }

    /**
     * Feeds the fallback what a client said and, when it is the pack host
     * failing one of our downloads, sends that player this server's own copies
     * instead: from the pack that failed to the top of their stack, because a
     * pack sent again lands on top and the ones above it have to follow it to
     * keep their order. Any of those that had loaded is cached, so it costs the
     * player one reload.
     *
     * @param pack the pack, or null where packs do not stack
     * @return whether it fell back, in which case the failure has been said
     */
    public boolean fallBack(Player player, java.util.UUID pack, String status) {
        if (fallback == null || player == null
                || !fallback.failedOnPackHost(player.getUniqueId(), pack, status)) {
            return false;
        }
        java.util.UUID id = player.getUniqueId();
        List<BuiltPack> stack = applied.getOrDefault(id, List.of());
        int from = DownloadFallback.resendFrom(stack.stream().map(BuiltPack::uuid).toList(), pack);
        if (from < 0 || host.localUrl(stack.get(from)).isEmpty()) {
            return false;
        }
        String failedUrl = hosted.get(stack.get(from).uuid());
        fallback.serveLocally(id);
        // Somebody waiting on an upload gets the newer stack when it settles,
        // from here now; sending the older one would supersede it.
        if (!waiting.containsKey(id)) {
            // As though they held only what is under it, so apply sends the rest.
            sessions.applied(id, stack.subList(0, from));
            apply(player, stack);
        }
        if (!warnedAboutFallback) {
            warnedAboutFallback = true;
            logger.warning(Messages.get("console.hosting.game-could-not-download-from",
                    "player", player.getName(), "url", failedUrl, "status", status,
                    "public-address", host.publicAddress()));
        }
        return true;
    }

    /**
     * A client could not download a pack. Logged when the pack is one this
     * server hosts, since then the address is ours to get right; a pushed or
     * published pack is served by Studio and says so elsewhere.
     *
     * @param pack the pack, or null where packs do not stack (then it is
     *             whichever of ours went out)
     */
    public void failed(Player player, java.util.UUID pack, String status) {
        String url = pack == null
                ? hosted.values().stream().findFirst().orElse(null)
                : hosted.get(pack);
        if (url == null || warnedAboutFailure) {
            return;
        }
        warnedAboutFailure = true;
        if (fallback != null && fallback.local(player.getUniqueId())) {
            // Sent this server's own copy, not the pack host link recorded for everybody.
            url = host.publicAddress();
        }
        String advice;
        if (host.onPackHost(url)) {
            advice = Messages.get("console.hosting.that-is-resourcepack-ais-pack");
        } else if (host.mode() == PackHost.Mode.OWN_PORT || (fallback != null && url.startsWith(host.publicAddress()))) {
            advice = host.mode() == PackHost.Mode.OWN_PORT
                    ? Messages.get("console.hosting.that-address-comes-from-host")
                    : Messages.get("console.hosting.that-address-comes-from-host-public");
        } else {
            advice = Messages.get("console.hosting.that-is-this-servers-game");
        }
        logger.warning(Messages.get("console.hosting.game-could-not-download-said",
                "player", player.getName(), "url", url, "status", status, "advice", advice));
    }

    /** Forgets what the fallback knew about a player who left. */
    public void forget(java.util.UUID player) {
        if (fallback != null && player != null) {
            fallback.forget(player);
            applied.remove(player);
        }
    }

    /** Sends what {@code id} was waiting on, if they are still here and still want it. */
    private void retry(Player player, java.util.UUID id) {
        List<BuiltPack> desired = waiting.remove(id);
        Player current = player.getServer().getPlayer(id);
        // The same Player object, or this is a session that has since ended.
        if (desired != null && current == player && player.isOnline()) {
            apply(player, desired);
        }
    }

    /** Whether {@code player} is to be sent packs that are still on their way to the pack host. */
    public boolean awaitingHost(java.util.UUID player) {
        return waiting.containsKey(player);
    }

    /** Whether a client here can hold more than one pack, which a pack stacked on top of another needs. */
    public boolean stacks() {
        return sending.stacks();
    }

    /**
     * Which of the packs sent here each client has said it loaded. The plugin
     * feeds it the status events; {@link #resendUnfinished} reads it.
     */
    public PackLoads loads() {
        return loads;
    }

    /** Which pack a status is about, or null where packs do not stack. See {@link PackSending#statusId}. */
    public java.util.UUID statusId(org.bukkit.event.player.PlayerResourcePackStatusEvent event) {
        return sending.statusId(event);
    }

    /**
     * Sends {@code desired} only if the client has not finished loading the
     * build of {@code bundle} it was last sent.
     *
     * <p>For after a rebuild nobody asked to be re-sent: the file behind the
     * old build is gone, so a download still running against it fails and
     * that player needs the new one, while somebody who already loaded the old
     * build keeps it rather than having their whole client reloaded.
     *
     * @return whether anything was sent
     */
    public boolean resendUnfinished(Player player, String bundle, List<BuiltPack> desired) {
        if (player == null || bundle == null || bundle.isEmpty()
                || loads.settled(player.getUniqueId(), BuiltPack.uuidFor(bundle))) {
            return false;
        }
        return apply(player, desired);
    }

    /** Whether {@code pack} is one of the packs this server sent {@code player}. */
    public boolean sentHere(Player player, java.util.UUID pack) {
        if (player == null || pack == null) {
            return false;
        }
        for (BundleSessions.Held held : sessions.held(player.getUniqueId())) {
            if (held.uuid().equals(pack)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Sends {@code desired} again, every pack of it, taken off first so each
     * lands on top of whatever the client holds now.
     *
     * <p>For after another plugin's pack reached the player. Two things can
     * have happened and the server cannot tell which. The other plugin may
     * have used {@code setResourcePack}, which in 1.20.3+ CLEARS every server
     * pack the player holds before adding its own (BetterHud does this): ours
     * are gone from the client while {@link BundleSessions} still believes in
     * them, and an ordinary {@link #apply} would send nothing. Or it may have
     * stacked its pack on top of ours, where it now wins every file both
     * replace. Taking ours off and sending them again is right in both cases:
     * a pack the client already has is cached, so it costs a reload, not a
     * download.
     *
     * @return whether anything was sent
     */
    public boolean restack(Player player, List<BuiltPack> desired) {
        if (player == null || desired == null || desired.isEmpty() || !sending.stacks() || viaProxy(player)) {
            // Through the proxy, the packs are the proxy's to keep on top.
            return false;
        }
        sessions.forget(player.getUniqueId());
        for (BuiltPack pack : desired) {
            sending.remove(player, pack.uuid());
        }
        return apply(player, desired);
    }

    /**
     * Takes back what {@code player} was sent, so the next {@link #apply}
     * sends all of it again, on top of what has arrived since. What
     * {@link #restack} does, for a join that is still holding its packs back.
     */
    public void retract(Player player) {
        if (player == null || !sending.stacks() || viaProxy(player)) {
            return;
        }
        for (BundleSessions.Held held : sessions.held(player.getUniqueId())) {
            sending.remove(player, held.uuid());
        }
        sessions.forget(player.getUniqueId());
    }

    /**
     * Sends again what {@code player}'s client failed to load: the lowest pack
     * that failed and everything above it, which has to follow it to keep the
     * stack's order. The ones that had loaded are cached, so they cost nothing
     * more than the one reload.
     *
     * @return whether anything was sent
     */
    public boolean resendFailed(Player player, List<BuiltPack> desired) {
        if (player == null || desired == null) {
            return false;
        }
        java.util.UUID id = player.getUniqueId();
        List<BundleSessions.Held> held = sessions.held(id);
        int from = 0;
        while (from < held.size() && !loads.hasFailed(id, held.get(from).uuid())) {
            from++;
        }
        if (from == held.size()) {
            return false;
        }
        // As though they held only what is under it, so apply sends the rest.
        sessions.keepFirst(id, from);
        return apply(player, desired);
    }

    /** Drops everything {@code player} is holding from us. */
    public void clear(Player player) {
        if (player != null) {
            apply(player, List.of());
        }
    }

    /**
     * Hex to bytes. Bukkit wants the SHA-1 as raw bytes and everything else
     * here carries it as hex, because hex is what a log line, a URL and a
     * human all want.
     */
    static byte[] hash(String hex) {
        int length = hex.length() / 2;
        byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) {
            bytes[i] = (byte) ((Character.digit(hex.charAt(i * 2), 16) << 4)
                    | Character.digit(hex.charAt(i * 2 + 1), 16));
        }
        return bytes;
    }
}
