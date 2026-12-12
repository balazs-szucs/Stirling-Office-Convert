package stirling.software.officeconvert.topdf.docx;

import java.awt.Color;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

import stirling.software.officeconvert.topdf.io.OfficeZip;
import stirling.software.officeconvert.topdf.pdf.Fill;

final class TableFlow {

    static final float DEFAULT_MARGIN = 5.4f;

    private final Ctx ctx;

    private final BlockFlow blocks;

    private final ColumnWidths widths;

    private float rowMark = -1;

    private int depth;

    private int turning;

    private final Map<TableBlock.Cell, Float> alongs = new IdentityHashMap<>();

    private final Map<TableBlock.Cell, Turned> turned = new IdentityHashMap<>();

    private record Turned(float along, Color background, Ctx.PageNumbers numbers, StackLayout.Result result) {
    }

    static final int MAX_TURNED_DEPTH = 8;

    // The shading of the region the table sits in, for cells that have none of their own
    private Color background;

    TableFlow(Ctx ctx, BlockFlow blocks) {
        this.ctx = ctx;
        this.blocks = blocks;
        this.widths = new ColumnWidths(ctx);
    }

    static final class CellBox {
        TableBlock.Cell cell;
        float x;
        float w;
        float marL;
        float marR;
        float marT;
        float marB;
        List<Placed> content = new ArrayList<>();
        float contentH;
        Border top;
        Border bottom;
        Border left;
        Border right;
        // The borders this cell takes where a page break closes or reopens the table
        Border edgeTop;
        Border edgeBottom;
        Color fill;
        String vAlign;
        boolean continuation;
        int rowSpan = 1;
        float spanHeight;
        List<Strip.Anchor> anchors = new ArrayList<>();
        List<Inline.NoteRef> notes = new ArrayList<>();
        int rotation;
    }

    static final class RowBox {
        final List<CellBox> cells = new ArrayList<>();
        float height;
        boolean cantSplit;
        boolean header;
        boolean footer;
        boolean exact;
        float minHeight;
        float borderTop;
        float borderBottom;
        boolean finished;
        // Every cell starts a vertical merge; the row takes its end-of-row mark only if the merges span on
        boolean allStart;
        int index;
        boolean last;
        // Height added so a vertically merged cell above fits its content
        float grown;
    }

    private record Layout(float x, float[] colX, List<RowBox> rows, int headerRows, int footerRows, float spacing,
            TableProps tp) {

        Layout(float x, float[] colX, List<RowBox> rows, int headerRows) {
            this(x, colX, rows, headerRows, 0, 0, null);
        }
    }

    // What a keep-with-next paragraph needs of the table after it: the first row, or only its first lines when the
    // row may break across pages
    float firstRowHeight(TableBlock t, float width) {
        if (t.rows.isEmpty()) {
            return 0;
        }
        // Repeating header rows only start a page with the first row they head
        int heads = 0;
        while (heads < t.rows.size() && Boolean.TRUE.equals(t.rows.get(heads).rp.header)) {
            heads++;
        }
        int count = heads > 0 && heads < t.rows.size() ? heads + 1 : 1;
        Layout l = scoped(() -> layout(t, width, count));
        if (l.rows().isEmpty()) {
            return 0;
        }
        float h = 0;
        for (int k = 0; k < l.rows().size() - 1; k++) {
            h += l.rows().get(k).height;
        }
        return h + leadHeight(l.rows().get(l.rows().size() - 1));
    }

    float height(TableBlock t, float width) {
        float h = 0;
        for (RowBox row : scoped(() -> layout(t, width, t.rows.size())).rows()) {
            h += row.height;
        }
        return h;
    }

    // How many rows from this one on keep with the row after them, as every cell's last paragraph asks
    private static int keptRows(List<RowBox> rows, int from) {
        int k = from;
        while (k + 1 < rows.size() && keepsWithNext(rows.get(k))) {
            k++;
        }
        return k - from;
    }

    private static boolean breaksBefore(RowBox row) {
        for (CellBox cb : row.cells) {
            if (cb.continuation || cb.cell == null) {
                continue;
            }
            List<Block> blocks = cb.cell.blocks;
            return !blocks.isEmpty() && blocks.get(0) instanceof Para p && Boolean.TRUE.equals(p.pp.pageBreakBefore);
        }
        return false;
    }

    private static boolean keepsWithNext(RowBox row) {
        boolean any = false;
        for (CellBox cb : row.cells) {
            if (cb.continuation || cb.cell == null) {
                continue;
            }
            List<Block> blocks = cb.cell.blocks;
            if (blocks.isEmpty() || !(blocks.get(blocks.size() - 1) instanceof Para p)
                    || !Boolean.TRUE.equals(p.pp.keepNext)) {
                return false;
            }
            any = true;
        }
        return any;
    }

    private static float leadHeight(RowBox row) {
        if (row.exact || row.cantSplit || row.header) {
            return row.height;
        }
        float head = 0;
        for (CellBox cb : row.cells) {
            if (cb.content.isEmpty()) {
                continue;
            }
            // The first lines a row may break after, as widow control and keep rules allow
            int k = 1;
            while (k < cb.content.size()
                    && RowSplitter.keepSafe(cb.content, RowSplitter.widowSafe(cb.content, k)) != k) {
                k++;
            }
            Placed p = cb.content.get(k - 1);
            head = Math.max(head, cb.marT + p.y + p.strip.height);
        }
        return Math.min(row.height, head + row.borderTop);
    }

    void place(TableBlock t, Region r) {
        if (t.rows.isEmpty()) {
            return;
        }
        Color outer = background;
        background = r.background;
        try {
            scoped(() -> {
                place(t, r, layout(t, r.width(), Integer.MAX_VALUE));
                return null;
            });
        } finally {
            background = outer;
        }
    }

    private <T> T scoped(Supplier<T> work) {
        depth++;
        try {
            return work.get();
        } finally {
            if (--depth == 0) {
                alongs.clear();
                turned.clear();
            }
        }
    }

