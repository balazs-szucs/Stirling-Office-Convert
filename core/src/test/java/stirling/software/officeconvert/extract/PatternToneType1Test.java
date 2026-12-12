package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.geom.AffineTransform;
import java.io.IOException;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType2;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDShadingPattern;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType1;
import org.junit.jupiter.api.Test;

// A function-based (Type 1) shading paints only its /Domain rectangle:
// flatness must be judged over that rectangle, not over [0 1] x [0 1] of the
// function (ISO 32000-2 8.7.4.5.2).
class PatternToneType1Test {

    private static final int WHITE = 0xFFFFFF;

    @Test
    void aFlatWhiteFunctionBasedShadingIsWhite() throws IOException {
        assertEquals(WHITE, tone(type1(1, 1, 1, 1, 1, 1, 0, 0.5f, 0, 1)));
    }

    @Test
    void aVaryingFunctionBasedShadingIsNotFlat() throws IOException {
        assertEquals(-1, tone(type1(0, 0, 0, 1, 1, 1, 0, 0.5f, 0, 1)));
    }

    @Test
    void onlyThePaintedDomainSliceCounts() throws IOException {
        // The function runs white -> black in x, but the shading domain is
        // the degenerate slice x = 0: everything painted is C0 white.
        assertEquals(WHITE, tone(type1(1, 1, 1, 0, 0, 0, 0, 0, 0, 1)));
        // The opposite slice x = 1 paints C1 black, which is not white.
        assertEquals(-1, tone(type1(1, 1, 1, 0, 0, 0, 1, 1, 0, 1)));
    }

    private static int tone(PDShadingType1 shading) throws IOException {
        PDResources resources = new PDResources();
        PDShadingPattern pattern = new PDShadingPattern();
        pattern.setShading(shading);
        COSName name = resources.add(pattern);
        PDColor colour = new PDColor(name, new PDPattern(resources, PDDeviceRGB.INSTANCE));
        return PatternTone.of(colour, resources);
    }

    private static PDShadingType1 type1(float r0, float g0, float b0, float r1, float g1, float b1,
            float xmin, float xmax, float ymin, float ymax) {
        COSDictionary function = new COSDictionary();
        function.setInt(COSName.FUNCTION_TYPE, 2);
        function.setItem(COSName.DOMAIN, array(0, 1, 0, 1));
        function.setItem(COSName.C0, array(r0, g0, b0));
        function.setItem(COSName.C1, array(r1, g1, b1));
        function.setInt(COSName.N, 1);
        PDShadingType1 shading = new PDShadingType1(new COSDictionary());
        shading.setShadingType(PDShading.SHADING_TYPE1);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setDomain(array(xmin, xmax, ymin, ymax));
        shading.setMatrix(new AffineTransform(200, 0, 0, 100, 0, 0));
        shading.setFunction(new PDFunctionType2(function));
        return shading;
    }

    private static COSArray array(float... values) {
        COSArray a = new COSArray();
        for (float v : values) {
            a.add(new COSFloat(v));
        }
        return a;
    }
}
