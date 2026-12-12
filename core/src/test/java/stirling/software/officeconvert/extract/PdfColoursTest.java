package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType2;
import org.apache.pdfbox.pdmodel.graphics.color.PDCalGray;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceGray;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceN;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.color.PDLab;
import org.apache.pdfbox.pdmodel.graphics.color.PDSeparation;
import org.junit.jupiter.api.Test;

class PdfColoursTest {

    @Test
    void componentsAboveOneAreClampedLikeViewersDo() {
        assertEquals(0xFF0000, PdfColours.toRgb(new PDColor(new float[] {255, 0, 0}, PDDeviceRGB.INSTANCE), -1));
        assertEquals(0xFFFFFF, PdfColours.toRgb(new PDColor(new float[] {2}, PDDeviceGray.INSTANCE), -1));
    }

    @Test
    void componentsBelowZeroAreClamped() {
        assertEquals(0x00FF00, PdfColours.toRgb(new PDColor(new float[] {-3, 1, -0.5f}, PDDeviceRGB.INSTANCE), -1));
    }

    @Test
    void inRangeComponentsKeepTheirValue() {
        assertEquals(0x3366CC, PdfColours.toRgb(new PDColor(new float[] {0.2f, 0.4f, 0.8f}, PDDeviceRGB.INSTANCE), -1));
    }

    @Test
    void calGreyIsANeutralGreyWhateverItsWhitePoint() {
        COSArray white = new COSArray();
        for (float v : new float[] {1, 1, 1}) {
            white.add(new COSFloat(v));
        }
        COSDictionary dict = new COSDictionary();
        dict.setItem(COSName.WHITE_POINT, white);
        dict.setItem(COSName.GAMMA, new COSFloat(1));
        COSArray array = new COSArray();
        array.add(COSName.CALGRAY);
        array.add(dict);
        PDCalGray cal = new PDCalGray(array);
        int grey = PdfColours.toRgb(new PDColor(new float[] {0.5f}, cal), -1);
        assertEquals(grey >> 16 & 0xFF, grey & 0xFF);
        assertEquals(grey >> 16 & 0xFF, grey >> 8 & 0xFF);
        assertEquals(188, grey & 0xFF, 1);
        assertEquals(0, PdfColours.toRgb(new PDColor(new float[] {0}, cal), -1));
        assertEquals(0xFFFFFF, PdfColours.toRgb(new PDColor(new float[] {1}, cal), -1));
    }

    private static COSArray floats(float... values) {
        COSArray array = new COSArray();
        for (float v : values) {
            array.add(new COSFloat(v));
        }
        return array;
    }

    private static PDSeparation separation(String colourant) throws Exception {
        COSDictionary fn = new COSDictionary();
        fn.setInt(COSName.FUNCTION_TYPE, 2);
        fn.setItem(COSName.DOMAIN, floats(0, 1));
        fn.setItem(COSName.RANGE, floats(0, 1, 0, 1, 0, 1));
        fn.setItem(COSName.C0, floats(1, 0, 0));
        fn.setItem(COSName.C1, floats(0, 0, 1));
        fn.setInt(COSName.N, 1);
        COSArray array = new COSArray();
        array.add(COSName.SEPARATION);
        array.add(COSName.getPDFName(colourant));
        array.add(COSName.DEVICERGB);
        array.add(new PDFunctionType2(fn).getCOSObject());
        return new PDSeparation(array, null);
    }

    @Test
    void separationNoneNeverPaints() throws Exception {
        PDSeparation none = separation("None");
        assertEquals(0xFFFFFF, PdfColours.toRgb(new PDColor(new float[] {1}, none), -1));
        assertEquals(0xFFFFFF, PdfColours.toRgb(new PDColor(new float[] {0.5f}, none), -1));
        assertEquals(0xFFFFFF, PdfColours.toRgb(new PDColor(new float[] {0}, none), -1));
    }

