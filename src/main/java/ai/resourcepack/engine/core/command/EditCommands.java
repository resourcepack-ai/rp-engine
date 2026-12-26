package ai.resourcepack.engine.core.command;

import ai.resourcepack.engine.api.ContentEntry;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.ContentKind;
import ai.resourcepack.engine.api.ContentRegistry;
import ai.resourcepack.engine.api.Dialogs;
import ai.resourcepack.engine.api.ItemInfo;
import ai.resourcepack.engine.api.Items;
import ai.resourcepack.engine.api.VehicleInfo;
import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.edit.EditSessions;
import ai.resourcepack.engine.core.vehicle.VehicleRuntime;

import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Editing content in a browser: {@code /rp edit <id>}.
 *
 * <p><strong>One argument, and it works out which editor.</strong> That is not
 * a convenience layered over three commands — it is what the id scheme already
 * guarantees: an id is unique across the whole registry, so
 * {@code mypack:chair} is exactly one thing and asking somebody to also say
 * what kind of thing it is asks them to repeat something the server already
 * knows.
 *
 * <p>The one place a kind maps to two editors is an item, and it is not a
 * choice: an item with a {@code model:} is a 3D model whose art is edited from
 * inside the model editor's paint mode, and an item without one is a flat
 * sprite that has nothing but a texture. So each has exactly one door.
 *
 * <p>A kind with no editor is answered by name — "that is a sound" — rather
 * than by a list of what does work. Somebody who typed a sound id knows what a
 * sound is; what they need is to be told this cannot open one.
 *
 * <p>The command does almost nothing itself. Resolving the files and talking to
 * the editor both happen off the main thread inside {@link EditSessions}, which
 * is why every branch here ends by handing over rather than by answering: the
 * reply arrives when the link does.
 */
public final class EditCommands implements Area {

    private final EditSessions sessions;
    private final ContentRegistry registry;
    private final Items items;
    private final VehicleRuntime vehicles;
    private final Dialogs dialogs;
    private final boolean enabled;
    private final String studioUrl;
    /** The Studio pack this server publishes, by its slug, or null when it publishes none. */
    private final java.util.function.Supplier<String> publishedPack;

    public EditCommands(EditSessions sessions, ContentRegistry registry, Items items,
                        VehicleRuntime vehicles, Dialogs dialogs, boolean enabled, String studioUrl,
                        java.util.function.Supplier<String> publishedPack) {
        this.sessions = sessions;
        this.registry = registry;
        this.items = items;
        this.vehicles = vehicles;
        this.dialogs = dialogs;
        this.enabled = enabled;
        this.studioUrl = studioUrl.endsWith("/") ? studioUrl.substring(0, studioUrl.length() - 1) : studioUrl;
        this.publishedPack = publishedPack;
    }

    @Override
    public String title() {
        return Messages.get("help.titles.editing");
    }

    @Override
    public List<Help> help() {
        return List.of(
                Help.of("edit", "<id>", Messages.get("help.editor.open-it-in-the-editor")),
                Help.of("edit", "close", Messages.get("help.editor.end-the-editor-links-you")));
    }

    @Override
    public List<String> signatures() {
        // Three commands over two lines of help: `edit` on its own lists what
        // is open, and the default derivation cannot see a command that is
        // only a verb. See Area#signatures.
        return List.of("edit", "edit <id>", "edit close");
    }

    @Override
    public boolean run(CommandSender sender, String sub, String[] args) {
        if (!enabled) {
            Reply.error(sender, Messages.get("commands.editor.editing-in-a-browser-is"));
            return true;
        }
        if (args.length < 2) {
            return list(sender);
        }

        String raw = args[1];
        // `close` can never be an id — ContentId refuses anything without a
        // colon — so there is nothing to disambiguate here.
        if (raw.equalsIgnoreCase("close")) {
            int closed = sessions.close(sender);
            Reply.to(sender, closed == 0
                    ? Messages.get("commands.editor.you-have-no-editor-links")
                    : Messages.get("commands.editor.closed-editor-link", "count", closed));
            return true;
        }

        Optional<ContentId> id = ContentId.parse(raw);
        if (id.isEmpty()) {
            Reply.error(sender, Messages.get("commands.editor.not-a-namespace-id", "value", raw));
            return true;
        }
        if (id.get().namespace().equals("studio")) {
            return studio(sender, id.get());
        }
        Optional<ContentEntry> entry = registry.entry(id.get());
        if (entry.isEmpty()) {
            Reply.error(sender, Messages.get("commands.editor.nothing-on-this-server-is", "id", id.get()));
            return true;
        }
        return open(sender, id.get(), entry.get().kind());
    }

