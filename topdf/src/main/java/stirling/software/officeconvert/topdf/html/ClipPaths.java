package stirling.software.officeconvert.topdf.html;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Resolves CSS basic-shape clip-path declarations to a box-relative path string carried in the model. */
final class ClipPaths {

    private static final float KAPPA = 0.5522847498f;

    private ClipPaths() {}

    static String normalize(String css, Look look, float width, float height) {
        if (css == null || !(width >= 0.5f) || !(height >= 0.5f)) {
            return null;
        }
        String s = css.strip().toLowerCase(Locale.ROOT);
        if (s.isEmpty() || s.equals("none")) {
            return null;
        }
        int open = s.indexOf('(');
        if (open <= 0) {
            return null;
        }
        int close = matching(s, open);
        if (close < 0) {
            return null;
        }
        String name = s.substring(0, open).strip();
        String args = s.substring(open + 1, close).strip();
        String tail = s.substring(close + 1).strip();
        if (!tail.isEmpty() && !tail.matches("border-box|padding-box|content-box|margin-box|fill-box|stroke-box|view-box")) {
            return null;
        }
        Path path = new Path();
        boolean ok = switch (name) {
            case "inset" -> inset(path, args, look, width, height);
            case "circle" -> circle(path, args, look, width, height);
            case "ellipse" -> ellipse(path, args, look, width, height);
            case "polygon" -> polygon(path, args, look, width, height);
            default -> false;
        };
        if (!ok || path.empty) {
            return null;
        }
        return path.out.toString().strip();
    }

