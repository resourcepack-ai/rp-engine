package ai.resourcepack.engine.core.entity;

import ai.resourcepack.engine.api.ContentDefinition;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentKind;
import ai.resourcepack.engine.api.DefinitionNode;
import ai.resourcepack.engine.api.Diagnostic;
import ai.resourcepack.engine.api.EntityDrop;
import ai.resourcepack.engine.api.EntityInfo;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.api.MobState;

import ai.resourcepack.engine.core.Messages;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Reads custom entity definitions.
 *
 * <p>Free of Bukkit apart from {@link org.bukkit.entity.EntityType}, whose enum
 * constants resolve without a server. Validating the mob type at load rather
 * than at spawn is the difference between a console line naming the file and a
 * command that quietly produces nothing.
 */
public final class EntityDefinitions {

    private EntityDefinitions() {
    }

    /** Everything of kind ENTITY in {@code loaded}, parsed. */
    public static Result parse(LoadReport loaded) {
        return parse(loaded, null);
    }

    /**
     * The same, and a warning for every {@code model:} that is not one of
     * {@code items}. Without it a mob whose model names no item spawns as the
     * plain vanilla mob with nothing anywhere to say why, and the usual cause
     * is somebody naming their {@code .bbmodel} where an item id belongs.
     */
    public static Result parse(LoadReport loaded, Set<ContentId> items) {
        Map<ContentId, EntityInfo> entities = new LinkedHashMap<>();
        Map<ContentId, MobOptions> options = new LinkedHashMap<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        if (loaded == null) {
            return new Result(Map.of(), Map.of(), List.of());
        }
        for (ContentDefinition definition : loaded.definitions(ContentKind.ENTITY)) {
            MobOptions extra = MobOptions.parse(definition.body(), definition.origin(), definition.id().path(),
                    diagnostics);
            parseOne(definition, items, extra, diagnostics).ifPresent(entity -> {
                entities.put(entity.id(), entity);
                options.put(entity.id(), extra);
            });
        }
        return new Result(Map.copyOf(entities), Map.copyOf(options), List.copyOf(diagnostics));
    }

