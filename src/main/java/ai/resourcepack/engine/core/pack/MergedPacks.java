package ai.resourcepack.engine.core.pack;

import ai.resourcepack.engine.api.BuiltPack;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * The merged packs already written, so one is not merged again on every look.
 *
 * <p>Every merge of a bundle is written to the same file, so a remembered pack
 * is only good until the next one lands there. It used to be remembered past
 * that: an edit, a reload, the edit undone and another reload answered with
 * the first pack, whose file by then held the second. Players were sent one
 * pack's hash and the other's bytes, which the game refuses, and only somebody
 * who still had the first one cached saw anything but black and pink.
 *
 * <p>Free of Bukkit, so that can be tested.
 */
final class MergedPacks {

    /** Kept at most: a merge per Studio push is a key of its own. */
    private static final int MOST = 256;

    /** By what was merged with what; an empty answer is "merging changed nothing". */
    private final Map<String, Optional<BuiltPack>> done = new ConcurrentHashMap<>();

    /**
     * The pack {@code key} came out as, merging it now if that is not known or
     * its file is no longer the one that was written.
     *
     * @param out   the file {@code merge} writes
     * @param merge does it, and answers empty when there was nothing to merge
     */
    Optional<BuiltPack> get(String key, Path out, Supplier<Optional<BuiltPack>> merge) {
        Optional<BuiltPack> known = done.get(key);
        if (known != null && (known.isEmpty() || Files.isRegularFile(known.get().file()))) {
            return known;
        }
        if (done.size() > MOST) {
            done.clear();
        }
        // Before the write, so nothing can be answered from a file being replaced.
        done.values().removeIf(other -> other.isPresent() && other.get().file().equals(out));
        Optional<BuiltPack> fresh = merge.get();
        done.put(key, fresh);
        return fresh;
    }

    /** Forgets all of it: the packs these were merged with have changed. */
    void clear() {
        done.clear();
    }
}
