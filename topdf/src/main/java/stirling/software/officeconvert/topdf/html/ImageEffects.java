package stirling.software.officeconvert.topdf.html;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import stirling.software.officeconvert.json.MediaBytes;
import stirling.software.officeconvert.topdf.io.PictureDecoder;

/** CSS filter functions and border-radius clipping for pictures drawn by the HTML renderer. */
final class ImageEffects {

    static final long MAX_PIXELS = 12_000_000L;

    private static final int MAX_BLUR_PASSES = 3;
    private static final int MAX_BLUR_RADIUS = 64;
    private static final float LUMA_R = 0.2126f;
    private static final float LUMA_G = 0.7152f;
    private static final float LUMA_B = 0.0722f;
    private static final float KAPPA = 0.5522847498f;

    private record Step(boolean blur, float[][] matrix, float radius) {}

    record Effect(List<Step> steps, float[] radii, String key) {}

    private ImageEffects() {}

    static boolean maybe(Map<String, String> d) {
        String filter = d.get("filter");
        String radius = d.get("border-radius");
        return filter != null && !filter.isBlank() || radius != null && !radius.isBlank();
    }

    /** Returns null when the declaration has no visible effect, is invalid, or only uses unsupported functions. */
    static Effect parse(String filterCss, String radiusCss, Look look, float boxWidth, float boxHeight) {
        List<Step> steps = parseFilter(filterCss, look, boxWidth);
        float[] radii = parseRadii(radiusCss, look, boxWidth, boxHeight);
        if (steps.isEmpty() && radii == null) {
            return null;
        }
        String key = (filterCss == null ? "" : filterCss.strip()) + "|" + (radiusCss == null ? "" : radiusCss.strip())
                + "|" + look.size + "|" + boxWidth + "x" + boxHeight;
        return new Effect(steps, radii, key);
    }

