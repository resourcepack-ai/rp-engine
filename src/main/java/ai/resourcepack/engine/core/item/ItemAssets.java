package ai.resourcepack.engine.core.item;

import ai.resourcepack.engine.api.Bundle;
import ai.resourcepack.engine.api.ContentDefinition;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentKind;
import ai.resourcepack.engine.api.ItemInfo;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.api.ModelInfo;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.armor3d.Armor3dSet;
import ai.resourcepack.engine.core.model.ModelDefinitions;
import ai.resourcepack.engine.core.model.ModelFit;
import ai.resourcepack.engine.core.model.ModelRigs;
import ai.resourcepack.engine.core.pack.PackContributor;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Writes the two files an item needs to render, so nobody has to write them by
 * hand.
 *
 * <p>Since 1.21.4 an item's appearance is chosen by the string-valued
 * {@code minecraft:item_model} component, which names an <em>item
 * definition</em> at {@code assets/<namespace>/items/<path>.json}. That file
 * points at a model, and the model points at a texture. So one item id becomes:
 *
 * <pre>
 *   assets/mypack/items/ruby.json          the item definition
 *   assets/mypack/models/item/ruby.json    the model
 *   assets/mypack/textures/item/ruby.png   shipped by the author
 * </pre>
 *
 * <p>Only the first two are generated. The texture is the author's, and the
 * whole point of the id scheme is that its path falls out of the id rather than
 * being allocated: {@code mypack:ruby} is {@code item/ruby} unless the
 * definition says otherwise.
 *
 * <p>An item that borrows another's {@code model:} generates nothing at all,
 * because the files it would write already exist under the id it borrowed.
 */
public final class ItemAssets implements PackContributor {

    private Bundle bundle;

    /**
     * How this server addresses a model, and the numbers to do it with.
     *
     * <p>Null on the definitions era, where nothing is numbered. That is a
     * deliberate null rather than an empty allocator: asking for a number on a
     * server that does not use them would fill a file on disk with assignments
     * nothing reads, and that file is the one thing here that must not drift.
     */
    private final ModelNumbers numbers;
    private final boolean numbered;

    /**
     * Whether this server draws worn armour from the pack's equipment assets
     * ({@code Feature.ARMOUR_ART}). Below it the files are still written, so
     * the pack is the same everywhere, but the build says which items will
     * be worn with vanilla art.
     */
    private final boolean armourArt;

    /** {@code armor-art:} by item, read for this build; see {@link #readArmorArt}. */
    private final Map<ContentId, String> armorArt = new LinkedHashMap<>();
    /** {@code first-person:}, read straight off the definitions like {@code armor-art:}. */
    private final Map<ContentId, String> firstPerson = new LinkedHashMap<>();
    /** {@code held:}, the parent a flat item is held by when its author chose one; see {@link #readHeld}. */
    private final Map<ContentId, String> held = new LinkedHashMap<>();
    /** {@code gui:}, the inventory's look, as {model, texture} with exactly one set; see {@link #readGui}. */
    private final Map<ContentId, String[]> gui = new LinkedHashMap<>();
    /** {@code pull:}, {@code charged:} and {@code charged-firework:}; see {@link UseStates}. */
    private final Map<ContentId, UseStates> useStates = new LinkedHashMap<>();

    /** The armour this build wrote that the server will draw with vanilla art. */
    private final List<String> vanillaDrawn = new ArrayList<>();

    /** Definitions era: models are named, and nothing is allocated. */
    public ItemAssets() {
        this(null);
    }

    /**
     * @param numbers the allocator on a version that addresses models by
     *                number, or null on 1.21.4 and up
     */
    public ItemAssets(ModelNumbers numbers) {
        this(numbers, true);
    }

    /**
     * @param numbers   as above
     * @param armourArt whether the server draws worn armour from the pack's
     *                  equipment assets, 1.21.4 and up
     */
    public ItemAssets(ModelNumbers numbers, boolean armourArt) {
        this.numbers = numbers;
        this.numbered = numbers != null;
        this.armourArt = armourArt;
    }

    /**
     * Every custom model reachable from one vanilla material, gathered as the
     * items are written and flushed into that material's own model file at the
     * end — see {@link LegacyItemModels}. Empty on the definitions era.
     */
    private final Map<String, List<LegacyItemModels.Override>> legacyBases = new LinkedHashMap<>();

    /** {@link #legacyBases} of every bundle built so far, for the ones stacked on them. */
    private final Map<String, Map<String, List<LegacyItemModels.Override>>> legacyByBundle = new HashMap<>();
    private final Map<String, ModelRigs.Rig> rigs = new LinkedHashMap<>();
    /** Material and number pairs already in {@link #legacyBases}, so one model is never listed twice. */
    private final Set<String> legacySeen = new HashSet<>();

    /**
     * Items no definition file declares: the one each custom block is placed
     * by, which the plugin makes from the block. Without these written the
     * item in a player's hand named a model the pack did not have.
     */
    private java.util.Collection<ItemInfo> blockItems = List.of();

    /** The items custom blocks are placed by, written beside the declared ones. */
    public ItemAssets withBlockItems(java.util.Collection<ItemInfo> items) {
        this.blockItems = items == null ? List.of() : List.copyOf(items);
        return this;
    }

    /** The 3D armour sets the content folder authored, by id; see {@link #armourModel}. */
    private Map<String, Armor3dSet> armour3d = Map.of();

    /** The items whose own definition draws their 3D armour piece; see {@link #armourLooks}. */
    private final Set<ContentId> armourLooks = new java.util.LinkedHashSet<>();

    /** The authored 3D armour sets, so an item wearing one can still have looks of its own. */
    public ItemAssets withArmor3d(Map<String, Armor3dSet> sets) {
        this.armour3d = sets == null ? Map.of() : Map.copyOf(sets);
        return this;
    }

    /**
     * The items with {@code armor3d:} whose own item definition this build
     * made draw the armour piece, with a {@code gui:} or {@code first-person:}
     * look of their own on top. A stack of one keeps naming its own definition
     * rather than the piece's, which has neither look. Read after the build,
     * like {@link #rigs}.
     */
    public Set<ContentId> armourLooks() {
        return Set.copyOf(armourLooks);
    }

    /**
     * The rigs this build found, keyed by model id.
     *
     * <p>A by-product rather than a file: everything else a contributor
     * produces goes into the zip, but a rig is what the SERVER needs in order
     * to move the displays, and the client is told nothing about it. The
     * plugin reads this after the build and hands it to the rig store, which
     * is the same place a studio push puts one.
     */
    public Map<String, ModelRigs.Rig> rigs() {
        return Map.copyOf(rigs);
    }

