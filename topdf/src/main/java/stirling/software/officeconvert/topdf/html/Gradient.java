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
    private final double angle;
    private final String corner;
    private final float[] fractions;
    private final Color[] colors;

    private Gradient(String source, boolean radial, double angle, String corner, float[] fractions, Color[] colors) {
        this.source = source;
        this.radial = radial;
        this.angle = angle;
        this.corner = corner;
        this.fractions = fractions;
        this.colors = colors;
    }

    static Gradient parse(String css) {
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
        List<Float> at = new ArrayList<>();
        List<Color> stops = new ArrayList<>();
        for (int i = first; i < args.size() && stops.size() < MAX_STOPS; i++) {
            List<String> parts = Css.tokens(args.get(i).strip());
            Integer c = parts.isEmpty() ? null : Css.color(parts.get(0));
            if (c == null) {
                continue;
            }
            Color color = stopColor(parts.get(0), c);
            Float pos = parts.size() > 1 ? position(parts.get(1)) : null;
            stops.add(color);
            at.add(pos);
            if (parts.size() > 2 && position(parts.get(2)) != null && stops.size() < MAX_STOPS) {
                stops.add(color);
                at.add(position(parts.get(2)));
            }
        }
        if (stops.size() < 2) {
            return null;
        }
        return new Gradient(s, radial, angle, corner, fractions(at), stops.toArray(new Color[0]));
    }

    private static Color stopColor(String token, int rgb) {
        String t = token.strip().toLowerCase(Locale.ROOT);
        if (t.equals("transparent") || rgb < 0) {
            return new Color(0, 0, 0, 0);
        }
        if (t.startsWith("rgba(") || t.startsWith("rgb(")) {
            float[] v = numbers(t);
            if (v.length >= 3) {
                int a = v.length > 3 ? Math.round(Math.max(0, Math.min(1, v[3])) * 255) : 255;
                return new Color(channel(v[0]), channel(v[1]), channel(v[2]), a);
            }
        }
        if (t.startsWith("#") && t.length() == 9) {
            try {
                int all = Integer.parseInt(t.substring(1), 16);
                return new Color(all >> 24 & 0xFF, all >> 16 & 0xFF, all >> 8 & 0xFF, all & 0xFF);
            } catch (NumberFormatException ignored) {
                return new Color(rgb);
            }
        }
        if (t.startsWith("#") && t.length() == 5) {
            try {
                int all = Integer.parseInt(t.substring(1), 16);
                return new Color((all >> 12 & 0xF) * 17, (all >> 8 & 0xF) * 17, (all >> 4 & 0xF) * 17,
                        (all & 0xF) * 17);
            } catch (NumberFormatException ignored) {
                return new Color(rgb);
            }
        }
        float[] v = numbers(t);
        if ((t.startsWith("hsla(") || t.startsWith("hsl(")) && v.length > 3) {
            int a = Math.round(Math.max(0, Math.min(1, v[3])) * 255);
            return new Color(rgb >> 16 & 0xFF, rgb >> 8 & 0xFF, rgb & 0xFF, a);
        }
        return new Color(rgb);
    }

    private static int channel(float v) {
        return Math.max(0, Math.min(255, Math.round(v)));
    }

    private static float[] numbers(String t) {
        int open = t.indexOf('(');
        int close = t.lastIndexOf(')');
        if (open < 0 || close < open) {
            return new float[0];
        }
        String inner = t.substring(open + 1, close).replace('/', ',');
        List<Float> out = new ArrayList<>();
        for (String part : inner.split("[,\\s]+")) {
            if (part.isBlank()) {
                continue;
            }
            try {
                out.add(part.endsWith("%") ? Float.parseFloat(part.substring(0, part.length() - 1)) / 100f
                        : Float.parseFloat(part));
            } catch (NumberFormatException ignored) {
                return new float[0];
            }
        }
        float[] values = new float[out.size()];
        for (int i = 0; i < out.size(); i++) {
            values[i] = out.get(i);
        }
        return values;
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
        boolean alpha = false;
        for (Color c : colors) {
            alpha |= c.getAlpha() < 255;
        }
        boolean mask = rounded || alpha;
        BufferedImage img = new BufferedImage(w, h, mask ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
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
        try {
            return mask ? new Painted(png(img), "png", w, h) : new Painted(jpeg(img), "jpeg", w, h);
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
