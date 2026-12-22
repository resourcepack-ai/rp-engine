package ai.resourcepack.engine.core.command;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.TextEffectInfo;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.textfx.ChatTextEffects;
import ai.resourcepack.engine.core.textfx.TextEffectCatalogue;
import ai.resourcepack.engine.core.textfx.TextEffectPresets;
import ai.resourcepack.engine.core.textfx.TextEffectTags;

import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Text effects: {@code effects}, {@code effects presets} and
 * {@code effect <name> [text]}.
 *
 * <p>Every listing draws each effect in itself, because a name and a hex code
 * say nothing about what "seasick" looks like; the line is the preview. It is
 * drawn only for somebody whose pack has the effect, which is also the
 * quickest way to find out whether theirs does.
 */
public final class TextEffectCommands implements Area {

    private final TextEffectCatalogue effects;

    public TextEffectCommands(TextEffectCatalogue effects) {
        this.effects = effects;
    }

    @Override
    public String title() {
        return Messages.get("help.titles.text-effects");
    }

    @Override
    public List<Help> help() {
        return List.of(
                Help.of("effects", Messages.get("help.text-effects.each-text-effect-drawn-in")),
                Help.of("effects", "presets", Messages.get("help.text-effects.ready-made-ones")),
                Help.of("effect", "<name> [text]", Messages.get("help.text-effects.text-in-an-effect")));
    }

    @Override
    public List<String> signatures() {
        return List.of("effects", "effects presets", "effect");
    }

    @Override
    public boolean run(CommandSender sender, String sub, String[] args) {
        if ("effects".equals(sub)) {
            if (args.length >= 2 && "presets".equalsIgnoreCase(args[1])) {
                return presets(sender);
            }
            return list(sender);
        }
        return preview(sender, args);
    }

    private boolean list(CommandSender sender) {
        List<ContentId> ids = effects.ids();
        if (ids.isEmpty()) {
            Reply.to(sender, Messages.get("commands.text-effects.no-text-effects-make-one"));
            return true;
        }
        Reply.heading(sender, Messages.get("commands.text-effects.text-effects"),
                Messages.get("commands.text-effects.effect-write-one-as-fx", "count", ids.size()));
        for (ContentId id : ids) {
            Optional<TextEffectInfo> info = effects.info(id);
            if (info.isEmpty()) {
                continue;
            }
            TextEffectInfo effect = info.get();
            String from = effect.source() == TextEffectInfo.Source.STUDIO ? "Studio"
                    : effect.preset().map(p -> Messages.get("commands.text-effects.preset",
                            "preset", p)).orElse(Messages.get("commands.text-effects.own-code"));
            Reply.row(sender, id.toString(), effect.color() + " · " + from + " · "
                    + TextEffectTags.apply(effect, effect.name()));
        }
        Reply.note(sender, Messages.get("commands.text-effects.in-chat-for-all-or",
                "all", ChatTextEffects.ALL, "prefix", ChatTextEffects.PREFIX));
        return true;
    }

    private boolean presets(CommandSender sender) {
        List<TextEffectPresets.Preset> all = TextEffectPresets.get().all();
        Reply.heading(sender, Messages.get("commands.text-effects.presets"),
                Messages.get("commands.text-effects.preset-use-one-with-preset", "count", all.size()));
        for (TextEffectPresets.Preset preset : all) {
            Reply.row(sender, preset.key(), preset.group() + " · " + preset.blurb());
        }
        return true;
    }

    private boolean preview(CommandSender sender, String[] args) {
        if (args.length < 2) {
            Reply.to(sender, Messages.get("commands.text-effects.rp-effect-name-text-rp"));
            return true;
        }
        Optional<TextEffectInfo> effect = effects.find(args[1]);
        if (effect.isEmpty()) {
            Reply.to(sender, Messages.get("commands.text-effects.no-text-effect-called-rp", "name", args[1]));
            return true;
        }
        String text = args.length > 2 ? String.join(" ", Arrays.copyOfRange(args, 2, args.length)) : effect.get().name();
        // Bare, with no prefix in front: the line is the effect, and a prefix
        // would be drawn in our colours right beside it.
        sender.sendMessage(TextEffectTags.apply(effect.get(), text));
        return true;
    }

    @Override
    public List<String> complete(CommandSender sender, String sub, String[] args) {
        if ("effects".equals(sub) && args.length == 2) {
            return startingWith(List.of("presets"), args[1]);
        }
        if ("effect".equals(sub) && args.length == 2) {
            List<String> names = new ArrayList<>();
            for (ContentId id : effects.ids()) {
                names.add(id.toString());
            }
            return startingWith(names, args[1]);
        }
        return List.of();
    }

    private static List<String> startingWith(List<String> options, String typed) {
        String prefix = typed.toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
}
