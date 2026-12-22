package ai.resourcepack.engine.core.bedrock;

import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.Regions;
import ai.resourcepack.engine.core.sync.StudioPush;
import org.bukkit.plugin.java.JavaPlugin;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.packet.AddEntityPacket;
import org.cloudburstmc.protocol.bedrock.packet.AnimateEntityPacket;
import org.cloudburstmc.protocol.bedrock.packet.RemoveEntityPacket;
import org.geysermc.geyser.api.GeyserApi;
import org.geysermc.geyser.api.connection.GeyserConnection;
import org.geysermc.geyser.api.entity.custom.CustomEntityDefinition;
import org.geysermc.geyser.api.event.EventRegistrar;
import org.geysermc.geyser.api.event.bedrock.SessionLoadResourcePacksEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineCustomItemsEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineEntitiesEvent;
import org.geysermc.geyser.api.item.custom.v2.CustomItemBedrockOptions;
import org.geysermc.geyser.api.item.custom.v2.CustomItemDefinition;
import org.geysermc.geyser.api.pack.PackCodec;
import org.geysermc.geyser.api.pack.ResourcePack;
import org.geysermc.geyser.api.predicate.item.ItemMatchPredicate;
import org.geysermc.geyser.api.util.Identifier;
import org.geysermc.geyser.session.GeyserSession;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The Bedrock half of the plugin, active only when Geyser runs on this
 * server. Two jobs:
 *
 * <b>Pack delivery.</b> A Bedrock client negotiates its pack list once
 * during login, so "apply" means: stash the built .mcpack under the player's
 * xuid, then transfer the client back to the address it joined from. On the
 * way back in, the {@link SessionLoadResourcePacksEvent} subscription serves
 * that file to exactly that session. Pending packs are real files
 * (bedrock-packs/&lt;xuid&gt;.mcpack), so one survives a restart between the
 * push and the next join; a newer push overwrites it.
 *
 * <b>In-world rendering.</b> Geyser doesn't translate ItemDisplay rigs, so
 * the converted pack defines every model as a client entity under a fixed
 * slot-pool identifier ({@code rpai:model_<n>}) carrying native Bedrock
 * keyframes. This registers the pool at boot
 * ({@link GeyserDefineEntitiesEvent}, fired on ServerLoadEvent, after every
 * onEnable), spawns a client-side entity per placed rig per session, and
 * fires AnimateEntityPacket on triggers.
 *
 * Everything Geyser-typed stays in this class, which PresencePlugin only
 * constructs after a Class.forName probe. Spawn/animate reach GeyserSession
 * internals since the packet surface has no public API yet, and every such
 * touch is fenced: a Geyser update degrades to "models invisible again",
 * never to broken pack pushes.
 */
public final class GeyserBridge implements ai.resourcepack.engine.core.distribution.BedrockSupport {

    private final JavaPlugin plugin;

    /**
     * Told before a transfer, so the quit it causes is not read as a quit.
     *
     * <p>Serving a Bedrock pack means transferring the player and having them
     * reconnect, which reaches the server as a disconnect. Without this the
     * quit handler drops their sync pairing mid-apply and the panel goes back
     * to asking for a code after every push.
     */
    private final java.util.function.Consumer<UUID> expectReconnect;
    private final File packsDir;
    private final EventRegistrar registrar;
    private final NamespacedKey modelKey;
    private final NamespacedKey yawKey;
    private final NamespacedKey placedYawKey;
    private final NamespacedKey scaleKey;

    /** Mobs wearing a model, drawn as it. */
    private final BedrockMobs mobs;

    // Registration happens once, at Geyser's registry build during boot, so
    // model-specific names are unknowable. A fixed pool of generic ids is
    // registered instead ("rpai:model_<n>" entities, "rpai_slot_<n>" item
    // markers) and each session's served pack decides what its slots look
    // like, so new models ride in on the pack-apply reconnect. Slot numbers
    // are the panel's per-model cmd integers, and freed numbers get reused,
    // so this caps concurrently live models per pack rather than lifetime
    // creations. Mirrors the slot pool Studio's Bedrock geometry builder uses.
    private static final int SLOT_POOL = 200;

    /** One entry of a pack's rpai_items.json. */
    private static final class ItemInfo {
        String model;
        Integer slot;
        String displayName;
    }

    private static final class ItemManifest {
        List<ItemInfo> items;
    }

    // xuid -> (modelId -> slot), parsed from that player's stashed pack, so
    // what we spawn always matches what their client can render.
    private final Map<String, Map<String, Integer>> slotsByXuid = new ConcurrentHashMap<>();

    // playerId -> (hitboxId -> per-session geyser entity id). Main thread only.
    /** Concurrent, inside and out: on Folia each viewer is refreshed on their region's thread and a rig placed on its own. */
    private final Map<UUID, Map<UUID, Long>> spawned = new ConcurrentHashMap<>();

