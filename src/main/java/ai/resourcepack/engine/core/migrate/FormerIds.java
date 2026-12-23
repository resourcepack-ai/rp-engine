package ai.resourcepack.engine.core.migrate;

import ai.resourcepack.engine.api.ContentId;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What another plugin called the items this server now loads as its own.
 *
 * <p>Filled while a content folder is read, because that is the only moment
 * both names are known: an ItemsAdder id is the namespace its file declares,
 * which need not be the folder it was dropped in, and a Nexo or Oraxen id has
 * no namespace at all.
 */
public final class FormerIds {

    /** The plugins whose items are recognised, by the name Bukkit knows them by. */
    public enum Origin {
        ITEMS_ADDER("ItemsAdder"),
        NEXO("Nexo"),
        ORAXEN("Oraxen");

        private final String plugin;

        Origin(String plugin) {
            this.plugin = plugin;
        }

        /** The plugin's name, for asking whether it is still running here. */
        public String plugin() {
            return plugin;
        }
    }

    private final Map<String, ContentId> itemsAdder = new HashMap<>();
    /** Nexo and Oraxen write one format, and their ids name one item in either. */
    private final Map<String, ContentId> nexoOraxen = new HashMap<>();
    /** Bare ids two packs both use. Which one an old item was cannot be told, so neither is guessed. */
    private final Set<String> ambiguous = new HashSet<>();

    /** An item read from an ItemsAdder file that declares {@code namespace}. */
    public void itemsAdder(String namespace, ContentId id) {
        itemsAdder.putIfAbsent(namespace + ":" + id.path(), id);
    }

    /** An item read from a Nexo or Oraxen file. */
    public void nexoOraxen(ContentId id) {
        ContentId before = nexoOraxen.putIfAbsent(id.path(), id);
        if (before != null && !before.equals(id)) {
            ambiguous.add(id.path());
        }
    }

    /** Whether any item came from a file of {@code origin}'s. */
    public boolean any(Origin origin) {
        return origin == Origin.ITEMS_ADDER ? !itemsAdder.isEmpty() : !nexoOraxen.isEmpty();
    }

    /** What {@code old} is called here, if this server loaded it from that plugin's files. */
    public Optional<ContentId> find(Origin origin, String old) {
        if (origin == Origin.ITEMS_ADDER) {
            return Optional.ofNullable(itemsAdder.get(old));
        }
        return ambiguous.contains(old) ? Optional.empty() : Optional.ofNullable(nexoOraxen.get(old));
    }
}
