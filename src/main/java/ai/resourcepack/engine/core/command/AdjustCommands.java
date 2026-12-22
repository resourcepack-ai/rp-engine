package ai.resourcepack.engine.core.command;

import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.model.ModelAdjust;

import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.chat.hover.content.Text;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@code /rp adjust}: moving, turning and resizing a model that is already
 * placed, from a panel of buttons in chat.
 *
 * <p>Look at a placed model and run {@code /rp adjust}. That model is then
 * yours to adjust until you pick another, and every button acts on it, so you
 * can step back to see it while you click. Directions are the player's own
 * (left, right, forward and back as they face, squared to the nearest side),
 * because "two pixels east" is a question about a compass nobody in a build is
 * holding.
 *
 * <p>The moves are words rather than three numbers on purpose: on Folia a
 * command with three numbers in it is run where those numbers point (see
 * CommandThreads), which here would be the wrong place entirely.
 */
public final class AdjustCommands implements Area {

    /** The step sizes the panel offers, in pixels (sixteenths of a block). */
    private static final int[] STEPS = {1, 4, 16};

    /** The turns the panel offers, in degrees. */
    private static final int SMALL_TURN = 15;
    private static final int BIG_TURN = 90;

    /** How much one size button changes it by. */
    private static final float SIZE_STEP = 0.125f;

    private final ModelAdjust adjust;

    /** Which model each player is adjusting, by its hitbox. */
    private final Map<UUID, UUID> selected = new ConcurrentHashMap<>();
    /** Each player's step, in pixels. */
    private final Map<UUID, Integer> steps = new ConcurrentHashMap<>();

    public AdjustCommands(ModelAdjust adjust) {
        this.adjust = adjust;
    }

    @Override
    public String title() {
        return Messages.get("help.titles.adjusting-placed-models");
    }

    @Override
    public List<Help> help() {
        return List.of(
                Help.of("adjust", Messages.get("help.adjust.pick-the-model-you-look")),
                Help.of("adjust", "move <direction> [pixels]", Messages.get("help.adjust.left-right-up-down-forward")),
                Help.of("adjust", "turn <degrees>", Messages.get("help.adjust.clockwise-negative-turns-back")),
                Help.of("adjust", "size <times>", Messages.get("help.adjust.0-125-to-8")),
                Help.of("adjust", "center", Messages.get("help.adjust.center-its-cubes-over-the")),
                Help.of("adjust", "reset", Messages.get("help.adjust.back-to-how-it-was")));
    }

    @Override
    public List<String> signatures() {
        List<String> out = new ArrayList<>();
        for (Help line : help()) out.add(line.signature());
        out.add("adjust step <pixels>");
        out.add("adjust centre");
        out.add("adjust done");
        return out;
    }

    @Override
    public boolean run(CommandSender sender, String sub, String[] args) {
        if (!(sender instanceof Player player)) {
            Reply.to(sender, Messages.get("commands.adjust.only-a-player-can-look"));
            return true;
        }
        String verb = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        if (verb.isEmpty()) {
            return pick(player);
        }
        if (verb.equals("done")) {
            selected.remove(player.getUniqueId());
            Reply.to(player, Messages.get("commands.adjust.done-adjusting"));
            return true;
        }
        if (verb.equals("step")) {
            int pixels = args.length > 2 ? parseInt(args[2], 1) : 1;
            steps.put(player.getUniqueId(), Math.max(1, Math.min(16, pixels)));
            Optional<Interaction> hitbox = current(player);
            if (hitbox.isPresent()) panel(player, hitbox.get());
            return true;
        }
        Optional<Interaction> found = current(player);
        if (found.isEmpty()) {
            Reply.error(player, Messages.get("commands.adjust.look-at-a-placed-model"));
            return true;
        }
        Interaction hitbox = found.get();
        switch (verb) {
            case "move" -> {
                if (args.length < 3) {
                    Reply.to(player, Messages.get("commands.adjust.rp-adjust-move-left-right"));
                    return true;
                }
                int pixels = args.length > 3 ? parseInt(args[3], step(player)) : step(player);
                double[] way = direction(player, args[2].toLowerCase(Locale.ROOT));
                if (way == null) {
                    Reply.error(player, Messages.get("commands.adjust.not-a-direction-left-right", "name", args[2]));
                    return true;
                }
                double blocks = pixels / 16.0;
                adjust.move(hitbox, way[0] * blocks, way[1] * blocks, way[2] * blocks);
            }
            case "turn" -> {
                if (args.length < 3) {
                    Reply.to(player, Messages.get("commands.adjust.rp-adjust-turn-degrees"));
                    return true;
                }
                Float degrees = parseFloat(args[2]);
                if (degrees == null) {
                    Reply.error(player, Messages.get("commands.adjust.not-a-number-of-degrees", "name", args[2]));
                    return true;
                }
                adjust.turn(hitbox, degrees);
            }
            case "size" -> {
                if (args.length < 3) {
                    Reply.to(player, Messages.get("commands.adjust.rp-adjust-size-times"));
                    return true;
                }
                String raw = args[2];
                float now = adjust.of(hitbox).size();
                Float size = raw.startsWith("+") || raw.startsWith("-")
                        ? addTo(now, parseFloat(raw))
                        : parseFloat(raw.startsWith("x") ? raw.substring(1) : raw);
                if (size == null || !(size > 0f)) {
                    Reply.error(player, Messages.get("commands.adjust.not-a-size-1-is", "value", raw));
                    return true;
                }
                adjust.size(hitbox, size);
            }
            case "centre", "center" -> {
                if (adjust.centre(hitbox).isEmpty()) {
                    Reply.error(player, Messages.get("commands.adjust.cant-read-that-models-shape"));
                    return true;
                }
            }
            case "reset" -> adjust.reset(hitbox);
            default -> {
                Reply.error(player, Messages.get("commands.adjust.not-something-adjust-does-try", "verb", verb));
                return true;
            }
        }
        panel(player, hitbox);
        return true;
    }

