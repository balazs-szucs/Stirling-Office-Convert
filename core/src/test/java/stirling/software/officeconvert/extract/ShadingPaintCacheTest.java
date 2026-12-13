package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType0;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType2;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDShadingPattern;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType2;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;

class ShadingPaintCacheTest {

    private static COSArray arr(float... values) {
        COSArray array = new COSArray();
        for (float v : values) {
            array.add(new COSFloat(v));
        }
        return array;
    }

    private static PDFunctionType2 func2(float[] c0, float[] c1) {
        COSDictionary function = new COSDictionary();
        function.setInt(COSName.FUNCTION_TYPE, 2);
        function.setItem(COSName.DOMAIN, arr(0, 1));
        function.setItem(COSName.C0, arr(c0));
        function.setItem(COSName.C1, arr(c1));
        function.setInt(COSName.N, 1);
        return new PDFunctionType2(function);
    }

    private static PDShadingType2 axial(PDDocument doc, float[] c0, float[] c1, boolean sampled)
            throws Exception {
        PDShadingType2 shading = new PDShadingType2(new COSDictionary());
        shading.setShadingType(2);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setCoords(arr(0, 0, 600, 0));
        if (sampled) {
            COSStream stream = doc.getDocument().createCOSStream();
            stream.setInt(COSName.FUNCTION_TYPE, 0);
            stream.setItem(COSName.DOMAIN, arr(0, 1));
            stream.setItem(COSName.RANGE, arr(0, 1, 0, 1, 0, 1));
            COSArray size = new COSArray();
            size.add(new COSFloat(256));
            stream.setItem(COSName.SIZE, size);
            stream.setInt(COSName.BITS_PER_SAMPLE, 8);
            try (OutputStream out = stream.createOutputStream()) {
                byte[] data = new byte[256 * 3];
                for (int i = 0; i < 256; i++) {
                    data[i * 3] = (byte) Math.round(c0[0] * 255 + (c1[0] - c0[0]) * i / 255f * 255);
                    data[i * 3 + 1] = (byte) Math.round(c0[1] * 255 + (c1[1] - c0[1]) * i / 255f * 255);
                    data[i * 3 + 2] = (byte) Math.round(c0[2] * 255 + (c1[2] - c0[2]) * i / 255f * 255);
                }
                out.write(data);
            }
            shading.setFunction(new PDFunctionType0(stream));
        } else {
            shading.setFunction(func2(c0, c1));
        }
        COSArray ends = new COSArray();
        ends.add(COSBoolean.TRUE);
        ends.add(COSBoolean.TRUE);
        shading.setExtend(ends);
        return shading;
    }

    private static PDShadingPattern pattern(PDPage page, PDShadingType2 shading) {
        PDShadingPattern pattern = new PDShadingPattern();
        pattern.setShading(shading);
        return pattern;
    }

