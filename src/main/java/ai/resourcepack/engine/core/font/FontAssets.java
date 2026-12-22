package ai.resourcepack.engine.core.font;

import ai.resourcepack.engine.core.Messages;
import ai.resourcepack.engine.core.pack.Images;
import ai.resourcepack.engine.api.Bundle;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.IconInfo;
import ai.resourcepack.engine.api.LoadReport;
import ai.resourcepack.engine.api.OverlayInfo;
import ai.resourcepack.engine.core.pack.PackContributor;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes the one font file that every glyph in a bundle lives in.
 *
 * <p>The game's default font, not one of ours. A font of our own would only
 * render where the server can set the font of a text component, which rules out
 * an item name typed into an anvil, a sign, a scoreboard, and every plugin that
 * writes a plain string. In the default font a glyph works anywhere text does.
 *
 * <p>The cost is that {@code assets/minecraft/font/default.json} is one vanilla
 * file that every pack in a bundle would want to write. Nothing here lets them:
 * it is generated once per bundle from every namespace's icons, screens and HUD
 * overlays at once, so there is nothing to merge and nothing to collide.
 *
 * <p>It also carries the <strong>space provider</strong>, which is what makes a
 * GUI backdrop land over the window instead of after the title text.
 */
public final class FontAssets implements PackContributor {

    static final String DEFAULT_FONT = "assets/minecraft/font/default.json";
    static final String VANILLA_LANG = "assets/minecraft/lang/en_us.json";

    /**
     * Codepoints for negative space, one per power of two.
     *
     * <p>Sits above the glyph range so it can never collide with content, and
     * is powers of two so any shift up to 511 pixels is at most nine
     * characters. A provider per pixel would be 512 entries in a file the
     * client parses on every pack load.
     */
    static final int FIRST_SPACE_CODEPOINT = 0xF900;
    static final int SPACE_STEPS = 10;

    /** The version overlay the faster copy of the default font is written in. */
    static final String FAST_OVERLAY = "rpe_fast_fonts";
    /** The first resource pack format with version overlays (1.20.2); font references are older. */
    static final int FAST_MIN_FORMAT = 18;
    static final int FAST_MAX_FORMAT = 9999;

    private final boolean fast;
    private final boolean shadows;

    public FontAssets() {
        this(false);
    }

    /** @param fast {@code pack.fast-fonts}: also write the default font in the order that loads fast */
    public FontAssets(boolean fast) {
        this(fast, false);
    }

    /** @param shadows whether boss bars on this server draw a shadow under their backgrounds */
    public FontAssets(boolean fast, boolean shadows) {
        this.fast = fast;
        this.shadows = shadows;
    }

