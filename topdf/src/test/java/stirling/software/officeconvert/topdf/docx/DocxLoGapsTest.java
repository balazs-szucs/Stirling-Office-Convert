package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

// The synth/lo-gaps/omml-jc fixture: a bare m:oMath alone in its paragraph under an explicit
// w:jc, no jc, and inline beside text. LibreOffice honours the paragraph alignment for every
// lone equation; the centred display default is kept only where no jc is stated.
class DocxLoGapsTest {

    @TempDir
    Path dir;

    private record Glyph(String text, float x, float y, float size) {}

    private Path convertSynth() throws IOException {
        Path in = dir.resolve("input.docx");
        try (InputStream s = getClass().getResourceAsStream("/synth/lo-gaps/omml-jc/input.docx")) {
            assertTrue(s != null, "synth/lo-gaps/omml-jc/input.docx is on the test classpath");
            Files.copy(s, in);
        }
        Path out = dir.resolve("output.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        return out;
    }

    private static List<Glyph> glyphs(Path pdf) throws IOException {
        List<Glyph> list = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(Files.readAllBytes(pdf))) {
            PDFTextStripper s = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        list.add(new Glyph(p.getUnicode(), p.getXDirAdj(), p.getYDirAdj(),
                                p.getFontSizeInPt()));
                    }
                }
            };
            s.getText(d);
        }
        return list;
    }

    private static Glyph at(List<Glyph> all, String text) {
        for (int i = 0; i + text.length() <= all.size(); i++) {
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < text.length(); k++) {
                sb.append(all.get(i + k).text());
            }
            if (sb.toString().equals(text)) {
                return all.get(i);
            }
        }
        throw new AssertionError("no " + text + " in " + all);
    }

    private static String textOf(Path pdf) throws IOException {
        try (PDDocument d = Loader.loadPDF(Files.readAllBytes(pdf))) {
            return new PDFTextStripper().getText(d);
        }
    }

    @Test
    void everyTokenSurvivesAsExtractableText() throws IOException {
        String text = textOf(convertSynth());
        for (String token : List.of("leftEqToken", "midEqToken", "rightEqToken", "beforeEq", "inEqToken",
                "afterEq")) {
            assertTrue(text.contains(token), "missing " + token + " in: " + text);
        }
    }

    @Test
    void anExplicitParagraphAlignmentGovernsALoneEquation() throws IOException {
        List<Glyph> g = glyphs(convertSynth());
        float left = at(g, "leftEqToken").x();
        float mid = at(g, "midEqToken").x();
        float right = at(g, "rightEqToken").x();
        assertTrue(left > 70 && left < 140, "jc=left lone equation at the margin, as in LibreOffice: " + left);
        assertTrue(mid > 200, "no jc keeps the centred display default: " + mid);
        assertTrue(right > mid + 100, "jc=right lone equation at the right tab: " + right);
        float before = at(g, "beforeEq").x();
        float in = at(g, "inEqToken").x();
        float after = at(g, "afterEq").x();
        assertEquals(before, Math.min(before, Math.min(in, after)), 0.5f);
        assertTrue(in > before && in < after, "inline equation stays between its text: " + in);
    }
}
