package stirling.software.officeconvert.extract;

import java.awt.Color;
import java.awt.Paint;
import java.io.IOException;

import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceCMYK;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;

/**
 * Luminosity derivation for soft masks whose group colour space is DeviceCMYK.
 *
 * <p>ISO 32000-2 §11.5.3 converts a device colour to a gray value with no colour
 * calibration, by the formula {@code Y = 1 − min(1, 0.3·C + 0.59·M + 0.11·Y + K)}.
 * Rendering the group through an ICC profile instead (PDFBox's stock CMYK path)
 * turns 100% K into a dark grey, so masked paint leaks through where the mask is
 * fully black. Painting each DeviceCMYK colour as the gray its formula gives
 * keeps the derivation in device space; other colour spaces are left to the
 * renderer.
 */
public final class DeviceCmykMask {

    private DeviceCmykMask() {}

    public static boolean deviceCmyk(PDTransparencyGroup group) {
        try {
            var attributes = group.getGroup();
            return attributes != null
                    && attributes.getColorSpace(group.getResources()) instanceof PDDeviceCMYK;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** The formula gray for a DeviceCMYK colour, or null for any other colour. */
    public static Paint luminosityGrey(PDColor colour) {
        if (!(colour.getColorSpace() instanceof PDDeviceCMYK)) {
            return null;
        }
        float[] c = colour.getComponents();
        if (c.length != 4) {
            return null;
        }
        float grey = 1f - Math.min(1f, 0.3f * c[0] + 0.59f * c[1] + 0.11f * c[2] + c[3]);
        int v = Math.round(255f * Math.max(0f, Math.min(1f, grey)));
        return new Color(v, v, v);
    }
}
