import ai.resourcepack.engine.RPEnginePlugin;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ItemInfo;
import ai.resourcepack.engine.api.LiquidInfo;
import ai.resourcepack.engine.api.event.ContentLoadEvent;
import ai.resourcepack.engine.api.event.EntityDeathEvent;
import ai.resourcepack.engine.api.event.ModelAnimationEndEvent;
import ai.resourcepack.engine.api.event.ModelBindEvent;
import ai.resourcepack.engine.api.event.ModelSeatEvent;
import ai.resourcepack.engine.api.event.PlayerLiquidEvent;
import ai.resourcepack.engine.core.liquid.LiquidBiomes;
import ai.resourcepack.engine.core.liquid.LiquidBuckets;
import ai.resourcepack.engine.core.liquid.LiquidPools;
import ai.resourcepack.engine.core.liquid.Liquids;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Drives RP Engine against a real server, with no player and no client.
 *
 * <p>One scenario per server boot, named by {@code -Drpengine.it=<name>} —
 * several of the things worth checking are only true on the run AFTER the one
 * that wrote something, which no amount of arranging inside one JVM can fake.
 * {@code integration/run.mjs} runs them in order and reads the RPTEST lines
 * back out of the console.
 *
 * <p>Where this reaches into {@code core} by reflection it is doing so
 * deliberately: this is a test, not a consumer, and the point is to drive the
 * shipping code rather than a copy of it. A player is a dynamic proxy for the
 * same reason — {@code Player} is an interface, and the placement path asks it
 * for a world, a game mode, a server and a permission.
 */
public final class Harness extends JavaPlugin implements Listener {

    private int passed;
    private int failed;
    private final List<String> said = new ArrayList<>();
    private final List<BaseComponent> sentAsComponents = new ArrayList<>();

    private final List<ContentLoadEvent> loads = new ArrayList<>();
    private final List<ModelBindEvent> binds = new ArrayList<>();
    private final List<EntityDeathEvent> deaths = new ArrayList<>();
    private final List<ModelSeatEvent> seats = new ArrayList<>();
    private final List<PlayerLiquidEvent> crossings = new ArrayList<>();
    private final List<ModelAnimationEndEvent> ends = new ArrayList<>();