    private static void content(PDDocument doc, PDPage page, String body) throws Exception {
        PDStream stream = new PDStream(doc);
        try (OutputStream out = stream.createOutputStream()) {
            out.write(body.getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(stream);
    }

    private static int pixel(BufferedImage image, int x, int y) {
        return image.getRGB(x, y) & 0xFFFFFF;
    }

    private static boolean close(int rgb, int r, int g, int b, int tolerance) {
        return Math.abs((rgb >> 16 & 0xFF) - r) <= tolerance
                && Math.abs((rgb >> 8 & 0xFF) - g) <= tolerance
                && Math.abs((rgb & 0xFF) - b) <= tolerance;
    }

    @Test
    void aSharedSampledShadingBuildsOnePaintAndOneContextForManyFills() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(600, 600));
            page.setResources(new PDResources());
            doc.addPage(page);
            COSName name = page.getResources().add(pattern(page, axial(doc,
                    new float[] {1, 0, 0}, new float[] {0, 0, 1}, true)));
            StringBuilder body = new StringBuilder("/Pattern cs /" + name.getName() + " scn\n");
            for (int i = 0; i < 500; i++) {
                body.append((i % 25) * 24).append(' ').append((i / 25) * 24).append(" 20 20 re f\n");
            }
            content(doc, page, body.toString());

            GuardedRenderer renderer = new GuardedRenderer(doc, "a test");
            BufferedImage image = renderer.draw(0, 1f, ImageType.RGB);
            assertEquals(1, renderer.shadingPaintConstructions(), "one shading paint for 500 fills");
            assertEquals(1, renderer.shadingContextConstructions(), "one shading context for 500 fills");
            // PDF coordinates are flipped by the renderer: page bottom is last row here.
            assertTrue(close(pixel(image, 5, 599 - 5), 255, 0, 0, 12), "left edge is red");
            assertTrue(close(pixel(image, 624 - 30, 599 - 5), 0, 0, 255, 25), "right side approaches blue");
        }
    }

    @Test
    void distinctShadingsBuildSeparatePaintsAndContexts() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(600, 600));
            page.setResources(new PDResources());
            doc.addPage(page);
            COSName first = page.getResources().add(pattern(page, axial(doc,
                    new float[] {1, 0, 0}, new float[] {0, 0, 1}, false)));
            COSName second = page.getResources().add(pattern(page, axial(doc,
                    new float[] {0, 1, 0}, new float[] {1, 1, 0}, false)));
            StringBuilder body = new StringBuilder();
            body.append("/Pattern cs /").append(first.getName()).append(" scn\n");
            body.append("0 500 600 90 re f\n");
            body.append("/Pattern cs /").append(second.getName()).append(" scn\n");
            body.append("0 0 600 90 re f\n");
            for (int i = 0; i < 100; i++) {
                body.append("/Pattern cs /").append(first.getName()).append(" scn ")
                        .append((i % 10) * 60).append(' ').append(100 + (i / 10) * 40).append(" 20 20 re f\n");
            }
            content(doc, page, body.toString());

            GuardedRenderer renderer = new GuardedRenderer(doc, "a test");
            BufferedImage image = renderer.draw(0, 1f, ImageType.RGB);
            assertEquals(2, renderer.shadingPaintConstructions());
            // Two shadings at band size, plus the first shading again at small-rect size.
            assertEquals(3, renderer.shadingContextConstructions());
            assertTrue(close(pixel(image, 5, 599 - 545), 255, 0, 0, 12), "top band is the first shading");
            assertTrue(close(pixel(image, 5, 599 - 45), 0, 255, 0, 12), "bottom band is the second shading");
        }
    }

    @Test
    void aTransformChangeRebuildsTheContextWithoutRebuildingThePaint() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(600, 600));
            page.setResources(new PDResources());
            doc.addPage(page);
            COSName name = page.getResources().add(pattern(page, axial(doc,
                    new float[] {1, 0, 0}, new float[] {0, 0, 1}, false)));
            String body = "/Pattern cs /" + name.getName() + " scn\n"
                    + "0 0 300 300 re f\n"
                    + "q 2 0 0 2 0 300 cm 0 0 150 150 re f Q\n"
                    + "q 1 0 0 1 200 0 cm 0 300 100 100 re f Q\n";
            content(doc, page, body);

            GuardedRenderer renderer = new GuardedRenderer(doc, "a test");
            BufferedImage image = renderer.draw(0, 1f, ImageType.RGB);
            assertEquals(1, renderer.shadingPaintConstructions(), "the paint is transform independent");
            assertTrue(renderer.shadingContextConstructions() >= 2,
                    "contexts are rebuilt for new transforms, got " + renderer.shadingContextConstructions());
            assertTrue(close(pixel(image, 5, 599 - 5), 255, 0, 0, 12), "first fill is red at the left");
        }
    }

    @Test
    void anInvalidShadingBuildsOnePaintAndLeavesThePageBlankThere() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(200, 200));
            page.setResources(new PDResources());
            doc.addPage(page);
            PDShadingType2 shading = axial(doc, new float[] {1, 0, 0}, new float[] {0, 0, 1}, false);
            shading.getCOSObject().removeItem(COSName.FUNCTION);
            COSName name = page.getResources().add(pattern(page, shading));
            StringBuilder body = new StringBuilder("/Pattern cs /" + name.getName() + " scn\n");
            for (int i = 0; i < 20; i++) {
                body.append((i % 5) * 40).append(' ').append((i / 5) * 40).append(" 30 30 re f\n");
            }
            content(doc, page, body.toString());

            GuardedRenderer renderer = new GuardedRenderer(doc, "a test");
            BufferedImage image = renderer.draw(0, 1f, ImageType.RGB);
            assertEquals(1, renderer.shadingPaintConstructions());
            assertEquals(255, pixel(image, 15, 199 - 15) >> 16 & 0xFF, "invalid shading paints nothing");
            assertEquals(255, pixel(image, 15, 199 - 15) & 0xFF);
        }
    }
}
