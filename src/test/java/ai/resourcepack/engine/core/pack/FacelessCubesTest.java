package ai.resourcepack.engine.core.pack;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** One cube without faces costs a player the whole model. */
class FacelessCubesTest {

    private static final String CUBE = "{\"from\":[0,0,0],\"to\":[1,1,1],\"faces\":{\"up\":{\"texture\":\"#a\"}}}";

    @Test
    void onlyTheCubesNobodyCanSeeGo() {
        DeterministicZip zip = new DeterministicZip();
        String model = "{\"elements\":[" + CUBE + ",{\"from\":[0,0,0],\"to\":[1,1,1],\"faces\": { }}," + CUBE + "],\"groups\":[0,{\"name\":\"g\",\"children\":[1,2]}]}";
        byte[] whole = ("{\"elements\":[" + CUBE + "], \"groups\":[0]}").getBytes(StandardCharsets.UTF_8);
        zip.add("assets/a/models/item/holed.json", model.getBytes(StandardCharsets.UTF_8));
        zip.add("assets/a/models/item/whole.json", whole);
        FacelessCubes.drop(zip);
        assertEquals("{\"elements\":[" + CUBE + "," + CUBE + "],\"groups\":[0,{\"name\":\"g\",\"children\":[1]}]}",
                new String(zip.get("assets/a/models/item/holed.json"), StandardCharsets.UTF_8));
        assertArrayEquals(whole, zip.get("assets/a/models/item/whole.json"));
    }
}
