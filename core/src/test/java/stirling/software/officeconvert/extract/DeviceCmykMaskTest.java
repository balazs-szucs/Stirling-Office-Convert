package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.Color;

import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceCMYK;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.junit.jupiter.api.Test;

class DeviceCmykMaskTest {

    private static int grey(float c, float m, float y, float k) {
        PDColor colour = new PDColor(new float[] {c, m, y, k}, PDDeviceCMYK.INSTANCE);
        Color paint = (Color) DeviceCmykMask.luminosityGrey(colour);
        assertEquals(paint.getRed(), paint.getGreen());
        assertEquals(paint.getGreen(), paint.getBlue());
        return paint.getRed();
    }

    @Test
    void fullBlackIsZeroNotProfileGrey() {
        assertEquals(0, grey(0, 0, 0, 1));
    }

    @Test
    void halfBlackIsHalfGrey() {
        assertEquals(128, grey(0, 0, 0, 0.5f));
    }

    @Test
    void noInkIsWhite() {
        assertEquals(255, grey(0, 0, 0, 0));
    }

    @Test
    void specWeightsApplyAndClamp() {
        // 0.3*1 + 0.59*1 + 0.11*1 + 1 > 1 clamps to black via the min(1, ...) term
        assertEquals(0, grey(1, 1, 1, 1));
        // pure cyan: 1 - 0.3 = 0.7 -> 179 (255*0.7 = 178.5)
        assertEquals(179, grey(1, 0, 0, 0));
    }

    @Test
    void nonCmykColoursAreLeftAlone() {
        PDColor rgb = new PDColor(new float[] {1, 0, 0}, PDDeviceRGB.INSTANCE);
        assertNull(DeviceCmykMask.luminosityGrey(rgb));
    }

}
