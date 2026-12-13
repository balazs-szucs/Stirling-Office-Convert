package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.function.PDFunction;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceN;
import org.apache.pdfbox.pdmodel.graphics.color.PDSeparation;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Total-ink handling for Separation/DeviceN spaces in the optimizer.
 *
 * <p>The synth trio in {@code synth/gcr-optimize/} carries a Separation and a
 * four-colourant DeviceN whose DeviceCMYK alternate transforms both reach
 * [1 1 1 1] (400% total ink) at full tint, an RGB-alternate DeviceN, and
 * direct DeviceCMYK fills. The structural rewrite preserves the spot spaces
 * (and therefore the 400%), so the default optimize run must say so in a
 * named warning instead of passing it on silently. The conversions the
 * optimizer does perform go through rendered RGB and are bounded: gray
 * scale emits DeviceGray (at most 100% K ink) and rendered-pixel CMYK
 * estimates never exceed the 300% no-GCR ceiling. PDFBox 3.0.8 has no CMYK
 * render type, so press ink is measured by evaluating the tint transform,
 * and rendered RGB is used for the pixel-side bounds.
 */
class InkLimitTest {

    @TempDir
    Path dir;

    @Test
    void preservedSpotSpacesOver300PercentAreNamedNotSilent() throws Exception {
        Path in = resource("input.pdf");
        Path out = dir.resolve("out.pdf");

        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults());

        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("2 Separation/DeviceN colour spaces")
                && w.contains("more than 300% total ink") && w.contains("CMYK alternate")
                && w.contains("does not cap spot-colour ink")), result.warnings().toString());
        Pages.assertSameRendering(in, out);
        Pages.assertSameRendering(resource("output.pdf"), out);

        Map<String, Float> sums = fullTintAlternateSums(out);
        assertTrue(Math.abs(sums.getOrDefault("SepCMYK", -1f) - 4f) < 1e-6, sums.toString());
        assertTrue(Math.abs(sums.getOrDefault("DevNCMYK", -1f) - 4f) < 1e-6, sums.toString());
        assertTrue(Math.abs(sums.getOrDefault("DevNRGB", -1f)) < 1e-6, sums.toString());

        BufferedImage rendered = render(out);
        // Full-tint spot rects and the direct 1 1 1 1 k fill all draw black.
        assertEquals(0x000000, centre(rendered, 50, 350));
        assertEquals(0x000000, centre(rendered, 150, 350));
        assertEquals(0x000000, centre(rendered, 50, 80));
        int cyan = centre(rendered, 150, 80);
        assertTrue((cyan >> 16 & 0xFF) == 0 && (cyan >> 8 & 0xFF) > 100 && (cyan & 0xFF) > 200,
                "direct cyan fill must draw cyan-dominant, was " + Integer.toHexString(cyan));
        assertEquals(0x00ff00, centre(rendered, 50, 170));
        assertEquals(0x000000, centre(rendered, 150, 170));
        assertTrue(noBlackGenerationInk(centre(rendered, 50, 260)) <= 3.0,
                "half-tint separation rendered estimate must stay within 300%");
        assertTrue(noBlackGenerationInk(centre(rendered, 150, 260)) <= 3.0,
                "quarter-tint DeviceN rendered estimate must stay within 300%");
    }

    @Test
    void grayscaleConversionBoundsSpotInkToGray() throws Exception {
        Path in = resource("input.pdf");
        Path out = dir.resolve("gray.pdf");

        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().grayscale(true));

        assertFalse(result.warnings().stream().anyMatch(w -> w.contains("total ink")),
                result.warnings().toString());
        BufferedImage rendered = render(out);
        for (int y = 0; y < rendered.getHeight(); y++) {
            for (int x = 0; x < rendered.getWidth(); x++) {
                int pixel = rendered.getRGB(x, y);
                int r = pixel >> 16 & 0xFF;
                int g = pixel >> 8 & 0xFF;
                int b = pixel & 0xFF;
                assertTrue(r == g && g == b, "grayscale output must render neutral, saw "
                        + Integer.toHexString(pixel) + " at " + x + "," + y);
            }
        }
        assertEquals(0, centre(rendered, 50, 350));
        assertEquals(0, centre(rendered, 150, 350));
        int cyanFill = centre(rendered, 150, 80) >> 16 & 0xFF;
        assertTrue(cyanFill > 160 && cyanFill < 195,
                "direct cyan fill must become a light gray, was " + cyanFill);
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            java.util.List<String> spaces = new java.util.ArrayList<>();
            doc.getPage(0).getResources().getColorSpaceNames().forEach(n -> spaces.add(n.getName()));
            assertFalse(spaces.contains("SepCMYK"), spaces.toString());
            assertFalse(spaces.contains("DevNCMYK"), spaces.toString());
        }
    }

    @Test
    void aSeparationWithinTheInkLimitIsNotWarned() throws Exception {
        Path in = dir.resolve("low-ink.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            page.setResources(new PDResources());
            COSDictionary function = new COSDictionary();
            function.setInt(COSName.FUNCTION_TYPE, 2);
            function.setItem(COSName.DOMAIN, floats(0, 1));
            function.setItem(COSName.C0, floats(0, 0, 0, 0));
            function.setItem(COSName.C1, floats(0.25f, 0.25f, 0.25f, 0));
            function.setInt(COSName.N, 1);
            COSArray separation = new COSArray();
            separation.add(COSName.SEPARATION);
            separation.add(COSName.getPDFName("Spot"));
            separation.add(COSName.DEVICECMYK);
            separation.add(function);
            COSDictionary spaces = new COSDictionary();
            spaces.setItem(COSName.getPDFName("CS0"), separation);
            page.getResources().getCOSObject().setItem(COSName.COLORSPACE, spaces);
            COSStream content = doc.getDocument().createCOSStream();
            try (OutputStream os = content.createOutputStream()) {
                os.write("/CS0 cs 1 scn 0 0 10 10 re f".getBytes(StandardCharsets.ISO_8859_1));
            }
            page.getCOSObject().setItem(COSName.CONTENTS, content);
            doc.save(in.toFile());
        }
        Path out = dir.resolve("low-ink-out.pdf");

        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults());

        assertFalse(result.warnings().stream().anyMatch(w -> w.contains("total ink")),
                result.warnings().toString());
        Pages.assertSameRendering(in, out);
    }

    @Test
    void aDeviceNImageIsBoundedByTheGrayConversionAndWarnedWhenKept() throws Exception {
        byte[] samples = new byte[64 * 64 * 4];
        Arrays.fill(samples, (byte) 0xFF);
        RawPdf raw = RawPdf.page("/XObject<</Im0 5 0 R>>", "q 64 0 0 64 0 0 cm /Im0 Do Q");
        assertEquals(5, raw.add(RawPdf.stream("/Type/XObject/Subtype/Image/Width 64/Height 64"
                + "/BitsPerComponent 8/ColorSpace[/DeviceN[/SpotA /SpotB /SpotC /SpotD]"
                + "/DeviceCMYK 6 0 R]", samples)));
        assertEquals(6, raw.add(RawPdf.stream("/FunctionType 4/Domain[0 1 0 1 0 1 0 1]"
                + "/Range[0 1 0 1 0 1 0 1]", "{ add add add dup dup dup }")));
        Path in = raw.write(dir, "devicen-image");

        Path kept = dir.resolve("devicen-image-kept.pdf");
        PdfOptimizer.Result keptResult = PdfOptimizer.optimize(in, kept, PdfOptimizer.Options.defaults());
        assertTrue(keptResult.warnings().stream().anyMatch(w -> w.contains("1 Separation/DeviceN colour space")
                && w.contains("300% total ink")), keptResult.warnings().toString());
        assertEquals("DeviceN", imageSpaceName(kept));

        Path gray = dir.resolve("devicen-image-gray.pdf");
        PdfOptimizer.Result grayResult = PdfOptimizer.optimize(in, gray,
                PdfOptimizer.Options.defaults().grayscale(true));
        assertFalse(grayResult.warnings().stream().anyMatch(w -> w.contains("total ink")),
                grayResult.warnings().toString());
        assertEquals("DeviceGray", imageSpaceName(gray));
        try (PDDocument doc = Loader.loadPDF(gray.toFile())) {
            PDImageXObject image = (PDImageXObject) doc.getPage(0).getResources()
                    .getXObject(COSName.getPDFName("Im0"));
            assertEquals(0, image.getImage().getRaster().getSample(10, 10, 0),
                    "full-tint DeviceN black must become gray 0 (100% K), not a CMYK sum");
        }
    }

    private Path resource(String name) throws Exception {
        String path = "/synth/gcr-optimize/" + name;
        try (InputStream stream = getClass().getResourceAsStream(path)) {
            assertNotNull(stream, "missing synth fixture " + path);
            Path copy = dir.resolve(name);
            Files.copy(stream, copy);
            return copy;
        }
    }

    private static BufferedImage render(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return new PDFRenderer(doc).renderImageWithDPI(0, 72, ImageType.RGB);
        }
    }

    /** Pixel at (x, bottom) in points; the trio page is 72dpi-rendered, so points are pixels. */
    private static int centre(BufferedImage image, int x, int bottom) {
        return image.getRGB(x, image.getHeight() - 1 - bottom) & 0xFFFFFF;
    }

    /** Naive no-black-generation CMYK ink: (1-R)+(1-G)+(1-B), at most 300% from RGB. */
    private static double noBlackGenerationInk(int rgb) {
        return ((255 - (rgb >> 16 & 0xFF)) + (255 - (rgb >> 8 & 0xFF)) + (255 - (rgb & 0xFF))) / 255.0;
    }

    private static Map<String, Float> fullTintAlternateSums(Path pdf) throws Exception {
        Map<String, Float> sums = new TreeMap<>();
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDResources resources = doc.getPage(0).getResources();
            for (COSName name : resources.getColorSpaceNames()) {
                PDColorSpace space = resources.getColorSpace(name);
                float[] alternate;
                if (space instanceof PDSeparation separation) {
                    alternate = PDFunction.create(((COSArray) separation.getCOSObject()).getObject(3))
                            .eval(new float[] {1f});
                } else if (space instanceof PDDeviceN deviceN) {
                    float[] ones = new float[deviceN.getColorantNames().size()];
                    Arrays.fill(ones, 1f);
                    alternate = deviceN.getTintTransform().eval(ones);
                } else {
                    continue;
                }
                float sum = 0;
                for (float ink : alternate) {
                    sum += ink;
                }
                sums.put(name.getName(), sum);
            }
        }
        return sums;
    }

    private static String imageSpaceName(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDImageXObject image = (PDImageXObject) doc.getPage(0).getResources()
                    .getXObject(COSName.getPDFName("Im0"));
            return image.getColorSpace().getName();
        }
    }

    private static COSArray floats(float... values) {
        COSArray array = new COSArray();
        array.setFloatArray(values);
        return array;
    }
}
