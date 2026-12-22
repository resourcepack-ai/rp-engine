package ai.resourcepack.engine.core.pack;

import ai.resourcepack.engine.api.Bundle;
import ai.resourcepack.engine.api.PackMeta;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Turns what each pack said about itself into the bundles that get built.
 *
 * <p>Deliberately a plain function over {@link PackMeta}: bundle membership is
 * declared per namespace in {@code pack.yml} rather than in a central list, so
 * that adding a pack to a bundle is one line in the folder you just installed
 * and never an edit to a file two directories away.
 *
 * <p>Everything comes out sorted, both the bundles and the namespaces inside
 * them, because this ordering reaches the zip and therefore the hash.
 */
public final class Bundles {

    private Bundles() {
    }

    /**
     * The namespaces that are not in {@code shared}, the bundle the others are
     * stacked on; empty when {@code shared} is, which is nothing being stacked.
     *
     * <p>For everything that hands out numbers. The shared bundle is built by
     * every server of a network beside extras of its own, and has to come out
     * the same file on each, so what is not in it is numbered apart from it:
     * from the other end, or in a range of its own.
     */
    public static Set<String> extras(Collection<PackMeta> packs, String shared) {
        Set<String> extras = new HashSet<>();
        if (packs != null && shared != null && !shared.isEmpty()) {
            for (PackMeta pack : packs) {
                if (!pack.bundles().contains(shared)) {
                    extras.add(pack.namespace());
                }
            }
        }
        return Set.copyOf(extras);
    }

    /** Groups packs by the bundles they declared. */
    public static List<Bundle> resolve(Collection<PackMeta> packs) {
        return resolve(packs, List.of());
    }

    /**
     * As above, with the bundles players can hold together first, in the order
     * they stack. The rest follow alphabetically, as everything does without one.
     */
    public static List<Bundle> resolve(Collection<PackMeta> packs, List<String> stackOrder) {
        Map<String, TreeSet<String>> byBundle = new TreeMap<>();
        if (packs != null) {
            for (PackMeta pack : packs) {
                for (String bundle : pack.bundles()) {
                    byBundle.computeIfAbsent(bundle, key -> new TreeSet<>()).add(pack.namespace());
                }
            }
        }
        List<Bundle> resolved = new ArrayList<>(byBundle.size());
        for (Map.Entry<String, TreeSet<String>> entry : byBundle.entrySet()) {
            resolved.add(Bundle.of(entry.getKey(), List.copyOf(entry.getValue())));
        }
        // Stable, so what the order does not name stays as sorted.
        resolved.sort(Comparator.comparingInt(bundle -> {
            int at = stackOrder.indexOf(bundle.name());
            return at < 0 ? Integer.MAX_VALUE : at;
        }));
        return List.copyOf(resolved);
    }
}
