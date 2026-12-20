package stirling.software.officeconvert.topdf.docx;

import java.awt.Shape;
import java.awt.geom.Path2D;

/** Builds the PDF clip outline from a box-relative path string made by the HTML clip-path parser. */
final class ClipGeometry {

    private ClipGeometry() {}

    static Shape shape(String encoded, float x, float y, float w, float h) {
        if (encoded == null || encoded.isBlank() || !(w > 0 && h > 0)) {
            return null;
        }
        String[] t = encoded.strip().split("\\s+");
        int i = 0;
        boolean evenOdd = false;
        if (t.length > 0 && t[0].equals("E")) {
            evenOdd = true;
            i = 1;
        }
        Path2D.Float path = new Path2D.Float(evenOdd ? Path2D.WIND_EVEN_ODD : Path2D.WIND_NON_ZERO);
        boolean any = false;
        try {
            while (i < t.length) {
                switch (t[i++]) {
                    case "M" -> {
                        path.moveTo(px(t, i, x, w), py(t, i + 1, y, h));
                        i += 2;
                        any = true;
                    }
                    case "L" -> {
                        path.lineTo(px(t, i, x, w), py(t, i + 1, y, h));
                        i += 2;
                        any = true;
                    }
                    case "C" -> {
                        path.curveTo(px(t, i, x, w), py(t, i + 1, y, h), px(t, i + 2, x, w),
                                py(t, i + 3, y, h), px(t, i + 4, x, w), py(t, i + 5, y, h));
                        i += 6;
                        any = true;
                    }
                    case "Z" -> path.closePath();
                    default -> {
                        return null;
                    }
                }
            }
        } catch (NumberFormatException | IndexOutOfBoundsException e) {
            return null;
        }
        return any ? path : null;
    }

    private static float px(String[] t, int i, float x, float w) {
        return x + Float.parseFloat(t[i]) * w;
    }

    private static float py(String[] t, int i, float y, float h) {
        return y + Float.parseFloat(t[i]) * h;
    }
}
