package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/** Synthesised from a real-world poster page: a nowrap flex row of framed pill badges.
 *  The badges used to take the inline row, which painted only a highlight behind the
 *  glyphs and dropped the padding, border and background; stretching them across equal
 *  column shares (the room-sharing widths) is just as wrong. They should shrink-wrap. */
class FramedFlexPillsTest {

    @TempDir
    Path dir;

    private record Word(String text, float x, float y, float height) {}

    private record Page(List<Word> words, BufferedImage image, float width) {}

    private Page convert() throws IOException {
        return convert("<html><head><style>body{margin:0;font-size:13px}"
                + ".badges{display:flex;gap:10px}"
                + ".pill{font-weight:bold;padding:6px 11px;border-radius:999px;"
                + "border:1px solid #3355aa;background:#cfe0ff;color:#113366}</style></head><body>"
                + "<div class=badges><span class=pill>Alpha one</span><span class=pill>Beta two</span>"
                + "<span class=pill>Gamma three</span></div></body></html>");
    }

    private Page convert(String html) throws IOException {
        Path in = Files.writeString(dir.resolve("pills.html"), html);
        Path out = dir.resolve("pills.pdf");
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
                            words.add(new Word(clean, p.getXDirAdj(), p.getYDirAdj(), p.getHeightDir()));
                        }
                    }
                    super.writeString(text, positions);
                }
            };
            stripper.getText(doc);
            return new Page(words, new PDFRenderer(doc).renderImage(0, 1f),
                    doc.getPage(0).getMediaBox().getWidth());
        }
    }

    private static Word find(List<Word> words, String text) {
        return words.stream().filter(w -> w.text().equals(text)).findFirst().orElse(null);
    }

    private static List<Word> findAll(List<Word> words, String text) {
        return words.stream().filter(w -> w.text().equals(text)).toList();
    }

    @Test
    void framedPillsShrinkWrapWithTheirBoxesPainted() throws IOException {
        Page page = convert();
        Word alpha = find(page.words(), "Alpha");
        Word gamma = find(page.words(), "Gamma");
        assertNotNull(alpha, page.words().toString());
        assertNotNull(gamma, page.words().toString());
        // Shrink-wrapped: the third pill hugs the first two instead of taking the last third.
        assertTrue(gamma.x() < page.width() * 0.55f,
                "third pill stretched: x=" + gamma.x() + " page=" + page.width());
        // The pill box is painted around the glyphs: a pixel in the left padding,
        // mid-glyph-height, is the pill background, not the page ground.
        int x = (int) (alpha.x() - 4);
        int y = (int) (alpha.y() - alpha.height() * 0.35f);
        int rgb = page.image().getRGB(x, y);
        int r = rgb >> 16 & 0xFF, g = rgb >> 8 & 0xFF, b = rgb & 0xFF;
        assertTrue(!(r > 250 && g > 250 && b > 250),
                "no pill background left of the glyphs at " + x + "," + y + ": " + r + "," + g + "," + b);
    }

    /** Regression for the flat 0.6em-per-character width estimate: W/M glyphs run ~0.9em wide,
     *  so a label of them was allotted too narrow a column and its second word wrapped inside
     *  its own pill. Each label must stay on one line. */
    @Test
    void wideCharPillsStayOnOneLine() throws IOException {
        Page page = convert("<html><head><style>body{margin:0;font-size:20px}"
                + ".badges{display:flex;gap:10px}"
                + ".pill{font-weight:bold;padding:6px 11px;border:2px solid #3355aa;"
                + "background:#cfe0ff;color:#113366}</style></head><body>"
                + "<div class=badges><span class=pill>WWWW WWWW</span><span class=pill>MMMM MMMM</span>"
                + "</div></body></html>");
        for (String label : new String[] {"WWWW", "MMMM"}) {
            List<Word> words = findAll(page.words(), label);
            assertTrue(words.size() >= 2, label + " words missing: " + page.words());
            assertTrue(Math.abs(words.get(0).y() - words.get(1).y()) <= 2f,
                    label + " squeezed onto two lines inside its pill: " + words);
        }
    }
}
