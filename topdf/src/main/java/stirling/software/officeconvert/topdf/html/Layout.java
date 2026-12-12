package stirling.software.officeconvert.topdf.html;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.Elements;

import stirling.software.officeconvert.model.Paragraph;

/** Side-by-side layouts (flex rows and grids) as a page can hold them: short items as one line, the rest as
 * the columns of a borderless table. */
final class Layout {

    /** How a container's visible children sit side by side: on one line, or as {@code columns} with these widths.
     * Named grid areas give {@code areas}: per row, cells of {item or -1, column span, vertical merge}. */
    record Plan(List<Element> items, boolean inline, int columns, float[] widths, float gap, List<List<int[]>> areas) {
        Plan(List<Element> items, boolean inline, int columns, float[] widths, float gap) {
            this(items, inline, columns, widths, gap, null);
        }
    }

    static final int MAX_COLUMNS = 8;

    private static final int SHORT_ITEM = 48;

    private static final String BLOCKS = "p, h1, h2, h3, h4, h5, h6, ul, ol, dl, table, pre, blockquote";

    private Layout() {}

    static Plan of(Element e, Map<String, String> d, Look look, float room, HtmlContext ctx) {
        return of(e, d, look, room, ctx, false);
    }

    static Plan of(Element e, Map<String, String> d, Look look, float room, HtmlContext ctx, boolean inCell) {
        String display = d.getOrDefault("display", "").strip().toLowerCase(Locale.ROOT);
        boolean flex = display.equals("flex") || display.equals("inline-flex");
        boolean grid = display.equals("grid") || display.equals("inline-grid");
        if (!flex && !grid) {
            return inlineBlocks(e, look, room, ctx);
        }
        if (flex && d.getOrDefault("flex-direction", "row").strip().toLowerCase(Locale.ROOT).startsWith("column")) {
            return null;
        }
        List<Element> items = new ArrayList<>();
        if (!items(e, look, ctx, items, 0)) {
            return null;
        }
        if (items.size() < 2) {
            return null;
        }
        float gap = gap(d, look);
        if (flex && allShort(items) && (inCell || !framed(items, look, ctx) || !placed(items, look, ctx))) {
            return new Plan(items, true, items.size(), null, gap);
        }
        int columns = grid ? gridColumns(colsRaw(d), look, room) : items.size();
        if (grid && subgridColumns(d)) {
            return subgridPlan(items, d, look, room, ctx, gap);
        }
        if (grid && placementWanted(items, d, columns, look, ctx)) {
            if (columns >= 2 && spanAll(items, columns, look, ctx)) {
                return null;
            }
            return placedPlan(items, d, look, room, ctx, gap, null, -1);
        }
        if (grid && columns < 2) {
            return areas(items, areasRaw(d), look, room, ctx, gap);
        }
        if (columns < 2 || grid && spanAll(items, columns, look, ctx)) {
            return null;
        }
        boolean wraps = d.getOrDefault("flex-wrap", "nowrap").strip().toLowerCase(Locale.ROOT).startsWith("wrap");
        columns = Math.min(Math.min(columns, items.size()), flex && !wraps ? MAX_COLUMNS * 2 : MAX_COLUMNS);
        if (flex) {
            // a row too wide for the page, like a carousel, wraps on paper instead of overflowing
            int fit = wrapColumns(items, look, room, ctx, columns, wraps ? 3 : columns);
            // a row that never wraps shrinks its items in a browser rather than stacking them
            columns = wraps ? fit : Math.max(Math.min(2, columns), fit);
        }
        // each item's words are measured once, so trying fewer columns costs only arithmetic
        List<Words> words = items.stream().map(Layout::words).toList();
        for (; columns >= 2; columns--) {
            if (room / columns < 36) {
                continue;
            }
            float[] widths = widths(items, columns, look, room, ctx, grid ? d : null);
            if (widths == null) {
                return null;
            }
            if (!cramped(words, widths, look)) {
                return new Plan(items, false, columns, widths, gap);
            }
            if (grid) {
                return null;
            }
        }
        return null;
    }

    private static boolean spanAll(List<Element> items, int columns, Look look, HtmlContext ctx) {
        for (Element item : items) {
            Map<String, String> d = ctx.declared(item, look);
            String placed = d.get("grid-column");
            if (placed == null && d.get("grid-column-start") != null) {
                placed = d.get("grid-column-start") + "/" + d.getOrDefault("grid-column-end", "auto");
            }
            if (placed == null || columnSpan(placed, columns) < columns) {
                return false;
            }
        }
        return true;
    }

    static int columnSpan(String placed, int columns) {
        String[] parts = placed.strip().toLowerCase(Locale.ROOT).split("\\s*/\\s*");
        if (parts.length == 1) {
            return spanOf(parts[0]);
        }
        if (parts.length != 2) {
            return 1;
        }
        if (parts[1].startsWith("span")) {
            return spanOf(parts[1]);
        }
        Integer start = line(parts[0], columns);
        Integer end = line(parts[1], columns);
        if (start == null || end == null) {
            return 1;
        }
        return Math.abs(end - start);
    }

    private static int spanOf(String v) {
        if (!v.startsWith("span")) {
            return 1;
        }
        try {
            return Math.max(1, Integer.parseInt(v.substring(4).strip()));
        } catch (NumberFormatException ex) {
            return 1;
        }
    }