    @Override
    public void contribute(Bundle bundle, LoadReport loaded, Contribution into) {
        List<String> providers = new ArrayList<>();

        // The same files the server counted frames from, so the build and the
        // server allocate the same codepoints. See IconDefinitions.
        IconDefinitions.Result icons = IconDefinitions.parse(loaded, into::source);
        // In codepoint order: the result is a map whose iteration order is
        // nobody's promise, and this file is hashed into the pack's SHA-1.
        List<IconInfo> ordered = new ArrayList<>(icons.icons().values());
        ordered.sort(java.util.Comparator.comparingInt(IconInfo::codepoint));
        java.util.Set<String> gifs = new java.util.TreeSet<>();
        java.util.Map<Sheet.Cut, List<Sheet>> sheets = new java.util.HashMap<>();
        List<Sheet> sheetOrder = new ArrayList<>();
        for (IconInfo icon : ordered) {
            if (!bundle.namespaces().contains(icon.id().namespace())) {
                continue;
            }
            String location = textureOf(icon);
            String textureNamespace = location.substring(0, location.indexOf(':'));
            String texturePathPart = location.substring(location.indexOf(':') + 1);
            String texture = texturePath(textureNamespace, texturePathPart);
            RankTags.Spec tag = icons.tags().get(icon.id());
            if (tag != null) {
                // A rank tag has no file to read: its picture is drawn here,
                // from the same spec the server sized its glyph by, every frame
                // of it stacked when it is animated. A file a pack ships at the
                // same path is replaced, because the provider's height is the
                // drawing's and any other picture would be drawn stretched to it.
                into.add(texture, RankTags.png(RankTags.strip(tag)));
            } else if (isGif(icon)) {
                String source = gifSource(location);
                if (!into.has(texture) && !writeStrip(icon, source, texture, into)) {
                    continue;
                }
                gifs.add(source);
            } else if (missing(texture, icon.id(), "fonts", into)) {
                continue;
            }
            place(icon, textureNamespace, texturePathPart, sheets, sheetOrder);
            measure(icon, texture, into);
        }
        for (Sheet sheet : sheetOrder) {
            providers.add(sheet.provider());
        }
        // The GIFs themselves are source, not something the client reads: the
        // strip beside each is what the font draws. Shipping both would make
        // every player download the animation twice.
        for (String gif : gifs) {
            into.drop(gif);
        }

        boolean anyScreen = false;
        for (OverlayInfo overlay : OverlayDefinitions.screens(loaded).overlays().values()) {
            anyScreen |= addOverlay(overlay, "screens", bundle, into, providers);
        }
        for (OverlayInfo overlay : OverlayDefinitions.huds(loaded).overlays().values()) {
            addOverlay(overlay, "huds", bundle, into, providers);
        }

        // A scoreboard's panel, as pieces of the title it is drawn in. One
        // with no panel still needs the spaces below, to set a line in the
        // middle or on the right.
        providers.addAll(ai.resourcepack.engine.core.scoreboard.ScoreboardAssets.contribute(bundle, loaded, into));

        providers.addAll(ai.resourcepack.engine.core.bossbar.BossBarAssets.backgrounds(bundle, loaded, into, shadows));

        if (providers.isEmpty() && !ai.resourcepack.engine.core.scoreboard.ScoreboardAssets.any(bundle, loaded)
                && !ai.resourcepack.engine.core.bossbar.BossBarAssets.any(bundle, loaded)) {
            return;
        }

        providers.add(space());
        if (into.has(DEFAULT_FONT) && !mergeInto(providers, bundle, into)) {
            // Loud, because the failure is total and silent: every glyph in
            // the bundle would stop existing, and the pack that caused it
            // would look fine.
            into.error("overrides/font/default.json", "",
                    Messages.get("console.huds.pack-in-the-bundle-ships", "bundle", bundle.name()));
            return;
        }
        into.add(DEFAULT_FONT, ("{\n  \"providers\": [\n" + String.join(",\n", providers)
                + "\n  ]\n}\n").getBytes(StandardCharsets.UTF_8));
        if (fast) {
            List<String> reordered = vanillaFirst(providers);
            if (reordered != null) {
                into.overlay(FAST_OVERLAY, FAST_MIN_FORMAT, FAST_MAX_FORMAT);
                into.add(FAST_OVERLAY + '/' + DEFAULT_FONT, ("{\n  \"providers\": [\n"
                        + String.join(",\n", reordered) + "\n  ]\n}\n").getBytes(StandardCharsets.UTF_8));
            }
        }

        if (anyScreen) {
            hideInventoryLabel(bundle, into);
        }
    }

