package stirling.software.officeconvert.topdf.docx;

import java.awt.Color;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import stirling.software.officeconvert.topdf.RenderJob;
import stirling.software.officeconvert.topdf.pdf.Fill;

/**
 * Post-layout contract checks on the laid-out DOCX pages, run at the emit boundary before painting.
 * Reports only: it never moves, drops or resizes anything, so the painted output is unchanged.
 */
final class OutputContractValidator {

    static final String TEXT_OUTSIDE_PAGE = "GEOMETRY_TEXT_OUTSIDE_PAGE";

    static final String FLOAT_COVERING_TEXT = "GEOMETRY_FLOAT_COVERING_TEXT";

    static final String NEGATIVE_SIZE = "GEOMETRY_NEGATIVE_SIZE";

    private static final float EPSILON = 1f;

    private static final float COVER_FRACTION = 0.4f;

    private static final int MAX_NEGATIVE_DETAILS = 5;

    private static final int MAX_DEPTH = 32;

    private record TextRect(float x0, float y0, float x1, float y1, String snippet) {}

    private OutputContractValidator() {}

    static void validate(RenderJob job, List<PageBox> pages) {
        if (!job.options().debug()) {
            return;
        }
        validate(pages, job::warn);
    }

    static void validate(List<PageBox> pages, Consumer<String> warn) {
        if (pages == null) {
            return;
        }
        for (int i = 0; i < pages.size(); i++) {
            PageBox page = pages.get(i);
            if (page == null) {
                continue;
            }
            try {
                validatePage(page, i + 1, warn);
            } catch (RuntimeException e) {
                // A warnings-only pass must never fail a conversion.
            }
        }
    }

    private static void validatePage(PageBox page, int number, Consumer<String> warn) {
        List<TextRect> allText = new ArrayList<>();
        List<TextRect> bodyText = new ArrayList<>();
        List<String> negative = new ArrayList<>();
        int[] negativeCount = {0};
        negative(negative, negativeCount, "page", page.w, page.h, true);
        for (Placed placed : page.placed) {
            if (placed == null) {
                continue;
            }
            if (placed.strip != null) {
                negative(negative, negativeCount, "line", 0, placed.strip.height, false);
                List<TextRect> found = new ArrayList<>();
                walk(placed.strip.ops, translation(placed.x, placed.y), 0, found, negative, negativeCount);
                bodyText.addAll(found);
                allText.addAll(found);
            }
        }
        walk(page.header, identity(), 0, allText, negative, negativeCount);
        walk(page.footer, identity(), 0, allText, negative, negativeCount);
        walk(page.noteOps, identity(), 0, allText, negative, negativeCount);
        walk(page.decor, identity(), 0, allText, negative, negativeCount);
        for (PageBox.FloatBox f : page.floats) {
            floatBox(f, negative, negativeCount);
            walk(f == null ? null : f.ops(), identity(), 0, allText, negative, negativeCount);
        }
        for (PageBox.FloatBox f : page.headerFloats) {
            floatBox(f, negative, negativeCount);
            walk(f == null ? null : f.ops(), identity(), 0, allText, negative, negativeCount);
        }
        for (int i = 0; i < Math.min(MAX_NEGATIVE_DETAILS, negative.size()); i++) {
            warn.accept(NEGATIVE_SIZE + " page " + number + ": " + negative.get(i));
        }
        if (negativeCount[0] > negative.size()) {
            warn.accept(NEGATIVE_SIZE + " page " + number + ": " + (negativeCount[0] - negative.size())
                    + " more negative size(s)");
        }
        int outside = 0;
        TextRect firstOutside = null;
        for (TextRect t : allText) {
            if (isOutside(t, page)) {
                outside++;
                if (firstOutside == null) {
                    firstOutside = t;
                }
            }
        }
        if (outside > 0 && firstOutside != null) {
            warn.accept(TEXT_OUTSIDE_PAGE + " page " + number + ": " + outside
                    + " text run(s) outside the page box, first \"" + firstOutside.snippet() + "\" at x="
                    + round(firstOutside.x0) + " y=" + round(firstOutside.y0));
        }
        for (int i = 0; i < page.floats.size(); i++) {
            PageBox.FloatBox f = page.floats.get(i);
            if (f == null || f.behind() || f.box() == null || !opaque(f.ops(), 0)) {
                continue;
            }
            Rectangle2D.Float box = f.box();
            float bx0 = Math.min(box.x, box.x + box.width);
            float bx1 = Math.max(box.x, box.x + box.width);
            float by0 = Math.min(box.y, box.y + box.height);
            float by1 = Math.max(box.y, box.y + box.height);
            if (!(bx1 > bx0 && by1 > by0)) {
                continue;
            }
            int covered = 0;
            for (TextRect t : bodyText) {
                float area = (t.x1() - t.x0()) * (t.y1() - t.y0());
                if (!(area > 0)) {
                    continue;
                }
                float ox = Math.min(t.x1(), bx1) - Math.max(t.x0(), bx0);
                float oy = Math.min(t.y1(), by1) - Math.max(t.y0(), by0);
                if (ox > 0 && oy > 0 && ox * oy >= COVER_FRACTION * area) {
                    covered++;
                }
            }
            if (covered > 0) {
                warn.accept(FLOAT_COVERING_TEXT + " page " + number + ": floating box " + (i + 1) + " covers "
                        + covered + " body text run(s)");
            }
        }
    }

