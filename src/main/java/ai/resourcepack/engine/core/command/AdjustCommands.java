package ai.resourcepack.engine.core.command;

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
        return "Adjusting placed models";
    }

    @Override
    public List<Help> help() {
        return List.of(
                Help.of("adjust", "pick the model you look at, with buttons"),
                Help.of("adjust", "move <direction> [pixels]", "left, right, up, down, forward, back"),
                Help.of("adjust", "turn <degrees>", "clockwise; negative turns back"),
                Help.of("adjust", "size <times>", "0.125 to 8"),
                Help.of("adjust", "center", "center its cubes over the block"),
                Help.of("adjust", "reset", "back to how it was placed"));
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
            Reply.to(sender, "Only a player can look at a model.");
            return true;
        }
        String verb = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        if (verb.isEmpty()) {
            return pick(player);
        }
        if (verb.equals("done")) {
            selected.remove(player.getUniqueId());
            Reply.to(player, "Done adjusting.");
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
            Reply.error(player, "Look at a placed model and run /rp adjust first.");
            return true;
        }
        Interaction hitbox = found.get();
        switch (verb) {
            case "move" -> {
                if (args.length < 3) {
                    Reply.to(player, "/rp adjust move <left|right|up|down|forward|back> [pixels]");
                    return true;
                }
                int pixels = args.length > 3 ? parseInt(args[3], step(player)) : step(player);
                double[] way = direction(player, args[2].toLowerCase(Locale.ROOT));
                if (way == null) {
                    Reply.error(player, args[2] + " is not a direction: left, right, up, down, forward or back.");
                    return true;
                }
                double blocks = pixels / 16.0;
                adjust.move(hitbox, way[0] * blocks, way[1] * blocks, way[2] * blocks);
            }
            case "turn" -> {
                if (args.length < 3) {
                    Reply.to(player, "/rp adjust turn <degrees>");
                    return true;
                }
                Float degrees = parseFloat(args[2]);
                if (degrees == null) {
                    Reply.error(player, args[2] + " is not a number of degrees.");
                    return true;
                }
                adjust.turn(hitbox, degrees);
            }
            case "size" -> {
                if (args.length < 3) {
                    Reply.to(player, "/rp adjust size <times>");
                    return true;
                }
                String raw = args[2];
                float now = adjust.of(hitbox).size();
                Float size = raw.startsWith("+") || raw.startsWith("-")
                        ? addTo(now, parseFloat(raw))
                        : parseFloat(raw.startsWith("x") ? raw.substring(1) : raw);
                if (size == null || !(size > 0f)) {
                    Reply.error(player, raw + " is not a size. 1 is as it was made, 2 is twice as big.");
                    return true;
                }
                adjust.size(hitbox, size);
            }
            case "centre", "center" -> {
                if (adjust.centre(hitbox).isEmpty()) {
                    Reply.error(player, "Can't read that model's shape here, so it can't be centered. Move it instead.");
                    return true;
                }
            }
            case "reset" -> adjust.reset(hitbox);
            default -> {
                Reply.error(player, verb + " is not something adjust does. Try /rp adjust.");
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
            Reply.error(player, "Look at a placed model, within a few blocks, and run /rp adjust again.");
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

        Reply.heading(player, "Adjusting " + adjust.nameOf(hitbox), "");

        List<BaseComponent> move = line("Move");
        move.add(button("← Left", "/rp adjust move left " + step, "Move it " + px(step) + " to your left"));
        move.add(button("Right →", "/rp adjust move right " + step, "Move it " + px(step) + " to your right"));
        move.add(button("↑ Away", "/rp adjust move forward " + step, "Move it " + px(step) + " away from you"));
        move.add(button("↓ Closer", "/rp adjust move back " + step, "Move it " + px(step) + " towards you"));
        move.add(button("Up", "/rp adjust move up " + step, "Move it " + px(step) + " up"));
        move.add(button("Down", "/rp adjust move down " + step, "Move it " + px(step) + " down"));
        send(player, move);

        List<BaseComponent> stepLine = line("Step");
        for (int option : STEPS) {
            stepLine.add(option == step
                    ? label(style.accent() + "[" + option + "px] ")
                    : button(option + "px", "/rp adjust step " + option,
                            option == 16 ? "Move a whole block at a time" : "Move " + px(option) + " at a time"));
        }
        send(player, stepLine);

        List<BaseComponent> turn = line("Turn");
        turn.add(button("−" + BIG_TURN + "°", "/rp adjust turn -" + BIG_TURN, "Turn it a quarter counterclockwise"));
        turn.add(button("−" + SMALL_TURN + "°", "/rp adjust turn -" + SMALL_TURN, "Turn it " + SMALL_TURN + "° counterclockwise"));
        turn.add(button("+" + SMALL_TURN + "°", "/rp adjust turn " + SMALL_TURN, "Turn it " + SMALL_TURN + "° clockwise"));
        turn.add(button("+" + BIG_TURN + "°", "/rp adjust turn " + BIG_TURN, "Turn it a quarter clockwise"));
        send(player, turn);

        List<BaseComponent> size = line("Size");
        size.add(button("−", "/rp adjust size -" + SIZE_STEP, "Make it smaller"));
        size.add(label(style.accent() + "×" + trim(now.size()) + " "));
        size.add(button("+", "/rp adjust size +" + SIZE_STEP, "Make it bigger"));
        send(player, size);

        List<BaseComponent> end = line("");
        end.add(button("Center", "/rp adjust center", "Put its cubes in the middle of its block"));
        end.add(button("Reset", "/rp adjust reset", "Back to how it was placed"));
        end.add(button("Done", "/rp adjust done", "Stop adjusting it"));
        send(player, end);

        Reply.note(player, "Offset " + px(now.x()) + ", " + px(now.y()) + ", " + px(now.z())
                + "  ·  facing " + Math.floorMod(Math.round(now.yaw()), 360) + "°");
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
        return pixels == 1 ? "1 pixel" : pixels + " pixels";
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
