package ai.resourcepack.engine.core.font;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.chat.ComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * One boss bar on one player's screen. {@link Overlays#bossBar} makes one.
 *
 * <p>Where the server has Adventure (Paper, Folia) the title is components,
 * which is what lets a picture in it go without the game's drop shadow and a
 * player's face be drawn. Elsewhere it is Bukkit's own, whose title is a
 * legacy string: the same words and pictures, shadows and all.
 */
public abstract class PlayerBossBar {

    /** A stretch of the title, as a legacy string. {@code picture} is one drawn with no shadow where that can be said. */
    public record Part(String text, boolean picture) {
    }

    PlayerBossBar() {
    }

    public abstract void title(List<Part> parts);

    /** From 0 to 1. */
    public abstract void progress(double value);

    public abstract void show(Player player);

    public abstract void hide(Player player);

    /** The title as JSON. {@code shadows} is whether every part keeps its shadow, for a server older than {@code shadow_color}. */
    static String json(List<Part> parts, boolean shadows) {
        JsonArray extra = new JsonArray();
        for (Part part : parts) {
            for (BaseComponent component : TextComponent.fromLegacyText(part.text())) {
                JsonObject json = JsonParser.parseString(ComponentSerializer.toString(component)).getAsJsonObject();
                if (part.picture() && !shadows) {
                    json.addProperty("shadow_color", 0);
                }
                extra.add(json);
            }
        }
        JsonObject line = new JsonObject();
        line.addProperty("text", "");
        line.add("extra", extra);
        return Heads.expand(line).toString();
    }

    /** The title as Bukkit's boss bar takes it. */
    static String legacy(List<Part> parts) {
        StringBuilder out = new StringBuilder();
        for (Part part : parts) {
            // Each starts from the title's own white, as a component does.
            out.append(out.length() == 0 ? "" : "§r").append(part.text());
        }
        return Heads.flat(out.toString());
    }

    /** Bukkit's own. */
    static final class Legacy extends PlayerBossBar {

        private final BossBar bar;

        Legacy(String color, String style) {
            this.bar = Bukkit.createBossBar("", BarColor.valueOf(color), BarStyle.valueOf(style));
        }

        @Override
        public void title(List<Part> parts) {
            bar.setTitle(legacy(parts));
        }

        @Override
        public void progress(double value) {
            bar.setProgress(value);
        }

        @Override
        public void show(Player player) {
            bar.addPlayer(player);
        }

        @Override
        public void hide(Player player) {
            // Every player, since a Bukkit boss bar keeps hold of one who has left.
            bar.removeAll();
        }
    }
}
