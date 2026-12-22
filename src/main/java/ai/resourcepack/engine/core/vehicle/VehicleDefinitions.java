package ai.resourcepack.engine.core.vehicle;

import ai.resourcepack.engine.api.ContentDefinition;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentKind;
import ai.resourcepack.engine.api.DefinitionNode;
import ai.resourcepack.engine.api.Diagnostic;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.api.VehicleEmitter;
import ai.resourcepack.engine.api.VehicleFlight;
import ai.resourcepack.engine.api.VehicleHitbox;
import ai.resourcepack.engine.api.VehicleBail;
import ai.resourcepack.engine.api.VehicleInfo;
import ai.resourcepack.engine.api.VehicleHandling;
import ai.resourcepack.engine.api.VehicleMedium;
import ai.resourcepack.engine.api.VehicleSeat;
import ai.resourcepack.engine.api.VehicleState;

import ai.resourcepack.engine.core.Messages;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Reads vehicle definitions.
 *
 * <p>Pure and free of Bukkit, so all of it is tested without a server — which
 * matters more here than for most kinds, because the failure mode of a vehicle
 * that parsed slightly wrong is a bus that seats everybody in the same place.
 *
 * <p>Two rules it establishes that the whole runtime then assumes:
 *
 * <ul>
 *   <li><strong>Exactly one driver, and it is first.</strong> A second driver
 *       becomes a passenger, keeping its position among the rest. Nothing
 *       downstream searches for the driver; it takes seat zero.</li>
 *   <li><strong>A vehicle with no driver seat does not load at all.</strong>
 *       Not a warning — a refusal, naming the file. One that loaded would be a
 *       model claiming to be a vehicle with no way to move, and the author
 *       would have nothing to go on but it not working.</li>
 * </ul>
 */
public final class VehicleDefinitions {

    /**
     * The most people one vehicle carries.
     *
     * <p>Every seat costs a marker stand and an interaction hitbox that are
     * moved with the vehicle, and a client resolving a passenger chain it
     * cannot see the end of. Eight is the number studio's editor offers, and
     * the two have to agree or a pack built there fails to load here.
     */
    public static final int MAX_SEATS = 8;

    // Bounds, chosen so a bad number is a diagnostic rather than a vehicle
    // that flies off the map. They are studio's VEHICLE_LIMITS, and the same
    // hand-agreement applies: change one side, change the other.
    private static final double MIN_WEIGHT = 1;
    private static final double MAX_WEIGHT = 100;
    private static final double MIN_SPEED = 1;
    private static final double MAX_SPEED = 60;
    private static final double MIN_ACCELERATION = 0.5;
    private static final double MAX_ACCELERATION = 40;
    private static final double MIN_TURN = 15;
    private static final double MAX_TURN = 720;
    /**
     * How far a vehicle's art may be grown or shrunk.
     *
     * <p>The same eighth-to-eight a placed model has always offered, and it is
     * the same choice for the same reasons: under an eighth a 16px model is
     * sub-pixel mush at any distance, and over eight one vehicle fills more of
     * the screen than the world behind it.
     *
     * <p>It exists at all because a block model stops at three blocks on an
     * axis — see {@code VehicleInfo.scale()}.
     */
    private static final double MIN_SCALE = 0.125;
    private static final double MAX_SCALE = 8;

    // A seat may sit a little off the geometry — a running board, a tow hook —
    // but not in the next chunk.
    private static final double MAX_SEAT_OFFSET = 8;

    private VehicleDefinitions() {
    }

    /** Everything of kind VEHICLE in {@code loaded}, parsed. */
    public static Result parse(LoadReport loaded) {
        Map<ContentId, VehicleInfo> vehicles = new LinkedHashMap<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        if (loaded == null) {
            return new Result(Map.of(), List.of());
        }
        for (ContentDefinition definition : loaded.definitions(ContentKind.VEHICLE)) {
            parseOne(definition, diagnostics).ifPresent(vehicle -> vehicles.put(vehicle.id(), vehicle));
        }
        return new Result(Map.copyOf(vehicles), List.copyOf(diagnostics));
    }

