package ai.resourcepack.engine.core.serve;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The chunks a pack is sent to the proxy in are the pack, and stop when it is rebuilt. */
class PackPiecesTest {

    @TempDir
    Path dir;

    private Path pack(int size) throws IOException {
        byte[] bytes = new byte[size];
        new Random(size).nextBytes(bytes);
        return Files.write(dir.resolve("main.zip"), bytes);
    }

    @Test
    void theChunksAreThePack() throws IOException {
        for (int size : new int[]{1, 9, 10, 11, 25, 30}) {
            Path file = pack(size);
            PackPieces pieces = new PackPieces(file, 10);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int i = 0; i < pieces.total(); i++) {
                assertEquals(i, pieces.index());
                out.write(pieces.next());
            }
            assertNull(pieces.next());
            assertArrayEquals(Files.readAllBytes(file), out.toByteArray());
        }
    }

    @Test
    void anEmptyFileIsOneEmptyChunk() throws IOException {
        PackPieces pieces = new PackPieces(pack(0), 10);
        assertEquals(1, pieces.total());
        assertEquals(0, pieces.next().length);
        assertNull(pieces.next());
    }

    @Test
    void aRebuiltPackIsNotFinished() throws IOException {
        Path file = pack(30);
        PackPieces pieces = new PackPieces(file, 10);
        pieces.next();
        Files.setLastModifiedTime(file, FileTime.fromMillis(1_000));
        assertNull(pieces.next());

        PackPieces gone = new PackPieces(file, 10);
        gone.next();
        Files.delete(file);
        assertNull(gone.next());
    }
}
