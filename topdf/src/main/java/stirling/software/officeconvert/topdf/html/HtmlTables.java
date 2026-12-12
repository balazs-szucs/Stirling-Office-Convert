package stirling.software.officeconvert.topdf.html;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.Elements;
import org.jsoup.select.Evaluator;
import org.jsoup.select.QueryParser;

import stirling.software.officeconvert.model.Block;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.Picture;
import stirling.software.officeconvert.model.Table;
import stirling.software.officeconvert.topdf.io.OfficeZip;

/** An HTML table as a grid: spans become merged cells, column widths come from the widths given or the text. */
final class HtmlTables {

    static final int MAX_COLUMNS = 63;

    static final int MAX_ROWS = 20_000;

    static final String ROWS = "> tr, > thead > tr, > tbody > tr, > tfoot > tr";

    static final Evaluator ROW_QUERY = QueryParser.parse(ROWS);

    static final Evaluator CELL_QUERY = QueryParser.parse("> td, > th");

    private static final Evaluator HEAD_QUERY = QueryParser.parse("> th");

    private static final Evaluator COL_QUERY = QueryParser.parse("> col, > colgroup > col");

    private static final Evaluator PICTURE_QUERY = QueryParser.parse("img, svg");

    private static final float MIN_COLUMN = 12f;

    private final HtmlContext ctx;

    HtmlTables(HtmlContext ctx) {
        this.ctx = ctx;
    }

    private record Slot(Element element, Table.Cell cell, Map<String, String> declared, Look look, float[] pad) {

        float across() {
            return pad[1] + pad[3];
        }
    }