    private static Optional<VehicleInfo> parseOne(ContentDefinition definition, List<Diagnostic> diagnostics) {
        DefinitionNode body = definition.body();
        String origin = definition.origin();
        String where = definition.id().path();

        // The model is an item id, validated for SHAPE here and for existence
        // when one is spawned: the item may belong to a pack that has not
        // loaded yet. Same rule an entity's model follows.
        String model = body.string("model").orElse(null);
        if (model != null && ContentId.parse(model).isEmpty()) {
            diagnostics.add(Diagnostic.error(origin, where,
                    Messages.get("console.vehicles.model-is-not-a-namespace", "model", model)));
            return Optional.empty();
        }

        VehicleMedium medium = VehicleMedium.LAND;
        Optional<String> declaredMedium = body.string("medium");
        if (declaredMedium.isPresent()) {
            Optional<VehicleMedium> parsed = VehicleMedium.parse(declaredMedium.get());
            if (parsed.isEmpty()) {
                diagnostics.add(Diagnostic.error(origin, where,
                        Messages.get("console.vehicles.medium-is-not-land-water",
                                "value", declaredMedium.get())));
                return Optional.empty();
            }
            medium = parsed.get();
        }

        // Absent is a car, which is every vehicle written before this key
        // existed. See VehicleHandling: independent of the medium, so a land
        // vehicle may handle like a boat (an ice-racing kart) and a water one
        // like the game's own boat.
        VehicleHandling handling = VehicleHandling.CAR;
        Optional<String> declaredHandling = body.string("handling");
        if (declaredHandling.isPresent()) {
            Optional<VehicleHandling> parsed = VehicleHandling.parse(declaredHandling.get());
            if (parsed.isEmpty()) {
                diagnostics.add(Diagnostic.error(origin, where,
                        Messages.get("console.vehicles.handling-is-not-car-or",
                                "value", declaredHandling.get())));
                return Optional.empty();
            }
            handling = parsed.get();
        }

        double weight = number(body, "weight", 10, MIN_WEIGHT, MAX_WEIGHT, origin, where, diagnostics);
        double speed = number(body, "speed", 12, MIN_SPEED, MAX_SPEED, origin, where, diagnostics);
        double acceleration =
                number(body, "acceleration", 6, MIN_ACCELERATION, MAX_ACCELERATION, origin, where, diagnostics);
        double turnSpeed = number(body, "turn-speed", 120, MIN_TURN, MAX_TURN, origin, where, diagnostics);
        // Absent is false: a vehicle turns when it is going somewhere, and the
        // ones that pivot on the spot — a tank, a hovercraft — say so. See
        // `VehicleInfo.turnInPlace`.
        boolean turnInPlace = body.bool("turn-in-place").orElse(false);
        // Off by default: an animation on `moving` is not always a wheel, and
        // a version bump should not quietly change what an existing pack looks
        // like. See VehicleInfo.animationFollowsSpeed.
        boolean animationFollowsSpeed = body.bool("animation-follows-speed").orElse(false);
        // See VehicleInfo.wallRide: a decision about what the vehicle is,
        // rather than a cost, which is why it is opt-in.
        boolean wallRide = body.bool("wall-ride").orElse(false);
        // See VehicleInfo.worn: the model is not drawn while somebody is in
        // it, because the seat's emotes carry it on the body instead.
        boolean worn = body.bool("worn").orElse(false);
        // 0 means "the engine's own answer", which is what every vehicle
        // written before this had.
        double coast = body.decimal("coast").orElse(0.0);
        VehicleBail bail = bail(body, definition.id(), origin, diagnostics);
        String permission = body.string("permission").orElse(null);
        // A driver is shown their speed unless the pack says otherwise, which
        // is what every vehicle written before this key existed did. Opt-OUT
        // rather than opt-in for that reason, and because a dashboard is the
        // ordinary case — a skateboard is the exception. See
        // VehicleInfo.speedometer.
        boolean speedometer = body.bool("speedometer").orElse(true);
        // A rider's cape is drawn unless the pack says otherwise: it is theirs,
        // and the surprising direction is taking it off them. See
        // `VehicleInfo.capes`.
        boolean capes = body.bool("capes").orElse(true);
        // Absent is 1, "the size it was built at" — which is every vehicle
        // written before this key existed.
        double scale = number(body, "scale", 1, MIN_SCALE, MAX_SCALE, origin, where, diagnostics);
        // Off unless asked: space is the handbrake on every land vehicle
        // written before this key existed, and stays so. Only a land vehicle
        // reads it — see VehicleInfo.jumps().
        boolean jump = body.bool("jump").orElse(false);

        // The body somebody can click and stand in front of. Absent means a
        // one-block cube rather than nothing: a vehicle with no hitbox has no
        // way in but its seat markers, which on a small cart overlap each
        // other and make which seat you get a matter of luck.
        VehicleHitbox hitbox = VehicleHitbox.DEFAULT;
        Optional<DefinitionNode> declaredHitbox = body.node("hitbox");
        if (declaredHitbox.isPresent()) {
            DefinitionNode box = declaredHitbox.get();
            hitbox = VehicleHitbox.of(
                    box.decimal("width").orElse(1d),
                    box.decimal("height").orElse(1d),
                    box.decimal("length").orElse(1d));
            for (String axis : new String[] {"width", "height", "length"}) {
                Optional<Double> value = box.decimal(axis);
                if (value.isPresent() && (value.get() < VehicleHitbox.MIN || value.get() > VehicleHitbox.MAX)) {
                    diagnostics.add(Diagnostic.warning(origin, where,
                            Messages.get("console.vehicles.hitbox-is-outside-to-clamped",
                                    "axis", axis, "value", value.get(), "min", VehicleHitbox.MIN,
                                    "max", VehicleHitbox.MAX)));
                }
            }
        }

        // How it flies, which only an air vehicle reads. Absent means the way
        // every air vehicle flew before these numbers existed — see
        // VehicleFlight.forSpeed. Each field defaults on its own, so a pack
        // that writes only `takeoff-speed` keeps the old climb.
        VehicleFlight legacy = VehicleFlight.forSpeed(speed);
        VehicleFlight flight = legacy;
        Optional<DefinitionNode> declaredFlight = body.node("flight");
        if (declaredFlight.isPresent()) {
            DefinitionNode air = declaredFlight.get();
            flight = VehicleFlight.of(
                    number(air, "takeoff-speed", legacy.takeoffSpeed(),
                            VehicleFlight.MIN, VehicleFlight.MAX_TAKEOFF_SPEED, origin, where, diagnostics),
                    number(air, "climb-rate", legacy.climbRate(),
                            VehicleFlight.MIN, VehicleFlight.MAX_CLIMB_RATE, origin, where, diagnostics),
                    number(air, "dive-rate", legacy.diveRate(),
                            VehicleFlight.MIN, VehicleFlight.MAX_DIVE_RATE, origin, where, diagnostics),
                    number(air, "stall-sink", legacy.stallSink(),
                            VehicleFlight.MIN, VehicleFlight.MAX_STALL_SINK, origin, where, diagnostics));
            // Said rather than corrected: the numbers are legal and the vehicle
            // works, it just cannot get off the ground, which from the outside
            // looks exactly like the whole feature being broken.
            if (medium == VehicleMedium.AIR && flight.needsTakeoffRun() && flight.takeoffSpeed() > speed) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.vehicles.flight-takeoff-speed-is-faster",
                                "takeoff-speed", flight.takeoffSpeed(), "speed", speed)));
            }
            if (medium != VehicleMedium.AIR) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.vehicles.flight-is-only-read-by")));
            }
        } else if (medium == VehicleMedium.AIR && body.has("flight")) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.vehicles.flight-is-not-a-map")));
        }

        List<DefinitionNode> declaredSeats = body.nodes("seats");
        if (declaredSeats.isEmpty()) {
            diagnostics.add(Diagnostic.error(origin, where,
                    Messages.get("console.vehicles.no-seats-a-vehicle-needs")));
            return Optional.empty();
        }
        if (declaredSeats.size() > MAX_SEATS) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.vehicles.seats-and-a-vehicle-carries",
                            "count", declaredSeats.size(), "max-seats", MAX_SEATS)));
            declaredSeats = declaredSeats.subList(0, MAX_SEATS);
        }

        List<VehicleSeat> seats = new ArrayList<>();
        boolean driverTaken = false;
        for (DefinitionNode node : declaredSeats) {
            Optional<VehicleSeat.Role> role = role(node, origin, where, diagnostics);
            if (role.isEmpty()) {
                return Optional.empty();
            }
            // The first driver keeps the wheel; a second is seated as a
            // passenger rather than refused, because "which one is driving"
            // has no answer worth guessing at and dropping the seat would
            // silently shrink the vehicle.
            boolean driver = role.get() == VehicleSeat.Role.DRIVER && !driverTaken;
            if (role.get() == VehicleSeat.Role.DRIVER && driverTaken) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.vehicles.more-than-one-driver-seat")));
            }
            driverTaken |= driver;

            Optional<VehicleSeat.Pose> pose = pose(node, origin, where, diagnostics);
            if (pose.isEmpty()) {
                return Optional.empty();
            }

            seats.add(VehicleSeat.of(
                    driver ? VehicleSeat.Role.DRIVER : VehicleSeat.Role.PASSENGER,
                    pose.get(),
                    offset(node, "x", origin, where, diagnostics),
                    offset(node, "y", origin, where, diagnostics),
                    offset(node, "z", origin, where, diagnostics),
                    (float) wrapDegrees(node.decimal("yaw").orElse(0d)),
                    node.string("name").orElse(null),
                    node.bool("hidden").orElse(false),
                    animations(node, origin, where, diagnostics)));
        }

        if (!driverTaken) {
            diagnostics.add(Diagnostic.error(origin, where,
                    Messages.get("console.vehicles.no-driver-seat-so-nobody")));
            return Optional.empty();
        }

        // The driver to the front, everything else keeping the order it was
        // written in. A partition rather than a sort: the intent is not a
        // comparison, it is "the driver is seat one".
        List<VehicleSeat> ordered = new ArrayList<>();
        for (VehicleSeat seat : seats) {
            if (seat.isDriver()) {
                ordered.add(seat);
            }
        }
        for (VehicleSeat seat : seats) {
            if (!seat.isDriver()) {
                ordered.add(seat);
            }
        }

        return Optional.of(VehicleInfo.of(definition.id(), model, body.string("name").orElse(null),
                medium, weight, speed, acceleration, turnSpeed, hitbox, flight, List.copyOf(ordered),
                animations(body, origin, where, diagnostics),
                emitters(body, origin, where, diagnostics))
                .withScale(scale)
                .withJump(jump)
                .withTurnInPlace(turnInPlace)
                .withAnimationFollowsSpeed(animationFollowsSpeed)
                .withSteering(body.string("steering").orElse(null))
                .withWallRide(wallRide)
                .withWorn(worn)
                .withCoast(coast)
                .withBail(bail)
                .withPermission(permission)
                .withSpeedometer(speedometer)
                .withSounds(sounds(body, origin, where, diagnostics))
                .withCapes(capes)
                .withAddons(addons(body))
                .withHandling(handling));
    }

    /**
     * Addon-owned blocks under {@code addons:}. The engine deliberately keeps
     * their values opaque; the addon that owns a key reads its typed values
     * through {@link DefinitionNode}.
     */
    private static Map<String, DefinitionNode> addons(DefinitionNode body) {
        Optional<DefinitionNode> declared = body.node("addons");
        if (declared.isEmpty()) {
            return Map.of();
        }
        Map<String, DefinitionNode> addons = new LinkedHashMap<>();
        for (String name : declared.get().keys()) {
            declared.get().node(name).ifPresent(node -> addons.put(name, node));
        }
        return addons;
    }

    /**
     * The {@code animations:} map — a state name to one of the model's
     * animation names.
     *
     * <p>An unreadable state is a warning and a dropped entry rather than a
     * refused vehicle: the rest of the map is still exactly what the author
     * meant, and taking the seats and the handling down over a misspelt
     * {@code movnig} would be out of all proportion. The whole feature is
     * optional, so the failure it guards against is a state that silently does
     * nothing, which is what the diagnostic is for.
     */
    private static Map<VehicleState, String> animations(DefinitionNode body, String origin, String where,
                                                        List<Diagnostic> diagnostics) {
        return stateMap(body, "animations", Messages.get("console.vehicles.animation-name"),
                Messages.get("console.vehicles.animations-idle-idle-moving-drive"), origin, where, diagnostics);
    }

    /**
     * The {@code sounds:} map — a state name to a custom sound's id.
     *
     * <p>The same shape and the same forgiveness as {@code animations:}, and
     * deliberately so: they answer one question about one list of states, and
     * an author who has filled in one can fill in the other without learning
     * anything new.
     *
     * <p><strong>The id is checked for SHAPE and not for existence</strong>,
     * exactly as a vehicle's {@code model:} is. The sound may belong to a pack
     * that has not loaded yet, or arrive in a Studio push after this vehicle
     * did, so the only thing that can honestly be decided here is whether
     * somebody wrote something that could ever be an id.
     */
    private static Map<VehicleState, String> sounds(DefinitionNode body, String origin, String where,
                                                    List<Diagnostic> diagnostics) {
        Map<VehicleState, String> declared = stateMap(body, "sounds", Messages.get("console.vehicles.sound-id"),
                Messages.get("console.vehicles.sounds-moving-mypack-engine"), origin, where, diagnostics);
        Map<VehicleState, String> sounds = new EnumMap<>(VehicleState.class);
        for (Map.Entry<VehicleState, String> entry : declared.entrySet()) {
            if (ContentId.parse(entry.getValue()).isEmpty()) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.vehicles.sounds-is-not-a-namespace",
                                "key", entry.getKey().key(), "value", entry.getValue())));
                continue;
            }
            sounds.put(entry.getKey(), entry.getValue());
        }
        return sounds;
    }

    /**
     * A {@code state: something} map, walked once for the two that exist.
     *
     * @param what    what the value is, for the diagnostic — the two maps take
     *                different things and a message naming the wrong one sends
     *                the author looking in the wrong file
     * @param example a whole line they could copy, which is the part of a
     *                diagnostic people actually use
     */
    /**
     * {@code bail:}, which throws a rider who lands a long way round from the
     * way they were going.
     *
     * <p>Absent is null and null is nothing at all: this is opt-in, because a
     * vehicle that throws its rider is a rule a pack chooses rather than a
     * fact about the world. {@code bail: true} takes the defaults, which are
     * a skateboard's.
     */
    private static VehicleBail bail(DefinitionNode body, ContentId id, String origin,
                                    List<Diagnostic> diagnostics) {
        Optional<Boolean> simple = body.bool("bail");
        Optional<DefinitionNode> declared = body.node("bail");
        if (declared.isEmpty()) {
            return simple.orElse(Boolean.FALSE)
                    ? new VehicleBail(50, 130, 3.0, 1.0)
                    : null;
        }
        DefinitionNode node = declared.get();
        double from = node.decimal("from").orElse(50.0);
        double to = node.decimal("to").orElse(130.0);
        if (to < from) {
            diagnostics.add(Diagnostic.warning(origin, id.path(),
                    Messages.get("console.vehicles.bail-to-is-below-bail", "to", to, "from", from)));
        }
        return new VehicleBail(from, to,
                node.decimal("min-speed").orElse(3.0),
                node.decimal("damage").orElse(1.0));
    }

    private static Map<VehicleState, String> stateMap(DefinitionNode body, String key, String what,
                                                      String example, String origin, String where,
                                                      List<Diagnostic> diagnostics) {
        Optional<DefinitionNode> declared = body.node(key);
        if (declared.isEmpty()) {
            if (body.has(key)) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.vehicles.not-a-map-of-state",
                                "key", key, "what", what, "example", example)));
            }
            return Map.of();
        }
        DefinitionNode node = declared.get();
        Map<VehicleState, String> values = new EnumMap<>(VehicleState.class);
        for (String name : node.keys()) {
            Optional<VehicleState> state = VehicleState.parse(name);
            if (state.isEmpty()) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.vehicles.not-a-vehicle-state-known",
                                "key", key, "name", name, "states", stateNames())));
                continue;
            }
            String value = node.string(name).orElse("").trim();
            if (value.isEmpty()) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.vehicles.names-no-so-that-state",
                                "key", key, "name", name, "what", what)));
                continue;
            }
            values.put(state.get(), value);
        }
        return values;
    }

    /**
     * The {@code particles:} list.
     *
     * <p>Each entry is dropped on its own if it is unusable, for the same
     * reason an animation entry is: one bad exhaust pipe is not a reason to
     * lose a bus. <strong>The effect name is not validated here</strong> —
     * this class is free of Bukkit so that all of it is testable without a
     * server, and whether {@code SMOKE} is a particle on THIS server is a
     * question only a server can answer. {@code VehicleParticles} says so at
     * spawn time, once.
     */
    private static List<VehicleEmitter> emitters(DefinitionNode body, String origin, String where,
                                                 List<Diagnostic> diagnostics) {
        List<DefinitionNode> declared = body.nodes("particles");
        if (declared.isEmpty()) {
            if (body.has("particles")) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.vehicles.particles-is-not-a-list")));
            }
            return List.of();
        }
        List<VehicleEmitter> emitters = new ArrayList<>();
        for (DefinitionNode node : declared) {
            String effect = node.string("effect").orElse("").trim();
            if (effect.isEmpty()) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.vehicles.particle-has-no-effect-so")));
                continue;
            }
            Set<VehicleState> states = EnumSet.noneOf(VehicleState.class);
            for (String raw : node.strings("states")) {
                Optional<VehicleState> state = VehicleState.parse(raw);
                if (state.isEmpty()) {
                    diagnostics.add(Diagnostic.warning(origin, where,
                            Messages.get("console.vehicles.particles-states-is-not-a",
                                    "value", raw, "states", stateNames())));
                    continue;
                }
                states.add(state.get());
            }
            if (states.isEmpty()) {
                // Not a silent default of "always". An emitter that fires in
                // every state is a thing somebody can ask for by listing them,
                // and guessing it here would make a typo in the one state they
                // wrote into a particle storm they did not.
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.vehicles.particle-names-no-states-it",
                                "effect", effect)));
                continue;
            }
            emitters.add(VehicleEmitter.of(
                    effect,
                    states,
                    offset(node, "x", origin, where, diagnostics),
                    offset(node, "y", origin, where, diagnostics),
                    offset(node, "z", origin, where, diagnostics),
                    node.integer("count").orElse(1),
                    node.decimal("spread").orElse(0d),
                    node.decimal("speed").orElse(0d),
                    node.integer("interval").orElse(1),
                    node.bool("enabled").orElse(true),
                    color(node, origin, where, diagnostics),
                    node.decimal("size").orElse(1d)));
        }
        return emitters;
    }

    /**
     * A {@code color:}, as {@code #rrggbb} or a plain number, or
     * {@link VehicleEmitter#NO_COLOR}.
     *
     * <p>Only a dust particle reads it, and saying so in the diagnostic would
     * mean this knowing which effects those are — which is a Bukkit question
     * (see {@link #emitters}). So a colour on an effect that ignores one is
     * quietly ignored, exactly as the game ignores it.
     */
    private static int color(DefinitionNode node, String origin, String where,
                             List<Diagnostic> diagnostics) {
        Optional<String> declared = node.string("color");
        if (declared.isEmpty()) {
            return VehicleEmitter.NO_COLOR;
        }
        String raw = declared.get().trim();
        if (raw.isEmpty()) {
            return VehicleEmitter.NO_COLOR;
        }
        try {
            return Integer.parseInt(raw.startsWith("#") ? raw.substring(1) : raw, raw.startsWith("#") ? 16 : 10)
                    & 0xFFFFFF;
        } catch (NumberFormatException e) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.vehicles.particles-color-is-not-a", "value", raw)));
            return VehicleEmitter.NO_COLOR;
        }
    }

    /** The state vocabulary, for a diagnostic that has to list it. */
    private static String stateNames() {
        StringBuilder names = new StringBuilder();
        for (VehicleState state : VehicleState.values()) {
            if (names.length() > 0) {
                names.append(", ");
            }
            names.append(state.key());
        }
        return names.toString();
    }

    private static Optional<VehicleSeat.Role> role(DefinitionNode node, String origin, String where,
                                                   List<Diagnostic> diagnostics) {
        String declared = node.string("role").orElse("passenger").trim().toUpperCase(Locale.ROOT);
        try {
            return Optional.of(VehicleSeat.Role.valueOf(declared));
        } catch (IllegalArgumentException e) {
            diagnostics.add(Diagnostic.error(origin, where,
                    Messages.get("console.vehicles.seats-role-is-not-driver",
                            "value", declared.toLowerCase(Locale.ROOT))));
            return Optional.empty();
        }
    }

    private static Optional<VehicleSeat.Pose> pose(DefinitionNode node, String origin, String where,
                                                   List<Diagnostic> diagnostics) {
        String declared = node.string("pose").orElse("sitting").trim().toUpperCase(Locale.ROOT);
        try {
            return Optional.of(VehicleSeat.Pose.valueOf(declared));
        } catch (IllegalArgumentException e) {
            diagnostics.add(Diagnostic.error(origin, where,
                    Messages.get("console.vehicles.seats-pose-is-not-sitting",
                            "value", declared.toLowerCase(Locale.ROOT))));
            return Optional.empty();
        }
    }

    /**
     * One axis of a seat offset, in blocks.
     *
     * <p>A missing axis is zero rather than an error — a seat in the middle of
     * a one-seater writes {@code y} and nothing else, and demanding all three
     * would be paperwork.
     */
    private static double offset(DefinitionNode node, String key, String origin, String where,
                                 List<Diagnostic> diagnostics) {
        Optional<Double> declared = node.decimal(key);
        if (declared.isEmpty()) {
            return 0;
        }
        double value = declared.get();
        if (!Double.isFinite(value) || Math.abs(value) > MAX_SEAT_OFFSET) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.vehicles.seats-is-more-than-blocks",
                            "key", key, "value", value, "max-seat-offset", MAX_SEAT_OFFSET)));
            return 0;
        }
        return value;
    }

    /**
     * A handling number, clamped to its bounds with a line saying so.
     *
     * <p>Clamped rather than refused: a speed of 200 is somebody being
     * optimistic, and refusing the whole vehicle for it would take the seats
     * and the model down with a number that has an obvious nearest legal
     * value. A model that is not a namespace:id has no such value, which is
     * why that one is an error.
     */
    private static double number(DefinitionNode body, String key, double fallback,
                                 double min, double max, String origin, String where,
                                 List<Diagnostic> diagnostics) {
        Optional<Double> declared = body.decimal(key);
        if (declared.isEmpty()) {
            // Distinguishes "wrote nothing" from "wrote something unreadable":
            // a key that is present but not a number is worth a line, and an
            // absent one is the ordinary case.
            if (body.has(key)) {
                diagnostics.add(Diagnostic.warning(origin, where,
                        Messages.get("console.vehicles.not-a-number-using",
                                "key", key, "value", body.raw(key), "used", fallback)));
            }
            return fallback;
        }
        double value = declared.get();
        if (!Double.isFinite(value)) {
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.vehicles.not-a-number-using-2",
                            "key", key, "used", fallback)));
            return fallback;
        }
        if (value < min || value > max) {
            double clamped = Math.min(max, Math.max(min, value));
            diagnostics.add(Diagnostic.warning(origin, where,
                    Messages.get("console.vehicles.outside-to-using",
                            "key", key, "value", value, "min", min, "max", max, "used", clamped)));
            return clamped;
        }
        return value;
    }

    /** Wrapped rather than clamped: -10 and 350 are the same direction. */
    private static double wrapDegrees(double value) {
        if (!Double.isFinite(value)) {
            return 0;
        }
        double wrapped = value % 360;
        return wrapped < 0 ? wrapped + 360 : wrapped;
    }

    /** The vehicles, and what was wrong with the ones that are missing. */
    public static final class Result {

        private final Map<ContentId, VehicleInfo> vehicles;
        private final List<Diagnostic> diagnostics;

        Result(Map<ContentId, VehicleInfo> vehicles, List<Diagnostic> diagnostics) {
            this.vehicles = vehicles;
            this.diagnostics = diagnostics;
        }

        /** Every vehicle that parsed, keyed by id. */
        public Map<ContentId, VehicleInfo> vehicles() {
            return vehicles;
        }

        /** What went wrong. */
        public List<Diagnostic> diagnostics() {
            return diagnostics;
        }
    }
}