    private static List<Step> parseFilter(String css, Look look, float width) {
        if (css == null) {
            return List.of();
        }
        String s = css.strip().toLowerCase(Locale.ROOT);
        if (s.isEmpty() || s.equals("none") || s.equals("initial") || s.equals("inherit") || s.equals("unset")) {
            return List.of();
        }
        List<Step> steps = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            while (i < s.length() && (Character.isWhitespace(s.charAt(i)) || s.charAt(i) == ',')) {
                i++;
            }
            if (i >= s.length()) {
                break;
            }
            int start = i;
            while (i < s.length() && (Character.isLetter(s.charAt(i)) || s.charAt(i) == '-')) {
                i++;
            }
            String name = s.substring(start, i);
            if (name.isEmpty()) {
                return List.of();
            }
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
                i++;
            }
            if (i >= s.length() || s.charAt(i) != '(') {
                return List.of();
            }
            int open = i;
            int depth = 0;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    depth--;
                    if (depth == 0) {
                        break;
                    }
                }
                i++;
            }
            if (i >= s.length()) {
                return List.of();
            }
            String arg = s.substring(open + 1, i).strip();
            i++;
            float[][] m = switch (name) {
                case "grayscale" -> grayscale(amount(arg, 1f));
                case "sepia" -> sepia(amount(arg, 1f));
                case "saturate" -> saturate(amount(arg, 1f));
                case "hue-rotate" -> hueRotate(angle(arg));
                case "invert" -> invert(amount(arg, 1f));
                case "brightness" -> brightness(amount(arg, 1f));
                case "contrast" -> contrast(amount(arg, 1f));
                case "opacity" -> opacity(amount(arg, 1f));
                default -> null;
            };
            if (name.equals("blur")) {
                Float length = arg.isEmpty() ? null : Css.length(arg, look.size, width);
                if (length != null && length > 0.01f) {
                    steps.add(new Step(true, null, length));
                }
                continue;
            }
            if (m == null) {
                // Unsupported functions such as drop-shadow or an SVG filter reference are ignored.
                continue;
            }
            if (isIdentity(m)) {
                continue;
            }
            if (!steps.isEmpty() && !steps.getLast().blur()) {
                m = multiply(m, steps.removeLast().matrix());
            }
            steps.add(new Step(false, m, 0));
        }
        return steps;
    }

    private static Float amount(String arg, float fallback) {
        if (arg.isEmpty()) {
            return fallback;
        }
        try {
            float v;
            if (arg.endsWith("%")) {
                v = Float.parseFloat(arg.substring(0, arg.length() - 1).strip()) / 100f;
            } else {
                v = Float.parseFloat(arg);
            }
            return Float.isFinite(v) ? Math.max(0, v) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static float angle(String arg) {
        try {
            String a = arg.strip();
            if (a.endsWith("deg")) {
                return Float.parseFloat(a.substring(0, a.length() - 3).strip());
            }
            if (a.endsWith("rad")) {
                return (float) Math.toDegrees(Float.parseFloat(a.substring(0, a.length() - 3).strip()));
            }
            if (a.endsWith("grad")) {
                return Float.parseFloat(a.substring(0, a.length() - 4).strip()) * 0.9f;
            }
            if (a.endsWith("turn")) {
                return Float.parseFloat(a.substring(0, a.length() - 4).strip()) * 360f;
            }
            return Float.parseFloat(a);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static float[][] identity() {
        float[][] m = new float[4][5];
        for (int i = 0; i < 4; i++) {
            m[i][i] = 1;
        }
        return m;
    }

    private static boolean isIdentity(float[][] m) {
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 5; c++) {
                if (Math.abs(m[r][c] - (r == c ? 1f : 0f)) > 1e-5f) {
                    return false;
                }
            }
        }
        return true;
    }

    private static float[][] rgb(float[][] a) {
        float[][] m = identity();
        for (int r = 0; r < 3; r++) {
            System.arraycopy(a[r], 0, m[r], 0, 3);
        }
        return m;
    }

    private static float[][] grayscale(Float a) {
        if (a == null) {
            return identity();
        }
        float t = Math.min(1, a);
        float k = 1 - t;
        return rgb(new float[][] {
                {LUMA_R + (1 - LUMA_R) * k, LUMA_G - LUMA_G * k, LUMA_B - LUMA_B * k},
                {LUMA_R - LUMA_R * k, LUMA_G + (1 - LUMA_G) * k, LUMA_B - LUMA_B * k},
                {LUMA_R - LUMA_R * k, LUMA_G - LUMA_G * k, LUMA_B + (1 - LUMA_B) * k}});
    }

    private static float[][] sepia(Float a) {
        if (a == null) {
            return identity();
        }
        float t = Math.min(1, a);
        float k = 1 - t;
        return rgb(new float[][] {
                {0.393f + 0.607f * k, 0.769f - 0.769f * k, 0.189f - 0.189f * k},
                {0.349f - 0.349f * k, 0.686f + 0.314f * k, 0.168f - 0.168f * k},
                {0.272f - 0.272f * k, 0.534f - 0.534f * k, 0.131f + 0.869f * k}});
    }

    private static float[][] saturate(Float a) {
        if (a == null) {
            return identity();
        }
        float s = Math.max(0, a);
        return rgb(new float[][] {
                {LUMA_R + (1 - LUMA_R) * s, LUMA_G - LUMA_G * s, LUMA_B - LUMA_B * s},
                {LUMA_R - LUMA_R * s, LUMA_G + (1 - LUMA_G) * s, LUMA_B - LUMA_B * s},
                {LUMA_R - LUMA_R * s, LUMA_G - LUMA_G * s, LUMA_B + (1 - LUMA_B) * s}});
    }

    private static float[][] hueRotate(float angle) {
        double r = Math.toRadians(angle);
        float c = (float) Math.cos(r);
        float s = (float) Math.sin(r);
        return rgb(new float[][] {
                {0.213f + 0.787f * c - 0.213f * s, 0.715f - 0.715f * c - 0.715f * s,
                        0.072f - 0.072f * c + 0.928f * s},
                {0.213f - 0.213f * c + 0.143f * s, 0.715f + 0.285f * c + 0.140f * s,
                        0.072f - 0.072f * c - 0.283f * s},
                {0.213f - 0.213f * c - 0.787f * s, 0.715f - 0.715f * c + 0.715f * s,
                        0.072f + 0.928f * c + 0.072f * s}});
    }

    private static float[][] invert(Float a) {
        if (a == null) {
            return identity();
        }
        float t = Math.min(1, a);
        float d = 1 - 2 * t;
        float[][] m = identity();
        for (int i = 0; i < 3; i++) {
            m[i][i] = d;
            m[i][4] = t;
        }
        return m;
    }

    private static float[][] brightness(Float a) {
        if (a == null) {
            return identity();
        }
        float[][] m = identity();
        for (int i = 0; i < 3; i++) {
            m[i][i] = a;
        }
        return m;
    }

    private static float[][] contrast(Float a) {
        if (a == null) {
            return identity();
        }
        float[][] m = identity();
        float offset = 0.5f * (1 - a);
        for (int i = 0; i < 3; i++) {
            m[i][i] = a;
            m[i][4] = offset;
        }
        return m;
    }

    private static float[][] opacity(Float a) {
        if (a == null) {
            return identity();
        }
        float[][] m = identity();
        m[3][3] = Math.min(1, a);
        return m;
    }

    private static float[][] multiply(float[][] after, float[][] before) {
        float[][] out = new float[4][5];
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 4; c++) {
                float sum = 0;
                for (int k = 0; k < 4; k++) {
                    sum += after[r][k] * before[k][c];
                }
                out[r][c] = sum;
            }
            float offset = after[r][4];
            for (int k = 0; k < 4; k++) {
                offset += after[r][k] * before[k][4];
            }
            out[r][4] = offset;
        }
        return out;
    }

    private static float[] parseRadii(String css, Look look, float width, float height) {
        if (css == null || css.isBlank()) {
            return null;
        }
        String s = css.strip();
        if (s.equalsIgnoreCase("none") || s.toLowerCase(Locale.ROOT).contains("calc(")
                || s.toLowerCase(Locale.ROOT).contains("var(")) {
            return null;
        }
        int slash = -1;
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (c == '/' && depth == 0) {
                slash = i;
                break;
            }
        }
        String[] ht = s.substring(0, slash < 0 ? s.length() : slash).strip().split("\\s+");
        String[] vt = slash < 0 ? ht : s.substring(slash + 1).strip().split("\\s+");
        if (ht.length < 1 || ht.length > 4 || vt.length < 1 || vt.length > 4) {
            return null;
        }
        Float[] hx = radii(expand(ht), look, width);
        Float[] vy = radii(expand(vt), look, height);
        if (hx == null || vy == null) {
            return null;
        }
        boolean any = false;
        for (int i = 0; i < 4; i++) {
            if (hx[i] > 0.01f && vy[i] > 0.01f) {
                any = true;
                break;
            }
        }
        if (!any) {
            return null;
        }
        float top = hx[0] + hx[1];
        float bottom = hx[2] + hx[3];
        float hscale = 1;
        if (top > width && top > 0) {
            hscale = Math.min(hscale, width / top);
        }
        if (bottom > width && bottom > 0) {
            hscale = Math.min(hscale, width / bottom);
        }
        float left = vy[0] + vy[3];
        float right = vy[1] + vy[2];
        float vscale = 1;
        if (left > height && left > 0) {
            vscale = Math.min(vscale, height / left);
        }
        if (right > height && right > 0) {
            vscale = Math.min(vscale, height / right);
        }
        float[] out = new float[8];
        for (int i = 0; i < 4; i++) {
            out[i * 2] = Math.max(0, hx[i] * hscale);
            out[i * 2 + 1] = Math.max(0, vy[i] * vscale);
        }
        return out;
    }

    private static String[] expand(String[] values) {
        return switch (values.length) {
            case 1 -> new String[] {values[0], values[0], values[0], values[0]};
            case 2 -> new String[] {values[0], values[1], values[0], values[1]};
            case 3 -> new String[] {values[0], values[1], values[2], values[1]};
            default -> values;
        };
    }

    private static Float[] radii(String[] tokens, Look look, float base) {
        Float[] out = new Float[4];
        for (int i = 0; i < 4; i++) {
            String tok = tokens[i];
            if (tok.endsWith("%")) {
                try {
                    float p = Float.parseFloat(tok.substring(0, tok.length() - 1)) / 100f;
                    if (!Float.isFinite(p) || p < 0) {
                        return null;
                    }
                    out[i] = p * base;
                    continue;
                } catch (NumberFormatException e) {
                    return null;
                }
            }
            Float pt = Css.length(tok, look.size, base);
            if (pt == null || pt < 0) {
                return null;
            }
            out[i] = pt;
        }
        return out;
    }

    /** Applies only the colour-matrix filter steps to a solid colour; spatial blur is ignored. */
    static int color(int rgb, Effect effect) {
        if (effect == null || rgb < 0) {
            return rgb;
        }
        float r = rgb >> 16 & 0xFF;
        float g = rgb >> 8 & 0xFF;
        float b = rgb & 0xFF;
        float a = 255;
        boolean changed = false;
        for (Step step : effect.steps()) {
            if (step.blur()) {
                continue;
            }
            float[][] m = step.matrix();
            float nr = m[0][0] * r + m[0][1] * g + m[0][2] * b + m[0][3] * a + m[0][4] * 255f;
            float ng = m[1][0] * r + m[1][1] * g + m[1][2] * b + m[1][3] * a + m[1][4] * 255f;
            float nb = m[2][0] * r + m[2][1] * g + m[2][2] * b + m[2][3] * a + m[2][4] * 255f;
            r = clamp(nr);
            g = clamp(ng);
            b = clamp(nb);
            changed = true;
        }
        return changed ? (int) r << 16 | (int) g << 8 | (int) b : rgb;
    }

    /** Applies the parsed filter and clip to the encoded raster, returning null when it cannot be drawn. */
    static MediaBytes apply(MediaBytes raw, Effect effect, float boxWidth, float boxHeight) throws IOException {
        long pixels = (long) raw.pixelWidth() * raw.pixelHeight();
        if (pixels <= 0 || pixels > MAX_PIXELS || boxWidth <= 0 || boxHeight <= 0) {
            return null;
        }
        BufferedImage source = PictureDecoder.readRaster(raw.bytes(), MAX_PIXELS);
        int w = source.getWidth();
        int h = source.getHeight();
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        try {
            g.drawImage(source, 0, 0, null);
        } finally {
            g.dispose();
        }
        for (Step step : effect.steps()) {
            if (step.blur()) {
                float scale = w / boxWidth;
                float sigma = step.radius() * scale;
                if (sigma >= 0.25f) {
                    int r = (int) Math.round((Math.sqrt(1 + 4 * sigma * sigma) - 1) / 2);
                    r = Math.max(1, Math.min(MAX_BLUR_RADIUS, r));
                    blur(img, r);
                }
            } else {
                matrix(img, step.matrix());
            }
        }
        if (effect.radii() != null) {
            img = clip(img, effect.radii(), boxWidth, boxHeight);
        }
        boolean transparent = hasTransparency(img);
        if (transparent) {
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            try (ImageOutputStream out = new MemoryCacheImageOutputStream(png)) {
                if (!ImageIO.write(img, "png", out)) {
                    return null;
                }
            }
            return new MediaBytes(png.toByteArray(), "png", w, h);
        }
        BufferedImage rgb = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D rg = rgb.createGraphics();
        try {
            rg.drawImage(img, 0, 0, null);
        } finally {
            rg.dispose();
        }
        return new MediaBytes(jpeg(rgb), "jpeg", w, h);
    }

    private static void matrix(BufferedImage img, float[][] m) {
        int w = img.getWidth();
        int h = img.getHeight();
        int[] px = img.getRGB(0, 0, w, h, null, 0, w);
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            int a = p >>> 24;
            float r = p >> 16 & 0xFF;
            float g = p >> 8 & 0xFF;
            float b = p & 0xFF;
            int nr = clamp(m[0][0] * r + m[0][1] * g + m[0][2] * b + m[0][3] * a + m[0][4] * 255f);
            int ng = clamp(m[1][0] * r + m[1][1] * g + m[1][2] * b + m[1][3] * a + m[1][4] * 255f);
            int nb = clamp(m[2][0] * r + m[2][1] * g + m[2][2] * b + m[2][3] * a + m[2][4] * 255f);
            int na = clamp(m[3][0] * r + m[3][1] * g + m[3][2] * b + m[3][3] * a + m[3][4] * 255f);
            px[i] = na << 24 | nr << 16 | ng << 8 | nb;
        }
        img.setRGB(0, 0, w, h, px, 0, w);
    }

    private static int clamp(float v) {
        return v <= 0 ? 0 : v >= 255 ? 255 : Math.round(v);
    }

    private static void blur(BufferedImage img, int radius) {
        int w = img.getWidth();
        int h = img.getHeight();
        int[] px = img.getRGB(0, 0, w, h, null, 0, w);
        int[] out = new int[px.length];
        for (int pass = 0; pass < MAX_BLUR_PASSES; pass++) {
            boxHorizontal(px, out, w, h, radius);
            boxVertical(out, px, w, h, radius);
        }
        img.setRGB(0, 0, w, h, px, 0, w);
    }

    private static void boxHorizontal(int[] src, int[] dst, int w, int h, int r) {
        long count = 2L * r + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            long sa = 0;
            long sr = 0;
            long sg = 0;
            long sb = 0;
            for (int k = -r; k <= r; k++) {
                int p = src[row + Math.max(0, Math.min(w - 1, k))];
                int a = p >>> 24;
                sa += a;
                sr += (p >> 16 & 0xFF) * a;
                sg += (p >> 8 & 0xFF) * a;
                sb += (p & 0xFF) * a;
            }
            for (int x = 0; x < w; x++) {
                dst[row + x] = pack(sa, sr, sg, sb, count);
                int oldP = src[row + Math.max(0, x - r)];
                int newP = src[row + Math.min(w - 1, x + r + 1)];
                int oa = oldP >>> 24;
                int na = newP >>> 24;
                sa += na - oa;
                sr += (newP >> 16 & 0xFF) * na - (oldP >> 16 & 0xFF) * oa;
                sg += (newP >> 8 & 0xFF) * na - (oldP >> 8 & 0xFF) * oa;
                sb += (newP & 0xFF) * na - (oldP & 0xFF) * oa;
            }
        }
    }

    private static void boxVertical(int[] src, int[] dst, int w, int h, int r) {
        long count = 2L * r + 1;
        for (int x = 0; x < w; x++) {
            long sa = 0;
            long sr = 0;
            long sg = 0;
            long sb = 0;
            for (int k = -r; k <= r; k++) {
                int p = src[Math.max(0, Math.min(h - 1, k)) * w + x];
                int a = p >>> 24;
                sa += a;
                sr += (p >> 16 & 0xFF) * a;
                sg += (p >> 8 & 0xFF) * a;
                sb += (p & 0xFF) * a;
            }
            for (int y = 0; y < h; y++) {
                dst[y * w + x] = pack(sa, sr, sg, sb, count);
                int oldP = src[Math.max(0, y - r) * w + x];
                int newP = src[Math.min(h - 1, y + r + 1) * w + x];
                int oa = oldP >>> 24;
                int na = newP >>> 24;
                sa += na - oa;
                sr += (newP >> 16 & 0xFF) * na - (oldP >> 16 & 0xFF) * oa;
                sg += (newP >> 8 & 0xFF) * na - (oldP >> 8 & 0xFF) * oa;
                sb += (newP & 0xFF) * na - (oldP & 0xFF) * oa;
            }
        }
    }

    private static int pack(long sa, long sr, long sg, long sb, long count) {
        int a = Math.max(0, Math.min(255, (int) Math.round((double) sa / count)));
        if (a == 0) {
            return 0;
        }
        int r = Math.max(0, Math.min(255, (int) Math.round((double) sr / sa)));
        int g = Math.max(0, Math.min(255, (int) Math.round((double) sg / sa)));
        int b = Math.max(0, Math.min(255, (int) Math.round((double) sb / sa)));
        return a << 24 | r << 16 | g << 8 | b;
    }

    private static BufferedImage clip(BufferedImage img, float[] radii, float boxWidth, float boxHeight) {
        int w = img.getWidth();
        int h = img.getHeight();
        float sx = w / boxWidth;
        float sy = h / boxHeight;
        float rtlx = Math.min(w, radii[0] * sx);
        float rtly = Math.min(h, radii[1] * sy);
        float rtrx = Math.min(w, radii[2] * sx);
        float rtry = Math.min(h, radii[3] * sy);
        float rbrx = Math.min(w, radii[4] * sx);
        float rbry = Math.min(h, radii[5] * sy);
        float rblx = Math.min(w, radii[6] * sx);
        float rbly = Math.min(h, radii[7] * sy);
        Path2D.Float path = new Path2D.Float();
        path.moveTo(rtlx, 0);
        path.lineTo(w - rtrx, 0);
        path.curveTo(w - rtrx * (1 - KAPPA), 0, w, rtry * (1 - KAPPA), w, rtry);
        path.lineTo(w, h - rbry);
        path.curveTo(w, h - rbry * (1 - KAPPA), w - rbrx * (1 - KAPPA), h, w - rbrx, h);
        path.lineTo(rblx, h);
        path.curveTo(rblx * (1 - KAPPA), h, 0, h - rbly * (1 - KAPPA), 0, h - rbly);
        path.lineTo(0, rtly);
        path.curveTo(0, rtly * (1 - KAPPA), rtlx * (1 - KAPPA), 0, rtlx, 0);
        path.closePath();
        BufferedImage mask = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D mg = mask.createGraphics();
        try {
            mg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            mg.setColor(Color.WHITE);
            mg.fill(path);
        } finally {
            mg.dispose();
        }
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        try {
            g.drawImage(img, 0, 0, null);
            g.setComposite(AlphaComposite.DstIn);
            g.drawImage(mask, 0, 0, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    private static boolean hasTransparency(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        int[] px = img.getRGB(0, 0, w, h, null, 0, w);
        for (int p : px) {
            if ((p >>> 24) != 255) {
                return true;
            }
        }
        return false;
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
