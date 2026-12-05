package ai.resourcepack.engine.api;

import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Cosmetics: hats, backpacks, wings and anything else a player wears that is
 * not armour.
 *
 * <p>A cosmetic comes from a content folder ({@code cosmetics/}, see
 * FORMAT.md). It sits in a SLOT of its own, named by the content
 * ({@code back}, {@code head}, {@code shoulder}...), so a player wears at
 * most one per slot, and it never touches their armour or inventory. What a
 * player has on is kept on the player and survives a relog and a restart.
 *
 * <p>Drawn like 3D armour: display entities posed onto the body as it walks,
 * crouches and swings. Everybody else sees them; the wearer sees their own
 * only after {@code /rp cosmetic self} (in first person a backpack would sit
 * under the camera).
 *
 * <p>Needs Minecraft 1.21.4 or newer. Below that {@link #available()} is
 * false, {@link #ids()} still lists them and {@link #wear} refuses.
 *
 * <p><b>Main thread only</b> (the player's region thread on Folia), except
 * {@link #available}, {@link #ids} and {@link #info}. Every method tolerates a
 * null argument by answering empty or false.
 */
public interface Cosmetics {

    /** Whether this server can draw cosmetics at all. */
    boolean available();

    /** Every cosmetic this server holds, in load order. */
    List<ContentId> ids();

    /** A cosmetic's name and slot. */
    Optional<CosmeticInfo> info(ContentId id);

    /**
     * Puts a cosmetic on, replacing whatever was in its slot. Asks no
     * permission: a plugin decides who gets what. {@code /rp cosmetic wear}
     * is what checks {@code rpengine.cosmetic.wear.<namespace>.<path>}.
     *
     * @return false if there is no such cosmetic or the server cannot draw one
     */
    boolean wear(Player player, ContentId id);

    /**
     * Takes off whatever is in {@code slot}.
     *
     * @return what was taken off, or empty when the slot was empty
     */
    Optional<ContentId> remove(Player player, String slot);

    /** Takes everything off. @return what was taken off */
    List<ContentId> clear(Player player);

    /** What {@code player} has on, slot to cosmetic. */
    Map<String, ContentId> wearing(Player player);

    /**
     * Whether {@code player} holds the permission to put {@code id} on
     * themselves: {@code rpengine.cosmetic.all}, or the cosmetic's own
     * {@code rpengine.cosmetic.wear.<namespace>.<path>}. For a wardrobe menu
     * that lists only what somebody owns.
     */
    boolean mayWear(Player player, ContentId id);
}
