package stirling.software.officeconvert.extract;

import java.awt.geom.AffineTransform;
import java.awt.geom.NoninvertibleTransformException;
import java.awt.geom.Point2D;
import java.io.IOException;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDAbstractPattern;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDShadingPattern;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType1;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType2;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType3;

final class PatternPaint {

    private PatternPaint() {}

    static int at(PDColor colour, PDResources resources, float x, float y) {
        try {
            COSName name = colour.getPatternName();
            PDAbstractPattern pattern = name == null || resources == null ? null : resources.getPattern(name);
            if (pattern instanceof PDShadingPattern shaded) {
                return shadingAt(shaded, x, y);
            }
            return pattern == null ? -1 : PatternTone.of(colour, resources);
        } catch (IOException | RuntimeException e) {
            return -1;
        }
    }

    private static int shadingAt(PDShadingPattern pattern, float x, float y) throws IOException {
        PDShading shading = pattern.getShading();
        if (shading instanceof PDShadingType1 type1) {
            return type1At(pattern, type1, x, y);
        }
        if (!(shading instanceof PDShadingType2) && !(shading instanceof PDShadingType3)) {
            return -1;
        }
        AffineTransform toPattern;
        try {
            toPattern = pattern.getMatrix().createAffineTransform().createInverse();
        } catch (NoninvertibleTransformException e) {
            return -1;
        }
        Point2D p = toPattern.transform(new Point2D.Float(x, y), null);
        COSArray coords = shading.getCOSObject().getCOSArray(COSName.COORDS);
        if (coords == null || coords.size() < (shading instanceof PDShadingType3 ? 6 : 4)) {
            return -1;
        }
        float[] c = coords.toFloatArray();
        float t;
        if (shading instanceof PDShadingType3) {
            double r1 = Math.max(c[5], 1e-3);
            t = (float) ((p.distance(c[3], c[4]) - c[2]) / Math.max(r1 - c[2], 1e-3));
        } else {
            double dx = c[2] - c[0];
            double dy = c[3] - c[1];
            double len = dx * dx + dy * dy;
            if (len <= 0) {
                return -1;
            }
            t = (float) (((p.getX() - c[0]) * dx + (p.getY() - c[1]) * dy) / len);
        }
        if (t < 0 && !extended(shading, 0) || t > 1 && !extended(shading, 1)) {
            return -1;
        }
        t = Math.clamp(t, 0f, 1f);
        float t0 = 0;
        float t1 = 1;
        COSArray domain = shading.getCOSObject().getCOSArray(COSName.DOMAIN);
        if (domain != null && domain.size() >= 2) {
            float[] d = domain.toFloatArray();
            t0 = d[0];
            t1 = d[1];
        }
        float[] rgb = shading.getColorSpace().toRGB(shading.evalFunction(t0 + t * (t1 - t0)));
        return pack(rgb);
    }

    // Type 1 (function-based): the shading /Matrix maps its /Domain
    // rectangle ([xmin xmax ymin ymax], default [0 1 0 1]) into pattern
    // space, so the domain point is the pattern point mapped back through
    // both matrices (ISO 32000-2 8.7.4.5.2). Outside the rectangle the
    // shading paints nothing.
    private static int type1At(PDShadingPattern pattern, PDShadingType1 shading, float x, float y) throws IOException {
        AffineTransform toDomain;
        try {
            toDomain = shading.getMatrix().createAffineTransform().createInverse();
            toDomain.concatenate(pattern.getMatrix().createAffineTransform().createInverse());
        } catch (NoninvertibleTransformException e) {
            return -1;
        }
        Point2D p = toDomain.transform(new Point2D.Float(x, y), null);
        float[] domain = {0, 1, 0, 1};
        COSArray declared = shading.getDomain();
        if (declared != null) {
            if (declared.size() < 4) {
                return -1;
            }
            domain = declared.toFloatArray();
        }
        double dx = p.getX();
        double dy = p.getY();
        if (dx < Math.min(domain[0], domain[1]) || dx > Math.max(domain[0], domain[1])
                || dy < Math.min(domain[2], domain[3]) || dy > Math.max(domain[2], domain[3])) {
            return -1;
        }
        float[] rgb = shading.getColorSpace().toRGB(shading.evalFunction(new float[] {(float) dx, (float) dy}));
        return pack(rgb);
    }

    private static int pack(float[] rgb) {
        int out = 0;
        for (float v : rgb) {
            out = out << 8 | Math.round(Math.clamp(v, 0f, 1f) * 255);
        }
        return out;
    }

    private static boolean extended(PDShading shading, int end) {
        COSArray ends = shading.getCOSObject().getCOSArray(COSName.EXTEND);
        return ends != null && ends.size() > end && COSBoolean.TRUE.equals(ends.getObject(end));
    }
}
