package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GrayscaleNeverBiggerTest {

    @TempDir
    Path dir;

    @Test
    void grayscaleNeverMakesTheFileBigger() throws Exception {
        Path in = dir.resolve("indexed.pdf");
        try (PDDocument d = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            d.addPage(page);
            int w = 256;
            int h = 256;
            byte[] r = new byte[256];
            byte[] g = new byte[256];
            byte[] b = new byte[256];
            for (int i = 0; i < 256; i++) {
                r[i] = (byte) i;
                g[i] = (byte) (255 - i);
                b[i] = (byte) ((i * 37) & 0xFF);
            }
            var cm = new java.awt.image.IndexColorModel(8, 256, r, g, b);
            var img = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_INDEXED, cm);
            java.awt.image.WritableRaster raster = img.getRaster();
            int[] idx = new int[w];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    idx[x] = (x * 3 + y * 5 + ((x ^ y) & 0x1F)) & 0xFF;
                }
                raster.setSamples(0, y, w, 1, 0, idx);
            }
            PDImageXObject image = LosslessFactory.createFromImage(d, img);
            try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                cs.drawImage(image, 50, 300, 400, 400);
            }
            d.save(in.toFile());
        }
        Path opt = dir.resolve("indexed-opt.pdf");
        PdfOptimizer.optimize(in, opt, PdfOptimizer.Options.defaults());
        Path gray = dir.resolve("indexed-gray.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(opt, gray,
                PdfOptimizer.Options.defaults().grayscale(true));
        assertTrue(Files.size(gray) <= Files.size(opt),
                "grayscale output " + Files.size(gray) + " exceeds the optimized input " + Files.size(opt)
                        + " (rewritten=" + result.rewritten() + ")");
    }

    @Test
    void grayscaleStillConvertsWhenItShrinks() throws Exception {
        Path in = dir.resolve("colour.pdf");
        try (PDDocument d = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A6);
            d.addPage(page);
            BufferedImage img = new BufferedImage(120, 90, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < 90; y++) {
                for (int x = 0; x < 120; x++) {
                    img.setRGB(x, y, new Color(x * 2, y * 2, (x + y) % 256).getRGB());
                }
            }
            PDImageXObject image = LosslessFactory.createFromImage(d, img);
            try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                cs.setNonStrokingColor(Color.RED);
                cs.addRect(10, 20, 100, 50);
                cs.fill();
                cs.drawImage(image, 20, 100, 120, 90);
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 11);
                cs.newLineAtOffset(12, 250);
                cs.showText("GrayMe");
                cs.endText();
            }
            d.save(in.toFile());
        }
        Path out = dir.resolve("colour-gray.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().grayscale(true));
        assertTrue(result.rewritten(), result.warnings().toString());
        assertTrue(Files.size(out) < Files.size(in), Files.size(out) + " vs " + Files.size(in));
    }
}