    /** Set by a scenario that has to wait for something before it can finish. */
    private boolean deferred;
    private boolean refuseBinds;
    private boolean refuseSeats;

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        // Late enough that the engine has built its packs and anything it
        // schedules for its own first tick has run.
        Bukkit.getScheduler().runTaskLater(this, this::run, 60L);
    }

    // ---- listeners -------------------------------------------------------

    @EventHandler
    public void onLoad(ContentLoadEvent event) {
        loads.add(event);
    }

    @EventHandler
    public void onBind(ModelBindEvent event) {
        binds.add(event);
        if (refuseBinds) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDeath(EntityDeathEvent event) {
        deaths.add(event);
    }

    @EventHandler
    public void onSeat(ModelSeatEvent event) {
        seats.add(event);
        if (refuseSeats) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onLiquid(PlayerLiquidEvent event) {
        crossings.add(event);
    }

    @EventHandler
    public void onAnimationEnd(ModelAnimationEndEvent event) {
        ends.add(event);
    }

    // ---- reporting -------------------------------------------------------

    private void check(String what, boolean ok) {
        if (ok) {
            passed++;
            System.out.println("RPTEST PASS  " + what);
        } else {
            failed++;
            System.out.println("RPTEST FAIL  " + what);
        }
    }

    private void note(String what) {
        System.out.println("RPTEST NOTE  " + what);
    }

    private void run() {
        String scenario = System.getProperty("rpengine.it", "");
        System.out.println("RPTEST SCENARIO " + scenario);
        try {
            switch (scenario) {
                case "dialogs":
                    dialogs();
                    break;
                case "old-items":
                    oldItems();
                    break;
                case "first-boot":
                    firstBoot();
                    break;
                case "painting":
                    painting();
                    break;
                case "buckets":
                    buckets();
                    break;
                case "commands":
                    commands();
                    break;
                case "events":
                    events();
                    break;
                case "blocks":
                    blocks();
                    break;
                case "orphan-rigs":
                    orphanRigs();
                    break;
                case "orphan-rigs-reaped":
                    orphanRigsReaped();
                    break;
                default:
                    failed++;
                    System.out.println("RPTEST FAIL  no scenario named " + scenario);
            }
        } catch (Throwable t) {
            threw(t);
        }
        if (!deferred) {
            finish();
        }
    }

    private void threw(Throwable t) {
        failed++;
        Throwable cause = t instanceof java.lang.reflect.InvocationTargetException
                && t.getCause() != null ? t.getCause() : t;
        System.out.println("RPTEST FAIL  harness threw: " + cause);
        cause.printStackTrace(System.out);
    }

    /** The rest of a scenario, which may throw as its start may. */
    private interface Rest {
        void run() throws Exception;
    }

    /** Prints the tally and stops the server. Called once, whenever the last check is in. */
    private void finish() {
        System.out.println("RPTEST DONE  passed=" + passed + " failed=" + failed);
        Bukkit.getScheduler().runTaskLater(this, Bukkit::shutdown, 20L);
    }

    // ---- scenarios -------------------------------------------------------

    /** The run that writes the colour datapack: it cannot be live in this JVM. */
    private void firstBoot() throws Exception {
        RPEnginePlugin engine = engine();
        Liquids liquids = (Liquids) field(engine, "liquids");
        LiquidBiomes biomes = (LiquidBiomes) field(engine, "liquidBiomes");

        LiquidInfo acid = liquids.info(id("testpack:acid")).orElse(null);
        check("acid parsed", acid != null);
        check("acid is #3FBF4A", acid != null && acid.color().orElse(-1) == 0x3FBF4A);
        check("acid keeps its rules",
                acid != null && acid.damage() == 1.0 && acid.amplifier() == 1
                        && "POISON".equals(acid.effect().orElse("")));
        check("a dye name is a colour",
                liquids.info(id("testpack:blood")).map(l -> l.color().orElse(-1) == 0xB02E26)
                        .orElse(false));
        check("0xRRGGBB is a colour, though YAML reads it as a number",
                liquids.info(id("testpack:magma")).map(l -> l.color().orElse(-1) == 0xFF6A00
                        && l.base() == LiquidInfo.Base.LAVA && l.fireproof()).orElse(false));
        check("bare hex is a colour",
                liquids.info(id("testpack:hash_unquoted")).map(l -> l.color().orElse(-1) == 0x3FBF4A)
                        .orElse(false));
        check("a liquid with no colour has none",
                liquids.info(id("testpack:plain")).map(l -> l.color().isEmpty()).orElse(false));
        check("a colour that is not one leaves the liquid loaded and untinted",
                liquids.info(id("testpack:wrong_colour")).map(l -> l.color().isEmpty()).orElse(false));

        check("a bucket item carries its liquid",
                engine.items().info(id("testpack:acid_bucket"))
                        .map(i -> "testpack:acid".equals(i.liquid().map(Object::toString).orElse("")))
                        .orElse(false));
        check("a liquid: that is not an id leaves an ordinary item",
                engine.items().info(id("testpack:broken_bucket"))
                        .map(i -> i.liquid().isEmpty()).orElse(false));

        File pack = packFolder();
        check("the datapack was written", biome(pack, "testpack_acid").isFile());
        check("the biome carries the colour as a number",
                read(biome(pack, "testpack_acid")).contains("\"water_color\": " + 0x3FBF4A));
        check("and leaves grass and foliage alone",
                !read(biome(pack, "testpack_acid")).contains("grass_color"));
        check("an untinted liquid gets no biome", !biome(pack, "testpack_plain").isFile());
        check("nor does one whose colour was rejected",
                !biome(pack, "testpack_wrong_colour").isFile());

        check("the colour is not live on the run that wrote it",
                biomes.biomeOf(id("testpack:acid")).isEmpty());
        check("and the engine knows it", biomes.restartWanted());
    }

    /** The run after that one: the biome exists, so painting can be checked. */
    private void painting() throws Exception {
        RPEnginePlugin engine = engine();
        Liquids liquids = (Liquids) field(engine, "liquids");
        LiquidPools pools = (LiquidPools) field(engine, "pools");
        LiquidBiomes biomes = (LiquidBiomes) field(engine, "liquidBiomes");

        NamespacedKey key = LiquidBiomes.keyOf(id("testpack:acid"));
        Biome tint = Registry.BIOME.get(key);
        check("the generated biome is in the registry after a restart", tint != null);
        check("and the engine resolves it", biomes.biomeOf(id("testpack:acid")).isPresent());
        if (tint == null) {
            return;
        }

        World world = Bukkit.getWorlds().get(0);
        int x = 500;
        int y = 70;
        int z = 500;
        world.getChunkAt(x >> 4, z >> 4).load(true);
        Biome originally = world.getBiome(x, y, z);

        LiquidPools.Pool pool = pools.add(id("testpack:acid"), world.getName(),
                new int[] {x, y, z}, new int[] {x + 9, y + 4, z + 9});
        Optional<Biome> was = biomes.paint(world, x, y, z, x + 9, y + 4, z + 9, id("testpack:acid"));
        check("paint reports the biome it replaced", was.isPresent() && was.get() == originally);
        was.ifPresent(b -> pool.remember(b.getKey().toString()));

        check("the near corner is tinted", world.getBiome(x, y, z) == tint);
        check("the far corner is tinted", world.getBiome(x + 9, y + 4, z + 9) == tint);
        check("the middle is tinted", world.getBiome(x + 5, y + 2, z + 5) == tint);
        check("a cell well outside is untouched", world.getBiome(x + 40, y, z + 40) != tint);

        check("a point inside the box resolves to the liquid",
                liquids.at(new Location(world, x + 3, y + 1, z + 3))
                        .map(l -> "testpack:acid".equals(l.id().toString())).orElse(false));
        check("a point outside does not",
                liquids.at(new Location(world, x + 40, y, z + 40)).isEmpty());

        pools.save(getLogger());
        LiquidPools reread = new LiquidPools(engine.getDataFolder());
        reread.load(getLogger());
        check("pools survive a save and load", reread.pools().size() == pools.pools().size());
        check("the biome to restore survives with them",
                reread.pools().stream().anyMatch(p -> p.was().isPresent()));
        check("a pool written before colours existed still loads",
                pools.pools().stream().anyMatch(p -> "old:pool".equals(
                        p.liquid().map(ContentId::toString).orElse(""))
                        && p.was().isEmpty()));

        biomes.restore(world, x, y, z, x + 9, y + 4, z + 9, originally);
        check("clearing puts the biome back", world.getBiome(x + 5, y + 2, z + 5) == originally);

        check("an untinted liquid paints nothing",
                biomes.paint(world, x, y, z, x + 1, y + 1, z + 1, id("testpack:plain")).isEmpty());
        check("a liquid that does not exist paints nothing",
                biomes.paint(world, x, y, z, x + 1, y + 1, z + 1, id("testpack:nope")).isEmpty());
    }

    /** The bucket, and a reload that adds and removes a colour. */
    private void buckets() throws Exception {
        RPEnginePlugin engine = engine();
        Liquids liquids = (Liquids) field(engine, "liquids");
        LiquidPools pools = (LiquidPools) field(engine, "pools");
        LiquidBiomes biomes = (LiquidBiomes) field(engine, "liquidBiomes");
        LiquidBuckets buckets = new LiquidBuckets(liquids, pools, biomes, getLogger());

        World world = Bukkit.getWorlds().get(0);
        Biome tint = biomes.biomeOf(id("testpack:acid")).orElse(null);
        int x = 320;
        int y = 80;
        int z = 320;
        world.getChunkAt(x >> 4, z >> 4).load(true);
        for (int i = 0; i <= 14; i++) {
            world.getBlockAt(x + i, y, z).setType(Material.STONE, false);
            world.getBlockAt(x + i, y + 1, z).setType(Material.AIR, false);
        }

        Player player = fakePlayer(world, GameMode.SURVIVAL);
        ItemInfo acidBucket = engine.items().info(id("testpack:acid_bucket")).orElseThrow();
        ItemStack held = new ItemStack(Material.BUCKET, 3);
        Block floor = world.getBlockAt(x, y, z);

        int before = pools.pools().size();
        check("the click was handled", buckets.place(player, acidBucket, held, floor, BlockFace.UP));
        check("water is standing on the block clicked",
                world.getBlockAt(x, y + 1, z).getType() == Material.WATER);
        check("the block clicked was not replaced", floor.getType() == Material.STONE);
        check("a pool was made", pools.pools().size() == before + 1);
        check("the place counts as the liquid",
                liquids.at(world.getBlockAt(x, y + 1, z).getLocation())
                        .map(l -> "testpack:acid".equals(l.id().toString())).orElse(false));
        check("the water is tinted", tint != null && world.getBiome(x, y + 1, z) == tint);
        check("a survival bucket is spent", held.getAmount() == 2);

        buckets.place(player, acidBucket, held, world.getBlockAt(x + 1, y, z), BlockFace.UP);
        check("a second click beside it did not make a second pool",
                pools.pools().size() == before + 1);
        check("and both blocks are the liquid",
                liquids.at(world.getBlockAt(x + 1, y + 1, z).getLocation()).isPresent());

        ItemStack full = new ItemStack(Material.BUCKET, 1);
        buckets.place(fakePlayer(world, GameMode.CREATIVE), acidBucket, full,
                world.getBlockAt(x + 3, y, z), BlockFace.UP);
        check("a creative bucket is not spent", full.getAmount() == 1);

        buckets.place(player, engine.items().info(id("testpack:magma_bucket")).orElseThrow(),
                new ItemStack(Material.BUCKET, 1), world.getBlockAt(x + 6, y, z), BlockFace.UP);
        check("a lava-based liquid places lava",
                world.getBlockAt(x + 6, y + 1, z).getType() == Material.LAVA);

        check("an item with no liquid is not a bucket",
                !buckets.place(player, engine.items().info(id("testpack:broken_bucket")).orElseThrow(),
                        new ItemStack(Material.BUCKET, 1), world.getBlockAt(x + 8, y, z), BlockFace.UP));

        said.clear();
        check("a bucket of a liquid this server does not have says so",
                buckets.place(player, engine.items().info(id("testpack:ghost_bucket")).orElseThrow(),
                        new ItemStack(Material.BUCKET, 1), world.getBlockAt(x + 10, y, z), BlockFace.UP)
                        && said.stream().anyMatch(s -> s.contains("no liquid called")));
        check("and places nothing", world.getBlockAt(x + 10, y + 1, z).getType() != Material.WATER);

        // ---- a command named in chat is clickable -------------------------
        // Two real messages: one that names a command with nothing to fill in,
        // and one that is a usage line full of placeholders.
        org.bukkit.command.PluginCommand rpengine = Bukkit.getServer().getPluginCommand("rpengine");
        said.clear();
        sentAsComponents.clear();
        // Straight to the executor: Paper refuses to dispatch for a sender
        // that is not one of its own command listeners, and what is being
        // tested is the message the command writes.
        rpengine.getExecutor().onCommand(player, rpengine, "rp", new String[] {"liquid", "fill"});

        check("the message reached the player",
                said.stream().anyMatch(line -> line.contains("/rp liquid corner")));
        check("with the command in it clickable", !clicks().isEmpty());
        check("and the click carries exactly the command, not the sentence after it",
                clicks().stream().anyMatch(c -> c.getValue().equals("/rp liquid corner")));
        check("a command with nothing to fill in is run on click",
                clicks().stream().anyMatch(c -> c.getAction() == ClickEvent.Action.RUN_COMMAND));

        said.clear();
        sentAsComponents.clear();
        rpengine.getExecutor().onCommand(player, rpengine, "rp", new String[] {"give"});
        check("a usage line is clickable too",
                clicks().stream().anyMatch(c -> c.getValue().startsWith("/rp give")));
        check("and is suggested rather than run, since it has a blank in it",
                clicks().stream().anyMatch(c -> c.getAction() == ClickEvent.Action.SUGGEST_COMMAND));

        world.getBlockAt(x + 12, y + 1, z).setType(Material.STONE, false);
        check("a click with no room places nothing",
                !buckets.place(player, acidBucket, new ItemStack(Material.BUCKET, 1),
                        world.getBlockAt(x + 12, y, z), BlockFace.UP));

        check("clicking standing water replaces that block, not the one above",
                buckets.place(player, acidBucket, new ItemStack(Material.BUCKET, 1),
                        world.getBlockAt(x + 1, y + 1, z), BlockFace.UP)
                        && world.getBlockAt(x + 1, y + 2, z).getType() != Material.WATER);

        world.getBlockAt(x + 14, y + 1, z).setType(Material.TORCH, false);
        check("a click on a torch places above it rather than through it",
                buckets.place(player, acidBucket, new ItemStack(Material.BUCKET, 1),
                        world.getBlockAt(x + 14, y + 1, z), BlockFace.UP)
                        && world.getBlockAt(x + 14, y + 1, z).getType() == Material.TORCH
                        && world.getBlockAt(x + 14, y + 2, z).getType() == Material.WATER);

        // ---- a reload that adds a colour, and one that takes it away -----
        File yml = new File(engine.getDataFolder(), "content/testpack/liquids/liquids.yml");
        String original = read(yml);
        Files.write(yml.toPath(),
                (original + "\nlate:\n  base: water\n  color: CYAN\n").getBytes(StandardCharsets.UTF_8));
        reload(engine);

        check("a liquid added by a reload is loaded", liquids.info(id("testpack:late")).isPresent());
        check("its biome is written", biome(packFolder(), "testpack_late").isFile());
        check("but it is not live until a restart", biomes.biomeOf(id("testpack:late")).isEmpty());
        check("and the engine says so", biomes.restartWanted());
        check("a colour that was already live still resolves",
                biomes.biomeOf(id("testpack:acid")).isPresent());

        Files.write(yml.toPath(), original.getBytes(StandardCharsets.UTF_8));
        reload(engine);
        // The packs of the reload above are still being written, off the main
        // thread, so this one is queued behind it.
        afterRebuild(engine, 200, () -> check("a liquid taken out of the pack takes its biome with it",
                !biome(packFolder(), "testpack_late").isFile()));
    }

    /**
     * The rest of a scenario, once no rebuild is running or waiting, or after
     * {@code ticks} whatever is. Finishes the run unless the rest waits too.
     */
    private void afterRebuild(RPEnginePlugin engine, int ticks, Rest then) {
        deferred = true;
        boolean busy;
        try {
            busy = (boolean) field(engine, "building") || field(engine, "rebuildNextFor") != null;
        } catch (Exception e) {
            check("the engine says whether it is rebuilding: " + e, false);
            busy = false;
        }
        if (busy && ticks > 0) {
            Bukkit.getScheduler().runTaskLater(this, () -> afterRebuild(engine, ticks - 1, then), 1L);
            return;
        }
        check("the reload finished", !busy);
        deferred = false;
        try {
            then.run();
        } catch (Throwable t) {
            threw(t);
        }
        if (!deferred) {
            finish();
        }
    }

    /** Whether the two player commands are registered, per the config. */
    private void dialogs() throws Exception {
        Class<?> bridge = Class.forName("ai.resourcepack.engine.libs.dialogruntime.DialogPackets");
        Method decode = bridge.getMethod("decode", String.class);
        check("runtime exposes the direct-holder dialog sender",
                Class.forName("net.minecraft.server.level.ServerPlayer")
                        .getMethod("openDialog", Class.forName("net.minecraft.core.Holder")) != null);
        for (int count = 1; count <= 3; count++) {
            String buttons = java.util.stream.IntStream.range(0, count)
                    .mapToObj(i -> "{\"label\":\"Button " + i + "\",\"width\":100}")
                    .collect(java.util.stream.Collectors.joining(","));
            Object holder = decode.invoke(null, "{\"type\":\"minecraft:multi_action\",\"title\":\"Test\","
                    + "\"body\":[{\"type\":\"minecraft:plain_message\",\"contents\":\"Line one\\nLine two\"}],"
                    + "\"columns\":1,\"actions\":[" + buttons + "]}");
            check("direct dialog codec accepts " + count + " buttons and multiline text without a datapack", holder != null);
        }
        Object form = decode.invoke(null, "{\"type\":\"minecraft:multi_action\",\"title\":\"Form\",\"pause\":false,\"after_action\":\"none\","
                + "\"inputs\":[{\"type\":\"minecraft:text\",\"key\":\"name\",\"label\":\"Name\"}],"
                + "\"actions\":[{\"label\":\"Send\",\"action\":{\"type\":\"minecraft:dynamic/run_command\",\"template\":\"say $(name)\"}}]}");
        check("direct dialog codec accepts input command templates", form != null);
    }

    /** ItemsAdder's and Nexo's items, as those plugins leave them, against the server's own item parser. */
    private void oldItems() throws Exception {
        String gems = "custom_data={itemsadder:{namespace:\"gems\",id:\"%s\"}%s}";
        org.bukkit.inventory.ItemFactory factory = Bukkit.getItemFactory();
        org.bukkit.inventory.Inventory chest = Bukkit.createInventory(null, 27);

        org.bukkit.inventory.ItemStack ruby = factory.createItemStack(
                "paper[custom_model_data={floats:[10001f]}," + gems.formatted("ruby", "") + "]");
        ruby.setAmount(7);
        org.bukkit.inventory.meta.ItemMeta named = ruby.getItemMeta();
        named.setDisplayName("\u00a7cRuby");
        named.setLore(List.of("\u00a77Shiny."));
        ruby.setItemMeta(named);
        chest.setItem(0, ruby);

        org.bukkit.inventory.ItemStack sword = factory.createItemStack("diamond_sword[damage=40,repair_cost=3,"
                + "enchantments={sharpness:5,unbreaking:3},max_damage=250,"
                + gems.formatted("ruby_sword", ",other:{kept:1b},PublicBukkitValues:{\"souls:owner\":\"Ann\"}") + "]");
        org.bukkit.inventory.meta.ItemMeta renamed = sword.getItemMeta();
        renamed.setDisplayName("Dad's sword");
        sword.setItemMeta(renamed);
        chest.setItem(4, sword);

        chest.setItem(5, factory.createItemStack("paper[custom_data={PublicBukkitValues:{\"nexo:id\":\"topaz\"}}]"));
        org.bukkit.inventory.ItemStack gone = factory.createItemStack("paper[" + gems.formatted("emerald", "") + "]");
        chest.setItem(6, gone.clone());
        org.bukkit.inventory.ItemStack fake = new org.bukkit.inventory.ItemStack(Material.STONE);
        org.bukkit.inventory.meta.ItemMeta typed = fake.getItemMeta();
        typed.setDisplayName("custom_data={itemsadder:{namespace:\"gems\",id:\"ruby\"}}");
        fake.setItemMeta(typed);
        chest.setItem(7, fake.clone());

        Object old = field(engine(), "oldItems");
        Object tally = old.getClass().getMethod("convert", org.bukkit.inventory.Inventory.class).invoke(old, chest);
        check("three old items were converted", tally.getClass().getMethod("converted").invoke(tally).equals(3));
        check("the one no pack has was named",
                tally.getClass().getMethod("unknown").invoke(tally).toString().equals("[gems:emerald]"));

        ai.resourcepack.engine.api.Items items = engine().items();
        check("an untouched old item is a new one exactly, so the two stack",
                items.create(id("oldgems:ruby"), 7).orElseThrow().equals(chest.getItem(0)));
        check("a Nexo item is found by its bare id",
                items.idOf(chest.getItem(5)).equals(java.util.Optional.of(id("oldnexo:topaz"))));
        check("an item nothing is loaded for is left alone", gone.equals(chest.getItem(6)));
        check("a name that reads like an id is only a name", fake.equals(chest.getItem(7)));

        check("ItemsAdder's DAMAGE_ALL is sharpness", items.create(id("oldgems:ruby_sword")).orElseThrow()
                .getEnchantmentLevel(org.bukkit.enchantments.Enchantment.SHARPNESS) == 1);

        org.bukkit.inventory.ItemStack kept = chest.getItem(4);
        org.bukkit.inventory.meta.ItemMeta meta = kept.getItemMeta();
        note("the converted sword: " + meta.getAsComponentString());
        check("the sword is ours", items.is(kept, id("oldgems:ruby_sword")));
        check("with the enchantments it had", kept.getEnchantments().size() == 2
                && kept.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.SHARPNESS) == 5);
        check("and its wear and repair cost", ((org.bukkit.inventory.meta.Damageable) meta).getDamage() == 40
                && ((org.bukkit.inventory.meta.Repairable) meta).getRepairCost() == 3);
        check("and the name it was given", meta.getDisplayName().equals("Dad's sword"));
        check("and what other plugins wrote on it", meta.getAsComponentString().replace(" ", "").contains("other:{kept:1b}")
                && "Ann".equals(meta.getPersistentDataContainer().get(
                        new NamespacedKey("souls", "owner"), org.bukkit.persistence.PersistentDataType.STRING)));
        check("and not the old identity", !meta.getAsComponentString().contains("itemsadder"));

        Object again = old.getClass().getMethod("convert", org.bukkit.inventory.Inventory.class).invoke(old, chest);
        check("a second pass changes nothing", again.getClass().getMethod("converted").invoke(again).equals(0));
        check("/rp convert answers the console",
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "rp convert"));
    }

    private void commands() {
        boolean wanted = engine().getConfig().getBoolean("emotes.player-commands", true);
        note("emotes.player-commands is " + wanted);

        check("/emote matches the setting",
                (Bukkit.getServer().getPluginCommand("emote") != null) == wanted);
        // Never withdrawn, whatever the setting says: it is what an
        // invitation's buttons run, and a player who cannot reply cannot
        // decline being pulled into an emote.
        check("/emotereply is registered either way",
                Bukkit.getServer().getPluginCommand("emotereply") != null);
        check("the namespaced form of /emote matches too",
                (Bukkit.getServer().getPluginCommand("rpengine:emote") != null) == wanted);
        check("and an invitation's buttons still have something to run",
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "emotereply accept nope"));
        check("dispatching it matches too",
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "emote wave") == wanted);
        check("/rpengine is there either way",
                Bukkit.getServer().getPluginCommand("rpengine") != null);
        check("and so is its /rp alias", Bukkit.getServer().getPluginCommand("rp") != null);
        check("and /rp emote is there either way",
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "rp emotes"));
    }

    /** The events: do they fire, do they carry the right thing, does a cancel hold. */
    private void events() throws Exception {
        RPEnginePlugin engine = engine();

        note("loads seen before the reload: " + loads.size()
                + " (STARTUP fires before a plugin loading after RP Engine can listen)");
        reload(engine);
        // Fired once the packs are written, which is off the main thread.
        afterRebuild(engine, 200, () -> eventsOnceLoaded(engine));
    }

    private void eventsOnceLoaded(RPEnginePlugin engine) throws Exception {
        check("a reload fires ContentLoadEvent", !loads.isEmpty());
        ContentLoadEvent load = loads.get(loads.size() - 1);
        check("it says RELOAD", load.cause() == ContentLoadEvent.Cause.RELOAD);
        check("it counts the packs", load.namespaces() >= 1);
        check("it counts the content", load.definitions() >= 1);
        check("and the registry is answerable by then",
                engine.items().info(id("testpack:acid_bucket")).isPresent());

        World world = Bukkit.getWorlds().get(0);
        Location at = new Location(world, 260, 80, 260);
        world.getChunkAt(at).load(true);
        Entity mob = world.spawnEntity(at, EntityType.ZOMBIE);
        ContentId model = id("testpack:acid_bucket");

        boolean bound = engine.models().bind(mob, model);
        check("binding fires ModelBindEvent", !binds.isEmpty());
        check("as a BIND naming the model and the mob",
                !binds.isEmpty() && binds.get(0).action() == ModelBindEvent.Action.BIND
                        && binds.get(0).host() == mob && model.equals(binds.get(0).model()));
        check("and the bind went through", bound);

        int before = binds.size();
        engine.models().unbind(mob);
        check("unbinding fires it too", binds.size() == before + 1);
        check("as an UNBIND naming what came off",
                binds.get(binds.size() - 1).action() == ModelBindEvent.Action.UNBIND
                        && model.equals(binds.get(binds.size() - 1).model()));

        refuseBinds = true;
        boolean refused = engine.models().bind(mob, model);
        refuseBinds = false;
        check("cancelling refuses the bind", !refused);
        check("and nothing was put on the mob", mob.getPassengers().isEmpty());

        Object creatures = field(engine, "creatures");
        Method spawn = creatures.getClass().getMethod("spawn", Location.class, ContentId.class);
        Entity sentry = (Entity) ((Optional<?>) spawn.invoke(creatures,
                new Location(world, 262, 80, 262), id("testpack:sentry"))).orElse(null);
        check("a custom entity spawned", sentry != null);
        if (sentry != null) {
            ((LivingEntity) sentry).setHealth(0);
            check("killing it fires EntityDeathEvent", !deaths.isEmpty());
            check("which says what it was",
                    !deaths.isEmpty() && "testpack:sentry".equals(deaths.get(0).id().toString())
                            && deaths.get(0).entity() == sentry);
        }
        mob.remove();

        // ---- ModelSeatEvent -----------------------------------------------
        // Fired at the top of Seats.sit, before anything is spawned, so a
        // proxy player is enough to reach it — and cancelling it is the whole
        // contract.
        Object seatService = field(engine, "seats");
        Method sit = seatService.getClass().getMethod("sit", Player.class, Location.class);
        Player sitter = fakePlayer(world, GameMode.SURVIVAL);
        Location chair = new Location(world, 264, 80, 264);

        seats.clear();
        try {
            sit.invoke(seatService, sitter, chair);
        } catch (java.lang.reflect.InvocationTargetException mounting) {
            // Expected: the event fires first, then the real mount rejects a
            // proxy. What is under test is everything up to that point.
            note("the mount itself needs a real player: " + mounting.getCause());
        }
        check("sitting fires ModelSeatEvent", !seats.isEmpty());
        check("which carries where the seat is",
                !seats.isEmpty() && seats.get(0).seat().getBlockY() == 80);

        // Seats.sit spawns its stand before mounting, and the mount threw, so
        // the stand is left behind. A real player never takes that path.
        for (org.bukkit.entity.Entity stray : world.getNearbyEntities(chair, 4, 4, 4)) {
            if (stray instanceof org.bukkit.entity.ArmorStand) {
                stray.remove();
            }
        }

        seats.clear();
        refuseSeats = true;
        boolean refusedSeat = (boolean) sit.invoke(seatService, sitter, chair);
        refuseSeats = false;
        check("cancelling it leaves them standing", !refusedSeat);

        // ---- PlayerLiquidEvent ---------------------------------------------
        // The crossing, not the tick: Liquids only walks real online players,
        // so the two halves are driven directly.
        Object liquids = field(engine, "liquids");
        Method entered = liquids.getClass().getDeclaredMethod("entered", Player.class, ContentId.class);
        Method left = liquids.getClass().getDeclaredMethod("left", Player.class);
        entered.setAccessible(true);
        left.setAccessible(true);

        crossings.clear();
        entered.invoke(liquids, sitter, id("testpack:acid"));
        check("going into a liquid fires PlayerLiquidEvent",
                crossings.size() == 1
                        && crossings.get(0).action() == PlayerLiquidEvent.Action.ENTERED
                        && "testpack:acid".equals(crossings.get(0).liquid().toString()));

        crossings.clear();
        entered.invoke(liquids, sitter, id("testpack:acid"));
        check("staying in it fires nothing more", crossings.isEmpty());

        crossings.clear();
        entered.invoke(liquids, sitter, id("testpack:blood"));
        check("swimming from one into another is two events, in order",
                crossings.size() == 2
                        && crossings.get(0).action() == PlayerLiquidEvent.Action.LEFT
                        && "testpack:acid".equals(crossings.get(0).liquid().toString())
                        && crossings.get(1).action() == PlayerLiquidEvent.Action.ENTERED
                        && "testpack:blood".equals(crossings.get(1).liquid().toString()));

        crossings.clear();
        left.invoke(liquids, sitter);
        check("coming out fires LEFT naming what they were in",
                crossings.size() == 1
                        && crossings.get(0).action() == PlayerLiquidEvent.Action.LEFT
                        && "testpack:blood".equals(crossings.get(0).liquid().toString()));

        crossings.clear();
        left.invoke(liquids, sitter);
        check("and being out of it fires nothing", crossings.isEmpty());

        // ---- ModelAnimationEndEvent -----------------------------------------
        animationEnds(engine, world);
    }

    /**
     * Custom blocks: the state goes down, comes back as the right id, and does
     * not change when the world around it does.
     */
    private void blocks() throws Exception {
        RPEnginePlugin engine = engine();
        Object custom = field(engine, "blocks");
        Object states = field(engine, "blockStates");

        Method info = custom.getClass().getMethod("info", ContentId.class);
        Method ids = custom.getClass().getMethod("ids");
        Method at = custom.getClass().getMethod("at", org.bukkit.block.Block.class);
        Method existing = states.getClass().getMethod("existing",
                Class.forName("ai.resourcepack.engine.api.BlockInfo"));

        check("blocks are loaded", !((java.util.Collection<?>) ids.invoke(custom)).isEmpty());

        Object ore = ((Optional<?>) info.invoke(custom, id("testpack:ruby_ore"))).orElse(null);
        check("the ore is one of them", ore != null);
        Object number = ((Optional<?>) existing.invoke(states, ore)).orElse(null);
        check("and it was allocated a state", number != null);
        note("testpack:ruby_ore is note_block state " + number);

        // The item that places it exists without the pack declaring one.
        check("a block is an item too",
                engine.items().info(id("testpack:ruby_ore")).isPresent());
        check("and that item is the base block",
                "NOTE_BLOCK".equals(engine.items().info(id("testpack:ruby_ore"))
                        .map(i -> i.material()).orElse("")));

        World world = Bukkit.getWorlds().get(0);
        int x = 340;
        int y = 80;
        int z = 340;
        world.getChunkAt(x >> 4, z >> 4).load(true);

        // Put the state down the way the place handler does, then ask the
        // engine what is standing there.
        Method stateOf = Class.forName("ai.resourcepack.engine.core.block.BlockStates")
                .getMethod("identityOf", Class.forName("ai.resourcepack.engine.api.BlockInfo$Base"),
                        int.class);
        Object base = ore.getClass().getMethod("base").invoke(ore);
        String state = (String) stateOf.invoke(null, base, number);
        Block block = world.getBlockAt(x, y, z);
        block.setBlockData(Bukkit.createBlockData("minecraft:note_block[" + state + "]"), false);

        Object found = ((Optional<?>) at.invoke(custom, block)).orElse(null);
        check("a placed state reads back as the right block",
                found != null && found.getClass().getMethod("id").invoke(found).toString()
                        .equals("testpack:ruby_ore"));

        // The thing that breaks this feature: a neighbour change recomputing
        // the instrument. Physics is cancelled for ours, so it holds.
        String before = block.getBlockData().getAsString();
        world.getBlockAt(x, y - 1, z).setType(Material.EMERALD_BLOCK, true);
        world.getBlockAt(x, y - 1, z).setType(Material.HAY_BLOCK, true);
        // The game may change the instrument; what it must not change is
        // which block this is.
        note("before: " + before);
        note("after:  " + block.getBlockData().getAsString());
        Object still = ((Optional<?>) at.invoke(custom, block)).orElse(null);
        check("a block underneath does not change what it is",
                still != null && still.getClass().getMethod("id").invoke(still).toString()
                        .equals("testpack:ruby_ore"));

        // A vanilla note block is still a vanilla note block.
        Block plain = world.getBlockAt(x + 2, y, z);
        plain.setType(Material.NOTE_BLOCK, false);
        check("an ordinary note block is not one of ours",
                ((Optional<?>) at.invoke(custom, plain)).isEmpty());

        check("the mushroom base allocates separately",
                ((Optional<?>) existing.invoke(states,
                        ((Optional<?>) info.invoke(custom, id("testpack:inert_block"))).orElseThrow()))
                        .isPresent());

        block.setType(Material.AIR, false);
        plain.setType(Material.AIR, false);
    }

    /**
     * The three ways an animation ends, on a real placed rig.
     *
     * <p>FINISHED is the one that needs waiting for: a one-shot ends when it
     * runs out, which is half a second of real time, so the scenario defers
     * its own ending until the timer has had a chance to fire. That is also
     * the only way to catch the booking being wrong, which a synchronous
     * assertion would not.
     */
    private void animationEnds(RPEnginePlugin engine, World world) {
        Location at = new Location(world, 268, 80, 268);
        world.getChunkAt(at).load(true);
        Optional<ai.resourcepack.engine.api.Placement> placed =
                engine.models().place(at, "testpack:windmill",
                        ai.resourcepack.engine.api.PlaceOptions.defaults());
        check("an animated model can be placed", placed.isPresent());
        if (placed.isEmpty()) {
            return;
        }
        ai.resourcepack.engine.api.Placement rig = placed.get();

        ends.clear();
        check("a loop plays", rig.play("spin"));
        check("and starting it ends nothing", ends.isEmpty());

        ends.clear();
        check("another animation plays over it", rig.play("open"));
        check("which ends the first as REPLACED",
                ends.size() == 1 && "spin".equals(ends.get(0).animation())
                        && ends.get(0).cause() == ModelAnimationEndEvent.Cause.REPLACED);

        ends.clear();
        check("stopping works", rig.stop());
        check("and ends it as STOPPED",
                ends.size() == 1 && ends.get(0).cause() == ModelAnimationEndEvent.Cause.STOPPED);

        deferred = true;
        oneShot(rig, 1);
    }

    /**
     * A one-shot, and then the wait. Its length is half a second, so a second
     * and a half is plenty and still quick.
     *
     * <p>Twice, an odd number of ticks apart: a placed model is posed every
     * other tick, and the end used to go unsaid when it ran out on one of them.
     */
    private void oneShot(ai.resourcepack.engine.api.Placement rig, int round) {
        ends.clear();
        check("a one-shot plays, round " + round, rig.play("pop"));
        Bukkit.getScheduler().runTaskLater(this, () -> {
            check("and ends on its own as FINISHED, once, round " + round,
                    ends.stream().filter(end -> "pop".equals(end.animation())
                            && end.cause() == ModelAnimationEndEvent.Cause.FINISHED).count() == 1);
            if (round < 2) {
                oneShot(rig, round + 1);
                return;
            }
            ends.clear();
            rig.play("pop");
            rig.stop();
            Bukkit.getScheduler().runTaskLater(this, () -> {
                check("one that was stopped does not finish as well", ends.stream().noneMatch(
                        end -> end.cause() == ModelAnimationEndEvent.Cause.FINISHED));
                rig.remove(false);
                finish();
            }, 31L);
        }, 31L);
    }

    /** The model id on the part that names a yaw host, and so is garbage after a restart. */
    private static final String CARRIED_MARK = "harness:orphan_carried";
    /** The model id on the part that names none, and so is an ordinary placed statue. */
    private static final String PLACED_MARK = "harness:orphan_placed";

    /**
     * Writes a carried rig part to disk, the way a jar before 0.1.50 did.
     *
     * <p>A part that names a yaw host belongs to a vehicle or an emote prop,
     * and the anchor it names has never been saved — so one that comes back out
     * of a chunk can never be reunited with anything, and nothing but this rule
     * would ever remove it. They used to be spawned persistent, and every chunk
     * unload, content reload and restart left another full set standing in the
     * same spot: one parked demo vehicle reached fifty thousand displays and
     * pushed its entity chunk past Paper's oversized limit.
     *
     * <p>Two of them, because the rule has to tell them apart: the carried one
     * must go and the placed one — same keys, no yaw host — must not, or every
     * statue on the server disappears on the next restart.
     *
     * <p>This boot only puts them there. Reaping is a LOAD-time rule, which
     * nothing inside one JVM can fake, so the checks are in the scenario after.
     */
    private void orphanRigs() {
        World world = Bukkit.getWorlds().get(0);
        Location at = world.getSpawnLocation().add(0, 1, 0);

        spawnPart(world, at, CARRIED_MARK, UUID.randomUUID().toString());
        spawnPart(world, at, PLACED_MARK, null);

        check("the carried part is in the world", partsMarked(CARRIED_MARK) == 1);
        check("so is the placed one", partsMarked(PLACED_MARK) == 1);
        check("and neither is taken away in the session that spawned them",
                partsMarked(CARRIED_MARK) + partsMarked(PLACED_MARK) == 2);
        note("both are persistent, so the shutdown below writes them to the chunk");
    }

    /** The run after that one: what came back out of the chunk, and what did not. */
    private void orphanRigsReaped() {
        World world = Bukkit.getWorlds().get(0);
        // Loading it explicitly rather than trusting the spawn radius: if the
        // chunk was already up, the engine's own enable-time sweep has been
        // through it; if it was not, this is what fires EntitiesLoadEvent. The
        // rule has to hold either way, which is the whole point of checking it
        // from a second boot rather than from a unit test.
        Location at = world.getSpawnLocation();
        world.getChunkAt(at).load(true);

        check("the placed part survived the restart", partsMarked(PLACED_MARK) == 1);
        check("the carried part did not", partsMarked(CARRIED_MARK) == 0);
        check("and nothing naming a yaw host is left in the world anywhere",
                namingAYawHost() == 0);
    }

    /**
     * One rig part display, marked so the boot after this one can find it.
     *
     * @param anchor the yaw host to name, or null for a placed part that names
     *               none — the single difference the reaping rule turns on
     */
    private void spawnPart(World world, Location at, String mark, String anchor) {
        world.spawn(at, ItemDisplay.class, display -> {
            display.setPersistent(true);
            PersistentDataContainer pdc = display.getPersistentDataContainer();
            pdc.set(engineKey("model-id"), PersistentDataType.STRING, mark);
            pdc.set(engineKey("part-index"), PersistentDataType.INTEGER, 0);
            if (anchor != null) {
                pdc.set(engineKey("rig-yaw-host"), PersistentDataType.STRING, anchor);
            }
        });
    }

    private int partsMarked(String mark) {
        int found = 0;
        for (World world : Bukkit.getWorlds()) {
            for (ItemDisplay display : world.getEntitiesByClass(ItemDisplay.class)) {
                if (mark.equals(display.getPersistentDataContainer()
                        .get(engineKey("model-id"), PersistentDataType.STRING))) {
                    found++;
                }
            }
        }
        return found;
    }

    private int namingAYawHost() {
        int found = 0;
        for (World world : Bukkit.getWorlds()) {
            for (ItemDisplay display : world.getEntitiesByClass(ItemDisplay.class)) {
                if (display.getPersistentDataContainer()
                        .has(engineKey("rig-yaw-host"), PersistentDataType.STRING)) {
                    found++;
                }
            }
        }
        return found;
    }

    /** A key in the ENGINE's namespace, which is where rig state lives. See Host. */
    private NamespacedKey engineKey(String name) {
        return new NamespacedKey(engine(), name);
    }

    // ---- plumbing --------------------------------------------------------

    private RPEnginePlugin engine() {
        return (RPEnginePlugin) Bukkit.getPluginManager().getPlugin("RPEngine");
    }

    private static void reload(RPEnginePlugin engine) throws Exception {
        Method reload = engine.getClass().getDeclaredMethod("reloadContent", CommandSender.class);
        reload.setAccessible(true);
        reload.invoke(engine, Bukkit.getConsoleSender());
    }

    private File packFolder() {
        return new File(Bukkit.getWorlds().get(0).getWorldFolder(), "datapacks/rpengine_liquids");
    }

    private static File biome(File pack, String name) {
        return new File(pack, "data/rpengine/worldgen/biome/" + name + ".json");
    }

    private static String read(File file) throws Exception {
        return file.isFile()
                ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8) : "";
    }

    private static Object field(Object owner, String name) throws Exception {
        Field found = owner.getClass().getDeclaredField(name);
        found.setAccessible(true);
        return found.get(owner);
    }

    private static ContentId id(String written) {
        return ContentId.parse(written).orElseThrow();
    }

    /** The click events on whatever was last sent to the fake player. */
    private List<ClickEvent> clicks() {
        List<ClickEvent> found = new ArrayList<>();
        for (BaseComponent part : sentAsComponents) {
            if (part.getClickEvent() != null) {
                found.add(part.getClickEvent());
            }
        }
        return found;
    }

    /** Catches what {@code player.spigot().sendMessage(...)} sends. */
    private final Player.Spigot spigot = new Player.Spigot() {
        @Override
        public void sendMessage(BaseComponent... components) {
            StringBuilder plain = new StringBuilder();
            for (BaseComponent part : components) {
                sentAsComponents.add(part);
                plain.append(part.toPlainText());
            }
            said.add(plain.toString());
        }
    };

    /** A Player that exists only to be handed to the code under test. */
    private Player fakePlayer(World world, GameMode mode) {
        Location standing = new Location(world, 0, 80, 0);
        InvocationHandler handler = (proxy, method, args) -> {
            switch (method.getName()) {
                case "getWorld":
                    return world;
                case "getLocation":
                    return standing.clone();
                case "getUniqueId":
                    return java.util.UUID.nameUUIDFromBytes("harness".getBytes());
                case "getServer":
                    return Bukkit.getServer();
                case "getGameMode":
                    return mode;
                case "hasPermission":
                case "isOp":
                    return true;
                case "sendMessage":
                    if (args != null && args.length > 0 && args[0] instanceof String) {
                        said.add((String) args[0]);
                    }
                    return null;
                case "spigot":
                    // Not an interface, so it cannot be part of the proxy: a
                    // real subclass, which is also how the component messages
                    // this player is sent get captured.
                    return spigot;
                case "getName":
                    return "Harness";
                case "toString":
                    return "HarnessPlayer";
                case "hashCode":
                    return 1;
                case "equals":
                    return proxy == args[0];
                default:
                    Class<?> type = method.getReturnType();
                    if (type == boolean.class) {
                        return false;
                    }
                    if (type == int.class) {
                        return 0;
                    }
                    if (type == double.class || type == float.class) {
                        return 0d;
                    }
                    return null;
            }
        };
        return (Player) Proxy.newProxyInstance(getClassLoader(),
                new Class<?>[] {Player.class, CommandSender.class}, handler);
    }
}
