package stirling.software.officeconvert.svg;

import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.awt.Shape;

final class Num {

    private Num() {}

    static void append(StringBuilder sb, double v, int decimals) {
        if (!Double.isFinite(v)) {
            sb.append('0');
            return;
        }
        long scale = decimals == 2 ? 100 : decimals == 3 ? 1000 : decimals == 4 ? 10_000 : decimals == 1 ? 10
                : decimals == 5 ? 100_000 : 1_000_000;
        if (Math.abs(v) * scale >= 9.0e17) {
            sb.append(Math.round(v));
            return;
        }
        long r = Math.round(v * scale);
        if (r == 0) {
            sb.append('0');
            return;
        }
        if (r < 0) {
            sb.append('-');
            r = -r;
        }
        long whole = r / scale;
        long frac = r % scale;
        sb.append(whole);
        if (frac != 0) {
            sb.append('.');
            long div = scale / 10;
            while (frac != 0 && div > 0) {
                sb.append((char) ('0' + frac / div));
                frac %= div;
                div /= 10;
            }
        }
    }

    /**
     * Append {@code v} rounded to {@code sig} significant figures, trailing zeros stripped
     * . Fixed decimal places misjudge both ends of a transform matrix: an entry of
     * 0.33333 wastes a character at five places, while a 1/4000 image scale rounded to
     * three places loses a tenth of the picture. Four significant figures keep the error
     * within half an ulp of the fourth digit at any magnitude (at most 5e-5 absolute for
     * the sub-unit entries transforms usually carry), and integral or short values stay
     * short. Magnitudes outside the range a coordinate transform can carry fall back to
     * the plain five-place form.
     */
    static void appendSig(StringBuilder sb, double v, int sig) {
        if (!Double.isFinite(v) || v == 0) {
            sb.append('0');
            return;
        }
        double av = Math.abs(v);
        int exp = (int) Math.floor(Math.log10(av));
        if (exp < -6 || exp > 12) {
            append(sb, v, 5);
            return;
        }
        long low = 1;
        for (int i = 1; i < sig; i++) {
            low *= 10;
        }
        long r = Math.round(av * Math.pow(10, sig - 1 - exp));
        while (r < low) {
            r *= 10;
            exp--;
        }
        if (r >= low * 10) {
            r /= 10;
            exp++;
        }
        String digits = Long.toString(r);
        if (v < 0) {
            sb.append('-');
        }
        if (exp >= 0) {
            int whole = exp + 1;
            if (whole >= digits.length()) {
                sb.append(digits);
                sb.append("0".repeat(whole - digits.length()));
                return;
            }
            int end = digits.length();
            while (end > whole && digits.charAt(end - 1) == '0') {
                end--;
            }
            sb.append(digits, 0, whole);
            if (end > whole) {
                sb.append('.').append(digits, whole, end);
            }
        } else {
            int end = digits.length();
            while (end > 0 && digits.charAt(end - 1) == '0') {
                end--;
            }
            sb.append("0.");
            sb.append("0".repeat(-exp - 1));
            sb.append(digits, 0, Math.max(end, 1));
        }
    }

    static String of(double v) {
        StringBuilder sb = new StringBuilder(12);
        append(sb, v, 2);
        return sb.toString();
    }

    static String of(double v, int decimals) {
        StringBuilder sb = new StringBuilder(12);
        append(sb, v, decimals);
        return sb.toString();
    }

    static void matrix(StringBuilder sb, AffineTransform t) {
        sb.append("matrix(");
        appendSig(sb, t.getScaleX(), 4);
        sb.append(' ');
        appendSig(sb, t.getShearY(), 4);
        sb.append(' ');
        appendSig(sb, t.getShearX(), 4);
        sb.append(' ');
        appendSig(sb, t.getScaleY(), 4);
        sb.append(' ');
        append(sb, t.getTranslateX(), 2);
        sb.append(' ');
        append(sb, t.getTranslateY(), 2);
        sb.append(')');
    }

    static String matrix(AffineTransform t) {
        StringBuilder sb = new StringBuilder(64);
        matrix(sb, t);
        return sb.toString();
    }

    static void hex(StringBuilder sb, int rgb) {
        String digits = "0123456789abcdef";
        sb.append('#');
        for (int shift = 20; shift >= 0; shift -= 4) {
            sb.append(digits.charAt((rgb >> shift) & 0xF));
        }
    }

    static String hex(int rgb) {
        StringBuilder sb = new StringBuilder(7);
        hex(sb, rgb);
        return sb.toString();
    }

    static int path(StringBuilder sb, Shape shape, AffineTransform t, int decimals) {
        PathIterator it = shape.getPathIterator(t);
        double[] c = new double[6];
        int segments = 0;
        while (!it.isDone()) {
            int type = it.currentSegment(c);
            switch (type) {
                case PathIterator.SEG_MOVETO -> {
                    sb.append('M');
                    point(sb, c[0], c[1], decimals);
                }
                case PathIterator.SEG_LINETO -> {
                    sb.append('L');
                    point(sb, c[0], c[1], decimals);
                }
                case PathIterator.SEG_QUADTO -> {
                    sb.append('Q');
                    point(sb, c[0], c[1], decimals);
                    sb.append(' ');
                    point(sb, c[2], c[3], decimals);
                }
                case PathIterator.SEG_CUBICTO -> {
                    sb.append('C');
                    point(sb, c[0], c[1], decimals);
                    sb.append(' ');
                    point(sb, c[2], c[3], decimals);
                    sb.append(' ');
                    point(sb, c[4], c[5], decimals);
                }
                case PathIterator.SEG_CLOSE -> sb.append('Z');
                default -> { }
            }
            segments++;
            it.next();
        }
        return segments;
    }

    private static void point(StringBuilder sb, double x, double y, int decimals) {
        append(sb, x, decimals);
        sb.append(' ');
        append(sb, y, decimals);
    }

    static boolean evenOdd(Shape shape) {
        return shape.getPathIterator(null).getWindingRule() == PathIterator.WIND_EVEN_ODD;
    }
}
