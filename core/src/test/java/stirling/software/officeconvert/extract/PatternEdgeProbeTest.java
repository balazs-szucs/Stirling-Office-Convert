package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType2;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType3;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDShadingPattern;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType2;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType3;
import org.junit.jupiter.api.Test;

class PatternEdgeProbeTest {

    @Test
    void eccentricRadialTakesTheColourOnItsOwnCircle() throws IOException {
        PDResources resources = new PDResources();
        PDShadingPattern pattern = new PDShadingPattern();
        pattern.setShading(radial());
        COSName name = resources.add(pattern);
        PDColor colour = new PDColor(name, new PDPattern(resources, PDDeviceRGB.INSTANCE));
        assertEquals(0x797979, PatternPaint.at(colour, resources, 200, 100));
    }

    @Test
    void aWhiteShadingWithABlackStitchedBandIsNotFlatWhite() throws IOException {
        PDResources resources = new PDResources();
        PDShadingPattern pattern = new PDShadingPattern();
        pattern.setShading(banded());
        COSName name = resources.add(pattern);
        PDColor colour = new PDColor(name, new PDPattern(resources, PDDeviceRGB.INSTANCE));
        assertEquals(-1, PatternTone.of(colour, resources));
    }

    private static PDShadingType3 radial() {
        PDShadingType3 shading = new PDShadingType3(new COSDictionary());
        shading.setShadingType(3);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setCoords(floats(100, 100, 10, 200, 100, 100));
        shading.setFunction(new PDFunctionType2(ramp()));
        COSArray extend = new COSArray();
        extend.add(COSBoolean.TRUE);
        extend.add(COSBoolean.TRUE);
        shading.getCOSObject().setItem(COSName.EXTEND, extend);
        return shading;
    }

    private static PDShadingType2 banded() {
        COSDictionary stitching = new COSDictionary();
        stitching.setInt(COSName.FUNCTION_TYPE, 3);
        stitching.setItem(COSName.DOMAIN, floats(0, 1));
        stitching.setItem(COSName.BOUNDS, floats(0.3f, 0.32f));
        stitching.setItem(COSName.ENCODE, floats(0, 1, 0, 1, 0, 1));
        COSArray children = new COSArray();
        children.add(constant(1));
        children.add(constant(0));
        children.add(constant(1));
        stitching.setItem(COSName.FUNCTIONS, children);
        PDShadingType2 shading = new PDShadingType2(new COSDictionary());
        shading.setShadingType(2);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setCoords(floats(0, 0, 100, 0));
        shading.setFunction(new PDFunctionType3(stitching));
        COSArray extend = new COSArray();
        extend.add(COSBoolean.TRUE);
        extend.add(COSBoolean.TRUE);
        shading.getCOSObject().setItem(COSName.EXTEND, extend);
        return shading;
    }

    private static COSDictionary constant(float grey) {
        COSDictionary fn = new COSDictionary();
        fn.setInt(COSName.FUNCTION_TYPE, 2);
        fn.setItem(COSName.DOMAIN, floats(0, 1));
        fn.setItem(COSName.C0, floats(grey, grey, grey));
        fn.setItem(COSName.C1, floats(grey, grey, grey));
        fn.setInt(COSName.N, 1);
        return fn;
    }

    private static COSDictionary ramp() {
        COSDictionary fn = new COSDictionary();
        fn.setInt(COSName.FUNCTION_TYPE, 2);
        fn.setItem(COSName.DOMAIN, floats(0, 1));
        fn.setItem(COSName.C0, floats(0, 0, 0));
        fn.setItem(COSName.C1, floats(1, 1, 1));
        fn.setInt(COSName.N, 1);
        return fn;
    }

    private static COSArray floats(float... v) {
        COSArray a = new COSArray();
        for (float f : v) {
            a.add(new COSFloat(f));
        }
        return a;
    }
}
