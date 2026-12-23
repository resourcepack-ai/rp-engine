package ai.resourcepack.engine.core.content;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentSource;
import ai.resourcepack.engine.core.migrate.FormerIds;
import ai.resourcepack.engine.core.migrate.FormerIds.Origin;
import ai.resourcepack.engine.core.registry.ContentRegistryImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** What a load remembers of the names another plugin gave its items. */
class FormerIdsTest {

    @TempDir
    Path content;

    private void write(String path, String text) throws IOException {
        Path file = content.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private FormerIds load() {
        ContentFolderLoader loader = new ContentFolderLoader(new ContentRegistryImpl());
        loader.load(content, ContentSource.AUTHORED);
        return loader.formerIds();
    }

    /** The folder is the namespace here and the config's is on the item, so the two are told apart. */
    @Test
    void anItemsAdderItemIsKnownByTheNamespaceItsFileDeclares() throws IOException {
        write("renamed/gems.yml", """
                info:
                  namespace: gems
                items:
                  ruby:
                    display_name: Ruby
                    resource:
                      material: PAPER
                      generate: false
                      model_path: ruby
                  ruby_ore:
                    display_name: Ruby Ore
                    resource:
                      material: PAPER
                      generate: true
                      textures: [block/ruby_ore.png]
                    specific_properties:
                      block:
                        placed_model:
                          type: REAL_NOTE
                """);
        FormerIds ids = load();
        assertEquals(ContentId.parse("renamed:ruby"), ids.find(Origin.ITEMS_ADDER, "gems:ruby"));
        assertEquals(ContentId.parse("renamed:ruby_ore"), ids.find(Origin.ITEMS_ADDER, "gems:ruby_ore"));
        assertEquals(Optional.empty(), ids.find(Origin.ITEMS_ADDER, "gems:emerald"));
        assertFalse(ids.any(Origin.NEXO));
    }

    @Test
    void aNexoIdTwoPacksShareIsNotGuessedAt() throws IOException {
        String ruby = "ruby:\n  material: PAPER\n  Pack: { model: a:ruby }\n";
        write("one/items.yml", ruby + "topaz:\n  material: PAPER\n  Pack: { model: a:topaz }\n");
        write("two/items.yml", ruby);
        FormerIds ids = load();
        assertEquals(ContentId.parse("one:topaz"), ids.find(Origin.NEXO, "topaz"));
        assertEquals(ContentId.parse("one:topaz"), ids.find(Origin.ORAXEN, "topaz"));
        assertEquals(Optional.empty(), ids.find(Origin.NEXO, "ruby"));
        assertFalse(ids.any(Origin.ITEMS_ADDER));
    }

    @Test
    void aPackOfOursRemembersNothing() throws IOException {
        write("mine/pack.yml", "name: Mine\n");
        write("mine/items/items.yml", "ruby:\n  material: PAPER\n");
        FormerIds ids = load();
        assertFalse(ids.any(Origin.ITEMS_ADDER));
        assertFalse(ids.any(Origin.NEXO));
    }
}
