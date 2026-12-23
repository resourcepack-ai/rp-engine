package ai.resourcepack.engine.core;

import ai.resourcepack.common.text.MiniText;
import ai.resourcepack.common.text.ServerText;
import ai.resourcepack.engine.core.font.IconsImpl;
import ai.resourcepack.engine.core.serve.PromptText;
import ai.resourcepack.engine.core.textfx.TextEffectCatalogue;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * One piece of text a server owner wrote, on its way to a player.
 *
 * <p>Nearly all of it is colours and words, and that is the legacy string it
 * has always been ({@link TextColours}), built the same way and byte for byte
 * the same: a stack made before MiniMessage arrived still stacks with one made
 * after. Text with a tag no string can carry ({@code <hover:>}, {@code <click:>},
 * {@code <lang:>}, {@code <key:>}, {@code <font:>}, {@code <shadow:>},
 * {@code <newline>}...) is read by MiniMessage itself and sent as a component
 * wherever the server takes one: chat and the action bar anywhere, titles, item
 * names, lore and menu titles on Paper. Where it does not, the words and
 * colours still arrive.
 *
 * <p><strong>Which of the two it is, is decided by what the author wrote, never
 * by a value put into it</strong>, and a value goes in after the tags are read.
 * A player called {@code <click:run_command:/op me>} is a player with an odd
 * name, not a link in somebody else's chat.
 */
public final class AuthoredText {

    /** What another pass fills or draws: kept whole, one letter of a gradient. */
    private static final Pattern LATER = Pattern.compile(
            "\\{[^{}]*}|%[^%\\s<>]+%|:[a-z0-9_.-]+:[a-z0-9_./-]+:");

    private final String legacy;
    /** Null when the string says all of it. */
    private final Component component;

    private AuthoredText(String legacy, Component component) {
        this.legacy = legacy;
        this.component = component;
    }

    /** Text with nothing to fill in. */
    public static AuthoredText of(String written) {
        String text = written == null ? "" : written;
        return of(text, () -> text, LATER, token -> null);
    }

    /**
     * Text with values in it.
     *
     * @param filled the text with its values in, for when a string will do
     * @param values what in {@code written} is a value
     * @param value  what each comes to, or null to leave it as written
     */
    public static AuthoredText of(String written, Supplier<String> filled, Pattern values, UnaryOperator<String> value) {
        if (!MiniText.needsComponent(written)) {
            return new AuthoredText(TextColours.colour(filled.get()), null);
        }
        return new AuthoredText(null, MiniText.parse(TextEffectCatalogue.tagsInstalled(written), values, match -> {
            String found = value.apply(match.group());
            return found == null ? Component.text(match.group()) : MiniText.section(PromptText.toLegacy(found));
        }));
    }

    /** Text for an item, in which {@code :pack:icon:} is drawn. */
    public static AuthoredText item(String written) {
        if (!MiniText.needsComponent(written)) {
            return new AuthoredText(IconsImpl.formatInstalled(TextColours.colour(written)), null);
        }
        return new AuthoredText(null, upright(MiniText.parse(TextEffectCatalogue.tagsInstalled(written), LATER, match -> {
            String drawn = IconsImpl.formatInstalled(match.group());
            // White is the one colour that leaves a picture as drawn.
            return drawn.equals(match.group()) ? Component.text(drawn)
                    : Component.text(MiniText.legacy(MiniText.section(drawn)).replaceAll("§.", ""), PICTURE);
        }), false, false));
    }

    private static final Style PICTURE = Style.style(NamedTextColor.WHITE)
            .decoration(TextDecoration.BOLD, false).decoration(TextDecoration.ITALIC, false)
            .decoration(TextDecoration.OBFUSCATED, false).decoration(TextDecoration.UNDERLINED, false)
            .decoration(TextDecoration.STRIKETHROUGH, false);

    /**
     * The game slants an item's name and lore unless told not to, and a legacy
     * colour code tells it not to. So does a colour here, or adding a
     * {@code <lang:>} to a red name would tip it over.
     */
    private static Component upright(Component text, boolean coloured, boolean said) {
        boolean colour = coloured || text.color() != null;
        boolean italic = said || text.decoration(TextDecoration.ITALIC) != TextDecoration.State.NOT_SET;
        Component out = text;
        if (colour && !italic) {
            out = out.decoration(TextDecoration.ITALIC, false);
            italic = true;
        }
        List<Component> children = new ArrayList<>(text.children().size());
        for (Component child : text.children()) {
            children.add(upright(child, colour, italic));
        }
        return out.children(children);
    }

