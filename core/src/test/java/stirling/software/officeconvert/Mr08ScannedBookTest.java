package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.zip.ZipFile;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Scanned-book (Internet Archive style) pages: full-page image + invisible OCR layer.
 *  Some producers stack the same recognition twice; the copy must be read once. */
class Mr08ScannedBookTest {

    private static final PDType1Font FONT = new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN);

    @TempDir Path dir;

    @Test
    void aDuplicatedHiddenLayerIsReadOnce() throws Exception {
        String line = "the quick brown fox jumps over the lazy dog";
        Path pdf = scan(cs -> {
            for (int copy = 0; copy < 2; copy++) {
                hidden(cs, 72, 700, line);
                hidden(cs, 72, 680, "seven bold wizards judge every boxing match");
            }
        });
        String body = body(pdf);
        assertTrue(body.contains("quick brown"), body);
        assertFalse(body.contains("qquuiicckk"), body);
        assertEquals(1, count(body, "quick"), body);
    }

    @Test
    void aShiftedDuplicateHiddenLayerIsReadOnce() throws Exception {
        String line = "the quick brown fox jumps over the lazy dog";
        Path pdf = scan(cs -> {
            hidden(cs, 72, 700, line);
            hidden(cs, 79, 700, line);
            hidden(cs, 72, 680, "seven bold wizards judge every boxing match");
            hidden(cs, 79, 680, "seven bold wizards judge every boxing match");
        });
        String body = body(pdf);
        assertTrue(body.contains("quick brown"), body);
        assertFalse(body.contains("qquuiicckk"), body);
        assertFalse(body.contains("quqiucikck"), body);
        assertEquals(1, count(body, "quick"), body);
    }

    @Test
    void legitimatelyRepeatedWordsStay() throws Exception {
        Path pdf = scan(cs -> hidden(cs, 72, 700, "the report the report the report"));
        String body = body(pdf);
        assertEquals(3, count(body, "report"), body);
    }

    private interface Layer {
        void draw(PDPageContentStream cs) throws IOException;
    }

    private Path scan(Layer ocr) throws IOException {
        Path pdf = dir.resolve("scan.pdf");
        float scale = 150f / 72f;
        BufferedImage img = new BufferedImage(Math.round(612 * scale), Math.round(792 * scale),
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.dispose();
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            PDImageXObject x = LosslessFactory.createFromImage(doc, img);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawImage(x, 0, 0, 612, 792);
                ocr.draw(cs);
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static void hidden(PDPageContentStream cs, float x, float y, String s) throws IOException {
        cs.beginText();
        cs.setRenderingMode(RenderingMode.NEITHER);
        cs.setFont(FONT, 11);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    private String body(Path pdf) throws Exception {
        Path docx = dir.resolve("out.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            return new String(zip.getInputStream(zip.getEntry("word/document.xml")).readAllBytes(),
                    StandardCharsets.UTF_8);
        }
    }

    private static int count(String text, String sub) {
        int n = 0, at = 0;
        while ((at = text.indexOf(sub, at)) >= 0) {
            n++;
            at += sub.length();
        }
        return n;
    }
}
