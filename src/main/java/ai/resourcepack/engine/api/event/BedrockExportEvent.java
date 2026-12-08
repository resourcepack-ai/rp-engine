package ai.resourcepack.engine.api.event;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.nio.file.Path;
import java.util.Optional;

/**
 * RP Engine has written its Bedrock export: the {@code .mcpack} and the Geyser
 * item mappings, for a Geyser on the proxy ({@code bedrock-export} in
 * config.yml). Fired after every build while the export is on, whether or not
 * anything changed, so a plugin that copies the files elsewhere, or tells the
 * proxy to restart, can check {@link #changed()} and do nothing otherwise.
 *
 * <p>Not cancellable: the files are already written. Fired on the main thread
 * (the global region on Folia).
 */
public final class BedrockExportEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Path pack;
    private final Path mappings;
    private final String version;
    private final boolean packChanged;
    private final boolean mappingsChanged;

    public BedrockExportEvent(Path pack, Path mappings, String version, boolean packChanged, boolean mappingsChanged) {
        this.pack = pack;
        this.mappings = mappings;
        this.version = version;
        this.packChanged = packChanged;
        this.mappingsChanged = mappingsChanged;
    }

    /** The {@code .mcpack}, or empty when there was nothing for Bedrock and any earlier one was removed. */
    public Optional<Path> pack() {
        return Optional.ofNullable(pack);
    }

    /** The Geyser item mappings, or empty when no item needed one and any earlier file was removed. */
    public Optional<Path> mappings() {
        return Optional.ofNullable(mappings);
    }

    /** The pack's version as {@code 1.x.y}, one higher each time its contents change; empty with no pack. */
    public Optional<String> version() {
        return Optional.ofNullable(version);
    }

    /** Whether the pack file was written, removed or replaced by this build. */
    public boolean packChanged() {
        return packChanged;
    }

    /**
     * Whether the item mappings were written, removed or replaced by this
     * build. Geyser reads item mappings only when it starts, so this is the one
     * that means a restart.
     */
    public boolean mappingsChanged() {
        return mappingsChanged;
    }

    /** Whether either file changed. */
    public boolean changed() {
        return packChanged || mappingsChanged;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