    @Test
    void separationAllIsTheComplementedTintOnAnAdditiveDevice() throws Exception {
        PDSeparation all = separation("All");
        assertEquals(0xFFFFFF, PdfColours.toRgb(new PDColor(new float[] {0}, all), -1));
        assertEquals(0x000000, PdfColours.toRgb(new PDColor(new float[] {1}, all), -1));
        int mid = PdfColours.toRgb(new PDColor(new float[] {0.5f}, all), -1);
        assertEquals(128, mid >> 16 & 0xFF, 1);
        assertEquals(mid >> 16 & 0xFF, mid & 0xFF);
        assertEquals(mid >> 16 & 0xFF, mid >> 8 & 0xFF);
    }

    @Test
    void ordinarySeparationStillUsesItsTintTransform() throws Exception {
        PDSeparation spot = separation("SpotRGB");
        assertEquals(0x800080, PdfColours.toRgb(new PDColor(new float[] {0.5f}, spot), -1));
    }

    @Test
    void iccProfileWhoseComponentsDisagreeWithNUsesTheAlternateSpace() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDStream icc = new PDStream(doc);
            try (InputStream in = PDDeviceGray.class.getResourceAsStream(
                    "/org/apache/pdfbox/resources/icc/CGATS001Compat-v2-micro.icc");
                 OutputStream out = icc.createOutputStream()) {
                in.transferTo(out);
            }
            COSDictionary dict = icc.getCOSObject();
            dict.setInt(COSName.getPDFName("N"), 3);
            dict.setItem(COSName.ALTERNATE, COSName.DEVICERGB);
            COSArray array = new COSArray();
            array.add(COSName.ICCBASED);
            array.add(new COSObject(dict));
            PDColorSpace space = PDColorSpace.create(array);
            int rgb = PdfColours.toRgb(new PDColor(new float[] {0.2f, 0.4f, 0.8f}, space), -1);
            assertEquals(0x3366CC, rgb);
        }
    }

    private static PDLab lab(float[] whitePoint) {
        COSDictionary dict = new COSDictionary();
        if (whitePoint != null) {
            dict.setItem(COSName.WHITE_POINT, floats(whitePoint));
        }
        COSArray array = new COSArray();
        array.add(COSName.LAB);
        array.add(dict);
        return new PDLab(array);
    }

    private static void assertCloseRgb(int expected, int actual) {
        for (int shift = 16; shift >= 0; shift -= 8) {
            assertEquals(expected >> shift & 0xFF, actual >> shift & 0xFF, 2,
                    "channel at shift " + shift);
        }
    }

    @Test
    void labHonoursItsWhitePoint() {
        int expected = 130 << 16 | 113 << 8 | 136;
        assertCloseRgb(expected, PdfColours.toRgb(
                new PDColor(new float[] {50, 10, -10}, lab(new float[] {0.9642f, 1, 0.8249f})), -1));
        assertCloseRgb(expected, PdfColours.toRgb(
                new PDColor(new float[] {50, 10, -10}, lab(new float[] {0.9505f, 1, 1.089f})), -1));
        assertCloseRgb(expected, PdfColours.toRgb(
                new PDColor(new float[] {50, 10, -10}, lab(null)), -1));
        assertEquals(0xFFFFFF, PdfColours.toRgb(
                new PDColor(new float[] {100, 0, 0}, lab(new float[] {0.9642f, 1, 0.8249f})), -1));
        assertEquals(0x000000, PdfColours.toRgb(
                new PDColor(new float[] {0, 0, 0}, lab(null)), -1));
    }

    @Test
    void scnWithTooFewOperandsForTheProfileStillPaintsTheAlternateColour() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(200, 100));
            doc.addPage(page);
            PDStream icc = new PDStream(doc);
            try (InputStream in = PDDeviceGray.class.getResourceAsStream(
                    "/org/apache/pdfbox/resources/icc/CGATS001Compat-v2-micro.icc");
                 OutputStream out = icc.createOutputStream()) {
                in.transferTo(out);
            }
            COSDictionary dict = icc.getCOSObject();
            dict.setInt(COSName.getPDFName("N"), 3);
            dict.setItem(COSName.ALTERNATE, COSName.DEVICERGB);
            COSArray colourSpace = new COSArray();
            colourSpace.add(COSName.ICCBASED);
            colourSpace.add(new COSObject(dict));
            PDResources resources = new PDResources();
            COSDictionary spaces = new COSDictionary();
            spaces.setItem(COSName.getPDFName("CS1"), colourSpace);
            resources.getCOSObject().setItem(COSName.COLORSPACE, spaces);
            page.setResources(resources);
            PDStream content = new PDStream(doc);
            try (OutputStream out = content.createOutputStream()) {
                out.write("/CS1 cs 0.2 0.4 0.8 scn 10 10 50 30 re f".getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(content);
            ByteArrayOutputStream svg = new ByteArrayOutputStream();
            stirling.software.officeconvert.PdfToSvg.writePage(doc, 0, svg, stirling.software.officeconvert.PdfToSvg.Options.defaults());
            String text = svg.toString(StandardCharsets.UTF_8);
            assertTrue(text.contains("fill=\"#3366cc\""), text);
        }
    }

    private static COSDictionary labTintTransform(float[] c1) {
        COSDictionary fn = new COSDictionary();
        fn.setInt(COSName.FUNCTION_TYPE, 2);
        fn.setItem(COSName.DOMAIN, floats(0, 1));
        fn.setItem(COSName.RANGE, floats(0, 100, -128, 127, -128, 127));
        fn.setItem(COSName.C0, floats(100, 0, 0));
        fn.setItem(COSName.C1, floats(c1));
        fn.setInt(COSName.N, 1);
        return fn;
    }

    @Test
    void separationWithLabAlternateHonoursTheLabWhitePoint() throws Exception {
        int expectedD65 = 130 << 16 | 113 << 8 | 136;
        COSArray sepD65 = new COSArray();
        sepD65.add(COSName.SEPARATION);
        sepD65.add(COSName.getPDFName("SpotX"));
        sepD65.add(new COSObject(lab(new float[] {0.9505f, 1, 1.089f}).getCOSObject()));
        sepD65.add(labTintTransform(new float[] {50, 10, -10}));
        assertCloseRgb(expectedD65, PdfColours.toRgb(
                new PDColor(new float[] {1}, new PDSeparation(sepD65, null)), -1));

        int expectedD50 = 204 << 16 | 17 << 8 | 224;
        COSArray sepD50 = new COSArray();
        sepD50.add(COSName.SEPARATION);
        sepD50.add(COSName.getPDFName("SpotX"));
        sepD50.add(new COSObject(lab(new float[] {0.9642f, 1, 0.8249f}).getCOSObject()));
        sepD50.add(labTintTransform(new float[] {50, 80, -60}));
        assertCloseRgb(expectedD50, PdfColours.toRgb(
                new PDColor(new float[] {1}, new PDSeparation(sepD50, null)), -1));
        assertEquals(0xFFFFFF, PdfColours.toRgb(
                new PDColor(new float[] {0}, new PDSeparation(sepD65, null)), -1));
    }

    @Test
    void deviceNWithLabAlternateHonoursTheLabWhitePoint() throws Exception {
        COSArray names = new COSArray();
        names.add(COSName.getPDFName("Cyan"));
        names.add(COSName.getPDFName("Magenta"));
        COSArray devN = new COSArray();
        devN.add(COSName.DEVICEN);
        devN.add(names);
        devN.add(new COSObject(lab(new float[] {0.9505f, 1, 1.089f}).getCOSObject()));
        devN.add(labTintTransform(new float[] {50, 10, -10}));
        assertCloseRgb(130 << 16 | 113 << 8 | 136, PdfColours.toRgb(
                new PDColor(new float[] {1, 0}, new PDDeviceN(devN, null)), -1));
    }
}
