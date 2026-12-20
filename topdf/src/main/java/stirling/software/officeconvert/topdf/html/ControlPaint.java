package stirling.software.officeconvert.topdf.html;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;

import javax.imageio.ImageIO;

import org.jsoup.nodes.Element;

import stirling.software.officeconvert.model.Inline;

/** Paints the native-looking pieces of HTML range, colour, meter and progress controls. */
final class ControlPaint {

    private static final int SCALE = 3;

    private static final float PX = 0.75f;

    private static final int ACCENT = 0x0074FF;

    private static final int TRACK = 0xEFEFEF;

    private static final int OPTIMUM = 0x107C10;

    private static final int SUBOPTIMUM = 0xFFB900;

    private static final int EVEN_LESS = 0xD13438;

    private ControlPaint() {}

    static Inline picture(Element e, Map<String, String> d, Look look, float room, HtmlImages images)
            throws IOException {
        String kind = Controls.kind(e);
        if (!kind.equals("range") && !kind.equals("color") && !kind.equals("meter") && !kind.equals("progress")) {
            return null;
        }
        boolean disabled = Controls.disabled(e);
        float width = length(d.get("width"), look, room, defaultWidth(kind, look));
        float height = length(d.get("height"), look, look.size * 16, defaultHeight(kind, look));
        width = Math.max(1, Math.min(room, width));
        height = Math.max(1, height);
        float cssW = width / PX;
        float cssH = height / PX;
        int pw = Math.max(1, (int) Math.ceil(cssW * SCALE));
        int ph = Math.max(1, (int) Math.ceil(cssH * SCALE));
        BufferedImage img = new BufferedImage(pw, ph, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.scale(SCALE, SCALE);
            int accent = color(d.get("accent-color"), ACCENT);
            if (disabled) {
                accent = blend(accent, 0xFFFFFF, 0.65f);
            }
            switch (kind) {
                case "range" -> range(g, e, cssW, cssH, accent, disabled);
                case "color" -> color(g, e, cssW, cssH, disabled);
                case "meter" -> meter(g, e, cssW, cssH, disabled);
                case "progress" -> progress(g, e, cssW, cssH, accent, disabled);
                default -> { }
            }
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return new Inline.Image(images.paintedControl(out.toByteArray(), pw, ph, width, height));
    }

    private static float defaultWidth(String kind, Look look) {
        return switch (kind) {
            case "range" -> 129 * PX;
            case "color" -> 50 * PX;
            case "meter" -> 5 * look.size;
            case "progress" -> 10 * look.size;
            default -> 129 * PX;
        };
    }

    private static float defaultHeight(String kind, Look look) {
        return switch (kind) {
            case "range" -> 16 * PX;
            case "color" -> 27 * PX;
            case "meter", "progress" -> look.size;
            default -> 16 * PX;
        };
    }

    private static float length(String v, Look look, float room, float fallback) {
        Float pt = BoxCss.boxLength(v, look, room);
        return pt == null ? fallback : pt;
    }

    private static void range(Graphics2D g, Element e, float w, float h, int accent, boolean disabled) {
        float min = number(e.attr("min"), 0);
        float max = number(e.attr("max"), 100);
        if (max <= min) {
            max = min + 100;
        }
        float value = number(e.attr("value"), (min + max) / 2);
        float ratio = Math.max(0, Math.min(1, (value - min) / (max - min)));
        float r = Math.min(7, h / 2);
        float cy = h / 2;
        float track = Math.max(4, Math.min(6, h * 0.28f));
        int ground = disabled ? blend(TRACK, 0xFFFFFF, 0.4f) : TRACK;
        g.setColor(opaque(ground));
        g.fill(new RoundRectangle2D.Float(0, cy - track / 2, w, track, track, track));
        float x = r + ratio * (w - 2 * r);
        if (x > 0.1f) {
            g.setColor(opaque(accent));
            g.fill(new RoundRectangle2D.Float(0, cy - track / 2, Math.max(track, x), track, track, track));
        }
        g.setColor(opaque(accent));
        g.fill(new Ellipse2D.Float(x - r, cy - r, 2 * r, 2 * r));
    }

    private static void color(Graphics2D g, Element e, float w, float h, boolean disabled) {
        Integer value = Css.color(e.attr("value"));
        int swatch = value == null || value < 0 ? 0x000000 : value;
        int border = disabled ? blend(0x767676, 0xFFFFFF, 0.55f) : 0x767676;
        int ground = disabled ? blend(0xEFEFEF, 0xFFFFFF, 0.55f) : 0xEFEFEF;
        if (disabled) {
            swatch = blend(swatch, 0xFFFFFF, 0.5f);
        }
        float radius = Math.min(2, Math.min(w, h) / 2);
        g.setColor(opaque(ground));
        g.fill(new RoundRectangle2D.Float(0, 0, w, h, 2 * radius, 2 * radius));
        float inset = 2;
        g.setColor(opaque(swatch));
        g.fill(new RoundRectangle2D.Float(inset, inset, Math.max(0, w - 2 * inset), Math.max(0, h - 2 * inset),
                1.5f, 1.5f));
        g.setColor(opaque(border));
        g.setStroke(new BasicStroke(1));
        g.draw(new RoundRectangle2D.Float(0.5f, 0.5f, w - 1, h - 1, 2 * radius, 2 * radius));
    }

    private static void meter(Graphics2D g, Element e, float w, float h, boolean disabled) {
        float min = number(e.attr("min"), 0);
        float max = number(e.attr("max"), 1);
        if (max <= min) {
            max = min + 1;
        }
        float value = Math.max(min, Math.min(max, number(e.attr("value"), min)));
        float low = number(e.attr("low"), min);
        float high = number(e.attr("high"), max);
        float optimum = number(e.attr("optimum"), (min + max) / 2);
        int rgb;
        if (optimum > high) {
            rgb = value > high ? OPTIMUM : value < low ? EVEN_LESS : SUBOPTIMUM;
        } else if (optimum < low) {
            rgb = value < low ? OPTIMUM : value > high ? EVEN_LESS : SUBOPTIMUM;
        } else {
            rgb = value >= low && value <= high ? OPTIMUM : SUBOPTIMUM;
        }
        if (disabled) {
            rgb = blend(rgb, 0xFFFFFF, 0.65f);
        }
        bar(g, w, h, (value - min) / (max - min), rgb, disabled, 0.62f);
    }

    private static void progress(Graphics2D g, Element e, float w, float h, int accent, boolean disabled) {
        float max = number(e.attr("max"), 1);
        if (max <= 0) {
            max = 1;
        }
        float value = number(e.attr("value"), 0.3f * max);
        boolean present = e.hasAttr("value");
        bar(g, w, h, present ? Math.max(0, Math.min(1, value / max)) : 0.3f, accent, disabled, 0.8f);
    }

    private static void bar(Graphics2D g, float w, float h, float ratio, int rgb, boolean disabled, float share) {
        float bh = Math.max(4, Math.min(h, h * share));
        float y = (h - bh) / 2;
        float r = bh / 2;
        int ground = disabled ? blend(TRACK, 0xFFFFFF, 0.4f) : TRACK;
        g.setColor(opaque(ground));
        g.fill(new RoundRectangle2D.Float(0, y, w, bh, bh, bh));
        float fill = Math.max(0, Math.min(1, ratio)) * w;
        if (fill > 0.05f) {
            g.setColor(opaque(rgb));
            g.fill(new RoundRectangle2D.Float(0, y, Math.max(bh, fill), bh, bh, bh));
        }
    }

    private static float number(String v, float fallback) {
        if (v == null || v.isBlank()) {
            return fallback;
        }
        try {
            float f = Float.parseFloat(v.strip().toLowerCase(Locale.ROOT).replace("px", ""));
            return Float.isFinite(f) ? f : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static Color opaque(int rgb) {
        return new Color(0xFF000000 | rgb, true);
    }

    private static int color(String v, int fallback) {
        Integer c = v == null ? null : Css.color(v);
        return c == null || c < 0 ? fallback : c;
    }

    static int blend(int rgb, int with, float amount) {
        float a = Math.max(0, Math.min(1, amount));
        int r = Math.round(((rgb >> 16) & 0xFF) * (1 - a) + ((with >> 16) & 0xFF) * a);
        int g = Math.round(((rgb >> 8) & 0xFF) * (1 - a) + ((with >> 8) & 0xFF) * a);
        int b = Math.round((rgb & 0xFF) * (1 - a) + (with & 0xFF) * a);
        return (r << 16) | (g << 8) | b;
    }
}
