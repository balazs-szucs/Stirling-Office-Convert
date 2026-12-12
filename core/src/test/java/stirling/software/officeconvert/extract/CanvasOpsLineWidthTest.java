package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

class CanvasOpsLineWidthTest {

    @Test
    void textStrokeWidthComesFromTheWOperator() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/synth/tr2-linewidth/input.pdf");
                PDDocument document = Loader.loadPDF(in.readAllBytes())) {
            List<PageData> pages = new ArrayList<>();
            new PageReader(document).read(0, 0, false, pages::add);
            Map<Integer, List<Glyph>> byBaseline = new LinkedHashMap<>();
            for (Glyph glyph : pages.getFirst().glyphs()) {
                byBaseline.computeIfAbsent(Math.round(glyph.baseline), k -> new ArrayList<>()).add(glyph);
            }
            assertTrue(byBaseline.size() >= 2, "expected the Thin and Thick lines, got " + byBaseline.keySet());
            for (List<Glyph> line : byBaseline.values()) {
                String text = String.join("", line.stream().map(g -> g.text).toList());
                if (text.contains("n")) {
                    assertFalse(line.stream().anyMatch(g -> g.bold),
                            "hairline Tr 2 stroke must not read as bold: " + text);
                }
                if (text.contains("c") || text.contains("k")) {
                    assertTrue(line.stream().allMatch(g -> g.bold),
                            "thick Tr 2 stroke must read as bold: " + text);
                }
            }
        }
    }
}