    Table table(Element table, Map<String, String> d, Look look, Flow.Frame frame, Paragraph.Align legacy, int depth)
            throws IOException {
        // A footer group renders after every other row, wherever it sits in the source
        List<Element> ordered = new ArrayList<>();
        for (Element tr : table.select(ROW_QUERY)) {
            if (!"tfoot".equals(parentName(tr))) {
                ordered.add(tr);
            }
        }
        for (Element tr : table.select(ROW_QUERY)) {
            if ("tfoot".equals(parentName(tr))) {
                ordered.add(tr);
            }
        }
        List<Element> rows = ordered;
        if (rows.isEmpty()) {
            return null;
        }
        if (rows.size() > MAX_ROWS) {
            ctx.warn("Only the first " + MAX_ROWS + " rows of a table were converted");
        }
        int rowCount = Math.min(rows.size(), MAX_ROWS);
        // Last row of the group (thead/tbody/tfoot or a run of bare rows) each row belongs to:
        // a cell cannot extend past its row group's last row, and rowspan=0 spans to it
        int[] groupEnd = new int[rowCount];
        for (int r = 0; r < rowCount; r++) {
            Element parent = rows.get(r).parent();
            int end = r;
            while (end + 1 < rowCount && rows.get(end + 1).parent() == parent) {
                end++;
            }
            groupEnd[r] = end;
        }
        List<Map<String, String>> rowDecls = new ArrayList<>();
        float frameBorder = frameBorder(table);
        Float cellpadding = cellpadding(table, look);
        List<TreeMap<Integer, Slot>> grid = new ArrayList<>();
        List<Set<Integer>> taken = new ArrayList<>();
        for (int r = 0; r < rowCount; r++) {
            grid.add(new TreeMap<>());
            taken.add(new HashSet<>());
        }
        Table t = new Table();
        int columns = 0;
        for (int r = 0; r < rowCount; r++) {
            Element tr = rows.get(r);
            Map<String, String> rowDecl = ctx.declared(tr, look);
            if (hidden(tr, rowDecl, look)) {
                // a row the page hides keeps its place in the grid but shows nothing
                t.rows.add(new Table.Row());
                rowDecls.add(null);
                continue;
            }
            rowDecls.add(rowDecl);
            Look rowLook = look.child(rowDecl, frame.width(), false);
            Table.Row row = new Table.Row();
            // A browser breaks a tall row across pages rather than cutting it off
            row.splits = !BoxCss.avoidsBreaks(rowDecl);
            row.height = Math.max(0, BoxCss.length(rowDecl.get("height"), rowLook.size, 0));
            row.header = "thead".equals(tr.parent() == null ? "" : tr.parent().normalName());
            boolean allHeads = true;
            int col = 0;
            for (Element td : tr.select(CELL_QUERY)) {
                if (hidden(td, ctx.declared(td, rowLook), rowLook)) {
                    continue;
                }
                while (taken.get(r).contains(col)) {
                    col++;
                }
                if (col >= MAX_COLUMNS) {
                    ctx.warn("Only the first " + MAX_COLUMNS + " columns of a table were converted");
                    break;
                }
                allHeads &= "th".equals(td.normalName());
                Map<String, String> cellDecl = ctx.declared(td, rowLook);
                if (!cellDecl.containsKey("background-color") && rowDecl.containsKey("background-color")) {
                    cellDecl.put("background-color", rowDecl.get("background-color"));
                }
                if (!cellDecl.containsKey("vertical-align") && rowDecl.containsKey("vertical-align")) {
                    cellDecl.put("vertical-align", rowDecl.get("vertical-align"));
                }
                Look cellLook = rowLook.child(cellDecl, frame.width(), false);
                int colspan = Math.min(Math.max(1, span(td.attr("colspan"), 1)), MAX_COLUMNS - col);
                for (int c = col + 1; c < col + colspan; c++) {
                    if (taken.get(r).contains(c)) {
                        colspan = c - col;
                    }
                }
                int rowspan = span(td.attr("rowspan"), 1);
                int groupSpan = groupEnd[r] - r + 1;
                rowspan = rowspan == 0 ? groupSpan : Math.min(rowspan, groupSpan);
                Table.Cell cell = cell(cellDecl, colspan, frameBorder);
                cell.vMerge = rowspan > 1 ? 1 : 0;
                float cellHeight = BoxCss.length(cellDecl.get("height"), cellLook.size, 0);
                if (rowspan == 1 && cellHeight <= MAX_SPACER_ROW) {
                    row.height = Math.max(row.height, cellHeight);
                }
                float[] pad = pads(cellDecl, cellLook, cellpadding);
                grid.get(r).put(col, new Slot(td, cell, cellDecl, cellLook, pad));
                for (int below = r + 1; below < r + rowspan; below++) {
                    for (int c = col; c < col + colspan; c++) {
                        taken.get(below).add(c);
                    }
                    Table.Cell cont = cell(cellDecl, colspan, frameBorder);
                    cont.vMerge = 2;
                    grid.get(below).put(col, new Slot(null, cont, cellDecl, cellLook, pad));
                }
                col += colspan;
                columns = Math.max(columns, col);
            }
            row.header |= allHeads && !tr.select(HEAD_QUERY).isEmpty();
            t.rows.add(row);
        }
        if (columns == 0) {
            return null;
        }
        boolean leading = true;
        for (Table.Row row : t.rows) {
            leading &= row.header;
            row.header = leading;
        }
        float width = widths(t, table, d, look, frame, grid, columns);
        Integer tableFill = Css.color(d.get("background-color"));
        for (int r = 0; r < rowCount; r++) {
            Table.Row row = t.rows.get(r);
            int col = 0;
            for (Map.Entry<Integer, Slot> e : grid.get(r).entrySet()) {
                while (col < e.getKey()) {
                    row.cells.add(empty(frameBorder));
                    col++;
                }
                Slot s = e.getValue();
                if (s.cell().shading < 0 && tableFill != null && tableFill >= 0) {
                    s.cell().shading = tableFill;
                }
                if (s.element() != null) {
                    float room = 0;
                    for (int c = col; c < col + s.cell().gridSpan; c++) {
                        room += t.columnWidths.get(c);
                    }
                    contents(s, t, room, depth + 2);
                }
                row.cells.add(s.cell());
                col += s.cell().gridSpan;
            }
            while (col < columns) {
                row.cells.add(empty(frameBorder));
                col++;
            }
        }
        rowKeeps(t, rowDecls);
        headerGate(t, rows, look);
        outerBorders(t, d);
        indent(t, table, d, look, frame, width, legacy);
        return t;
    }

    private static String parentName(Element tr) {
        return tr.parent() == null ? "" : tr.parent().normalName();
    }

    // avoid / avoid-page constrain page breaks; avoid-column and avoid-region do not
    private static boolean breakAvoid(Map<String, String> d, String modern, String legacy) {
        String v = d.getOrDefault(modern, d.getOrDefault(legacy, "")).strip().toLowerCase(Locale.ROOT);
        return v.startsWith("avoid") && !v.startsWith("avoid-column") && !v.startsWith("avoid-region");
    }

    // A row that avoids a break after (or before) itself keeps the row it touches with it:
    // every cell's last paragraph keeps with the next row, as the paginator's row keeps require
    private static void rowKeeps(Table t, List<Map<String, String>> rowDecls) {
        for (int r = 0; r < rowDecls.size() && r < t.rows.size(); r++) {
            Map<String, String> decl = rowDecls.get(r);
            if (decl == null) {
                continue;
            }
            if (breakAvoid(decl, "break-after", "page-break-after")) {
                keepLastWithNext(t.rows.get(r));
            }
            if (r > 0 && breakAvoid(decl, "break-before", "page-break-before")) {
                keepLastWithNext(t.rows.get(r - 1));
            }
        }
    }

