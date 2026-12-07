package ai.resourcepack.engine.core.font;

import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.OverlayInfo;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Several boss-bar overlays share one title, and each picture must land on the
 * pixel it would have alone: its pack's shader moves it from there.
 */
class SharedBossBarTest {
    private final String plus = "abcdefghij", minus = "ABCDEFGHIJ";

    private OverlayInfo overlay(String id, String picture, int advance, List<OverlayInfo.OverlayRun> runs) {
        return OverlayInfo.pushed(ContentId.parse("test:" + id).orElseThrow(), picture, "",
                OverlayInfo.Slot.BOSS_BAR, "#fe0001", "minecraft:default", "", List.of(), runs)
                .withCursor(advance, plus, minus);
    }

    /** Where each picture character starts on the line, and where the line ends. */
    private List<Integer> walk(String line, Map<Character, Integer> pictures) {
        List<Integer> starts = new ArrayList<>();
        int cursor = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '§') {
                i++;
            } else if (plus.indexOf(c) >= 0) {
                cursor += 1 << plus.indexOf(c);
            } else if (minus.indexOf(c) >= 0) {
                cursor -= 1 << minus.indexOf(c);
            } else if (pictures.containsKey(c)) {
                starts.add(cursor);
                cursor += pictures.get(c);
            } else {
                cursor += TextWidth.of(String.valueOf(c));
            }
        }
        starts.add(cursor);
        return starts;
    }

    @Test void eachPictureLandsWhereItWouldAlone() {
        for (int[] advances : new int[][] {{65, 129}, {129, 65}, {64, 64}, {33, 200, 101}, {1, 2}}) {
            List<OverlayInfo> boss = new ArrayList<>();
            Map<Character, Integer> pictures = new java.util.HashMap<>();
            for (int i = 0; i < advances.length; i++) {
                char picture = (char) ('P' + i);
                pictures.put(picture, advances[i]);
                // The middle one carries a label with a value, so its own
                // cursor arithmetic has to come back to its advance as well.
                List<OverlayInfo.OverlayRun> runs = i == 1
                        ? List.of(new OverlayInfo.OverlayRun("", 5, "{value}", "", "#fd0002"))
                        : List.of();
                boss.add(overlay("o" + i, String.valueOf(picture), advances[i], runs));
            }
            String line = Overlays.legacySharedLine(boss, Map.of("value", "1,234"), null);
            List<Integer> starts = walk(line, pictures);
            int width = Overlays.sharedWidth(boss);
            assertEquals(width, starts.get(starts.size() - 1), "the line is as wide as its widest member");
            for (int screen = 200; screen <= 1000; screen += 7) {
                for (int i = 0; i < advances.length; i++) {
                    int alone = screen / 2 - advances[i] / 2;
                    int shared = screen / 2 - width / 2 + starts.get(i);
                    assertEquals(alone, shared, "overlay " + i + " of " + java.util.Arrays.toString(advances)
                            + " at screen width " + screen);
                }
            }
        }
    }
}