    private void place(TableBlock t, Region r, Layout l) {
        if (t.tp.floating != null && r instanceof PageFlow pf) {
            floating(t, l, pf);
            return;
        }
        if (r.paginated() && !r.atTop() && breaksBefore(t)) {
            r.newFrame(true, true);
        }
        l = repeatable(l, r);
        if (r.paginated()) {
            dodgeFloats(l, r);
        }
        flow(l, r, 0, false, false);
    }

    // Word repeats header rows only when they fit on a page with the first line of the row they head
    private static Layout repeatable(Layout l, Region r) {
        if (l.headerRows() == 0 || !r.paginated()) {
            return l;
        }
        float need = leadHeight(l.rows().get(l.headerRows()));
        for (int k = 0; k < l.headerRows(); k++) {
            need += l.rows().get(k).height;
        }
        if (need <= r.frameHeight() + 0.01f) {
            return l;
        }
        for (int k = 0; k < l.headerRows(); k++) {
            l.rows().get(k).header = false;
        }
        // They still start the table on a fresh page, where they then break like any rows
        if (!r.atTop()) {
            r.newFrame(false, false);
        }
        return new Layout(l.x(), l.colX(), l.rows(), 0, l.footerRows(), l.spacing(), l.tp());
    }

    // A page break before the first paragraph of the first cell moves the whole table, as Word does
    private static boolean breaksBefore(TableBlock t) {
        List<TableBlock.Cell> cells = t.rows.get(0).cells;
        return !cells.isEmpty() && !cells.get(0).blocks.isEmpty() && cells.get(0).blocks.get(0) instanceof Para p
                && Boolean.TRUE.equals(p.pp.pageBreakBefore);
    }

    // Rows taller than the space left are split line by line and continue on the next frames, as Word does
    private void flow(Layout l, Region r, int from, boolean placedBefore, boolean opens) {
        List<RowBox> headers = new ArrayList<>(l.rows().subList(0, l.headerRows()));
        List<RowBox> footers = new ArrayList<>(l.rows().subList(l.rows().size() - l.footerRows(), l.rows().size()));
        float footerH = 0;
        for (RowBox f : footers) {
            footerH += f.height;
        }
        int bodyEnd = l.rows().size() - footers.size();
        if (!footers.isEmpty() && r.paginated() && footerH >= r.frameHeight()) {
            // Page-tall footer stands once only.
            footers.clear();
            footerH = 0;
            bodyEnd = l.rows().size();
        }
        boolean placedAny = placedBefore;
        boolean edges = r.paginated() && l.spacing() <= 0;
        if (from == 0 && !placedBefore && r.paginated() && !r.atTop() && !headers.isEmpty()
                && headers.size() < l.rows().size()) {
            // Word never leaves repeating header rows at a page bottom without the first row they head
            float need = leadHeight(l.rows().get(headers.size()));
            for (RowBox h : headers) {
                need += h.height;
            }
            if (!footers.isEmpty() && l.rows().size() > headers.size() + footers.size() + 1) {
                need += footerH;
            }
            float left = r.left() + l.x();
            if (r.y + need > r.rowLimit(r.y, left, left + l.colX()[l.colX().length - 1]) + 0.01f) {
                r.newFrame(false, false);
            }
        }
        Strip lastStrip = null;
        RowBox lastRow = null;
        boolean opening = opens;
        for (int i = from; i < bodyEnd; i++) {
            RowBox row = l.rows().get(i);
            RowBox current = row;
            int guard = 0;
            float tableLeft = r.left() + l.x();
            float tableRight = tableLeft + l.colX()[l.colX().length - 1];
            if (r.paginated() && !r.atTop() && i >= l.headerRows() && keptRows(l.rows(), i) > 0) {
                // Rows whose paragraphs all keep with the next go to the next page with the row they keep with
                int kept = keptRows(l.rows(), i);
                float need = leadHeight(l.rows().get(i + kept));
                for (int k = i; k < i + kept; k++) {
                    need += l.rows().get(k).height;
                }
                if (need <= r.frameHeight() && r.y + need > r.rowLimit(r.y, tableLeft, tableRight) + 0.01f) {
                    close(lastStrip, lastRow, l, edges);
                    if (placedAny) {
                        placeFooters(footers, l, r);
                    }
                    r.newFrame(false, false);
                    opening = edges;
                    if (placedAny) {
                        for (RowBox h : headers) {
                            placeRow(h, l, r);
                            opening = false;
                        }
                    }
                    lastStrip = null;
                }
            }
            if (r.paginated() && !r.atTop() && (placedAny || i == 0) && i >= l.headerRows() && breaksBefore(row)) {
                close(lastStrip, lastRow, l, edges);
                if (placedAny) {
                    placeFooters(footers, l, r);
                }
                r.newFrame(true, false);
                opening = edges;
                for (RowBox h : headers) {
                    placeRow(h, l, r);
                    opening = false;
                }
                lastStrip = null;
            }
            boolean fresh = r.atTop();
            while (current != null && guard++ < 10_000) {
                if (opening) {
                    current = RowSplitter.edged(current, true, false);
                    opening = false;
                }
                if (r.paginated()) {
                    r.y = r.clearRow(r.y, current.height, tableLeft, tableRight);
                }
                float limit = r.rowLimit(r.y, tableLeft, tableRight);
                if (!footers.isEmpty() && r.paginated()) {
                    // Leave room for the footer.
                    float remaining = current.height;
                    for (int k = i + 1; k < l.rows().size(); k++) {
                        remaining += l.rows().get(k).height;
                    }
                    if (remaining > limit - r.y + 0.01f) {
                        limit -= footerH;
                    }
                }
                if (r.paginated() && r.y + current.height <= limit + 0.01f) {
                    carryMerged(l.rows(), i, current, r.y, limit);
                }
                // A row that ends the page must hold the table's bottom border too
                float closing = edges && !current.last ? RowSplitter.edged(current, false, true).height
                        : current.height;
                boolean room = r.y + current.height <= limit + 0.01f
                        && (closing <= current.height || r.y + closing <= limit + 0.01f);
                if (!r.paginated() || room && notesFit(current, r.y, r)) {
                    lastStrip = placeRow(current, l, r);
                    lastRow = current;
                    placedAny = true;
                    current = null;
                    continue;
                }
                boolean top = fresh || r.atTop();
                // A row whose set minimum height is more than the space left moves whole, as Word keeps it
                boolean tall = current.minHeight > limit - r.y + 0.01f;
                boolean splittable = !current.exact
                        && (top ? !current.header : !current.cantSplit && !current.header && !tall);
                RowBox[] parts = splittable ? splitWithNotes(current, limit - r.y, r, !top) : null;
                if (parts == null) {
                    if (top) {
                        lastStrip = placeRow(current, l, r);
                        lastRow = current;
                        placedAny = true;
                        current = null;
                        continue;
                    }
                    close(lastStrip, lastRow, l, edges);
                    if (placedAny) {
                        placeFooters(footers, l, r);
                    }
                    r.newFrame(false, false);
                    lastStrip = null;
                    fresh = true;
                    opening = edges;
                    if (placedAny && i >= l.headerRows()) {
                        for (RowBox h : headers) {
                            placeRow(h, l, r);
                            opening = false;
                        }
                    }
                    continue;
                }
                placeRow(edges ? RowSplitter.edged(parts[0], false, true) : parts[0], l, r);
                placedAny = true;
                placeFooters(footers, l, r);
                current = parts[1];
                spanOn(current, row, i, l.rows());
                r.newFrame(false, false);
                lastStrip = null;
                fresh = true;
                opening = edges;
                if (i >= l.headerRows()) {
                    for (RowBox h : headers) {
                        if (h != row) {
                            placeRow(h, l, r);
                            opening = false;
                        }
                    }
                }
            }
        }
        if (!footers.isEmpty() && from <= bodyEnd) {
            float tableLeft = r.left() + l.x();
            float tableRight = tableLeft + l.colX()[l.colX().length - 1];
            if (r.paginated() && !r.atTop()
                    && r.y + footerH > r.rowLimit(r.y, tableLeft, tableRight) + 0.01f) {
                r.newFrame(false, false);
                for (RowBox h : headers) {
                    placeRow(h, l, r);
                }
            }
            placeFooters(footers, l, r);
        }
        r.lastPara = null;
        r.lastAfter = 0;
        r.lastBoxed = true;
    }

