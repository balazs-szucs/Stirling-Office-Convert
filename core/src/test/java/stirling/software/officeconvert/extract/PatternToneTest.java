package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.function.PDFunction;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType2;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType3;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDShadingPattern;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType2;
import org.junit.jupiter.api.Test;

class PatternToneTest {

    private static final int WHITE = 0xFFFFFF;

    @Test
    void anAxialShadingFlatOverItsDomainIsOneWhiteTone() throws IOException {
        PDResources resources = new PDResources();
        PDShadingPattern pattern = new PDShadingPattern();
        pattern.setShading(axial());
        COSName name = resources.add(pattern);
        PDColor colour = new PDColor(name, new PDPattern(resources, PDDeviceRGB.INSTANCE));
        assertEquals(0xFFFFFF, PatternTone.of(colour, resources));
    }

    @Test
    void shadingDomainSliceOfAStitchingFunctionIsFlatWhite() throws IOException {
        assertEquals(WHITE, tone(stitching(), 0f, 0.5f));
    }

    @Test
    void functionDomainClampsThePaintedRangeToFlatWhite() throws IOException {
        assertEquals(WHITE, tone(type2(new float[] {1, 1, 1}, new float[] {0, 0, 0}, 0f, 0f), 0f, 1f));
    }

    @Test
    void aGenuineGradientIsNotFlat() throws IOException {
        assertEquals(-1, tone(type2(new float[] {1, 1, 1}, new float[] {0, 0, 0}, 0f, 1f), 0f, 1f));
    }

    private static PDShadingType2 axial() {
        COSDictionary stitch = new COSDictionary();
        stitch.setInt(COSName.FUNCTION_TYPE, 3);
        stitch.setItem(COSName.DOMAIN, array(0, 1));
        COSArray functions = new COSArray();
        functions.add(type2grey(1, 1, 1, 1, 1, 1));
        functions.add(type2grey(1, 1, 1, 0, 0, 0));
        stitch.setItem(COSName.FUNCTIONS, functions);
        stitch.setItem(COSName.BOUNDS, array(0.5f));
        stitch.setItem(COSName.ENCODE, array(0, 1, 0, 1));
        PDShadingType2 shading = new PDShadingType2(new COSDictionary());
        shading.setShadingType(2);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setCoords(array(0, 0, 100, 0));
        shading.setFunction(new PDFunctionType3(stitch));
        COSArray ends = new COSArray();
        ends.add(COSBoolean.TRUE);
        ends.add(COSBoolean.TRUE);
        shading.getCOSObject().setItem(COSName.EXTEND, ends);
        shading.getCOSObject().setItem(COSName.DOMAIN, array(0, 0.5f));
        return shading;
    }

    private static COSDictionary type2grey(float r0, float g0, float b0, float r1, float g1, float b1) {
        COSDictionary function = new COSDictionary();
        function.setInt(COSName.FUNCTION_TYPE, 2);
        function.setItem(COSName.DOMAIN, array(0, 1));
        function.setItem(COSName.C0, array(r0, g0, b0));
        function.setItem(COSName.C1, array(r1, g1, b1));
        function.setInt(COSName.N, 1);
        return function;
    }

    private static int tone(PDFunction function, float domain0, float domain1) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDResources resources = new PDResources();
            PDShadingType2 shading = new PDShadingType2(new COSDictionary());
            shading.setShadingType(org.apache.pdfbox.pdmodel.graphics.shading.PDShading.SHADING_TYPE2);
            shading.setColorSpace(PDDeviceRGB.INSTANCE);
            shading.setCoords(floats(new float[] {0, 0, 200, 0}));
            shading.setDomain(floats(new float[] {domain0, domain1}));
            COSArray extend = new COSArray();
            extend.add(COSBoolean.TRUE);
            extend.add(COSBoolean.TRUE);
            shading.setExtend(extend);
            shading.setFunction(function);
            PDShadingPattern pattern = new PDShadingPattern();
            pattern.setShading(shading);
            COSName name = resources.add(pattern);
            PDColor color = new PDColor(name, new PDPattern(null, PDDeviceRGB.INSTANCE));
            return PatternTone.of(color, resources);
        }
    }

    private static PDFunctionType3 stitching() {
        COSDictionary fn = new COSDictionary();
        fn.setInt(COSName.FUNCTION_TYPE, 3);
        fn.setItem(COSName.DOMAIN, floats(new float[] {0, 1}));
        COSArray functions = new COSArray();
        functions.add(type2(new float[] {1, 1, 1}, new float[] {1, 1, 1}, 0f, 1f).getCOSObject());
        functions.add(type2(new float[] {1, 1, 1}, new float[] {0, 0, 0}, 0f, 1f).getCOSObject());
        fn.setItem(COSName.FUNCTIONS, functions);
        fn.setItem(COSName.BOUNDS, floats(new float[] {0.5f}));
        fn.setItem(COSName.ENCODE, floats(new float[] {0, 1, 0, 1}));
        return new PDFunctionType3(fn);
    }

    private static PDFunctionType2 type2(float[] c0, float[] c1, float domain0, float domain1) {
        COSDictionary fn = new COSDictionary();
        fn.setInt(COSName.FUNCTION_TYPE, 2);
        fn.setItem(COSName.DOMAIN, floats(new float[] {domain0, domain1}));
        fn.setItem(COSName.C0, floats(c0));
        fn.setItem(COSName.C1, floats(c1));
        fn.setInt(COSName.N, 1);
        return new PDFunctionType2(fn);
    }

    private static COSArray floats(float[] v) {
        COSArray a = new COSArray();
        for (float f : v) {
            a.add(f == Math.rint(f) ? COSInteger.get((long) f) : new COSFloat(f));
        }
        return a;
    }

    private static COSArray array(float... values) {
        COSArray a = new COSArray();
        for (float v : values) {
            a.add(new COSFloat(v));
        }
        return a;
    }
}
