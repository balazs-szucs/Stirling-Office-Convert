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

    private static int tone(org.apache.pdfbox.pdmodel.common.function.PDFunction function, float domain0,
            float domain1) throws IOException {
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
}
