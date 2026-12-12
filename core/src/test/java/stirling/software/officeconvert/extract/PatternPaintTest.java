package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.geom.AffineTransform;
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
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType1;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType2;
import org.junit.jupiter.api.Test;

class PatternPaintTest {

    @Test
    void textFilledWithAnAxialShadingTakesTheColourUnderIt() throws IOException {
        PDResources resources = new PDResources();
        PDShadingPattern pattern = new PDShadingPattern();
        pattern.setShading(axial(false));
        COSName name = resources.add(pattern);
        PDColor colour = new PDColor(name, new PDPattern(resources, PDDeviceRGB.INSTANCE));
        assertEquals(0x0000FF, PatternPaint.at(colour, resources, 100, 50));
        assertEquals(0xFF0000, PatternPaint.at(colour, resources, 300, 50));
        assertEquals(0x800080, PatternPaint.at(colour, resources, 200, 50));
        assertEquals(-1, PatternPaint.at(colour, resources, 400, 50));
    }

    @Test
    void textFilledWithAFunctionBasedShadingTakesTheColourInItsDomain() throws IOException {
        PDResources resources = new PDResources();
        PDShadingPattern pattern = new PDShadingPattern();
        pattern.setShading(functionBased());
        COSName name = resources.add(pattern);
        PDColor colour = new PDColor(name, new PDPattern(resources, PDDeviceRGB.INSTANCE));
        // /Matrix maps the /Domain [0 0.5 0 1] onto a 100x100 pattern-space
        // rectangle; the function greys as x rises from 0 to 1.
        assertEquals(0x000000, PatternPaint.at(colour, resources, 0, 50));
        assertEquals(0x404040, PatternPaint.at(colour, resources, 50, 50));
        assertEquals(0x808080, PatternPaint.at(colour, resources, 100, 50));
        assertEquals(-1, PatternPaint.at(colour, resources, 150, 50));
        assertEquals(-1, PatternPaint.at(colour, resources, 50, 150));
    }

    @Test
    void aStitchingBoundBelongsToTheNextSubfunction() throws IOException {
        PDResources resources = new PDResources();
        PDShadingPattern pattern = new PDShadingPattern();
        pattern.setShading(stitched());
        COSName name = resources.add(pattern);
        PDColor colour = new PDColor(name, new PDPattern(resources, PDDeviceRGB.INSTANCE));
        assertEquals(0xFFFFFF, PatternPaint.at(colour, resources, 20, 0));
        assertEquals(0x000000, PatternPaint.at(colour, resources, 32.5f, 0));
        assertEquals(0xFFFFFF, PatternPaint.at(colour, resources, 35, 0));
        assertEquals(0xFFFFFF, PatternPaint.at(colour, resources, 80, 0));
    }

    @Test
    void anExtendedShadingColoursTextPastItsEnds() throws IOException {
        PDResources resources = new PDResources();
        PDShadingPattern pattern = new PDShadingPattern();
        pattern.setShading(axial(true));
        COSName name = resources.add(pattern);
        PDColor colour = new PDColor(name, new PDPattern(resources, PDDeviceRGB.INSTANCE));
        assertEquals(0xFF0000, PatternPaint.at(colour, resources, 400, 50));
    }

    private static PDShadingType2 axial(boolean extend) {
        COSDictionary function = new COSDictionary();
        function.setInt(COSName.FUNCTION_TYPE, 2);
        function.setItem(COSName.DOMAIN, array(0, 1));
        function.setItem(COSName.C0, array(0, 0, 1));
        function.setItem(COSName.C1, array(1, 0, 0));
        function.setInt(COSName.N, 1);
        PDShadingType2 shading = new PDShadingType2(new COSDictionary());
        shading.setShadingType(2);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setCoords(array(100, 0, 300, 0));
        shading.setFunction(new PDFunctionType2(function));
        if (extend) {
            COSArray ends = new COSArray();
            ends.add(COSBoolean.TRUE);
            ends.add(COSBoolean.TRUE);
            shading.getCOSObject().setItem(COSName.EXTEND, ends);
        }
        return shading;
    }

    private static PDShadingType1 functionBased() {
        COSDictionary function = new COSDictionary();
        function.setInt(COSName.FUNCTION_TYPE, 2);
        function.setItem(COSName.DOMAIN, array(0, 1, 0, 1));
        function.setItem(COSName.C0, array(0, 0, 0));
        function.setItem(COSName.C1, array(1, 1, 1));
        function.setInt(COSName.N, 1);
        PDShadingType1 shading = new PDShadingType1(new COSDictionary());
        shading.setShadingType(PDShading.SHADING_TYPE1);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setDomain(array(0, 0.5f, 0, 1));
        shading.setMatrix(new AffineTransform(200, 0, 0, 100, 0, 0));
        shading.setFunction(new PDFunctionType2(function));
        return shading;
    }

    private static PDShadingType2 stitched() {
        COSArray functions = new COSArray();
        functions.add(flat(1, 1, 1).getCOSObject());
        functions.add(flat(0, 0, 0).getCOSObject());
        functions.add(flat(1, 1, 1).getCOSObject());
        COSDictionary stitching = new COSDictionary();
        stitching.setInt(COSName.FUNCTION_TYPE, 3);
        stitching.setItem(COSName.DOMAIN, array(0, 1));
        stitching.setItem(COSName.FUNCTIONS, functions);
        stitching.setItem(COSName.BOUNDS, array(0.3f, 0.35f));
        stitching.setItem(COSName.ENCODE, array(0, 1, 0, 1, 0, 1));
        PDShadingType2 shading = new PDShadingType2(new COSDictionary());
        shading.setShadingType(PDShading.SHADING_TYPE2);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setCoords(array(0, 0, 100, 0));
        shading.setFunction(new PDFunctionType3(stitching));
        COSArray ends = new COSArray();
        ends.add(COSBoolean.TRUE);
        ends.add(COSBoolean.TRUE);
        shading.setExtend(ends);
        return shading;
    }

    private static PDFunctionType2 flat(float r, float g, float b) {
        COSDictionary function = new COSDictionary();
        function.setInt(COSName.FUNCTION_TYPE, 2);
        function.setItem(COSName.DOMAIN, array(0, 1));
        function.setItem(COSName.C0, array(r, g, b));
        function.setItem(COSName.C1, array(r, g, b));
        function.setInt(COSName.N, 1);
        return new PDFunctionType2(function);
    }

    private static COSArray array(float... values) {
        COSArray a = new COSArray();
        for (float v : values) {
            a.add(new COSFloat(v));
        }
        return a;
    }
}
