package ai.resourcepack.engine.core.serve;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PackClearsTest {

    /** Named and shaped as the game's. */
    private static final class ClientboundResourcePackPopPacket {
        private final Optional<UUID> id;

        ClientboundResourcePackPopPacket(Optional<UUID> id) {
            this.id = id;
        }
    }

    private static final class ClientboundResourcePackPushPacket {
        private final UUID id;

        ClientboundResourcePackPushPacket(UUID id) {
            this.id = id;
        }
    }

    private static final UUID OURS = UUID.randomUUID();

    private final AtomicInteger cleared = new AtomicInteger();
    private final EmbeddedChannel channel = new EmbeddedChannel(new PackClears.Watch(OURS::equals, at -> cleared.incrementAndGet()));

    private int after(Object... packets) throws InterruptedException {
        for (Object packet : packets) {
            channel.writeOutbound(packet);
        }
        Thread.sleep(PackClears.Watch.BREATH_MILLIS + 50);
        channel.runScheduledPendingTasks();
        assertEquals(packets.length, channel.outboundMessages().size(), "everything still goes out");
        return cleared.get();
    }

    @Test
    void everyPackTakenOffIsNoticedOnce() throws Exception {
        assertEquals(1, after(new ClientboundResourcePackPopPacket(Optional.empty()),
                new ClientboundResourcePackPopPacket(Optional.empty())));
    }

    @Test
    void onePackTakenOffIsNot() throws Exception {
        assertEquals(0, after(new ClientboundResourcePackPopPacket(Optional.of(UUID.randomUUID()))));
    }

    @Test
    void neitherIsOneReplacedByAnother() throws Exception {
        assertEquals(0, after(new ClientboundResourcePackPopPacket(Optional.empty()),
                new ClientboundResourcePackPushPacket(UUID.randomUUID())));
    }

    @Test
    void oneOfOursPuttingItsOwnBackIsNotTheReason() throws Exception {
        assertEquals(1, after(new ClientboundResourcePackPopPacket(Optional.empty()),
                new ClientboundResourcePackPushPacket(OURS)));
    }
}
