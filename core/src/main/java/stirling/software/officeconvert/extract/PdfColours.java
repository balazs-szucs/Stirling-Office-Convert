package stirling.software.officeconvert.extract;

import java.io.IOException;

import org.apache.pdfbox.pdmodel.common.PDRange;
import org.apache.pdfbox.pdmodel.graphics.color.PDCalGray;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.color.PDICCBased;
import org.apache.pdfbox.pdmodel.graphics.color.PDLab;
import org.apache.pdfbox.pdmodel.common.function.PDFunction;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;

public final class PdfColours {

    private PdfColours() {}

    public static int toRgb(PDColor colour, int fallback) {
        if (colour == null) {
            return fallback;
        }
        try {
            PDColorSpace space = colour.getColorSpace();
            if (space == null) {
                return colour.toRGB() & 0xFFFFFF;
            }
            if (space instanceof PDCalGray cal && colour.getComponents().length > 0) {
                int grey = channel(srgb((float) Math.pow(Math.clamp(colour.getComponents()[0], 0f, 1f), cal.getGamma())));
                return grey << 16 | grey << 8 | grey;
            }
            float[] rgb = space.toRGB(colour.getComponents());
            return channel(rgb[0]) << 16 | channel(rgb[1]) << 8 | channel(rgb[2]);
        } catch (IOException | RuntimeException e) {
            return fallback;
        }
    }

    public static float[] shadingRgb(PDShading shading, float t) throws IOException {
        PDColorSpace space = shading.getColorSpace();
        float[] components = evalFunction(shading, t);
        clampComponents(space, components);
        int rgb = toRgb(new PDColor(components, space), -1);
        return new float[] {
            (rgb >> 16 & 0xFF) / 255f, (rgb >> 8 & 0xFF) / 255f, (rgb & 0xFF) / 255f
        };
    }

    private static float[] evalFunction(PDShading shading, float t) throws IOException {
        if (shading.getShadingType() <= PDShading.SHADING_TYPE3) {
            try {
                PDFunction function = shading.getFunction();
                if (function != null) {
                    return function.eval(new float[] {t});
                }
            } catch (IOException | RuntimeException e) {
            }
        }
        return shading.evalFunction(t);
    }

    private static void clampComponents(PDColorSpace space, float[] values) {
        if (space instanceof PDLab lab) {
            if (values.length > 0) {
                values[0] = Math.clamp(values[0], 0f, 100f);
            }
            if (values.length > 1) {
                values[1] = Math.clamp(values[1], lab.getARange().getMin(), lab.getARange().getMax());
            }
            if (values.length > 2) {
                values[2] = Math.clamp(values[2], lab.getBRange().getMin(), lab.getBRange().getMax());
            }
            return;
        }
        float[] decode = null;
        try {
            decode = space.getDefaultDecode(8);
        } catch (RuntimeException e) {
            decode = null;
        }
        for (int i = 0; i < values.length; i++) {
            float lo = 0f;
            float hi = 1f;
            if (decode != null && decode.length > 2 * i + 1) {
                lo = decode[2 * i];
                hi = decode[2 * i + 1];
            }
            if (space instanceof PDICCBased icc) {
                // An ICC profile may declare wider component ranges than its
                // default decode; keep the wider of the two bounds.
                PDRange range = icc.getRangeForComponent(i);
                lo = Math.min(lo, range.getMin());
                hi = Math.max(hi, range.getMax());
            }
            if (lo <= hi) {
                values[i] = Math.clamp(values[i], lo, hi);
            }
        }
    }

    private static float srgb(float linear) {
        return linear <= 0.0031308f ? 12.92f * linear : (float) (1.055 * Math.pow(linear, 1 / 2.4) - 0.055);
    }

    private static int channel(float value) {
        return Float.isNaN(value) ? 0 : Math.round(Math.clamp(value, 0f, 1f) * 255);
    }
}