    // Footer rows end every fragment.
    private void placeFooters(List<RowBox> footers, Layout l, Region r) {
        for (RowBox f : footers) {
            placeRow(f, l, r);
        }
    }

    // The row left last on a page before the table goes on takes the table's bottom border
    private void close(Strip placed, RowBox row, Layout l, boolean edges) {
        if (!edges || placed == null || row == null || row.last || row.header) {
            return;
        }
        Strip s = render(RowSplitter.edged(row, false, true), l);
        placed.ops.clear();
        placed.ops.addAll(s.ops);
        placed.height = s.height;
    }

    // A merged cell whose rows go on past the page shows what fits beside the rows on this page; the rest of its
    // content moves to its first row on the next page, all of it when not even its first line fits here
    private static void carryMerged(List<RowBox> rows, int index, RowBox row, float top, float limit) {
        boolean reset = false;
        List<CellBox> carried = new ArrayList<>();
        List<Integer> starts = new ArrayList<>();
        for (CellBox cb : row.cells) {
            int span = cb.rowSpan;
            if (span <= 1 || cb.continuation || cb.cell == null || index + span > rows.size()) {
                continue;
            }
            RowBox lastRow = rows.get(index + span - 1);
            float y = top + row.height;
            int m = 1;
            while (m < span) {
                float h = rows.get(index + m).height - (m == span - 1 ? lastRow.grown : 0);
                if (y + h > limit + 0.01f) {
                    break;
                }
                y += h;
                m++;
            }
            if (m >= span) {
                // Only the height the merged content adds to its last row runs past the page: that row carries it
                if (y + lastRow.grown <= limit + 0.01f || span < 2) {
                    continue;
                }
                m = span - 1;
                y -= rows.get(index + m).height - lastRow.grown;
            }
            float room = y - top - cb.marT - cb.marB - row.borderTop;
            int k = 0;
            while (k < cb.content.size() && cb.content.get(k).y + cb.content.get(k).strip.height <= room + 0.01f) {
                k++;
            }
            k = cb.rotation != 0 ? cb.content.size() : RowSplitter.widowSafe(cb.content, k);
            CellBox next = TableBorders.at(rows.get(index + m), cb.cell.col);
            if (next == null || !next.continuation) {
                continue;
            }
            float shift = k == 0 ? 0 : k < cb.content.size() ? cb.content.get(k).y : cb.contentH;
            boolean split = k > 0 && k < cb.content.size();
            CellBox carry = RowSplitter.copy(cb);
            carry.continuation = false;
            carry.rotation = 0;
            carry.top = null;
            carry.vAlign = split ? "top" : cb.vAlign;
            carry.rowSpan = span - m;
            for (int j = k; j < cb.content.size(); j++) {
                Placed p = cb.content.get(j);
                carry.content.add(new Placed(p.strip, p.x, p.y - shift, 0, 0, p.gap));
            }
            carry.contentH = Math.max(RowSplitter.contentHeight(carry.content), cb.contentH - shift);
            carry.anchors.clear();
            cb.content = new ArrayList<>(cb.content.subList(0, k));
            cb.contentH = RowSplitter.contentHeight(cb.content);
            cb.rowSpan = m;
            cb.vAlign = split ? "top" : cb.vAlign;
            CellBox end = TableBorders.at(rows.get(index + m - 1), cb.cell.col);
            cb.bottom = end == null ? null : end.bottom;
            cb.spanHeight = y - top;
            RowBox first = rows.get(index + m);
            first.cells.set(first.cells.indexOf(next), carry);
            if (!reset) {
                lastRow.height -= lastRow.grown;
                lastRow.grown = 0;
                reset = true;
            }
            float need = carry.contentH + carry.marT + carry.marB + first.borderTop + first.borderBottom;
            float have = first.height + below(rows, index + m, span - m);
            if (need > have && !lastRow.exact) {
                lastRow.height += need - have;
                lastRow.grown += need - have;
            }
            carried.add(carry);
            starts.add(index + m);
        }
        for (int c = 0; c < carried.size(); c++) {
            CellBox carry = carried.get(c);
            carry.spanHeight = rows.get(starts.get(c)).height + below(rows, starts.get(c), carry.rowSpan);
        }
    }

