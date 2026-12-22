package ai.resourcepack.engine.core.textfx;

import ai.resourcepack.engine.api.Bundle;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.pack.PackContributor;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Writes the text shader that draws a bundle's text effects.
 *
 * <p>One shader per version group, as Studio ships it: the group this server's
 * own version is in goes in the pack's base, which is what a client too old
 * for overlays reads (and in its overlay too, see below), and every other group
 * in an overlay of its own that only clients of those formats load. A core shader written for one renderer does
 * not compile on another, and one that does not compile drops the whole pack,
 * so no client is ever handed a group that is not its own.
 *
 * <p>A bundle carries the effects of the namespaces in it, and nothing at all
 * when it has none, so a server that never writes {@code text-effects/} ships
 * exactly the pack it always did.
 */
public final class TextEffectAssets implements PackContributor {

    private static final String SHADERS = "assets/minecraft/shaders/";

    private final Map<ContentId, TextEffectDefinitions.Authored> effects;
    private final Map<ContentId, Integer> indices;
    private final int packFormat;

    /**
     * @param indices    each effect's index, from {@link TextEffectIds}; an effect without one is not shipped
     * @param packFormat this server's resource pack format, which decides the base
     */
    public TextEffectAssets(Map<ContentId, TextEffectDefinitions.Authored> effects, Map<ContentId, Integer> indices,
                            int packFormat) {
        this.effects = effects;
        this.indices = indices;
        this.packFormat = packFormat;
    }

    @Override
    public void contribute(Bundle bundle, LoadReport loaded, Contribution into) {
        List<TextEffectShaders.Effect> mine = new ArrayList<>();
        boolean ours = false;
        for (TextEffectDefinitions.Authored effect : effects.values()) {
            Integer index = indices.get(effect.id());
            boolean here = bundle.namespaces().contains(effect.id().namespace());
            // One text shader runs, the topmost pack's, so the effects of the
            // bundles under this one are drawn by this one's too.
            if (index != null && (here || into.isBelow(effect.id().namespace()))) {
                ours |= here;
                mine.add(new TextEffectShaders.Effect(effect.id().toString(), index, effect.glsl(), effect.pad()));
            }
        }
        if (!ours) {
            return;
        }
        TextEffectShaders shaders = TextEffectShaders.get();
        boolean based = false;
        for (TextEffectShaders.Group group : shaders.groups()) {
            boolean base = !based && group.covers(packFormat);
            String root = base ? "" : group.directory() + "/";
            Map<String, String> files = shaders.files(group, mine);
            if (base && files.keySet().stream().anyMatch(file -> into.has(SHADERS + file))) {
                // The pack's own files already replace the text shader (an
                // imported pack that brought one, say). Ours would overwrite
                // theirs, so theirs stays and this version gets an overlay,
                // which a client of it reads over the base.
                boolean overlays = packFormat >= ai.resourcepack.engine.core.pack.PackBuilder.FIRST_OVERLAY_FORMAT;
                // A shader that carries merge markers (a Studio pack's) is
                // merged with ours once the bundle is built, so both draw and
                // there is nothing to warn about.
                boolean merges = overlays && files.keySet().stream()
                        .map(file -> into.read(SHADERS + file))
                        .flatMap(java.util.Optional::stream)
                        .allMatch(bytes -> new String(bytes, StandardCharsets.UTF_8).contains("// rpai-merge:"));
                if (!merges) {
                    into.warn(bundle.name(), "text-effects", !overlays
                            ? Messages.get("console.text-effects.this-bundle-already-has-its")
                            : Messages.get("console.text-effects.this-bundle-already-has-its-own"));
                }
                base = false;
                root = group.directory() + "/";
            }
            based |= base;
            // The base group goes in its overlay as well, where clients read
            // overlays: another pack built into this one (pack.merge) can ship
            // a text shader in an overlay of its own for this version, which
            // a client reads over the base. Ours is declared after it and wins,
            // and it is the copy the shader merge then finds as ours.
            boolean both = base && packFormat >= ai.resourcepack.engine.core.pack.PackBuilder.FIRST_OVERLAY_FORMAT;
            for (Map.Entry<String, String> file : files.entrySet()) {
                byte[] bytes = file.getValue().getBytes(StandardCharsets.UTF_8);
                into.add(root + SHADERS + file.getKey(), bytes);
                if (both) {
                    into.add(group.directory() + "/" + SHADERS + file.getKey(), bytes);
                }
            }
            if (!base || both) {
                into.overlay(group.directory(), group.minFormat(), group.maxFormat());
            }
        }
    }
}
