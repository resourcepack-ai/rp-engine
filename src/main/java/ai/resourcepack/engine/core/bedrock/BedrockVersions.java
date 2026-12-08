package ai.resourcepack.engine.core.bedrock;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.IntUnaryOperator;

/**
 * Numbers the Bedrock pack's versions in order: one more each time its
 * contents change, the same while they do not. Kept in a file of its own, so
 * it carries across restarts.
 *
 * <p>The version a Bedrock client goes by only has to differ from the one it
 * has cached for it to download again, so a hash of the contents would do for
 * the client. This is for the people looking after a network, for whom
 * "1.0.14" is newer than "1.0.13" and a hash says nothing.
 */
public final class BedrockVersions implements IntUnaryOperator {

    private final Path file;

    public BedrockVersions(Path file) {
        this.file = file;
    }

    @Override
    public synchronized int applyAsInt(int hash) {
        int counter = 0;
        Integer last = null;
        try {
            if (Files.isRegularFile(file)) {
                String[] parts = Files.readString(file, StandardCharsets.UTF_8).trim().split("\s+");
                if (parts.length == 2) {
                    last = Integer.parseInt(parts[0]);
                    counter = Integer.parseInt(parts[1]);
                }
            }
        } catch (IOException | NumberFormatException e) {
            last = null;
        }
        if (last != null && last == hash && counter > 0) {
            return counter;
        }
        int next = counter + 1;
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(file, hash + " " + next + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            // Not written: the next change gets this number again. Still a
            // different version from the one clients hold, which is what makes
            // them download it.
        }
        return next;
    }
}
