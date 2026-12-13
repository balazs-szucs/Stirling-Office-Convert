package stirling.software.officeconvert.svg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.apache.pdfbox.Loader;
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
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToSvg;

import java.nio.file.Path;

class ShadingCacheTest {

    @TempDir
    Path dir;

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

    private static void extend(PDShadingType2 shading) {
        COSArray ends = new COSArray();
        ends.add(COSBoolean.TRUE);
        ends.add(COSBoolean.TRUE);
        shading.setExtend(ends);
    }

    private static PDShadingType2 axial(float[] c0, float[] c1) {
        PDShadingType2 shading = new PDShadingType2(new COSDictionary());
        shading.setShadingType(2);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setCoords(arr(0, 0, 200, 0));
        shading.setFunction(func2(c0, c1));
        extend(shading);
        return shading;
    }

    private static PDShadingType3 radial(float[] c0, float[] c1) {
        PDShadingType3 shading = new PDShadingType3(new COSDictionary());
        shading.setShadingType(3);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setCoords(arr(100, 100, 0, 100, 100, 80));
        shading.setFunction(func2(c0, c1));
        extend(shading);
        return shading;
    }

    private static Rectangle2D area(double x, double y, double w, double h) {
        return new Rectangle2D.Double(x, y, w, h);
    }

    @Test
    void aSharedAxialShadingIsSampledOnceForManyFills() {
        Shades shades = new Shades();
        PDShadingType2 shading = axial(new float[] {1, 0, 0}, new float[] {0, 0, 1});
        AffineTransform toSvg = new AffineTransform(1, 0, 0, -1, 0, 200);
        String first = shades.gradient(shading, toSvg, area(0, 0, 18, 18), "\u0001");
        assertNotNull(first);
        for (int i = 1; i < 200; i++) {
            String body = shades.gradient(shading, toSvg, area((i % 10) * 20, (i / 10) * 9, 18, 18), "\u0001");
            assertEquals(first, body);
        }
        assertEquals(1, shades.sampledCount(), "the shading function is evaluated once");
        assertEquals(1, shades.bodyCount(), "the gradient body is built once");
    }

    @Test
    void aSharedRadialShadingIsSampledOnceForManyFills() {
        Shades shades = new Shades();
        PDShadingType3 shading = radial(new float[] {1, 0, 0}, new float[] {0, 0, 1});
        AffineTransform toSvg = new AffineTransform(1, 0, 0, -1, 0, 200);
        String first = shades.gradient(shading, toSvg, area(0, 0, 18, 18), "\u0001");
        assertNotNull(first);
        assertTrue(first.contains("<radialGradient"));
        for (int i = 1; i < 100; i++) {
            assertEquals(first, shades.gradient(shading, toSvg, area((i % 10) * 20, (i / 10) * 9, 18, 18), "\u0001"));
        }
        assertEquals(1, shades.sampledCount());
        assertEquals(1, shades.bodyCount());
    }

