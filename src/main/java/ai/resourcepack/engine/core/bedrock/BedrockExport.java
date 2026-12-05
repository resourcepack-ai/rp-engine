package ai.resourcepack.engine.core.bedrock;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

/**
 * Writes the Bedrock build to folders of the owner's choosing: the
 * {@code .mcpack} for Geyser's {@code packs/} and the item mappings for its
 * {@code custom_mappings/}. For a network whose Geyser is on the proxy, which
 * no plugin on this server can hand anything to.
 *
 * <p>Each file is only rewritten when its bytes change, so a tool watching the
 * folders (or a sync between machines) sees a change only when there is one,
 * and a build with nothing for Bedrock removes what an earlier one wrote.
 */
public final class BedrockExport {

    private BedrockExport() {
    }

    /** What was written: the two files, either null when there was nothing to write. */
    public record Written(Path pack, Path mappings) {
    }

    public static Written write(BedrockContent.Result result, Path packsDir, Path mappingsDir, String bundle)
            throws IOException {
        String name = "rpengine-" + (bundle == null || bundle.isEmpty() ? "main" : bundle);
        Path pack = packsDir.resolve(name + ".mcpack");
        Path mappings = mappingsDir.resolve(name + ".json");

        if (result == null || result.empty()) {
            Files.deleteIfExists(pack);
            Files.deleteIfExists(mappings);
            return new Written(null, null);
        }

        Files.createDirectories(packsDir);
        if (!sameBytes(result.file(), pack)) {
            Path temp = packsDir.resolve(name + ".mcpack.tmp");
            Files.copy(result.file(), temp, StandardCopyOption.REPLACE_EXISTING);
            Files.move(temp, pack, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }

        if (result.items().isEmpty()) {
            Files.deleteIfExists(mappings);
            return new Written(pack, null);
        }
        Files.createDirectories(mappingsDir);
        byte[] text = GeyserMappings.json(result.items()).getBytes(StandardCharsets.UTF_8);
        if (!Files.isRegularFile(mappings) || !Arrays.equals(Files.readAllBytes(mappings), text)) {
            Files.write(mappings, text);
        }
        return new Written(pack, mappings);
    }

    private static boolean sameBytes(Path a, Path b) throws IOException {
        return Files.isRegularFile(b) && Files.size(a) == Files.size(b) && Files.mismatch(a, b) == -1;
    }
}