    @Override
    public void contribute(Bundle bundle, LoadReport loaded, Contribution into) {
        this.bundle = bundle;
        legacyBases.clear();
        legacySeen.clear();
        vanillaDrawn.clear();
        readArmorArt(loaded);
        readFirstPerson(loaded);
        readHeld(loaded, into);
        readGui(loaded, into);
        readUseStates(loaded, into);
        ItemDefinitions.Result parsed = ItemDefinitions.parse(loaded);
        parsedItems = parsed.items();
        for (ItemInfo item : parsed.items().values()) {
            if (!bundle.namespaces().contains(item.id().namespace())) {
                continue;
            }
            if (item.copiedFrom().isPresent()) {
                // Copied. The files are already written under the id it
                // points at, and writing them again here would be two packs
                // fighting over one path.
                continue;
            }
            writeItem(item, into);
        }
        for (ItemInfo item : blockItems) {
            if (!bundle.namespaces().contains(item.id().namespace()) || parsed.items().containsKey(item.id())
                    || (item.model().isEmpty() && item.texture().isEmpty())) {
                continue;
            }
            writeItem(item, into);
        }
        writeLooks(loaded, parsed.items(), into);
        writeLegacyBases(into);
        if (!vanillaDrawn.isEmpty()) {
            // One line for the lot rather than one per piece: it is a fact
            // about the server, and each item is still named.
            into.warn("items", String.join(", ", vanillaDrawn),
                    Messages.get("console.items.worn-armour-draws-with-vanilla"));
        }
    }

    /**
     * {@code armor-art:}, read straight off the definitions.
     *
     * <p>A build instruction rather than a property of the item - nothing at
     * give time looks at it, only this class, which copies the PNG it names
     * to where the game reads worn armour - so it is not carried on
     * {@link ItemInfo}. It is the same reference as {@code texture:}: a path
     * under the pack's own {@code textures/}, or a resource location.
     */
    private void readArmorArt(LoadReport loaded) {
        armorArt.clear();
        if (loaded == null) {
            return;
        }
        for (ContentDefinition definition : loaded.definitions(ContentKind.ITEM)) {
            definition.body().string("armor-art")
                    .map(String::trim)
                    .filter(art -> !art.isEmpty())
                    .map(art -> art.endsWith(".png") ? art.substring(0, art.length() - 4) : art)
                    .ifPresent(art -> armorArt.put(definition.id(), art));
        }
    }

    /**
     * {@code first-person:}: the model an item is drawn with while its holder
     * looks at it, in place of its own.
     *
     * <p>What it is for is a gun that is aimed: down the sights the parts behind
     * the optic (a hopper, a stock) are between the eye and everything else, so
     * the first-person model leaves them out, and everybody else still sees the
     * whole thing. Like {@code armor-art:} it is a build instruction and not a
     * property of the item, so it is read here rather than carried on
     * {@link ItemInfo}.
     */
    private void readFirstPerson(LoadReport loaded) {
        firstPerson.clear();
        if (loaded == null) {
            return;
        }
        for (ContentDefinition definition : loaded.definitions(ContentKind.ITEM)) {
            String model = ItemDefinitions.model(definition.body(), "first-person");
            if (model != null && !model.isBlank()) {
                firstPerson.put(definition.id(), model.trim());
            }
        }
    }

    /**
     * {@code held:}: how a flat item is held, when the material's own pose is
     * wrong for the picture. {@code item} is held flat like paper, {@code tool}
     * at an angle like a sword, {@code rod} at the angle turned the other way
     * like a fishing rod, which is what a flag or a staff drawn with its handle
     * at the bottom right wants. Absent, the material decides
     * ({@link #flatParent}).
     */
    private void readHeld(LoadReport loaded, Contribution into) {
        held.clear();
        if (loaded == null) {
            return;
        }
        for (ContentDefinition definition : loaded.definitions(ContentKind.ITEM)) {
            Optional<String> raw = definition.body().string("held");
            if (raw.isEmpty()) {
                continue;
            }
            String parent = heldParent(raw.get());
            if (parent != null) {
                held.put(definition.id(), parent);
            } else if (into != null) {
                into.warn(definition.id().namespace() + "/items", definition.id().path(),
                        Messages.get("console.items.held-is-item-tool-or",
                                "value", raw.get().trim()));
            }
        }
    }

    /** The parent model a {@code held:} value names, or null when it names none. */
    static String heldParent(String value) {
        return switch (value.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "item", "flat" -> "minecraft:item/generated";
            case "tool", "handheld" -> "minecraft:item/handheld";
            case "rod", "handheld_rod" -> "minecraft:item/handheld_rod";
            default -> null;
        };
    }

    /** The parent this flat item is held by: its own {@code held:}, else its material's. */
    private String parentOf(ItemInfo item) {
        String chosen = held.get(item.id());
        return chosen != null ? chosen : flatParent(item.material());
    }

    /**
     * {@code gui:}: how an item looks in an inventory, in place of its own model.
     *
     * <p>What it is for is a big model: a vehicle, a placed piece of furniture or
     * a prop is built to be seen in the world, and shrunk into a slot it reads as
     * a smudge. An icon drawn for the slot reads at sixteen pixels. Written the
     * three ways {@code model:} is, or as {@code {texture: ...}} for a flat icon,
     * where a bare file name means {@code textures/item/}.
     */
    private void readGui(LoadReport loaded, Contribution into) {
        gui.clear();
        if (loaded == null) {
            return;
        }
        for (ContentDefinition definition : loaded.definitions(ContentKind.ITEM)) {
            Object raw = definition.body().raw("gui");
            if (raw == null) {
                continue;
            }
            if (raw instanceof Map<?, ?> map && map.size() == 1 && map.get("texture") instanceof String texture
                    && !texture.isBlank()) {
                String name = texture.trim();
                if (name.endsWith(".png")) {
                    name = name.substring(0, name.length() - 4);
                }
                gui.put(definition.id(), new String[]{null, name.contains("/") || name.contains(":") ? name : "item/" + name});
                continue;
            }
            String model = ItemDefinitions.model(definition.body(), "gui");
            if (model != null && !model.isBlank()) {
                gui.put(definition.id(), new String[]{model.trim(), null});
            } else if (into != null) {
                into.warn(definition.id().namespace() + "/items", definition.id().path(),
                        Messages.get("console.items.gui-is-a-model-or"));
            }
        }
    }

    /**
     * The looks an item takes while it is used, read off the definitions the
     * same way. What cannot be used is reported against the item here, once,
     * rather than again on every era it is written for.
     */
    private void readUseStates(LoadReport loaded, Contribution into) {
        useStates.clear();
        if (loaded == null) {
            return;
        }
        for (ContentDefinition definition : loaded.definitions(ContentKind.ITEM)) {
            List<String> problems = new ArrayList<>();
            UseStates states = UseStates.read(definition.body(), problems);
            for (String problem : problems) {
                into.warn(definition.id().namespace() + "/items", definition.id().path(), problem);
            }
            if (states != null) {
                useStates.put(definition.id(), states);
            }
        }
    }