    // xuid -> a digest of the staged pack that player's session was handed as
    // it joined. A pack they already hold is not worth a reconnect, and that
    // is not an optimisation: distribution applies the published pack on every
    // join, so reconnecting regardless sent a Bedrock player round in a loop,
    // each rejoin asking for the reconnect that caused it.
    // Digests are of the bytes as DOWNLOADED, kept per xuid as each is staged:
    // the staged file itself is rewritten after (aliasVanillaSounds), so it is
    // never the thing compared.
    private final Map<String, String> servedDigest = new ConcurrentHashMap<>();
    private final Map<String, String> stagedDigest = new ConcurrentHashMap<>();

    public GeyserBridge(JavaPlugin plugin, java.util.function.Consumer<UUID> expectReconnect) {
        this.plugin = plugin;
        this.expectReconnect = expectReconnect == null ? id -> { } : expectReconnect;
        this.packsDir = new File(plugin.getDataFolder(), "bedrock-packs");
        this.registrar = EventRegistrar.of(this);
        this.modelKey = new NamespacedKey(plugin, "model-id");
        this.yawKey = new NamespacedKey(plugin, "rig-yaw");
        this.placedYawKey = new NamespacedKey(plugin, "model-yaw");
        this.authoredKey = new NamespacedKey(plugin, "model");
        this.scaleKey = new NamespacedKey(plugin, "rig-scale");
        if (!packsDir.isDirectory() && !packsDir.mkdirs()) {
            plugin.getLogger().warning(Messages.get("console.bedrock.couldnt-create-bedrock-pack-pushes",
                    "packs-dir", packsDir));
        }
        harvestIdentifiers();
        this.mobs = new BedrockMobs(plugin, contentByXuid::get, slotsByXuid::get);
        GeyserApi.api().eventBus().subscribe(registrar, org.geysermc.geyser.api.event.java.ServerSpawnEntityEvent.class,
            mobs::onSpawn);
        GeyserApi.api().eventBus().subscribe(registrar, SessionLoadResourcePacksEvent.class, this::onSessionLoadPacks);
        GeyserApi.api().eventBus().subscribe(registrar, GeyserDefineEntitiesEvent.class, this::onDefineEntities);
        GeyserApi.api().eventBus().subscribe(registrar, GeyserDefineCustomItemsEvent.class, this::onDefineCustomItems);
        startViewTask();
        plugin.getLogger().info(Messages.get("console.bedrock.geyser-detected-bedrock-pack-pushes"));
    }

    public void shutdown() {
        mobs.shutdown();
        if (viewTask != null) {
            viewTask.cancel();
            viewTask = null;
        }
        try {
            GeyserApi.api().eventBus().unregisterAll(registrar);
        } catch (Exception ignored) {
            // Geyser may already be down during server shutdown.
        }
    }

    /** Floodgate identities put the xuid in the UUID's low bits with zero high bits. */
    static boolean isBedrockUuid(UUID id) {
        return id != null && id.getMostSignificantBits() == 0;
    }

    @Override
    public boolean available() {
        // The bridge is only ever constructed once Geyser has been found on
        // the server, so its existence IS the answer. Asking GeyserApi again
        // here would be asking a class that may not be loadable.
        return true;
    }

    /**
     * Serves a Bedrock pack, and waits for nobody.
     *
     * <p>The transfer-and-reconnect this does is slow and the caller is a join
     * handler, so the boolean says only that it was ASKED for — the callback
     * form below is what knows whether it landed.
     */
    @Override
    public boolean applyPack(Player target, String bedrockUrl) {
        if (!available() || !isBedrock(target.getUniqueId())) {
            return false;
        }
        applyPack(target, bedrockUrl, ok -> { });
        return true;
    }

    @Override
    public boolean isBedrock(UUID id) {
        return isBedrockPlayer(id);
    }

    public boolean isBedrockPlayer(UUID id) {
        return isBedrockUuid(id) || GeyserApi.api().connectionByUuid(id) != null;
    }

    private File packFile(String xuid) {
        // xuids are numeric; the replace is belt-and-braces against a
        // hostile value ending up in a filename.
        return new File(packsDir, xuid.replaceAll("[^0-9]", "") + ".mcpack");
    }

    // --- Pack delivery -------------------------------------------------------

    private void onSessionLoadPacks(SessionLoadResourcePacksEvent event) {
        // The server's own content first, so a studio push registered after
        // it sits on top — the same order the Java stack is sent in.
        BedrockContent.Result content = serverContent;
        if (content != null && content.file() != null && Files.isRegularFile(content.file())) {
            try {
                event.register(ResourcePack.create(PackCodec.path(content.file())));
                // What THIS session was served, so its placed models resolve
                // against the slots in the pack it holds rather than a newer one.
                String viewer = event.connection().xuid();
                if (viewer != null) contentByXuid.put(viewer, content);
            } catch (Exception e) {
                plugin.getLogger().warning(Messages.get("console.bedrock.couldnt-serve-the-servers-bedrock",
                        "player", event.connection().bedrockUsername(), "error", e.getMessage()));
            }
        }
        String xuid = event.connection().xuid();
        if (xuid == null || xuid.isEmpty()) return;
        File file = packFile(xuid);
        if (!file.isFile()) return;
        try {
            event.register(ResourcePack.create(PackCodec.path(file.toPath())));
            String staged = stagedDigest.get(xuid);
            if (staged != null) servedDigest.put(xuid, staged);
            else servedDigest.remove(xuid);
        } catch (Exception e) {
            plugin.getLogger().warning(Messages.get("console.bedrock.couldnt-serve-bedrock-pack-to",
                    "player", event.connection().bedrockUsername(), "error", e.getMessage()));
        }
    }

