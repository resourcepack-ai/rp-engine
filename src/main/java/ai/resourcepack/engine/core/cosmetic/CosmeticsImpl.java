package ai.resourcepack.engine.core.cosmetic;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.CosmeticInfo;

import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The API's view of {@link Cosmetics}. */
public final class CosmeticsImpl implements ai.resourcepack.engine.api.Cosmetics {

    private final Cosmetics cosmetics;
    private final boolean available;

    public CosmeticsImpl(Cosmetics cosmetics, boolean available) {
        this.cosmetics = cosmetics;
        this.available = available;
    }

    @Override
    public boolean available() {
        return available && cosmetics != null;
    }

    @Override
    public List<ContentId> ids() {
        List<ContentId> ids = new ArrayList<>();
        if (cosmetics != null) {
            for (String id : cosmetics.all().keySet()) {
                ContentId.parse(id).ifPresent(ids::add);
            }
        }
        return ids;
    }

    @Override
    public Optional<CosmeticInfo> info(ContentId id) {
        Cosmetic cosmetic = find(id);
        return cosmetic == null ? Optional.empty()
                : Optional.of(new CosmeticInfo(id, cosmetic.name(), cosmetic.slot()));
    }

    @Override
    public boolean wear(Player player, ContentId id) {
        Cosmetic cosmetic = find(id);
        if (player == null || cosmetic == null || !available()) {
            return false;
        }
        cosmetics.wear(player, cosmetic);
        return true;
    }

    @Override
    public Optional<ContentId> remove(Player player, String slot) {
        if (player == null || slot == null || cosmetics == null) {
            return Optional.empty();
        }
        String gone = cosmetics.remove(player, slot);
        return gone == null ? Optional.empty() : ContentId.parse(gone);
    }

    @Override
    public List<ContentId> clear(Player player) {
        List<ContentId> gone = new ArrayList<>();
        if (player != null && cosmetics != null) {
            for (String id : cosmetics.clear(player)) {
                ContentId.parse(id).ifPresent(gone::add);
            }
        }
        return gone;
    }

    @Override
    public Map<String, ContentId> wearing(Player player) {
        Map<String, ContentId> on = new LinkedHashMap<>();
        if (player != null && cosmetics != null) {
            cosmetics.worn(player).forEach((slot, id) -> ContentId.parse(id).ifPresent(c -> on.put(slot, c)));
        }
        return on;
    }

    @Override
    public boolean mayWear(Player player, ContentId id) {
        Cosmetic cosmetic = find(id);
        return player != null && cosmetic != null && Cosmetics.mayWear(player, cosmetic);
    }

    private Cosmetic find(ContentId id) {
        return id == null || cosmetics == null ? null : cosmetics.find(id.toString());
    }
}