    @Override
    public List<String> complete(CommandSender sender, String sub, String[] args) {
        if (args.length != 2) {
            return List.of();
        }
        // Only what this can actually open. Completing an id that is about to
        // be refused is worse than completing nothing: it reads as an offer.
        List<ContentId> editable = new ArrayList<>(items.ids());
        editable.addAll(vehicles.ids());
        // A Studio pack's dialogs are changed in Studio (see #studio).
        dialogs.ids().stream().filter(id -> !id.namespace().equals("studio")).forEach(editable::add);
        List<String> options = new ArrayList<>(Completions.matchingIds(args[1], editable));
        options.addAll(Completions.matching(args[1], "close"));
        return options;
    }

    private boolean list(CommandSender sender) {
        List<String> open = sessions.describeOpen(sender);
        if (open.isEmpty()) {
            Reply.to(sender, Messages.get("commands.editor.nothing-open-rp-edit-id"));
            return true;
        }
        Reply.heading(sender, Messages.get("commands.editor.editor-links"),
                Messages.get("commands.editor.session", "count", open.size()));
        for (String line : open) {
            Reply.row(sender, line, "");
        }
        Reply.note(sender, Messages.get("commands.editor.rp-edit-close-ends-them"));
        return true;
    }

    /** Whichever editor this kind of content belongs in. */
    private boolean open(CommandSender sender, ContentId id, ContentKind kind) {
        switch (kind) {
            case ITEM:
                return item(sender, id);
            case VEHICLE:
                return vehicle(sender, id);
            case DIALOG:
                // Not asked whether it loaded: a dialog that did not is read
                // from its file, and the editor is a way to mend it.
                sessions.editDialog(sender, id);
                Reply.to(sender, Messages.get("commands.editor.opening", "id", id));
                return true;
            default:
                Reply.error(sender, Messages.get("commands.editor.and-there-is-no-editor",
                        "id", id, "article", article(kind)));
                return true;
        }
    }

    private boolean item(CommandSender sender, ContentId id) {
        Optional<ItemInfo> info = items.info(id);
        if (info.isEmpty()) {
            // Registered but unparsed: the definition failed to load. The
            // startup report said why, and the fix is in the file rather than
            // in a browser.
            Reply.error(sender, Messages.get("commands.editor.did-not-load-rp-reload", "id", id));
            return true;
        }
        // A 3D item goes to the model editor, whose paint mode holds the pixel
        // editor anyway; a flat sprite has no model to open, so it goes
        // straight to the pixels. Neither is a preference.
        if (info.get().model().isPresent()) {
            sessions.editModel(sender, info.get());
        } else {
            sessions.editTexture(sender, info.get());
        }
        Reply.to(sender, Messages.get("commands.editor.opening", "id", id));
        return true;
    }

    private boolean vehicle(CommandSender sender, ContentId id) {
        Optional<VehicleInfo> info = vehicles.info(id);
        if (info.isEmpty()) {
            Reply.error(sender, Messages.get("commands.editor.did-not-load-rp-reload", "id", id));
            return true;
        }
        // The bodywork, so the seats can be placed against something. Absent is
        // not an error here: a vehicle whose model is missing still has seats
        // worth moving, and the editor draws an empty scene rather than
        // refusing to open.
        ItemInfo model = info.get().model().flatMap(items::info).orElse(null);
        sessions.editVehicle(sender, info.get(), model);
        Reply.to(sender, Messages.get("commands.editor.opening", "id", id));
        return true;
    }

    /**
     * A {@code studio:} id came from a Studio pack, synced or published, and
     * has no file of its own here to write back to. A published pack's folder
     * in content/ is replaced on every release, so the place to change it is
     * Studio, and publishing again brings the change here.
     */
    private boolean studio(CommandSender sender, ContentId id) {
        String pack = publishedPack.get();
        String url = pack == null ? studioUrl : studioUrl + "/packs/" + pack;
        ai.resourcepack.engine.core.Chat.link(sender, Reply.style().prefix()
                + Messages.get("commands.editor.comes-from-a-studio-pack", "id", id) + " ",
                        Messages.get("commands.editor.in-studio"), url);
        Reply.to(sender, pack == null
                ? Messages.get("commands.editor.then-sync-or-publish-the")
                : Messages.get("commands.editor.then-publish-the-pack-again"));
        return true;
    }

    /** "a sound", "an entity" — for a sentence rather than for a table. */
    private static String article(ContentKind kind) {
        String noun = noun(kind);
        return "aeiou".indexOf(noun.charAt(0)) >= 0
                ? Messages.get("commands.editor.an", "noun", noun)
                : Messages.get("commands.editor.a", "noun", noun);
    }

    private static String noun(ContentKind kind) {
        return kind.name().toLowerCase(Locale.ROOT);
    }
}