    private static void keepLastWithNext(Table.Row row) {
        for (Table.Cell cell : row.cells) {
            if (cell.vMerge == 2) {
                continue;
            }
            List<Block> blocks = cell.blocks();
            if (!blocks.isEmpty() && blocks.getLast() instanceof Paragraph p) {
                p.keepNext = true;
            }
        }
    }

    // Browsers repeat a header group only when it asks to avoid breaks (the UA stylesheet's
    // thead default, which an author break-inside value can turn off) and fits a quarter of
    // the page; a taller or unkept header is ordinary rows, laid out once
    private void headerGate(Table t, List<Element> rows, Look look) {
        boolean any = false;
        for (Table.Row row : t.rows) {
            any |= row.header;
        }
        if (!any) {
            return;
        }
        for (Element tr : rows) {
            if ("thead".equals(parentName(tr))) {
                Map<String, String> decl = ctx.declared(tr.parent(), look);
                boolean names = decl.containsKey("break-inside") || decl.containsKey("page-break-inside");
                if (names && !BoxCss.avoidsBreaks(decl)) {
                    clearHeader(t);
                    return;
                }
                break;
            }
        }
        float room = ctx.pageRoom();
        if (room > 0 && headerHeight(t, look) > room / 4) {
            clearHeader(t);
        }
    }

    private static void clearHeader(Table t) {
        for (Table.Row row : t.rows) {
            row.header = false;
        }
    }

    private float headerHeight(Table t, Look look) {
        float height = 0;
        for (Table.Row row : t.rows) {
            if (!row.header) {
                continue;
            }
            float rowHeight = Math.max(0, row.height);
            int col = 0;
            for (Table.Cell cell : row.cells) {
                float width = 0;
                for (int c = col; c < col + Math.max(1, cell.gridSpan) && c < t.columnWidths.size(); c++) {
                    width += t.columnWidths.get(c);
                }
                col += Math.max(1, cell.gridSpan);
                if (cell.vMerge == 2) {
                    continue;
                }
                rowHeight = Math.max(rowHeight,
                        cellHeight(cell, width - t.cellMarginLeft - t.cellMarginRight, look));
            }
            height += rowHeight;
        }
        return height;
    }

    // Rough line estimate against the page: overestimating only leaves a header unrepeated
    private static float cellHeight(Table.Cell cell, float width, Look look) {
        float size = Math.max(1, look.size);
        float perLine = Math.max(1, Math.max(MIN_COLUMN, width) / (size * 0.5f));
        float height = 0;
        for (Paragraph p : cell.flatParagraphs()) {
            int chars = 0;
            float paraSize = size;
            for (Inline in : p.inlines) {
                if (in instanceof Inline.Text text) {
                    chars += text.text().length();
                    if (text.style() != null) {
                        paraSize = Math.max(paraSize, text.style().size());
                    }
                } else if (in instanceof Inline.Break) {
                    chars += (int) perLine;
                }
            }
            float line = Math.max(size, paraSize) * 1.2f;
            if (p.lineRule != Paragraph.LineRule.AUTO && p.lineHeight > 0) {
                line = Math.max(Math.max(size, paraSize), p.lineHeight);
            }
            height += Math.max(1, (int) Math.ceil(chars / perLine)) * line + Math.max(0, p.spaceBefore)
                    + Math.max(0, p.spaceAfter);
        }
        return height;
    }

    private static final float MAX_SPACER_ROW = 90;

    private static boolean hidden(Element e, Map<String, String> d, Look look) {
        return e.hasAttr("hidden") || "none".equalsIgnoreCase(d.getOrDefault("display", "").strip())
                || "collapse".equalsIgnoreCase(d.getOrDefault("visibility", "").strip()) || Hidden.visually(d, look.size);
    }

    private void contents(Slot s, Table t, float room, int depth) throws IOException {
        float extraLeft = Math.max(0, s.pad()[3] - t.cellMarginLeft);
        float extraRight = Math.max(0, s.pad()[1] - t.cellMarginRight);
        float inner = room - t.cellMarginLeft - t.cellMarginRight;
        if (inner - extraLeft - extraRight < MIN_COLUMN) {
            extraLeft = 0;
            extraRight = 0;
        }
        Flow flow = new Flow(ctx, s.cell()::add, true);
        ctx.enterCell();
        try {
            flow.children(s.element(), s.look(), new Flow.Frame(0, 0, Math.max(MIN_COLUMN, inner - extraLeft - extraRight), -1),
                    depth);
        } finally {
            ctx.leaveCell();
        }
        if (s.cell().empty()) {
            return;
        }
        List<Block> blocks = s.cell().blocks();
        for (Block b : blocks) {
            switch (b) {
                case Paragraph p -> {
                    p.indentLeft += extraLeft;
                    p.indentRight += extraRight;
                }
                case Table nested -> nested.indent += nested.rightToLeft ? extraRight : extraLeft;
            }
        }
        if (blocks.getFirst() instanceof Paragraph first) {
            first.spaceBefore += s.pad()[0];
        }
        if (blocks.getLast() instanceof Paragraph last) {
            last.spaceAfter += s.pad()[2];
        }
    }