    // The rest of a vertically merged cell runs on over the rows it spans, not only over the rest of its first row
    private static void spanOn(RowBox rest, RowBox original, int index, List<RowBox> rows) {
        int n = Math.min(rest.cells.size(), original.cells.size());
        float others = 0;
        boolean any = false;
        for (int c = 0; c < n; c++) {
            CellBox b = rest.cells.get(c);
            int span = original.cells.get(c).rowSpan;
            if (span > 1 && index + span <= rows.size()) {
                any = true;
                RowBox lastRow = rows.get(index + span - 1);
                lastRow.height -= lastRow.grown;
                lastRow.grown = 0;
            } else {
                others = Math.max(others, b.contentH + b.marT + b.marB + rest.borderTop + rest.borderBottom);
            }
        }
        if (!any) {
            return;
        }
        rest.height = others;
        for (int c = 0; c < n; c++) {
            CellBox b = rest.cells.get(c);
            int span = original.cells.get(c).rowSpan;
            if (span <= 1 || index + span > rows.size()) {
                continue;
            }
            float need = b.contentH + b.marT + b.marB + rest.borderTop + rest.borderBottom;
            float have = rest.height + below(rows, index, span);
            RowBox lastRow = rows.get(index + span - 1);
            if (need > have && !lastRow.exact) {
                lastRow.height += need - have;
                lastRow.grown += need - have;
            } else if (need > have) {
                rest.height += need - have;
            }
        }
        for (int c = 0; c < n; c++) {
            CellBox b = rest.cells.get(c);
            int span = original.cells.get(c).rowSpan;
            if (span > 1 && index + span <= rows.size()) {
                b.rowSpan = span;
                b.spanHeight = rest.height + below(rows, index, span);
            }
        }
    }

    private static float below(List<RowBox> rows, int index, int span) {
        float h = 0;
        for (int k = 1; k < span; k++) {
            h += rows.get(index + k).height;
        }
        return h;
    }

    // The footnotes referenced in a row, or in the part of it left on this page, must fit on the same page
    private static boolean notesFit(RowBox row, float top, Region r) {
        List<Inline.NoteRef> refs = new ArrayList<>();
        for (CellBox cb : row.cells) {
            for (Placed p : cb.content) {
                if (p.strip.notes != null) {
                    refs.addAll(p.strip.notes);
                }
            }
        }
        return refs.isEmpty() || r.notesFit(refs, top + row.height);
    }

    private RowBox[] straddling(RowBox row, float avail) {
        if (row.exact || row.cantSplit || row.header || row.minHeight > avail + 0.01f) {
            return null;
        }
        for (CellBox cb : row.cells) {
            if (cb.rowSpan > 1 || !cb.notes.isEmpty()) {
                return null;
            }
        }
        return RowSplitter.split(row, avail, true);
    }

    private RowBox[] splitWithNotes(RowBox row, float avail, Region r, boolean keeps) {
        float room = avail;
        for (int tries = 0; tries < 60 && room >= 12; tries++) {
            RowBox[] parts = RowSplitter.split(row, room, keeps);
            if (parts == null || notesFit(parts[0], r.y, r)) {
                return parts;
            }
            room -= 6;
        }
        return null;
    }

    private static void dodgeFloats(Layout l, Region r) {
        float left = r.left() + l.x();
        float right = left + l.colX()[l.colX().length - 1];
        for (int guard = 0; guard < 8; guard++) {
            float h = 0;
            for (RowBox row : l.rows()) {
                if (h > 0 && r.y + h + row.height > r.limit()) {
                    break;
                }
                h += row.height;
            }
            float y = r.clearBox(r.y, h, left, right);
            if (y <= r.y + 0.01f) {
                return;
            }
            r.y = y;
        }
    }

    private void floating(TableBlock t, Layout l, PageFlow pf) {
        XEl f = t.tp.floating;
        float width = l.colX()[l.colX().length - 1];
        float height = 0;
        for (RowBox row : l.rows()) {
            height += row.height;
        }
        float[] at = position(f, l, pf, width, height);
        if (!"text".equals(f.attr("vertAnchor")) && !pf.atTop()
                && pf.overlapsPlaced(new java.awt.geom.Rectangle2D.Float(at[0], at[1], width, height))) {
            pf.newFrame(true, false);
            at = position(f, l, pf, width, height);
        }
        place(f, l, pf, at[0], at[1], width);
    }

    private static float[] position(XEl f, Layout l, PageFlow pf, float width, float height) {
        String horz = f.attr("horzAnchor");
        // Without a vertical anchor Word measures a floating table from the top margin
        String vert = f.attr("vertAnchor", "margin");
        float[] origin = pf.floatingOrigin(horz, vert);
        SectionProps s = pf.section();
        float areaW = "page".equals(horz) ? s.pageW : "margin".equals(horz) ? s.textWidth() : pf.width();
        float areaH = "page".equals(vert) ? s.pageH : s.pageH - s.top - s.bottom;
        float x = origin[0];
        String xs = f.attr("tblpXSpec");
        if (xs != null) {
            x += switch (xs) {
                case "center" -> (areaW - width) / 2;
                case "right", "outside" -> areaW - width;
                default -> 0;
            };
        } else {
            x += Ooxml.twips(f.attr("tblpX"), 0) + l.x();
        }
        float y = origin[1];
        String ys = f.attr("tblpYSpec");
        if (ys != null && !"inline".equals(ys)) {
            y += switch (ys) {
                case "center" -> (areaH - height) / 2;
                case "bottom", "outside" -> areaH - height;
                default -> 0;
            };
        } else {
            y += Ooxml.twips(f.attr("tblpY"), 0);
        }
        return new float[] {x, y};
    }

