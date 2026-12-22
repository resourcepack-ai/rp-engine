package ai.resourcepack.engine.core.pack;

import ai.resourcepack.engine.api.Bundle;
import ai.resourcepack.engine.api.LoadReport;

/**
 * Something that writes generated files into a bundle being built.
 *
 * <p>The seam that keeps {@link PackBuilder} from knowing what an item is. The
 * builder routes files a human put on disk; a contributor writes the files
 * nobody should have to write by hand — an item's model JSON, a font provider,
 * a rig's geometry. One per kind, as each kind arrives.
 *
 * <p>Contributors run <strong>after</strong> the pack's own assets are copied,
 * which is what lets one ask whether a texture it is about to point at was
 * actually shipped.
 */
public interface PackContributor {

    /** Writes whatever this kind needs into {@code into}. */
    void contribute(Bundle bundle, LoadReport loaded, Contribution into);

    /** What a contributor is allowed to do to a bundle. */
    interface Contribution {

        /** Adds a generated file at {@code zipPath}. */
        void add(String zipPath, byte[] content);

        /** Whether something is already at {@code zipPath}. */
        boolean has(String zipPath);

        /**
         * What is already at {@code zipPath} in the bundle being built.
         *
         * <p>For a file that has to be served at a second path: worn armour
         * art drawn somewhere a pack keeps it, which the game will only read
         * from the equipment folder. Empty when nothing is there.
         */
        default java.util.Optional<byte[]> read(String zipPath) {
            return java.util.Optional.empty();
        }

        /**
         * Reads a file out of a pack's folder on disk, relative to the pack.
         *
         * <p>For source a contributor consumes but the client never sees: a
         * Blockbench model that becomes vanilla model JSON, an audio file that
         * gets transcoded. Shipping the source alongside the output would make
         * every player download both.
         */
        java.util.Optional<byte[]> source(String namespace, String relativePath);

        /**
         * Drops a file that was copied in but should not ship.
         *
         * <p>How source stops being shipped: a contributor that consumed
         * {@code assets/mypack/models/chair.json} and wrote a converted model
         * from it says so, and the original goes. Only what was actually
         * consumed — a model nobody referenced stays, because it is probably a
         * shared parent that something else inherits from.
         */
        void drop(String zipPath);

        /**
         * Declares a version overlay: {@code directory} at the zip's root is
         * read only by clients of resource pack formats {@code minFormat} to
         * {@code maxFormat}. The files are {@link #add}ed under it as usual.
         * Declaring the same directory twice declares it once.
         *
         * <p>For what must not reach other versions at all: a core shader
         * written against one renderer, which a client of another would fail
         * to compile, refusing the whole pack.
         */
        default void overlay(String directory, int minFormat, int maxFormat) {
        }

        /**
         * The bundles a player can be holding UNDER this one, bottom first.
         *
         * <p>For a file the game takes whole from the topmost pack that has
         * it: a vanilla block's states, a vanilla item's model, the text
         * shader. Two stacked bundles that each write only their own content
         * into one would leave everything of the lower one's undrawn, so a
         * bundle that writes such a file writes theirs into it too. Never the
         * other way up: a bundle does not change because another is stacked on
         * it, which is what lets servers with different extras share it.
         *
         * <p>Empty for a bundle nothing is stacked with, which is nearly all.
         */
        default java.util.List<Bundle> below() {
            return java.util.List.of();
        }

        /** Whether {@code namespace} is in a bundle under this one ({@link #below}). */
        default boolean isBelow(String namespace) {
            for (Bundle bundle : below()) {
                if (bundle.namespaces().contains(namespace)) {
                    return true;
                }
            }
            return false;
        }

        /** Reports a problem against a file in the content folder. */
        void warn(String origin, String where, String message);

        /** Reports something that was skipped. */
        void error(String origin, String where, String message);
    }
}