    private static String digest(byte[] bytes) throws java.security.NoSuchAlgorithmException {
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    // --- Vanilla sound names --------------------------------------------------

    /**
     * The Bedrock sound Geyser plays for a vanilla Java sound event, or null
     * when it plays one some other way (a level event) or not at all.
     *
     * <p>A pack that replaces {@code entity.creeper.primed} replaces nothing on
     * Bedrock under that name: Geyser maps the event to Bedrock's own sound
     * before the pack is asked. The mapping is Geyser's and lives only in a
     * running Geyser, which is why a pack built anywhere else cannot do this.
     * Internal API, fenced: an update that moves it costs the aliases, nothing
     * else.
     */
    @Override
    public java.util.function.UnaryOperator<String> soundAlias() {
        return event -> {
            try {
                String key = event.startsWith("minecraft:") ? event.substring("minecraft:".length()) : event;
                org.geysermc.geyser.registry.type.SoundMapping mapping =
                    org.geysermc.geyser.registry.Registries.SOUNDS.get(key);
                if (mapping == null) return null;
                String playsound = mapping.playsound();
                return playsound == null || playsound.isEmpty() ? null : playsound;
            } catch (Exception | LinkageError e) {
                return null;
            }
        };
    }

    /**
     * Adds a Bedrock-named copy of every replaced vanilla sound to a studio
     * pack's sound definitions, for the same reason as {@link #soundAlias}.
     * Rewrites the staged file in place; a pack with nothing to alias is left
     * byte for byte.
     */
    private void aliasVanillaSounds(File pack) {
        try {
            Map<String, byte[]> entries = new java.util.LinkedHashMap<>();
            try (ZipFile zip = new ZipFile(pack)) {
                for (java.util.Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
                    ZipEntry entry = e.nextElement();
                    try (InputStream in = zip.getInputStream(entry)) {
                        entries.put(entry.getName(), in.readAllBytes());
                    }
                }
            }
            byte[] raw = entries.get("sounds/sound_definitions.json");
            if (raw == null) return;
            com.google.gson.JsonObject root = com.google.gson.JsonParser.parseString(
                new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
            com.google.gson.JsonObject defs = root.getAsJsonObject("sound_definitions");
            if (defs == null) return;
            java.util.function.UnaryOperator<String> alias = soundAlias();
            Map<String, com.google.gson.JsonElement> added = new HashMap<>();
            for (Map.Entry<String, com.google.gson.JsonElement> def : defs.entrySet()) {
                String name = alias.apply(def.getKey());
                if (name != null && !name.equals(def.getKey()) && !defs.has(name)) added.put(name, def.getValue());
            }
            if (added.isEmpty()) return;
            added.forEach(defs::add);
            entries.put("sounds/sound_definitions.json", root.toString().getBytes(StandardCharsets.UTF_8));
            try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(Files.newOutputStream(pack.toPath()))) {
                for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                    out.putNextEntry(new ZipEntry(entry.getKey()));
                    out.write(entry.getValue());
                    out.closeEntry();
                }
            }
        } catch (Exception | LinkageError e) {
            plugin.getLogger().fine("Couldn't alias vanilla sounds in " + pack.getName() + ": " + e);
        }
    }

    // --- The server's own content ---------------------------------------------

    /** The last Bedrock build of the content folder, or null. */
    private volatile BedrockContent.Result serverContent;
    /** The build each Bedrock session was served as it joined, by xuid. */
    private final Map<String, BedrockContent.Result> contentByXuid = new ConcurrentHashMap<>();
    /** The tag a content-folder model's hitbox carries: its content id. */
    private final NamespacedKey authoredKey;
    /** Whether Geyser has already asked for item mappings; it asks once, at startup. */
    private volatile boolean itemsDefined;

    @Override
    public void serverContent(BedrockContent.Result content) {
        BedrockContent.Result previous = serverContent;
        serverContent = content;
        // Geyser takes item mappings once, when it builds its registries at
        // startup. A reload that changes WHICH items exist changes the pack
        // (served on each join) but not the mappings, so the new items show
        // as their base material to Bedrock players until a restart. Said
        // once, in the log, rather than discovered.
        if (itemsDefined && content != null && previous != null
                && !registrationIds(content).equals(registrationIds(previous))) {
            plugin.getLogger().info(Messages.get("console.bedrock.bedrock-the-item-list-changed"));
        }
    }

