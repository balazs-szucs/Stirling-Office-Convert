package stirling.software.officeconvert.sheet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import stirling.software.officeconvert.layout.Line;
import stirling.software.officeconvert.layout.PageLayout;
import stirling.software.officeconvert.layout.ParaDraft;
import stirling.software.officeconvert.layout.Polls;
import stirling.software.officeconvert.layout.Word;
import stirling.software.officeconvert.table.TableDetection;

/**
 * Lines outside every table that hold two or more separate values, kept for tables-only output.
 * Prices printed beside a table, totals under it, a row of figures in a box: layout analysis
 * reads them as text, and output that keeps only tables would drop them. Each run of such lines
 * between two tables becomes a table of its own, one row per line, its values in columns by
 * position. A line with a single run of words (a title, a sentence, a lone value) is not kept,
 * unless it continues the first value of the line above it: a wrapped cell's second line sits at
 * tight leading under that value, and dropping it would lose part of a kept cell.
 */
final class ValueLines {

    /**
     * Most cells in all the grids made here for one page. A run that needs more than is left is
     * split into consecutive tables while they fit, and the lines after the last one are not kept.
     */
    static final int MAX_CELLS = 200_000;

    private static final class Allowance {
        long cells = MAX_CELLS;
    }

    private record Segment(List<Word> words, float x, float right) {}

    /** A kept line, or a tight single-value line continuing the first value of the kept line above it. */
    private record Entry(Line line, boolean continuation) {}

    private static final float CONTINUATION_PITCH_EM = 1.45f;

    private static final float CONTINUATION_ALIGN = 2f;

    private record Columns(List<List<Segment>> rows, int[][] columnOf, float[] edges) {

        int count() {
            return edges.length - 1;
        }
    }

    private ValueLines() {}

    /**
     * {@code items} with a grid made by {@code toGrid} inserted before each table, and at the
     * end, for the value lines since the previous one. Every original item stays, in order. Lines
     * in {@code taken} are already in a restored table and are not kept again.
     */
    static List<Object> keep(List<Object> items, Set<Line> taken,
            Function<PageLayout.TableItem, TableGrid> toGrid) {
        List<Object> out = new ArrayList<>(items.size());
        List<Entry> run = new ArrayList<>();
        Allowance allowance = new Allowance();
        // A wrapped value's next line is often its own paragraph block, so the candidate kept
        // line carries across blocks until a table, a taken line or an unkept line ends the run.
        Line kept = null;
        for (Object item : items) {
            if (item instanceof TableGrid) {
                flush(run, out, toGrid, allowance);
                kept = null;
            } else if (item instanceof PageItems.Para p) {
                for (Line l : p.block().para().lines) {
                    if (taken.contains(l)) {
                        kept = null;
                    } else if (valueLine(l)) {
                        run.add(new Entry(l, false));
                        kept = l;
                    } else if (kept != null && continuation(kept, l)) {
                        run.add(new Entry(l, true));
                        kept = l;
                    } else {
                        kept = null;
                    }
                }
            }
            out.add(item);
        }
        flush(run, out, toGrid, allowance);
        return out;
    }

    private static void flush(List<Entry> run, List<Object> out, Function<PageLayout.TableItem, TableGrid> toGrid,
            Allowance allowance) {
        if (run.isEmpty()) {
            return;
        }
        for (PageLayout.TableItem table : tables(run, allowance)) {
            TableGrid grid = toGrid.apply(table);
            if (grid != null) {
                out.add(grid);
            }
        }
        run.clear();
    }

    private static boolean valueLine(Line l) {
        // A dot leader ties a contents entry to its page number, and a contents page is a list,
        // not table data, even when a tab also sets its title apart from its number.
        for (int i = 1; i < l.words.size(); i++) {
            if (l.gaps[i] == Line.LEADER) {
                return false;
            }
        }
        return segments(l).size() >= 2;
    }

