package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertNotNull;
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

/** Synthesised from a real-world poster page: a flex row of label/value pairs where the value is display:block under. */
class FlexItemBlockChildrenTest {

    @TempDir
    Path dir;

    private record Word(String text, float x, float y) {}

    private List<Word> convert(String html) throws IOException {
        Path in = Files.writeString(dir.resolve("meta.html"), html);
        Path out = dir.resolve("meta.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<Word> words = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) throws IOException {
                    for (String word : text.split("[ \u00a0]")) {
                        String clean = word.strip();
                        if (!clean.isEmpty() && !positions.isEmpty()) {
                            TextPosition p = positions.get(0);
                            words.add(new Word(clean, p.getXDirAdj(), p.getYDirAdj()));
                        }
                    }
                    super.writeString(text, positions);
                }
            };
            stripper.getText(doc);
        }
        return words;
    }

    private static Word find(List<Word> words, String text) {
        return words.stream().filter(w -> w.text().equals(text)).findFirst().orElse(null);
    }

    @Test
    void blockValueStaysUnderItsLabelInItsOwnColumn() throws IOException {
        List<Word> words = convert("<html><head><style>body{margin:0;font-size:11px}"
                + ".meta{display:flex;gap:30px}"
                + ".meta b{display:block;font-size:15px;margin-top:3px}</style></head><body>"
                + "<div class=meta><div>Distance<b>41 km</b></div><div>Ascent<b>2,140 m</b></div>"
                + "<div>Days<b>4</b></div></div></body></html>");
        Word label = find(words, "Distance");
        Word value = find(words, "41");
        Word next = find(words, "Ascent");
        assertNotNull(label, words.toString());
        assertNotNull(value, words.toString());
        assertNotNull(next, words.toString());
        // The value sits below its label (larger y in top-origin coordinates) ...
        assertTrue(value.y() > label.y() + 2,
                "value not below label: label y=" + label.y() + " value y=" + value.y());
        // ... in the label's own column, while the next pair starts to its right.
        assertTrue(Math.abs(value.x() - label.x()) < 6,
                "value not under label: label x=" + label.x() + " value x=" + value.x());
        assertTrue(next.x() > label.x() + 20,
                "next pair not beside the first: label x=" + label.x() + " next x=" + next.x());
    }
}