    /** One custom model on a base material, numbered eras only. A repeat is ignored. */
    private void addLegacy(String material, int number, String modelRef) {
        addLegacy(material, number, modelRef, "", 0);
    }

    /** {@link #addLegacy(String, int, String)} with more predicate after the number. */
    private void addLegacy(String material, int number, String modelRef, String extra, int order) {
        if (legacySeen.add(material + "#" + number + "#" + extra)) {
            legacyBases.computeIfAbsent(material, key -> new ArrayList<>())
                    .add(new LegacyItemModels.Override(number, modelRef, extra, order));
        }
    }

    /** A look a placed piece is told to wear by id, and where it was told. */
    private static final class Look {
        final ContentId id;
        final String where;
        final ContentId piece;
        /** The materials of the pieces that wear it, which is what their displays carry. */
        final SortedSet<String> materials = new TreeSet<>();

        Look(ContentId id, String where, ContentId piece) {
            this.id = id;
            this.where = where;
            this.piece = piece;
        }
    }

    /**
     * What a placed piece's other looks need in the pack: each state's
     * {@code model:}, a jukebox's {@code playing-model:} and each
     * {@code connects:} shape.
     *
     * <p>Each may name an item, or a model with no item of its own. An item
     * already has what the client needs to draw it; a bare model used to have
     * nothing, so the display was pointed at an item definition (or, below
     * 1.21.4, a number) the pack never wrote, and the client drew the missing
     * model. A bare model is now written exactly as an item of that id would
     * be, built on the material of the piece that wears it. The runtime already
     * addresses a look by its own id when no item has it, so it finds what is
     * written here on every era.
     *
     * <p>Below 1.21.4 even a look that IS an item has a second half: its number
     * is listed on that item's own material, and the display carries the
     * piece's. Where the two differ the number is listed on the piece's too.
     */
    private void writeLooks(LoadReport loaded, Map<ContentId, ItemInfo> items, Contribution into) {
        if (loaded == null) {
            return;
        }
        Map<ContentId, ModelInfo> pieces = ModelDefinitions.parse(loaded, items).model();
        Map<String, ModelInfo> sortedPieces = new TreeMap<>();
        pieces.forEach((id, piece) -> sortedPieces.put(id.toString(), piece));
        // Sorted throughout, so numbers are handed out in the same order on
        // every build and two builds of the same content are byte-identical.
        Map<String, Look> looks = new TreeMap<>();
        for (ModelInfo piece : sortedPieces.values()) {
            ItemInfo item = items.get(piece.item());
            if (item == null || !bundle.namespaces().contains(item.id().namespace())) {
                continue;
            }
            Map<String, ContentId> named = new LinkedHashMap<>();
            List<ModelInfo.State> states = piece.states();
            for (int i = 0; i < states.size(); i++) {
                String where = "states " + (i + 1) + " model";
                states.get(i).model().ifPresent(model -> named.putIfAbsent(model.toString() + "|" + where, model));
            }
            piece.jukebox().flatMap(ModelInfo.Jukebox::playingModel)
                    .ifPresent(model -> named.putIfAbsent(model + "|jukebox playing-model", model));
            piece.furnace().flatMap(ModelInfo.Furnace::litModel)
                    .ifPresent(model -> named.putIfAbsent(model + "|furnace lit-model", model));
            piece.connects().forEach((shape, model) -> named.putIfAbsent(model + "|connects " + shape, model));
            for (Map.Entry<String, ContentId> entry : named.entrySet()) {
                String where = entry.getKey().substring(entry.getKey().indexOf('|') + 1);
                looks.computeIfAbsent(entry.getValue().toString(),
                                key -> new Look(entry.getValue(), where, item.id()))
                        .materials.add(item.material());
            }
        }
        for (Look look : looks.values()) {
            ItemInfo asItem = items.get(look.id);
            if (asItem == null) {
                asItem = blockItems.stream().filter(one -> one.id().equals(look.id)).findFirst().orElse(null);
            }
            if (asItem != null) {
                if (numbered) {
                    ContentId model = asItem.modelId();
                    String owner = items.getOrDefault(model, asItem).material();
                    for (String material : look.materials) {
                        if (!material.equals(owner)) {
                            addLegacy(material, numbers.of(model), model.namespace() + ":item/" + model.path());
                        }
                    }
                }
                continue;
            }
            String namespace = look.id.namespace();
            if (!bundle.namespaces().contains(namespace)) {
                // Another pack's model, or the game's: nothing of ours to write.
                continue;
            }
            String path = look.id.path();
            if (source(into, namespace, path, ".bbmodel").isEmpty()
                    && source(into, namespace, path, ".json").isEmpty()) {
                into.warn(namespace + "/items", look.piece.path(),
                        Messages.get("console.items.place-is-not-an-item",
                                "where", look.where, "id", look.id, "path", path));
                continue;
            }
            writeItem(ItemInfo.of(look.id, look.materials.first(), null, null, "item/" + path, path,
                    null, null, null, 64, false, false), into);
            if (numbered) {
                for (String material : look.materials) {
                    addLegacy(material, numbers.of(look.id), namespace + ":item/" + path);
                }
            }
        }
    }

    /**
     * The base item model files, one per vanilla material this bundle put a
     * custom model on. Only on the numbered eras; the definitions era has
     * nothing to write here at all.
     *
     * <p>At the end rather than as each item is written, because one file
     * carries every custom model built on that material and the last writer
     * would otherwise win.
     */
    private void writeLegacyBases(Contribution into) {
        for (Map.Entry<String, List<LegacyItemModels.Override>> entry : legacyBases.entrySet()) {
            String material = entry.getKey();
            // The game takes this file from the topmost pack that has one, so
            // the custom models a bundle under this one hangs off the same
            // material go in it as well. Bundles build bottom first, so theirs
            // are known by now.
            List<LegacyItemModels.Override> overrides = new ArrayList<>(entry.getValue());
            Set<String> seen = new HashSet<>();
            overrides.forEach(override -> seen.add(override.number + "#" + override.extra));
            for (Bundle below : into.below()) {
                for (LegacyItemModels.Override theirs
                        : legacyByBundle.getOrDefault(below.name(), Map.of()).getOrDefault(material, List.of())) {
                    if (seen.add(theirs.number + "#" + theirs.extra)) {
                        overrides.add(theirs);
                    }
                }
            }
            into.add(LegacyItemModels.path(material), LegacyItemModels.json(material, isBlock(material), overrides));
        }
        legacyByBundle.put(bundle.name(), new HashMap<>(legacyBases));
    }

