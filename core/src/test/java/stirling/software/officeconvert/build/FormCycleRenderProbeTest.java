package stirling.software.officeconvert.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDTilingPattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class FormCycleRenderProbeTest {

    private static PDFormXObject form(PDDocument doc, String content) throws IOException {
        PDFormXObject form = new PDFormXObject(doc);
        form.setBBox(new PDRectangle(0, 0, 612, 792));
        write(form.getContentStream(), content);
        return form;
    }

    private static void write(PDStream stream, String text) throws IOException {
        try (OutputStream out = stream.createOutputStream()) {
            out.write(text.getBytes(StandardCharsets.ISO_8859_1));
        }
    }

    private static PDPage page(PDDocument doc, String content) throws IOException {
        PDPage page = new PDPage(PDRectangle.LETTER);
        page.setResources(new PDResources());
        PDStream stream = new PDStream(doc);
        write(stream, content);
        page.setContents(stream);
        doc.addPage(page);
        return page;
    }

    private static boolean painted(BufferedImage image, int x, int y, int rgb) {
        int actual = image.getRGB(x, y) & 0xFFFFFF;
        return Math.abs((actual >> 16) - (rgb >> 16)) < 40
                && Math.abs(((actual >> 8) & 0xFF) - ((rgb >> 8) & 0xFF)) < 40
                && Math.abs((actual & 0xFF) - (rgb & 0xFF)) < 40;
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aSelfInvokingFormDrawsOnceAndReturnsToPageContent() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFormXObject form = form(doc, "1 0 0 rg 10 10 20 20 re f /Self Do");
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("Self"), form);
            form.setResources(resources);
            PDPage page = page(doc, "/F Do 0 0 1 rg 100 100 20 20 re f");
            page.getResources().put(COSName.getPDFName("F"), form);

            BufferedImage image = new FigureRenderer(doc, true).renderImage(0);

            assertTrue(painted(image, 15, 792 - 15, 0xFF0000), "form rect painted");
            assertTrue(painted(image, 105, 792 - 105, 0x0000FF), "page tail rect painted");
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aTwoFormCycleDrawsAndReturnsToPageContent() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFormXObject a = form(doc, "1 0 0 rg 10 10 20 20 re f /B Do");
            PDFormXObject b = form(doc, "0 0 1 rg 40 40 20 20 re f /A Do");
            PDResources ra = new PDResources();
            ra.put(COSName.getPDFName("B"), b);
            a.setResources(ra);
            PDResources rb = new PDResources();
            rb.put(COSName.getPDFName("A"), a);
            b.setResources(rb);
            PDPage page = page(doc, "/A Do");
            page.getResources().put(COSName.getPDFName("A"), a);

            BufferedImage image = new FigureRenderer(doc, true).renderImage(0);

            assertTrue(painted(image, 15, 792 - 15, 0xFF0000), "A rect painted");
            assertTrue(painted(image, 45, 792 - 45, 0x0000FF), "B rect painted");
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aFiniteNestedChainStillDraws() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFormXObject[] chain = new PDFormXObject[13];
            for (int i = 12; i >= 0; i--) {
                chain[i] = form(doc, i == 12 ? "1 0 0 rg 10 10 20 20 re f" : "/N Do");
                if (i < 12) {
                    PDResources resources = new PDResources();
                    resources.put(COSName.getPDFName("N"), chain[i + 1]);
                    chain[i].setResources(resources);
                }
            }
            PDPage page = page(doc, "/F Do");
            page.getResources().put(COSName.getPDFName("F"), chain[0]);

            BufferedImage image = new FigureRenderer(doc, true).renderImage(0);

            assertTrue(painted(image, 15, 792 - 15, 0xFF0000), "innermost rect painted");
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aSelfInvokingShiftingFormDrawsOnce() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFormXObject form = form(doc, "1 0 0 rg 0 0 10 10 re f /Self Do");
            form.setMatrix(new java.awt.geom.AffineTransform(1, 0, 0, 1, 20, 0));
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("Self"), form);
            form.setResources(resources);
            PDPage page = page(doc, "/F Do");
            page.getResources().put(COSName.getPDFName("F"), form);

            BufferedImage image = new FigureRenderer(doc, true).renderImage(0);

            assertTrue(painted(image, 25, 792 - 5, 0xFF0000), "first level rect painted");
            assertFalse(painted(image, 45, 792 - 5, 0xFF0000), "inner self-invocations left out");
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aSelfFillingTilingPatternDrawsWithoutOverflowing() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDTilingPattern tile = new PDTilingPattern();
            tile.setPaintType(PDTilingPattern.PAINT_COLORED);
            tile.setTilingType(PDTilingPattern.TILING_CONSTANT_SPACING);
            tile.setBBox(new PDRectangle(0, 0, 10, 10));
            tile.setXStep(10);
            tile.setYStep(10);
            PDResources tileResources = new PDResources();
            COSDictionary patterns = new COSDictionary();
            patterns.setItem(COSName.getPDFName("Self"), tile.getCOSObject());
            tileResources.getCOSObject().setItem(COSName.PATTERN, patterns);
            tile.setResources(tileResources);
            write(tile.getContentStream(), "/Pattern cs /Self scn 0 0 10 10 re f");
            PDPage page = page(doc, "/Pattern cs /Self scn 0 0 100 100 re f");
            page.getResources().getCOSObject().setItem(COSName.PATTERN, patterns);

            BufferedImage image = new FigureRenderer(doc, true).renderImage(0);

            assertEquals(792, image.getHeight());
        }
    }
}
