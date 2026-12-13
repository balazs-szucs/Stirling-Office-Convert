package stirling.software.officeconvert.layout;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.extract.PageData;

public final class OcrText {

    private OcrText() {}

    public static boolean dominates(PageData page) {
        List<Glyph> hidden = eligible(page.hidden());
        if (page.glyphs().isEmpty()) {
            return !hidden.isEmpty();
        }
        int printing = printing(hidden);
        return printing > 0 && printing > 4 * printing(page.glyphs());
    }

    public static List<Glyph> pageGlyphs(PageData page) {
        List<Glyph> hidden = eligible(page.hidden());
        if (hidden.isEmpty()) {
            return page.glyphs();
        }
        if (dominates(page)) {
            List<Glyph> out = new ArrayList<>(hidden);
            Grid covered = Grid.of(hidden);
            for (Glyph g : page.glyphs()) {
                if (!covered.covers(g.centreX(), g.baseline - g.size * 0.35f)) {
                    out.add(g);
                }
            }
            return out;
        }
        // Tr 3 text is real text (an OCR layer over a scan), so it belongs in the text
        // model beside the visible glyphs; only copies of glyphs already shown are dropped.
        // The glyphs keep invisible=true, so page-rendering paths still do not paint them.
        List<Glyph> out = new ArrayList<>(page.glyphs().size() + hidden.size());
        out.addAll(page.glyphs());
        Grid visible = Grid.of(page.glyphs());
        for (Glyph h : hidden) {
            if (!visible.duplicates(h)) {
                out.add(h);
            }
        }
        return out;
    }

    private static List<Glyph> eligible(List<Glyph> hidden) {
        List<Glyph> out = new ArrayList<>();
        for (Glyph g : glyphs(hidden)) {
            if (!g.clipOnly) {
                out.add(g);
            }
        }
        return out;
    }

    private static final class Grid {

        private static final float CELL = 24f;
        private static final int MAX_CELLS = 64;

        private final Map<Long, List<Glyph>> cells = new HashMap<>();
        private final List<Glyph> large = new ArrayList<>();

        private Grid() {}

        static Grid of(List<Glyph> glyphs) {
            Grid grid = new Grid();
            for (Glyph h : glyphs) {
                if (h.isSpace()) {
                    continue;
                }
                long x0 = cell(h.x);
                long x1 = cell(h.right());
                long y0 = cell(h.top());
                long y1 = cell(h.bottom());
                long w = x1 - x0 + 1;
                long ht = y1 - y0 + 1;
                if (w <= 0 || ht <= 0 || w > MAX_CELLS || ht > MAX_CELLS || w * ht > MAX_CELLS) {
                    grid.large.add(h);
                    continue;
                }
                for (long cx = x0; cx <= x1; cx++) {
                    for (long cy = y0; cy <= y1; cy++) {
                        grid.cells.computeIfAbsent(cx << 32 ^ (cy & 0xFFFFFFFFL), k -> new ArrayList<>()).add(h);
                    }
                }
            }
            return grid;
        }

        private static long cell(float v) {
            return (long) Math.floor(v / CELL);
        }

        boolean covers(float x, float y) {
            List<Glyph> near = cells.get(cell(x) << 32 ^ (cell(y) & 0xFFFFFFFFL));
            return near != null && contains(near, x, y) || contains(large, x, y);
        }

        private static boolean contains(List<Glyph> glyphs, float x, float y) {
            for (Glyph h : glyphs) {
                if (x >= h.x && x <= h.right() && y >= h.top() && y <= h.bottom()) {
                    return true;
                }
            }
            return false;
        }

        boolean duplicates(Glyph h) {
            if (h.isSpace()) {
                return false;
            }
            long x0 = cell(h.x);
            long x1 = cell(h.right());
            long y0 = cell(h.top());
            long y1 = cell(h.bottom());
            if ((x1 - x0 + 1) * (y1 - y0 + 1) > MAX_CELLS) {
                return overlaps(large, h);
            }
            for (long cx = x0; cx <= x1; cx++) {
                for (long cy = y0; cy <= y1; cy++) {
                    List<Glyph> near = cells.get(cx << 32 ^ (cy & 0xFFFFFFFFL));
                    if (near != null && overlaps(near, h)) {
                        return true;
                    }
                }
            }
            return overlaps(large, h);
        }

        private static boolean overlaps(List<Glyph> glyphs, Glyph h) {
            for (Glyph v : glyphs) {
                if (v.text.equals(h.text)) {
                    float tol = 0.2f * Math.max(v.size, h.size);
                    if (h.x <= v.right() + tol && v.x <= h.right() + tol
                            && h.top() <= v.bottom() + tol && v.top() <= h.bottom() + tol) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    private static int printing(List<Glyph> glyphs) {
        int n = 0;
        for (Glyph g : glyphs) {
            n += g.isSpace() ? 0 : 1;
        }
        return n;
    }

    public static List<Glyph> glyphs(List<Glyph> hidden) {
        List<Glyph> out = new ArrayList<>(hidden.size());
        for (Glyph g : hidden) {
            if (g.isSpace() || g.width >= 0.12f * g.size) {
                out.add(g);
            }
        }
        return out;
    }
}