    private static Optional<EntityInfo> parseOne(ContentDefinition definition, Set<ContentId> items,
                                                 MobOptions extra, List<Diagnostic> diagnostics) {
        DefinitionNode body = definition.body();
        String origin = definition.origin();
        String where = definition.id().path();

        Optional<String> declared = body.string("type");
        if (declared.isEmpty()) {
            diagnostics.add(Diagnostic.error(origin, where,
                    Messages.get("console.mobs.no-type-a-custom-entity")));
            return Optional.empty();
        }
        String type = declared.get().trim().toUpperCase(Locale.ROOT);
        if (!isSpawnableMob(type)) {
            diagnostics.add(Diagnostic.error(origin, where,
                    Messages.get("console.mobs.not-a-mob-this-can", "value", declared.get())));
            return Optional.empty();
        }

        // The model is an item id, validated for SHAPE here and, when the
        // caller has the items, for existence: every pack is loaded by then.
        String model = body.string("model").orElse(null);
        if (model != null && ContentId.parse(model).isEmpty()) {
            diagnostics.add(Diagnostic.error(origin, where,
                    Messages.get("console.mobs.model-is-not-a-namespace", "model", model)));
            return Optional.empty();
        }
        if (model != null && items != null && !items.contains(ContentId.parse(model).get())) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.mobs.model-is-no-item-and",
                            "model", model, "type", type.toLowerCase(Locale.ROOT))));
        }

        double health = 0;
        Optional<String> declaredHealth = body.string("health");
        if (declaredHealth.isPresent()) {
            try {
                health = Double.parseDouble(declaredHealth.get().trim());
            } catch (NumberFormatException e) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.mobs.health-is-not-a-number",
                                "value", declaredHealth.get())));
            }
            if (health < 0 || health > 1024) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.mobs.health-is-outside-0-to",
                                "value", declaredHealth.get())));
                health = 0;
            }
        }

        float scale = 1f;
        Optional<String> declaredScale = body.string("scale");
        if (declaredScale.isPresent()) {
            try {
                scale = Float.parseFloat(declaredScale.get().trim());
            } catch (NumberFormatException e) {
                scale = 1f;
            }
            if (!Float.isFinite(scale) || scale < 0.1f || scale > 16f) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.mobs.scale-is-outside-0-1",
                                "value", declaredScale.get())));
                scale = 1f;
            }
        }

        EntityInfo.Builder built = EntityInfo.builder(definition.id(), type)
                .model(model)
                .name(body.string("name").orElse(null))
                .nameVisible(body.bool("name-visible").orElse(null))
                .health(health)
                .scale(scale)
                .silent(body.bool("silent").orElse(Boolean.FALSE))
                .tags(body.strings("tags"))
                .animations(animations(body, origin, where, diagnostics))
                .sounds(sounds(body, origin, where, diagnostics))
                .drops(drops(body, extra, origin, where, diagnostics))
                .xp(MobOptions.xp(body, extra, origin, where, diagnostics))
                .damage(number(body, "damage", 0, 0, 2048, origin, where, diagnostics))
                .speed(number(body, "speed", 1, 0.1, 4, origin, where, diagnostics))
                .knockbackResistance(number(body, "knockback-resistance", 0, 0, 1, origin, where, diagnostics))
                .height(number(body, "height", 0, 0, 64, origin, where, diagnostics))
                .turn((float) number(body, "turn", 0, -360, 360, origin, where, diagnostics))
                .headBone(body.string("head-bone").orElse(null))
                .ai(body.bool("ai").orElse(Boolean.TRUE))
                .burns(body.bool("burns").orElse(Boolean.FALSE))
                .hurtFlash(body.bool("hurt-flash").orElse(Boolean.TRUE))
                .followRange(number(body, "follow-range", 0, 0, 128, origin, where, diagnostics))
                .glowing(body.bool("glowing").orElse(Boolean.FALSE))
                .fireImmune(body.bool("fire-immune").orElse(Boolean.FALSE))
                .bossBar(bossBar(body, origin, where, diagnostics))
                .ranged(ranged(body, origin, where, diagnostics))
                .spawning(spawning(body, origin, where, diagnostics));
        if (model == null && !body.node("animations").map(DefinitionNode::isEmpty).orElse(true)) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.mobs.animations-are-set-but-there")));
        }
        return Optional.of(built.build());
    }

    /**
     * {@code animations: {idle: idle, walk: walk, attack: bite}}: state to the
     * name of one of the model's animations. Whether the model HAS that
     * animation is only known once its rig is built, so a wrong name is a
     * state that does not animate rather than a load error.
     */
    private static Map<MobState, String> animations(DefinitionNode body, String origin, String where,
                                                     List<Diagnostic> diagnostics) {
        Optional<DefinitionNode> declared = body.node("animations");
        if (declared.isEmpty()) {
            if (body.has("animations")) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.mobs.animations-is-not-a-map")));
            }
            return Map.of();
        }
        Map<MobState, String> out = new EnumMap<>(MobState.class);
        for (String key : declared.get().keys()) {
            Optional<MobState> state = MobState.parse(key);
            if (state.isEmpty()) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.mobs.animations-is-not-a-state",
                                "key", key, "states", stateNames())));
                continue;
            }
            declared.get().string(key).filter(name -> !name.isBlank())
                    .ifPresent(name -> out.put(state.get(), name.trim()));
        }
        return out;
    }

    /** {@code sounds: {ambient: mypack:grunt, hurt: entity.pig.hurt}}. */
    private static Map<String, String> sounds(DefinitionNode body, String origin, String where,
                                              List<Diagnostic> diagnostics) {
        Optional<DefinitionNode> declared = body.node("sounds");
        if (declared.isEmpty()) {
            if (body.has("sounds")) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.mobs.sounds-is-not-a-map")));
            }
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (String key : declared.get().keys()) {
            String slot = key.trim().toLowerCase(Locale.ROOT);
            if (!EntityInfo.SOUND_KEYS.contains(slot)) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.mobs.sounds-is-not-one-of",
                                "key", key, "sound-keys", String.join(", ", EntityInfo.SOUND_KEYS))));
                continue;
            }
            declared.get().string(key).filter(sound -> !sound.isBlank())
                    .ifPresent(sound -> out.put(slot, sound.trim()));
        }
        return out;
    }

    /**
     * {@code drops:} as a list, each either an item on its own, MythicMobs'
     * line ({@code item amount chance}, {@code exp 10to20}, {@code droptable
     * name}, {@code command{c=...}}) or {@code {item, min, max, chance}}. What
     * a mob drops INSTEAD of its vanilla loot, so absent and empty are the
     * same: nothing. The whole list goes into {@code extra}; the plain item
     * lines are also what {@link EntityInfo#drops()} hands the API.
     */
    private static List<EntityDrop> drops(DefinitionNode body, MobOptions extra, String origin, String where,
                                          List<Diagnostic> diagnostics) {
        Object raw = body.has("drops") ? body.raw("drops") : body.raw("Drops");
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List)) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.mobs.drops-is-not-a-list")));
            return List.of();
        }
        List<EntityDrop> out = new ArrayList<>();
        List<MobLoot.Line> lines = new ArrayList<>();
        List<?> list = (List<?>) raw;
        for (int i = 0; i < list.size(); i++) {
            List<String> problems = new ArrayList<>();
            Optional<MobLoot.Line> line = MobLoot.line(list.get(i), problems);
            for (String problem : problems) {
                diagnostics.add(Diagnostic.warning(origin, where + ".drops[" + (i + 1) + "]", problem));
            }
            if (line.isEmpty()) {
                continue;
            }
            lines.add(line.get());
            if (line.get().kind == MobLoot.Kind.ITEM) {
                out.add(EntityDrop.of(line.get().what, line.get().min, line.get().max, line.get().third));
            }
        }
        extra.loot = List.copyOf(lines);
        return out;
    }

    /**
     * {@code boss-bar: true}, or {@code boss-bar: {color: RED, style: SOLID,
     * range: 32}}. Absent or {@code false} is none.
     */
    private static EntityInfo.BossBar bossBar(DefinitionNode body, String origin, String where,
                                              List<Diagnostic> diagnostics) {
        if (!body.has("boss-bar")) {
            return null;
        }
        Optional<Boolean> flag = body.bool("boss-bar");
        if (flag.isPresent()) {
            return flag.get() ? EntityInfo.BossBar.of(null, null, 0) : null;
        }
        Optional<DefinitionNode> declared = body.node("boss-bar");
        if (declared.isEmpty()) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.mobs.boss-bar-is-not-true")));
            return null;
        }
        DefinitionNode bar = declared.get();
        String color = bar.string("color").orElse(null);
        if (color != null && !EntityInfo.BossBar.COLORS.contains(color.trim().toUpperCase(Locale.ROOT))) {
            diagnostics.add(Diagnostic.warning(origin, where, Messages.get("console.mobs.boss-bar-color-is-not",
                    "color", color, "colors", String.join(", ", EntityInfo.BossBar.COLORS))));
        }
        String style = bar.string("style").orElse(null);
        if (style != null && !EntityInfo.BossBar.STYLES.contains(style.trim().toUpperCase(Locale.ROOT))) {
            diagnostics.add(Diagnostic.warning(origin, where, Messages.get("console.mobs.boss-bar-style-is-not",
                    "style", style, "styles", String.join(", ", EntityInfo.BossBar.STYLES))));
        }
        return EntityInfo.BossBar.of(color, style,
                number(bar, "range", 32, 1, 256, origin, where + ".boss-bar", diagnostics));
    }

    /**
     * {@code ranged: {projectile: arrow, damage: 4, cooldown: 2, range: 16}},
     * or {@code ranged: snowball}. Absent is a mob that only fights up close.
     */
    private static EntityInfo.Ranged ranged(DefinitionNode body, String origin, String where,
                                            List<Diagnostic> diagnostics) {
        if (!body.has("ranged")) {
            return null;
        }
        Optional<Boolean> flag = body.bool("ranged");
        if (flag.isPresent()) {
            return flag.get() ? EntityInfo.Ranged.of("arrow", 0, 0, 0) : null;
        }
        Optional<DefinitionNode> declared = body.node("ranged");
        DefinitionNode shot = declared.orElse(DefinitionNode.empty());
        String projectile = declared.isPresent() ? shot.string("projectile").orElse("arrow")
                : body.string("ranged").orElse("arrow");
        String bare = projectile.trim().toLowerCase(Locale.ROOT).replace("minecraft:", "");
        if (!EntityInfo.Ranged.PROJECTILES.contains(bare)) {
            diagnostics.add(Diagnostic.warning(origin, where, Messages.get("console.mobs.ranged-projectile-is-not-one",
                    "projectile", projectile, "projectiles", String.join(", ", EntityInfo.Ranged.PROJECTILES))));
        }
        return EntityInfo.Ranged.of(bare,
                number(shot, "damage", 0, 0, 2048, origin, where + ".ranged", diagnostics),
                number(shot, "cooldown", 2, 0.25, 60, origin, where + ".ranged", diagnostics),
                number(shot, "range", 16, 2, 64, origin, where + ".ranged", diagnostics));
    }

    /**
     * {@code spawning:}, the natural-spawn rules. Absent is a mob that only
     * comes from a command, an egg or a plugin.
     */
    private static EntityInfo.Spawning spawning(DefinitionNode body, String origin, String where,
                                                List<Diagnostic> diagnostics) {
        if (!body.has("spawning")) {
            return null;
        }
        Optional<Boolean> flag = body.bool("spawning");
        if (flag.isPresent() && !flag.get()) {
            return null;
        }
        Optional<DefinitionNode> declared = body.node("spawning");
        if (declared.isEmpty()) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.mobs.spawning-is-not-a-map")));
            return null;
        }
        DefinitionNode rules = declared.get();
        String at = where + ".spawning";
        for (String replaced : rules.strings("replaces")) {
            String name = replaced.trim().toUpperCase(Locale.ROOT).replace("MINECRAFT:", "");
            if (!isSpawnableMob(name)) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.mobs.spawning-replaces-is-not-a", "replaced", replaced)));
            }
        }
        for (String biome : rules.strings("biomes")) {
            if (biome.startsWith("#")) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.mobs.spawning-biomes-is-a-biome", "biome", biome)));
            }
        }
        String time = rules.string("time").orElse("any");
        if (!EntityInfo.Spawning.TIMES.contains(time.trim().toLowerCase(Locale.ROOT))) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.mobs.spawning-time-is-not-day", "time", time)));
        }
        int minLight = (int) Math.round(number(rules, "min-light", 0, 0, 15, origin, at, diagnostics));
        int maxLight = (int) Math.round(number(rules, "max-light", 15, 0, 15, origin, at, diagnostics));
        int minGroup = (int) Math.round(number(rules, "min-group", 1, 1, 16, origin, at, diagnostics));
        int maxGroup = (int) Math.round(number(rules, "max-group", minGroup, 1, 16, origin, at, diagnostics));
        return EntityInfo.Spawning.of(rules.strings("worlds"), rules.strings("biomes"), rules.strings("replaces"),
                number(rules, "chance", 0.1, 0, 1, origin, at, diagnostics), minLight, maxLight, time,
                minGroup, maxGroup,
                (int) Math.round(number(rules, "max-per-chunk", 2, 1, 64, origin, at, diagnostics)));
    }

    /** A number between {@code low} and {@code high}, or {@code otherwise} with a warning. */
    private static double number(DefinitionNode body, String key, double otherwise, double low, double high,
                                 String origin, String where, List<Diagnostic> diagnostics) {
        if (!body.has(key)) {
            return otherwise;
        }
        Optional<Double> value = body.decimal(key);
        if (value.isEmpty() || !Double.isFinite(value.get())) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.mobs.not-a-number-using",
                            "key", key, "value", body.raw(key), "plain", plain(otherwise))));
            return otherwise;
        }
        if (value.get() < low || value.get() > high) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.mobs.outside-to-using",
                            "key", key, "value", plain(value.get()), "low", plain(low), "high", plain(high),
                            "used", plain(Math.max(low, Math.min(high, value.get()))))));
            return Math.max(low, Math.min(high, value.get()));
        }
        return value.get();
    }

    private static String plain(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    private static String stateNames() {
        List<String> names = new ArrayList<>();
        for (MobState state : MobState.values()) {
            names.add(state.key());
        }
        return String.join(", ", names);
    }

    /**
     * Whether {@code name} is a mob a world can be asked to spawn.
     *
     * <p>{@code EntityType} also carries arrows, boats and dropped items, none
     * of which is a thing to give a health bar and a name tag. The check is
     * {@code isSpawnable} plus being alive, and both resolve off the enum
     * without a server.
     */
    private static boolean isSpawnableMob(String name) {
        try {
            org.bukkit.entity.EntityType type = org.bukkit.entity.EntityType.valueOf(name);
            return type.isSpawnable() && type.isAlive();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** The entities, and what was wrong with the ones that are missing. */
    public static final class Result {

        private final Map<ContentId, EntityInfo> entities;
        private final Map<ContentId, MobOptions> options;
        private final List<Diagnostic> diagnostics;

        Result(Map<ContentId, EntityInfo> entities, Map<ContentId, MobOptions> options, List<Diagnostic> diagnostics) {
            this.entities = entities;
            this.options = options;
            this.diagnostics = diagnostics;
        }

        /** Each mob's options beyond EntityInfo: armour, equipment, levels, loot lines... */
        public Map<ContentId, MobOptions> options() {
            return options;
        }

        /** Every entity that parsed, keyed by id. */
        public Map<ContentId, EntityInfo> entities() {
            return entities;
        }

        /** What went wrong. */
        public List<Diagnostic> diagnostics() {
            return diagnostics;
        }
    }
}
