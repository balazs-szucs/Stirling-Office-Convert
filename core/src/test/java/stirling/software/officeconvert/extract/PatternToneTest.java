package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType3;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDShadingPattern;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType2;
import org.junit.jupiter.api.Test;

class PatternToneTest {

    @Test
    void anAxialShadingFlatOverItsDomainIsOneWhiteTone() throws IOException {
        PDResources resources = new PDResources();
        PDShadingPattern pattern = new PDShadingPattern();
        pattern.setShading(axial());
        COSName name = resources.add(pattern);
        PDColor colour = new PDColor(name, new PDPattern(resources, PDDeviceRGB.INSTANCE));
        assertEquals(0xFFFFFF, PatternTone.of(colour, resources));
    }

    private static PDShadingType2 axial() {
        COSDictionary stitch = new COSDictionary();
        stitch.setInt(COSName.FUNCTION_TYPE, 3);
        stitch.setItem(COSName.DOMAIN, array(0, 1));
        COSArray functions = new COSArray();
        functions.add(type2(1, 1, 1, 1, 1, 1));
        functions.add(type2(1, 1, 1, 0, 0, 0));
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

    private static COSDictionary type2(float r0, float g0, float b0, float r1, float g1, float b1) {
        COSDictionary function = new COSDictionary();
        function.setInt(COSName.FUNCTION_TYPE, 2);
        function.setItem(COSName.DOMAIN, array(0, 1));
        function.setItem(COSName.C0, array(r0, g0, b0));
        function.setItem(COSName.C1, array(r1, g1, b1));
        function.setInt(COSName.N, 1);
        return function;
    }

    private static COSArray array(float... values) {
        COSArray a = new COSArray();
        for (float v : values) {
            a.add(new COSFloat(v));
        }
        return a;
    }
}