    private static java.util.Set<String> registrationIds(BedrockContent.Result content) {
        java.util.Set<String> ids = new java.util.TreeSet<>();
        for (BedrockContent.Registration r : content.items()) ids.add(r.bedrockId());
        return ids;
    }

    private void defineContentItems(GeyserDefineCustomItemsEvent event) {
        BedrockContent.Result content = serverContent;
        if (content == null) return;
        int count = 0;
        for (BedrockContent.Registration item : content.items()) {
            try {
                Identifier javaItem = Identifier.of(item.javaItem());
                CustomItemDefinition.Builder builder;
                if (item.javaModel() != null) {
                    // 1.21.4+: the stack's item_model IS the definition's key.
                    builder = CustomItemDefinition.builder(Identifier.of(item.bedrockId()), Identifier.of(item.javaModel()));
                } else {
                    // Below it: the base item's own model, told apart by number.
                    builder = CustomItemDefinition.builder(Identifier.of(item.bedrockId()), javaItem)
                        .predicate(org.geysermc.geyser.api.predicate.item.ItemRangeDispatchPredicate
                            .legacyCustomModelData(item.legacyNumber()));
                }
                builder.displayName(item.displayName())
                    .bedrockOptions(CustomItemBedrockOptions.builder().allowOffhand(true).icon(item.icon()));
                if (item.armorSlot() != null) {
                    builder.component(org.geysermc.geyser.api.item.custom.v2.component.java.JavaItemDataComponents.EQUIPPABLE,
                        org.geysermc.geyser.api.item.custom.v2.component.java.JavaEquippable.of(equipmentSlot(item.armorSlot())));
                }
                event.register(javaItem, builder.build());
                count++;
            } catch (Exception | LinkageError e) {
                plugin.getLogger().warning(Messages.get("console.bedrock.couldnt-register-bedrock-item",
                        "bedrock-id", item.bedrockId(), "error", e));
            }
        }
        if (count > 0) plugin.getLogger().info(Messages.get("console.bedrock.registered-content-items-with-geyser",
                "count", count));
    }

    private static org.geysermc.geyser.api.item.custom.v2.component.java.JavaEquippable.EquipmentSlot equipmentSlot(String slot) {
        return switch (slot) {
            case "head" -> org.geysermc.geyser.api.item.custom.v2.component.java.JavaEquippable.EquipmentSlot.HEAD;
            case "chest" -> org.geysermc.geyser.api.item.custom.v2.component.java.JavaEquippable.EquipmentSlot.CHEST;
            case "legs" -> org.geysermc.geyser.api.item.custom.v2.component.java.JavaEquippable.EquipmentSlot.LEGS;
            default -> org.geysermc.geyser.api.item.custom.v2.component.java.JavaEquippable.EquipmentSlot.FEET;
        };
    }

    /**
     * Downloads the pushed .mcpack off-thread, then reconnects the player so
     * the join path picks it up. The completion callback runs on the main
     * thread with success/failure for the APPLIED/FAILED protocol reply.
     */
    public void applyPack(Player target, String bedrockUrl, Consumer<Boolean> done) {
        UUID id = target.getUniqueId();
        Tasks.async(plugin, () -> {
            File written = null;
            boolean alreadyHeld = false;
            try {
                GeyserConnection connection = GeyserApi.api().connectionByUuid(id);
                String xuid = connection != null ? connection.xuid() : xuidFromUuid(id);
                if (xuid != null) {
                    byte[] bytes = fetch(bedrockUrl);
                    String fetched = digest(bytes);
                    alreadyHeld = fetched.equals(servedDigest.get(xuid));
                    stagedDigest.put(xuid, fetched);
                    File file = packFile(xuid);
                    if (!alreadyHeld || !file.isFile()) {
                        Files.write(file.toPath(), bytes);
                        aliasVanillaSounds(file);
                    }
                    written = file;
                }
            } catch (Exception e) {
                plugin.getLogger().warning(Messages.get("console.bedrock.couldnt-download-bedrock-pack",
                        "error", e.getMessage()));
            }
            File packFile = written;
            boolean held = alreadyHeld;
            // On the player's own thread: a kick is theirs. One who left meanwhile was not reached.
            Tasks.onLater(plugin, target, () -> {
                if (packFile == null) {
                    done.accept(false);
                    return;
                }
                if (held) {
                    // This session joined with exactly these bytes: nothing to reload.
                    done.accept(true);
                    return;
                }
                // New models render as entities only once their identifiers
                // reach a session's login NBT; harvesting now means future
                // restarts pick them up, and the warning says when one is
                // actually needed.
                harvestIdentifiersFrom(packFile);
                boolean transferred = false;
                // The transfer registers as a quit; without this the quit
                // handler unlinks the pairing mid-apply and the panel drops
                // back to asking for /link after every push.
                expectReconnect.accept(id);
                GeyserConnection connection = GeyserApi.api().connectionByUuid(id);
                if (connection != null) {
                    try {
                        // Back to whatever address the client joined on: no
                        // config, and it survives proxies and SRV records.
                        transferred = connection.transfer(connection.joinAddress(), connection.joinPort());
                    } catch (Exception e) {
                        plugin.getLogger().warning(Messages.get("console.bedrock.bedrock-transfer-failed",
                                "error", e.getMessage()));
                    }
                }
                if (!transferred && target.isOnline()) {
                    // Transfer unavailable. The pack is staged either way, so
                    // a manual rejoin still applies it.
                    target.kickPlayer(Messages.get("players.bedrock.pack-updated"));
                    transferred = true;
                }
                done.accept(transferred);
            }, () -> done.accept(false), 1);
        });
    }