    private static void floatBox(PageBox.FloatBox f, List<String> negative, int[] count) {
        if (f == null || f.box() == null) {
            return;
        }
        negative(negative, count, "floating box", f.box().width, f.box().height, false);
    }

    private static void negative(List<String> details, int[] count, String kind, float w, float h,
            boolean pageSize) {
        boolean bad = !Float.isFinite(w) || !Float.isFinite(h) || w < 0 || h < 0 || (pageSize && (w <= 0 || h <= 0));
        if (!bad) {
            return;
        }
        count[0]++;
        if (details.size() < MAX_NEGATIVE_DETAILS) {
            details.add(kind + " w=" + round(w) + " h=" + round(h));
        }
    }

    private static boolean isOutside(TextRect t, PageBox page) {
        if (!Float.isFinite(t.x0()) || !Float.isFinite(t.y0()) || !Float.isFinite(t.x1()) || !Float.isFinite(t.y1())) {
            return true;
        }
        return t.x0() < -EPSILON || t.y0() < -EPSILON || t.x1() > page.w + EPSILON || t.y1() > page.h + EPSILON;
    }

    private static void walk(List<Op> ops, AffineTransform transform, int depth, List<TextRect> text,
            List<String> negative, int[] negativeCount) {
        if (ops == null || depth > MAX_DEPTH) {
            return;
        }
        for (Op op : ops) {
            if (op == null) {
                continue;
            }
            switch (op) {
                case Op.Text t -> addText(text, transform, t.x(), t.baseline(), safeTextWidth(t), t.style() == null
                        ? 0 : t.style().size(), t.text());
                case Op.Glyphs g -> addText(text, transform, g.x(), g.baseline(),
                        g.run() == null || g.style() == null ? 0 : g.run().width(g.style().size()),
                        g.style() == null ? 0 : g.style().size(), g.run() == null ? "" : g.run().text());
                case Op.HiddenGlyphs g -> {
                }
                case Op.Emoji e -> addText(text, transform, e.x(), e.baseline(),
                        e.each() * (e.text() == null ? 0 : e.text().codePointCount(0, e.text().length())),
                        e.style() == null ? 0 : e.style().size(), e.text());
                case Op.Rect r -> negative(negative, negativeCount, "Rect", r.w(), r.h(), false);
                case Op.Image im -> negative(negative, negativeCount, "Image", im.w(), im.h(), false);
                case Op.Chart ch -> {
                    negative(negative, negativeCount, "Chart", ch.w(), ch.h(), false);
                    walk(ch.ops(), concat(transform, translation(ch.x(), ch.y()), null), depth + 1, text, negative,
                            negativeCount);
                }
                case Op.Field f -> {
                    negative(negative, negativeCount, "Field", f.w(), f.h(), false);
                    walk(f.look(), concat(transform, translation(f.x(), f.y()), null), depth + 1, text, negative,
                            negativeCount);
                }
                case Op.Link l -> negative(negative, negativeCount, "Link", l.w(), l.h(), false);
                case Op.Group g -> walk(g.ops(), concat(transform, translation(g.dx(), g.dy()), g.transform()),
                        depth + 1, text, negative, negativeCount);
                default -> {
                }
            }
        }
    }

