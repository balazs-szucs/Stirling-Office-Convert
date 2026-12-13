package stirling.software.officeconvert.topdf.font;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import stirling.software.officeconvert.model.Figures;

// Digit figure variants from the GSUB single substitutions of the onum, pnum, tnum and lnum features.
// Java's own layout applies no feature settings, so a run that asked for tabular or old style figures
// is drawn with these glyphs in place of the defaults its codepoints map to.
final class GsubFigures {

    private static final int MAX_LOOKUPS = 64;

    private static final int MAX_SUBTABLES = 512;

    private static final int MAX_MAPPINGS = 65_536;

    private final List<Map<Integer, Integer>> byFeature = new ArrayList<>();

    private GsubFigures() {
        for (int i = 0; i <= Figures.LINING; i++) {
            byFeature.add(Map.of());
        }
    }

    static GsubFigures of(byte[] gsub, int glyphCount) {
        if (gsub == null || gsub.length < 10 || glyphCount <= 0) {
            return null;
        }
        try {
            GsubFigures figures = new GsubFigures();
            figures.collect(gsub, glyphCount);
            return figures.hasAny() ? figures : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The glyph {@code figures} draws for {@code glyph}, or {@code glyph} itself when the feature leaves it be. */
    int substitute(int figures, int glyph) {
        if (figures <= Figures.NONE || figures > Figures.LINING || glyph <= 0) {
            return glyph;
        }
        Integer mapped = byFeature.get(figures).get(glyph);
        return mapped == null ? glyph : mapped;
    }

    boolean hasAny() {
        for (Map<Integer, Integer> map : byFeature) {
            if (!map.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private void collect(byte[] data, int glyphCount) {
        Reader r = new Reader(data);
        int features = r.u16(6);
        int lookups = r.u16(8);
        int featureCount = r.u16(features);
        Map<Integer, List<Integer>> wanted = new HashMap<>();
        for (int i = 0; i < featureCount && i < 1024; i++) {
            int rec = features + 2 + i * 6;
            int code = Figures.ofTag(r.tag(rec));
            if (code == Figures.NONE) {
                continue;
            }
            int feature = features + r.u16(rec + 4);
            int count = r.u16(feature + 2);
            List<Integer> indices = wanted.computeIfAbsent(code, k -> new ArrayList<>());
            for (int j = 0; j < count && j < MAX_LOOKUPS; j++) {
                int index = r.u16(feature + 4 + j * 2);
                if (!indices.contains(index)) {
                    indices.add(index);
                }
            }
        }
        if (wanted.isEmpty()) {
            return;
        }
        int lookupCount = r.u16(lookups);
        for (int code : wanted.keySet()) {
            Map<Integer, Integer> map = new HashMap<>();
            for (int index : wanted.get(code)) {
                single(r, lookups, lookupCount, index, map, glyphCount);
            }
            byFeature.set(code, map);
        }
    }

    // Every single-substitution subtable behind one lookup (behind an extension, when there is one)
    private void single(Reader r, int lookups, int lookupCount, int index,
            Map<Integer, Integer> map, int glyphCount) {
        if (index < 0 || index >= lookupCount) {
            return;
        }
        int lookup = lookups + r.u16(lookups + 2 + index * 2);
        int type = r.u16(lookup);
        int subtables = r.u16(lookup + 4);
        for (int s = 0; s < subtables; s++) {
            int sub = lookup + r.u16(lookup + 6 + s * 2);
            if (type == 7 && r.u16(sub) == 1 && r.u16(sub + 2) == 1) {
                // An extension subtable wraps a single-substitution subtable of its own type
                sub = sub + (int) r.u32(sub + 4);
            } else if (type != 1) {
                continue;
            }
            singleSubtable(r, sub, map, glyphCount);
        }
    }

    private void singleSubtable(Reader r, int sub, Map<Integer, Integer> map, int glyphCount) {
        int format = r.u16(sub);
        int coverage = sub + r.u16(sub + 2);
        if (format == 1) {
            int delta = r.s16(sub + 4);
            for (int glyph : coverage(r, coverage)) {
                int mapped = glyph + delta;
                if (mapped > 0 && mapped < glyphCount && map.size() < MAX_MAPPINGS) {
                    map.putIfAbsent(glyph, mapped);
                }
            }
        } else if (format == 2) {
            int count = r.u16(sub + 4);
            for (int i = 0; i < count; i++) {
                int glyph = coverageGlyph(r, coverage, i);
                int mapped = r.u16(sub + 6 + i * 2);
                if (glyph > 0 && mapped > 0 && mapped < glyphCount && map.size() < MAX_MAPPINGS) {
                    map.putIfAbsent(glyph, mapped);
                }
            }
        }
    }

    private List<Integer> coverage(Reader r, int table) {
        int format = r.u16(table);
        List<Integer> glyphs = new ArrayList<>();
        if (format == 1) {
            int count = r.u16(table + 2);
            for (int i = 0; i < count && glyphs.size() < MAX_MAPPINGS; i++) {
                glyphs.add(r.u16(table + 4 + i * 2));
            }
        } else if (format == 2) {
            int count = r.u16(table + 2);
            for (int i = 0; i < count && glyphs.size() < MAX_MAPPINGS; i++) {
                int at = table + 4 + i * 6;
                int from = r.u16(at);
                int to = r.u16(at + 2);
                for (int g = from; g <= to && glyphs.size() < MAX_MAPPINGS; g++) {
                    glyphs.add(g);
                }
            }
        }
        return glyphs;
    }

    private int coverageGlyph(Reader r, int table, int index) {
        int format = r.u16(table);
        if (format == 1) {
            return index < r.u16(table + 2) ? r.u16(table + 4 + index * 2) : -1;
        }
        if (format == 2) {
            int remaining = index;
            int count = r.u16(table + 2);
            for (int i = 0; i < count; i++) {
                int at = table + 4 + i * 6;
                int from = r.u16(at);
                int span = r.u16(at + 2) - from + 1;
                if (remaining < span) {
                    return from + remaining;
                }
                remaining -= span;
            }
        }
        return -1;
    }

    private static final class Reader {

        private final byte[] data;

        private Reader(byte[] data) {
            this.data = data;
        }

        private String tag(int at) {
            check(at, 4);
            return new String(data, at, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
        }

        private int u16(int at) {
            check(at, 2);
            return (data[at] & 0xFF) << 8 | data[at + 1] & 0xFF;
        }

        private int s16(int at) {
            return (short) u16(at);
        }

        private long u32(int at) {
            check(at, 4);
            return ((long) u16(at) << 16) | u16(at + 2) & 0xFFFFL;
        }

        private void check(int at, int n) {
            if (at < 0 || at > data.length - n) {
                throw new IndexOutOfBoundsException("GSUB offset " + at);
            }
        }
    }
}
