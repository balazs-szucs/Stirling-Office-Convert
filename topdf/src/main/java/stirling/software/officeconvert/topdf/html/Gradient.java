package stirling.software.officeconvert.topdf.html;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.LinearGradientPaint;
import java.awt.MultipleGradientPaint;
import java.awt.Paint;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

final class Gradient {

    static final int MAX_STOPS = 32;
    static final long MAX_PIXELS = 1_500_000L;
    static final float PIXELS_PER_POINT = 1.5f;

    record Painted(byte[] bytes, String ext, int pixelWidth, int pixelHeight) {}

    private record At(int kind, float value, String calc) {

        static final int NONE = 0;
        static final int FRACTION = 1;
        static final int POINTS = 2;
        static final int CALC = 3;

        static At none() {
            return new At(NONE, 0, null);
        }
    }

    private record Stop(Color color, At at) {}

    private record Resolved(float[] fractions, Color[] colors) {}

    private final String source;
    private final boolean radial;
    private final double angle;
    private final String corner;
    private final List<Stop> stops;
    private final float em;

    private Gradient(String source, boolean radial, double angle, String corner, List<Stop> stops, float em) {
        this.source = source;
        this.radial = radial;
        this.angle = angle;
        this.corner = corner;
        this.stops = stops;
        this.em = em;
    }

    static Gradient parse(String css) {
        return parse(css, Look.ROOT_SIZE);
    }

    static Gradient parse(String css, float em) {
        if (css == null) {
            return null;
        }
        String s = css.strip().toLowerCase(Locale.ROOT);
        boolean radial = s.startsWith("radial-gradient(");
        if (!radial && !s.startsWith("linear-gradient(") || !s.endsWith(")")) {
            return null;
        }
        List<String> args = Css.splitTopLevel(s.substring(s.indexOf('(') + 1, s.length() - 1), ',');
        double angle = 180;
        String corner = null;
        int first = 0;
        String head = args.isEmpty() ? "" : args.get(0).strip();
        if (!radial && head.startsWith("to ")) {
            corner = head.substring(3).strip();
            angle = side(corner);
            first = 1;
        } else if (!radial && head.matches("-?[0-9.]+(deg|turn|rad|grad)")) {
            angle = degrees(head);
            first = 1;
        } else if (radial && !head.isEmpty() && startsAsColor(head) == null) {
            first = 1;
        }
        List<Stop> stops = new ArrayList<>();
        for (int i = first; i < args.size() && stops.size() < MAX_STOPS; i++) {
            List<String> parts = Css.tokens(args.get(i).strip());
            Integer c = parts.isEmpty() ? null : Css.color(parts.get(0));
            if (c == null) {
                continue;
            }
            Color color = c < 0 ? Color.WHITE : new Color(c);
            At pos = parts.size() > 1 ? position(parts.get(1), em) : At.none();
            stops.add(new Stop(color, pos == null ? At.none() : pos));
            // Two positions on one stop are two stops
            if (parts.size() > 2 && stops.size() < MAX_STOPS) {
                At second = position(parts.get(2), em);
                if (second != null) {
                    stops.add(new Stop(color, second));
                }
            }
        }
        if (stops.size() < 2) {
            return null;
        }
        return new Gradient(s, radial, angle, corner, stops, em);
    }

    private static Integer startsAsColor(String arg) {
        List<String> parts = Css.tokens(arg);
        return parts.isEmpty() ? null : Css.color(parts.get(0));
    }

    private static double side(String to) {
        boolean top = to.contains("top");
        boolean bottom = to.contains("bottom");
        boolean left = to.contains("left");
        boolean right = to.contains("right");
        if (top && right) {
            return 45;
        }
        if (bottom && right) {
            return 135;
        }
        if (bottom && left) {
            return 225;
        }
        if (top && left) {
            return 315;
        }
        return top ? 0 : right ? 90 : left ? 270 : 180;
    }

    private static double degrees(String v) {
        try {
            if (v.endsWith("deg")) {
                return Double.parseDouble(v.substring(0, v.length() - 3));
            }
            if (v.endsWith("grad")) {
                return Double.parseDouble(v.substring(0, v.length() - 4)) * 0.9;
            }
            if (v.endsWith("rad")) {
                return Math.toDegrees(Double.parseDouble(v.substring(0, v.length() - 3)));
            }
            return Double.parseDouble(v.substring(0, v.length() - 4)) * 360;
        } catch (NumberFormatException e) {
            return 180;
        }
    }