    @Override
    public List<String> complete(CommandSender sender, String sub, String[] args) {
        if (args.length == 2) {
            return Completions.matching(args[1], "move", "turn", "size", "center", "reset", "done");
        }
        if (args.length == 3) {
            switch (args[1].toLowerCase(Locale.ROOT)) {
                case "move":
                    return Completions.matching(args[2], "left", "right", "up", "down", "forward", "back");
                case "turn":
                    return Completions.matching(args[2], "15", "45", "90", "-15", "-90");
                case "size":
                    return Completions.matching(args[2], "0.5", "1", "1.5", "2");
                default:
                    return List.of();
            }
        }
        if (args.length == 4 && args[1].equalsIgnoreCase("move")) {
            return Completions.matching(args[3], "1", "4", "8", "16");
        }
        return List.of();
    }

    // ---- choosing ------------------------------------------------------

    private boolean pick(Player player) {
        Optional<Interaction> looked = adjust.lookedAt(player);
        if (looked.isEmpty()) {
            Reply.error(player, Messages.get("commands.adjust.look-at-a-placed-model-within"));
            return true;
        }
        selected.put(player.getUniqueId(), looked.get().getUniqueId());
        panel(player, looked.get());
        return true;
    }

    /** The model this player picked, while it still stands. */
    private Optional<Interaction> current(Player player) {
        UUID id = selected.get(player.getUniqueId());
        if (id == null) return Optional.empty();
        Entity entity = Bukkit.getEntity(id);
        if (!(entity instanceof Interaction hitbox) || !adjust.isPlaced(hitbox)) {
            selected.remove(player.getUniqueId());
            return Optional.empty();
        }
        return Optional.of(hitbox);
    }

    private int step(Player player) {
        return steps.getOrDefault(player.getUniqueId(), 1);
    }

    /**
     * A direction as the player faces, squared to the nearest side, in world
     * axes. Minecraft's yaw: 0 faces south (+z), 90 faces west (-x).
     */
    private static double[] direction(Player player, String word) {
        int quarter = Math.floorMod(Math.round(player.getLocation().getYaw() / 90f), 4);
        double[] forward = switch (quarter) {
            case 0 -> new double[] {0, 0, 1};
            case 1 -> new double[] {-1, 0, 0};
            case 2 -> new double[] {0, 0, -1};
            default -> new double[] {1, 0, 0};
        };
        // Clockwise from forward, seen from above.
        double[] right = {-forward[2], 0, forward[0]};
        return switch (word) {
            case "forward", "forwards", "away" -> forward;
            case "back", "backward", "backwards", "towards" -> new double[] {-forward[0], 0, -forward[2]};
            case "right" -> right;
            case "left" -> new double[] {-right[0], 0, -right[2]};
            case "up" -> new double[] {0, 1, 0};
            case "down" -> new double[] {0, -1, 0};
            default -> null;
        };
    }

    // ---- the panel -----------------------------------------------------

