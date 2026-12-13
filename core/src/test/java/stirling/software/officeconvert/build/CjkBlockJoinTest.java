package stirling.software.officeconvert.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.layout.LineBuilder;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;

class CjkBlockJoinTest {

    private static final FontInfo FONT = new FontInfo("SimSun", false, false, false, false, false, "SimSun", false);

    @Test
    void bopomofoAndCompatibilityBlocksAreCjk() throws Exception {
        List<String> input = lines(resource("input.txt"));
        List<String> output = lines(resource("output.txt"));
        assertEquals(input.size(), output.size());
        for (int i = 0; i < input.size(); i++) {
            int cp = Integer.parseInt(input.get(i).split(" ")[0], 16);
            boolean expected = Boolean.parseBoolean(output.get(i).split(" ")[1]);
            assertEquals(expected, RunBuilder.isCjk((char) cp), input.get(i));
        }
    }

    @Test
    void bopomofoLinesJoinWithoutASpace() {
        String first = "\u3105\u3106\u3107\u3108\u3109\u310A\u310B\u310C";
        String second = "\u310D\u310E\u310F\u3110\u3111\u3112\u3113\u3114";
        Paragraph p = new Paragraph();
        new RunBuilder(false).fill(p, LineBuilder.build(glyphs(first, second)), 0, 72, 540, 10);
        StringBuilder text = new StringBuilder();
        for (Inline in : p.inlines) {
            if (in instanceof Inline.Text t) {
                text.append(t.text());
            }
        }
        assertEquals(first + second, text.toString());
    }

    @Test
    void compatibilityIdeographsCountAsEastAsianForHangingPunctuation() {
        String compat = "\uF900\uF901\uF902\uF903\uF904";
        assertTrue(RunBuilder.keepsPunctuationIn(LineBuilder.build(glyphs(compat, compat + "."))));
    }

    private static List<Glyph> glyphs(String... lines) {
        List<Glyph> out = new ArrayList<>();
        float y = 100;
        for (String line : lines) {
            float x = 72;
            for (char c : line.toCharArray()) {
                float w = c == ' ' ? 3f : c < 0x3000 ? 5f : 10f;
                out.add(new Glyph(String.valueOf(c), x, w, y, 10, 8.8f, 1.2f, FONT, 0, out.size(), 3f, false, false));
                x += w;
            }
            y += 14;
        }
        return out;
    }

    private static InputStream resource(String name) throws Exception {
        InputStream in = CjkBlockJoinTest.class.getResourceAsStream("/synth/cjk-blocks/" + name);
        assertTrue(in != null, name);
        return in;
    }

    private static List<String> lines(InputStream in) throws Exception {
        try (in; BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            return r.lines().filter(s -> !s.isBlank()).toList();
        }
    }
}