    private static String xuidFromUuid(UUID id) {
        return isBedrockUuid(id) ? Long.toUnsignedString(id.getLeastSignificantBits()) : null;
    }

    private static byte[] fetch(String url) throws Exception {
        // Held to the same rules as the Java pack it is the twin of: a pushed
        // URL is https (or a studio on this machine), and no bigger than a pack.
        if (!StudioPush.acceptableUrl(url)) {
            throw new IllegalArgumentException(Messages.get("console.bedrock.not-an-https-url"));
        }
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(30_000);
        try (InputStream in = connection.getInputStream()) {
            return StudioPush.readCapped(in, StudioPush.MAX_BYTES);
        }
    }

    // --- Entity identifier registration --------------------------------------

    /** Loads slot maps for every stashed pack (plugin start / restart). */
    private void harvestIdentifiers() {
        File[] packs = packsDir.listFiles((dir, name) -> name.endsWith(".mcpack"));
        if (packs != null) {
            for (File pack : packs) harvestIdentifiersFrom(pack);
        }
    }

    private void harvestIdentifiersFrom(File pack) {
        // File name is <xuid>.mcpack - the slots inside belong to that viewer.
        String xuid = pack.getName().substring(0, pack.getName().length() - ".mcpack".length());
        Map<String, Integer> slots = new HashMap<>();
        try (ZipFile zip = new ZipFile(pack)) {
            ZipEntry entry = zip.getEntry("rpai_items.json");
            if (entry == null) return;
            try (InputStreamReader reader = new InputStreamReader(zip.getInputStream(entry), StandardCharsets.UTF_8)) {
                ItemManifest manifest = new com.google.gson.Gson().fromJson(reader, ItemManifest.class);
                if (manifest != null && manifest.items != null) {
                    for (ItemInfo item : manifest.items) {
                        if (item != null && item.model != null && item.slot != null) slots.put(item.model, item.slot);
                    }
                }
            }
        } catch (Exception e) {
            plugin.getLogger().warning(Messages.get("console.bedrock.couldnt-read-slot-manifest-from",
                    "pack", pack.getName(), "error", e.getMessage()));
            return;
        }
        slotsByXuid.put(xuid, slots);
    }

    private void onDefineCustomItems(GeyserDefineCustomItemsEvent event) {
        itemsDefined = true;
        defineContentItems(event);
        int count = 0;
        for (int slot = 1; slot <= SLOT_POOL; slot++) {
            try {
                // Matches the "rpai_slot_<n>" marker the panel bakes into a
                // given item's second custom_model_data string. The icon
                // resolves against whatever pack the session carries and the
                // name comes from the Java item_name component, so one
                // generic definition serves every model in the slot.
                event.register(
                    Identifier.of("minecraft", "paper"),
                    CustomItemDefinition.builder(
                            Identifier.of("rpai", "item_" + slot),
                            Identifier.of("minecraft", "paper"))
                        .displayName("Model")
                        .predicate(ItemMatchPredicate.customModelData(1, "rpai_slot_" + slot))
                        .bedrockOptions(CustomItemBedrockOptions.builder().allowOffhand(true).icon("rpai_item_" + slot))
                        .build());
                count++;
            } catch (Exception | LinkageError e) {
                plugin.getLogger().warning(Messages.get("console.bedrock.couldnt-register-bedrock-item-slot",
                        "slot", slot, "error", e));
            }
        }
        if (count > 0) plugin.getLogger().info(Messages.get("console.bedrock.registered-model-item-slots-with",
                "count", count));
        defineArmourPool(event);
    }

    /**
     * 3D armour pieces: a pool of wearable items, four per set (helmet,
     * chestplate, leggings, boots, in that order, so the number fixes the
     * slot), matched by the {@code rpai_armor_<n>} marker a piece carries.
     * Studio's Bedrock pack draws each as an attachable on the body. A pool
     * rather than names because Geyser asks once, at startup, and a set pushed
     * after that must not need a restart. Keep in step with Studio's
     * ARMOR3D_BEDROCK_SETS.
     */
    private static final int ARMOR_POOL = 64 * 4;

