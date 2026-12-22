package ai.resourcepack.engine.core.distribution;

import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.version.Compatibility;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Which Minecraft version a connecting player is really on.
 *
 * <p>The key fact this class is built around: <b>a plain Spigot or Paper
 * server only accepts clients of its own version</b>. Multi-version is not
 * something a server does by default, it is something ViaVersion does. So
 * there are exactly two cases, and the second is the common one:
 *
 * <ul>
 *   <li><b>ViaVersion present</b> — ask it, per player. It is the only thing
 *       that knows, because by the time the player object exists the protocol
 *       has already been translated to the server's own.</li>
 *   <li><b>ViaVersion absent</b> — everybody is on the server's version, so
 *       there is nothing to resolve.</li>
 * </ul>
 *
 * <p>Via is reached entirely by <b>reflection</b>, for the same reason
 * {@code SkinApplier} reaches Paper that way and {@code PresencePlugin} probes
 * for Geyser before constructing {@code GeyserBridge}: compiling against it
 * would stop this jar loading on the servers that do not have it, which is
 * most of them.
 *
 * <p><b>This class never turns a protocol number into a version name.</b> That
 * table lives in Studio's distribution protocol map and arrives in the
 * manifest, entry by entry. A copy here would be a second table in another
 * language, in a jar that updates whenever a server owner gets round to it —
 * so a new Minecraft release would need every user to upgrade rather than one
 * deploy of ours.
 */
public final class ProtocolResolver {

    /** Via's protocol number for a player, or -1 when Via isn't installed. */
    private final Method getPlayerVersion;
    private final Object viaApi;
    private final String serverVersion;
    private final int serverProtocol;

    public ProtocolResolver(Logger logger) {
        this.serverVersion = readServerVersion();
        this.serverProtocol = readServerProtocol();

        Object api = null;
        Method method = null;
        if (Bukkit.getPluginManager().getPlugin("ViaVersion") != null) {
            try {
                Class<?> via = Class.forName("com.viaversion.viaversion.api.Via");
                api = via.getMethod("getAPI").invoke(null);
                method = api.getClass().getMethod("getPlayerVersion", UUID.class);
                method.setAccessible(true);
            } catch (ReflectiveOperationException | LinkageError e) {
                // A Via too old or too new to have this shape is the same as
                // no Via: everybody is treated as the server's own version,
                // which is what a server without Via genuinely is. Logged
                // because it means cross-version players silently get the
                // wrong answer, and that is worth finding in a log.
                logger.warning(Messages.get("console.publishing.viaversion-is-installed-but-its",
                        "error", e, "server-version", this.serverVersion));
                api = null;
                method = null;
            }
        }
        this.viaApi = api;
        this.getPlayerVersion = method;
    }

    public boolean hasVia() {
        return getPlayerVersion != null;
    }

    /** The server's own version string, e.g. {@code 1.21.8}. */
    public String serverVersion() {
        return serverVersion;
    }

    /**
     * The server's own protocol number, or -1 where nothing says (Spigot
     * before 26.1, whose names are obfuscated).
     *
     * <p>Without Via this is every player's protocol, and it is the better
     * key into the manifest than {@link #serverVersion()}: Studio names one
     * build for a run of releases ("26.4" serves 26.4.1 too, "1.21.9" serves
     * 1.21.10), so a server on the second release of a run found no entry by
     * name and served nobody, while the protocol list the manifest carries
     * names every release the build is for.
     */
    public int serverProtocol() {
        return serverProtocol;
    }

    /**
     * The player's protocol number, or -1 when we have no better answer than
     * "the server's version", which the caller resolves by name instead.
     */
    public int protocolOf(Player player) {
        if (getPlayerVersion == null) {
            return -1;
        }
        try {
            Object result = getPlayerVersion.invoke(viaApi, player.getUniqueId());
            return result instanceof Integer ? (Integer) result : -1;
        } catch (ReflectiveOperationException | LinkageError e) {
            return -1;
        }
    }

    /**
     * Delegated so the version the engine gates features on and the version it
     * reports to studio's distribution manifest are one answer. They were the
     * same two lines in two files before the engine had features to gate.
     */
    private static String readServerVersion() {
        return Compatibility.readServerVersion();
    }

    /**
     * Paper's {@code UnsafeValues#getProtocolVersion}, else on Spigot, which
     * has no API for it, the game's own {@code SharedConstants}: from 26.1 the
     * game ships unobfuscated, so it is there by that name. Both reflective,
     * because neither is on every server this engine runs on.
     */
    private static int readServerProtocol() {
        try {
            Object unsafe = Bukkit.getUnsafe();
            Method method = unsafe.getClass().getMethod("getProtocolVersion");
            int paper = positive(method.invoke(unsafe));
            if (paper > 0) {
                return paper;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            // Not Paper: ask the game.
        }
        try {
            Class<?> constants = Class.forName("net.minecraft.SharedConstants");
            return positive(constants.getMethod("getProtocolVersion").invoke(null));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return -1;
        }
    }

    private static int positive(Object result) {
        return result instanceof Integer && (Integer) result > 0 ? (Integer) result : -1;
    }
}
