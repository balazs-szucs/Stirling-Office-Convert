package stirling.software.officeconvert.extract;

import java.io.IOException;

import java.util.Arrays;

import java.util.LinkedHashMap;

import java.util.List;

import java.util.Map;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.pdmodel.graphics.color.PDCalGray;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.common.function.PDFunction;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceN;
import org.apache.pdfbox.pdmodel.graphics.color.PDICCBased;
import org.apache.pdfbox.pdmodel.graphics.color.PDLab;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.color.PDSeparation;

public final class PdfColours {

    private static final double[] D50 = {0.9642, 1.0, 0.8249};

    private static final double[] D65 = {0.9505, 1.0, 1.0890};

    private static final double[][] BRADFORD = {
        {0.8951, 0.2664, -0.1614},
        {-0.7502, 1.7135, 0.0367},
        {0.0389, -0.0685, 1.0296}
    };

    private static final double[][] BRADFORD_INVERSE = {
        {0.9869929, -0.1470543, 0.1599627},
        {0.4323053, 0.5183603, 0.0492912},
        {-0.0085287, 0.0400428, 0.9684867}
    };

    private static final double[][] XYZ_TO_SRGB = {
        {3.2404542, -1.5371385, -0.4985314},
        {-0.9692660, 1.8760108, 0.0415560},
        {0.0556434, -0.2040259, 1.0572252}
    };

    private static final int MAX_TINTED_LAB_RESULTS = 1024;

    private static final int MAX_TINT_FUNCTIONS = 128;