    private void place(XEl f, Layout l, PageFlow pf, float x, float y, float width) {
        float at = y;
        int fit = 0;
        float fitted = 0;
        boolean flows = at < pf.limit();
        while (fit < l.rows().size() && (!flows || at + fitted + l.rows().get(fit).height <= pf.limit() + 0.01f)) {
            fitted += l.rows().get(fit).height;
            fit++;
        }
        RowBox[] parts = flows && fit > l.headerRows() && fit < l.rows().size()
                ? straddling(l.rows().get(fit), pf.limit() - at - fitted) : null;
        if (fit < l.rows().size() && fit <= l.headerRows() && parts == null) {
            fit = 0;
            fitted = 0;
        }
        boolean edges = l.spacing() <= 0 && fit < l.rows().size();
        for (int k = 0; k < fit; k++) {
            RowBox row = l.rows().get(k);
            RowBox shown = edges && k == fit - 1 && parts == null ? RowSplitter.edged(row, false, true) : row;
            pf.placeFixed(render(shown, l), x, at);
            at += row.height;
        }
        List<RowBox> rows = l.rows();
        if (parts != null) {
            pf.placeFixed(render(edges ? RowSplitter.edged(parts[0], false, true) : parts[0], l), x, at);
            at += parts[0].height;
            fitted += parts[0].height;
            rows = new ArrayList<>(rows);
            parts[1].index = rows.get(fit).index;
            parts[1].last = rows.get(fit).last;
            rows.set(fit, parts[1]);
        }
        float lft = Ooxml.twips(f.attr("leftFromText"), 0);
        float rgt = Ooxml.twips(f.attr("rightFromText"), 0);
        float top = Ooxml.twips(f.attr("topFromText"), 0);
        float bot = Ooxml.twips(f.attr("bottomFromText"), 0);
        if (fit > 0 || parts != null) {
            pf.exclude(new java.awt.geom.Rectangle2D.Float(x - lft, y - top, width + lft + rgt, fitted + top + bot));
        }
        if (fit == l.rows().size()) {
            return;
        }
        if (fit > 0 || parts != null || !pf.atTop()) {
            pf.newFrame(true, false);
        } else {
            pf.y = Math.max(pf.y, at);
        }
        Layout rest = new Layout(x - pf.left(), l.colX(), rows, l.headerRows(), l.footerRows(), l.spacing(), l.tp());
        if (fit > 0 || parts != null) {
            for (int k = 0; k < l.headerRows(); k++) {
                placeRow(l.rows().get(k), rest, pf);
            }
        }
        boolean placed = fit > 0 || parts != null;
        flow(rest, pf, fit, placed, edges && placed && l.headerRows() == 0);
        if (!"text".equals(f.attr("vertAnchor"))) {
            // The rows that run on stay floating: text goes on from the top of the table's last page, around them
            float from = pf.frameTop();
            pf.exclude(new java.awt.geom.Rectangle2D.Float(x - lft, from, width + lft + rgt, pf.y - from + bot));
            pf.y = from;
            return;
        }
        pf.y += bot;
    }

    private Strip placeRow(RowBox row, Layout l, Region r) {
        Strip s = render(row, l);
        if (!r.paginated()) {
            s.splitter = splitter(row, l);
        }
        r.place(s, r.left() + l.x(), r.y, 0);
        List<Inline.NoteRef> notes = s.notes;
        if (notes != null && !notes.isEmpty()) {
            r.addNotes(notes, 0);
        }
        r.y += row.height;
        return s;
    }

    private Function<Float, Strip[]> splitter(RowBox row, Layout l) {
        if (row.exact || row.cantSplit || row.header) {
            return null;
        }
        return avail -> {
            RowBox[] parts = RowSplitter.split(row, avail, false);
            if (parts == null) {
                return null;
            }
            boolean edges = l.spacing() <= 0;
            Strip first = render(edges ? RowSplitter.edged(parts[0], false, true) : parts[0], l);
            RowBox next = edges ? RowSplitter.edged(parts[1], true, false) : parts[1];
            Strip rest = render(next, l);
            rest.splitter = splitter(next, l);
            return new Strip[] {first, rest};
        };
    }

