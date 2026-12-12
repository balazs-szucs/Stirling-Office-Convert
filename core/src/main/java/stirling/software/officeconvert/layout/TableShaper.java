package stirling.software.officeconvert.layout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.table.PageContent.PdfWord;
import stirling.software.officeconvert.table.TableDetection.FoundCell;
import stirling.software.officeconvert.table.TableDetection;

final class TableShaper {

    private TableShaper() {}

    static List<List<Word>> assign(TableDetection.Found t, List<Word> words) {
        List<List<Word>> out = new ArrayList<>();
        for (int i = 0; i < t.cells().size(); i++) {
            out.add(new ArrayList<>());
        }
        for (Word w : words) {
            float cx = (w.x + w.right) / 2f;
            Glyph g = w.first();
            float cy = g.baseline - g.size * 0.3f;
            int best = -1;
            float bestArea = Float.MAX_VALUE;
            float bestDist = Float.MAX_VALUE;
            for (int i = 0; i < t.cells().size(); i++) {
                FoundCell c = t.cells().get(i);
                float dx = cx < c.left() ? c.left() - cx : cx > c.right() ? cx - c.right() : 0;
                float dy = cy < c.top() ? c.top() - cy : cy > c.bottom() ? cy - c.bottom() : 0;
                float dist = dx + dy;
                float area = (c.right() - c.left()) * (c.bottom() - c.top());
                if (dist < bestDist - 0.01f || Math.abs(dist - bestDist) <= 0.01f && area < bestArea) {
                    best = i;
                    bestDist = dist;
                    bestArea = area;
                }
            }
            if (best >= 0) {
                out.get(best).add(w);
            }
        }
        return out;
    }

    static void keepPhrasesWhole(TableDetection.Found t, List<List<Word>> perCell) {
        for (int i = 0; i < t.cells().size(); i++) {
            FoundCell c = t.cells().get(i);
            List<Word> moving = new ArrayList<>(perCell.get(i));
            moving.sort(Comparator.comparingDouble(w -> w.x));
            for (Word w : moving) {
                if (!isProse(w.text)) {
                    continue;
                }
                for (int j = 0; j < t.cells().size(); j++) {
                    FoundCell o = t.cells().get(j);
                    if (j == i || o.row() != c.row() || o.col() + o.colSpan() > c.col() || !continues(perCell.get(j), w)) {
                        continue;
                    }
                    perCell.get(i).remove(w);
                    perCell.get(j).add(w);
                    break;
                }
            }
        }
    }

