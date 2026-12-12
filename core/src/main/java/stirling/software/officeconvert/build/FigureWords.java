package stirling.software.officeconvert.build;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.extract.PageData;
import stirling.software.officeconvert.layout.Box;
import stirling.software.officeconvert.layout.Line;
import stirling.software.officeconvert.layout.LineBuilder;

final class FigureWords {

    private static final int MAX_CHARS = 4000;

    private FigureWords() {}

    static String text(PageData page, Box box) {
        boolean anyInside = false;
        for (Glyph g : page.glyphs()) {
            float cx = g.x + g.width / 2f;
            if (box.contains(cx, g.baseline - g.size / 3f)) {
                anyInside = true;
                break;
            }
        }
        if (!anyInside) {
            return "";
        }
        // Lines are built from the whole page, then kept only when most of the line is in the box and it does not run.
        List<Line> lines = new ArrayList<>(LineBuilder.build(page.glyphs()));
        lines.sort(Comparator.comparingDouble((Line l) -> l.top).thenComparingDouble(l -> l.x));
        StringBuilder sb = new StringBuilder();
        for (Line l : lines) {
            if (!mostlyInside(l, box)) {
                continue;
            }
            String t = l.text().strip();
            if (t.isEmpty()) {
                continue;
            }
            if (sb.length() + t.length() > MAX_CHARS) {
                break;
            }
            sb.append(sb.isEmpty() ? "" : "\n").append(t);
        }
        return sb.toString();
    }

    private static boolean mostlyInside(Line line, Box box) {
        if (line.x < box.x() - 0.5f && line.right > box.right() + 0.5f) {
            return false;
        }
        int inside = 0;
        int total = 0;
        for (var word : line.words) {
            for (Glyph g : word.glyphs) {
                int len = g.text.length();
                total += len;
                float cx = g.x + g.width / 2f;
                if (box.contains(cx, g.baseline - g.size / 3f)) {
                    inside += len;
                }
            }
        }
        return total > 0 && inside * 2 > total;
    }
}
