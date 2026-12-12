package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToSvg;
import stirling.software.officeconvert.extract.PageGraphics.Fill;

class FormBBoxTest {

    @TempDir
    Path dir;

    // A form whose BBox is smaller than its content is clipped to the BBox (MuPDF agrees).
    @Test
    void aLyingBBoxClipsTheForm() throws IOException {
        try (PDDocument doc = form(new PDRectangle(50, 50), false, "1 0 0 rg 0 0 200 200 re f")) {
            BufferedImage image = new GuardedRenderer(doc, "test").draw(0, 1f, ImageType.RGB);
            assertEquals(0xFF0000, pixel(image, 25, 25));
            assertEquals(0xFFFFFF, pixel(image, 100, 100));
            List<Fill> fills = fills(doc);
            assertEquals(1, fills.size());
            Fill fill = fills.getFirst();
            assertEquals(0xFF0000, fill.rgb());
            assertTrue(fill.right() <= 50.5f, fills.toString());
            assertTrue(fill.bottom() - fill.top() <= 50.5f, fills.toString());
        }
    }

    // A transparency group with no BBox paints nothing anywhere (MuPDF and the raster drop it);
    // a plain form with no BBox still paints, unclipped.
    @Test
    void aGroupWithoutABBoxPaintsNothingButAPlainFormDoes() throws IOException {
        try (PDDocument doc = form(null, true, "1 0 0 rg 0 0 200 200 re f")) {
            BufferedImage image = new GuardedRenderer(doc, "test").draw(0, 1f, ImageType.RGB);
            assertEquals(0xFFFFFF, pixel(image, 25, 25));
            assertTrue(fills(doc).isEmpty());
            assertFalse(svg(doc).contains("#ff0000"));
        }
        try (PDDocument doc = form(null, false, "1 0 0 rg 0 0 200 200 re f")) {
            BufferedImage image = new GuardedRenderer(doc, "test").draw(0, 1f, ImageType.RGB);
            assertEquals(0xFF0000, pixel(image, 100, 100));
            List<Fill> fills = fills(doc);
            assertEquals(1, fills.size());
            assertTrue(fills.getFirst().right() > 199f, fills.toString());
            assertTrue(svg(doc).contains("#ff0000"));
        }
    }

    // The form Matrix maps the BBox: BBox [0 0 25 25] at 2x clips to the device square 50x50.
    @Test
    void theMatrixMapsTheBBox() throws IOException {
        try (PDDocument doc = form(new PDRectangle(25, 25), false, "1 0 0 rg 0 0 100 100 re f", 2f)) {
            BufferedImage image = new GuardedRenderer(doc, "test").draw(0, 1f, ImageType.RGB);
            assertEquals(0xFF0000, pixel(image, 25, 25));
            assertEquals(0xFFFFFF, pixel(image, 100, 100));
            List<Fill> fills = fills(doc);
            assertEquals(1, fills.size());
            assertTrue(fills.getFirst().right() <= 50.5f, fills.toString());
            assertTrue(fills.getFirst().bottom() - fills.getFirst().top() <= 50.5f, fills.toString());
        }
    }

    private static int pixel(BufferedImage image, int x, int y) {
        return image.getRGB(x, image.getHeight() - 1 - y) & 0xFFFFFF;
    }

    private static List<Fill> fills(PDDocument doc) throws IOException {
        List<PageData> pages = new ArrayList<>();
        new PageReader(doc).read(0, 0, true, pages::add);
        return pages.getFirst().graphics().fills();
    }

    private String svg(PDDocument doc) throws IOException {
        Path pdf = dir.resolve("page.pdf");
        Path target = dir.resolve("page.svg");
        Files.deleteIfExists(target);
        doc.save(pdf.toFile());
        PdfToSvg.convert(pdf, target, PdfToSvg.Options.defaults());
        return Files.readString(target);
    }

    private static PDDocument form(PDRectangle bbox, boolean group, String content) throws IOException {
        return form(bbox, group, content, 1f);
    }

    private static PDDocument form(PDRectangle bbox, boolean group, String content, float scale)
            throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(200, 200));
        doc.addPage(page);
        PDFormXObject form = new PDFormXObject(doc);
        if (bbox != null) {
            form.setBBox(bbox);
        }
        if (scale != 1f) {
            form.setMatrix(new java.awt.geom.AffineTransform(scale, 0, 0, scale, 0, 0));
        }
        if (group) {
            COSDictionary attributes = new COSDictionary();
            attributes.setItem(COSName.S, COSName.TRANSPARENCY);
            attributes.setItem(COSName.CS, COSName.DEVICERGB);
            attributes.setBoolean(COSName.I, true);
            form.getCOSObject().setItem(COSName.GROUP, attributes);
        }
        try (OutputStream out = form.getContentStream().createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F1"), form);
        page.setResources(resources);
        PDStream stream = new PDStream(doc);
        try (OutputStream out = stream.createOutputStream()) {
            out.write("/F1 Do".getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(stream);
        return doc;
    }
}