    // Bounded LRU memoisation for tintedLabRgb: solid spot colours recur per glyph/shape,
    // so the same (colour space, tint) conversion repeats constantly. Keyed by colour-space
    // identity plus tint values; both maps are guarded by their own monitor. A cached
    // PDFunction is shared, so eval runs under the function's own lock (Type0 lazily
    // initialises its samples on first eval and is not safe for concurrent eval).
    private static final Map<TintedLabKey, Integer> TINTED_LAB_RESULTS =
            new LinkedHashMap<>(MAX_TINTED_LAB_RESULTS, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<TintedLabKey, Integer> eldest) {
                    return size() > MAX_TINTED_LAB_RESULTS;
                }
            };

    private static final Map<TintFunctionKey, PDFunction> TINT_FUNCTIONS =
            new LinkedHashMap<>(MAX_TINT_FUNCTIONS, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<TintFunctionKey, PDFunction> eldest) {
                    return size() > MAX_TINT_FUNCTIONS;
                }
            };

    private record TintedLabKey(PDColorSpace space, float[] components) {

        TintedLabKey {
            components = components.clone();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof TintedLabKey that
                    && space == that.space
                    && Arrays.equals(components, that.components);
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(space) + Arrays.hashCode(components);
        }
    }

    private record TintFunctionKey(COSBase function) {

        @Override
        public boolean equals(Object other) {
            return other instanceof TintFunctionKey that && function == that.function;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(function);
        }
    }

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
            float[] components = colour.getComponents();
            if (space instanceof PDCalGray cal && components.length > 0) {
                int grey = channel(srgb((float) Math.pow(Math.clamp(components[0], 0f, 1f), cal.getGamma())));
                return grey << 16 | grey << 8 | grey;
            }
            if (space instanceof PDSeparation separation) {
                int special = separationRgb(separation, components);
                if (special >= 0) {
                    return special;
                }
            }
            int tinted = tintedLabRgb(space, components);
            if (tinted >= 0) {
                return tinted;
            }
            if (space instanceof PDLab lab && components.length >= 3) {
                int labRgb = labRgb(lab, components);
                if (labRgb >= 0) {
                    return labRgb;
                }
            }
            float[] rgb = toRgb(space, components);
            return channel(rgb[0]) << 16 | channel(rgb[1]) << 8 | channel(rgb[2]);
        } catch (IOException | RuntimeException e) {
            return fallback;
        }
    }

    private static int separationRgb(PDSeparation separation, float[] components) {
        String name = separation.getColorantName();
        if ("None".equals(name)) {
            return 0xFFFFFF;
        }
        if ("All".equals(name) && components.length > 0) {
            int grey = channel(1f - Math.clamp(components[0], 0f, 1f));
            return grey << 16 | grey << 8 | grey;
        }
        return -1;
    }

    private static int tintedLabRgb(PDColorSpace space, float[] components) throws IOException {
        PDLab lab;
        if (space instanceof PDSeparation separation) {
            if (!(separation.getAlternateColorSpace() instanceof PDLab l)) {
                return -1;
            }
            lab = l;
        } else if (space instanceof PDDeviceN deviceN) {
            if (deviceN.getAttributes() != null
                    || !(deviceN.getAlternateColorSpace() instanceof PDLab l)) {
                return -1;
            }
            lab = l;
        } else {
            return -1;
        }
        COSBase fn = null;
        if (space.getCOSObject() instanceof COSArray array && array.size() > 3) {
            fn = array.getObject(3);
        }
        if (fn == null) {
            return -1;
        }
        TintedLabKey key = new TintedLabKey(space, components);
        synchronized (TINTED_LAB_RESULTS) {
            Integer cached = TINTED_LAB_RESULTS.get(key);
            if (cached != null) {
                return cached;
            }
        }
        PDFunction tint = tintFunction(fn);
        float[] alt;
        synchronized (tint) {
            alt = tint.eval(components);
        }
        int rgb = alt != null && alt.length >= 3 ? labRgb(lab, alt) : -1;
        if (rgb >= 0) {
            synchronized (TINTED_LAB_RESULTS) {
                TINTED_LAB_RESULTS.put(key, rgb);
            }
        }
        return rgb;
    }

    private static PDFunction tintFunction(COSBase fn) throws IOException {
        TintFunctionKey key = new TintFunctionKey(fn);
        synchronized (TINT_FUNCTIONS) {
            PDFunction tint = TINT_FUNCTIONS.get(key);
            if (tint == null) {
                tint = PDFunction.create(fn);
                TINT_FUNCTIONS.put(key, tint);
            }
            return tint;
        }
    }

    static float[] toRgb(PDColorSpace space, float[] components) throws IOException {
        if (space instanceof PDICCBased icc) {
            PDColorSpace alternate = iccAlternate(icc, components);
            if (alternate != null) {
                return alternate.toRGB(fit(components, alternate.getNumberOfComponents()));
            }
        }
        return space.toRGB(components);
    }

    private static float[] fit(float[] components, int count) {
        if (components.length == count) {
            return components;
        }
        float[] fitted = new float[count];
        System.arraycopy(components, 0, fitted, 0, Math.min(count, components.length));
        return fitted;
    }

    public static PDColor fallbackColour(PDColorSpace space, List<COSBase> arguments) {
        if (space == null || space instanceof PDPattern || arguments == null || arguments.isEmpty()) {
            return null;
        }
        float[] operands = new float[arguments.size()];
        for (int i = 0; i < operands.length; i++) {
            if (!(arguments.get(i) instanceof COSNumber number)) {
                return null;
            }
            operands[i] = number.floatValue();
        }
        try {
            if (space instanceof PDICCBased icc) {
                PDColorSpace alternate = iccAlternate(icc, operands);
                if (alternate != null) {
                    return new PDColor(fit(operands, alternate.getNumberOfComponents()), alternate);
                }
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
        return new PDColor(fit(operands, space.getNumberOfComponents()), space);
    }

    private static PDColorSpace iccAlternate(PDICCBased icc, float[] components) throws IOException {
        int declared = icc.getPDStream() == null ? -1
                : icc.getPDStream().getCOSObject().getInt(COSName.getPDFName("N"), -1);
        if (declared < 1) {
            return null;
        }
        if (icc.getNumberOfComponents() != declared || components.length != declared) {
            return icc.getAlternateColorSpace();
        }
        return null;
    }

    private static int labRgb(PDLab lab, float[] v) {
        double[] white = whitePoint(lab);
        if (white == null) {
            return -1;
        }
        double fy = (v[0] + 16.0) / 116.0;
        double fx = fy + v[1] / 500.0;
        double fz = fy - v[2] / 200.0;
        double[] xyz = {white[0] * labInverse(fx), white[1] * labInverse(fy), white[2] * labInverse(fz)};
        double[] adapted = bradford(xyz, white, D65);
        int rgb = 0;
        for (int row = 0; row < 3; row++) {
            double linear = XYZ_TO_SRGB[row][0] * adapted[0] + XYZ_TO_SRGB[row][1] * adapted[1]
                    + XYZ_TO_SRGB[row][2] * adapted[2];
            rgb = rgb << 8 | channel(srgb((float) linear));
        }
        return rgb;
    }

    private static double[] whitePoint(PDLab lab) {
        COSArray wp = null;
        Object cos = lab.getCOSObject();
        org.apache.pdfbox.cos.COSDictionary dict = null;
        if (cos instanceof org.apache.pdfbox.cos.COSDictionary d) {
            dict = d;
        } else if (cos instanceof COSArray a && a.size() > 1
                && a.getObject(1) instanceof org.apache.pdfbox.cos.COSDictionary d) {
            dict = d;
        }
        if (dict != null) {
            wp = dict.getCOSArray(COSName.WHITE_POINT);
        }
        if (wp == null) {
            return D50.clone();
        }
        try {
            double[] white = {floatAt(wp, 0), floatAt(wp, 1), floatAt(wp, 2)};
            if (white[0] > 0 && white[1] > 0 && white[2] > 0
                    && Double.isFinite(white[0]) && Double.isFinite(white[1]) && Double.isFinite(white[2])) {
                return white;
            }
        } catch (RuntimeException e) {
            return null;
        }
        return null;
    }

    private static float floatAt(COSArray array, int index) {
        return ((org.apache.pdfbox.cos.COSNumber) array.getObject(index)).floatValue();
    }

    private static double labInverse(double t) {
        return t > 6.0 / 29.0 ? t * t * t : (108.0 / 841.0) * (t - 4.0 / 29.0);
    }

    private static double[] bradford(double[] xyz, double[] from, double[] to) {
        double[] source = multiply(BRADFORD, from);
        double[] target = multiply(BRADFORD, to);
        double[] cone = multiply(BRADFORD, xyz);
        for (int i = 0; i < 3; i++) {
            cone[i] *= target[i] / source[i];
        }
        return multiply(BRADFORD_INVERSE, cone);
    }

    private static double[] multiply(double[][] m, double[] v) {
        return new double[] {
            m[0][0] * v[0] + m[0][1] * v[1] + m[0][2] * v[2],
            m[1][0] * v[0] + m[1][1] * v[1] + m[1][2] * v[2],
            m[2][0] * v[0] + m[2][1] * v[1] + m[2][2] * v[2]
        };
    }

    private static float srgb(float linear) {
        return linear <= 0.0031308f ? 12.92f * linear : (float) (1.055 * Math.pow(Math.max(linear, 0f), 1 / 2.4) - 0.055);
    }

    private static int channel(float value) {
        return Float.isNaN(value) ? 0 : Math.round(Math.clamp(value, 0f, 1f) * 255);
    }
}
