package ai.resourcepack.engine.core.serve;

import ai.resourcepack.engine.api.BuiltPack;

import java.util.ArrayList;
import java.util.List;

/**
 * The packs one player should hold from this server, in stack order, bottom
 * first.
 *
 * <p>Free of Bukkit, so the order is testable. From the bottom:
 *
 * <ol>
 *   <li>the server's bundles: the default one, then whichever of the others
 *       ({@link BundleRules}) this player gets, in the order they are written.
 *       What everybody shares is at the bottom, so moving between worlds only
 *       touches what is above it;</li>
 *   <li>the emote rigs, when they are a pack of their own (where packs stack)
 *       rather than files inside the bundle. Above the bundles so they never
 *       have to change when a new skin arrives, and above every one of them
 *       because its armour shader has to be the copy a client runs;</li>
 *   <li>the player's own rig, while the rigs pack under it does not have them
 *       yet. It replaces the rigs' shared item definitions with a copy that
 *       also names this player, so it has to sit above the rigs;</li>
 *   <li>a pack pushed to this player, which is tried against everything the
 *       server itself gives them.</li>
 * </ol>
 *
 * <p>Nothing of the server's is sent without a bundle: the rigs and a
 * player's own rig are made to sit on one, and a server with no bundle to send
 * sends nothing of its own.
 */
public final class ServerStack {

    private ServerStack() {
    }

    /**
     * @param bundles the server's bundles for this player, bottom first; empty when there is none to send
     * @param rigs    the rigs pack, or null when rigs ride inside the bundle
     * @param ownRig  the player's own rig pack, or null when they need none
     * @param pushed  a pack pushed to the player, or null
     */
    public static List<BuiltPack> of(List<BuiltPack> bundles, BuiltPack rigs, BuiltPack ownRig, BuiltPack pushed) {
        List<BuiltPack> stack = new ArrayList<>(bundles.size() + 3);
        if (!bundles.isEmpty()) {
            stack.addAll(bundles);
            if (rigs != null) {
                stack.add(rigs);
            }
            if (ownRig != null) {
                stack.add(ownRig);
            }
        }
        if (pushed != null) {
            stack.add(pushed);
        }
        return List.copyOf(stack);
    }
}