    private static Integer line(String v, int columns) {
        try {
            int n = Integer.parseInt(v.strip());
            return n < 0 ? columns + 2 + n : n == 0 ? null : n;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    // The visible children, with display: contents wrappers replaced by their own children as browsers do
    private static boolean items(Element e, Look look, HtmlContext ctx, List<Element> into, int depth) {
        for (Node n : e.childNodes()) {
            if (n instanceof TextNode t && !t.isBlank()) {
                return false;
            }
            if (!(n instanceof Element c) || !visible(c, look, ctx)) {
                continue;
            }
            String display = ctx.declared(c, look).getOrDefault("display", "").strip().toLowerCase(Locale.ROOT);
            if (display.equals("contents") && depth < 8) {
                if (!items(c, look, ctx, into, depth + 1)) {
                    return false;
                }
            } else {
                into.add(c);
            }
        }
        return true;
    }

    private record Placed(int colStart, int colSpan, int rowStart, int rowSpan, int order) {}

    static String colsRaw(Map<String, String> d) {
        String v = d.get("grid-template-columns");
        if (v != null) {
            return v;
        }
        String t = d.getOrDefault("grid-template", d.get("grid"));
        if (t == null) {
            return null;
        }
        String s = t.strip().toLowerCase(Locale.ROOT);
        if (s.startsWith("subgrid")) {
            return "subgrid";
        }
        List<String> parts = Css.splitTopLevel(s, '/');
        return parts.size() >= 2 ? parts.getLast() : null;
    }

    private static String rowsRaw(Map<String, String> d) {
        String v = d.get("grid-template-rows");
        if (v != null) {
            return v;
        }
        String t = d.getOrDefault("grid-template", d.get("grid"));
        if (t == null) {
            return null;
        }
        String s = t.strip().toLowerCase(Locale.ROOT);
        if (s.startsWith("subgrid")) {
            return "subgrid";
        }
        List<String> parts = Css.splitTopLevel(s, '/');
        return parts.isEmpty() ? null : parts.get(0);
    }

    static String areasRaw(Map<String, String> d) {
        String v = d.get("grid-template-areas");
        if (v != null) {
            return v;
        }
        String t = d.getOrDefault("grid-template", d.get("grid"));
        return t != null && t.contains("\"") ? t : null;
    }

    static boolean subgridColumns(Map<String, String> d) {
        String v = colsRaw(d);
        return v != null && v.strip().toLowerCase(Locale.ROOT).startsWith("subgrid");
    }

    private static String autoFlowRaw(Map<String, String> d) {
        String v = d.getOrDefault("grid-auto-flow", "").strip().toLowerCase(Locale.ROOT);
        if (!v.isEmpty()) {
            return v;
        }
        String g = d.getOrDefault("grid", "").strip().toLowerCase(Locale.ROOT);
        int slash = g.indexOf('/');
        String head = slash >= 0 ? g.substring(0, slash) : g;
        return head.contains("dense") || head.contains("column") || head.contains("row") ? head : "";
    }

    private static boolean placementWanted(List<Element> items, Map<String, String> d, int columns, Look look,
            HtmlContext ctx) {
        String flow = autoFlowRaw(d);
        if (flow.contains("dense") || flow.contains("column")) {
            return true;
        }
        String areas = areasRaw(d);
        if (columns >= 2 && areas != null && areas.contains("\"")) {
            return true;
        }
        for (Element item : items) {
            if (rawPlaced(ctx.declared(item, look))) {
                return true;
            }
        }
        return false;
    }

    private static boolean rawPlaced(Map<String, String> cd) {
        try {
            if (Integer.parseInt(cd.getOrDefault("order", "0").strip()) != 0) {
                return true;
            }
        } catch (NumberFormatException ignored) {
        }
        String area = cd.get("grid-area");
        if (area != null && !area.strip().equalsIgnoreCase("auto") && !area.strip().isEmpty()) {
            return true;
        }
        for (String key : new String[] {"grid-column", "grid-row", "grid-column-start", "grid-column-end",
                "grid-row-start", "grid-row-end"}) {
            String v = cd.get(key);
            if (v == null) {
                continue;
            }
            for (String token : v.toLowerCase(Locale.ROOT).split("/")) {
                String t = token.strip();
                if (t.isEmpty() || t.equals("auto") || t.equals("span") || t.equals("span 1")) {
                    continue;
                }
                return true;
            }
        }
        return false;
    }

    private static Plan subgridPlan(List<Element> items, Map<String, String> d, Look look, float room,
            HtmlContext ctx, float gap) {
        float[] slice = ctx.inheritedTracks();
        if (slice == null || slice.length < 1) {
            return areas(items, areasRaw(d), look, room, ctx, gap);
        }
        return placedPlan(items, d, look, room, ctx, gap, slice.clone(), slice.length);
    }

    private static Map<String, int[]> areaRects(String template) {
        Map<String, int[]> rects = new LinkedHashMap<>();
        if (template == null) {
            return rects;
        }
        List<String[]> rows = new ArrayList<>();
        Matcher m = AREA_ROW.matcher(template);
        while (m.find() && rows.size() <= 24) {
            rows.add(m.group(1).strip().split("\\s+"));
        }
        if (rows.isEmpty()) {
            return rects;
        }
        int n = rows.get(0).length;
        if (rows.stream().anyMatch(r -> r.length != n)) {
            return null;
        }
        for (int r = 0; r < rows.size(); r++) {
            for (int c = 0; c < n; c++) {
                String name = rows.get(r)[c];
                if (name.matches("[.]+")) {
                    continue;
                }
                int[] rect = rects.get(name);
                if (rect == null) {
                    rects.put(name, new int[] {r, c, r + 1, c + 1});
                } else {
                    rect[0] = Math.min(rect[0], r);
                    rect[1] = Math.min(rect[1], c);
                    rect[2] = Math.max(rect[2], r + 1);
                    rect[3] = Math.max(rect[3], c + 1);
                }
            }
        }
        return rects;
    }

    private static List<String> expandTracks(String template, Look look, float room, Map<String, Integer> lineNames) {
        List<String> out = new ArrayList<>();
        if (template == null) {
            return out;
        }
        String t = template.strip().toLowerCase(Locale.ROOT);
        if (t.isEmpty() || t.equals("none") || t.startsWith("subgrid")) {
            return out;
        }
        expandInto(Css.tokens(t), look, room, out, lineNames, 0);
        return out;
    }

    private static void expandInto(List<String> tokens, Look look, float room, List<String> out,
            Map<String, Integer> lineNames, int depth) {
        if (depth > 8) {
            return;
        }
        for (String token : tokens) {
            if (out.size() > 4 * MAX_COLUMNS + 8) {
                return;
            }
            if (token.startsWith("[") && token.endsWith("]")) {
                for (String name : token.substring(1, token.length() - 1).strip().split("\\s+")) {
                    if (!name.isEmpty()) {
                        lineNames.putIfAbsent(name, out.size());
                    }
                }
            } else if (token.startsWith("repeat(") && token.endsWith(")")) {
                List<String> parts = Css.splitTopLevel(token.substring(7, token.length() - 1), ',');
                if (parts.size() < 2) {
                    continue;
                }
                String n = parts.get(0).strip();
                List<String> inner = Css.tokens(parts.get(1).strip());
                int times;
                if (n.matches("[0-9]{1,3}")) {
                    times = Integer.parseInt(n);
                } else {
                    times = autoRepeat(parts.get(1).strip(), look, room);
                }
                for (int i = 0; i < times && out.size() <= 4 * MAX_COLUMNS + 8; i++) {
                    expandInto(inner, look, room, out, lineNames, depth + 1);
                }
            } else if (!token.startsWith("[")) {
                out.add(token);
            }
        }
    }

    private static Integer lineIndex(String token, int explicitTracks, Map<String, Integer> names) {
        String t = token.strip().toLowerCase(Locale.ROOT);
        String[] words = t.split("\\s+");
        if (words.length == 2 && words[0].matches("[0-9]+")) {
            t = words[1];
        }
        try {
            int n = Integer.parseInt(t);
            if (n == 0) {
                return null;
            }
            return n > 0 ? n - 1 : Math.max(0, explicitTracks + 1 + n);
        } catch (NumberFormatException ignored) {
            return names.get(t);
        }
    }

    private static int[] axisSpan(String startTok, String endTok, int explicitTracks, Map<String, Integer> names) {
        String s = startTok == null ? "auto" : startTok.strip().toLowerCase(Locale.ROOT);
        String e = endTok == null ? "auto" : endTok.strip().toLowerCase(Locale.ROOT);
        Integer start = lineIndex(s, explicitTracks, names);
        Integer end = lineIndex(e, explicitTracks, names);
        Integer spanS = spanToken(s);
        Integer spanE = spanToken(e);
        if (start != null && spanE != null) {
            return new int[] {start, Math.max(1, Math.min(MAX_COLUMNS, spanE))};
        }
        if (end != null && spanS != null) {
            int span = Math.max(1, Math.min(MAX_COLUMNS, spanS));
            return new int[] {Math.max(0, end - span), span};
        }
        if (start != null && end != null) {
            return new int[] {start, Math.max(1, Math.min(MAX_COLUMNS, end - start))};
        }
        if (start != null) {
            return new int[] {start, 1};
        }
        if (end != null) {
            return new int[] {Math.max(0, end - 1), 1};
        }
        if (spanS != null) {
            return new int[] {-1, Math.max(1, Math.min(MAX_COLUMNS, spanS))};
        }
        if (spanE != null) {
            return new int[] {-1, Math.max(1, Math.min(MAX_COLUMNS, spanE))};
        }
        return new int[] {-1, 1};
    }

    private static Integer spanToken(String t) {
        if (!t.startsWith("span")) {
            return null;
        }
        String rest = t.substring(4).strip();
        if (rest.isEmpty()) {
            return 1;
        }
        try {
            return Integer.parseInt(rest.split("\\s+")[0]);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String[] axisTokens(Map<String, String> cd, String axis) {
        String start = cd.get("grid-" + axis + "-start");
        String end = cd.get("grid-" + axis + "-end");
        if (start != null || end != null) {
            return new String[] {start == null ? "auto" : start, end == null ? "auto" : end};
        }
        String v = cd.get("grid-" + axis);
        if (v != null) {
            String[] p = v.split("/", -1);
            return new String[] {p[0], p.length > 1 ? p[1] : "auto"};
        }
        return null;
    }

    private static Placed placedOf(Map<String, String> cd, int colsExplicit, int rowsExplicit,
            Map<String, Integer> colNames, Map<String, Integer> rowNames, Map<String, int[]> rects) {
        int order = 0;
        try {
            order = Integer.parseInt(cd.getOrDefault("order", "0").strip());
        } catch (NumberFormatException ignored) {
        }
        String[] colTok = axisTokens(cd, "column");
        String[] rowTok = axisTokens(cd, "row");
        String area = cd.get("grid-area");
        if (colTok == null && rowTok == null && area != null) {
            String a = area.strip().toLowerCase(Locale.ROOT);
            String[] p = a.split("/", -1);
            if (p.length == 1) {
                int[] rect = rects == null ? null : rects.get(p[0]);
                if (rect != null) {
                    return new Placed(rect[1], rect[3] - rect[1], rect[0], rect[2] - rect[0], order);
                }
                colTok = new String[] {p[0], "auto"};
                rowTok = new String[] {p[0], "auto"};
            } else {
                rowTok = new String[] {p[0], p.length > 2 ? p[2] : "auto"};
                colTok = new String[] {p[1], p.length > 3 ? p[3] : "auto"};
            }
        }
        if (colTok == null && rowTok == null && area != null) {
            colTok = new String[] {"auto", "auto"};
            rowTok = new String[] {"auto", "auto"};
        }
        for (String[] tok : new String[][] {colTok, rowTok}) {
            if (tok != null && rects != null) {
                String t = tok[0].strip().toLowerCase(Locale.ROOT);
                if (!t.equals("auto") && !t.startsWith("span") && rects.containsKey(t)
                        && tok[1].strip().equalsIgnoreCase("auto")) {
                    int[] rect = rects.get(t);
                    return new Placed(rect[1], rect[3] - rect[1], rect[0], rect[2] - rect[0], order);
                }
            }
        }
        int[] col = colTok == null ? new int[] {-1, 1}
                : axisSpan(colTok[0], colTok[1], colsExplicit, colNames);
        int[] row = rowTok == null ? new int[] {-1, 1}
                : axisSpan(rowTok[0], rowTok[1], rowsExplicit, rowNames);
        return new Placed(col[0], col[1], row[0], row[1], order);
    }

    private static Plan placedPlan(List<Element> items, Map<String, String> d, Look look, float room,
            HtmlContext ctx, float gap, float[] forcedWidths, int colsOverride) {
        Map<String, int[]> rects = areaRects(areasRaw(d));
        if (rects == null) {
            rects = Map.of();
        }
        Map<String, Integer> colNames = new LinkedHashMap<>();
        Map<String, Integer> rowNames = new LinkedHashMap<>();
        List<String> colTracks = expandTracks(colsRaw(d), look, room, colNames);
        List<String> rowTracks = expandTracks(rowsRaw(d), look, room, rowNames);
        int areasCols = rects.values().stream().mapToInt(r -> r[3]).max().orElse(0);
        int areasRows = rects.values().stream().mapToInt(r -> r[2]).max().orElse(0);
        int colsExplicit = colsOverride >= 0 ? colsOverride : Math.max(colTracks.size(), areasCols);
        int rowsExplicit = Math.max(rowTracks.size(), areasRows);
        for (Map.Entry<String, int[]> e : rects.entrySet()) {
            colNames.putIfAbsent(e.getKey() + "-start", e.getValue()[1]);
            colNames.putIfAbsent(e.getKey() + "-end", e.getValue()[3]);
            colNames.putIfAbsent(e.getKey(), e.getValue()[1]);
            rowNames.putIfAbsent(e.getKey() + "-start", e.getValue()[0]);
            rowNames.putIfAbsent(e.getKey() + "-end", e.getValue()[2]);
            rowNames.putIfAbsent(e.getKey(), e.getValue()[0]);
        }
        int n = items.size();
        Placed[] spec = new Placed[n];
        for (int i = 0; i < n; i++) {
            spec[i] = placedOf(ctx.declared(items.get(i), look), colsExplicit, rowsExplicit, colNames, rowNames,
                    rects);
            if (spec[i].colSpan() > MAX_COLUMNS || spec[i].rowSpan() > 24 || spec[i].rowStart() > 256
                    || spec[i].colStart() > MAX_COLUMNS) {
                return null;
            }
        }
        String flow = autoFlowRaw(d);
        boolean columnFlow = flow.contains("column");
        boolean dense = flow.contains("dense");
        List<Integer> seq = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            seq.add(i);
        }
        seq.sort(java.util.Comparator.comparingInt(i -> spec[i].order()));
        int[] posR = new int[n];
        int[] posC = new int[n];
        Arrays.fill(posR, -1);
        Arrays.fill(posC, -1);
        int coreColsExplicit = columnFlow ? rowsExplicit : colsExplicit;
        int[] cStart = new int[n];
        int[] cSpan = new int[n];
        int[] rStart = new int[n];
        int[] rSpan = new int[n];
        for (int i = 0; i < n; i++) {
            Placed p = spec[i];
            cStart[i] = columnFlow ? p.rowStart() : p.colStart();
            cSpan[i] = columnFlow ? p.rowSpan() : p.colSpan();
            rStart[i] = columnFlow ? p.colStart() : p.rowStart();
            rSpan[i] = columnFlow ? p.colSpan() : p.rowSpan();
        }
        Set<Long> occupied = new HashSet<>();
        for (int i : seq) {
            if (rStart[i] >= 0 && cStart[i] >= 0) {
                put(i, posR, posC, rStart[i], cStart[i]);
                mark(occupied, rStart[i], cStart[i], rSpan[i], cSpan[i]);
            }
        }
        Map<Integer, Integer> rowNext = new HashMap<>();
        for (int i : seq) {
            if (posR[i] >= 0 || rStart[i] < 0) {
                continue;
            }
            int c = dense ? 0 : rowNext.getOrDefault(rStart[i], 0);
            while (overlaps(occupied, rStart[i], c, rSpan[i], cSpan[i])) {
                c++;
            }
            put(i, posR, posC, rStart[i], c);
            mark(occupied, rStart[i], c, rSpan[i], cSpan[i]);
            if (!dense) {
                rowNext.put(rStart[i], c);
            }
        }
        int totalCoreCols = Math.max(1, coreColsExplicit);
        for (int i = 0; i < n; i++) {
            if (cStart[i] >= 0) {
                totalCoreCols = Math.max(totalCoreCols, cStart[i] + cSpan[i]);
            } else {
                totalCoreCols = Math.max(totalCoreCols, cSpan[i]);
            }
            if (posC[i] >= 0) {
                totalCoreCols = Math.max(totalCoreCols, posC[i] + cSpan[i]);
            }
        }
        if (totalCoreCols > MAX_COLUMNS) {
            return null;
        }
        int cursorR = 0;
        int cursorC = 0;
        for (int i : seq) {
            if (posR[i] >= 0) {
                continue;
            }
            if (cStart[i] >= 0) {
                int r = dense ? 0 : cursorR;
                if (!dense && cStart[i] < cursorC) {
                    r = cursorR + 1;
                }
                while (overlaps(occupied, r, cStart[i], rSpan[i], cSpan[i])) {
                    r++;
                }
                put(i, posR, posC, r, cStart[i]);
                mark(occupied, r, cStart[i], rSpan[i], cSpan[i]);
                cursorR = r;
                cursorC = cStart[i];
            } else if (dense) {
                int r = 0;
                int c = 0;
                while (true) {
                    if (c + cSpan[i] > totalCoreCols) {
                        r++;
                        c = 0;
                        continue;
                    }
                    if (!overlaps(occupied, r, c, rSpan[i], cSpan[i])) {
                        break;
                    }
                    c++;
                }
                put(i, posR, posC, r, c);
                mark(occupied, r, c, rSpan[i], cSpan[i]);
            } else {
                int r = cursorR;
                int c = cursorC;
                while (true) {
                    if (c + cSpan[i] > totalCoreCols) {
                        r++;
                        c = 0;
                        continue;
                    }
                    if (!overlaps(occupied, r, c, rSpan[i], cSpan[i])) {
                        break;
                    }
                    c++;
                }
                put(i, posR, posC, r, c);
                mark(occupied, r, c, rSpan[i], cSpan[i]);
                cursorR = r;
                cursorC = c;
            }
            if (posR[i] > 256) {
                return null;
            }
        }
        int totalCols = 0;
        int totalRows = 0;
        int[] oR = new int[n];
        int[] oC = new int[n];
        for (int i = 0; i < n; i++) {
            if (posR[i] < 0) {
                return null;
            }
            oR[i] = columnFlow ? posC[i] : posR[i];
            oC[i] = columnFlow ? posR[i] : posC[i];
            totalCols = Math.max(totalCols, oC[i] + spec[i].colSpan());
            totalRows = Math.max(totalRows, oR[i] + spec[i].rowSpan());
        }
        if (totalCols < 2 || totalCols > MAX_COLUMNS || totalRows > 256) {
            return null;
        }
        if (forcedWidths != null && totalCols > forcedWidths.length) {
            return null;
        }
        float[] widths = forcedWidths != null ? forcedWidths
                : trackWidths(d, colTracks, totalCols, items, oC, spec, look, room, ctx);
        if (widths == null) {
            return null;
        }
        for (int i = 0; i < n; i++) {
            float spanned = 0;
            for (int c = oC[i]; c < oC[i] + spec[i].colSpan() && c < widths.length; c++) {
                spanned += widths[c];
            }
            if (cramped(words(items.get(i)), spanned, look)) {
                return null;
            }
        }
        int[][] cover = new int[totalRows][Math.max(1, totalCols)];
        for (int[] row : cover) {
            Arrays.fill(row, -1);
        }
        for (int i = 0; i < n; i++) {
            for (int r = oR[i]; r < oR[i] + spec[i].rowSpan(); r++) {
                for (int c = oC[i]; c < oC[i] + spec[i].colSpan(); c++) {
                    if (r < totalRows && c < totalCols) {
                        cover[r][c] = i;
                    }
                }
            }
        }
        List<List<int[]>> matrix = new ArrayList<>();
        for (int r = 0; r < totalRows; r++) {
            List<int[]> cells = new ArrayList<>();
            for (int c = 0; c < totalCols; ) {
                int id = cover[r][c];
                int span = 1;
                while (c + span < totalCols && cover[r][c + span] == id) {
                    span++;
                }
                int flag = id >= 0 && oR[id] < r ? 2 : id >= 0 && spec[id].rowSpan() > 1 ? 1 : 0;
                cells.add(new int[] {id, span, flag});
                c += span;
            }
            matrix.add(cells);
        }
        return new Plan(items, false, totalCols, widths, gap, matrix);
    }

    private static void put(int i, int[] posR, int[] posC, int r, int c) {
        posR[i] = r;
        posC[i] = c;
    }

    private static boolean overlaps(Set<Long> occupied, int r, int c, int rowSpan, int colSpan) {
        for (int rr = r; rr < r + rowSpan; rr++) {
            for (int cc = c; cc < c + colSpan; cc++) {
                if (occupied.contains(((long) rr << 32) | (cc & 0xffffffffL))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void mark(Set<Long> occupied, int r, int c, int rowSpan, int colSpan) {
        for (int rr = r; rr < r + rowSpan; rr++) {
            for (int cc = c; cc < c + colSpan; cc++) {
                occupied.add(((long) rr << 32) | (cc & 0xffffffffL));
            }
        }
    }

    private static float[] trackWidths(Map<String, String> d, List<String> colTracks, int totalCols,
            List<Element> items, int[] oC, Placed[] spec, Look look, float room, HtmlContext ctx) {
        List<String> autoCols = new ArrayList<>();
        String autoRaw = d.get("grid-auto-columns");
        if (autoRaw != null) {
            expandInto(Css.tokens(autoRaw.strip().toLowerCase(Locale.ROOT)), look, room, autoCols, new HashMap<>(), 0);
        }
        if (autoCols.isEmpty()) {
            autoCols.add("auto");
        }
        float[] widths = new float[totalCols];
        float[] weight = new float[totalCols];
        float fixed = 0;
        for (int c = 0; c < totalCols; c++) {
            String tr = c < colTracks.size() ? colTracks.get(c) : autoCols.get((c - colTracks.size()) % autoCols.size());
            Float pt = null;
            if (tr.startsWith("minmax(") && tr.endsWith(")")) {
                List<String> parts = Css.splitTopLevel(tr.substring(7, tr.length() - 1), ',');
                if (parts.size() >= 2) {
                    String max = parts.get(1).strip();
                    if (max.endsWith("fr")) {
                        weight[c] = number(max.substring(0, max.length() - 2));
                    } else {
                        pt = Css.length(max, look.size, room);
                        if (pt == null) {
                            pt = Css.length(parts.get(0).strip(), look.size, room);
                        }
                    }
                }
            } else if (tr.startsWith("fit-content(")) {
                pt = Css.length(tr.substring(12, tr.length() - 1), look.size, room);
            } else if (tr.endsWith("fr")) {
                weight[c] = number(tr.substring(0, tr.length() - 2));
            } else if (!tr.equals("auto") && !tr.equals("min-content") && !tr.equals("max-content")
                    && !tr.equals("content")) {
                pt = Css.length(tr, look.size, room);
            }
            if (pt != null && pt > 0) {
                widths[c] = pt;
                fixed += pt;
            } else if (weight[c] <= 0) {
                float longest = 0;
                for (int i = 0; i < items.size(); i++) {
                    if (oC[i] == c && spec[i].colSpan() == 1) {
                        longest = Math.max(longest, text(items.get(i), 200).length());
                    }
                }
                weight[c] = longest > 0 ? Math.max(0.5f, Math.min(3f, longest / 60f)) : 1f;
            }
        }
        float weights = 0;
        for (float w : weight) {
            weights += w;
        }
        if (fixed > room && fixed > 0) {
            float scale = room / fixed;
            for (int c = 0; c < totalCols; c++) {
                widths[c] = Math.max(1, widths[c] * scale);
            }
            return widths;
        }
        float rest = Math.max(0, room - fixed);
        for (int c = 0; c < totalCols; c++) {
            if (widths[c] <= 0 && weight[c] > 0) {
                widths[c] = rest * weight[c] / Math.max(0.01f, weights);
            }
        }
        for (int c = 0; c < totalCols; c++) {
            widths[c] = Math.max(1, widths[c]);
        }
        return widths;
    }

    /** The longest word of an item's text, and how long that text is, both capped at 2,000 characters. */
    private record Words(int longest, int length) {}

    private static Words words(Element item) {
        String text = text(item, 2_000);
        int longest = 0;
        int run = 0;
        for (int i = 0; i < text.length(); i++) {
            run = Character.isWhitespace(text.charAt(i)) ? 0 : run + 1;
            longest = Math.max(longest, run);
        }
        return new Words(longest, text.length());
    }

    private static boolean cramped(List<Words> words, float[] widths, Look look) {
        for (int i = 0; i < words.size(); i++) {
            if (cramped(words.get(i), widths[i % widths.length], look)) {
                return true;
            }
        }
        return false;
    }

    // Too narrow for its words reads worse than stacked; prose needs room as cards pad text and enlarge headings
    private static boolean cramped(Words words, float w, Look look) {
        return w < Math.min(words.longest(), 14) * look.size * 0.5f || w < 90 && words.length() > 30;
    }

    // Rows of named areas: an item spans the columns and rows its name fills, as the page's grid places it
    private static Plan areas(List<Element> items, String template, Look look, float room, HtmlContext ctx, float gap) {
        List<String[]> rows = new ArrayList<>();
        if (template != null) {
            Matcher m = AREA_ROW.matcher(template);
            while (m.find() && rows.size() <= 24) {
                rows.add(m.group(1).strip().split("\\s+"));
            }
        }
        int n = rows.isEmpty() ? 0 : rows.get(0).length;
        if (n < 2 || n > MAX_COLUMNS || rows.size() > 24 || rows.stream().anyMatch(r -> r.length != n)) {
            return null;
        }
        Map<String, Integer> owner = owners(items, rows, look, ctx);
        if (owner.isEmpty()) {
            return null;
        }
        List<List<int[]>> out = new ArrayList<>();
        Set<String> started = new HashSet<>();
        for (int r = 0; r < rows.size(); r++) {
            String[] row = rows.get(r);
            List<int[]> cells = new ArrayList<>();
            for (int c = 0; c < n; ) {
                int span = 1;
                while (c + span < n && row[c + span].equals(row[c])) {
                    span++;
                }
                Integer item = owner.get(row[c]);
                if (item == null) {
                    cells.add(new int[] {-1, span, 0});
                } else if (!started.add(row[c])) {
                    cells.add(new int[] {-1, span, 2});
                } else {
                    if (cramped(words(items.get(item)), room * span / n, look)) {
                        return null;
                    }
                    boolean down = r + 1 < rows.size() && Arrays.asList(rows.get(r + 1)).contains(row[c]);
                    cells.add(new int[] {item, span, down ? 1 : 0});
                }
                c += span;
            }
            out.add(cells);
        }
        List<int[]> rest = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            if (!owner.containsValue(i)) {
                rest.add(new int[] {i, 1, 0});
            }
            if (rest.size() == n || i == items.size() - 1 && !rest.isEmpty()) {
                while (rest.size() < n) {
                    rest.add(new int[] {-1, 1, 0});
                }
                out.add(rest);
                rest = new ArrayList<>();
            }
        }
        float[] widths = new float[n];
        Arrays.fill(widths, room / n);
        return new Plan(items, false, n, widths, gap, out);
    }

    // Each area's item: one naming it in grid-area, else the next unplaced item in the order the names appear
    private static Map<String, Integer> owners(List<Element> items, List<String[]> rows, Look look, HtmlContext ctx) {
        Set<String> names = new LinkedHashSet<>();
        for (String[] row : rows) {
            for (String t : row) {
                if (!t.matches("[.]+")) {
                    names.add(t);
                }
            }
        }
        Map<String, Integer> owner = new HashMap<>();
        boolean[] placed = new boolean[items.size()];
        for (int i = 0; i < items.size(); i++) {
            String area = ctx.declared(items.get(i), look).getOrDefault("grid-area", "").split("/")[0].strip();
            if (names.contains(area) && !owner.containsKey(area)) {
                owner.put(area, i);
                placed[i] = true;
            }
        }
        int next = 0;
        for (String name : names) {
            while (next < items.size() && placed[next]) {
                next++;
            }
            if (!owner.containsKey(name) && next < items.size()) {
                owner.put(name, next);
                placed[next] = true;
            }
        }
        return owner;
    }

    // At most cap characters of an element's text: a deep page asks this of every container, so it stops early
    static String text(Element e, int cap) {
        StringBuilder sb = new StringBuilder();
        java.util.ArrayDeque<Node> stack = new java.util.ArrayDeque<>();
        stack.push(e);
        while (!stack.isEmpty() && sb.length() < cap) {
            Node n = stack.pop();
            if (n instanceof TextNode t) {
                sb.append(t.text());
            } else {
                for (int i = n.childNodeSize() - 1; i >= 0; i--) {
                    stack.push(n.childNode(i));
                }
            }
        }
        return sb.length() > cap ? sb.substring(0, cap) : sb.toString();
    }

    private static boolean visible(Element c, Look look, HtmlContext ctx) {
        if (c.hasAttr("hidden") || Flow.SKIPPED.contains(c.normalName())) {
            return false;
        }
        Map<String, String> cd = ctx.declared(c, look);
        if ("none".equalsIgnoreCase(cd.getOrDefault("display", "").strip())) {
            return false;
        }
        String position = cd.getOrDefault("position", "").strip().toLowerCase(Locale.ROOT);
        return !position.equals("absolute") && !position.equals("fixed") && !Hidden.visually(cd, look.size);
    }

    static boolean framed(List<Element> items, Look look, HtmlContext ctx) {
        for (Element c : items) {
            if (framed(ctx.declared(c, look))) {
                return true;
            }
        }
        return false;
    }

    static boolean framed(Map<String, String> cd) {
        int edges = 0;
        for (String side : new String[] {"top", "bottom", "left", "right"}) {
            edges += BoxCss.border(cd, side) > 0 ? 1 : 0;
        }
        Integer fill = Css.color(cd.get("background-color"));
        String shadow = cd.getOrDefault("box-shadow", "none").strip().toLowerCase(Locale.ROOT);
        return edges >= 3 || fill != null && fill >= 0 && fill != 0xFFFFFF
                || !shadow.isEmpty() && !shadow.equals("none") && !shadow.startsWith("inset");
    }

    private static boolean placed(List<Element> items, Look look, HtmlContext ctx) {
        for (Element c : items) {
            Map<String, String> cd = ctx.declared(c, look);
            if (grows(cd) || size(cd.getOrDefault("flex-basis", cd.get("width")), look, 1000) != null) {
                return true;
            }
        }
        return false;
    }

    private static boolean allShort(List<Element> items) {
        for (Element c : items) {
            if (text(c, SHORT_ITEM + 1).length() > SHORT_ITEM || !c.select(BLOCKS).isEmpty() || Controls.holdsBox(c)) {
                return false;
            }
        }
        return true;
    }

    static float gap(Map<String, String> d, Look look) {
        String g = d.getOrDefault("column-gap", d.get("gap"));
        if (g == null) {
            return 0;
        }
        List<String> parts = Css.tokens(g);
        if (parts.isEmpty()) {
            return 0;
        }
        Float pt = Css.length(parts.get(parts.size() - 1), look.size, 0);
        return pt == null ? 0 : Math.max(0, Math.min(72, pt));
    }

    // Wrapping rows hold as many items as fit at their basis or width
    private static int wrapColumns(List<Element> items, Look look, float room, HtmlContext ctx, int most,
            int unsized) {
        float used = 0;
        int fit = 0;
        for (Element item : items) {
            Map<String, String> cd = ctx.declared(item, look);
            Float basis = size(cd.getOrDefault("flex-basis", cd.get("width")), look, room);
            if (basis == null || basis <= 0) {
                basis = size(cd.get("min-width"), look, room);
            }
            if (basis == null || basis <= 0) {
                return fit == 0 ? Math.min(most, unsized) : Math.max(1, Math.min(most, fit));
            }
            if (fit > 0 && used + basis > room * 1.001f || fit >= most) {
                break;
            }
            used += basis;
            fit++;
        }
        return Math.max(1, Math.min(most, fit));
    }

    static int gridColumns(String template, Look look, float room) {
        if (template == null) {
            return 1;
        }
        String t = template.strip().toLowerCase(Locale.ROOT);
        if (t.isEmpty() || t.equals("none") || t.startsWith("subgrid")) {
            return 1;
        }
        int count = 0;
        for (String token : tracks(t)) {
            if (token.startsWith("repeat(") && token.endsWith(")") && token.length() > 8) {
                String inner = token.substring(7, token.length() - 1);
                List<String> parts = Css.splitTopLevel(inner, ',');
                if (parts.size() < 2) {
                    continue;
                }
                String n = parts.get(0).strip();
                int tracksEach = Math.max(1, tracks(parts.get(1).strip()).size());
                if (n.matches("[0-9]{1,3}")) {
                    count += Integer.parseInt(n) * tracksEach;
                } else {
                    count += autoRepeat(parts.get(1).strip(), look, room);
                }
            } else if (!token.startsWith("[")) {
                count++;
            }
        }
        return Math.min(count, MAX_COLUMNS);
    }

    private static final Pattern AREA_ROW = Pattern.compile("\"([^\"]{0,500})\"");

    private static int autoRepeat(String track, Look look, float room) {
        String min = track;
        if (track.startsWith("minmax(") && track.endsWith(")") && track.length() > 8) {
            min = Css.splitTopLevel(track.substring(7, track.length() - 1), ',').get(0).strip();
        }
        Float pt = Css.length(min, look.size, room);
        return pt == null || pt <= 0 ? 1 : Math.max(1, (int) Math.floor(room / pt));
    }

    private static List<String> tracks(String t) {
        return Css.tokens(t);
    }

    private static float[] widths(List<Element> items, int columns, Look look, float room, HtmlContext ctx,
            Map<String, String> grid) {
        float[] w = new float[columns];
        float[] weight = new float[columns];
        if (grid != null && grid.get("grid-template-columns") != null) {
            List<String> list = tracks(grid.get("grid-template-columns").strip().toLowerCase(Locale.ROOT));
            if (list.size() == columns) {
                for (int c = 0; c < columns; c++) {
                    String tr = list.get(c);
                    if (tr.endsWith("fr")) {
                        weight[c] = number(tr.substring(0, tr.length() - 2));
                    } else {
                        Float pt = Css.length(tr, look.size, room);
                        w[c] = pt == null ? 0 : pt;
                    }
                }
            }
        } else {
            for (int c = 0; c < columns && c < items.size(); c++) {
                Map<String, String> cd = ctx.declared(items.get(c), look);
                Float pt = size(cd.getOrDefault("flex-basis", cd.get("width")), look, room);
                if (pt != null && pt >= room * 0.8f) {
                    // an item as wide as the row means a column layout in practice
                    return null;
                }
                if (pt != null && pt > 0) {
                    w[c] = pt;
                } else {
                    weight[c] = grows(cd) ? 3f : Math.max(0.5f, Math.min(3f, text(items.get(c), 200).length() / 60f));
                }
            }
        }
        float fixed = 0;
        float weights = 0;
        for (int c = 0; c < columns; c++) {
            fixed += w[c];
            weights += weight[c] > 0 || w[c] > 0 ? weight[c] : 1;
        }
        float rest = Math.max(0, room - fixed);
        for (int c = 0; c < columns; c++) {
            if (w[c] <= 0) {
                w[c] = rest * (weight[c] > 0 ? weight[c] : 1) / Math.max(0.01f, weights);
            }
        }
        float sum = 0;
        for (float v : w) {
            sum += v;
        }
        for (int c = 0; c < columns; c++) {
            w[c] = Math.max(24, w[c] * room / Math.max(1, sum));
        }
        return w;
    }

    static List<Paragraph.TabStop> stops(Plan plan, Map<String, String> d, Look look, float room, HtmlContext ctx) {
        List<Element> items = plan.items();
        int n = items.size();
        float[] width = new float[n];
        float[] grow = new float[n];
        boolean[] sized = new boolean[n];
        Paragraph.Align[] align = new Paragraph.Align[n];
        String justify = d.getOrDefault("justify-content", "normal").strip().toLowerCase(Locale.ROOT);
        boolean moved = !Set.of("normal", "flex-start", "start", "left", "stretch").contains(justify);
        float total = plan.gap() * (n - 1);
        for (int i = 0; i < n; i++) {
            Map<String, String> cd = ctx.declared(items.get(i), look);
            Look il = look.child(cd, room, false);
            String[] flex = flex(cd);
            grow[i] = number(flex[0]);
            Float basis = size(flex[1], look, room);
            if (basis == null) {
                basis = size(cd.get("width"), look, room);
            }
            float content = widestLine(items.get(i), il, ctx) * il.size * 0.5f
                    + side(cd, il, "left") + side(cd, il, "right");
            sized[i] = basis != null;
            width[i] = basis == null ? content : Math.max(basis, flex[1].equals("0") ? 0 : content * 0.5f);
            align[i] = il.align;
            moved |= grow[i] > 0 || basis != null;
            total += width[i];
        }
        float free = room - total;
        if (!moved || free < 0) {
            return null;
        }
        float grows = 0;
        for (float g : grow) {
            grows += g;
        }
        float lead = 0;
        float between = plan.gap();
        if (grows > 0) {
            for (int i = 0; i < n; i++) {
                width[i] += free * grow[i] / grows;
            }
        } else {
            switch (justify) {
                case "flex-end", "end", "right" -> lead = free;
                case "center" -> lead = free / 2;
                case "space-between" -> between += free / (n - 1);
                case "space-around" -> {
                    lead = free / n / 2;
                    between += free / n;
                }
                case "space-evenly" -> {
                    lead = free / (n + 1);
                    between += free / (n + 1);
                }
                default -> { }
            }
        }
        List<Paragraph.TabStop> stops = new ArrayList<>();
        float x = lead;
        for (int i = 0; i < n; i++) {
            float end = x + width[i];
            Paragraph.TabStop.Kind kind;
            if (sized[i] || grow[i] > 0) {
                kind = switch (align[i]) {
                    case RIGHT -> Paragraph.TabStop.Kind.RIGHT;
                    case CENTER -> Paragraph.TabStop.Kind.CENTER;
                    default -> Paragraph.TabStop.Kind.LEFT;
                };
            } else if (i == n - 1 && room - end < 1 || justify.equals("flex-end") || justify.equals("end")) {
                kind = Paragraph.TabStop.Kind.RIGHT;
            } else if (i > 0 || x >= 1) {
                kind = Paragraph.TabStop.Kind.CENTER;
            } else {
                kind = Paragraph.TabStop.Kind.LEFT;
            }
            float pos = switch (kind) {
                case RIGHT -> end;
                case CENTER -> x + width[i] / 2;
                default -> x;
            };
            stops.add(kind == Paragraph.TabStop.Kind.LEFT && pos < 1 ? null : new Paragraph.TabStop(pos, kind, (char) 0));
            x = end + between;
        }
        return stops;
    }

    private static String[] flex(Map<String, String> cd) {
        String grow = cd.getOrDefault("flex-grow", "0").strip();
        String basis = cd.getOrDefault("flex-basis", "auto").strip();
        String flex = cd.getOrDefault("flex", "").strip().toLowerCase(Locale.ROOT);
        if (flex.equals("auto")) {
            return new String[] {"1", "auto"};
        }
        if (flex.equals("none") || flex.equals("initial")) {
            return new String[] {"0", "auto"};
        }
        List<String> parts = Css.tokens(flex);
        if (!parts.isEmpty()) {
            boolean number = parts.get(0).matches("[0-9.]+");
            grow = number ? parts.get(0) : "1";
            basis = number ? "0" : parts.get(0);
            if (parts.size() > 1 && !parts.get(parts.size() - 1).matches("[0-9.]+")) {
                basis = parts.get(parts.size() - 1);
            }
        }
        return new String[] {grow, basis};
    }

    static boolean stacks(Element e, String tag, Map<String, String> d, Look parentLook, HtmlContext ctx) {
        Element parent = e.parent();
        if (parent != null) {
            Map<String, String> pd = ctx.declared(parent, parentLook);
            String shown = pd.getOrDefault("display", "").strip().toLowerCase(Locale.ROOT);
            if (shown.endsWith("flex") || shown.endsWith("grid")) {
                return shown.endsWith("flex")
                        && pd.getOrDefault("flex-direction", "row").strip().toLowerCase(Locale.ROOT).startsWith("column");
            }
        }
        String own = d.getOrDefault("display", Flow.BLOCKS.contains(tag) ? "block" : "inline").strip()
                .toLowerCase(Locale.ROOT);
        return !own.startsWith("inline") && !own.equals("contents") && !own.equals("none");
    }

    private static int widestLine(Element item, Look look, HtmlContext ctx) {
        int widest = 0;
        int line = 0;
        java.util.ArrayDeque<Node> stack = new java.util.ArrayDeque<>();
        for (int i = item.childNodeSize() - 1; i >= 0; i--) {
            stack.push(item.childNode(i));
        }
        int seen = 0;
        while (!stack.isEmpty() && seen++ < 2_000) {
            Node n = stack.pop();
            if (n instanceof TextNode t) {
                line += t.text().strip().length() + (t.text().isBlank() ? 0 : 1);
            } else if (n instanceof Element c) {
                String tag = c.normalName();
                if (tag.equals("br") || stacks(c, tag, ctx.declared(c, look), look, ctx)) {
                    widest = Math.max(widest, line);
                    line = 0;
                }
                for (int i = c.childNodeSize() - 1; i >= 0; i--) {
                    stack.push(c.childNode(i));
                }
            }
        }
        return Math.max(widest, line);
    }

    static Plan inlineBlocks(Element e, Look look, float room, HtmlContext ctx) {
        Elements kids = e.children();
        if (kids.size() < 2 || kids.size() > 64 || !"inline-block".equals(display(kids.first(), look, ctx))) {
            return null;
        }
        List<Element> items = new ArrayList<>();
        if (!items(e, look, ctx, items, 0) || items.size() < 2) {
            return null;
        }
        float[] own = new float[items.size()];
        for (int i = 0; i < items.size(); i++) {
            Element item = items.get(i);
            if (!"inline-block".equals(display(item, look, ctx))) {
                return null;
            }
            Float w = boxWidth(item, look, ctx, room, 0);
            if (w == null || w <= 0 || w > room) {
                return null;
            }
            own[i] = w;
        }
        int columns = 0;
        float used = 0;
        while (columns < own.length && columns < MAX_COLUMNS && used + own[columns] <= room * 1.001f) {
            used += own[columns];
            columns++;
        }
        if (columns < 2) {
            return null;
        }
        float[] widths = new float[columns];
        for (int i = 0; i < own.length; i++) {
            widths[i % columns] = Math.max(widths[i % columns], own[i]);
        }
        return new Plan(items, false, columns, widths, 0);
    }

    private static String display(Element e, Look look, HtmlContext ctx) {
        return ctx.declared(e, look).getOrDefault("display", "").strip().toLowerCase(Locale.ROOT);
    }

    private static Float boxWidth(Element e, Look look, HtmlContext ctx, float room, int depth) {
        Map<String, String> d = ctx.declared(e, look);
        float sides = side(d, look, "left") + side(d, look, "right");
        Float w = size(d.get("width"), look, room);
        if (w != null && w > 0) {
            return w + sides;
        }
        if (depth >= 4 || !e.ownText().isBlank()) {
            return null;
        }
        Elements kids = e.children();
        if (e.normalName().equals("tr")) {
            float sum = 0;
            for (Element td : kids) {
                Float c = boxWidth(td, look, ctx, room, depth + 1);
                if (c == null) {
                    return null;
                }
                sum += c;
            }
            return kids.isEmpty() ? null : sum + sides;
        }
        if (e.normalName().equals("table") || e.normalName().equals("tbody")) {
            Element first = e.selectFirst("> tbody > tr, > tr");
            Float c = first == null ? null : boxWidth(first, look, ctx, room, depth + 1);
            return c == null ? null : c + sides;
        }
        if (kids.size() != 1) {
            return null;
        }
        Float c = boxWidth(kids.first(), look, ctx, room, depth + 1);
        return c == null ? null : c + sides;
    }

    private static float side(Map<String, String> cd, Look look, String side) {
        return Math.max(0, BoxCss.length(cd.get("margin-" + side), look.size, 0))
                + Math.max(0, BoxCss.length(cd.get("padding-" + side), look.size, 0));
    }

    private static boolean grows(Map<String, String> cd) {
        String flex = cd.getOrDefault("flex", cd.getOrDefault("flex-grow", "")).strip();
        return !flex.isEmpty() && !flex.startsWith("0") && !flex.equals("none") && !flex.equals("initial");
    }

    private static float number(String s) {
        try {
            float v = Float.parseFloat(s.strip());
            return Float.isNaN(v) ? 1 : Math.max(0, Math.min(1e6f, v));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private static Float size(String v, Look look, float room) {
        if (v == null || v.equalsIgnoreCase("auto") || v.equalsIgnoreCase("content")) {
            return null;
        }
        Float pt = Css.length(v, look.size, room);
        return pt == null ? null : Math.min(pt, room);
    }
}