    /**
     * Whether a material's item form is a block model.
     *
     * <p>Asked of the running server rather than guessed from the name,
     * because that is the one place the answer is authoritative. Off a server
     * — a unit test — nothing is a block, which is the shape the overwhelming
     * majority of carriers have anyway.
     */
    private static boolean isBlock(String material) {
        try {
            return org.bukkit.Material.valueOf(material).isBlock();
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    /** This build's items, for an item made of parts to find its options' models. */
    private Map<ContentId, ItemInfo> parsedItems = Map.of();

    /**
     * An item made of parts, as one definition: each slot a choice on the
     * stack's {@code custom_model_data} string at the slot's position, drawn
     * together. A stack that names no part in a slot (one fresh from /rp give)
     * draws that slot's first option, so it always looks like a whole thing.
     *
     * @return the definition, or null when no slot has an option to draw
     */
    private String partsLook(ItemInfo item, Contribution into) {
        List<String> layers = new ArrayList<>();
        int index = 0;
        for (Map.Entry<String, List<ContentId>> slot : item.parts().entrySet()) {
            List<String> cases = new ArrayList<>();
            String first = null;
            for (ContentId option : slot.getValue()) {
                ItemInfo part = parsedItems.get(option);
                if (part == null) {
                    part = blockItems.stream().filter(one -> one.id().equals(option)).findFirst().orElse(null);
                }
                if (part == null) {
                    into.warn(item.id().namespace() + "/items", item.id().path(),
                            Messages.get("console.items.parts-is-not-an-item",
                            "key", slot.getKey(), "option", option));
                    continue;
                }
                ContentId model = part.modelId();
                String look = "{\"type\":\"minecraft:model\",\"model\":\""
                        + model.namespace() + ":item/" + model.path() + "\"}";
                if (first == null) {
                    first = look;
                }
                cases.add("{\"when\":\"" + option + "\",\"model\":" + look + "}");
            }
            if (first != null) {
                layers.add("{\"type\":\"minecraft:select\",\"property\":\"minecraft:custom_model_data\","
                        + "\"index\":" + index + ",\"cases\":[" + String.join(",", cases) + "],"
                        + "\"fallback\":" + first + "}");
            }
            index++;
        }
        return layers.isEmpty() ? null
                : "{\"type\":\"minecraft:composite\",\"models\":[" + String.join(",", layers) + "]}";
    }

    private void writeItem(ItemInfo item, Contribution into) {
        ContentId id = item.id();
        String namespace = id.namespace();
        String modelRef = namespace + ":item/" + id.path();
        String modelPath = "assets/" + namespace + "/models/item/" + id.path() + ".json";
        Used used = writeUseStates(item, modelRef, into);

        // How the model is reached is the server's version. On 1.21.4 and up
        // the id names an item definition; below it the id has a number and
        // the reference goes into a predicate on the base material's own
        // model, gathered here and written once at the end.
        if (numbered) {
            String material = item.material();
            addLegacy(material, numbers.of(id), modelRef);
            if (LegacyItemModels.isAwkward(material)) {
                into.warn(namespace + "/items", id.path(),
                        Messages.get("console.items.on-this-minecraft-a-custom",
                                "material", material.toLowerCase(java.util.Locale.ROOT)));
            }
            if (firstPerson.containsKey(id)) {
                into.warn(namespace + "/items", id.path(),
                        Messages.get("console.items.first-person-needs-minecraft-1"));
            }
            if (!item.parts().isEmpty()) {
                into.warn(namespace + "/items", id.path(),
                        Messages.get("console.items.parts-needs-minecraft-1-21"));
            }
            if (gui.containsKey(id)) {
                into.warn(namespace + "/items", id.path(),
                        Messages.get("console.items.gui-needs-minecraft-1-21"));
            }
            if (used != null) {
                List<String[]> predicates = UseStates.legacyPredicates(used.pull, used.at, used.charged,
                        used.firework);
                for (int i = 0; i < predicates.size(); i++) {
                    addLegacy(material, numbers.of(id), predicates.get(i)[1], predicates.get(i)[0], i + 1);
                }
            }
        } else {
            String head = headKind(item, into);
            String look = head != null ? headLook(head, modelRef, false)
                    : "{\"type\":\"minecraft:model\",\"model\":\"" + modelRef + "\"}";
            String assembled = item.parts().isEmpty() ? null : partsLook(item, into);
            if (assembled != null) {
                look = assembled;
            }
            // The game picks by where the item is being drawn: the holder's own
            // view gets the first-person model, an inventory the gui one, and
            // everything else (a third-person view, the ground) the item's own.
            List<String> cases = new ArrayList<>();
            String firstPersonModel = firstPerson.get(id);
            if (firstPersonModel != null
                    && writeVariant(item, namespace, "first-person", firstPersonModel, null,
                            modelRef + "_first_person", into)) {
                cases.add("{\"when\":[\"firstperson_righthand\",\"firstperson_lefthand\"],"
                        + "\"model\":{\"type\":\"minecraft:model\",\"model\":\"" + modelRef + "_first_person\"}}");
            }
            String[] guiLook = gui.get(id);
            if (guiLook != null
                    && writeVariant(item, namespace, "gui", guiLook[0], guiLook[1], modelRef + "_gui", into)) {
                cases.add("{\"when\":\"gui\","
                        + "\"model\":{\"type\":\"minecraft:model\",\"model\":\"" + modelRef + "_gui\"}}");
            }
            String armour = cases.isEmpty() ? null : armourModel(item);
            if (armour != null) {
                // Everywhere but where its own looks are asked for, an item
                // wearing a 3D piece is that piece: a helmet's model is what
                // the game draws on the head.
                look = "{\"type\":\"minecraft:model\",\"model\":\"" + armour + "\"}";
                armourLooks.add(id);
            }
            if (!cases.isEmpty()) {
                look = "{\"type\":\"minecraft:select\",\"property\":\"minecraft:display_context\","
                        + "\"cases\":[" + String.join(",", cases) + "],\"fallback\":" + look + "}";
            }
            if (used != null) {
                // Outside the first-person choice: a bow being drawn is drawn
                // back in every view, the holder's own included.
                look = UseStates.definition(look, item.material(), used.pull, used.at, used.charged, used.firework);
            }
            String definitionPath = "assets/" + namespace + "/items/" + id.path() + ".json";
            into.add(definitionPath, json("{\"model\":" + look + "}"));
            String older = head == null ? look
                    : look.replace(headLook(head, modelRef, false), headLook(head, modelRef, true));
            if (!older.equals(look)) {
                // 1.21.4 and 1.21.5 spell a player's head the older way, and a
                // type they do not know costs the item its whole definition.
                into.overlay(OLD_HEADS_OVERLAY, OLD_HEADS_MIN_FORMAT, OLD_HEADS_MAX_FORMAT);
                into.add(OLD_HEADS_OVERLAY + "/" + definitionPath, json("{\"model\":" + older + "}"));
            }
        }

        if (!numbered && !item.parts().isEmpty()) {
            // Drawn entirely from its parts' models; nothing of its own to write.
        } else if (item.model().isPresent()) {
            writeModel(item, namespace, modelPath, into);
        } else {
            writeSprite(item, namespace, modelPath, into);
        }

        // An item wearing a 3D set's piece is dressed in the set's asset (or
        // none) when it is made, so an asset of its own would go unused.
        if (item.armor3d().isEmpty()) {
            item.armor().ifPresent(slot -> writeEquipment(item, namespace, slot, into));
        }
    }

    /**
     * The model of the 3D armour piece an item wears, when the set is one this
     * content folder authored and has that piece; null otherwise, and the
     * item's definition is left as it was (the stack is pointed at the piece's
     * own definition when it is made, so this one goes unused).
     */
    private String armourModel(ItemInfo item) {
        if (item.armor3d().isEmpty() || item.armor().isEmpty()) {
            return null;
        }
        String typed = item.armor3d().get();
        Armor3dSet set = armour3d.get(typed.contains(":") ? typed : item.id().namespace() + ":" + typed);
        if (set == null) {
            return null;
        }
        return Armor3dSet.Piece.forArmor(item.armor().get())
                .flatMap(set::piece)
                .map(worn -> set.modelFile(worn.item()))
                .orElse(null);
    }

    /** The overlay holding 1.21.4 and 1.21.5's spelling of a head item, by pack format. */
    public static final String OLD_HEADS_OVERLAY = "rpe_heads_1_21_4";
    static final int OLD_HEADS_MIN_FORMAT = 46;
    static final int OLD_HEADS_MAX_FORMAT = 55;

    /** Each head material and the kind of head the game's special model draws for it. */
    private static final Map<String, String> HEAD_KINDS = Map.of(
            "player_head", "player",
            "zombie_head", "zombie",
            "skeleton_skull", "skeleton",
            "wither_skeleton_skull", "wither_skeleton",
            "creeper_head", "creeper",
            "piglin_head", "piglin",
            "dragon_head", "dragon");

    /** Items written as a real head drawn through their own model's transforms; see {@link #headKind}. */
    private final Set<ContentId> heads = new HashSet<>();

    /**
     * The kind of head an item is drawn as, or null when it is drawn by its
     * own model as usual.
     *
     * <p>A head item whose model's parent is {@code builtin/entity} is the
     * pre-1.21.4 way of saying "draw the head itself, held with these
     * transforms": ItemsAdder packs do it to turn a player head in a GUI and
     * keep the skin. 1.21.4 removed {@code builtin/entity}, so pointing the
     * definition at that model drew the missing texture. The game's own head
     * item is a {@code minecraft:special} model with a base model for its
     * transforms, so that is what this is written as, with the author's model
     * as the base.
     */
    private String headKind(ItemInfo item, Contribution into) {
        heads.remove(item.id());
        if (item.model().isEmpty() || item.material() == null) {
            return null;
        }
        String material = item.material().toLowerCase(java.util.Locale.ROOT);
        if (material.startsWith("minecraft:")) {
            material = material.substring("minecraft:".length());
        }
        String kind = HEAD_KINDS.get(material);
        if (kind == null) {
            return null;
        }
        String namespace = item.id().namespace();
        String name = item.model().get();
        if (source(into, namespace, name, ".bbmodel").isPresent()) {
            return null;
        }
        Optional<ModelSources.Found> found = source(into, namespace, name, ".json");
        if (found.isEmpty() || !isBuiltinEntity(found.get().bytes())) {
            return null;
        }
        heads.add(item.id());
        return kind;
    }

    /** Whether a model file is a parent of {@code builtin/entity} and nothing drawn of its own. */
    static boolean isBuiltinEntity(byte[] bytes) {
        try {
            JsonElement parsed = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) {
                return false;
            }
            JsonObject root = parsed.getAsJsonObject();
            JsonElement parent = root.get("parent");
            if (parent == null || !parent.isJsonPrimitive()) {
                return false;
            }
            String value = parent.getAsString();
            return (value.equals("builtin/entity") || value.equals("minecraft:builtin/entity"))
                    && !(root.get("elements") instanceof com.google.gson.JsonArray elements && !elements.isEmpty());
        } catch (RuntimeException notJson) {
            return false;
        }
    }

    /**
     * A head's special model.
     *
     * @param older 1.21.4 and 1.21.5's spelling, where a player's head is a
     *              {@code minecraft:head} of kind {@code player}; 1.21.6 gave
     *              it a type of its own. The transformation is the one 26.1
     *              and later place a head by, and is ignored before them.
     */
    static String headLook(String kind, String base, boolean older) {
        String model = kind.equals("player") && !older
                ? "{\"type\":\"minecraft:player_head\"}"
                : "{\"type\":\"minecraft:head\",\"kind\":\"" + kind + "\"}";
        return "{\"type\":\"minecraft:special\",\"base\":\"" + base + "\",\"model\":" + model + ","
                + "\"transformation\":{\"left_rotation\":[1,0,0,0],\"right_rotation\":[0,0,0,1],"
                + "\"scale\":[1,1,1],\"translation\":[0.5,0,0.5]}}";
    }

    /**
     * The author's {@code builtin/entity} model as a head's base: the same
     * display transforms over the game's own skull template, which has the
     * transforms they did not set and the particle texture a model needs.
     */
    static byte[] headBase(byte[] model) {
        JsonObject root = JsonParser.parseString(new String(model, StandardCharsets.UTF_8)).getAsJsonObject();
        root.addProperty("parent", "minecraft:item/template_skull");
        return root.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * The equipment asset that draws armour on a body.
     *
     * <p>Vanilla's own path since 1.21.4: an item declares an
     * {@code equippable} component naming an asset, and the asset names the
     * layer the game draws it from.
     *
     * <p><strong>Legs are a different layer, not a second one.</strong> The
     * game draws leggings from {@code humanoid_leggings}, at its own narrower
     * proportions, and everything else from {@code humanoid} — so a slot gets
     * exactly one layer and exactly one texture is asked for. Declaring both
     * would name a file the pack has no reason to ship.
     *
     * <p>This replaces the old tricks entirely. Dyed leather spends a colour
     * that then cannot be used for anything else and looks wrong on every
     * other item; armour trims are limited to the trim palette. Neither is
     * needed now, and neither is worth supporting alongside this.
     */
    private void writeEquipment(ItemInfo item, String namespace, String slot, Contribution into) {
        String name = item.id().path();
        String layer = slot.equals("legs") ? "humanoid_leggings" : "humanoid";
        // The texture is the item's own id unless the definition names
        // another, which is how a CraftEngine equipment's art is reached.
        String texture = item.armorTexture().orElse(namespace + ":" + name);
        String textureNamespace = texture.substring(0, texture.indexOf(':'));
        into.add("assets/" + namespace + "/equipment/" + name + ".json",
                json("{\"layers\":{\"" + layer + "\":[{\"texture\":\"" + texture + "\"}]}}"));
        if (!armourArt) {
            vanillaDrawn.add(item.id().toString());
        }
        String target = equipmentTexture(texture, layer);
        String art = armorArt.get(item.id());
        if (art != null && !copyArmorArt(item, namespace, art, textureNamespace, target, into)) {
            return;
        }
        if (bundle == null || bundle.namespaces().contains(textureNamespace)) {
            requireTexture(item, namespace, target, into);
        }
    }

    /**
     * Serves {@code armor-art}'s PNG at the equipment path the game reads.
     *
     * <p>A copy rather than a move: the plugins this exists for keep their
     * layer art wherever they like ({@code textures/armor/ruby/layer_1.png},
     * {@code ruby_armor_layer_1.png} beside the item icons), and something
     * else may still name the original. A file somebody shipped at the
     * equipment path themselves wins, because it was put there on purpose.
     *
     * @return false when the art was missing and has been reported, so the
     *         caller does not report the same missing picture twice
     */
    private boolean copyArmorArt(ItemInfo item, String namespace, String art, String textureNamespace,
                                 String target, Contribution into) {
        if (!textureNamespace.equals(namespace)) {
            // Copying into another namespace would repaint that namespace's
            // armour - vanilla's, for minecraft:gold - for everybody.
            into.warn(namespace + "/items", item.id().path(),
                    Messages.get("console.items.armor-art-was-ignored-because",
                            "texture-namespace", textureNamespace));
            return true;
        }
        if (into.has(target)) {
            return true;
        }
        String from = Geometry.zipPathOf(ModelSources.textureLocation(namespace, art));
        Optional<byte[]> bytes = into.read(from);
        if (bytes.isEmpty()) {
            into.warn(namespace + "/items", item.id().path(),
                    Messages.get("console.items.armor-art-no-texture-at", "from", from));
            return false;
        }
        into.add(target, bytes.get());
        return true;
    }

    /** Where the game reads a {@code namespace:name} equipment texture for one layer. */
    private static String equipmentTexture(String texture, String layer) {
        int colon = texture.indexOf(':');
        return "assets/" + texture.substring(0, colon) + "/textures/entity/equipment/" + layer + "/"
                + texture.substring(colon + 1) + ".png";
    }

    /**
     * The parent a flat item's model takes: the one its material's own vanilla
     * model has, so a sword, axe or pickaxe is held at an angle like the real
     * one and anything else is held flat. Every flat item used to be
     * {@code item/generated}, which put a custom sword in the hand like a
     * piece of paper.
     */
    static String flatParent(String material) {
        String name = material == null ? "" : material.toLowerCase(java.util.Locale.ROOT);
        if (name.startsWith("minecraft:")) {
            name = name.substring("minecraft:".length());
        }
        if (name.equals("mace")) {
            return "minecraft:item/handheld_mace";
        }
        if (name.equals("carrot_on_a_stick") || name.equals("warped_fungus_on_a_stick")) {
            return "minecraft:item/handheld_rod";
        }
        if (name.endsWith("_sword") || name.endsWith("_axe") || name.endsWith("_pickaxe")
                || name.endsWith("_shovel") || name.endsWith("_hoe")
                || java.util.Set.of("stick", "blaze_rod", "breeze_rod", "bone", "bamboo", "debug_stick")
                        .contains(name)) {
            return "minecraft:item/handheld";
        }
        return "minecraft:item/generated";
    }

    /** The vanilla case: a PNG extruded by {@link #flatParent its material's} parent. */
    private void writeSprite(ItemInfo item, String namespace, String modelPath, Contribution into) {
        writeSprite(item, namespace, modelPath, true, into);
    }

    private void writeSprite(ItemInfo item, String namespace, String modelPath, boolean checkTexture,
                             Contribution into) {
        // A namespaced texture is a resource location, written as it is: a
        // CraftEngine pack names minecraft:item/custom/ruby and ships the PNG
        // in its own resource pack folder.
        String texture = ModelSources.textureLocation(namespace, item.texture());
        String parent = parentOf(item);
        // A tool held at an angle points its picture's top-right corner
        // forward; one drawn the mirror way round is turned for the hand. Not
        // when the author said how it is held: then it is drawn as it is.
        String drawn = parent.startsWith("minecraft:item/handheld") && !held.containsKey(item.id())
                ? HeldSprites.forHand(texture, into) : texture;
        into.add(modelPath, json("{\"parent\":\"" + parent + "\","
                + "\"textures\":{\"layer0\":\"" + drawn + "\"}}"));
        String textureNamespace = texture.substring(0, texture.indexOf(':'));
        // Only a texture a pack in this bundle is meant to ship can be missing;
        // one in another namespace may be the game's own.
        if (checkTexture && (!ModelSources.isLocation(item.texture()) || bundle == null
                || bundle.namespaces().contains(textureNamespace))) {
            requireTexture(item, namespace, Geometry.zipPathOf(texture), into);
        }
    }

    /** The 3D case: a model file the author exported from Blockbench. */
    private void writeModel(ItemInfo item, String namespace, String modelPath, Contribution into) {
        String name = item.model().orElseThrow();
        // The Blockbench project first. A .bbmodel is what Blockbench SAVES
        // and a Java model is what it has to be told to EXPORT, so somebody who
        // forgets the export step gets a build error rather than a model, every
        // time, for ever. Reading the save file removes the step.
        if (writeProject(item, namespace, name, modelPath, into)) {
            return;
        }
        Optional<ModelSources.Found> source = source(into, namespace, name, ".json");
        if (source.isEmpty()) {
            into.error(namespace + "/items", item.id().path(),
                    ModelSources.isLocation(name)
                            ? Messages.get("console.items.no-model-at",
                                    "where", ModelSources.describe(namespace, name, ".json"))
                            : Messages.get("console.items.no-model-at-assets-models", "name", name));
            // Falls back to the sprite, so the item still exists and still
            // stacks. An item that vanishes because its art is missing is a
            // much worse failure than one that renders wrong. The error above
            // is the whole story, so the sprite does not add a second one
            // about a default path nobody wrote.
            writeSprite(item, namespace, modelPath, false, into);
            return;
        }
        String sourcePath = source.get().path();
        Optional<Geometry.Model> model = Geometry.read(source.get().bytes(), source.get().textureNamespace());
        if (model.isEmpty()) {
            into.error(namespace + "/items", item.id().path(),
                    Messages.get("console.items.not-a-model-file-blockbench",
                            "source-path", sourcePath));
            writeSprite(item, namespace, modelPath, false, into);
            return;
        }
        // The source was copied in with the rest of assets/. It has been read
        // and rewritten now, so the original goes rather than shipping beside
        // the thing built from it. Only what was consumed: a model nobody
        // referenced stays, because it is probably a shared parent. A file
        // out of a whole resource pack folder always stays, because anything
        // else in that pack may name it.
        if (source.get().consumable()) {
            into.drop("assets/" + namespace + "/models/" + localName(name) + ".json");
        }
        if (heads.contains(item.id())) {
            into.add(modelPath, headBase(model.get().json()));
            return;
        }
        // A model file can carry animations too, and for a long time only the
        // .bbmodel branch above looked. Studio EXPORTS a Java model with an
        // `animations` array beside the elements — which is the shape
        // ModelRigs reads — so a pack built from a studio export placed and
        // drove as one still lump: a skateboard whose wheels were animated,
        // in a file that said so, standing still. A model with no animations
        // costs one parse and nothing else, because compute() answers empty.
        into.add(modelPath, writeRigIfAnimated(item, namespace, model.get().json(), into));
        for (String texture : model.get().textures()) {
            String textureNamespace = texture.substring(0, texture.indexOf(':'));
            // Only textures a pack in this bundle is supposed to ship. A model
            // that names minecraft:block/black_wool is asking for a vanilla
            // texture the game already has, and warning about those trains
            // everybody to ignore the warning that matters.
            if (bundle != null && !bundle.namespaces().contains(textureNamespace)) {
                continue;
            }
            requireTexture(item, namespace, Geometry.zipPathOf(texture), into);
        }
    }

    /** The use states an item's definition can name, written; see {@link #writeUseStates}. */
    private static final class Used {
        final List<String> pull;
        final double[] at;
        final String charged;
        final String firework;

        Used(List<String> pull, double[] at, String charged, String firework) {
            this.pull = pull;
            this.at = at;
            this.charged = charged;
            this.firework = firework;
        }
    }

    /**
     * Writes the model of every use state an item has, and says which of them
     * made it. The same on every era: only how they are reached differs.
     *
     * <p>A state whose model is missing is left out with an error rather than
     * taking the item with it, so a bow with one broken frame still draws with
     * the other two.
     *
     * @return null when the item has none, or none that can mean anything here
     */
    private Used writeUseStates(ItemInfo item, String modelRef, Contribution into) {
        UseStates states = useStates.get(item.id());
        if (states == null) {
            return null;
        }
        String namespace = item.id().namespace();
        String material = item.material();
        List<UseStates.Look> pull = states.pull;
        if (!pull.isEmpty() && numbered && !UseStates.legacyPullable(material)) {
            into.warn(namespace + "/items", item.id().path(),
                    Messages.get("console.items.pull-below-minecraft-1-21"));
            pull = List.of();
        }
        UseStates.Look charged = states.charged;
        UseStates.Look firework = states.firework;
        if ((charged != null || firework != null) && !UseStates.chargeable(material)) {
            into.warn(namespace + "/items", item.id().path(),
                    Messages.get("console.items.charged-and-charged-firework-are",
                            "material", material.toLowerCase(java.util.Locale.ROOT)));
            charged = null;
            firework = null;
        }
        // In threshold order, which is the order both eras need them in.
        double[] at = UseStates.thresholds(material, pull);
        Integer[] order = new Integer[pull.size()];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        java.util.Arrays.sort(order, java.util.Comparator.comparingDouble(i -> at[i]));
        List<String> refs = new ArrayList<>();
        List<Double> kept = new ArrayList<>();
        for (int i = 0; i < order.length; i++) {
            UseStates.Look look = pull.get(order[i]);
            String ref = modelRef + "_pull_" + i;
            if (writeVariant(item, namespace, "pull", look.model, look.texture, ref, into)) {
                refs.add(ref);
                kept.add(at[order[i]]);
            }
        }
        String chargedRef = charged != null
                && writeVariant(item, namespace, "charged", charged.model, charged.texture, modelRef + "_charged", into)
                ? modelRef + "_charged" : null;
        String fireworkRef = firework != null
                && writeVariant(item, namespace, "charged-firework", firework.model, firework.texture,
                        modelRef + "_charged_firework", into)
                ? modelRef + "_charged_firework" : null;
        if (refs.isEmpty() && chargedRef == null && fireworkRef == null) {
            return null;
        }
        return new Used(refs, kept.stream().mapToDouble(Double::doubleValue).toArray(), chargedRef, fireworkRef);
    }

    /**
     * Writes one more look of an item as {@code ref}: a {@code first-person:}
     * model or a use state. A model is a Blockbench project, a JSON model file
     * or one written inline, exactly as {@code model:} is; a texture is a flat
     * sprite, exactly as an item with no model is.
     *
     * @param label the key it was declared under, which every error starts with
     * @return whether it was written; when it was not, the error says why and
     *         the item is drawn with its own look instead
     */
    private boolean writeVariant(ItemInfo item, String namespace, String label, String name, String texture,
                                 String ref, Contribution into) {
        String path = "assets/" + ref.substring(0, ref.indexOf(':')) + "/models/" + ref.substring(ref.indexOf(':') + 1) + ".json";
        if (texture != null) {
            String location = ModelSources.textureLocation(namespace, texture);
            into.add(path, json("{\"parent\":\"" + parentOf(item) + "\","
                    + "\"textures\":{\"layer0\":\"" + location + "\"}}"));
            String textureNamespace = location.substring(0, location.indexOf(':'));
            if (!ModelSources.isLocation(texture) || bundle == null || bundle.namespaces().contains(textureNamespace)) {
                requireTexture(item, namespace, Geometry.zipPathOf(location), into);
            }
            return true;
        }
        Optional<JsonObject> project = convertProject(item, namespace, name, into);
        if (project.isPresent()) {
            into.add(path, project.get().toString().getBytes(StandardCharsets.UTF_8));
            return true;
        }
        Optional<ModelSources.Found> source = source(into, namespace, name, ".json");
        Optional<Geometry.Model> model = source.flatMap(found -> Geometry.read(found.bytes(), found.textureNamespace()));
        if (model.isEmpty()) {
            into.error(namespace + "/items", item.id().path(),
                    source.isEmpty()
                            ? ModelSources.isInline(name)
                            ? Messages.get("console.items.no-model-at-inline-model", "label", label)
                            : Messages.get("console.items.no-model-at-2",
                                    "label", label, "where", ModelSources.describe(namespace, name, ".json"))
                            : Messages.get("console.items.not-a-model-file",
                                    "label", label, "path", source.get().path()));
            return false;
        }
        // The source stays: unlike the item's own model, one of these is often
        // the parent of another (every frame of a bow built on the first).
        into.add(path, model.get().json());
        for (String used : model.get().textures()) {
            String textureNamespace = used.substring(0, used.indexOf(':'));
            if (bundle != null && !bundle.namespaces().contains(textureNamespace)) {
                continue;
            }
            requireTexture(item, namespace, Geometry.zipPathOf(used), into);
        }
        return true;
    }

    /**
     * A model file for {@code name}, from wherever {@link ModelSources} says
     * one may be.
     *
     * <p>Ours is the documented layout and is tried first. ItemsAdder keeps
     * {@code models/} beside its configs, ModelEngine {@code blueprints/}, and
     * CraftEngine a whole resource pack folder; a pack copied straight out of
     * any of them should not need its folders moved around before its models
     * are read.
     */
    private static Optional<ModelSources.Found> source(Contribution into, String namespace, String name,
                                                        String extension) {
        return ModelSources.find(namespace, name, extension, path -> into.source(namespace, path));
    }

    /** The path part of a model name, which is the whole of a plain one. */
    static String localName(String name) {
        return ModelSources.isLocation(name) ? name.substring(name.indexOf(':') + 1) : name;
    }

    /**
     * A Blockbench project, converted where it stands.
     *
     * @return whether one was there
     */
    private boolean writeProject(ItemInfo item, String namespace, String name,
                                 String modelPath, Contribution into) {
        Optional<JsonObject> model = convertProject(item, namespace, name, into);
        if (model.isEmpty()) {
            return false;
        }
        boolean rigged = writeRig(item, namespace, model.get(), into);
        into.add(modelPath, inHand(model.get(), rigged).toString().getBytes(StandardCharsets.UTF_8));
        return true;
    }

    /**
     * The whole model as the item draws it in a hand or a chest.
     *
     * <p>A rigged model is placed as its parts, each inside the range a block
     * model allows, so it may be bigger than one file can hold. Written whole
     * as it stands, the client refuses that file and logs an error for every
     * such model, so it is fitted instead; see {@link ModelFit}. A model with
     * no rig is placed as this very file, and fitting it would change the size
     * it is placed at, so it is left as drawn.
     */
    private static JsonObject inHand(JsonObject model, boolean rigged) {
        return rigged ? ModelFit.fitted(model) : model;
    }

    /**
     * A Blockbench project read into a Java model, its textures written and
     * the project itself dropped from the pack.
     *
     * @return empty when there is no project by that name, or it has no cubes
     *         (which has been reported)
     */
    private Optional<JsonObject> convertProject(ItemInfo item, String namespace, String name, Contribution into) {
        Optional<ModelSources.Found> source = source(into, namespace, name, ".bbmodel");
        if (source.isEmpty()) {
            return Optional.empty();
        }
        String sourcePath = source.get().path();
        Optional<BbModel.Converted> converted = BbModel.convert(source.get().bytes(), namespace,
                localName(name));
        if (converted.isEmpty()) {
            into.error(namespace + "/items", item.id().path(),
                    Messages.get("console.items.has-no-cube-geometry-in",
                            "source-path", sourcePath));
            return Optional.empty();
        }

        // The art rides inside the project file, which is the other half of why
        // reading it directly is worth doing: a .bbmodel is a whole model,
        // textures included, in one file somebody can hand to somebody else.
        for (java.util.Map.Entry<String, byte[]> texture : converted.get().textures().entrySet()) {
            into.add("assets/" + namespace + "/textures/item/" + texture.getKey() + ".png",
                    texture.getValue());
        }
        // Consumed, so it goes rather than shipping beside what was built from
        // it. A project file is often the largest thing in a pack, since the
        // textures are inside it twice over once they are extracted.
        if (source.get().consumable()) {
            into.drop("assets/" + namespace + "/models/" + localName(name) + ".bbmodel");
        }
        return Optional.of(converted.get().model());
    }

    /**
     * {@link #writeRig} for a model file that may or may not have keyframes in
     * it, given the bytes rather than a parsed project.
     *
     * <p>Silent when the file will not parse: it has already been read once by
     * {@link Geometry#read}, so getting here with something unreadable is not
     * possible, and a second error about it would say nothing new.
     *
     * @return the model to write as the item's own: {@code json} itself, or a
     *         fitted copy when it has a rig and is too big for one file; see
     *         {@link #inHand}
     */
    private byte[] writeRigIfAnimated(ItemInfo item, String namespace, byte[] json,
                                      Contribution into) {
        try {
            JsonElement parsed = JsonParser.parseString(new String(json, StandardCharsets.UTF_8));
            if (parsed.isJsonObject()) {
                JsonObject model = parsed.getAsJsonObject();
                JsonObject drawn = inHand(model, writeRig(item, namespace, model, into));
                if (drawn != model) {
                    return drawn.toString().getBytes(StandardCharsets.UTF_8);
                }
            }
        } catch (RuntimeException ignored) {
            // Read once already; see the note above.
        }
        return json;
    }

    /**
     * The extra models an animated piece needs: one per moving part.
     *
     * <p>A client cannot animate a block model, so a model with keyframes is
     * placed as several display entities the server retimes. Each of those
     * displays needs something to render, and this is where those something
     * come from — a normal item model per part, addressed by an id derived
     * from the piece's own.
     *
     * <p>The whole model is still written and still what the item looks like
     * in a hand or a chest. Only what is PUT DOWN is split.
     *
     * @return whether the model has a rig
     */
    private boolean writeRig(ItemInfo item, String namespace, JsonObject model, Contribution into) {
        Optional<ModelRigs.Rig> rig = ModelRigs.compute(item.id().toString(), model);
        if (rig.isEmpty()) {
            return false;
        }
        for (ModelRigs.Part part : rig.get().parts()) {
            // The part item id is the model id with a suffix, so its path
            // falls out of the piece's own exactly as the piece's fell out of
            // its id. Nothing is allocated here either.
            String path = part.item().substring(part.item().indexOf(':') + 1);
            if (numbered) {
                // Below 1.21.4 a part's display is told its model by the part
                // id's number, on the piece's own material. Without this the
                // number reached no model and every part drew as the missing one.
                ContentId.parse(part.item()).ifPresent(partId ->
                        addLegacy(item.material(), numbers.of(partId), namespace + ":item/" + path));
            }
            // Tinted by the stack's custom_model_data colour, which is white
            // unless a mob wearing this part has just been hurt.
            into.add("assets/" + namespace + "/items/" + path + ".json",
                    json(ModelRigs.partDefinition(namespace + ":item/" + path)));
            into.add("assets/" + namespace + "/models/item/" + path + ".json",
                    ModelRigs.partModel(model, part).toString().getBytes(StandardCharsets.UTF_8));
        }
        // The author's own settings for how these play, baked in now rather
        // than reconciled later.
        for (String unknown : ModelRigs.applyHitboxes(rig.get(), item.hitboxes())) {
            into.warn(namespace + "/items", item.id().path(),
                    Messages.get("console.items.place-hitboxes-names-no-bone", "unknown", unknown));
        }
        for (String unknown : ModelRigs.apply(rig.get(), item.animations())) {
            into.warn(namespace + "/items", item.id().path(),
                    Messages.get("console.items.place-animations-names-no-animation",
                            "unknown", unknown));
        }
        rigs.put(item.id().toString(), rig.get());
        return true;
    }

    /**
     * The assets are already in the bundle by the time a contributor runs, so a
     * texture nobody shipped can be named here rather than discovered in game
     * as a purple and black square nobody can trace back to a file.
     */
    private void requireTexture(ItemInfo item, String namespace, String texturePath, Contribution into) {
        if (into.has(texturePath)) {
            return;
        }
        into.warn(namespace + "/items", item.id().path(),
                Messages.get("console.items.no-texture-at-the-item", "texture-path", texturePath));
    }

    private static byte[] json(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