    /**
     * A wrapped first value continues on the next line: tight leading, and its first word starts
     * under the first value of the line above, within that value's own span. A title or a lone
     * value printed with ordinary leading, or set under a different column, is not a continuation.
     */
    private static boolean continuation(Line kept, Line l) {
        float pitch = l.baseline - kept.baseline;
        if (pitch <= 0 || pitch > CONTINUATION_PITCH_EM * Math.max(kept.size, l.size)) {
            return false;
        }
        if (l.words.isEmpty() || segments(l).size() != 1) {
            return false;
        }
        for (int i = 1; i < l.words.size(); i++) {
            if (l.gaps[i] == Line.LEADER) {
                return false;
            }
        }
        Segment first = segments(kept).getFirst();
        float x = l.words.getFirst().x;
        return x >= first.x() - CONTINUATION_ALIGN && x <= first.right() + CONTINUATION_ALIGN;
    }

    private static List<Segment> segments(Line l) {
        List<Segment> out = new ArrayList<>();
        List<Word> words = new ArrayList<>();
        for (int i = 0; i < l.words.size(); i++) {
            if (i > 0 && l.gaps[i] == Line.TAB) {
                out.add(new Segment(List.copyOf(words), words.getFirst().x, words.getLast().right));
                words.clear();
            }
            words.add(l.words.get(i));
        }
        if (!words.isEmpty()) {
            out.add(new Segment(List.copyOf(words), words.getFirst().x, words.getLast().right));
        }
        return out;
    }

    /** The run as one page would keep it, with all of {@link #MAX_CELLS} to spend. */
    static List<PageLayout.TableItem> tables(List<Line> lines) {
        List<Entry> entries = new ArrayList<>(lines.size());
        for (Line l : lines) {
            entries.add(new Entry(l, false));
        }
        return tables(entries, new Allowance());
    }

    private static List<PageLayout.TableItem> tables(List<Entry> entries, Allowance allowance) {
        List<Entry> run = new ArrayList<>(entries.size());
        boolean seenValue = false;
        for (Entry e : entries) {
            boolean continuation = e.continuation() && seenValue;
            seenValue |= !continuation;
            run.add(continuation ? e : new Entry(e.line(), false));
        }
        List<PageLayout.TableItem> out = new ArrayList<>();
        split(run, out, allowance);
        return out;
    }

    /** The lines that start a row; continuations ride on the row above them. */
    private static List<Line> valueLines(List<Entry> entries) {
        List<Line> out = new ArrayList<>();
        for (Entry e : entries) {
            if (!e.continuation()) {
                out.add(e.line());
            }
        }
        return out;
    }

    private static void split(List<Entry> entries, List<PageLayout.TableItem> out, Allowance allowance) {
        if (allowance.cells <= 0 || entries.isEmpty()) {
            return;
        }
        Polls.check();
        List<Line> lines = valueLines(entries);
        Columns columns = columns(lines);
        long cells = (long) lines.size() * columns.count();
        if (cells <= allowance.cells) {
            allowance.cells -= cells;
            out.add(table(entries, lines, columns));
        } else if (entries.size() > 1) {
            int mid = entries.size() / 2;
            while (mid < entries.size() && entries.get(mid).continuation()) {
                mid++;
            }
            split(entries.subList(0, mid), out, allowance);
            split(entries.subList(mid, entries.size()), out, allowance);
        } else {
            allowance.cells = 0;
        }
    }

    /**
     * One row per line; segments that overlap horizontally across the run share a column, except
     * that two segments of one line never do.
     */
    private static Columns columns(List<Line> lines) {
        List<List<Segment>> rows = new ArrayList<>();
        List<int[]> order = new ArrayList<>();
        for (Line l : lines) {
            List<Segment> segs = segments(l);
            for (int i = 0; i < segs.size(); i++) {
                order.add(new int[] {rows.size(), i});
            }
            rows.add(segs);
        }
        order.sort(Comparator.comparingDouble(o -> rows.get(o[0]).get(o[1]).x()));
        int[][] columnOf = new int[rows.size()][];
        for (int r = 0; r < rows.size(); r++) {
            columnOf[r] = new int[rows.get(r).size()];
        }
        List<float[]> columns = new ArrayList<>();
        int[] lastColumn = new int[rows.size()];
        Arrays.fill(lastColumn, -1);
        for (int[] o : order) {
            Segment s = rows.get(o[0]).get(o[1]);
            int c = columns.size() - 1;
            if (c >= 0 && s.x() <= columns.get(c)[1] && lastColumn[o[0]] != c) {
                columns.get(c)[1] = Math.max(columns.get(c)[1], s.right());
            } else {
                columns.add(new float[] {s.x(), s.right()});
                c++;
            }
            lastColumn[o[0]] = c;
            columnOf[o[0]][o[1]] = c;
        }
        float[] edges = new float[columns.size() + 1];
        edges[0] = columns.getFirst()[0];
        float right = columns.getFirst()[1];
        for (int c = 1; c < columns.size(); c++) {
            float[] prev = columns.get(c - 1);
            float[] col = columns.get(c);
            float edge = col[0] < prev[1] ? col[0] : (prev[1] + col[0]) / 2f;
            edges[c] = Math.max(edges[c - 1] + 0.1f, edge);
            right = Math.max(right, col[1]);
        }
        edges[columns.size()] = Math.max(edges[columns.size() - 1] + 0.1f, right);
        return new Columns(rows, columnOf, edges);
    }

