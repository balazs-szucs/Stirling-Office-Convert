package stirling.software.officeconvert.slides;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.optionalcontent.PDOptionalContentGroup;
import org.apache.pdfbox.pdmodel.graphics.optionalcontent.PDOptionalContentProperties;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.layout.Box;

/**
 * {@code /Usage/Zoom} ranges decide visibility at the magnification a raster is
 * baked at: below the minimum or above the maximum the content is not drawn.
 */
class ArtZoomUsageTest {

    @Test
    void zoomRangesDecideAtTheRenderScale() throws Exception {
        try (PDDocument doc = zoomDoc()) {
            ArtRenderer renderer = new ArtRenderer(doc);
            AffineTransform toDisplay = new AffineTransform(1, 0, 0, -1, 0, 405);
            Box page = new Box(0, 0, 720, 405);

            BufferedImage at100 = renderer.render(doc.getPage(0), 0, toDisplay, page, 1f, order -> true, List.of());
            assertPixel(at100, 100, 150, 0x00C000, "always group at 100%");
            assertNoPixel(at100, 300, 150, 0xFF0000, "zoom-min group (min 2) at 100%");
            assertPixel(at100, 500, 150, 0x0000FF, "zoom-max group (max 1.5) at 100%");

            BufferedImage at300 = renderer.render(doc.getPage(0), 0, toDisplay, page, 3f, order -> true, List.of());
            assertPixel(at300, 100, 150, 0x00C000, "always group at 300%");
            assertPixel(at300, 300, 150, 0xFF0000, "zoom-min group (min 2) at 300%");
            assertNoPixel(at300, 500, 150, 0x0000FF, "zoom-max group (max 1.5) at 300%");
        }
    }

    private static PDDocument zoomDoc() throws Exception {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(720, 405));
        PDResources resources = new PDResources();
        page.setResources(resources);
        doc.addPage(page);
        PDOptionalContentProperties layers = new PDOptionalContentProperties();
        COSDictionary named = new COSDictionary();
        resources.getCOSObject().setItem(COSName.PROPERTIES, named);
        String[] keys = {"ZA", "ZM", "ZX"};
        for (int i = 0; i < keys.length; i++) {
            PDOptionalContentGroup group = new PDOptionalContentGroup(keys[i]);
            layers.addGroup(group);
            layers.setGroupEnabled(group, true);
            named.setItem(COSName.getPDFName(keys[i]), group);
            if (i > 0) {
                COSDictionary zoom = new COSDictionary();
                zoom.setItem(COSName.getPDFName(i == 1 ? "min" : "max"), new COSFloat(i == 1 ? 2.0f : 1.5f));
                COSDictionary usage = new COSDictionary();
                usage.setItem(COSName.getPDFName("Zoom"), zoom);
                group.getCOSObject().setItem(COSName.getPDFName("Usage"), usage);
            }
        }
        doc.getDocumentCatalog().setOCProperties(layers);
        String content = "/OC /ZA BDC 0 0.75 0 rg 50 100 100 100 re f EMC "
                + "/OC /ZM BDC 1 0 0 rg 250 100 100 100 re f EMC "
                + "/OC /ZX BDC 0 0 1 rg 450 100 100 100 re f EMC";
        PDStream stream = new PDStream(doc);
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(stream);
        return doc;
    }

    // Samples the point named in PDF coordinates (origin bottom-left, page 720x405).
    private static int pixel(BufferedImage image, int x, int y) {
        int scale = image.getWidth() / 720;
        return image.getRGB(x * scale + scale / 2, (405 - y) * scale + scale / 2) & 0xFFFFFF;
    }

    private static void assertPixel(BufferedImage image, int x, int y, int rgb, String what) {
        int actual = pixel(image, x, y);
        assertTrue(close(actual, rgb), what + ": expected ~" + hex(rgb) + " got " + hex(actual));
    }

    private static void assertNoPixel(BufferedImage image, int x, int y, int rgb, String what) {
        int actual = pixel(image, x, y);
        assertTrue(!close(actual, rgb), what + ": expected no " + hex(rgb) + " got " + hex(actual));
    }

    private static boolean close(int a, int b) {
        return Math.abs(((a >> 16) & 0xFF) - ((b >> 16) & 0xFF)) <= 24
                && Math.abs(((a >> 8) & 0xFF) - ((b >> 8) & 0xFF)) <= 24
                && Math.abs((a & 0xFF) - (b & 0xFF)) <= 24;
    }

    private static String hex(int rgb) {
        return String.format("#%06x", rgb);
    }
}