    private Layout layout(TableBlock t, float avail, int maxRows) {
        TableProps tp = t.tp;
        ColumnWidths.Columns columns = widths.layout(t, avail);
        float[] grid = columns.grid();
        float sum = columns.sum();
        float[] colX = new float[grid.length + 1];
        for (int i = 0; i < grid.length; i++) {
            colX[i + 1] = colX[i] + grid[i];
        }
        float x = tp.ind == null ? 0 : tp.ind;
        String jc = tp.jc == null ? "left" : tp.jc;
        boolean bidi = Boolean.TRUE.equals(tp.bidiVisual);
        if (jc.equals("center")) {
            x = (avail - sum) / 2;
        } else if (jc.equals("right") || jc.equals("end")) {
            x = bidi ? 0 : avail - sum;
        } else if (bidi) {
            x = avail - sum - x;
        }
        boolean leftAligned = !jc.equals("center") && !jc.equals("right") && !jc.equals("end");
        if (leftAligned && ctx.settings.compatibilityMode < 15 && !t.rows.isEmpty()
                && !t.rows.get(0).cells.isEmpty()) {
            CellProps first = t.rows.get(0).cells.get(0).cp;
            float ml = first.marLeft != null ? first.marLeft : tp.marLeft != null ? tp.marLeft : DEFAULT_MARGIN;
            x -= ml;
        }
        List<RowBox> rows = new ArrayList<>();
        int headerRows = 0;
        boolean headersOpen = true;
        int count = Math.min(maxRows, t.rows.size());
        for (int ri = 0; ri < count; ri++) {
            TableBlock.Row row = t.rows.get(ri);
            if (Boolean.TRUE.equals(row.rp.hidden)) {
                rows.add(new RowBox());
                continue;
            }
            OfficeZip.checkpoint();
            RowBox rb = rowBox(t, row, ri, colX, grid.length);
            rows.add(rb);
            rb.footer = Boolean.TRUE.equals(row.rp.footer);
            if (headersOpen && Boolean.TRUE.equals(row.rp.header)) {
                headerRows++;
                rb.header = true;
            } else {
                headersOpen = false;
            }
        }
        TableBorders.mergeVertical(t, rows, count, rowMark());
        for (RowBox rb : rows) {
            TableBorders.finishHeight(rb);
        }
        float spacing = tp.cellSpacing == null ? 0 : Math.max(0, tp.cellSpacing);
        for (int i = 0; i < rows.size(); i++) {
            RowBox rb = rows.get(i);
            rb.index = i;
            rb.last = i == rows.size() - 1;
            if (spacing > 0 && !rb.exact && !rb.cells.isEmpty()) {
                rb.height += 2 * spacing;
            }
            for (CellBox cb : rb.cells) {
                if (bidi) {
                    cb.x = sum - cb.x - cb.w;
                    Border left = cb.left;
                    cb.left = cb.right;
                    cb.right = left;
                }
                if (spacing > 0) {
                    cb.x += spacing;
                    cb.w = Math.max(0, cb.w - 2 * spacing);
                    cb.spanHeight = cb.spanHeight > 0 ? cb.spanHeight + 2 * spacing * cb.rowSpan : 0;
                    cb.top = cb.cell.cp.top != null ? cb.cell.cp.top : tp.insideH;
                    cb.bottom = cb.cell.cp.bottom != null ? cb.cell.cp.bottom : tp.insideH;
                    cb.left = cb.cell.cp.left != null ? cb.cell.cp.left : tp.insideV;
                    cb.right = cb.cell.cp.right != null ? cb.cell.cp.right : tp.insideV;
                }
            }
        }
        if (spacing <= 0) {
            TableBorders.shareBorders(rows);
        }
        if (headerRows == rows.size()) {
            headerRows = 0;
            for (RowBox rb : rows) {
                rb.header = false;
            }
        }
        int footerRows = 0;
        while (footerRows < rows.size() && rows.get(rows.size() - 1 - footerRows).footer) {
            footerRows++;
        }
        if (footerRows == rows.size()) {
            footerRows = 0;
            for (RowBox rb : rows) {
                rb.footer = false;
            }
        }
        return new Layout(x, colX, rows, headerRows, footerRows, spacing, tp);
    }

    private RowBox rowBox(TableBlock t, TableBlock.Row row, int ri, float[] colX, int ncols) {
        TableProps tp = t.tp;
        if (row.exceptions != null) {
            tp = tp.copy();
            tp.mergeFrom(row.exceptions);
        }
        RowBox rb = new RowBox();
        rb.cantSplit = Boolean.TRUE.equals(row.rp.cantSplit);
        float h = row.rp.height == null ? 0 : row.rp.height;
        rb.exact = "exact".equals(row.rp.hRule) && h > 0;
        rb.minHeight = h;
        int last = t.rows.size() - 1;
        for (TableBlock.Cell cell : row.cells) {
            int c0 = Math.min(cell.col, ncols);
            int c1 = Math.min(cell.col + cell.span, ncols);
            CellBox cb = new CellBox();
            cb.cell = cell;
            cb.x = colX[c0];
            cb.w = Math.max(0, colX[c1] - colX[c0]);
            CellProps cp = cell.cp;
            cb.marL = pick(cp.marLeft, tp.marLeft, DEFAULT_MARGIN);
            cb.marR = pick(cp.marRight, tp.marRight, DEFAULT_MARGIN);
            cb.marT = pick(cp.marTop, tp.marTop, 0);
            cb.marB = pick(cp.marBottom, tp.marBottom, 0);
            cb.top = cp.top != null ? cp.top : ri == 0 ? tp.top : tp.insideH;
            cb.bottom = cp.bottom != null ? cp.bottom : ri == last ? tp.bottom : tp.insideH;
            cb.left = cp.left != null ? cp.left : c0 == 0 ? tp.left : tp.insideV;
            cb.right = cp.right != null ? cp.right : c1 >= ncols ? tp.right : tp.insideV;
            cb.edgeTop = cp.top != null ? cp.top : tp.top;
            cb.edgeBottom = cp.bottom != null ? cp.bottom : tp.bottom;
            if (ctx.settings.compatibilityMode >= 15) {
                // Word 2013 layout moves cell content right by half the left border, keeping its width
                float shift = TableBorders.half(cb.left);
                cb.marL += shift;
                cb.marR -= shift;
            }
            cb.fill = cp.shadingColor() != null ? cp.shadingColor() : cp.shading == null ? tp.shading : null;
            cb.vAlign = cp.vAlign == null ? "top" : cp.vAlign;
            cb.continuation = "continue".equals(cp.vMerge);
            cb.rotation = rotation(cp.textDirection);
            if (!cb.continuation && cb.rotation != 0) {
                cb.contentH = alongLength(cell, h, cb.marT + cb.marB, rb.exact);
            } else if (!cb.continuation) {
                float inner = Math.max(1, cb.w - cb.marL - cb.marR);
                StackLayout region = StackLayout.cell(inner, ctx);
                region.background = cb.fill != null ? cb.fill : background;
                blocks.place(cell.blocks, region);
                StackLayout.Result res = region.result();
                cb.content = res.placed();
                cb.contentH = res.height();
                cb.anchors.addAll(res.anchors());
                cb.notes.addAll(res.notes());
            }
            rb.cells.add(cb);
        }
        // Word gives every cell of a row the largest top and bottom cell margin in it
        float rowMarT = 0;
        float rowMarB = 0;
        for (CellBox cb : rb.cells) {
            rowMarT = Math.max(rowMarT, cb.marT);
            rowMarB = Math.max(rowMarB, cb.marB);
        }
        boolean cellMarT = false;
        boolean cellMarB = false;
        for (CellBox cb : rb.cells) {
            cb.marT = rowMarT;
            cb.marB = rowMarB;
            cellMarT |= cb.cell.cp.marTop != null;
            cellMarB |= cb.cell.cp.marBottom != null;
        }
        // Word adds the top and bottom cell margins to an at-least row height, and to an exact one those set on a cell
        if (h > 0) {
            rb.minHeight = h + (cellMarT || !rb.exact ? rowMarT : 0) + (cellMarB || !rb.exact ? rowMarB : 0);
        }
        float height = 0;
        for (CellBox cb : rb.cells) {
            if (!cb.continuation && ParaProps.visible(cb.top)) {
                rb.borderTop = Math.max(rb.borderTop, cb.top.total());
            }
            if (ri == last && ParaProps.visible(cb.bottom)) {
                rb.borderBottom = Math.max(rb.borderBottom, cb.bottom.total());
            }
        }
        int starts = 0;
        int continues = 0;
        for (CellBox cb : rb.cells) {
            if (cb.continuation) {
                continues++;
            } else if ("restart".equals(cb.cell.cp.vMerge)) {
                starts++;
            } else {
                height = Math.max(height, TableBorders.sizing(cb) + cb.marT + cb.marB);
            }
        }
        // A row whose cells all start, or all continue, vertical merges is as tall as its end-of-row mark, an empty
        // Normal paragraph
        int n = rb.cells.size();
        if (n > 0 && continues == n) {
            height = Math.max(height, rowMark());
        }
        rb.allStart = n > 0 && starts == n;
        rb.height = height;
        return rb;
    }