    private static PageLayout.TableItem table(List<Entry> entries, List<Line> lines, Columns columns) {
        List<List<Segment>> rows = columns.rows();
        float[] edges = columns.edges();
        int width = columns.count();
        float[] rowEdges = new float[lines.size() + 1];
        rowEdges[0] = lines.getFirst().top;
        for (int r = 1; r < lines.size(); r++) {
            rowEdges[r] = Math.max(rowEdges[r - 1] + 0.1f, lines.get(r).top);
        }
        rowEdges[lines.size()] = Math.max(rowEdges[lines.size() - 1] + 0.1f, lines.getLast().bottom);
        int lastValue = -1;
        for (int i = 0; i < entries.size(); i++) {
            if (!entries.get(i).continuation()) {
                lastValue = i;
            } else if (lastValue >= 0) {
                int valueRow = 0;
                for (int k = 0; k <= lastValue; k++) {
                    valueRow += entries.get(k).continuation() ? 0 : 1;
                }
                if (valueRow == lines.size()) {
                    rowEdges[lines.size()] =
                            Math.max(rowEdges[lines.size()], entries.get(i).line().bottom + 0.1f);
                }
            }
        }

        List<List<List<ParaDraft>>> allRows = new ArrayList<>(rows.size());
        for (int r = 0; r < rows.size(); r++) {
            Polls.check(r);
            List<List<ParaDraft>> rowCells = new ArrayList<>(width);
            for (int c = 0; c < width; c++) {
                rowCells.add(new ArrayList<>());
            }
            allRows.add(rowCells);
        }
        int valueRow = -1;
        for (Entry entry : entries) {
            if (!entry.continuation()) {
                valueRow++;
            }
            Line line = entry.line();
            List<Segment> segs = entry.continuation() ? segments(line) : rows.get(valueRow);
            for (int i = 0; i < segs.size(); i++) {
                int c = entry.continuation() ? columns.columnOf()[valueRow][0] : columns.columnOf()[valueRow][i];
                Segment s = segs.get(i);
                ParaDraft para = new ParaDraft(edges[c], edges[c + 1]);
                para.lines.add(new Line(s.words(), new byte[s.words().size()]));
                allRows.get(valueRow).get(c).add(para);
            }
        }

        List<TableDetection.FoundCell> cells = new ArrayList<>();
        List<List<ParaDraft>> paras = new ArrayList<>();
        for (int r = 0; r < rows.size(); r++) {
            List<List<ParaDraft>> rowCells = allRows.get(r);
            for (int c = 0; c < width; c++) {
                cells.add(new TableDetection.FoundCell(r, c, 1, 1, edges[c], rowEdges[r], edges[c + 1],
                        rowEdges[r + 1], false, false, false, false, null, TableDetection.HAlign.GENERAL,
                        TableDetection.VAlign.TOP, ""));
                paras.add(rowCells.get(c));
            }
        }
        TableDetection.Found found = new TableDetection.Found(rows.size(), width, edges, false, 0, 0f, cells,
                edges[0], rowEdges[0], edges[width], rowEdges[rows.size()]);
        return new PageLayout.TableItem(found, paras, rowEdges, 0f);
    }
}