    private static int span(String v, int fallback) {
        try {
            return Math.max(0, Math.min(1_000, Integer.parseInt(v.strip())));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static float frameBorder(Element table) {
        if (!table.hasAttr("border")) {
            return 0;
        }
        String b = table.attr("border").strip();
        if (b.isEmpty()) {
            return 0.75f;
        }
        try {
            return Float.parseFloat(b) > 0 ? 0.75f : 0;
        } catch (NumberFormatException e) {
            return 0.75f;
        }
    }

    private static Table.Cell empty(float frameBorder) {
        return cell(Map.of(), 1, frameBorder);
    }

    private static Table.Cell cell(Map<String, String> d, int colspan, float frameBorder) {
        Table.Cell c = new Table.Cell();
        c.gridSpan = Math.max(1, colspan);
        c.top = border(d, "top", frameBorder);
        c.bottom = border(d, "bottom", frameBorder);
        c.left = border(d, "left", frameBorder);
        c.right = border(d, "right", frameBorder);
        Integer fill = Css.color(d.get("background-color"));
        c.shading = fill == null ? -1 : fill;
        String v = d.getOrDefault("vertical-align", "").strip().toLowerCase(Locale.ROOT);
        c.vAlign = switch (v) {
            case "middle", "center" -> Table.VAlign.CENTER;
            case "bottom" -> Table.VAlign.BOTTOM;
            default -> Table.VAlign.TOP;
        };
        return c;
    }

    static Table.Border border(Map<String, String> d, String side, float fallback) {
        float w = BoxCss.border(d, side);
        if (w <= 0) {
            return fallback > 0 && !d.containsKey("border-" + side) ? new Table.Border(fallback, 0x808080) : Table.Border.NONE;
        }
        Integer c = null;
        String color = d.get("border-" + side + "-color");
        if (color != null) {
            c = Css.color(color);
        }
        String all = d.get("border-" + side);
        if (c == null && all != null) {
            c = BoxCss.shorthand(all).color();
        }
        return new Table.Border(w, c == null || c < 0 ? 0 : c, BoxCss.doubled(d, side));
    }

    private static void outerBorders(Table t, Map<String, String> d) {
        int last = t.rows.size() - 1;
        for (int r = 0; r <= last; r++) {
            List<Table.Cell> cells = t.rows.get(r).cells;
            for (int i = 0; i < cells.size(); i++) {
                Table.Cell c = cells.get(i);
                if (r == 0) {
                    c.top = stronger(c.top, border(d, "top", 0));
                }
                if (r == last) {
                    c.bottom = stronger(c.bottom, border(d, "bottom", 0));
                }
                if (i == 0) {
                    c.left = stronger(c.left, border(d, "left", 0));
                }
                if (i == cells.size() - 1) {
                    c.right = stronger(c.right, border(d, "right", 0));
                }
            }
        }
    }

    private static Table.Border stronger(Table.Border a, Table.Border b) {
        return b.width() > a.width() ? b : a;
    }

    private float widths(Table t, Element table, Map<String, String> d, Look look, Flow.Frame frame,
            List<TreeMap<Integer, Slot>> grid, int columns) {
        float room = frame.width();
        Float given = width(d.get("width"), look, room);
        float[] fixed = new float[columns];
        float[] natural = new float[columns];
        float[] least = new float[columns];
        float[] unwrapped = new float[columns];
        Elements cols = table.select(COL_QUERY);
        for (int c = 0; c < Math.min(columns, cols.size()); c++) {
            Float w = width(ctx.declared(cols.get(c), look).get("width"), look, given == null ? room : given);
            fixed[c] = w == null ? 0 : w;
        }
        float[] margins = margins(grid);
        t.cellMarginLeft = margins[0];
        t.cellMarginRight = margins[1];
        for (TreeMap<Integer, Slot> row : grid) {
            for (Map.Entry<Integer, Slot> e : row.entrySet()) {
                Slot s = e.getValue();
                if (s.element() == null || s.cell().gridSpan != 1) {
                    continue;
                }
                int c = e.getKey();
                Float w = width(s.declared().get("width"), s.look(), given == null ? room : given);
                float across = s.across();
                if (w != null && fixed[c] == 0) {
                    fixed[c] = w + across;
                }
                String text = s.element().text() + missingAlt(s, room);
                float size = s.look().size;
                CellWidths measured = new CellWidths();
                measureChildren(s.element(), s.look(), room, measured, 0);
                measured.lineEnd();
                natural[c] = Math.max(natural[c], Math.min(room, Glyphs.estimate(text, size, s.look().font, s.look().bold)
                        + across + 2));
                natural[c] = Math.max(natural[c], Math.min(room, measured.widestLine + across + 2));
                float longest = 0;
                for (String word : WORDS.split(text)) {
                    longest = Math.max(longest, Glyphs.word(word, size, s.look().bold, s.look().font));
                }
                longest = Math.max(longest, measured.widestWord + 1);
                least[c] = Math.max(least[c], Math.min(room / 2, longest + across));
                least[c] = Math.max(least[c], Math.min(room, leastInside(s.element(), s.look(), 1) + across));
                boolean nowrap = s.look().whiteSpace.equals("nowrap") || s.look().whiteSpace.equals("pre");
                unwrapped[c] = Math.max(unwrapped[c], (nowrap ? Glyphs.estimate(text, size, s.look().font, s.look().bold) : longest) + across);
                float[] pictures = pictures(s, room);
                if (pictures[0] > 0) {
                    natural[c] = Math.max(natural[c], Math.min(room, pictures[1] + across));
                    least[c] = Math.max(least[c], Math.min(room, pictures[0] + across));
                    unwrapped[c] = Math.max(unwrapped[c], pictures[0] + across);
                }
            }
        }
        spanned(grid, natural, room);
        float need = 0;
        for (int c = 0; c < columns; c++) {
            need += Math.max(Math.max(fixed[c], unwrapped[c]), MIN_COLUMN);
        }
        need = Math.max(need, given == null ? 0 : given);
        if (need > room) {
            ctx.wants(frame.left() + need);
        }
        float fixedSum = 0;
        float naturalSum = 0;
        for (int c = 0; c < columns; c++) {
            natural[c] = Math.max(Math.max(natural[c], least[c]), MIN_COLUMN);
            if (fixed[c] > 0) {
                fixedSum += fixed[c];
            } else {
                naturalSum += natural[c];
            }
        }
        float total = given != null ? given : Math.min(room, fixedSum + naturalSum);
        float rest = Math.max(0, total - fixedSum);
        float sum = 0;
        for (int c = 0; c < columns; c++) {
            float w = MIN_COLUMN;
            if (fixed[c] > 0) {
                w = fixed[c];
            } else if (naturalSum > 0) {
                w = rest * natural[c] / naturalSum;
            }
            w = Math.max(MIN_COLUMN, w);
            t.columnWidths.add(w);
            sum += w;
        }
        if (sum > room) {
            for (int c = 0; c < columns; c++) {
                t.columnWidths.set(c, Math.max(MIN_COLUMN, t.columnWidths.get(c) * room / sum));
            }
            sum = room;
        }
        floorAtLongestWord(t, least);
        for (int c = 0; c < columns; c++) {
            float w = t.columnWidths.get(c);
            if (w < least[c] && sum < room) {
                float grow = Math.min(least[c] - w, room - sum);
                t.columnWidths.set(c, w + grow);
                sum += grow;
            }
        }
        return sum;
    }

    private static final Pattern WORDS = Pattern.compile(
            "\\s+|(?<=[^\\s(\\-\u00a0\u202f]-)(?=[^\\s\\-!),.:;?\\]}\u00a0\u202f])");

    static boolean hyphenBreak(String text, int at) {
        if (at < 1 || at + 1 >= text.length()) {
            return false;
        }
        char before = text.charAt(at - 1);
        char after = text.charAt(at + 1);
        return !Character.isWhitespace(before) && "(-\u00a0\u202f".indexOf(before) < 0
                && !Character.isWhitespace(after) && "-!),.:;?]}\u00a0\u202f".indexOf(after) < 0;
    }

    private static final class CellWidths {
        float line;
        float word;
        float widestLine;
        float widestWord;
        boolean space = true;

        void wordEnd() {
            widestWord = Math.max(widestWord, word);
            word = 0;
        }

        void lineEnd() {
            wordEnd();
            widestLine = Math.max(widestLine, line);
            line = 0;
            space = true;
        }

        void text(String raw, Look look) {
            boolean keepSpaces = look.whiteSpace.startsWith("pre") && !look.whiteSpace.equals("pre-line")
                    || look.whiteSpace.equals("break-spaces");
            boolean keepLines = look.whiteSpace.startsWith("pre") || look.whiteSpace.equals("break-spaces");
            boolean nowrap = look.whiteSpace.equals("nowrap") || look.whiteSpace.equals("pre");
            String text = look.transform(raw);
            var style = look.run();
            int from = 0;
            for (int i = 0; i < text.length();) {
                int at = i;
                int cp = text.codePointAt(i);
                i += Character.charCount(cp);
                boolean blank = cp == ' ' || cp == '\t' || cp == '\n' || cp == '\r' || cp == '\f';
                if (!nowrap && cp == '-' && hyphenBreak(text, at)) {
                    float width = Measure.width(text.substring(from, i), style);
                    line += width;
                    word += width;
                    wordEnd();
                    from = i;
                    space = false;
                    continue;
                }
                if (!blank && (nowrap || !Glyphs.wide(cp))) {
                    continue;
                }
                if (at > from) {
                    float width = Measure.width(text.substring(from, at), style);
                    line += width;
                    word += width;
                    space = false;
                }
                from = i;
                if (keepLines && (cp == '\n' || cp == '\r')) {
                    lineEnd();
                    continue;
                }
                if (blank && !keepSpaces && space) {
                    continue;
                }
                if (!nowrap && (blank || Glyphs.wide(cp))) {
                    wordEnd();
                }
                float width = Measure.width(blank && !keepSpaces ? " " : text.substring(at, i), style);
                line += width;
                if (nowrap || !blank) {
                    word += width;
                }
                if (!nowrap && Glyphs.wide(cp)) {
                    wordEnd();
                }
                space = blank;
            }
            if (from < text.length()) {
                float width = Measure.width(text.substring(from), style);
                line += width;
                word += width;
                space = false;
            }
        }
    }

    private void measureChildren(Element parent, Look look, float room, CellWidths into, int depth) {
        if (depth >= Flow.MAX_DEPTH || ctx.stopped()) {
            return;
        }
        OfficeZip.checkpoint();
        for (Node child : parent.childNodes()) {
            if (child instanceof TextNode text) {
                into.text(text.getWholeText(), look);
            } else if (child instanceof Element element) {
                String tag = element.normalName();
                Map<String, String> declared = ctx.declared(element, look);
                if (Flow.SKIPPED.contains(tag) || hidden(element, declared, look)) {
                    continue;
                }
                String display = declared.getOrDefault("display", Flow.BLOCKS.contains(tag) ? "block" : "inline")
                        .strip().toLowerCase(Locale.ROOT);
                boolean block = !display.startsWith("inline") && !display.equals("contents");
                if (block || tag.equals("br") || tag.equals("table")) {
                    into.lineEnd();
                }
                if (tag.equals("img") && element.attr("src").isBlank() && element.attr("srcset").isBlank()
                        && !element.attr("alt").isBlank()) {
                    into.text("[" + element.attr("alt").strip() + "]", look.child(declared, room, true));
                } else if (!tag.equals("table") && !tag.equals("br")) {
                    measureChildren(element, look.child(declared, room, !block), room, into, depth + 1);
                }
                if (block) {
                    into.lineEnd();
                }
            }
        }
    }

    private static float leastInside(Element cell, Look look, int level) {
        if (level >= Table.MAX_NESTING) {
            return 0;
        }
        float most = 0;
        ArrayDeque<Element> open = new ArrayDeque<>(cell.children());
        while (!open.isEmpty()) {
            Element e = open.pop();
            if (e.normalName().equals("table")) {
                most = Math.max(most, leastTable(e, look, level + 1));
            } else {
                e.children().reversed().forEach(open::push);
            }
        }
        return most;
    }

    static float least(Element table, Look look) {
        return leastTable(table, look, 1);
    }

    private static float leastTable(Element table, Look look, int level) {
        float[] columns = new float[MAX_COLUMNS];
        int used = 0;
        Elements rows = table.select(ROW_QUERY);
        for (int r = 0; r < Math.min(rows.size(), MAX_ROWS); r++) {
            int col = 0;
            for (Element td : rows.get(r).select(CELL_QUERY)) {
                int span = Math.max(1, span(td.attr("colspan"), 1));
                if (col + span > MAX_COLUMNS) {
                    break;
                }
                if (span == 1) {
                    float longest = 0;
                    for (String word : WORDS.split(td.text())) {
                        longest = Math.max(longest, Glyphs.word(word, look.size, look.bold, look.font));
                    }
                    columns[col] = Math.max(columns[col], Math.max(longest, leastInside(td, look, level)));
                }
                col += span;
                used = Math.max(used, col);
            }
        }
        float pad = 2 * frameBorder(table) + 2 * cellPadding(table);
        float sum = 0;
        for (int c = 0; c < used; c++) {
            sum += Math.max(MIN_COLUMN, columns[c] + pad);
        }
        return sum;
    }

    private static float cellPadding(Element table) {
        String v = table.attr("cellpadding").strip();
        try {
            float px = v.isEmpty() ? -1 : Float.parseFloat(v);
            return px >= 0 ? Math.min(36, px * 0.75f) : 1.5f;
        } catch (NumberFormatException e) {
            return 1.5f;
        }
    }

    // A cell across columns widens them evenly when its text needs more than they have
    private static void spanned(List<TreeMap<Integer, Slot>> grid, float[] natural, float room) {
        for (TreeMap<Integer, Slot> row : grid) {
            for (Map.Entry<Integer, Slot> e : row.entrySet()) {
                Slot s = e.getValue();
                int span = s.cell().gridSpan;
                if (s.element() == null || span < 2) {
                    continue;
                }
                int from = e.getKey();
                int to = Math.min(natural.length, from + span);
                float need = Math.min(room, Glyphs.estimate(s.element().text(), s.look().size) + s.across() + 2);
                float have = 0;
                for (int c = from; c < to; c++) {
                    have += Math.max(natural[c], MIN_COLUMN);
                }
                if (need > have) {
                    float add = (need - have) / (to - from);
                    for (int c = from; c < to; c++) {
                        natural[c] = Math.max(natural[c], MIN_COLUMN) + add;
                    }
                }
            }
        }
    }

    // A column narrower than its longest word breaks words letter by letter; wider columns give up the room
    private static void floorAtLongestWord(Table t, float[] least) {
        float need = 0;
        float spare = 0;
        for (int c = 0; c < least.length; c++) {
            float w = t.columnWidths.get(c);
            need += Math.max(0, least[c] - w);
            spare += Math.max(0, w - least[c]);
        }
        if (need <= 0 || spare <= 0) {
            return;
        }
        float take = Math.min(1f, need / spare);
        for (int c = 0; c < least.length; c++) {
            float w = t.columnWidths.get(c);
            float floor = least[c] * Math.min(1f, spare / need);
            t.columnWidths.set(c, w < least[c] ? Math.max(w, floor) : w - (w - least[c]) * take);
        }
    }

    private static Float cellpadding(Element table, Look look) {
        String cellpadding = Presentation.dimension(table.attr("cellpadding"));
        if (cellpadding == null || !cellpadding.endsWith("px")) {
            return null;
        }
        Float pt = Css.length(cellpadding, look.size, 0);
        return pt == null ? null : Math.max(0, Math.min(36, pt));
    }

    private static float[] pads(Map<String, String> d, Look look, Float cellpadding) {
        String[] sides = {"top", "right", "bottom", "left"};
        float[] pad = new float[4];
        for (int i = 0; i < 4; i++) {
            String v = d.get("padding-" + sides[i]);
            Float pt = v == null || v.contains("%") ? null : Css.length(v, look.size, 0);
            if (pt == null) {
                pt = cellpadding != null ? cellpadding : i % 2 == 1 ? 1.5f : 0f;
            }
            pad[i] = Math.max(0, Math.min(36, pt));
        }
        return pad;
    }

    private static float[] margins(List<TreeMap<Integer, Slot>> grid) {
        float left = Float.MAX_VALUE;
        float right = Float.MAX_VALUE;
        for (TreeMap<Integer, Slot> row : grid) {
            for (Slot s : row.values()) {
                if (s.element() != null) {
                    left = Math.min(left, s.pad()[3]);
                    right = Math.min(right, s.pad()[1]);
                }
            }
        }
        return left == Float.MAX_VALUE ? new float[] {1.5f, 1.5f} : new float[] {left, right};
    }

    private String missingAlt(Slot s, float room) {
        StringBuilder alt = new StringBuilder();
        for (Element img : s.element().select("img[alt]")) {
            String a = img.attr("alt").strip();
            if (!a.isEmpty() && alt.length() < 2_000 && pictureWidth(img, s.look(), room) == null) {
                alt.append(" [").append(a).append(']');
            }
        }
        return alt.toString();
    }

    private float[] pictures(Slot s, float room) {
        float widest = 0;
        float all = 0;
        for (Element img : s.element().select(PICTURE_QUERY)) {
            if (img.normalName().equals("img") && img.attr("src").isBlank() && !img.hasAttr("srcset")) {
                continue;
            }
            Float w = pictureWidth(img, s.look(), room);
            if (w != null) {
                widest = Math.max(widest, w);
                all += w;
            }
        }
        return new float[] {Math.min(room, widest), Math.min(room, all)};
    }

    private Float pictureWidth(Element img, Look look, float room) {
        Map<String, String> d = ctx.declared(img, look);
        String v = d.get("width");
        if (v != null && !v.contains("%") && !v.equalsIgnoreCase("auto")) {
            Float pt = Css.length(v, look.size, room);
            return pt == null || pt <= 0 ? null : pt;
        }
        if (v != null || !img.normalName().equals("img")) {
            return null;
        }
        String src = img.attr("src").strip();
        if (src.isEmpty() || src.regionMatches(true, 0, "data:image/svg", 0, 14) || src.length() >= 1 << 20) {
            return null;
        }
        try {
            Picture pic = ctx.images().picture(img, d, look, room, ctx.pageRoom());
            return pic == null ? null : pic.width;
        } catch (IOException e) {
            return null;
        }
    }

    private static Float width(String v, Look look, float room) {
        if (v == null || v.equalsIgnoreCase("auto")) {
            return null;
        }
        Float pt = Css.length(v, look.size, room);
        return pt == null || pt <= 0 ? null : Math.min(pt, 14_400f);
    }

    private static void indent(Table t, Element table, Map<String, String> d, Look look, Flow.Frame frame, float width,
            Paragraph.Align legacy) {
        float slack = frame.width() - width;
        float left = Math.max(0, offset(table, d, look, legacy, frame.width(), slack));
        t.indent = frame.left() + left;
        if (look.rightToLeft) {
            t.rightToLeft = true;
            t.indent = frame.right() + Math.max(0, slack - left);
        }
    }

    static float offset(Element table, Map<String, String> d, Look look, Paragraph.Align legacy, float room,
            float slack) {
        String align = table.attr("align").strip().toLowerCase(Locale.ROOT);
        String marginLeft = d.get("margin-left");
        String marginRight = d.get("margin-right");
        boolean autoLeft = marginLeft == null ? align.equals("center") : marginLeft.strip().equalsIgnoreCase("auto");
        boolean autoRight = marginRight == null ? align.equals("center")
                : marginRight.strip().equalsIgnoreCase("auto");
        float left = autoLeft ? 0 : BoxCss.length(marginLeft, look.size, room);
        float right = autoRight ? 0 : BoxCss.length(marginRight, look.size, room);
        if (align.equals("right") || align.equals("left")) {
            return align.equals("right") ? slack - right : left;
        }
        if (autoLeft && autoRight) {
            return slack / 2;
        }
        if (autoLeft || !autoRight && legacy == Paragraph.Align.RIGHT) {
            return slack - right;
        }
        if (autoRight || legacy == Paragraph.Align.LEFT) {
            return left;
        }
        if (legacy == Paragraph.Align.CENTER) {
            return left + (slack - left - right) / 2;
        }
        return look.rightToLeft ? slack - right : left;
    }

    private static final int BUTTON_TEXT = 60;


    private static boolean filled(Map<String, String> cd, Element td) {
        Integer fill = Css.color(cd.getOrDefault("background-color", td.attr("bgcolor")));
        return fill != null && fill >= 0 && fill != 0xFFFFFF;
    }

    /** True for a table that only stacks things: one cell a row and no borders drawn. A table with a
     * repeating header or footer, or rows that ask to avoid breaks, needs the grid: stacking its
     * cells as paragraphs would lose the repeat and the keeps. */
    static boolean layoutOnly(Element table, Map<String, String> d, HtmlContext ctx, Look look) {
        if (frameBorder(table) > 0 || BoxCss.border(d, "top") > 0 || BoxCss.border(d, "bottom") > 0
                || BoxCss.avoidsBreaks(d)) {
            return false;
        }
        Elements rows = table.select(ROW_QUERY);
        if (rows.isEmpty() || rows.size() > MAX_ROWS) {
            return false;
        }
        String given = table.hasAttr("width") ? table.attr("width") : d.getOrDefault("width", "auto");
        boolean shrinks = given.isBlank() || given.strip().equalsIgnoreCase("auto");
        for (Element tr : rows) {
            String group = tr.parent() == null ? "" : tr.parent().normalName();
            if (group.equals("thead") || group.equals("tfoot")) {
                return false;
            }
            Map<String, String> rd = ctx.declared(tr, look);
            if (BoxCss.avoidsBreaks(rd) || breakAvoid(rd, "break-after", "page-break-after")
                    || breakAvoid(rd, "break-before", "page-break-before")) {
                return false;
            }
            Elements cells = tr.select(CELL_QUERY);
            if (cells.size() > 1) {
                return false;
            }
            for (Element td : cells) {
                Map<String, String> cd = ctx.declared(td, look);
                if (BoxCss.border(cd, "top") > 0 || BoxCss.border(cd, "bottom") > 0 || BoxCss.border(cd, "left") > 0
                        || td.normalName().equals("th")) {
                    return false;
                }
                if (shrinks && filled(cd, td) && Layout.text(td, BUTTON_TEXT + 1).length() <= BUTTON_TEXT) {
                    return false;
                }
            }
        }
        return true;
    }
}
