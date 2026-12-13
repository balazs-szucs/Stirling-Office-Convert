package stirling.software.officeconvert.extract;

import java.awt.Composite;
import java.awt.CompositeContext;
import java.awt.RenderingHints;
import java.awt.color.ColorSpace;
import java.awt.color.ICC_ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.ColorModel;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.graphics.blend.BlendMode;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceCMYK;
import org.apache.pdfbox.pdmodel.graphics.state.PDGraphicsState;

/**
 * Overprint simulation for solid DeviceCMYK paint, following MuPDF's
 * overprint-simulation semantics (mutool draw -M 1):
 *
 * <ul>
 * <li>Protection applies only to the stroking paint when OP is set and to the
 * non-stroking paint when op is set. An ExtGState that sets OP without op uses
 * the OP value for non-stroking paint too (PDFBox leaves the previous
 * non-stroking value in that case, see {@link #fixDefault}).
 * <li>OPM odd (1, 3, ...) protects destination components whose source
 * component is zero; OPM even (0, 2, ...) paints every component, which for
 * process colour is the same as no overprint. An absent OPM keeps the
 * previous mode, whose initial value is 0.
 * <li>Only DeviceCMYK source colour participates. DeviceGray, DeviceRGB and
 * calibrated/ICC spaces are converted to the destination instead and never
 * protect components, as in MuPDF when its simulation space is CMYK.
 * <li>Protected components keep the destination value regardless of the
 * constant alpha; the other components blend in CMYK space with that alpha.
 * </ul>
 */
public final class Overprint {

    private Overprint() {}

    /** Source CMYK components when overprint protection applies, else null. */
    public static float[] components(PDGraphicsState gs, boolean stroke) {
        if (gs == null || (stroke ? !gs.isOverprint() : !gs.isNonStrokingOverprint())) {
            return null;
        }
        if ((gs.getOverprintMode() & 1) == 0) {
            return null;
        }
        BlendMode blend = gs.getBlendMode();
        if (blend != null && blend != BlendMode.NORMAL) {
            return null;
        }
        PDColor colour = stroke ? gs.getStrokingColor() : gs.getNonStrokingColor();
        return cmyk(colour);
    }

    /** Exact DeviceCMYK components of a colour, or null for any other space. */
    public static float[] cmyk(PDColor colour) {
        if (colour == null || !(colour.getColorSpace() instanceof PDDeviceCMYK)) {
            return null;
        }
        float[] values = colour.getComponents();
        if (values == null || values.length != 4) {
            return null;
        }
        float[] copy = new float[4];
        for (int i = 0; i < 4; i++) {
            copy[i] = Math.clamp(values[i], 0f, 1f);
        }
        return copy;
    }

    /** Composite that paints a constant CMYK source over an RGB destination, or null. */
    public static Composite composite(PDGraphicsState gs, boolean stroke) {
        float[] cmyk = components(gs, stroke);
        if (cmyk == null) {
            return null;
        }
        double alpha = stroke ? gs.getAlphaConstant() : gs.getNonStrokeAlphaConstant();
        return new CmykComposite(cmyk, (float) Math.clamp(alpha, 0, 1));
    }

    /**
     * Repairs PDFBox's handling of an ExtGState that sets OP without op: the
     * non-stroking overprint control then takes the OP value of the same
     * dictionary instead of keeping whatever an earlier state left behind.
     */
    public static void fixDefault(PDGraphicsState gs, COSDictionary extGs) {
        if (gs == null || extGs == null) {
            return;
        }
        if (extGs.containsKey(COSName.OP) && !extGs.containsKey(COSName.OP_NS)) {
            gs.setNonStrokingOverprint(extGs.getBoolean(COSName.OP, false));
        }
    }

    static float[] toCmyk(float r, float g, float b) {
        ICC_ColorSpace space = CmykSpace.SPACE;
        if (space != null) {
            try {
                return space.fromRGB(new float[] {r, g, b});
            } catch (RuntimeException e) {
                // fall through to the naive inverse
            }
        }
        float k = 1f - Math.max(r, Math.max(g, b));
        if (k >= 1f) {
            return new float[] {0, 0, 0, 1};
        }
        float d = 1f - k;
        return new float[] {(1f - r - k) / d, (1f - g - k) / d, (1f - b - k) / d, k};
    }

    static float[] toRgb(float[] cmyk) {
        try {
            return PDDeviceCMYK.INSTANCE.toRGB(cmyk);
        } catch (IOException | RuntimeException e) {
            if (CmykSpace.SPACE != null) {
                try {
                    return CmykSpace.SPACE.toRGB(cmyk);
                } catch (RuntimeException ignored) {
                    // fall through to the naive conversion
                }
            }
            float k = cmyk[3];
            return new float[] {(1f - cmyk[0]) * (1f - k), (1f - cmyk[1]) * (1f - k),
                    (1f - cmyk[2]) * (1f - k)};
        }
    }

    private static final class CmykSpace {
        static final ICC_ColorSpace SPACE = load();

        private static ICC_ColorSpace load() {
            try (InputStream in = PDDeviceCMYK.class.getResourceAsStream(
                    "/org/apache/pdfbox/resources/icc/CGATS001Compat-v2-micro.icc")) {
                if (in != null) {
                    return new ICC_ColorSpace(ICC_Profile.getInstance(in));
                }
            } catch (IOException | RuntimeException e) {
                // the naive inverse in toCmyk is the fallback
            }
            return null;
        }
    }