    private float rowMark() {
        if (rowMark < 0) {
            Styles st = ctx.pkg.styles;
            String id = st.defaultParagraphStyle();
            ParaProps pp = new ParaProps();
            pp.mergeFrom(st.defaultPara);
            pp.mergeFrom(st.paragraph(id));
            pp.styleId = id;
            RunProps rp = st.defaultRun.copy();
            rp.mergeFrom(st.paragraphRun(id));
            rp.styleId = null;
            StackLayout region = StackLayout.cell(MAX_ALONG, ctx);
            blocks.place(List.of(new Para(pp, rp, List.of(), id, null, null, null)), region);
            rowMark = region.result().height();
        }
        return rowMark;
    }

    private static int rotation(String direction) {
        if (direction == null) {
            return 0;
        }
        return switch (direction) {
            case "btLr" -> -1;
            case "tbRl", "tbRlV", "tbLrV", "rl", "rlV" -> 1;
            default -> 0;
        };
    }

    // Rotated cell text runs along the row: an auto row grows only to its longest word, then the text wraps
    private float alongLength(TableBlock.Cell cell, float rowHeight, float margins, boolean exact) {
        float set = Math.max(0, rowHeight - margins);
        if (exact) {
            return set;
        }
        Float known = alongs.get(cell);
        if (known != null) {
            return Math.max(set, known);
        }
        if (turning >= MAX_TURNED_DEPTH) {
            return set;
        }
        StackLayout region = StackLayout.cell(MAX_ALONG, ctx);
        turning++;
        try {
            blocks.place(cell.blocks, region);
        } finally {
            turning--;
        }
        float natural = Math.min(MAX_ALONG, longestWord(region.result().ops()));
        alongs.put(cell, natural);
        return Math.max(set, natural);
    }

    static float longestWord(List<Op> ops) {
        float max = 0;
        for (Op op : ops) {
            float w = switch (op) {
                case Op.Text t -> {
                    float m = 0;
                    for (String word : t.text().split(" ")) {
                        m = Math.max(m, t.style().width(word));
                    }
                    yield m;
                }
                case Op.Glyphs g -> g.run().width(g.style().size());
                case Op.Group g when g.transform() == null -> longestWord(g.ops());
                case Op.Chart c -> longestWord(c.ops());
                case Op.Image i -> i.w();
                default -> 0;
            };
            max = Math.max(max, w);
        }
        return max;
    }

    private static final float MAX_ALONG = 648;

    private static float pick(Float a, Float b, float fallback) {
        return a != null ? a : b != null ? b : fallback;
    }

    // Cells with spacing are separate boxes inside the table's own outline, as Word draws them
    private void spaced(RowBox row, Layout l, Strip s, float sp) {
        float total = l.colX()[l.colX().length - 1];
        for (CellBox cb : row.cells) {
            if (cb.continuation) {
                continue;
            }
            float h = (cb.rowSpan > 1 ? cb.spanHeight : row.height) - 2 * sp;
            if (cb.fill != null && cb.w > 0 && h > 0) {
                s.ops.add(new Op.Rect(cb.x, sp, cb.w, h, Fill.solid(cb.fill), null));
            }
            List<Op> content = new ArrayList<>();
            for (Placed p : cb.content) {
                if (!p.strip.ops.isEmpty()) {
                    content.add(new Op.Group(p.x, p.y, null, null, p.strip.ops));
                }
                if (p.strip.notes != null) {
                    for (Inline.NoteRef n : p.strip.notes) {
                        s.note(n);
                    }
                }
            }
            float dy = sp + cb.marT + (ParaProps.visible(cb.top) ? cb.top.total() : 0);
            float free = h - cb.marT - cb.marB - cb.contentH;
            if (free > 0) {
                dy += "center".equals(cb.vAlign) ? free / 2 : "bottom".equals(cb.vAlign) ? free : 0;
            }
            if (!content.isEmpty()) {
                s.ops.add(new Op.Group(cb.x + cb.marL, dy, null, null, content));
            }
            float y0 = sp;
            float y1 = sp + h;
            if (ParaProps.visible(cb.top)) {
                ParaFlow.border(s.ops, cb.top, cb.x, y0 + cb.top.total() / 2, cb.x + cb.w, y0 + cb.top.total() / 2,
                        true);
            }
            if (ParaProps.visible(cb.bottom)) {
                ParaFlow.border(s.ops, cb.bottom, cb.x, y1 - cb.bottom.total() / 2, cb.x + cb.w,
                        y1 - cb.bottom.total() / 2, false);
            }
            if (ParaProps.visible(cb.left)) {
                ParaFlow.border(s.ops, cb.left, cb.x + cb.left.total() / 2, y0, cb.x + cb.left.total() / 2, y1,
                        true);
            }
            if (ParaProps.visible(cb.right)) {
                ParaFlow.border(s.ops, cb.right, cb.x + cb.w - cb.right.total() / 2, y0,
                        cb.x + cb.w - cb.right.total() / 2, y1, false);
            }
        }
        TableProps tp = l.tp();
        if (ParaProps.visible(tp.left)) {
            ParaFlow.border(s.ops, tp.left, tp.left.total() / 2, 0, tp.left.total() / 2, row.height, true);
        }
        if (ParaProps.visible(tp.right)) {
            ParaFlow.border(s.ops, tp.right, total - tp.right.total() / 2, 0, total - tp.right.total() / 2, row.height,
                    false);
        }
        if (row.index == 0 && ParaProps.visible(tp.top)) {
            ParaFlow.border(s.ops, tp.top, 0, tp.top.total() / 2, total, tp.top.total() / 2, true);
        }
        if (row.last && ParaProps.visible(tp.bottom)) {
            ParaFlow.border(s.ops, tp.bottom, 0, row.height - tp.bottom.total() / 2, total,
                    row.height - tp.bottom.total() / 2, false);
        }
    }

