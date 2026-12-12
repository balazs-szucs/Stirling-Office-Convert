package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;

import javax.imageio.ImageIO;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

/**
 * Cover pixels against an area-filtered expectation: a 1px checkerboard in the source must
 * average to grey at cover size, the long side must be exactly COVER_SIDE, and a thin rule
 * must not be mistaken for a blank page.
 */
class PdfBookCoverTest {

    private static BufferedImage decode(byte[] cover) throws IOException {
        assertNotNull(cover, "expected a cover picture");
        return ImageIO.read(new ByteArrayInputStream(cover));
    }

    private static byte[] coverOf(PDDocument doc) throws IOException {
        return PdfBook.cover(doc, PdfToDocx.Options.defaults(), false);
    }

    @Test
    void checkerboardSourceAveragesToGreyInsteadOfAliasing() throws IOException {
        BufferedImage checker = new BufferedImage(1236, 1600, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < checker.getHeight(); y++) {
            for (int x = 0; x < checker.getWidth(); x++) {
                checker.setRGB(x, y, (x + y) % 2 == 0 ? 0x000000 : 0xFFFFFF);
            }
        }
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            PDImageXObject pic = LosslessFactory.createFromImage(doc, checker);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawImage(pic, 0, 0, 612, 792);
            }
            BufferedImage cover = decode(coverOf(doc));
            assertEquals(PdfBook.COVER_SIDE, cover.getHeight());
            assertEquals(Math.round(PdfBook.COVER_SIDE * 612f / 792f), cover.getWidth());
            // Sample a central block: an area-filtered checker is near-uniform mid-grey
            // (mean ~127, tiny spread); a sampled (aliased) checker keeps 0/255 pixels.
            double sum = 0;
            double sumSq = 0;
            int n = 0;
            for (int y = 350; y < 450; y++) {
                for (int x = 260; x < 360; x++) {
                    int rgb = cover.getRGB(x, y);
                    int grey = (rgb >> 16 & 0xff) + (rgb >> 8 & 0xff) + (rgb & 0xff);
                    sum += grey;
                    sumSq += (double) grey * grey;
                    n++;
                }
            }
            double mean = sum / n / 3.0;
            double sd = Math.sqrt(Math.max(0, sumSq / n - (sum / n) * (sum / n))) / 3.0;
            assertEquals(127.5, mean, 12.0, "checker should average to grey, mean=" + mean);
            assertTrue(sd < 20.0, "checker should not retain aliased 0/255 pixels, sd=" + sd);
        }
    }

    @Test
    void thinRuleIsNotMistakenForABlankPage() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                // 0.5pt rule centred near pixel x=102 at cover scale: between stride-4 samples.
                cs.addRect(100.7f, 100, 0.5f, 500);
                cs.fill();
            }
            assertNotNull(coverOf(doc), "a page with a thin rule still has a cover");
        }
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage(PDRectangle.LETTER));
            assertNull(coverOf(doc), "a truly blank first page has no cover");
        }
    }
}
