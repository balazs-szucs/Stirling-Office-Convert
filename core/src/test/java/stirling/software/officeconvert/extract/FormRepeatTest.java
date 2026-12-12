package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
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
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** A form that invokes itself (directly, or fanned out x100 in its own content) recurses without bound. */
class FormRepeatTest {

    private static final class Watched extends GuardedRenderer {
        private Drawer drawer;

        Watched(PDDocument doc) throws IOException {
            super(doc, "a test");
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
            drawer = new Drawer(parameters, "a test");
            return drawer;
        }
    }

    private static PDFormXObject form(PDDocument doc, String content) throws IOException {
        PDFormXObject form = new PDFormXObject(doc);
        form.setBBox(new PDRectangle(10, 10));
        write(form, content);
        return form;
    }

    private static void self(PDFormXObject form) {
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("Self"), form);
        form.setResources(resources);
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

    private static void write(PDStream stream, String text) throws IOException {
        try (OutputStream out = stream.createOutputStream()) {
            out.write(text.getBytes(StandardCharsets.ISO_8859_1));
        }
    }

    private static void write(PDFormXObject form, String text) throws IOException {
        write(form.getContentStream(), text);
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aFormInvokedOverAndOverIsLeftOutPastTheRepeatCap() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFormXObject form = form(doc, "0 0 10 10 re f");
            PDPage page = page(doc, "/F Do ".repeat(1100));
            page.getResources().put(COSName.getPDFName("F"), form);
            Watched renderer = new Watched(doc);
            BufferedImage image = renderer.draw(0, 0.25f, ImageType.RGB);
            assertTrue(image.getWidth() > 0);
            assertTrue(renderer.drawer.leftOut());
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aSelfInvokingFormDrawsWithoutOverflowing() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFormXObject form = form(doc, "0 0 10 10 re f /Self Do");
            self(form);
            PDPage page = page(doc, "/F Do");
            page.getResources().put(COSName.getPDFName("F"), form);
            Watched renderer = new Watched(doc);
            BufferedImage image = renderer.draw(0, 0.25f, ImageType.RGB);
            assertTrue(image.getWidth() > 0);
            assertTrue(renderer.drawer.leftOut());
        }
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void aSelfFanningOutFormDrawsPromptly() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFormXObject form = form(doc, "0 0 10 10 re f " + "/Self Do ".repeat(100));
            self(form);
            PDPage page = page(doc, "/F Do");
            page.getResources().put(COSName.getPDFName("F"), form);
            Watched renderer = new Watched(doc);
            BufferedImage image = renderer.draw(0, 0.25f, ImageType.RGB);
            assertTrue(image.getWidth() > 0);
            assertTrue(renderer.drawer.leftOut());
        }
    }
}
