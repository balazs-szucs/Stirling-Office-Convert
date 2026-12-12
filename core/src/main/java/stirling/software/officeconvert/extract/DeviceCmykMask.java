package stirling.software.officeconvert.extract;

import java.awt.Color;
import java.awt.Paint;
import java.io.IOException;

import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceCMYK;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;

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
