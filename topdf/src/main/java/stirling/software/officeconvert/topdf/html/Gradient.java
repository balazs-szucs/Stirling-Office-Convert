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

    private final String source;
    private final boolean radial;
    private final boolean conic;
    private final boolean repeating;
    private final double angle;
    private final double fromDeg;
    private final float atX;
    private final float atY;
    private final String corner;
    private final float[] fractions;
    private final Color[] colors;

    private Gradient(String source, boolean radial, boolean conic, boolean repeating, double angle, double fromDeg,
            float atX, float atY, String corner, float[] fractions, Color[] colors) {
        this.source = source;
        this.radial = radial;
        this.conic = conic;
        this.repeating = repeating;
        this.angle = angle;
        this.fromDeg = fromDeg;
        this.atX = atX;
        this.atY = atY;
        this.corner = corner;
        this.fractions = fractions;
        this.colors = colors;
    }

    static Gradient parse(String css) {
        if (css == null) {
            return null;
        }
        String s = css.strip().toLowerCase(Locale.ROOT);
        boolean repeating = s.startsWith("repeating-");
        String kind = repeating ? s.substring("repeating-".length()) : s;
        boolean conic = kind.startsWith("conic-gradient(");
        boolean radial = kind.startsWith("radial-gradient(");
        if ((!conic && !radial && !kind.startsWith("linear-gradient(")) || !s.endsWith(")")) {
            return null;
        }
        if (repeating && !conic) {
            return null;
        }
        List<String> args = Css.splitTopLevel(s.substring(s.indexOf('(') + 1, s.length() - 1), ',');
        double angle = 180;
        double fromDeg = 0;
        float atX = 0.5f;
        float atY = 0.5f;
        String corner = null;
        int first = 0;
        String head = args.isEmpty() ? "" : args.get(0).strip();
        if (conic) {
            List<String> tokens = Css.tokens(head);
            int i = 0;
            while (i < tokens.size()) {
                if (tokens.get(i).equals("from") && i + 1 < tokens.size()) {
                    fromDeg = degrees(tokens.get(++i));
                } else if (tokens.get(i).equals("at")) {
                    float[] xy = atPosition(tokens, i + 1);
                    atX = xy[0];
                    atY = xy[1];
                    i += (int) xy[2];
                } else {
                    break;
                }
                i++;
            }
            if (i > 0) {
                first = 1;
            }
        } else if (!radial && head.startsWith("to ")) {
            corner = head.substring(3).strip();
            angle = side(corner);
            first = 1;
        } else if (!radial && head.matches("-?[0-9.]+(deg|turn|rad|grad)")) {
            angle = degrees(head);
            first = 1;
        } else if (radial && !head.isEmpty() && startsAsColor(head) == null) {
            first = 1;
        }
        List<Float> at = new ArrayList<>();
        List<Color> stops = new ArrayList<>();
        for (int i = first; i < args.size() && stops.size() < MAX_STOPS; i++) {
            List<String> parts = Css.tokens(args.get(i).strip());
            Integer c = parts.isEmpty() ? null : Css.color(parts.get(0));
            if (c == null) {
                continue;
            }
            Color color = c < 0 ? Color.WHITE : new Color(c);
            Float pos = parts.size() > 1 ? stopPosition(parts.get(1), conic) : null;
            stops.add(color);
            at.add(pos);
            if (parts.size() > 2 && stopPosition(parts.get(2), conic) != null && stops.size() < MAX_STOPS) {
                stops.add(color);
                at.add(stopPosition(parts.get(2), conic));
            }
        }
        if (stops.size() < 2) {
            return null;
        }
        float[] fr = conic ? conicFractions(at) : fractions(at);
        return new Gradient(s, radial, conic, repeating, angle, fromDeg, atX, atY, corner, fr,
                stops.toArray(new Color[0]));
    }

    private static float[] atPosition(List<String> tokens, int from) {
        float x = 0.5f;
        float y = 0.5f;
        boolean setX = false;
        boolean setY = false;
        int used = 0;
        for (int i = from; i < tokens.size() && used < 2; i++) {
            String token = tokens.get(i);
            if (startsAsColor(token) != null) {
                break;
            }
            Float f = fraction(token);
            switch (token) {
                case "left" -> {
                    x = 0;
                    setX = true;
                }
                case "right" -> {
                    x = 1;
                    setX = true;
                }
                case "top" -> {
                    y = 0;
                    setY = true;
                }
                case "bottom" -> {
                    y = 1;
                    setY = true;
                }
                case "center" -> {
                    if (!setX) {
                        setX = true;
                    } else {
                        setY = true;
                    }
                }
                default -> {
                    if (f == null) {
                        return new float[] {x, y, used};
                    }
                    if (!setX) {
                        x = f;
                        setX = true;
                    } else if (!setY) {
                        y = f;
                        setY = true;
                    }
                }
            }
            used++;
        }
        return new float[] {x, y, used};
    }

    private static Float fraction(String token) {
        if (token == null || !token.endsWith("%")) {
            return null;
        }
        try {
            float f = Float.parseFloat(token.substring(0, token.length() - 1)) / 100f;
            return Float.isFinite(f) ? Math.max(0, Math.min(1, f)) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Float stopPosition(String token, boolean conic) {
        Float pct = position(token);
        if (pct != null || !conic) {
            return pct;
        }
        if (token.matches("-?[0-9.]+(deg|turn|rad|grad)")) {
            return (float) (degrees(token) / 360.0);
        }
        return null;
    }

    private static float[] conicFractions(List<Float> at) {
        int n = at.size();
        float[] f = new float[n];
        at.set(0, at.get(0) == null ? 0f : at.get(0));
        at.set(n - 1, at.get(n - 1) == null ? 1f : at.get(n - 1));
        for (int i = 0; i < n; i++) {
            if (at.get(i) != null) {
                f[i] = at.get(i);
                continue;
            }
            int next = i;
            while (at.get(next) == null) {
                next++;
            }
            float from = f[i - 1];
            float to = at.get(next);
            for (int k = i; k < next; k++) {
                f[k] = from + (to - from) * (k - i + 1) / (next - i + 1);
            }
            i = next - 1;
        }
        float last = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            f[i] = Math.max(f[i], last);
            last = f[i];
        }
        return f;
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

    private static Float position(String v) {
        if (!v.endsWith("%")) {
            return null;
        }
        try {
            float f = Float.parseFloat(v.substring(0, v.length() - 1)) / 100f;
            return Float.isFinite(f) ? f : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static float[] fractions(List<Float> at) {
        int n = at.size();
        float[] f = new float[n];
        at.set(0, at.get(0) == null ? 0f : at.get(0));
        at.set(n - 1, at.get(n - 1) == null ? 1f : at.get(n - 1));
        for (int i = 0; i < n; i++) {
            if (at.get(i) != null) {
                f[i] = at.get(i);
                continue;
            }
            int next = i;
            while (at.get(next) == null) {
                next++;
            }
            float from = f[i - 1];
            float to = at.get(next);
            for (int k = i; k < next; k++) {
                f[k] = from + (to - from) * (k - i + 1) / (next - i + 1);
            }
            i = next - 1;
        }
        float last = -1;
        for (int i = 0; i < n; i++) {
            float v = Math.max(0, Math.min(1, f[i]));
            v = Math.max(v, last + 1e-4f);
            f[i] = v;
            last = v;
        }
        float top = f[n - 1];
        if (top > 1) {
            for (int i = 0; i < n; i++) {
                f[i] = f[i] / top;
            }
        }
        return f;
    }

    String key(float widthPt, float heightPt, float cornerPt) {
        int[] px = pixels(widthPt, heightPt);
        return source + "@" + px[0] + "x" + px[1] + (cornerPt > 0 ? "r" + Math.round(cornerPt * 10) : "");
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
        if (conic) {
            double arc = rounded ? 2 * Math.min(cornerPt * w / widthPt, Math.min(w, h) / 2.0) : 0;
            fillConic(img, w, h, arc);
        } else {
            Graphics2D g = img.createGraphics();
            try {
                g.setPaint(paint(w, h));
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

    private Paint paint(int w, int h) {
        if (radial) {
            double rx = w / 2.0 * Math.sqrt(2);
            double ry = h / 2.0 * Math.sqrt(2);
            AffineTransform t = new AffineTransform();
            t.translate(w / 2.0, h / 2.0);
            t.scale(1, ry / Math.max(1e-3, rx));
            return new RadialGradientPaint(new Point2D.Double(0, 0), (float) Math.max(1, rx), new Point2D.Double(0, 0),
                    fractions, colors, MultipleGradientPaint.CycleMethod.NO_CYCLE,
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
        return new LinearGradientPaint(start, end, fractions, colors);
    }

    // No Java2D conic paint, so shade per pixel.
    private void fillConic(BufferedImage img, int w, int h, double arc) {
        double cx = atX * w;
        double cy = atY * h;
        RoundRectangle2D shape = arc > 0 ? new RoundRectangle2D.Double(0, 0, w, h, arc, arc) : null;
        float period = fractions[fractions.length - 1] - fractions[0];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (shape != null && !shape.contains(x + 0.5, y + 0.5)) {
                    continue;
                }
                double ang = Math.toDegrees(Math.atan2(x + 0.5 - cx, -(y + 0.5 - cy)));
                double rel = (ang - fromDeg) % 360.0;
                if (rel < 0) {
                    rel += 360.0;
                }
                float t = (float) (rel / 360.0);
                if (repeating) {
                    if (period <= 1e-9f) {
                        img.setRGB(x, y, colors[colors.length - 1].getRGB());
                        continue;
                    }
                    float m = (t - fractions[0]) % period;
                    if (m < 0) {
                        m += period;
                    }
                    t = fractions[0] + m;
                }
                img.setRGB(x, y, conicColor(t));
            }
        }
    }

    private int conicColor(float t) {
        int last = fractions.length - 1;
        if (t <= fractions[0]) {
            return colors[0].getRGB();
        }
        if (t >= fractions[last]) {
            return colors[last].getRGB();
        }
        for (int i = 0; i < last; i++) {
            float f0 = fractions[i];
            float f1 = fractions[i + 1];
            if (t < f1 || i == last - 1) {
                if (f1 <= f0) {
                    return colors[i + 1].getRGB();
                }
                float k = (t - f0) / (f1 - f0);
                Color a = colors[i];
                Color b = colors[i + 1];
                int r = Math.round(a.getRed() + (b.getRed() - a.getRed()) * k);
                int g = Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * k);
                int bl = Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * k);
                return 0xFF000000 | r << 16 | g << 8 | bl;
            }
        }
        return colors[last].getRGB();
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
