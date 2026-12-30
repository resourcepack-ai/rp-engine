package ai.resourcepack.engine.core.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ai.resourcepack.engine.api.BuiltPack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A pack is served by the hash it was built with, and the game refuses one
 * whose bytes come to another: every answer here has to be the file's own.
 */
class MergedPacksTest {

    @TempDir
    Path folder;

    private final MergedPacks packs = new MergedPacks();
    private final AtomicInteger merges = new AtomicInteger();

    private Optional<BuiltPack> write(Path out, String words) {
        merges.incrementAndGet();
        try {
            DeterministicZip zip = new DeterministicZip();
            zip.add("assets/words.txt", words.getBytes(StandardCharsets.UTF_8));
            String sha1 = zip.writeTo(out);
            return Optional.of(BuiltPack.of("main", out, sha1, Files.size(out), zip.size()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String hashOf(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(Files.readAllBytes(file)));
    }

    @Test
    void anEditUndoneIsServedAsWhatIsInTheFile() throws Exception {
        Path out = folder.resolve("main.zip");
        BuiltPack first = packs.get("first", out, () -> write(out, "first")).orElseThrow();
        packs.get("second", out, () -> write(out, "second"));

        BuiltPack again = packs.get("first", out, () -> write(out, "first")).orElseThrow();

        assertEquals(first.sha1(), again.sha1());
        assertEquals(again.sha1(), hashOf(again.file()));
    }

    @Test
    void theSameLookIsNotMergedTwice() {
        Path out = folder.resolve("main.zip");
        BuiltPack first = packs.get("first", out, () -> write(out, "first")).orElseThrow();
        Path other = folder.resolve("push.zip");
        packs.get("push", other, () -> write(other, "push"));

        assertSame(first, packs.get("first", out, () -> write(out, "first")).orElseThrow());
        assertEquals(2, merges.get());
    }

    @Test
    void nothingToMergeIsRememberedToo() {
        Path out = folder.resolve("main.zip");
        AtomicInteger asked = new AtomicInteger();
        for (int i = 0; i < 2; i++) {
            assertTrue(packs.get("plain", out, () -> {
                asked.incrementAndGet();
                return Optional.empty();
            }).isEmpty());
        }
        assertEquals(1, asked.get());
    }

    @Test
    void writingAPackLeavesOnlyThePack() throws Exception {
        Path out = folder.resolve("main.zip");
        write(out, "first");
        write(out, "second");
        try (var files = Files.list(folder)) {
            assertEquals(java.util.List.of(out), files.toList());
        }
    }
}