    private static int matching(String s, int open) {
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    private static boolean inset(Path out, String args, Look look, float w, float h) {
        List<String> before = new ArrayList<>();
        List<String> round = new ArrayList<>();
        boolean inRound = false;
        for (String token : Css.tokens(args)) {
            if (token.equals("round")) {
                inRound = true;
            } else if (inRound) {
                round.add(token);
            } else {
                before.add(token);
            }
        }
        if (before.isEmpty() || before.size() > 4) {
            return false;
        }
        Float[] box = new Float[4];
        String[] values = boxValues(before);
        for (int i = 0; i < 4; i++) {
            float base = i % 2 == 0 ? h : w;
            Float v = length(values[i], look, base);
            if (v == null) {
                return false;
            }
            box[i] = Math.max(0, v);
        }
        float x0 = box[3];
        float y0 = box[0];
        float x1 = w - box[1];
        float y1 = h - box[2];
        if (x1 <= x0 + 0.01f || y1 <= y0 + 0.01f) {
            return false;
        }
        float radius = 0;
        if (!round.isEmpty()) {
            Float r = length(round.get(0), look, Math.min(w, h));
            if (r != null) {
                radius = Math.max(0, Math.min(r, Math.min(x1 - x0, y1 - y0) / 2));
            }
        }
        if (radius > 0.01f) {
            out.roundedRect(x0, y0, x1, y1, radius, w, h);
        } else {
            out.polygon(w, h, new float[] {x0, y0, x1, y0, x1, y1, x0, y1});
        }
        return true;
    }

    private static String[] boxValues(List<String> t) {
        return switch (t.size()) {
            case 1 -> new String[] {t.get(0), t.get(0), t.get(0), t.get(0)};
            case 2 -> new String[] {t.get(0), t.get(1), t.get(0), t.get(1)};
            case 3 -> new String[] {t.get(0), t.get(1), t.get(2), t.get(1)};
            default -> new String[] {t.get(0), t.get(1), t.get(2), t.get(3)};
        };
    }

    private static boolean circle(Path out, String args, Look look, float w, float h) {
        List<String> tokens = Css.tokens(args);
        List<String> radius = new ArrayList<>();
        List<String> position = new ArrayList<>();
        boolean after = false;
        for (String t : tokens) {
            if (t.equals("at")) {
                after = true;
            } else {
                (after ? position : radius).add(t);
            }
        }
        float[] center = center(position, look, w, h);
        if (center == null) {
            return false;
        }
        float cx = center[0];
        float cy = center[1];
        float r;
        String rtoken = radius.isEmpty() ? "closest-side" : radius.get(0);
        if (rtoken.equals("closest-side")) {
            r = Math.min(Math.min(cx, w - cx), Math.min(cy, h - cy));
        } else if (rtoken.equals("farthest-side")) {
            r = Math.max(Math.max(cx, w - cx), Math.max(cy, h - cy));
        } else {
            float base = (float) (Math.sqrt((double) w * w + (double) h * h) / Math.sqrt(2.0));
            Float v = length(rtoken, look, rtoken.endsWith("%") ? base : 0);
            if (v == null) {
                return false;
            }
            r = v;
        }
        if (r <= 0.01f) {
            return false;
        }
        out.ellipse(cx, cy, r, r, w, h);
        return true;
    }

    private static boolean ellipse(Path out, String args, Look look, float w, float h) {
        List<String> tokens = Css.tokens(args);
        List<String> radii = new ArrayList<>();
        List<String> position = new ArrayList<>();
        boolean after = false;
        for (String t : tokens) {
            if (t.equals("at")) {
                after = true;
            } else {
                (after ? position : radii).add(t);
            }
        }
        float[] center = center(position, look, w, h);
        if (center == null) {
            return false;
        }
        float cx = center[0];
        float cy = center[1];
        String first = radii.isEmpty() ? "closest-side" : radii.get(0);
        String second = radii.size() > 1 ? radii.get(1) : first;
        Float rx = radius(first, look, w, Math.min(cx, w - cx), Math.max(cx, w - cx));
        Float ry = radius(second, look, h, Math.min(cy, h - cy), Math.max(cy, h - cy));
        if (rx == null || ry == null || rx <= 0.01f || ry <= 0.01f) {
            return false;
        }
        out.ellipse(cx, cy, rx, ry, w, h);
        return true;
    }

    private static Float radius(String token, Look look, float dimension, float closest, float farthest) {
        if (token.equals("closest-side")) {
            return closest;
        }
        if (token.equals("farthest-side")) {
            return farthest;
        }
        return length(token, look, token.endsWith("%") ? dimension : 0);
    }

    private static float[] center(List<String> position, Look look, float w, float h) {
        if (position.isEmpty()) {
            return new float[] {w / 2, h / 2};
        }
        if (position.size() == 1) {
            Float y = positionValue(position.get(0), look, h, true, h);
            return y == null ? null : new float[] {w / 2, y};
        }
        Float x = positionValue(position.get(0), look, w, false, w);
        Float y = positionValue(position.get(1), look, h, true, h);
        if (x == null || y == null) {
            return null;
        }
        return new float[] {x, y};
    }

    private static Float positionValue(String token, Look look, float base, boolean vertical, float dimension) {
        return switch (token) {
            case "left", "top" -> 0f;
            case "center" -> dimension / 2;
            case "right", "bottom" -> dimension;
            default -> length(token, look, token.endsWith("%") ? base : 0);
        };
    }

    private static boolean polygon(Path out, String args, Look look, float w, float h) {
        List<String> parts = Css.splitTopLevel(args, ',');
        if (parts.isEmpty()) {
            return false;
        }
        boolean evenOdd = false;
        List<Float> coords = new ArrayList<>();
        boolean firstPart = true;
        for (String raw : parts) {
            List<String> tokens = Css.tokens(raw.strip());
            if (tokens.isEmpty()) {
                return false;
            }
            int at = 0;
            if (firstPart) {
                if (tokens.get(0).equals("evenodd")) {
                    evenOdd = true;
                    at = 1;
                } else if (tokens.get(0).equals("nonzero")) {
                    at = 1;
                }
                firstPart = false;
            }
            if (tokens.size() - at < 2) {
                return false;
            }
            Float x = positionValue(tokens.get(at), look, w, false, w);
            Float y = positionValue(tokens.get(at + 1), look, h, true, h);
            if (x == null || y == null) {
                return false;
            }
            coords.add(x);
            coords.add(y);
        }
        if (coords.size() < 6) {
            return false;
        }
        float[] pts = new float[coords.size()];
        for (int i = 0; i < pts.length; i++) {
            pts[i] = coords.get(i);
        }
        if (evenOdd) {
            out.out.append("E ");
        }
        out.polygon(w, h, pts);
        return true;
    }

    private static Float length(String token, Look look, float base) {
        if (token == null || token.isBlank()) {
            return null;
        }
        if (token.equals("0")) {
            return 0f;
        }
        Float pt = Css.length(token, look.size, base);
        return pt == null ? null : pt;
    }

    private static final class Path {
        final StringBuilder out = new StringBuilder();
        boolean empty = true;

        private void move(float x, float y, float w, float h) {
            out.append("M ").append(f(x / w)).append(' ').append(f(y / h)).append(' ');
            empty = false;
        }

        private void line(float x, float y, float w, float h) {
            out.append("L ").append(f(x / w)).append(' ').append(f(y / h)).append(' ');
        }

        private void cubic(float x1, float y1, float x2, float y2, float x, float y, float w, float h) {
            out.append("C ").append(f(x1 / w)).append(' ').append(f(y1 / h)).append(' ')
                    .append(f(x2 / w)).append(' ').append(f(y2 / h)).append(' ')
                    .append(f(x / w)).append(' ').append(f(y / h)).append(' ');
        }

        void polygon(float w, float h, float[] pts) {
            move(pts[0], pts[1], w, h);
            for (int i = 2; i < pts.length; i += 2) {
                line(pts[i], pts[i + 1], w, h);
            }
            out.append("Z");
        }

        void ellipse(float cx, float cy, float rx, float ry, float w, float h) {
            float ox = rx * KAPPA;
            float oy = ry * KAPPA;
            move(cx + rx, cy, w, h);
            cubic(cx + rx, cy + oy, cx + ox, cy + ry, cx, cy + ry, w, h);
            cubic(cx - ox, cy + ry, cx - rx, cy + oy, cx - rx, cy, w, h);
            cubic(cx - rx, cy - oy, cx - ox, cy - ry, cx, cy - ry, w, h);
            cubic(cx + ox, cy - ry, cx + rx, cy - oy, cx + rx, cy, w, h);
            out.append("Z");
        }

        void roundedRect(float x0, float y0, float x1, float y1, float r, float w, float h) {
            float o = r * KAPPA;
            move(x0 + r, y0, w, h);
            line(x1 - r, y0, w, h);
            cubic(x1 - r + o, y0, x1, y0 + r - o, x1, y0 + r, w, h);
            line(x1, y1 - r, w, h);
            cubic(x1, y1 - r + o, x1 - r + o, y1, x1 - r, y1, w, h);
            line(x0 + r, y1, w, h);
            cubic(x0 + r - o, y1, x0, y1 - r + o, x0, y1 - r, w, h);
            line(x0, y0 + r, w, h);
            cubic(x0, y0 + r - o, x0 + r - o, y0, x0 + r, y0, w, h);
            out.append("Z");
        }

        private static String f(float v) {
            String s = String.format(Locale.ROOT, "%.5f", v);
            int end = s.length();
            while (end > 0 && s.charAt(end - 1) == '0') {
                end--;
            }
            if (end > 0 && s.charAt(end - 1) == '.') {
                end--;
            }
            if (end == 0 || s.substring(0, end).equals("-0")) {
                return "0";
            }
            return s.substring(0, end);
        }
    }
}
