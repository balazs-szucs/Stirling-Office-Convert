package stirling.software.officeconvert.svg;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType2;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType3;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType2;
import org.junit.jupiter.api.Test;

class ShadingEdgeProbeTest {

    @Test
    void aNarrowStitchingBandSurvivesAsGradientStops() {
        String body = Shades.gradient(stitchedBand(), new AffineTransform(), new Rectangle2D.Double(0, 0, 100, 10), "g");
        assertNotNull(body);
        assertTrue(body.contains("#ffffff"), "white band must appear as a stop: " + body);
        assertTrue(body.contains("#000000"), "black must appear as a stop: " + body);
    }

    @Test
    void aBackgroundColourIsNotReplacedByTransparentStops() {
        PDShadingType2 shading = axialWithBackground();
        String body = Shades.gradient(shading, new AffineTransform(), new Rectangle2D.Double(0, 0, 100, 10), "g");
        assertNull(body, "unextended shading with /Background must fall back to raster, got: " + body);
    }

    @Test
    void anIndirectDomainEntryIsRead() {
        String body = Shades.gradient(indirectDomain(), new AffineTransform(), new Rectangle2D.Double(0, 0, 100, 10), "g");
        assertNotNull(body);
        assertTrue(body.contains("offset=\"0.5\" stop-color=\"#ffffff\""),
                "domain [0 2] must reach white halfway: " + body);
    }

    private static PDShadingType2 stitchedBand() {
        COSDictionary stitching = new COSDictionary();
        stitching.setInt(COSName.FUNCTION_TYPE, 3);
        stitching.setItem(COSName.DOMAIN, floats(0, 1));
        stitching.setItem(COSName.BOUNDS, floats(0.502f, 0.508f));
        stitching.setItem(COSName.ENCODE, floats(0, 1, 0, 1, 0, 1));
        COSArray children = new COSArray();
        children.add(constant(0));
        children.add(constant(1));
        children.add(constant(0));
        stitching.setItem(COSName.FUNCTIONS, children);
        PDShadingType2 shading = axial();
        shading.setFunction(new PDFunctionType3(stitching));
        return shading;
    }

    private static PDShadingType2 axialWithBackground() {
        PDShadingType2 shading = new PDShadingType2(new COSDictionary());
        shading.setShadingType(2);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setCoords(floats(40, 0, 60, 0));
        shading.setFunction(new PDFunctionType2(ramp(0, 1)));
        shading.setBackground(floats(1, 0, 0));
        return shading;
    }

    private static PDShadingType2 indirectDomain() {
        PDShadingType2 shading = axial();
        COSArray domain = new COSArray();
        domain.add(new COSFloat(0));
        domain.add(new COSObject(COSInteger.get(2)));
        shading.getCOSObject().setItem(COSName.DOMAIN, domain);
        COSDictionary fn = ramp(0, 2);
        shading.setFunction(new PDFunctionType2(fn));
        return shading;
    }

    private static PDShadingType2 axial() {
        PDShadingType2 shading = new PDShadingType2(new COSDictionary());
        shading.setShadingType(2);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setCoords(floats(0, 0, 100, 0));
        shading.setFunction(new PDFunctionType2(ramp(0, 1)));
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

    private static COSDictionary ramp(float lo, float hi) {
        COSDictionary fn = new COSDictionary();
        fn.setInt(COSName.FUNCTION_TYPE, 2);
        fn.setItem(COSName.DOMAIN, floats(lo, hi));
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
