package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;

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

class MarginCollapseTest {

    @TempDir
    Path dir;

    record Word(String text, float top) {}

    private List<Word> lay(String fixture) throws IOException {
        Path in = dir.resolve(fixture);
        try (InputStream body = getClass().getResourceAsStream("/synth/margin-collapse/" + fixture)) {
            Files.copy(body, in);
        }
        Path out = dir.resolve(fixture + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<Word> words = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) throws IOException {
                    for (TextPosition p : positions) {
                        if (!p.getUnicode().isBlank()) {
                            words.add(new Word(p.getUnicode(), p.getYDirAdj()));
                        }
                    }
                    super.writeString(text, positions);
                }
            }.getText(doc);
        }
        return words;
    }

    private float gap(String fixture) throws IOException {
        List<Word> words = lay(fixture);
        float above = words.stream().filter(w -> w.text().equals("A")).findFirst().orElseThrow().top();
        float below = words.stream().filter(w -> w.text().equals("B")).findFirst().orElseThrow().top();
        return below - above;
    }

    @Test
    void overflowHiddenKeepsChildTopMarginInside() throws IOException {
        assertEquals(52.5f, gap("bfc-overflow-top.html"), 2f);
    }

    @Test
    void flowRootKeepsChildTopMarginInside() throws IOException {
        assertEquals(52.5f, gap("bfc-flow-root-top.html"), 2f);
    }

    @Test
    void overflowHiddenKeepsChildBottomMarginInside() throws IOException {
        assertEquals(52.5f, gap("bfc-overflow-bottom.html"), 2f);
    }

    @Test
    void plainParentChildTopMarginsStillCollapse() throws IOException {
        assertEquals(41.25f, gap("collapsing-top.html"), 2f);
    }
}