    /**
     * The buttons, sent again after every click so what it says is always
     * where the model is now.
     */
    private void panel(Player player, Interaction hitbox) {
        ModelAdjust.Adjustment now = adjust.of(hitbox);
        int step = step(player);
        ChatStyle style = Reply.style();

        Reply.heading(player, Messages.get("commands.adjust.adjusting", "name", adjust.nameOf(hitbox)), "");

        List<BaseComponent> move = line(Messages.get("commands.adjust.move"));
        move.add(button(Messages.get("commands.adjust.left"), "/rp adjust move left " + step,
                Messages.get("commands.adjust.move-it-to-your-left", "distance", px(step))));
        move.add(button(Messages.get("commands.adjust.right"), "/rp adjust move right " + step,
                Messages.get("commands.adjust.move-it-to-your-right", "distance", px(step))));
        move.add(button(Messages.get("commands.adjust.away"), "/rp adjust move forward " + step,
                Messages.get("commands.adjust.move-it-away-from-you", "distance", px(step))));
        move.add(button(Messages.get("commands.adjust.closer"), "/rp adjust move back " + step,
                Messages.get("commands.adjust.move-it-towards-you", "distance", px(step))));
        move.add(button("Up", "/rp adjust move up " + step,
                Messages.get("commands.adjust.move-it-up", "distance", px(step))));
        move.add(button(Messages.get("commands.adjust.down"), "/rp adjust move down " + step,
                Messages.get("commands.adjust.move-it-down", "distance", px(step))));
        send(player, move);

        List<BaseComponent> stepLine = line(Messages.get("commands.adjust.step"));
        for (int option : STEPS) {
            stepLine.add(option == step
                    ? label(style.accent() + "[" + option + "px] ")
                    : button(Messages.get("commands.adjust.px", "option", option), "/rp adjust step " + option,
                            option == 16
                                    ? Messages.get("commands.adjust.move-a-whole-block-at")
                                    : Messages.get("commands.adjust.move-at-a-time", "distance", px(option))));
        }
        send(player, stepLine);

        List<BaseComponent> turn = line(Messages.get("commands.adjust.turn"));
        turn.add(button("−" + BIG_TURN + "°", "/rp adjust turn -" + BIG_TURN,
                Messages.get("commands.adjust.turn-it-a-quarter-counterclockwise")));
        turn.add(button("−" + SMALL_TURN + "°", "/rp adjust turn -" + SMALL_TURN,
                Messages.get("commands.adjust.turn-it-counterclockwise", "degrees", SMALL_TURN)));
        turn.add(button("+" + SMALL_TURN + "°", "/rp adjust turn " + SMALL_TURN,
                Messages.get("commands.adjust.turn-it-clockwise", "degrees", SMALL_TURN)));
        turn.add(button("+" + BIG_TURN + "°", "/rp adjust turn " + BIG_TURN,
                Messages.get("commands.adjust.turn-it-a-quarter-clockwise")));
        send(player, turn);

        List<BaseComponent> size = line(Messages.get("commands.adjust.size"));
        size.add(button("−", "/rp adjust size -" + SIZE_STEP, Messages.get("commands.adjust.make-it-smaller")));
        size.add(label(style.accent() + "×" + trim(now.size()) + " "));
        size.add(button("+", "/rp adjust size +" + SIZE_STEP, Messages.get("commands.adjust.make-it-bigger")));
        send(player, size);

        List<BaseComponent> end = line("");
        end.add(button(Messages.get("commands.adjust.center"), "/rp adjust center",
                Messages.get("commands.adjust.put-its-cubes-in-the")));
        end.add(button(Messages.get("commands.adjust.reset"), "/rp adjust reset",
                Messages.get("commands.adjust.back-to-how-it-was")));
        end.add(button(Messages.get("commands.adjust.done"), "/rp adjust done",
                Messages.get("commands.adjust.stop-adjusting-it")));
        send(player, end);

        Reply.note(player, Messages.get("commands.adjust.offset-facing",
                "x", px(now.x()), "y", px(now.y()), "z", px(now.z()),
                "degrees", Math.floorMod(Math.round(now.yaw()), 360)));
    }

    private static List<BaseComponent> line(String title) {
        List<BaseComponent> out = new ArrayList<>();
        out.add(label(Reply.style().body() + "  " + pad(title)));
        return out;
    }

    /** Titles padded to one width, so the buttons line up in a column. */
    private static String pad(String title) {
        StringBuilder out = new StringBuilder(title);
        while (out.length() < 5) out.append(' ');
        return out.append(' ').toString();
    }

    private static BaseComponent label(String legacy) {
        return new TextComponent(TextComponent.fromLegacyText(legacy));
    }

    private static BaseComponent button(String text, String command, String hover) {
        ChatStyle style = Reply.style();
        TextComponent out = new TextComponent(TextComponent.fromLegacyText(style.command() + "[" + text + "]"));
        out.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command));
        out.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new Text(hover)));
        TextComponent spaced = new TextComponent(out, new TextComponent(" "));
        return spaced;
    }

    private static void send(Player player, List<BaseComponent> parts) {
        player.spigot().sendMessage(parts.toArray(new BaseComponent[0]));
    }

    private static String px(int pixels) {
        return Messages.get("commands.adjust.pixels", "count", pixels);
    }

    /** Blocks as pixels, how the editor counts them. */
    private static String px(double blocks) {
        double pixels = blocks * 16.0;
        return (pixels == Math.rint(pixels) ? String.valueOf((long) pixels) : String.format(Locale.ROOT, "%.1f", pixels))
                + "px";
    }

    private static String trim(float value) {
        if (value == Math.rint(value)) return String.valueOf((long) value);
        return String.format(Locale.ROOT, "%.3f", value).replaceAll("0+$", "");
    }

    private static Float addTo(float now, Float change) {
        return change == null ? null : now + change;
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static Float parseFloat(String raw) {
        try {
            float value = Float.parseFloat(raw.trim());
            return Float.isFinite(value) ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