    private static At position(String v, float em) {
        String s = v.strip().toLowerCase(Locale.ROOT);
        if (s.endsWith("%")) {
            try {
                float f = Float.parseFloat(s.substring(0, s.length() - 1)) / 100f;
                return Float.isFinite(f) ? new At(At.FRACTION, f, null) : null;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (s.contains("%") && (s.startsWith("calc(") || s.startsWith("min(") || s.startsWith("max(")
                || s.startsWith("clamp("))) {
            return new At(At.CALC, 0, s);
        }
        Float pt = Css.length(s, em, 0);
        return pt == null ? null : new At(At.POINTS, pt, null);
    }

    private float resolveAt(At at, double linePt) {
        return switch (at.kind()) {
            case At.FRACTION -> at.value();
            case At.POINTS -> (float) (at.value() / linePt);
            case At.CALC -> {
                Float pt = Css.length(at.calc(), em, (float) linePt);
                yield pt == null ? 0f : (float) (pt / linePt);
            }
            default -> 0f;
        };
    }

    private Resolved resolved(double linePt) {
        int n = stops.size();
        float[] f = new float[n];
        Color[] colors = new Color[n];
        boolean[] placed = new boolean[n];
        for (int i = 0; i < n; i++) {
            colors[i] = stops.get(i).color();
            if (stops.get(i).at().kind() != At.NONE) {
                f[i] = resolveAt(stops.get(i).at(), linePt);
                placed[i] = true;
            }
        }
        if (!placed[0]) {
            f[0] = 0f;
            placed[0] = true;
        }
        if (!placed[n - 1]) {
            f[n - 1] = 1f;
            placed[n - 1] = true;
        }
        float highest = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            if (placed[i]) {
                f[i] = Math.max(f[i], highest);
                highest = f[i];
            }
        }
        for (int i = 1; i < n - 1; i++) {
            if (placed[i]) {
                continue;
            }
            int next = i;
            while (!placed[next]) {
                next++;
            }
            for (int k = i; k < next; k++) {
                f[k] = f[i - 1] + (f[next] - f[i - 1]) * (k - i + 1) / (float) (next - i + 1);
            }
            i = next - 1;
        }
        List<Float> visF = new ArrayList<>();
        List<Color> visC = new ArrayList<>();
        visF.add(0f);
        visC.add(colourAt(0f, f, colors));
        for (int i = 0; i < n; i++) {
            if (f[i] > 0f && f[i] < 1f) {
                visF.add(f[i]);
                visC.add(colors[i]);
            }
        }
        visF.add(1f);
        visC.add(colourAt(1f, f, colors));
        float[] out = new float[visF.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = visF.get(i);
        }
        for (int i = 1; i < out.length; i++) {
            out[i] = Math.max(out[i], out[i - 1] + 1e-4f);
        }
        if (out[out.length - 1] > 1f) {
            out[out.length - 1] = 1f;
            for (int i = out.length - 2; i >= 0; i--) {
                out[i] = Math.min(out[i], out[i + 1] - 1e-4f);
            }
        }
        return new Resolved(out, visC.toArray(new Color[0]));
    }

    private static Color colourAt(float t, float[] f, Color[] colors) {
        int at = -1;
        for (int i = 0; i < f.length; i++) {
            if (f[i] <= t) {
                at = i;
            } else {
                break;
            }
        }
        if (at < 0) {
            return colors[0];
        }
        if (f[at] == t || at == f.length - 1) {
            return colors[at];
        }
        float w = (t - f[at]) / (f[at + 1] - f[at]);
        Color a = colors[at];
        Color b = colors[at + 1];
        return new Color(Math.round(a.getRed() + (b.getRed() - a.getRed()) * w),
                Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * w),
                Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * w));
    }

    String key(float widthPt, float heightPt, float cornerPt) {
        int[] px = pixels(widthPt, heightPt);
        return source + "@" + px[0] + "x" + px[1] + (cornerPt > 0 ? "r" + Math.round(cornerPt * 10) : "")
                + "e" + em;
    }

    static long pixelCount(float widthPt, float heightPt) {
        int[] px = pixels(widthPt, heightPt);
        return (long) px[0] * px[1];
    }

    private static int[] pixels(float widthPt, float heightPt) {
        float scale = PIXELS_PER_POINT;
        long px = (long) Math.ceil(widthPt * scale) * (long) Math.ceil(heightPt * scale);
        if (px > MAX_PIXELS) {
            scale *= (float) Math.sqrt((double) MAX_PIXELS / px);
        }
        return new int[] {Math.max(1, Math.round(widthPt * scale)), Math.max(1, Math.round(heightPt * scale))};
    }

    Painted paint(float widthPt, float heightPt, float cornerPt) {
        if (!(widthPt >= 1) || !(heightPt >= 1)) {
            return null;
        }
        int[] px = pixels(widthPt, heightPt);
        int w = px[0];
        int h = px[1];
        boolean rounded = cornerPt > 0;
        BufferedImage img = new BufferedImage(w, h, rounded ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setPaint(paint(w, h, resolved(linePt(widthPt, heightPt, w, h))));
            if (rounded) {
                double arc = 2 * Math.min(cornerPt * w / widthPt, Math.min(w, h) / 2.0);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.fill(new RoundRectangle2D.Double(0, 0, w, h, arc, arc));
            } else {
                g.fillRect(0, 0, w, h);
            }
        } finally {
            g.dispose();
        }
        try {
            return rounded ? new Painted(png(img), "png", w, h) : new Painted(jpeg(img), "jpeg", w, h);
        } catch (IOException e) {
            return null;
        }
    }

    private static byte[] png(BufferedImage img) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream ios = new MemoryCacheImageOutputStream(out)) {
            ImageIO.write(img, "png", ios);
        }
        return out.toByteArray();
    }

    private double linePt(float widthPt, float heightPt, int w, int h) {
        if (radial) {
            return Math.max(1e-3, widthPt / 2.0 * Math.sqrt(2));
        }
        double a = Math.toRadians(corner != null && corner.contains(" ") ? cornerAngle(w, h) : angle);
        return Math.max(1e-3, Math.abs(widthPt * Math.sin(a)) + Math.abs(heightPt * Math.cos(a)));
    }

    private Paint paint(int w, int h, Resolved resolved) {
        if (radial) {
            double rx = w / 2.0 * Math.sqrt(2);
            double ry = h / 2.0 * Math.sqrt(2);
            AffineTransform t = new AffineTransform();
            t.translate(w / 2.0, h / 2.0);
            t.scale(1, ry / Math.max(1e-3, rx));
            return new RadialGradientPaint(new Point2D.Double(0, 0), (float) Math.max(1, rx), new Point2D.Double(0, 0),
                    resolved.fractions(), resolved.colors(), MultipleGradientPaint.CycleMethod.NO_CYCLE,
                    MultipleGradientPaint.ColorSpaceType.SRGB, t);
        }
        double a = Math.toRadians(corner != null && corner.contains(" ") ? cornerAngle(w, h) : angle);
        double dx = Math.sin(a);
        double dy = -Math.cos(a);
        double half = (Math.abs(w * dx) + Math.abs(h * dy)) / 2;
        Point2D start = new Point2D.Double(w / 2.0 - dx * half, h / 2.0 - dy * half);
        Point2D end = new Point2D.Double(w / 2.0 + dx * half, h / 2.0 + dy * half);
        if (start.distance(end) < 1e-3) {
            end = new Point2D.Double(start.getX(), start.getY() + 1);
        }
        return new LinearGradientPaint(start, end, resolved.fractions(), resolved.colors());
    }

    private double cornerAngle(int w, int h) {
        double toward = Math.toDegrees(Math.atan2(h, w));
        return switch ((int) side(corner)) {
            case 45 -> toward;
            case 135 -> 180 - toward;
            case 225 -> 180 + toward;
            default -> 360 - toward;
        };
    }

    private static byte[] jpeg(BufferedImage img) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream ios = new MemoryCacheImageOutputStream(out)) {
            writer.setOutput(ios);
            ImageWriteParam p = writer.getDefaultWriteParam();
            p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            p.setCompressionQuality(0.92f);
            writer.write(null, new IIOImage(img, null, null), p);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }
}
