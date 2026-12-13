package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;

/**
 * Tibetan stacks and syllable breaks from synth/tibetan/input.docx: a long tsheg-separated phrase wraps
 * after a tsheg and a shad-terminated verse after its shad, the way Chrome wraps the same text, and never inside
 * a stack of subjoined consonants and vowel signs. The shipped output.pdf is the same conversion pinned as a
 * golden: its lines end the same way whatever font this machine happens to have.
 */
class DocxTibetanTest {

    private static final String TSHEG = "\u0F0B";

    private static final String SHAD = "\u0F0D";

    private static final String BOD = "\u0F56\u0F7C\u0F51";

    private static final String SKAD = "\u0F66\u0F90\u0F49";

    private static final String KYI = "\u0F40\u0FB1\u0F72";

    @TempDir
    Path dir;

    @Test
    void tibetanParagraphWrapsAfterTshegNotInsideStacks() throws Exception {
        FontFace face = FontLibrary.system().fallback(0x0F40, false, false);
        assumeTrue(face != null && face.shapeable(), "no shapeable Tibetan font on this machine");
        byte[] docx;
        try (InputStream in = getClass().getResourceAsStream("/synth/tibetan/input.docx")) {
            assumeTrue(in != null, "synth input missing");
            docx = in.readAllBytes();
        }
        DocxDoc.Rendered rendered = DocxDoc.render(dir, "tibetan", docx);
        assertLinesWrapAtSyllables(lines(Files.readAllBytes(rendered.pdf())));
    }

    @Test
    void tibetanGoldenWrapsAfterTshegNotInsideStacks() throws Exception {
        byte[] pdf;
        try (InputStream in = getClass().getResourceAsStream("/synth/tibetan/output.pdf")) {
            assumeTrue(in != null, "synth golden missing");
            pdf = in.readAllBytes();
        }
        assertLinesWrapAtSyllables(lines(pdf));
    }

    private static void assertLinesWrapAtSyllables(List<String> lines) {
        String all = String.join("", lines).replace(" ", "");
        String p1 = (BOD + TSHEG + SKAD + TSHEG).repeat(20);
        String p3 = (BOD + SHAD).repeat(26);
        assertTrue(all.contains(p1), "the tsheg phrase survives whole: " + all);
        assertTrue(all.contains(p3), "the shad verse survives whole: " + all);
        assertTrue(all.contains(KYI), "a stack with a vowel sign survives: " + all);
        int stacks = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains("\u0F40\u0F71")) {
                stacks = i;
                break;
            }
        }
        assertTrue(stacks > 1, "the tsheg phrase took more than one line: " + lines);
        for (int i = 0; i < stacks; i++) {
            assertTrue(lines.get(i).endsWith(TSHEG),
                    "line " + i + " ends at a syllable boundary, not inside a stack: " + lines.get(i));
        }
        assertTrue(lines.size() > stacks + 1, "the shad verse took more than one line: " + lines);
        for (int i = stacks + 1; i < lines.size(); i++) {
            String line = lines.get(i);
            assertTrue(line.endsWith(TSHEG) || line.endsWith(SHAD),
                    "line " + i + " ends at a syllable boundary: " + line);
        }
    }

    /** One string per printed line, glyphs in reading order. */
    private static List<String> lines(byte[] pdf) throws Exception {
        List<TextPosition> positions = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> ps) {
                    positions.addAll(ps);
                }
            };
            stripper.setSortByPosition(true);
            stripper.getText(doc);
        }
        positions.sort(Comparator.comparingDouble((TextPosition p) -> Math.round(p.getYDirAdj() * 2) / 2.0)
                .thenComparingDouble(TextPosition::getXDirAdj));
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        double at = Double.NaN;
        for (TextPosition p : positions) {
            double y = Math.round(p.getYDirAdj() * 2) / 2.0;
            if (!Double.isNaN(at) && Math.abs(y - at) > 2) {
                lines.add(line.toString().strip());
                line.setLength(0);
            }
            at = y;
            line.append(p.getUnicode());
        }
        if (!line.isEmpty()) {
            lines.add(line.toString().strip());
        }
        return lines.stream().filter(s -> !s.isEmpty()).toList();
    }

}
