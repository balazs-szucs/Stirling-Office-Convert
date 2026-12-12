package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertTrue;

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

class CollectorFormDepthTest {

    private static void write(PDStream stream, String text) throws IOException {
        try (OutputStream out = stream.createOutputStream()) {
            out.write(text.getBytes(StandardCharsets.ISO_8859_1));
        }
    }

    private static PDDocument selfInvoking(String body) throws IOException {
        PDDocument doc = new PDDocument();
        PDFormXObject form = new PDFormXObject(doc);
        form.setBBox(new PDRectangle(100, 100));
        write(form.getContentStream(), body);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("Self"), form);
        form.setResources(resources);
        PDPage page = new PDPage(PDRectangle.LETTER);
        page.setResources(new PDResources());
        PDStream stream = new PDStream(doc);
        write(stream, "90 90 100 100 re f /F Do");
        page.setContents(stream);
        page.getResources().put(COSName.getPDFName("F"), form);
        doc.addPage(page);
        return doc;
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void aSelfInvokingFormIsCollectedWithoutOverflowing() throws IOException {
        try (PDDocument doc = selfInvoking("0 0 10 10 re f /Self Do")) {
            PageGraphics g = read(doc);
            assertTrue(g.fills().size() + g.rules().size() > 0, "content before the cycle is kept");
        }
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void aSelfFanningOutFormIsCollectedWithoutOverflowing() throws IOException {
        try (PDDocument doc = selfInvoking("0 0 10 10 re f " + "/Self Do ".repeat(100))) {
            PageGraphics g = read(doc);
            assertTrue(g.fills().size() + g.rules().size() > 0, "content before the cycle is kept");
        }
    }

    private static PageGraphics read(PDDocument doc) throws IOException {
        PDPage page = doc.getPage(0);
        return GraphicsCollector.read(page, PageReader.displayTransform(page.getCropBox(), 0), 612, 792,
                new ParsedStreams());
    }
}
