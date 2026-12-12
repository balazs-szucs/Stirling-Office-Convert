package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.Color;

import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceCMYK;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.junit.jupiter.api.Test;

class DeviceCmykMaskTest {

    @Test
    void blackKeyIsFullyMasked() {
        assertEquals(new Color(0, 0, 0), DeviceCmykMask.luminosityGrey(cmyk(0, 0, 0, 1)));
    }

    @Test
    void halfKeyIsHalfGrey() {
        assertEquals(new Color(128, 128, 128), DeviceCmykMask.luminosityGrey(cmyk(0, 0, 0, 0.5f)));
    }

    @Test
    void componentsFollowTheDeviceWeightsAndCapAtBlack() {
        assertEquals(new Color(179, 179, 179), DeviceCmykMask.luminosityGrey(cmyk(1, 0, 0, 0)));
        assertEquals(new Color(0, 0, 0), DeviceCmykMask.luminosityGrey(cmyk(1, 1, 1, 0.5f)));
    }

    @Test
    void otherColourSpacesAreLeftAlone() {
        assertNull(DeviceCmykMask.luminosityGrey(new PDColor(new float[] {1, 0, 0}, PDDeviceRGB.INSTANCE)));
    }

    private static PDColor cmyk(float c, float m, float y, float k) {
        return new PDColor(new float[] {c, m, y, k}, PDDeviceCMYK.INSTANCE);
    }
}