    @Test
    void aSharedSampledFunctionShadingIsSampledOnceForManyFills() throws Exception {
        Shades shades = new Shades();
        PDShadingType2 shading;
        try (PDDocument doc = new PDDocument()) {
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
                    data[i * 3] = (byte) i;
                    data[i * 3 + 1] = (byte) (255 - i);
                    data[i * 3 + 2] = 7;
                }
                out.write(data);
            }
            shading = new PDShadingType2(new COSDictionary());
            shading.setShadingType(2);
            shading.setColorSpace(PDDeviceRGB.INSTANCE);
            shading.setCoords(arr(0, 0, 200, 0));
            shading.setFunction(new PDFunctionType0(stream));
            extend(shading);
            AffineTransform toSvg = new AffineTransform(1, 0, 0, -1, 0, 200);
            String first = shades.gradient(shading, toSvg, area(0, 0, 18, 18), "\u0001");
            assertNotNull(first);
            for (int i = 1; i < 100; i++) {
                assertEquals(first, shades.gradient(shading, toSvg, area((i % 10) * 20, (i / 10) * 9, 18, 18),
                        "\u0001"));
            }
        }
        assertEquals(1, shades.sampledCount(), "the sampled function stream is read once");
        assertEquals(1, shades.bodyCount());
    }

    @Test
    void distinctShadingsAreSampledSeparately() {
        Shades shades = new Shades();
        PDShadingType2 redBlue = axial(new float[] {1, 0, 0}, new float[] {0, 0, 1});
        PDShadingType2 greenYellow = axial(new float[] {0, 1, 0}, new float[] {1, 1, 0});
        AffineTransform toSvg = new AffineTransform(1, 0, 0, -1, 0, 200);
        String first = shades.gradient(redBlue, toSvg, area(0, 0, 18, 18), "\u0001");
        String second = shades.gradient(greenYellow, toSvg, area(0, 0, 18, 18), "\u0001");
        assertNotNull(first);
        assertNotNull(second);
        assertNotEquals(first, second);
        assertTrue(first.contains("#ff0000") && first.contains("#0000ff"), first);
        assertTrue(second.contains("#00ff00") && second.contains("#ffff00"), second);
        for (int i = 0; i < 20; i++) {
            assertEquals(first, shades.gradient(redBlue, toSvg, area(20, 0, 18, 18), "\u0001"));
            assertEquals(second, shades.gradient(greenYellow, toSvg, area(40, 0, 18, 18), "\u0001"));
        }
        assertEquals(2, shades.sampledCount(), "each distinct shading is sampled once");
    }

    @Test
    void aTransformChangeRebuildsTheBodyWithoutResampling() {
        Shades shades = new Shades();
        PDShadingType2 shading = axial(new float[] {1, 0, 0}, new float[] {0, 0, 1});
        AffineTransform firstTransform = new AffineTransform(1, 0, 0, -1, 0, 200);
        AffineTransform secondTransform = new AffineTransform(2, 0, 0, -2, 10, 400);
        String first = shades.gradient(shading, firstTransform, area(0, 0, 18, 18), "\u0001");
        String second = shades.gradient(shading, secondTransform, area(0, 0, 18, 18), "\u0001");
        assertNotNull(first);
        assertNotNull(second);
        assertNotEquals(first, second, "the gradientTransform follows the new transform");
        assertTrue(second.contains("matrix(2 0 0 -2 10 400)"), second);
        // An area past the end of the axis also rebuilds, still without resampling.
        String pastEnd = shades.gradient(shading, firstTransform, area(190, 0, 100, 18), "\u0001");
        assertNotNull(pastEnd);
        assertEquals(1, shades.sampledCount());
        assertEquals(pastEnd, shades.gradient(shading, firstTransform, area(180, 20, 110, 18), "\u0001"));
        assertEquals(1, shades.sampledCount());
    }

    @Test
    void anInvalidShadingIsNotResampledAndPaintsNoGradient() {
        Shades shades = new Shades();
        PDShadingType2 shading = axial(new float[] {1, 0, 0}, new float[] {0, 0, 1});
        COSDictionary broken = new COSDictionary();
        broken.setInt(COSName.FUNCTION_TYPE, 99);
        shading.getCOSObject().setItem(COSName.FUNCTION, broken);
        AffineTransform toSvg = new AffineTransform(1, 0, 0, -1, 0, 200);
        assertNull(shades.gradient(shading, toSvg, area(0, 0, 18, 18), "\u0001"));
        for (int i = 0; i < 20; i++) {
            assertNull(shades.gradient(shading, toSvg, area(20, 20, 18, 18), "\u0001"));
        }
        assertEquals(1, shades.sampledCount(), "the broken function is only attempted once");
    }

    @Test
    void manyFillsOfOnePatternShareOneGradientDefinition() throws Exception {
        Path pdf = dir.resolve("many.pdf");
        try (PDDocument doc = manyFills()) {
            doc.save(pdf.toFile());
        }
        String svg;
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
            svg = out.toString(StandardCharsets.UTF_8);
        }
        assertEquals(1, count(svg, "<linearGradient"), svg);
        assertEquals(500, count(svg, "<path"), svg);
        assertTrue(svg.contains("fill=\"url(#g1)\""), svg);
    }

    @Test
    void theSyntheticFixtureConvertsByteIdentically() throws Exception {
        byte[] pdfBytes;
        byte[] expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/shading-cache/input.pdf")) {
            assertNotNull(in, "synth/shading-cache/input.pdf");
            pdfBytes = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/shading-cache/output.svg")) {
            assertNotNull(in, "synth/shading-cache/output.svg");
            expected = in.readAllBytes();
        }
        assertNotNull(getClass().getResourceAsStream("/synth/shading-cache/README.txt"));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
        }
        assertTrue(Arrays.equals(expected, out.toByteArray()),
                "fixture SVG differs: expected " + expected.length + " bytes, got " + out.size());
    }

    @Test
    void anInvalidPatternFillStillProducesASvgPage() throws Exception {
        Path pdf = dir.resolve("invalid.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(200, 200));
            page.setResources(new PDResources());
            doc.addPage(page);
            PDShadingType2 shading = axial(new float[] {1, 0, 0}, new float[] {0, 0, 1});
            COSDictionary broken = new COSDictionary();
            broken.setInt(COSName.FUNCTION_TYPE, 99);
            shading.getCOSObject().setItem(COSName.FUNCTION, broken);
            PDShadingPattern pattern = new PDShadingPattern();
            pattern.setShading(shading);
            COSName name = page.getResources().add(pattern);
            PDStream content = new PDStream(doc);
            StringBuilder body = new StringBuilder("/Pattern cs /" + name.getName() + " scn\n");
            for (int i = 0; i < 20; i++) {
                body.append((i % 5) * 30).append(' ').append(10 + (i / 5) * 30).append(" 20 20 re f\n");
            }
            try (OutputStream os = content.createOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(content);
            doc.save(pdf.toFile());
        }
        String svg;
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
            svg = out.toString(StandardCharsets.UTF_8);
        }
        assertTrue(svg.contains("</svg>"), svg);
        assertEquals(0, count(svg, "<linearGradient"), svg);
    }

    private static PDDocument manyFills() throws Exception {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(600, 600));
        page.setResources(new PDResources());
        doc.addPage(page);
        PDShadingType2 shading = axial(new float[] {1, 0, 0}, new float[] {0, 0, 1});
        shading.setCoords(arr(0, 0, 600, 0));
        PDShadingPattern pattern = new PDShadingPattern();
        pattern.setShading(shading);
        COSName name = page.getResources().add(pattern);
        StringBuilder content = new StringBuilder("/Pattern cs /" + name.getName() + " scn\n");
        for (int i = 0; i < 500; i++) {
            content.append((i % 25) * 24).append(' ').append((i / 25) * 24).append(" 20 20 re f\n");
        }
        PDStream stream = new PDStream(doc);
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.toString().getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(stream);
        return doc;
    }

    private static int count(String text, String needle) {
        int count = 0;
        int at = 0;
        while ((at = text.indexOf(needle, at)) >= 0) {
            count++;
            at += needle.length();
        }
        return count;
    }
}