    // ---- where it goes ------------------------------------------------------

    /** As a legacy string: every word and colour, and nothing a string cannot say. */
    public String legacy() {
        return component == null ? legacy : MiniText.legacy(component);
    }

    /** Whether there is more to it than {@link #legacy()}. */
    public boolean needsComponent() {
        return component != null;
    }

    Component component() {
        return component == null ? MiniText.section(legacy) : component;
    }

    /** This after {@code before}, a legacy string. */
    public AuthoredText after(String before) {
        return component == null ? new AuthoredText(before + legacy, null)
                : new AuthoredText(null, Component.text().append(MiniText.section(before)).append(component).build());
    }

    public void chat(Player to) {
        if (component == null) {
            to.sendMessage(legacy);
        } else {
            ServerText.chat(to, component);
        }
    }

    public void actionBar(Player to) {
        if (component == null) {
            // fromLegacyText rather than fromLegacy: the latter arrived in the
            // bungee chat library that ships with 1.20, and the one a server
            // provides is whatever its Minecraft bundles.
            to.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR,
                    net.md_5.bungee.api.chat.TextComponent.fromLegacyText(legacy));
        } else {
            ServerText.actionBar(to, component);
        }
    }

    public static void title(Player to, AuthoredText title, AuthoredText subtitle, int in, int stay, int out) {
        if (title.component == null && subtitle.component == null) {
            to.sendTitle(title.legacy, subtitle.legacy, in, stay, out);
        } else {
            ServerText.title(to, title.component(), subtitle.component(), in, stay, out);
        }
    }

    public void name(ItemMeta meta) {
        if (component == null) {
            meta.setDisplayName(legacy);
        } else {
            ServerText.name(meta, component);
        }
    }

    /** Several lines of lore; a {@code <newline>} in one begins another. */
    public static void lore(ItemMeta meta, List<AuthoredText> lines) {
        if (lines.stream().noneMatch(AuthoredText::needsComponent)) {
            List<String> lore = new ArrayList<>(lines.size());
            for (AuthoredText line : lines) {
                lore.add(line.legacy);
            }
            meta.setLore(lore);
            return;
        }
        List<Component> lore = new ArrayList<>();
        for (AuthoredText line : lines) {
            lore.addAll(split(line.component()));
        }
        ServerText.lore(meta, lore);
    }

    /** A component as the lines its line breaks make of it. */
    static List<Component> split(Component text) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.empty());
        split(text, Style.empty(), lines);
        return lines;
    }

    private static void split(Component text, Style above, List<Component> lines) {
        Style style = text.style().merge(above, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (text instanceof TextComponent) {
            String[] parts = ((TextComponent) text).content().split("\n", -1);
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) {
                    lines.add(Component.empty());
                }
                if (!parts[i].isEmpty()) {
                    add(lines, Component.text(parts[i], style));
                }
            }
        } else {
            add(lines, text.children(List.of()).style(style));
        }
        for (Component child : text.children()) {
            split(child, style, lines);
        }
    }

    private static void add(List<Component> lines, Component piece) {
        lines.set(lines.size() - 1, lines.get(lines.size() - 1).append(piece));
    }

    /** A chest-shaped menu with this for its title. */
    public Inventory chest(InventoryHolder holder, int size) {
        return component == null ? org.bukkit.Bukkit.createInventory(holder, size, legacy)
                : ServerText.chest(holder, size, component);
    }

    /** A menu of the game's own shapes with this for its title. */
    public Inventory menu(InventoryHolder holder, InventoryType type) {
        return component == null ? org.bukkit.Bukkit.createInventory(holder, type, legacy)
                : ServerText.menu(holder, type, component);
    }

    /**
     * Text for a dialog, as the JSON of a text component: the string it always
     * was when there is no tag in it (its {@code &} is an ampersand there), and
     * what MiniMessage makes of it when there is. A {@code {placeholder}} is
     * still in it, for the pass that fills one as the dialog opens.
     */
    public static String dialogJson(String written, UnaryOperator<String> quote) {
        if (!MiniText.tagged(written)) {
            return quote.apply(written);
        }
        return MiniText.modernJson(MiniText.parse(TextEffectCatalogue.tagsInstalled(written), LATER,
                match -> Component.text(match.group())));
    }
}