    private void defineArmourPool(GeyserDefineCustomItemsEvent event) {
        org.geysermc.geyser.api.item.custom.v2.component.java.JavaEquippable.EquipmentSlot[] slots = {
            org.geysermc.geyser.api.item.custom.v2.component.java.JavaEquippable.EquipmentSlot.HEAD,
            org.geysermc.geyser.api.item.custom.v2.component.java.JavaEquippable.EquipmentSlot.CHEST,
            org.geysermc.geyser.api.item.custom.v2.component.java.JavaEquippable.EquipmentSlot.LEGS,
            org.geysermc.geyser.api.item.custom.v2.component.java.JavaEquippable.EquipmentSlot.FEET,
        };
        int count = 0;
        for (int n = 1; n <= ARMOR_POOL; n++) {
            try {
                event.register(
                    Identifier.of("minecraft", "paper"),
                    CustomItemDefinition.builder(Identifier.of("rpai", "armor3d_" + n), Identifier.of("minecraft", "paper"))
                        .displayName("3D armour")
                        .predicate(ItemMatchPredicate.customModelData(1,
                            ai.resourcepack.engine.core.armor3d.Armor3dItems.BEDROCK_MARKER + n))
                        .component(org.geysermc.geyser.api.item.custom.v2.component.java.JavaItemDataComponents.EQUIPPABLE,
                            org.geysermc.geyser.api.item.custom.v2.component.java.JavaEquippable.of(slots[(n - 1) % 4]))
                        .bedrockOptions(CustomItemBedrockOptions.builder().allowOffhand(true).icon("rpai_armor3d_" + n))
                        .build());
                count++;
            } catch (Exception | LinkageError e) {
                plugin.getLogger().warning(Messages.get("console.bedrock.couldnt-register-bedrock-armour-slot",
                        "slot", n, "error", e));
            }
        }
        if (count > 0) plugin.getLogger().info(Messages.get("console.bedrock.registered-3d-armour-slots-with",
                "count", count));
    }

    private void onDefineEntities(GeyserDefineEntitiesEvent event) {
        int count = 0;
        for (int slot = 1; slot <= SLOT_POOL; slot++) {
            try {
                event.register(CustomEntityDefinition.of("rpai:model_" + slot));
                count++;
            } catch (Exception e) {
                plugin.getLogger().warning(Messages.get("console.bedrock.couldnt-register-bedrock-entity-slot",
                        "slot", slot, "error", e.getMessage()));
            }
        }
        // A second pool for the content folder's own placeable models, whose
        // slots the server's Bedrock pack assigns. A pool rather than names
        // for the reason studio's is one: Geyser takes entities once, at
        // startup, and a model added by a reload must not need a restart.
        for (int slot = 1; slot <= BedrockContent.MODEL_POOL; slot++) {
            try {
                event.register(CustomEntityDefinition.of(BedrockContent.modelIdentifier(slot)));
                count++;
            } catch (Exception e) {
                plugin.getLogger().warning(Messages.get("console.bedrock.couldnt-register-bedrock-content-model",
                        "slot", slot, "error", e.getMessage()));
            }
        }
        count += mobs.define(event);
        if (count > 0) plugin.getLogger().info(Messages.get("console.bedrock.registered-model-entity-slots-with",
                "count", count));
    }

    // --- In-world rendering --------------------------------------------------
    //
    // A client entity is drawn for a Bedrock viewer when a rig comes within
    // SPAWN_RANGE of them and taken away past DESPAWN_RANGE, on a timer rather
    // than on join/teleport/world-change events. The timer is what makes it
    // right in every case at once: a Bedrock client drops entities in chunks it
    // unloads, so "spawned once at join" goes invisible the first time somebody
    // walks away and back, and a world change or a respawn clears the client's
    // entities without telling anybody. The gap between the two ranges stops a
    // rig on the boundary flickering in and out.

    private static final double SPAWN_RANGE = 48;
    private static final double DESPAWN_RANGE = 56;
    private static final long VIEW_PERIOD_TICKS = 20;

    private Tasks.Handle viewTask;
    private Regions.Fanout<UUID> viewers;

    private void startViewTask() {
        if (viewTask != null) return;
        viewers = new Regions.Fanout<>(plugin);
        viewTask = Tasks.globalTimer(plugin, this::refreshViews, VIEW_PERIOD_TICKS, VIEW_PERIOD_TICKS);
    }

