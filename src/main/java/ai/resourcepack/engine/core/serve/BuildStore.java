package ai.resourcepack.engine.core.serve;

import ai.resourcepack.engine.api.BuiltPack;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

/**
 * Holds on to the exact file behind each link players are sent.
 *
 * <p>A build writes over the zip the last one wrote, and that file was also
 * what was being uploaded and downloaded: a reload in the middle of either
 * handed out the new bytes under the old build's hash, which a client throws
 * away, or uploaded them under it, which the pack host refuses. So what is
 * served is a second name for the same file, which a new build replacing the
 * first name leaves alone.
 */
final class BuildStore {

    private final Path folder;

    BuildStore(Path folder) {
        this.folder = folder;
        // Nobody is downloading anything from a server that is starting.
        try (DirectoryStream<Path> old = Files.newDirectoryStream(folder, "*.zip")) {
            for (Path file : old) {
                drop(file);
            }
        } catch (IOException ignored) {
            // Not there yet, which is the first run.
        }
    }

    /** {@code pack}'s file under a name of its own, or null when the disk would not have it. */
    Path keep(BuiltPack pack) {
        if (pack.file() == null) {
            return null;
        }
        Path target = folder.resolve(pack.bundle().replaceAll("[^A-Za-z0-9._-]", "_") + "-" + pack.sha1() + ".zip");
        try {
            if (Files.isRegularFile(target) && Files.size(target) == pack.size()) {
                return target;
            }
            Files.createDirectories(folder);
            // Windows will not replace a file while any name of it is being
            // read, so there it is a copy; everywhere else a link costs nothing.
            if (!windows()) {
                try {
                    Files.deleteIfExists(target);
                    Files.createLink(target, pack.file());
                    return target;
                } catch (IOException | UnsupportedOperationException | SecurityException e) {
                    // A disk with no links: a copy, then.
                }
            }
            Files.copy(pack.file(), target, StandardCopyOption.REPLACE_EXISTING);
            return target;
        } catch (IOException e) {
            return null;
        }
    }

    /** Whether {@code file} is one of these, rather than where a build was written. */
    boolean holds(Path file) {
        return file != null && folder.equals(file.getParent());
    }

    void drop(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // Still being read; the next start clears it.
        }
    }

    private static boolean windows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }
}
