package ai.resourcepack.engine.core.armor3d;

import ai.resourcepack.engine.core.distribution.ProtocolResolver;

import org.bukkit.entity.Player;

import java.util.function.ToIntFunction;

/**
 * Which protocol a player's CLIENT speaks.
 *
 * <p>ViaVersion's answer where it is installed — it is the only thing that
 * knows, because a translated connection looks like the server's own version
 * to everything else — and the server's own protocol otherwise, since without
 * Via nobody can be on anything else.
 *
 * <p>That last number is {@link ProtocolResolver#serverProtocol()}. Before 0.2.85 only
 * Paper was asked, so on Spigot every player was read as a client that draws
 * nothing itself, and a 26.x player whose shaders drew a set ALSO got its
 * displays: a second suit, trailing the first.
 *
 * <p>-1 where neither answers (Spigot before 26.1, whose names are
 * obfuscated), which {@link Armor3dSet#drawnBy} reads as "draws nothing
 * itself" and so shows the displays. That is right there: no version before
 * 26.1 has a shader port.
 */
public final class ClientProtocols {

    private ClientProtocols() {
    }

    public static ToIntFunction<Player> forServer(ProtocolResolver via) {
        int server = via.serverProtocol();
        return player -> {
            int theirs = via.protocolOf(player);
            return theirs > 0 ? theirs : server;
        };
    }
}
