package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.AffineTransform;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class FormCycleProbeTest {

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

    private static PageGraphics read(PDPage page) throws IOException {
        AffineTransform toDisplay = PageReader.displayTransform(page.getCropBox(), 0);
        return GraphicsCollector.read(page, toDisplay, 612, 792, new ParsedStreams());
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aSelfInvokingFormIsPaintedOnceAndPageContentAfterDoStillCounts() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFormXObject form = form(doc, "1 0 0 rg 10 10 20 20 re f /Self Do");
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("Self"), form);
            form.setResources(resources);
            PDPage page = page(doc, "/F Do 0 1 0 rg 100 100 20 20 re f");
            page.getResources().put(COSName.getPDFName("F"), form);

            PageGraphics graphics = read(page);

            assertEquals(2, graphics.fills().size(), "form paint once + page tail paint");
            assertTrue(graphics.fills().stream().anyMatch(f -> f.rgb() == 0x00FF00), "tail rect present");
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aTwoFormCycleIsBoundedAndFiniteNestingStillPaints() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFormXObject a = form(doc, "1 0 0 rg 10 10 20 20 re f /B Do");
            PDFormXObject b = form(doc, "0 0 1 rg 40 40 20 20 re f /A Do");
            PDResources ra = new PDResources();
            ra.put(COSName.getPDFName("B"), b);
            a.setResources(ra);
            PDResources rb = new PDResources();
            rb.put(COSName.getPDFName("A"), a);
            b.setResources(rb);
            PDPage page = page(doc, "/A Do 0 1 0 rg 100 100 20 20 re f");
            page.getResources().put(COSName.getPDFName("A"), a);

            PageGraphics graphics = read(page);

            assertEquals(3, graphics.fills().size(), "A paint + B paint + page tail paint");
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aSelfInvokingShiftingFormIsCollectedOnce() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFormXObject form = form(doc, "1 0 0 rg 0 0 10 10 re f /Self Do");
            form.setMatrix(new java.awt.geom.AffineTransform(1, 0, 0, 1, 20, 0));
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("Self"), form);
            form.setResources(resources);
            PDPage page = page(doc, "/F Do 0 1 0 rg 100 100 20 20 re f");
            page.getResources().put(COSName.getPDFName("F"), form);

            PageGraphics graphics = read(page);

            long redFormFills = graphics.fills().stream().filter(f -> f.rgb() == 0xFF0000).count();
            assertEquals(1, redFormFills, "self-invocation left out once the form is already being read");
            assertTrue(graphics.fills().stream().anyMatch(f -> f.rgb() == 0x00FF00), "tail rect present");
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aFiniteThirteenDeepChainStillPaints() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFormXObject[] chain = new PDFormXObject[13];
            for (int i = 12; i >= 0; i--) {
                String content = i == 12 ? "0 0 1 rg 10 10 20 20 re f" : "/N Do";
                chain[i] = form(doc, content);
                if (i < 12) {
                    PDResources resources = new PDResources();
                    resources.put(COSName.getPDFName("N"), chain[i + 1]);
                    chain[i].setResources(resources);
                }
            }
            PDPage page = page(doc, "/F Do 0 1 0 rg 100 100 20 20 re f");
            page.getResources().put(COSName.getPDFName("F"), chain[0]);

            PageGraphics graphics = read(page);

            assertEquals(2, graphics.fills().size(), "innermost paint + page tail paint");
        }
    }
}
