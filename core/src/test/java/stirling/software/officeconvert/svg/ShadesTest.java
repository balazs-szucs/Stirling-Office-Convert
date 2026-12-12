package stirling.software.officeconvert.svg;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.io.IOException;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType2;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType3;
import org.junit.jupiter.api.Test;

class ShadesTest {

    @Test
    void anEccentricRadialWithoutExtendEndIsTransparentPastItsOuterCircle() throws IOException {
        String gradient = Shades.gradient(radial(), new AffineTransform(), new Rectangle2D.Double(0, 0, 400, 200), "g");
        assertNotNull(gradient);
        assertTrue(gradient.contains("stop-opacity=\"0\""), gradient);
        assertTrue(gradient.contains("r=\""), gradient);
    }

    private static PDShadingType3 radial() {
        COSDictionary function = new COSDictionary();
        function.setInt(COSName.FUNCTION_TYPE, 2);
        function.setItem(COSName.DOMAIN, array(0, 1));
        function.setItem(COSName.C0, array(1, 0, 0));
        function.setItem(COSName.C1, array(0, 0, 1));
        function.setInt(COSName.N, 1);
        PDShadingType3 shading = new PDShadingType3(new COSDictionary());
        shading.setShadingType(3);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setCoords(array(0, 0, 0, 50, 0, 100));
        shading.setFunction(new PDFunctionType2(function));
        COSArray ends = new COSArray();
        ends.add(COSBoolean.TRUE);
        ends.add(COSBoolean.FALSE);
        shading.setExtend(ends);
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