    private static boolean continues(List<Word> words, Word w) {
        Glyph g = w.first();
        for (Word v : words) {
            Glyph h = v.first();
            float gap = w.x - v.right;
            if (Math.abs(h.baseline - g.baseline) < 0.3f * g.size && gap > 0 && gap <= 0.35f * g.size && isProse(v.text)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isProse(String s) {
        int letters = 0;
        boolean lower = false;
        for (int k = 0; k < s.length(); k++) {
            char ch = s.charAt(k);
            letters += Character.isLetter(ch) ? 1 : 0;
            lower |= Character.isLowerCase(ch);
        }
        return lower && letters >= 2 && letters >= 0.6f * s.length();
    }

    private static final Pattern SECTION_NUMBER = Pattern.compile("\\(?[0-9]{1,3}(\\.[0-9]{1,3})+\\.?\\)?");
    private static final Pattern BARE_NUMBER = Pattern.compile("[0-9]{1,3}");
    private static final Pattern LEADER = Pattern.compile("[.·…_]+");
    private static final int LEADER_CELLS = 3;
    private static final int LEADER_RUN = 4;
    private static final float HEADER_REACH = 8f;

    private static final Pattern NUMERIC = Pattern.compile("[-+(]?[$€£]?[0-9][0-9.,]*%?\\)?");

    private static boolean mostlyNumeric(TableDetection.Found t, List<List<Word>> cellWords) {
        int cells = 0;
        int numbers = 0;
        for (int i = 0; i < t.cells().size(); i++) {
            if (t.cells().get(i).col() == 0 || cellWords.get(i).isEmpty()) {
                continue;
            }
            cells++;
            List<Word> ws = cellWords.get(i);
            if (ws.size() == 1 && NUMERIC.matcher(ws.getFirst().text).matches()) {
                numbers++;
            }
        }
        return cells > 0 && numbers * 2 >= cells;
    }

    static boolean looksLikeList(TableDetection.Found t, List<List<Word>> cellWords) {
        if (t.ruled()) {
            return false;
        }
        int markers = 0;
        int filled = 0;
        int sections = 0;
        int bare = 0;
        boolean[] rowHasOther = new boolean[Math.max(1, t.rows())];
        for (int i = 0; i < t.cells().size(); i++) {
            FoundCell c = t.cells().get(i);
            if (c.col() > 0 && !cellWords.get(i).isEmpty() && c.row() < rowHasOther.length) {
                rowHasOther[c.row()] = true;
            }
        }
        for (int i = 0; i < t.cells().size(); i++) {
            FoundCell c = t.cells().get(i);
            if (c.col() != 0 || cellWords.get(i).isEmpty()) {
                continue;
            }
            filled++;
            List<Word> ws = cellWords.get(i);
            Word lead = ws.getFirst();
            for (Word w : ws) {
                if (w.x < lead.x) {
                    lead = w;
                }
            }
            String text = lead.text;
            if (ws.size() != 1 && (ws.size() < 2 || c.row() >= rowHasOther.length || rowHasOther[c.row()])) {
                continue;
            }
            if (Marker.parse(text, lead.first().font) != null) {
                markers++;
            } else if (SECTION_NUMBER.matcher(text).matches()) {
                sections++;
            } else if (BARE_NUMBER.matcher(text).matches()) {
                bare++;
            }
        }
        boolean figures = mostlyNumeric(t, cellWords);
        if (!figures) {
            markers += sections;
        }
        if (!figures && !rowsSpreadAcross(t, cellWords)) {
            markers += bare;
        }
        return filled >= 2 && markers * 10 >= filled * 7;
    }

    private static boolean rowsSpreadAcross(TableDetection.Found t, List<List<Word>> cellWords) {
        int[] filled = new int[t.rows()];
        int[] leaders = new int[t.rows()];
        boolean[] numbered = new boolean[t.rows()];
        for (int i = 0; i < t.cells().size(); i++) {
            FoundCell c = t.cells().get(i);
            if (cellWords.get(i).isEmpty() || c.row() >= t.rows()) {
                continue;
            }
            List<Word> ws = cellWords.get(i);
            if (c.col() == 0) {
                numbered[c.row()] = ws.size() == 1 && BARE_NUMBER.matcher(ws.getFirst().text).matches();
            } else if (ws.stream().anyMatch(w -> w.text.length() >= LEADER_RUN && LEADER.matcher(w.text).matches())) {
                return false;
            } else if (ws.stream().allMatch(w -> w.text.equals(".") || w.text.equals("·"))) {
                if (++leaders[c.row()] >= LEADER_CELLS) {
                    return false;
                }
            } else {
                filled[c.row()]++;
            }
        }
        int rows = 0;
        int spread = 0;
        for (int r = 0; r < t.rows(); r++) {
            if (numbered[r]) {
                rows++;
                if (filled[r] >= 2) {
                    spread++;
                }
            }
        }
        return rows > 0 && spread * 2 >= rows;
    }

    static TableDetection.Found trimToRules(TableDetection.Found t, List<stirling.software.officeconvert.extract.PageGraphics.Rule> rules,
            List<PdfWord> words) {
        if (t.ruled()) {
            return t;
        }
        float width = t.right() - t.left();
        float top = Float.MAX_VALUE;
        float bottom = -Float.MAX_VALUE;
        int n = 0;
        for (var r : rules) {
            if (!r.horizontal() || r.length() < width * 0.8f || r.start() > t.left() + width * 0.2f
                    || r.end() < t.right() - width * 0.2f || r.pos() < t.top() - 3 || r.pos() > t.bottom() + 3) {
                continue;
            }
            top = Math.min(top, r.pos());
            bottom = Math.max(bottom, r.pos());
            n++;
        }
        if (n < 2 || bottom - top < 10) {
            return t;
        }
        int firstRow = Integer.MAX_VALUE;
        int lastRow = -1;
        for (FoundCell c : t.cells()) {
            float cy = (c.top() + c.bottom()) / 2f;
            if (cy > top && cy < bottom) {
                firstRow = Math.min(firstRow, c.row());
                lastRow = Math.max(lastRow, c.row() + c.rowSpan() - 1);
            }
        }
        if (lastRow < 0) {
            return t;
        }
        int inFirst = firstRow;
        int inLast = lastRow;
        if (n < 3) {
            while (firstRow > 0 && TableRowFit.fits(t, firstRow - 1, words)) {
                firstRow--;
            }
            while (lastRow < t.rows() - 1 && TableRowFit.fits(t, lastRow + 1, words)) {
                lastRow++;
            }
        }
        if (firstRow == 0 && lastRow == t.rows() - 1) {
            return t;
        }
        List<FoundCell> cells = new ArrayList<>();
        for (FoundCell c : t.cells()) {
            if (c.row() >= firstRow && c.row() + c.rowSpan() - 1 <= lastRow) {
                cells.add(new FoundCell(c.row() - firstRow, c.col(), c.rowSpan(), c.colSpan(), c.left(), c.top(),
                        c.right(), c.bottom(), c.borderTop(), c.borderBottom(), c.borderLeft(), c.borderRight(),
                        c.fill(), c.hAlign(), c.vAlign(), c.text()));
            }
        }
        for (FoundCell c : cells) {
            if (c.row() + firstRow < inFirst) {
                top = Math.min(top, c.top() + 0.5f);
            }
            if (c.row() + firstRow > inLast) {
                bottom = Math.max(bottom, c.bottom() - 0.5f);
            }
        }
        int header = Math.max(0, Math.min(t.headerRows() - firstRow, lastRow - firstRow));
        return new TableDetection.Found(lastRow - firstRow + 1, t.cols(), t.colEdges(), false, header, t.padding(),
                cells, t.left(), top - 0.5f, t.right(), bottom + 0.5f);
    }

    static TableDetection.Found addFrameHeader(TableDetection.Found found, Box frame, List<Line> segments) {
        FrameEdgeRows.Columns columns = FrameEdgeRows.Columns.of(found, segments);
        List<Line> edgeAbove = FrameEdgeRows.above(frame, columns, segments);
        List<Line> inside = new ArrayList<>();
        for (Line l : segments) {
            float cy = (l.top + l.bottom) / 2f;
            if (cy > frame.top() && cy < found.top() - 0.5f && l.x >= frame.x() - 1 && l.right <= frame.right() + 1) {
                inside.add(l);
            }
        }
        List<Line> above = new ArrayList<>(FrameEdgeRows.headerAbove(inside, found.top(), columns));
        if (above.size() == inside.size()) {
            above.addAll(edgeAbove);
        } else {
            edgeAbove = List.of();
        }
        List<Line> below = FrameEdgeRows.below(frame, columns, segments);
        if (above.isEmpty() && below.isEmpty()) {
            return found;
        }
        List<Line> added = new ArrayList<>(above);
        added.addAll(below);
        TableDetection.Found t = withEdges(found, columns.widenedFor(added));
        List<Row> lead = rows(above);
        List<Row> trail = rows(below);
        int k = lead.size();
        List<FoundCell> cells = new ArrayList<>();
        addRows(cells, lead, 0, t, frame);
        for (FoundCell c : t.cells()) {
            cells.add(new FoundCell(c.row() + k, c.col(), c.rowSpan(), c.colSpan(), c.left(), c.top(), c.right(), c.bottom(),
                    c.borderTop(), c.borderBottom(), c.borderLeft(), c.borderRight(), c.fill(), c.hAlign(), c.vAlign(), c.text()));
        }
        addRows(cells, trail, t.rows() + k, t, frame);
        float top = lead.isEmpty() ? t.top() : frame.top() + 0.5f;
        if (!edgeAbove.isEmpty()) {
            top = Math.min(top, lead.getFirst().top() - 1);
        }
        float bottom = trail.isEmpty() ? t.bottom() : Math.max(t.bottom(), trail.getLast().bottom() + 1);
        int header = lead.isEmpty() ? t.headerRows() : Math.max(k, t.headerRows() + k);
        return new TableDetection.Found(t.rows() + k + trail.size(), t.cols(), t.colEdges(), t.ruled(), header,
                t.padding(), cells, Math.min(t.left(), frame.x()), top, Math.max(t.right(), frame.right()), bottom);
    }

    static TableDetection.Found addHeader(TableDetection.Found found, List<Line> segments, List<Box> claimed) {
        FrameEdgeRows.Columns columns = FrameEdgeRows.Columns.of(found, segments);
        List<Line> near = new ArrayList<>();
        for (Line l : segments) {
            float cy = (l.top + l.bottom) / 2f;
            if (cy < found.top() && l.bottom > found.top() - HEADER_REACH * l.size && !l.words.isEmpty()
                    && l.words.getFirst().x >= found.left() - l.size && l.words.getLast().right <= found.right() + l.size
                    && !Regions.insideAny(l.centre(), l.baseline - 1, claimed, 1f)) {
                near.add(l);
            }
        }
        columns = columns.settledFor(near);
        List<Line> above = FrameEdgeRows.headerAbove(near, found.top(), columns);
        if (above.isEmpty()) {
            return found;
        }
        TableDetection.Found t = withEdges(found, columns.widenedFor(above));
        List<Row> lead = rows(above);
        int k = lead.size();
        List<FoundCell> cells = new ArrayList<>();
        addRows(cells, lead, 0, t, new Box(t.left(), t.top(), t.right(), t.bottom()));
        for (FoundCell c : t.cells()) {
            cells.add(new FoundCell(c.row() + k, c.col(), c.rowSpan(), c.colSpan(), c.left(), c.top(), c.right(), c.bottom(),
                    c.borderTop(), c.borderBottom(), c.borderLeft(), c.borderRight(), c.fill(), c.hAlign(), c.vAlign(), c.text()));
        }
        float left = Math.min(t.left(), above.stream().map(l -> l.x).min(Float::compare).orElseThrow());
        float right = Math.max(t.right(), above.stream().map(l -> l.right).max(Float::compare).orElseThrow());
        return new TableDetection.Found(t.rows() + k, t.cols(), t.colEdges(), t.ruled(), Math.max(k, t.headerRows() + k),
                t.padding(), cells, left, lead.getFirst().top() - 1, right, t.bottom());
    }

    static TableDetection.Found settledUnder(TableDetection.Found t, List<Line> segments, List<Line> lines) {
        List<Line> near = new ArrayList<>();
        for (Line l : lines) {
            if (l.bottom <= t.top() + 1 && l.bottom > t.top() - HEADER_REACH * l.size && !l.words.isEmpty()
                    && l.words.getFirst().x >= t.left() - l.size && l.words.getLast().right <= t.right() + l.size) {
                near.add(l);
            }
        }
        if (near.isEmpty()) {
            return t;
        }
        return withEdges(t, FrameEdgeRows.Columns.of(t, segments).settledFor(near).edges());
    }

    static TableDetection.Found foldHeaderColumns(TableDetection.Found t, List<Line> segments) {
        if (t.rows() < 3 || t.cols() < 3) {
            return t;
        }
        float[] rowTop = new float[t.rows()];
        float[] rowBottom = new float[t.rows()];
        Arrays.fill(rowTop, Float.NaN);
        for (FoundCell c : t.cells()) {
            if (c.colSpan() > 1 || c.rowSpan() > 1) {
                return t;
            }
            rowTop[c.row()] = c.top();
            rowBottom[c.row()] = c.bottom();
        }
        List<Set<Integer>> head = new ArrayList<>();
        for (int c = 0; c < t.cols(); c++) {
            head.add(new HashSet<>());
        }
        boolean[] body = new boolean[t.cols()];
        for (Line l : segments) {
            for (Word w : l.words) {
                float cx = (w.x + w.right) / 2f;
                float cy = (l.top + l.bottom) / 2f;
                if (cx < t.left() || cx > t.right()) {
                    continue;
                }
                int row = -1;
                for (int r = 0; r < t.rows(); r++) {
                    if (!Float.isNaN(rowTop[r]) && cy >= rowTop[r] && cy <= rowBottom[r]) {
                        row = r;
                        break;
                    }
                }
                if (row < 0) {
                    continue;
                }
                int col = FrameEdgeRows.columnOf(cx, t.colEdges());
                if (row == 0) {
                    head.get(col).add(Math.round(l.baseline));
                } else {
                    body[col] = true;
                }
            }
        }
        for (int c = 0; c < t.cols(); c++) {
            if (head.get(c).isEmpty() || body[c]) {
                continue;
            }
            int into = c + 1 < t.cols() && body[c + 1] && disjoint(head.get(c), head.get(c + 1)) ? c + 1
                    : c > 0 && body[c - 1] && disjoint(head.get(c), head.get(c - 1)) ? c - 1 : -1;
            if (into >= 0) {
                return foldHeaderColumns(merged(t, Math.min(c, into)), segments);
            }
        }
        return t;
    }

    private static boolean disjoint(Set<Integer> a, Set<Integer> b) {
        return Collections.disjoint(a, b);
    }

    private static TableDetection.Found merged(TableDetection.Found t, int first) {
        float[] old = t.colEdges();
        float[] edges = new float[old.length - 1];
        for (int i = 0, j = 0; i < old.length; i++) {
            if (i != first + 1) {
                edges[j++] = old[i];
            }
        }
        List<FoundCell> cells = new ArrayList<>();
        for (FoundCell c : t.cells()) {
            if (c.col() == first + 1) {
                continue;
            }
            int col = c.col() > first + 1 ? c.col() - 1 : c.col();
            float right = c.col() == first ? edges[first + 1] : c.right();
            cells.add(new FoundCell(c.row(), col, 1, 1, c.left(), c.top(), right, c.bottom(), c.borderTop(), c.borderBottom(),
                    c.borderLeft(), c.borderRight(), c.fill(), c.hAlign(), c.vAlign(), c.text()));
        }
        return new TableDetection.Found(t.rows(), t.cols() - 1, edges, t.ruled(), t.headerRows(), t.padding(), cells, t.left(),
                t.top(), t.right(), t.bottom());
    }

    private static TableDetection.Found withEdges(TableDetection.Found t, float[] edges) {
        float[] old = t.colEdges();
        if (Arrays.equals(old, edges)) {
            return t;
        }
        List<FoundCell> cells = new ArrayList<>();
        for (FoundCell c : t.cells()) {
            float left = Math.abs(c.left() - old[c.col()]) < 0.01f ? edges[c.col()] : c.left();
            int end = Math.min(c.col() + c.colSpan(), t.cols());
            float right = Math.abs(c.right() - old[end]) < 0.01f ? edges[end] : c.right();
            cells.add(new FoundCell(c.row(), c.col(), c.rowSpan(), c.colSpan(), left, c.top(), right, c.bottom(),
                    c.borderTop(), c.borderBottom(), c.borderLeft(), c.borderRight(), c.fill(), c.hAlign(), c.vAlign(),
                    c.text()));
        }
        return new TableDetection.Found(t.rows(), t.cols(), edges, t.ruled(), t.headerRows(), t.padding(), cells, t.left(),
                t.top(), t.right(), t.bottom());
    }

    private record Row(List<Word> words, float top, float bottom) {}

    private static List<Row> rows(List<Line> lines) {
        List<Line> sorted = new ArrayList<>(lines);
        sorted.sort((a, b) -> Float.compare(a.baseline, b.baseline));
        List<Row> rows = new ArrayList<>();
        for (Line l : sorted) {
            if (!rows.isEmpty() && Math.abs(rows.getLast().top() - l.top) < 1.5f) {
                Row last = rows.removeLast();
                List<Word> words = new ArrayList<>(last.words());
                words.addAll(l.words);
                rows.add(new Row(words, last.top(), Math.max(last.bottom(), l.bottom)));
            } else {
                rows.add(new Row(new ArrayList<>(l.words), l.top, l.bottom));
            }
        }
        return rows;
    }

    private static void addRows(List<FoundCell> cells, List<Row> rows, int first, TableDetection.Found t, Box frame) {
        float[] e = t.colEdges();
        for (int r = 0; r < rows.size(); r++) {
            Row row = rows.get(r);
            for (int c = 0; c < t.cols(); c++) {
                float lo = c == 0 ? frame.x() : e[c];
                float hi = c == t.cols() - 1 ? frame.right() : e[c + 1];
                StringBuilder sb = new StringBuilder();
                for (Word w : row.words()) {
                    float cx = (w.x + w.right) / 2f;
                    if (cx >= lo && cx < hi) {
                        sb.append(sb.isEmpty() ? "" : " ").append(w.text);
                    }
                }
                cells.add(new FoundCell(first + r, c, 1, 1, e[c], row.top() - 1, e[c + 1], row.bottom() + 1, false, false,
                        false, false, null, TableDetection.HAlign.GENERAL, TableDetection.VAlign.TOP, sb.toString()));
            }
        }
    }

    private record Split(int row, float[] bounds) {}

    static TableDetection.Found splitStacked(TableDetection.Found t, List<List<Word>> cellWords) {
        List<Split> splits = new ArrayList<>();
        for (int r = 0; r < t.rows(); r++) {
            float[] bounds = rowSplit(t, r, cellWords);
            if (bounds != null) {
                splits.add(new Split(r, bounds));
            }
        }
        if (splits.isEmpty()) {
            return t;
        }
        int[] subRows = new int[t.rows()];
        Arrays.fill(subRows, 1);
        float[][] bounds = new float[t.rows()][];
        for (Split s : splits) {
            subRows[s.row()] = s.bounds().length + 1;
            bounds[s.row()] = s.bounds();
        }
        int[] start = new int[t.rows() + 1];
        for (int r = 0; r < t.rows(); r++) {
            start[r + 1] = start[r] + subRows[r];
        }
        List<FoundCell> cells = new ArrayList<>();
        for (FoundCell c : t.cells()) {
            int r = c.row();
            if (c.rowSpan() == 1 && bounds[r] != null) {
                float[] b = bounds[r];
                for (int k = 0; k <= b.length; k++) {
                    float top = k == 0 ? c.top() : b[k - 1];
                    float bottom = k == b.length ? c.bottom() : b[k];
                    cells.add(new FoundCell(start[r] + k, c.col(), 1, c.colSpan(), c.left(), top, c.right(), bottom,
                            k == 0 && c.borderTop(), k == b.length && c.borderBottom(), c.borderLeft(),
                            c.borderRight(), c.fill(), c.hAlign(), TableDetection.VAlign.TOP, ""));
                }
            } else {
                int span = start[Math.min(t.rows(), r + c.rowSpan())] - start[r];
                cells.add(new FoundCell(start[r], c.col(), span, c.colSpan(), c.left(), c.top(), c.right(),
                        c.bottom(), c.borderTop(), c.borderBottom(), c.borderLeft(), c.borderRight(), c.fill(),
                        c.hAlign(), c.vAlign(), c.text()));
            }
        }
        cells.sort(Comparator.comparingInt(FoundCell::row).thenComparingInt(FoundCell::col));
        int header = t.headerRows() <= 0 ? 0 : start[Math.min(t.rows(), t.headerRows())];
        return new TableDetection.Found(start[t.rows()], t.cols(), t.colEdges(), t.ruled(), header, t.padding(),
                cells, t.left(), t.top(), t.right(), t.bottom());
    }

    private static float[] rowSplit(TableDetection.Found t, int r, List<List<Word>> cellWords) {
        List<float[]> perCellBaselines = new ArrayList<>();
        int multiLine = 0;
        float size = 0;
        float[] firstColumn = null;
        int firstCol = Integer.MAX_VALUE;
        for (int i = 0; i < t.cells().size(); i++) {
            FoundCell c = t.cells().get(i);
            if (c.row() != r || c.rowSpan() != 1 || cellWords.get(i).isEmpty()) {
                continue;
            }
            float[] bl = baselines(cellWords.get(i));
            perCellBaselines.add(bl);
            if (c.col() < firstCol) {
                firstCol = c.col();
                firstColumn = bl;
            }
            if (bl.length >= 2) {
                multiLine++;
            }
            for (Word w : cellWords.get(i)) {
                size = Math.max(size, w.size());
            }
        }
        if (multiLine < 2) {
            return null;
        }
        List<Float> all = new ArrayList<>();
        for (float[] bl : perCellBaselines) {
            for (float b : bl) {
                all.add(b);
            }
        }
        all.sort(Float::compare);
        List<Float> shared = new ArrayList<>();
        int i = 0;
        while (i < all.size()) {
            int j = i + 1;
            while (j < all.size() && all.get(j) - all.get(i) <= 1.5f) {
                j++;
            }
            int cellsWithIt = 0;
            for (float[] bl : perCellBaselines) {
                for (float b : bl) {
                    if (Math.abs(b - all.get(i)) <= 1.5f) {
                        cellsWithIt++;
                        break;
                    }
                }
            }
            if (cellsWithIt >= 2) {
                shared.add(all.get(i));
            }
            i = j;
        }
        if (shared.size() < 2 || !startsEveryLine(firstColumn, shared)) {
            return null;
        }
        float[] bounds = new float[shared.size() - 1];
        for (int k = 0; k + 1 < shared.size(); k++) {
            float bottomOfUpper = shared.get(k) + 0.2f * size;
            float topOfLower = shared.get(k + 1) - 0.8f * size;
            bounds[k] = (bottomOfUpper + topOfLower) / 2f;
        }
        return bounds;
    }

    private static boolean startsEveryLine(float[] firstColumn, List<Float> shared) {
        for (float line : shared) {
            boolean found = false;
            for (float b : firstColumn) {
                found |= Math.abs(b - line) <= 1.5f;
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }

    private static float[] baselines(List<Word> words) {
        List<Float> bs = new ArrayList<>();
        for (Word w : words) {
            bs.add(w.first().baseline);
        }
        bs.sort(Float::compare);
        List<Float> out = new ArrayList<>();
        for (float b : bs) {
            if (out.isEmpty() || b - out.getLast() > 1.5f) {
                out.add(b);
            }
        }
        float[] a = new float[out.size()];
        for (int k = 0; k < a.length; k++) {
            a[k] = out.get(k);
        }
        return a;
    }
}