    private static final class CmykComposite implements Composite {

        private final float[] cmyk;
        private final float alpha;

        CmykComposite(float[] cmyk, float alpha) {
            this.cmyk = cmyk;
            this.alpha = alpha;
        }

        @Override
        public CompositeContext createContext(ColorModel srcModel, ColorModel dstModel, RenderingHints hints) {
            return new Ctx(srcModel, dstModel);
        }

        private final class Ctx implements CompositeContext {

            private final ColorModel srcModel;
            private final ColorModel dstModel;
            private final Map<Long, float[]> cache = new HashMap<>();

            Ctx(ColorModel srcModel, ColorModel dstModel) {
                this.srcModel = srcModel;
                this.dstModel = dstModel;
            }

            @Override
            public void dispose() {}

            @Override
            public void compose(Raster src, Raster dstIn, WritableRaster dstOut) {
                int x0 = src.getMinX();
                int y0 = src.getMinY();
                int width = Math.min(Math.min(src.getWidth(), dstIn.getWidth()), dstOut.getWidth());
                int height = Math.min(Math.min(src.getHeight(), dstIn.getHeight()), dstOut.getHeight());
                int x1 = x0 + width;
                int y1 = y0 + height;
                int dstInX = dstIn.getMinX() - x0;
                int dstInY = dstIn.getMinY() - y0;
                int dstOutX = dstOut.getMinX() - x0;
                int dstOutY = dstOut.getMinY() - y0;

                int srcCols = srcModel.getNumColorComponents();
                boolean srcAlpha = src.getNumBands() > srcCols;
                int dstCols = dstModel.getNumColorComponents();
                boolean dstAlpha = dstIn.getNumBands() > dstCols;
                ColorSpace dstSpace = dstModel.getColorSpace();
                boolean dstRgb = dstSpace.getType() == ColorSpace.TYPE_RGB;

                Object srcPixel = null;
                Object dstPixel = null;
                float[] srcComp = new float[Math.max(srcCols + 1, src.getNumBands())];
                float[] dstComp = new float[Math.max(dstCols + 1, dstIn.getNumBands())];
                float[] result = new float[dstComp.length];
                for (int y = y0; y < y1; y++) {
                    for (int x = x0; x < x1; x++) {
                        srcPixel = src.getDataElements(x, y, srcPixel);
                        dstPixel = dstIn.getDataElements(dstInX + x, dstInY + y, dstPixel);
                        srcComp = srcModel.getNormalizedComponents(srcPixel, srcComp, 0);
                        dstComp = dstModel.getNormalizedComponents(dstPixel, dstComp, 0);
                        float sa = srcAlpha ? srcComp[srcCols] : 1f;
                        float a = Math.clamp(sa * alpha, 0f, 1f);
                        if (a <= 0f) {
                            dstOut.setDataElements(dstOutX + x, dstOutY + y, dstPixel);
                            continue;
                        }
                        float da = dstAlpha ? dstComp[dstCols] : 1f;
                        float[] rgb;
                        if (dstRgb) {
                            rgb = new float[] {dstComp[0], dstComp[1], dstComp[2]};
                        } else {
                            rgb = dstSpace.toRGB(dstComp);
                        }
                        float resultAlpha = da + a * (1f - da);
                        long key = ((long) Math.round(Math.clamp(rgb[0], 0f, 1f) * 255) << 24)
                                | ((long) Math.round(Math.clamp(rgb[1], 0f, 1f) * 255) << 16)
                                | ((long) Math.round(Math.clamp(rgb[2], 0f, 1f) * 255) << 8)
                                | Math.round(a * 255)
                                | ((long) (da <= 0f ? 1 : 0) << 32);
                        float[] cached = cache.get(key);
                        float[] outRgb;
                        if (cached == null) {
                            float[] dstCmyk = da <= 0f ? new float[4] : toCmyk(rgb[0], rgb[1], rgb[2]);
                            float[] merged = new float[4];
                            for (int i = 0; i < 4; i++) {
                                merged[i] = cmyk[i] == 0f ? dstCmyk[i]
                                        : a * cmyk[i] + (1f - a) * dstCmyk[i];
                            }
                            outRgb = toRgb(merged);
                            cache.put(key, outRgb.clone());
                        } else {
                            outRgb = new float[] {Math.clamp(cached[0], 0f, 1f),
                                    Math.clamp(cached[1], 0f, 1f), Math.clamp(cached[2], 0f, 1f)};
                        }
                        if (dstRgb) {
                            result[0] = outRgb[0];
                            result[1] = outRgb[1];
                            result[2] = outRgb[2];
                        } else {
                            float[] converted = dstSpace.fromRGB(outRgb);
                            System.arraycopy(converted, 0, result, 0,
                                    Math.min(dstCols, converted.length));
                        }
                        if (dstAlpha) {
                            result[dstCols] = resultAlpha;
                        }
                        for (int i = 0; i < dstCols; i++) {
                            result[i] = Math.clamp(result[i], 0f, 1f);
                        }
                        dstPixel = dstModel.getDataElements(result, 0, dstPixel);
                        dstOut.setDataElements(dstOutX + x, dstOutY + y, dstPixel);
                    }
                }
            }
        }
    }
}
