package stirling.software.officeconvert.build;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

final class SubstituteMetrics {

    // Keyed by font name, family and style together: the per-font width and string caches bake
    // in the family/style extra table, so two requests that share a Standard 14 name but differ
    // in family or style must never share a Metrics instance.
    private static final Map<String, Metrics> FONTS = new ConcurrentHashMap<>();

    private static final Map<String, Short> EXTRA = load();

    private static final String NARROW = "Arial Narrow";

    private static final float NARROW_SCALE = 0.82f;

    // Bounded per-font string memoisation: repeated runs of the same text at any
    // size reuse the summed advance (size is applied after the cache lookup).
    private static final int MAX_STRINGS = 8192;

    private static final int MAX_CACHED_LENGTH = 1024;

    private SubstituteMetrics() {}

    static float width(String text, String family, boolean bold, boolean italic, float size) {
        if (NARROW.equals(family)) {
            return width(text, "Arial", bold, italic, size) * NARROW_SCALE;
        }
        Standard14Fonts.FontName name = fontFor(family, bold, italic);
        if (name == null) {
            return Float.NaN;
        }
        Metrics metrics = metricsFor(name, family, bold, italic);
        float total = metrics.sum(text);
        return Float.isNaN(total) ? Float.NaN : total / 1000f * size;
    }

    private static Metrics metricsFor(Standard14Fonts.FontName name, String family, boolean bold, boolean italic) {
        String key = name + "|" + family + "|" + ((bold ? 1 : 0) | (italic ? 2 : 0));
        Metrics metrics = FONTS.get(key);
        if (metrics != null) {
            return metrics;
        }
        metrics = new Metrics(name, family, bold, italic);
        Metrics raced = FONTS.putIfAbsent(key, metrics);
        return raced != null ? raced : metrics;
    }

    private static Map<String, Short> load() {
        Map<String, Short> out = new HashMap<>();
        try (InputStream in = SubstituteMetrics.class.getResourceAsStream("stand-in-widths.txt")) {
            if (in == null) {
                return out;
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.US_ASCII));
            for (String line = r.readLine(); line != null; line = r.readLine()) {
                String[] f = line.split("\\|");
                if (f.length != 4 || line.startsWith("#")) {
                    continue;
                }
                int cp = Integer.parseInt(f[2], 16);
                for (String w : f[3].split(" ")) {
                    out.put(f[0] + "|" + f[1] + "|" + cp++, Short.valueOf(w));
                }
            }
        } catch (IOException | RuntimeException e) {
            return Map.of();
        }
        return out;
    }

    private static final class Metrics {

        private final PDType1Font font;

        // Combined advance per char: the stand-in AFM width, or the extra table
        // width when the AFM has none. Computed once per char per font.
        private final Map<Character, Float> widths = new ConcurrentHashMap<>();

        private final Map<Integer, Short> extra;

        private final Map<String, Float> strings = new LinkedHashMap<>(1024, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Float> eldest) {
                return size() > MAX_STRINGS;
            }
        };

        Metrics(Standard14Fonts.FontName name, String family, boolean bold, boolean italic) {
            font = new PDType1Font(name);
            extra = extraFor(family, bold, italic);
        }

        private static Map<Integer, Short> extraFor(String family, boolean bold, boolean italic) {
            String prefix = family + "|" + ((bold ? 1 : 0) | (italic ? 2 : 0)) + "|";
            Map<Integer, Short> out = new HashMap<>();
            for (Map.Entry<String, Short> e : EXTRA.entrySet()) {
                if (e.getKey().startsWith(prefix)) {
                    out.put(Integer.valueOf(e.getKey().substring(prefix.length())), e.getValue());
                }
            }
            return out;
        }

        float sum(String text) {
            if (text.length() <= 1 || text.length() > MAX_CACHED_LENGTH) {
                return sumUncached(text);
            }
            synchronized (strings) {
                Float hit = strings.get(text);
                if (hit != null) {
                    return hit;
                }
            }
            float total = sumUncached(text);
            synchronized (strings) {
                strings.put(text, total);
            }
            return total;
        }

        private float sumUncached(String text) {
            float total = 0;
            for (int i = 0; i < text.length(); i++) {
                total += width(text.charAt(i));
            }
            return total;
        }

        float width(char c) {
            Float w = widths.get(c);
            if (w != null) {
                return w;
            }
            w = measure(c);
            if (Float.isNaN(w)) {
                Short e = extra.get((int) c);
                w = e == null ? Float.NaN : e.floatValue();
            }
            widths.put(c, w);
            return w;
        }

        private float measure(char c) {
            synchronized (font) {
                try {
                    return font.getStringWidth(String.valueOf(c));
                } catch (IOException | IllegalArgumentException e) {
                    return Float.NaN;
                }
            }
        }
    }

    private static Standard14Fonts.FontName fontFor(String family, boolean bold, boolean italic) {
        if (family == null) {
            return null;
        }
        return switch (family) {
            case "Times New Roman" -> bold
                    ? italic ? Standard14Fonts.FontName.TIMES_BOLD_ITALIC : Standard14Fonts.FontName.TIMES_BOLD
                    : italic ? Standard14Fonts.FontName.TIMES_ITALIC : Standard14Fonts.FontName.TIMES_ROMAN;
            case "Arial" -> bold
                    ? italic ? Standard14Fonts.FontName.HELVETICA_BOLD_OBLIQUE : Standard14Fonts.FontName.HELVETICA_BOLD
                    : italic ? Standard14Fonts.FontName.HELVETICA_OBLIQUE : Standard14Fonts.FontName.HELVETICA;
            case "Courier New" -> bold
                    ? italic ? Standard14Fonts.FontName.COURIER_BOLD_OBLIQUE : Standard14Fonts.FontName.COURIER_BOLD
                    : italic ? Standard14Fonts.FontName.COURIER_OBLIQUE : Standard14Fonts.FontName.COURIER;
            default -> null;
        };
    }
}