    private void rotated(CellBox cb, float h, RowBox row, Strip s) {
        float along = Math.max(1, h - cb.marT - cb.marB - row.borderTop - row.borderBottom);
        StackLayout.Result r = turn(cb.cell, along, cb.fill != null ? cb.fill : background);
        float across = Math.max(0, cb.w - cb.marL - cb.marR);
        float free = Math.max(0, across - r.height());
        String va = cb.vAlign == null ? "top" : cb.vAlign;
        float off = switch (va) {
            case "center" -> free / 2;
            case "bottom" -> cb.rotation < 0 ? free : 0;
            default -> cb.rotation < 0 ? 0 : free;
        };
        float left = cb.x + cb.marL + off;
        float top = cb.marT + row.borderTop;
        java.awt.geom.AffineTransform t = new java.awt.geom.AffineTransform();
        if (cb.rotation < 0) {
            t.translate(left, top + along);
            t.rotate(-Math.PI / 2);
        } else {
            t.translate(left + r.height(), top);
            t.rotate(Math.PI / 2);
        }
        s.ops.add(new Op.Group(0, 0, t, null, r.ops()));
        for (Inline.NoteRef n : r.notes()) {
            s.note(n);
        }
    }

    private StackLayout.Result turn(TableBlock.Cell cell, float along, Color fill) {
        Turned known = turned.get(cell);
        if (known != null && known.along() == along && Objects.equals(known.background(), fill)
                && known.numbers() == ctx.numbers) {
            return known.result();
        }
        StackLayout region = StackLayout.cell(along, ctx);
        region.background = fill;
        turning++;
        try {
            blocks.place(cell.blocks, region);
        } finally {
            turning--;
        }
        StackLayout.Result r = region.result();
        turned.put(cell, new Turned(along, fill, ctx.numbers, r));
        return r;
    }

    private Strip render(RowBox row, Layout l) {
        Strip s = new Strip();
        s.height = row.height;
        float sp = l.spacing();
        if (sp > 0) {
            spaced(row, l, s, sp);
            return s;
        }
        for (CellBox cb : row.cells) {
            float h = cb.rowSpan > 1 ? cb.spanHeight : row.height;
            if (cb.continuation) {
                continue;
            }
            if (cb.fill != null && cb.w > 0 && h > 0) {
                s.ops.add(new Op.Rect(cb.x, 0, cb.w, h, Fill.solid(cb.fill), null));
            }
        }
        for (CellBox cb : row.cells) {
            if (cb.continuation) {
                continue;
            }
            float h = cb.rowSpan > 1 ? cb.spanHeight : row.height;
            if (cb.rotation != 0) {
                rotated(cb, h, row, s);
                continue;
            }
            float dy = cb.marT + row.borderTop;
            float free = h - cb.marT - cb.marB - cb.contentH - row.borderTop - row.borderBottom;
            if (free > 0) {
                if ("center".equals(cb.vAlign)) {
                    dy += free / 2;
                } else if ("bottom".equals(cb.vAlign)) {
                    dy += free;
                }
            }
            List<Op> content = new ArrayList<>();
            for (Placed p : cb.content) {
                if (!p.strip.ops.isEmpty()) {
                    content.add(new Op.Group(p.x, p.y, null, null, p.strip.ops));
                }
                if (p.strip.notes != null) {
                    for (Inline.NoteRef n : p.strip.notes) {
                        s.note(n);
                    }
                }
            }
            float inner = Math.max(0, cb.w - cb.marL - cb.marR);
            for (Strip.Anchor a : cb.anchors) {
                Strip.Anchor moved = a.shift(cb.x + cb.marL, dy);
                s.anchor(a.inCell() ? moved : new Strip.Anchor(a.drawing(), moved.paraX(), moved.paraTop(),
                        cb.x + cb.marL, inner, new Rectangle2D.Float(cb.x, 0, cb.w, h)));
            }
            if (!content.isEmpty()) {
                s.ops.add(new Op.Group(cb.x + cb.marL, dy, null, null, content));
            }
        }
        for (CellBox cb : row.cells) {
            float h = cb.continuation ? row.height : cb.rowSpan > 1 ? cb.spanHeight : row.height;
            if (!cb.continuation && ParaProps.visible(cb.top)) {
                float y = cb.top.total() / 2;
                ParaFlow.border(s.ops, cb.top, cb.x, y, cb.x + cb.w, y, true);
            }
            if (!cb.continuation && ParaProps.visible(cb.bottom)) {
                float y = h - cb.bottom.total() / 2;
                ParaFlow.border(s.ops, cb.bottom, cb.x, y, cb.x + cb.w, y, false);
            }
            if (ParaProps.visible(cb.left)) {
                float x = cb.x + cb.left.total() / 2;
                ParaFlow.border(s.ops, cb.left, x, 0, x, h, true);
            }
            if (ParaProps.visible(cb.right)) {
                float x = cb.x + cb.w + cb.right.total() / 2;
                ParaFlow.border(s.ops, cb.right, x, 0, x, h, false);
            }
        }
        return s;
    }
}