    /**
     * The same providers in the order a client loads fast: the game's own
     * letters in front of every provider that only draws Private Use Area
     * characters.
     *
     * <p>When a pack loads, the game asks the default font's providers about
     * every character the font has, in order, until one answers, and the font
     * has the game's own sixty thousand. With our providers first, each of
     * those is asked of every icon sheet before the game's own provider says
     * yes: a pack of 1,737 providers spent four and a half seconds of a ten
     * second load on it. Referencing the game's providers ahead of ours means
     * an ordinary letter is answered at once and never reaches them; ours are
     * still the only ones that answer for their own characters, so nothing is
     * drawn differently.
     *
     * <p>What stays in front, in its place: a provider that declares any
     * character outside the Private Use Area (the negative spaces are one),
     * one of a kind this cannot read, everything before such a one, and a
     * provider sharing a character with any of those that came after it, which
     * it has to keep beating.
     *
     * <p>The one thing that changes is another resource pack under this one
     * that redraws ordinary letters in its own {@code font/default.json}: the
     * game's letters now come before it. That is why this is an option.
     *
     * @return null when nothing would move
     */
    static List<String> vanillaFirst(List<String> providers) {
        int count = providers.size();
        List<java.util.Set<Integer>> declared = new ArrayList<>(count);
        boolean[] front = new boolean[count];
        int lastUnknown = -1;
        for (int i = 0; i < count; i++) {
            java.util.Set<Integer> codepoints = new java.util.HashSet<>();
            boolean known = false;
            try {
                com.google.gson.JsonObject provider = com.google.gson.JsonParser.parseString(providers.get(i))
                        .getAsJsonObject();
                String type = provider.get("type").getAsString();
                known = type.equals("bitmap") || type.equals("space");
                if (known) {
                    codepointsOf(provider, codepoints);
                    // A bitmap's empty cells.
                    codepoints.remove(0);
                }
            } catch (RuntimeException ignored) {
                // Not one this can read: it stays where it is.
            }
            declared.add(codepoints);
            if (!known) {
                lastUnknown = i;
            }
            front[i] = !known || !codepoints.stream().allMatch(FontAssets::privateUse);
        }
        for (int i = 0; i <= lastUnknown; i++) {
            front[i] = true;
        }
        java.util.Set<Integer> later = new java.util.HashSet<>();
        for (int i = count - 1; i >= 0; i--) {
            if (!front[i] && !java.util.Collections.disjoint(declared.get(i), later)) {
                front[i] = true;
            }
            if (front[i]) {
                later.addAll(declared.get(i));
            }
        }
        List<String> reordered = new ArrayList<>(count + 3);
        List<String> behind = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            (front[i] ? reordered : behind).add(providers.get(i));
        }
        if (behind.isEmpty()) {
            return null;
        }
        // The game's own default font, as its font/default.json lists it.
        reordered.add("    {\"type\": \"reference\", \"id\": \"minecraft:include/space\"}");
        reordered.add("    {\"type\": \"reference\", \"id\": \"minecraft:include/default\", "
                + "\"filter\": {\"uniform\": false}}");
        reordered.add("    {\"type\": \"reference\", \"id\": \"minecraft:include/unifont\"}");
        reordered.addAll(behind);
        return reordered;
    }

    private static boolean privateUse(int codepoint) {
        return codepoint >= 0xE000 && codepoint <= 0xF8FF
                || codepoint >= 0xF0000 && codepoint <= 0xFFFFD
                || codepoint >= 0x100000 && codepoint <= 0x10FFFD;
    }

    /**
     * A resource pack in the bundle has its own {@code font/default.json} (a
     * Studio pack in content/ always has, for its icons and shader objects):
     * its providers go after ours in the one file, so both draw. Ours come
     * first because the game draws a character with the first provider that
     * declares it, and every glyph of ours is something a plugin is printing
     * by that character. The loader allocated ours around theirs
     * ({@link LoadReport#takenCodepoints()}), so the two only meet where a
     * pack declares one of the space characters, which is warned about.
     *
     * <p>This used to be refused outright, which with a Studio pack beside
     * any content drew every icon and HUD in the bundle as a box.
     *
     * @return false when theirs cannot be read as a font
     */
    private static boolean mergeInto(List<String> providers, Bundle bundle, Contribution into) {
        com.google.gson.JsonArray theirs;
        try {
            com.google.gson.JsonElement file = com.google.gson.JsonParser.parseString(
                    new String(into.read(DEFAULT_FONT).orElseThrow(), StandardCharsets.UTF_8));
            theirs = file.getAsJsonObject().getAsJsonArray("providers");
        } catch (RuntimeException e) {
            return false;
        }
        if (theirs == null) {
            return false;
        }
        java.util.Set<com.google.gson.JsonElement> ours = new java.util.HashSet<>();
        java.util.Set<Integer> ourCodepoints = new java.util.HashSet<>();
        for (String provider : providers) {
            com.google.gson.JsonElement parsed = com.google.gson.JsonParser.parseString(provider);
            ours.add(parsed);
            codepointsOf(parsed, ourCodepoints);
        }
        java.util.Set<Integer> hidden = new java.util.TreeSet<>();
        com.google.gson.Gson gson = new com.google.gson.GsonBuilder().disableHtmlEscaping().create();
        for (com.google.gson.JsonElement provider : theirs) {
            if (ours.contains(provider)) {
                continue;
            }
            java.util.Set<Integer> declared = new java.util.HashSet<>();
            codepointsOf(provider, declared);
            for (int codepoint : declared) {
                if (ourCodepoints.contains(codepoint)) {
                    hidden.add(codepoint);
                }
            }
            providers.add("    " + ascii(gson.toJson(provider)));
        }
        if (!hidden.isEmpty()) {
            into.warn(DEFAULT_FONT, "",
                    Messages.get("console.huds.pack-in-the-bundle-draws",
                            "bundle", bundle.name(), "count", hidden.size(),
                            "character", Integer.toHexString(hidden.iterator().next()).toUpperCase(java.util.Locale.ROOT)));
        }
        return true;
    }

    /**
     * Every character a font file declares: its bitmap providers' {@code chars}
     * and its space providers' {@code advances}. Anything that is not a font,
     * or a provider of another kind, adds nothing.
     */
    public static void codepointsOf(byte[] fontJson, java.util.Set<Integer> into) {
        try {
            com.google.gson.JsonElement file = com.google.gson.JsonParser.parseString(
                    new String(fontJson, StandardCharsets.UTF_8));
            com.google.gson.JsonArray providers = file.getAsJsonObject().getAsJsonArray("providers");
            if (providers != null) {
                for (com.google.gson.JsonElement provider : providers) {
                    codepointsOf(provider, into);
                }
            }
        } catch (RuntimeException ignored) {
            // Not a font this can read; the build says so when it meets it.
        }
    }

    private static void codepointsOf(com.google.gson.JsonElement provider, java.util.Set<Integer> into) {
        if (!provider.isJsonObject()) {
            return;
        }
        com.google.gson.JsonObject object = provider.getAsJsonObject();
        if (object.get("chars") instanceof com.google.gson.JsonArray rows) {
            for (com.google.gson.JsonElement row : rows) {
                if (row.isJsonPrimitive()) {
                    row.getAsString().codePoints().forEach(into::add);
                }
            }
        }
        if (object.get("advances") instanceof com.google.gson.JsonObject advances) {
            for (String key : advances.keySet()) {
                key.codePoints().forEach(into::add);
            }
        }
    }

    /** JSON with every non-ASCII character escaped, as the rest of this file is written. */
    private static String ascii(String json) {
        StringBuilder out = new StringBuilder(json.length());
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c < 0x80) {
                out.append(c);
            } else {
                out.append(String.format("\\u%04x", (int) c));
            }
        }
        return out.toString();
    }

    /**
     * Tells {@link TextWidth} how wide an icon is drawn, so a value carrying it
     * in an overlay measures as itself. The game does not advance a bitmap
     * glyph by its cell: it trims the cell's transparent columns off the right
     * (keeping up to the last column with any pixel in it), scales that to the
     * declared height and rounds. So that is what is recorded, frame by frame,
     * since each frame is its own cell and can be trimmed differently. Counting
     * the whole cell put every run after a picture with a clear right edge
     * that many pixels short. Nothing is recorded when the PNG cannot be read.
     */
    private static void measure(IconInfo icon, String texture, Contribution into) {
        java.util.Optional<byte[]> png = into.read(texture);
        if (png.isEmpty() || png.get().length < 24) {
            return;
        }
        java.awt.image.BufferedImage image;
        try {
            image = Images.read(png.get());
        } catch (java.io.IOException | RuntimeException e) {
            image = null;
        }
        if (image == null) {
            return;
        }
        int columns = Math.max(1, icon.columns());
        // The sheet's own rows: an animated strip is one row a frame already,
        // and counting its frames again measured every animated icon as many
        // times too wide as it has frames.
        int rows = Math.max(1, icon.rows());
        int cellWidth = image.getWidth() / columns;
        int cellHeight = image.getHeight() / rows;
        if (cellWidth <= 0 || cellHeight <= 0) {
            return;
        }
        double scale = icon.height() / (double) cellHeight;
        for (int frame = 0; frame < Math.max(1, icon.frames()); frame++) {
            int cell = icon.cell() - 1 + frame;
            int x0 = (cell % columns) * cellWidth;
            int y0 = (cell / columns) * cellHeight;
            int used = y0 + cellHeight <= image.getHeight() ? usedWidth(image, x0, y0, cellWidth, cellHeight) : cellWidth;
            TextWidth.glyph(icon.codepoint(frame), (int) (0.5 + used * scale));
        }
    }

    /** The game's own measure of a glyph: the last column with any opaque pixel, plus one. Empty is 0. */
    static int usedWidth(java.awt.image.BufferedImage image, int x0, int y0, int w, int h) {
        for (int x = w - 1; x >= 0; x--) {
            for (int y = 0; y < h; y++) {
                if ((image.getRGB(x0 + x, y0 + y) >>> 24) != 0) {
                    return x + 1;
                }
            }
        }
        return 0;
    }

    /**
     * Blanks the player-inventory label while the bundle holds any screen.
     *
     * <p>The client draws that word itself from {@code container.inventory},
     * and the server cannot touch it: an open-screen packet carries a window
     * id, a menu type and the container title, and the title is the one thing
     * already spent getting the backdrop on screen. Nor can the backdrop cover
     * it — vanilla draws the title first and the inventory label after, so the
     * word lands on top of whatever the sheet painted there.
     *
     * <p>A language file is the only lever there is. Two things about what it
     * does, both properties of the key rather than choices made here:
     *
     * <ul>
     *   <li><strong>It is global.</strong> Every container screen loses the
     *       word, including the player's own inventory, not only the ones a
     *       plugin opens with our title.</li>
     *   <li><strong>It is English.</strong> Blanking it in a dozen locales
     *       nobody asked about is a dozen files to keep correct.</li>
     * </ul>
     */
    private void hideInventoryLabel(Bundle bundle, Contribution into) {
        if (into.has(VANILLA_LANG)) {
            into.error("overrides/lang/en_us.json", "",
                    Messages.get("console.huds.pack-in-the-bundle-ships-its",
                            "bundle", bundle.name()));
            return;
        }
        into.add(VANILLA_LANG,
                "{\n  \"container.inventory\": \"\"\n}\n".getBytes(StandardCharsets.UTF_8));
    }

    /** @return whether the overlay actually made it into the bundle */
    private boolean addOverlay(OverlayInfo overlay, String folder, Bundle bundle,
                               Contribution into, List<String> providers) {
        if (!bundle.namespaces().contains(overlay.id().namespace())) {
            return false;
        }
        String texture = texturePath(overlay.id().namespace(), "gui/" + overlay.file());
        if (missing(texture, overlay.id(), folder, into)) {
            return false;
        }
        providers.add(bitmap(overlay.id().namespace(), "gui/" + overlay.file(),
                overlay.height(), overlay.ascent(), "\"" + escape(overlay.codepoint()) + "\""));
        return true;
    }

    /**
     * The texture an icon draws, as {@code namespace:path} under
     * {@code textures/}.
     *
     * <p>A plain {@code file} is under the pack's own {@code textures/font/};
     * a namespaced one is a resource location, which is how CraftEngine names
     * its images ({@code minecraft:font/image/emojis}) out of a resource pack
     * folder it ships beside its configuration.
     */
    public static String textureOf(IconInfo icon) {
        return textureOf(icon.id().namespace(), icon.file());
    }

    /**
     * As {@link #textureOf(IconInfo)}, for an icon not yet built. A GIF keeps
     * its {@code .gif} here, so the PNG the font is pointed at is the strip
     * written beside it, {@code <name>.gif.png}.
     */
    static String textureOf(String namespace, String file) {
        if (file.indexOf(':') > 0) {
            return file.endsWith(".png") ? file.substring(0, file.length() - 4) : file;
        }
        return namespace + ":font/" + file;
    }

    /** Whether an icon is drawn from a GIF, and so from a strip the build writes. */
    static boolean isGif(IconInfo icon) {
        return icon.file().endsWith(".gif");
    }

    /** Where a GIF icon's GIF is in the bundle, from its texture location. */
    static String gifSource(String location) {
        int colon = location.indexOf(':');
        return "assets/" + location.substring(0, colon) + "/textures/" + location.substring(colon + 1);
    }

    /**
     * Draws a GIF icon's frames into the strip its glyphs are cut from.
     *
     * <p>Exactly as many frames as the icon was allocated codepoints for, which
     * the server worked out from the same file; a strip with a different number
     * of rows would cut every frame at the wrong height.
     *
     * @return whether the strip was written
     */
    private static boolean writeStrip(IconInfo icon, String source, String strip, Contribution into) {
        java.util.Optional<GifFrames> frames = into.read(source)
                .flatMap(bytes -> GifFrames.decode(bytes, icon.frames()));
        String origin = icon.id().namespace() + "/fonts";
        if (frames.isEmpty()) {
            into.error(origin, icon.id().path(), Messages.get("console.huds.no-readable-gif-at", "source", source));
            return false;
        }
        GifFrames gif = frames.get();
        if (gif.count() != icon.rows()) {
            into.error(origin, icon.id().path(), Messages.get("console.huds.has-frames-where-were-counted",
                    "source", source, "count", gif.count(), "rows", icon.rows()));
            return false;
        }
        if (gif.width() > MAX_GLYPH_SIDE || gif.height() > MAX_GLYPH_SIDE) {
            // Scaled rather than refused: a GIF found online is very often a
            // few hundred pixels, and an icon is drawn at `height` whatever its
            // pixels are, so the only thing lost is detail nobody would see.
            into.warn(origin, icon.id().path(), Messages.get("console.huds.by-a-font-glyph-can",
                    "source", source, "width", gif.width(), "height", gif.height(),
                    "max-glyph-side", MAX_GLYPH_SIDE));
        }
        try {
            into.add(strip, gif.strip(MAX_GLYPH_SIDE));
            return true;
        } catch (java.io.IOException e) {
            into.error(origin, icon.id().path(), Messages.get("console.huds.could-not-write-the-frames",
                    "source", source, "error", e.getMessage()));
            return false;
        }
    }

    /**
     * The largest a glyph may be on either side: the page the game packs font
     * glyphs onto is 256 square, and a glyph that does not fit is not drawn.
     */
    static final int MAX_GLYPH_SIDE = 256;

    private static String texturePath(String namespace, String path) {
        return "assets/" + namespace + "/textures/" + path + ".png";
    }

    private boolean missing(String texture, ContentId id, String folder, Contribution into) {
        if (into.has(texture)) {
            return false;
        }
        into.error(id.namespace() + "/" + folder, id.path(), Messages.get("console.huds.no-image-at", "texture", texture));
        return true;
    }

    private static String bitmap(String namespace, String path, int height, int ascent, String chars) {
        return "    {\n"
                + "      \"type\": \"bitmap\",\n"
                + "      \"file\": \"" + namespace + ':' + path + ".png\",\n"
                + "      \"height\": " + height + ",\n"
                + "      \"ascent\": " + ascent + ",\n"
                + "      \"chars\": [" + chars + "]\n"
                + "    }";
    }

    /**
     * One bitmap provider being filled: a PNG cut into a grid at one height
     * and ascent, and the character each cell draws.
     *
     * <p>The game's own grid does the cutting. A bitmap provider with several
     * rows of several characters splits its PNG into that many equal cells,
     * and a NUL (U+0000) in a cell means nothing is drawn from it. So an icon
     * on a sheet is its character in its own cell, and nothing is ever
     * cropped - the sheet ships once, and the picture is exactly what was
     * drawn. An ordinary icon is a grid of one.
     *
     * <p>An animated icon is the same rule with more than one cell filled:
     * frame {@code k} is the cell {@code k} after the icon's own, at the
     * codepoint {@code k} after its own. So one provider declares every frame
     * of a strip, and the strip is cut once.
     *
     * <p><strong>Every icon cut from the same sheet the same way shares one
     * provider.</strong> It used to be a provider an icon, each the whole
     * sheet with one cell filled, and the game pays for a provider twice over
     * when it loads a pack: it decodes the provider's PNG, whole, and it asks
     * every provider in the default font about every character the font has,
     * the game's own hundred thousand included. A lettering of 95 characters
     * was its sheet decoded 95 times and 95 questions a character. A pack of
     * 6,186 icons on 1,074 files took a client 64 seconds to load and comes to
     * 1,185 providers and 7.5 seconds this way, with nothing drawn differently.
     */
    private static final class Sheet {
        /** What has to match for two icons to be cells of one provider. */
        record Cut(String texture, int height, int ascent, int rows, int columns) {
        }

        final String namespace;
        final String path;
        final Cut cut;
        /** The codepoint in each cell, row by row, 0 where nothing is. */
        final int[] cells;

        Sheet(String namespace, String path, Cut cut) {
            this.namespace = namespace;
            this.path = path;
            this.cut = cut;
            this.cells = new int[cut.rows() * cut.columns()];
        }

        /**
         * @return false when one of the icon's cells is taken already. A cell
         *         draws one character, so two icons declaring the same cell
         *         cannot share a provider.
         */
        boolean place(IconInfo icon) {
            int first = icon.cell() - 1;
            int count = Math.max(1, icon.frames());
            for (int frame = 0; frame < count; frame++) {
                int cell = first + frame;
                if (cell >= 0 && cell < cells.length && cells[cell] != 0) {
                    return false;
                }
            }
            for (int frame = 0; frame < count; frame++) {
                int cell = first + frame;
                if (cell >= 0 && cell < cells.length) {
                    cells[cell] = icon.codepoint() + frame;
                }
            }
            return true;
        }

        /** The {@code chars} rows, already quoted. */
        String chars() {
            StringBuilder rows = new StringBuilder();
            for (int row = 0; row < cut.rows(); row++) {
                if (row > 0) {
                    rows.append(", ");
                }
                rows.append('"');
                for (int column = 0; column < cut.columns(); column++) {
                    rows.append(escape(cells[row * cut.columns() + column]));
                }
                rows.append('"');
            }
            return rows.toString();
        }

        String provider() {
            return bitmap(namespace, path, cut.height(), cut.ascent(), chars());
        }
    }

    /**
     * Puts an icon in the provider its sheet already has, or starts one.
     *
     * <p>{@code order} is the order providers were started in, which is
     * codepoint order, so the file is the same bytes for the same content.
     */
    private static void place(IconInfo icon, String namespace, String path,
                              java.util.Map<Sheet.Cut, List<Sheet>> sheets, List<Sheet> order) {
        Sheet.Cut cut = new Sheet.Cut(namespace + ':' + path, icon.height(), icon.ascent(),
                Math.max(1, icon.rows()), Math.max(1, icon.columns()));
        List<Sheet> same = sheets.computeIfAbsent(cut, key -> new ArrayList<>());
        for (Sheet sheet : same) {
            if (sheet.place(icon)) {
                return;
            }
        }
        Sheet sheet = new Sheet(namespace, path, cut);
        sheet.place(icon);
        same.add(sheet);
        order.add(sheet);
    }

    /**
     * One provider holding every negative-space step.
     *
     * <p>Vanilla's own {@code space} provider type, which moves the cursor
     * without drawing anything. The alternative everybody used before it
     * existed was a transparent bitmap per width, which is a pile of PNGs that
     * exist to be invisible.
     */
    private static String space() {
        StringBuilder advances = new StringBuilder();
        for (int step = 0; step < SPACE_STEPS; step++) {
            if (step > 0) {
                advances.append(",\n");
            }
            advances.append("        \"").append(escape(FIRST_SPACE_CODEPOINT + step))
                    .append("\": ").append(-(1 << step));
        }
        return "    {\n"
                + "      \"type\": \"space\",\n"
                + "      \"advances\": {\n" + advances + "\n      }\n"
                + "    }";
    }

    /**
     * A codepoint as an escape.
     *
     * <p>So the file is plain ASCII. A Private Use Area character in a JSON
     * file survives some editors and is mangled by the rest, and the failure
     * looks like the glyph simply not existing.
     */
    private static String escape(int codepoint) {
        // The backslash and the u are concatenated rather than written
        // together, because javac translates unicode escapes BEFORE it parses
        // and counts the backslashes in front of the u to decide. Written the
        // obvious way this line is a compile error in a file that never meant
        // to contain an escape.
        return "\\" + "u" + String.format("%04X", codepoint);
    }
}
