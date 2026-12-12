package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroupAttributes;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.junit.jupiter.api.Test;

class FormTokensTest {

    private static final class Drawing extends PDFRenderer {

        private final FormTokens forms;

        Drawing(PDDocument doc, FormTokens forms) {
            super(doc);
            this.forms = forms;
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
            return new GuardedRenderer.Drawer(parameters, "a test", null, forms);
        }
    }

    @Test
    void aFormPlacedTwiceDrawsTheSameAndIsParsedOnce() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = page(doc, "q 1 0 0 1 20 20 cm /Fm1 Do Q q 1 0 0 1 120 120 cm /Fm1 Do Q"
                    + " q 1 0 0 1 220 220 cm /Fm2 Do Q 0 0 1 rg 10 250 40 40 re f");
            PDFormXObject form = form(doc, "0 0.5 0 rg " + "0 0 40 40 re f ".repeat(120) + "/Inner Do",
                    new PDRectangle(60, 60));
            form.getResources().put(COSName.getPDFName("Inner"), form(doc, "0 0 1 rg 5 5 20 20 re f",
                    new PDRectangle(30, 30)));
            page.getResources().put(COSName.getPDFName("Fm1"), form);
            page.getResources().put(COSName.getPDFName("Fm2"), form(doc, "0.5 g 10 10 50 50 re f",
                    new PDRectangle(70, 70)));
            assertSameDrawing(doc);
            FormTokens forms = new FormTokens();
            Object[] first = forms.of(form);
            assertNotNull(first);
            assertSame(first, forms.of(form));
        }
    }

    @Test
    void aFormWithAnInlineImageDrawsTheSameButIsNotKept() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = page(doc, "q 50 0 0 50 20 20 cm /Fm1 Do Q q 50 0 0 50 150 150 cm /Fm1 Do Q");
            PDFormXObject form = form(doc, "q BI /W 2 /H 2 /CS /G /BPC 8 ID \u0000ÿÿ\u0000 EI Q", new PDRectangle(2, 2));
            page.getResources().put(COSName.getPDFName("Fm1"), form);
            assertSameDrawing(doc);
            FormTokens forms = new FormTokens();
            assertNull(forms.of(form));
            assertNull(forms.of(form));
        }
    }

    @Test
    void tinyFormsAreNotRecorded() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFormXObject form = form(doc, "0 0.5 0 rg 0 0 40 40 re f", new PDRectangle(60, 60));
            assertNull(new FormTokens().of(form));
        }
    }

    @Test
    void aTransparencyGroupPlacedTwiceDrawsTheSameAndIsParsedOnce() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = page(doc, "q 1 0 0 1 20 20 cm /Fm1 Do Q q 1 0 0 1 120 120 cm /Fm1 Do Q");
            PDTransparencyGroup group = group(doc, "0 0.5 0 rg " + "0 0 40 40 re f ".repeat(120));
            page.getResources().put(COSName.getPDFName("Fm1"), group);
            assertSameDrawing(doc);
            FormTokens forms = new FormTokens();
            Object[] first = forms.of(group);
            assertNotNull(first);
            assertSame(first, forms.of(group));
        }
    }

    @Test
    void fanOutFormsDrawTheSame() throws IOException {
        try (PDDocument doc = GuardedRendererTest.fanOut()) {
            assertSameDrawing(doc);
        }
    }

    private static void assertSameDrawing(PDDocument doc) throws IOException {
        Drawing replaying = new Drawing(doc, new FormTokens());
        for (int i = 0; i < doc.getNumberOfPages(); i++) {
            int[] stock = pixels(new Drawing(doc, null).renderImage(i, 0.5f, ImageType.ARGB));
            assertTrue(Arrays.stream(stock).distinct().count() > 1, "page " + i + " draws something");
            assertArrayEquals(stock, pixels(replaying.renderImage(i, 0.5f, ImageType.ARGB)), "recorded page " + i);
            assertArrayEquals(stock, pixels(replaying.renderImage(i, 0.5f, ImageType.ARGB)), "replayed page " + i);
        }
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    private static PDTransparencyGroup group(PDDocument doc, String content) throws IOException {
        PDTransparencyGroup group = new PDTransparencyGroup(doc);
        group.setBBox(new PDRectangle(60, 60));
        group.setResources(new PDResources());
        COSDictionary attributes = new COSDictionary();
        attributes.setItem(COSName.S, COSName.TRANSPARENCY);
        attributes.setItem(COSName.CS, COSName.DEVICERGB);
        group.setGroup(new PDTransparencyGroupAttributes(attributes));
        write(group.getContentStream(), content);
        return group;
    }

    private static PDPage page(PDDocument doc, String content) throws IOException {
        PDPage page = new PDPage(new PDRectangle(300, 300));
        page.setResources(new PDResources());
        PDStream stream = new PDStream(doc);
        write(stream, content);
        page.setContents(stream);
        doc.addPage(page);
        return page;
    }

    private static PDFormXObject form(PDDocument doc, String content, PDRectangle box) throws IOException {
        PDFormXObject form = new PDFormXObject(doc);
        form.setBBox(box);
        form.setResources(new PDResources());
        write(form.getContentStream(), content);
        return form;
    }

    private static void write(PDStream stream, String content) throws IOException {
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.ISO_8859_1));
        }
    }
}
