package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToText;

/**
 * Trio: six CID fonts with no ToUnicode (see
 * synth/cjk-tusynth/README.txt). Core extraction must recover the four
 * lines whose programs or collections name their glyphs, and must not
 * invent text for the two whose programs are silent.
 */
class CjkTuSynthTest {

    private static final Map<String, Map<Integer, String>> EXPECTED = Map.ofEntries(
            Map.entry("F1", Map.of(20100, "\u4E2D", 26000, "\u6587", 66, "A")),
            Map.entry("F2", Map.of(3, "\u4E2D", 1, "\u6587", 2, "A")),
            Map.entry("F3", Map.of(4559, "\u4E2D", 3795, "\u6587", 34, "A")),
            Map.entry("F4", Map.of(3, "\u4E2D", 1, "\u6587", 2, "A")),
            Map.entry("F5", Map.of(3, "\uE003", 1, "\uE001", 2, "\uE002")),
            Map.entry("F6", Map.of(20100, "\uE684", 26000, "\uE590", 66, "\uE042")));

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = CjkTuSynthTest.class.getResourceAsStream("/synth/cjk-tusynth/" + name)) {
            assertNotNull(in, name);
            return in.readAllBytes();
        }
    }

    private static PDFont font(PDDocument d, String name) throws IOException {
        return d.getPage(0).getResources().getFont(COSName.getPDFName(name));
    }

    private static List<String> lines(String text) {
        return text.lines().map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    @Test
    void inputHasNoToUnicodeAndCoreReadsOnlyWhatTheFilesName() throws Exception {
        try (PDDocument d = Loader.loadPDF(resource("input.pdf"))) {
            for (String name : EXPECTED.keySet()) {
                assertNull(font(d, name).getCOSObject().getDictionaryObject(COSName.TO_UNICODE),
                        name + " must start without a ToUnicode map");
            }
            // F3's collection recovery is a synthesis-stage answer: core
            // extraction gets no CID-as-character from PDFBox to key the
            // collection lookup on, so it stays an honest stand-in there.
            assertEquals(List.of("\u4E2D\u6587A", "\u4E2D\u6587A", "\uFFFC\uFFFC\uFFFC", "\u4E2D\u6587A",
                    "\uFFFC\uFFFC\uFFFC", "\uFFFC\uFFFC\uFFFC"),
                    lines(PdfToText.text(d, PdfToDocx.Options.defaults())));
        }
    }

    @Test
    void synthesizedToUnicodeRecoversNamedGlyphsAndMarksTheRestPrivateUse() throws Exception {
        try (PDDocument d = Loader.loadPDF(resource("output.pdf"))) {
            for (Map.Entry<String, Map<Integer, String>> e : EXPECTED.entrySet()) {
                PDFont f = font(d, e.getKey());
                assertNotNull(f.getCOSObject().getDictionaryObject(COSName.TO_UNICODE),
                        e.getKey() + " must carry the synthesized map");
                for (Map.Entry<Integer, String> code : e.getValue().entrySet()) {
                    assertEquals(code.getValue(), f.toUnicode(code.getKey()),
                            e.getKey() + " code " + code.getKey());
                }
            }
            // Readers show the recovered lines; the private-use lines are
            // carried by the map above, not shown as invented characters.
            assertEquals(List.of("\u4E2D\u6587A", "\u4E2D\u6587A", "\u4E2D\u6587A", "\u4E2D\u6587A"),
                    lines(new PDFTextStripper().getText(d)));
            assertTrue(lines(new PDFTextStripper().getText(d)).stream()
                    .noneMatch(s -> s.contains("\u11CF") || s.contains("\u0003")));
        }
    }
}