    /** Brings every Bedrock viewer's set of drawn rigs in line with what is near them. */
    private void refreshViews() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (sessionOf(player.getUniqueId()) != null) {
                // On their own thread: what is near them is their region's to say.
                viewers.on(player.getUniqueId(), player, ignored -> refreshView(player));
            }
        }
    }

    /** One Bedrock viewer's pass. */
    private void refreshView(Player player) {
        GeyserSession session = sessionOf(player.getUniqueId());
        if (session == null || !player.isOnline()) return;
        Map<UUID, Long> mine = spawned.computeIfAbsent(player.getUniqueId(), k -> new ConcurrentHashMap<>());
        mobs.scan(player, SPAWN_RANGE);

        // Out of range, gone, or in another world: take it down.
        mine.entrySet().removeIf(entry -> {
            Entity hitbox = Bukkit.getEntity(entry.getKey());
            boolean keep = hitbox != null && hitbox.isValid()
                && hitbox.getWorld().equals(player.getWorld())
                && hitbox.getLocation().distanceSquared(player.getLocation()) <= DESPAWN_RANGE * DESPAWN_RANGE;
            if (!keep) removeEntity(session, entry.getValue());
            return !keep;
        });

        for (Entity nearby : player.getWorld().getNearbyEntities(
                player.getLocation(), SPAWN_RANGE, SPAWN_RANGE, SPAWN_RANGE, e -> e instanceof Interaction)) {
            if (mine.containsKey(nearby.getUniqueId())) continue;
            PersistentDataContainer pdc = nearby.getPersistentDataContainer();
            String modelId = pdc.get(authoredKey, PersistentDataType.STRING);
            if (modelId == null) modelId = pdc.get(modelKey, PersistentDataType.STRING);
            if (modelId != null) spawnFor(session, player.getUniqueId(), (Interaction) nearby, modelId);
        }
    }

    @Override
    public void rigPlaced(Interaction hitbox, String modelId) {
        onRigPlaced(hitbox, modelId);
    }

    @Override
    public void rigRemoved(UUID hitboxId) {
        onRigRemoved(hitboxId);
    }

    @Override
    public void animationStarted(UUID hitboxId, String modelId, String animation) {
        playAnimation(hitboxId, modelId, animation);
    }

    @Override
    public void forget(UUID playerId) {
        forgetPlayer(playerId);
        mobs.forget(playerId);
    }

    @Override
    public void worn(Entity host, String modelId, float scale, float turn) {
        // The turn is in the pack: BedrockContent hangs the worn geometry off it.
        mobs.worn(host, modelId, scale);
    }

    @Override
    public void unworn(Entity host) {
        mobs.unworn(host);
    }

    @Override
    public void wornAnimation(Entity host, String animation, boolean ends) {
        mobs.animation(host, animation, ends);
    }

    /** A rig was just placed - show it now to every Bedrock player near it, rather than on the next pass. */
    public void onRigPlaced(Interaction hitbox, String modelId) {
        for (Player player : hitbox.getWorld().getPlayers()) {
            if (player.getLocation().distanceSquared(hitbox.getLocation()) > SPAWN_RANGE * SPAWN_RANGE) continue;
            GeyserSession session = sessionOf(player.getUniqueId());
            if (session != null) spawnFor(session, player.getUniqueId(), hitbox, modelId);
        }
    }

    public void onRigRemoved(UUID hitboxId) {
        spawned.forEach((playerId, entities) -> {
            Long geyserId = entities.remove(hitboxId);
            if (geyserId == null) return;
            GeyserSession session = sessionOf(playerId);
            if (session != null) removeEntity(session, geyserId);
        });
    }

    private void removeEntity(GeyserSession session, long geyserId) {
        try {
            RemoveEntityPacket packet = new RemoveEntityPacket();
            packet.setUniqueEntityId(geyserId);
            session.sendUpstreamPacket(packet);
        } catch (Exception | LinkageError e) {
            plugin.getLogger().warning(Messages.get("console.bedrock.couldnt-remove-bedrock-entity", "error", e));
        }
    }

    /** A trigger fired - play the same animation the pack defines, client-side. */
    public void playAnimation(UUID hitboxId, String modelId, String animationName) {
        Entity hitbox = Bukkit.getEntity(hitboxId);
        boolean authored = hitbox != null
            && hitbox.getPersistentDataContainer().has(authoredKey, PersistentDataType.STRING);
        String animationId = authored
            ? BedrockGeometry.animationId(BedrockContent.modelKey(modelId), animationName)
            : BedrockGeometry.studioAnimationId(modelId, animationName);
        spawned.forEach((playerId, entities) -> {
            Long geyserId = entities.get(hitboxId);
            if (geyserId == null) return;
            GeyserSession session = sessionOf(playerId);
            if (session == null) return;
            try {
                AnimateEntityPacket packet = new AnimateEntityPacket();
                packet.setAnimation(animationId);
                // The client-side controller /playanimation uses: play it, then
                // return to the default state when it reports finished.
                packet.setController("__runtime_controller");
                packet.setNextState("default");
                packet.setStopExpression("query.any_animation_finished");
                packet.setStopExpressionVersion(16777216);
                packet.setBlendOutTime(0f);
                packet.getRuntimeEntityIds().add(geyserId.longValue());
                session.sendUpstreamPacket(packet);
            } catch (Exception | LinkageError e) {
                plugin.getLogger().warning(Messages.get("console.bedrock.couldnt-animate-bedrock-entity", "error", e));
            }
        });
    }

    public void forgetPlayer(UUID playerId) {
        spawned.remove(playerId);
        try {
            GeyserConnection connection = GeyserApi.api().connectionByUuid(playerId);
            if (connection != null && connection.xuid() != null) contentByXuid.remove(connection.xuid());
        } catch (Exception | LinkageError ignored) {
            // Geyser going down with the server; nothing to tidy.
        }
    }

    /**
     * Stops serving this player their staged pack. A Bedrock client only
     * loads packs while joining, so the closest thing to taking one back is
     * deleting the file the join path would hand them.
     */
    public boolean dropPack(UUID playerId) {
        try {
            GeyserConnection connection = GeyserApi.api().connectionByUuid(playerId);
            String xuid = connection == null ? null : connection.xuid();
            if (xuid == null || xuid.isEmpty()) return false;
            File file = packFile(xuid);
            return file.isFile() && file.delete();
        } catch (Exception | LinkageError e) {
            return false;
        }
    }

    private GeyserSession sessionOf(UUID playerId) {
        try {
            GeyserConnection connection = GeyserApi.api().connectionByUuid(playerId);
            return connection instanceof GeyserSession ? (GeyserSession) connection : null;
        } catch (Exception | LinkageError e) {
            return null;
        }
    }

    private void spawnFor(GeyserSession session, UUID playerId, Interaction hitbox, String modelId) {
        // Resolved through this viewer's own pack, so a viewer whose pack
        // lacks the model correctly sees nothing. A content-folder piece is
        // looked up in the server's pack; a studio one in what studio sent.
        String authored = hitbox.getPersistentDataContainer().get(authoredKey, PersistentDataType.STRING);
        String identifier;
        Float contentScale = null;
        if (authored != null) {
            BedrockContent.Result content = contentByXuid.get(session.xuid());
            Integer slot = content != null ? content.modelSlots().get(authored) : null;
            if (slot == null) return;
            identifier = BedrockContent.modelIdentifier(slot);
            contentScale = content.modelScales().get(authored);
        } else {
            Map<String, Integer> slots = slotsByXuid.get(session.xuid());
            Integer slot = slots != null ? slots.get(modelId) : null;
            if (slot == null) return;
            identifier = "rpai:model_" + slot;
        }
        Map<UUID, Long> entities = spawned.computeIfAbsent(playerId, k -> new ConcurrentHashMap<>());
        if (entities.containsKey(hitbox.getUniqueId())) return;
        try {
            long geyserId = session.getEntityCache().getNextEntityId().incrementAndGet();
            float yaw = rigYaw(hitbox);
            AddEntityPacket packet = new AddEntityPacket();
            packet.setIdentifier(identifier);
            packet.setUniqueEntityId(geyserId);
            packet.setRuntimeEntityId(geyserId);
            // The hitbox anchors at the block space's bottom center - the
            // same origin the converted geometry is authored around.
            packet.setPosition(Vector3f.from(hitbox.getLocation().getX(), hitbox.getLocation().getY(), hitbox.getLocation().getZ()));
            packet.setMotion(Vector3f.ZERO);
            packet.setRotation(Vector2f.from(0f, yaw));
            packet.setHeadRotation(yaw);
            packet.setBodyRotation(yaw);
            // A model placed at 4x is 4x for Java viewers; without this it
            // stood at its own size for Bedrock ones.
            // A content-folder piece a plugin put down bigger carries the
            // multiplier on its hitbox, on top of its own place: scale.
            Float placedScale = hitbox.getPersistentDataContainer().get(scaleKey, PersistentDataType.FLOAT);
            Float scale = contentScale == null ? placedScale
                : placedScale != null && placedScale > 0f ? contentScale * placedScale : contentScale;
            if (scale != null && scale != 1f) {
                packet.getMetadata().put(org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes.SCALE, scale);
            }
            session.sendUpstreamPacket(packet);
            entities.put(hitbox.getUniqueId(), geyserId);
        } catch (Exception | LinkageError e) {
            plugin.getLogger().warning(Messages.get("console.bedrock.couldnt-spawn-bedrock-entity",
                    "identifier", identifier, "error", e));
        }
    }

    /** Placement yaw: the hitbox's own record, else recovered from the rig's display entities. */
    private float rigYaw(Interaction hitbox) {
        PersistentDataContainer pdc = hitbox.getPersistentDataContainer();
        Float placed = pdc.get(placedYawKey, PersistentDataType.FLOAT);
        if (placed != null) return placed;
        String joined = pdc.get(new NamespacedKey(plugin, "display-uuids"), PersistentDataType.STRING);
        if (joined == null) joined = pdc.get(new NamespacedKey(plugin, "display-uuid"), PersistentDataType.STRING);
        if (joined == null) return 0f;
        for (String raw : joined.split(",")) {
            try {
                Entity display = Bukkit.getEntity(UUID.fromString(raw));
                if (!(display instanceof ItemDisplay)) continue;
                Float stored = display.getPersistentDataContainer().get(yawKey, PersistentDataType.FLOAT);
                return stored != null ? stored : display.getLocation().getYaw();
            } catch (IllegalArgumentException ignored) {
                // Malformed id - try the next one.
            }
        }
        return 0f;
    }
}
