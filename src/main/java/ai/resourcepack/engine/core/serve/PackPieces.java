package ai.resourcepack.engine.core.serve;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

/**
 * A built pack read a chunk at a time, for {@link ProxyBridge} to send over a
 * few seconds rather than all at once.
 *
 * <p>The file is opened for each chunk and closed again. A rebuild writes over
 * it, which on Windows it could not do while this held it open; and once one
 * has, the rest of it belongs to another pack, so {@link #next} stops there.
 */
final class PackPieces {

    private final Path file;
    private final int chunkSize;
    private final long size;
    private final FileTime written;
    private final int total;
    private int next;

    PackPieces(Path file, int chunkSize) throws IOException {
        this.file = file;
        this.chunkSize = chunkSize;
        this.size = Files.size(file);
        this.written = Files.getLastModifiedTime(file);
        this.total = (int) Math.max(1, (size + chunkSize - 1) / chunkSize);
    }

    /** How many chunks the whole pack is. */
    int total() {
        return total;
    }

    /** The number of the chunk {@link #next} reads, which is {@link #total} once they are all read. */
    int index() {
        return next;
    }

    /** The next chunk's bytes, or null when there are no more or the file has been written over. */
    byte[] next() throws IOException {
        if (next >= total || !unchanged()) {
            return null;
        }
        long from = (long) next * chunkSize;
        byte[] bytes = new byte[(int) Math.min(chunkSize, size - from)];
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            in.seek(from);
            in.readFully(bytes);
        }
        next++;
        return bytes;
    }

    private boolean unchanged() throws IOException {
        return Files.isRegularFile(file) && Files.size(file) == size && Files.getLastModifiedTime(file).equals(written);
    }
}
