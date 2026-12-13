package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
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

/**
 * The synth trio in {@code synth/kern-layout}: the same three kerned pairs (AV, To, Yo at 20&nbsp;pt)
 * as a DOCX with {@code <w:kern>}, the same DOCX without it, and the same words as HTML. The kerned
 * settings must draw each second letter tighter than its first letter's advance, the unkerned one not.
 */
class KernLayoutTest {

    @TempDir
    Path dir;

    private record Letter(String text, float x, float y, float width) {}

    private List<Letter> letters(Path pdf) throws IOException {
        List<Letter> out = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(Files.readAllBytes(pdf))) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        if (!p.getUnicode().isBlank()) {
                            out.add(new Letter(p.getUnicode(), p.getXDirAdj(), p.getYDirAdj(), p.getWidthDirAdj()));
                        }
                    }
                }
            }.getText(doc);
        }
        return out;
    }

    private Path convert(String resource) throws IOException {
        Path in = dir.resolve(resource);
        Files.copy(getClass().getResourceAsStream("/synth/kern-layout/" + resource), in);
        Path out = dir.resolve(resource.replaceAll("\\.[^.]+$", ".pdf"));
        OfficeToPdf.Result result = OfficeToPdf.convert(in, out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertTrue(result.pages() > 0 && !result.truncated(), resource + ": " + result);
        return out;
    }

    /** The gap between the two letters of each pair, in the order the pairs appear on the page. */
    private static float[] gaps(List<Letter> letters) {
        float[] out = new float[3];
        int found = 0;
        for (int i = 0; i + 1 < letters.size() && found < 3; i++) {
            String pair = letters.get(i).text() + letters.get(i + 1).text();
            if (pair.equals("AV") || pair.equals("To") || pair.equals("Yo")) {
                out[found++] = letters.get(i + 1).x() - letters.get(i).x();
            }
        }
        return out;
    }

    @Test
    void docxKernPairsTightenTheDrawnAdvance() throws Exception {
        float[] kerned = gaps(letters(convert("kern.docx")));
        float[] unkerned = gaps(letters(convert("unkerned.docx")));
        for (int i = 0; i < 3; i++) {
            assertTrue(unkerned[i] > 0, "pair " + i + " is drawn");
            assertTrue(kerned[i] < unkerned[i] - 0.8f,
                    "pair " + i + ": kerned gap " + kerned[i] + " vs unkerned " + unkerned[i]);
        }
    }

    @Test
    void htmlKernPairsTightenTheDrawnAdvance() throws Exception {
        float[] kerned = gaps(letters(convert("kern.html")));
        float[] unkerned = gaps(letters(convert("unkerned.docx")));
        // 20px of HTML is 15pt on the page, three quarters of the DOCX pairs' 20pt
        for (int i = 0; i < 3; i++) {
            assertTrue(kerned[i] < unkerned[i] * 0.75f - 0.5f,
                    "pair " + i + ": html gap " + kerned[i] + " vs unkerned at 20pt " + unkerned[i]);
        }
    }
}
