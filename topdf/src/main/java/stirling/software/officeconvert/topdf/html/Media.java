package stirling.software.officeconvert.topdf.html;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Media queries as Chrome answers them when it prints: the medium is print, the viewport is the page's text width. */
final class Media {

    private static final Pattern FEATURE = Pattern.compile("\\(\\s*+([a-z-]++)\\s*+(?::\\s*+([^)]*+))?\\)");

    private static final Pattern RANGE = Pattern.compile(
            "\\(\\s*+(width|height|resolution)\\s*+(<=|>=|<|>|=)\\s*+([^)]*+)\\)");

    // Chrome prints at 300dpi (3.125dppx), whatever the screen scale factor is
    private static final float PRINT_DPI = 300f;
    private static final float PRINT_RATIO = PRINT_DPI / 96f;

    // Each pattern scans to the next ')' from every '(', so a long query costs its length squared
    static final int MAX_QUERY_CHARS = 1_000;

    private Media() {}

    static boolean matches(String query, float viewportPx) {
        String q = query.strip().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            return true;
        }
        // Past the limit only the media type is judged, so a long screen query still stays out
        boolean features = q.length() <= MAX_QUERY_CHARS;
        for (String one : Css.splitTopLevel(q, ',')) {
            if (one(one.strip(), viewportPx, features)) {
                return true;
            }
        }
        return false;
    }

    private static boolean one(String q, float viewportPx, boolean features) {
        boolean not = q.startsWith("not ");
        String rest = q;
        if (not) {
            rest = q.substring(4).strip();
        } else if (q.startsWith("only ")) {
            rest = q.substring(5).strip();
        }
        String type = rest.startsWith("(") ? "all" : rest.split("[\\s(]", 2)[0];
        boolean result = "all".equals(type) || "print".equals(type);
        if (!features) {
            return not != result;
        }
        Matcher r = RANGE.matcher(rest);
        while (r.find()) {
            result &= range(r.group(1), r.group(2), r.group(3), viewportPx);
        }
        Matcher f = FEATURE.matcher(RANGE.matcher(rest).replaceAll(""));
        while (f.find()) {
            result &= feature(f.group(1), f.group(2) == null ? "" : f.group(2).strip(), viewportPx);
        }
        return not != result;
    }

    private static boolean range(String name, String op, String value, float viewportPx) {
        if ("resolution".equals(name)) {
            Float dpi = resolution(value);
            if (dpi == null) {
                return false;
            }
            return switch (op) {
                case "<=" -> PRINT_DPI <= dpi;
                case ">=" -> PRINT_DPI >= dpi;
                case "<" -> PRINT_DPI < dpi;
                case ">" -> PRINT_DPI > dpi;
                default -> Math.abs(PRINT_DPI - dpi) < 0.01f;
            };
        }
        Float px = px(value);
        if (px == null || !"width".equals(name)) {
            return "height".equals(name);
        }
        return switch (op) {
            case "<=" -> viewportPx <= px;
            case ">=" -> viewportPx >= px;
            case "<" -> viewportPx < px;
            case ">" -> viewportPx > px;
            default -> Math.abs(viewportPx - px) < 0.5f;
        };
    }

    private static boolean feature(String name, String value, float viewportPx) {
        Float px = px(value);
        return switch (name) {
            case "min-width" -> px != null && viewportPx >= px;
            case "max-width" -> px != null && viewportPx <= px;
            case "width" -> px != null && Math.abs(viewportPx - px) < 0.5f;
            case "min-resolution", "max-resolution", "resolution" -> resolutionFeature(name, value);
            case "-webkit-min-device-pixel-ratio", "-webkit-max-device-pixel-ratio",
                    "-webkit-device-pixel-ratio" -> ratioFeature(name, value);
            case "min-height", "max-height", "height", "min-color", "color" -> true;
            case "orientation" -> "portrait".equals(value);
            case "prefers-color-scheme" -> "light".equals(value);
            case "prefers-reduced-motion", "prefers-contrast" -> "no-preference".equals(value);
            case "hover", "any-hover", "pointer", "any-pointer", "scripting" -> "none".equals(value);
            default -> false;
        };
    }

    private static boolean resolutionFeature(String name, String value) {
        if (value.isEmpty()) {
            return "resolution".equals(name);
        }
        Float dpi = resolution(value);
        if (dpi == null) {
            return false;
        }
        return switch (name) {
            case "min-resolution" -> PRINT_DPI >= dpi;
            case "max-resolution" -> PRINT_DPI <= dpi;
            default -> Math.abs(PRINT_DPI - dpi) < 0.01f;
        };
    }

    private static boolean ratioFeature(String name, String value) {
        Float ratio = number(value);
        if (ratio == null) {
            return false;
        }
        return switch (name) {
            case "-webkit-min-device-pixel-ratio" -> PRINT_RATIO >= ratio;
            case "-webkit-max-device-pixel-ratio" -> PRINT_RATIO <= ratio;
            default -> Math.abs(PRINT_RATIO - ratio) < 0.0001f;
        };
    }

    private static Float resolution(String value) {
        String v = value.strip();
        float factor;
        String digits;
        if (v.endsWith("dppx")) {
            factor = 96f;
            digits = v.substring(0, v.length() - 4);
        } else if (v.endsWith("dpcm")) {
            factor = 2.54f;
            digits = v.substring(0, v.length() - 4);
        } else if (v.endsWith("dpi")) {
            factor = 1f;
            digits = v.substring(0, v.length() - 3);
        } else if (v.endsWith("x")) {
            factor = 96f;
            digits = v.substring(0, v.length() - 1);
        } else {
            return null;
        }
        Float n = number(digits.strip());
        return n == null ? null : n * factor;
    }

    private static Float number(String value) {
        try {
            float n = Float.parseFloat(value.strip());
            return n >= 0 && Float.isFinite(n) ? n : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Float px(String value) {
        String v = value.strip();
        if (v.endsWith("em")) {
            try {
                return Float.parseFloat(v.substring(0, v.length() - (v.endsWith("rem") ? 3 : 2))) * 16;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        Float pt = Css.length(v, 12, 0);
        return pt == null ? null : pt / 0.75f;
    }
}