    private static float safeTextWidth(Op.Text t) {
        if (t.text() == null || t.style() == null) {
            return 0;
        }
        try {
            return t.style().width(t.text());
        } catch (RuntimeException e) {
            return t.text().length() * t.style().size() * 0.5f;
        }
    }

    private static void addText(List<TextRect> text, AffineTransform transform, float x, float baseline, float width,
            float size, String snippet) {
        float up = size > 0 && Float.isFinite(size) ? size : 0;
        float down = up * 0.3f;
        float x0 = Float.POSITIVE_INFINITY;
        float y0 = Float.POSITIVE_INFINITY;
        float x1 = Float.NEGATIVE_INFINITY;
        float y1 = Float.NEGATIVE_INFINITY;
        float[][] corners = {{x, baseline - up}, {x + width, baseline - up}, {x, baseline + down},
                {x + width, baseline + down}};
        Point2D.Float point = new Point2D.Float();
        for (float[] corner : corners) {
            Point2D.Float p = pointAt(transform, corner[0], corner[1], point);
            x0 = Math.min(x0, p.x);
            y0 = Math.min(y0, p.y);
            x1 = Math.max(x1, p.x);
            y1 = Math.max(y1, p.y);
        }
        text.add(new TextRect(x0, y0, x1, y1, snippet(snippet)));
    }

    private static Point2D.Float pointAt(AffineTransform transform, float x, float y, Point2D.Float reuse) {
        if (transform == null || transform.getType() == AffineTransform.TYPE_IDENTITY) {
            reuse.setLocation(x, y);
            return reuse;
        }
        transform.transform(new Point2D.Float(x, y), reuse);
        return reuse;
    }

    private static AffineTransform identity() {
        return new AffineTransform();
    }

    private static AffineTransform translation(float x, float y) {
        return AffineTransform.getTranslateInstance(x, y);
    }

    private static AffineTransform concat(AffineTransform base, AffineTransform next, AffineTransform group) {
        AffineTransform out = base == null ? identity() : new AffineTransform(base);
        if (group != null) {
            out.concatenate(group);
        }
        if (next != null) {
            out.concatenate(next);
        }
        return out;
    }

    private static boolean opaque(List<Op> ops, int depth) {
        if (ops == null || depth > MAX_DEPTH) {
            return false;
        }
        for (Op op : ops) {
            if (op == null) {
                continue;
            }
            boolean found = switch (op) {
                case Op.Image im -> im.alpha() > 0;
                case Op.Rect r -> filled(r.fill());
                case Op.Path p -> filled(p.fill());
                case Op.Chart ch -> true;
                case Op.Group g -> opaque(g.ops(), depth + 1);
                case Op.Field f -> opaque(f.look(), depth + 1);
                default -> false;
            };
            if (found) {
                return true;
            }
        }
        return false;
    }

    private static boolean filled(Fill fill) {
        if (fill == null) {
            return false;
        }
        if (fill.gradient() != null) {
            return true;
        }
        Color color = fill.color();
        return color == null || color.getAlpha() > 0;
    }

    private static String snippet(String text) {
        if (text == null) {
            return "(text)";
        }
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < text.length() && b.length() < 40;) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isISOControl(cp) || Character.isWhitespace(cp)) {
                if (b.length() > 0 && b.charAt(b.length() - 1) != ' ') {
                    b.append(' ');
                }
            } else {
                b.appendCodePoint(cp);
            }
        }
        String s = b.toString().strip();
        return s.isEmpty() ? "(text)" : s;
    }

    private static String round(float value) {
        if (!Float.isFinite(value)) {
            return String.valueOf(value);
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
