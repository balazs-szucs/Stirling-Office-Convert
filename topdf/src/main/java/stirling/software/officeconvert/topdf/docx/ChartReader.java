package stirling.software.officeconvert.topdf.docx;

import java.awt.Color;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;

import stirling.software.officeconvert.topdf.io.Relationship;
import stirling.software.officeconvert.topdf.pdf.Stroke;

final class ChartReader {

    static final Color TEXT = new Color(0x595959);

    static final Color GRID = new Color(0xD9D9D9);

    // Office's automatic colour for axis lines and gridlines that carry no formatting of their own
    static final Color AUTO_LINE = new Color(0x868686);

    private static final int MAX_POINTS = 4096;

    private static final int MAX_SERIES = 256;

    static final int MAX_TEXT_CHARS = 4096;

    private final Theme theme;

    private final Color defaultFill;

    private final Color defaultBorder;

    // The embedded workbook is loaded lazily, only when a cache actually misses, and at most once
    private Supplier<ChartWorkbook> workbookLoader;

    private ChartWorkbook workbook;

    private boolean workbookLoaded;

    private ChartWorkbook workbook() {
        if (!workbookLoaded) {
            workbookLoaded = true;
            workbook = workbookLoader == null ? null : workbookLoader.get();
        }
        return workbook;
    }

    private ChartReader(Theme theme, Color defaultFill, Color defaultBorder) {
        this.theme = theme;
        this.defaultFill = defaultFill;
        this.defaultBorder = defaultBorder;
    }

    static Chart read(DocxPackage pkg, String part, XEl graphicData) {
        XEl ref = graphicData.child("c:chart");
        if (ref == null) {
            return null;
        }
        Relationship r = pkg.relationship(part, ref.attr("r:id"));
        String key = r == null || r.part() == null ? null : r.part();
        List<Chart> known = key == null ? null : pkg.charts.get(key);
        if (known != null) {
            return known.isEmpty() ? null : known.get(0);
        }
        Chart chart = null;
        try {
            XEl root = pkg.partXml(r);
            // Word frames a chart area that has no formatting of its own in the automatic line colour
            chart = root == null || !root.is("c:chartSpace") ? null
                    : new ChartReader(pkg.theme, Color.WHITE, AUTO_LINE).chart(root);
        } catch (IOException | RuntimeException e) {
            pkg.job.warn("A chart could not be read: " + e.getMessage());
        }
        if (key != null) {
            pkg.charts.put(key, chart == null ? List.of() : List.of(chart));
        }
        return chart;
    }

    static Chart read(XEl root, Theme theme) {
        return read(root, theme, (Supplier<ChartWorkbook>) null);
    }

    static Chart read(XEl root, Theme theme, ChartWorkbook workbook) {
        return read(root, theme, () -> workbook);
    }

    static Chart read(XEl root, Theme theme, Supplier<ChartWorkbook> workbook) {
        if (root == null || !root.is("c:chartSpace")) {
            return null;
        }
        ChartReader reader = new ChartReader(theme, Color.WHITE, GRID);
        reader.workbookLoader = workbook;
        return reader.chart(root);
    }

    private Stroke defaultBorder() {
        return defaultBorder == null ? null : Stroke.solid(0.75f, defaultBorder);
    }

    // PowerPoint leaves a chart area without formatting of its own unfilled and unframed on the slide
    static Chart readSlide(XEl root, Theme theme) {
        return readSlide(root, theme, (Supplier<ChartWorkbook>) null);
    }

    static Chart readSlide(XEl root, Theme theme, ChartWorkbook workbook) {
        return readSlide(root, theme, () -> workbook);
    }

    static Chart readSlide(XEl root, Theme theme, Supplier<ChartWorkbook> workbook) {
        if (root == null || !root.is("c:chartSpace")) {
            return null;
        }
        ChartReader reader = new ChartReader(theme, null, null);
        reader.workbookLoader = workbook;
        return reader.chart(root);
    }

    private Chart chart(XEl space) {
        XEl chart = space.child("c:chart");
        if (chart == null) {
            return null;
        }
        float textSize = size(space.child("c:txPr"), 10);
        String font = font(space.child("c:txPr"));
        XEl plot = chart.child("c:plotArea");
        List<Chart.Group> groups = new ArrayList<>();
        List<String> categories = new ArrayList<>();
        Chart.Axis values = null;
        Chart.Axis cats = null;
        Chart.Layout plotLayout = null;
        Color plotFill = null;
        Stroke plotBorder = null;
        date1904 = space.child("c:date1904") != null && Ooxml.flag(space.child("c:date1904").val(), true);
        if (plot != null) {
            List<XEl> valAxes = plot.children("c:valAx");
            XEl valAx = valAxes.isEmpty() ? null : valAxes.get(0);
            XEl catAx = plot.child("c:catAx");
            if (catAx == null) {
                catAx = plot.child("c:dateAx");
            }
            boolean scatter = false;
            if (catAx == null && valAxes.size() > 1) {
                // a scatter chart has two value axes; x runs along the bottom or top
                scatter = true;
                catAx = valAxes.get(0);
                valAx = valAxes.get(1);
                if (vertical(catAx) && !vertical(valAx)) {
                    catAx = valAxes.get(1);
                    valAx = valAxes.get(0);
                }
            }
            XEl second = null;
            String primaryId = null;
            for (XEl k : plot.kids) {
                Chart.Group g = group(k, categories);
                if (g == null) {
                    continue;
                }
                XEl own = scatter ? null : valueAxisOf(k, valAxes);
                if (own != null && primaryId == null) {
                    primaryId = axisId(own);
                    valAx = own;
                } else if (own != null && !axisId(own).equals(primaryId)) {
                    second = own;
                    g = g.onSecondary();
                }
                groups.add(g);
            }
            boolean midCat = valAx != null && valAx.child("c:crossBetween") != null
                    && "midCat".equals(valAx.child("c:crossBetween").val());
            values = axis(valAx, textSize, false);
            cats = axis(catAx, textSize, midCat);
            secondary = second == null ? null : axis(second, textSize, false);
            plotLayout = layout(plot.child("c:layout"));
            XEl pp = plot.child("c:spPr");
            if (pp != null) {
                plotFill = pp.child("a:noFill") != null ? null : fill(pp);
                plotBorder = line(pp);
            }
        }
        Chart.Text title = title(chart, groups, space.child("c:txPr"));
        Chart.Legend legend = null;
        XEl lg = chart.child("c:legend");
        if (lg != null) {
            XEl pos = lg.child("c:legendPos");
            legend = new Chart.Legend(pos == null ? "r" : pos.attr("val", "r"), size(lg.child("c:txPr"), textSize),
                    layout(lg.child("c:layout")), ownFont(lg.child("c:txPr")),
                    lg.child("c:spPr") == null || lg.child("c:spPr").child("a:noFill") != null ? null
                            : fill(lg.child("c:spPr")),
                    lg.child("c:spPr") == null ? null : line(lg.child("c:spPr")));
        }
        XEl spPr = space.child("c:spPr");
        Color fill = spPr == null ? defaultFill : fill(spPr);
        Stroke border = spPr == null ? defaultBorder() : line(spPr);
        XEl table = chart.child("c:plotArea") == null ? null : chart.child("c:plotArea").child("c:dTable");
        Chart.DataTable dataTable = table == null ? null : new Chart.DataTable(on(table, "c:showHorzBorder", false),
                on(table, "c:showVertBorder", false), on(table, "c:showOutline", false),
                on(table, "c:showKeys", false));
        return new Chart(title, groups, categories, legend, values, cats, fill, border, font, textSize,
                color(space.child("c:txPr"), Color.BLACK), plotLayout, plotFill, plotBorder, date1904, secondary,
                marked(space, Charts.TIGHT_SCALE), dataTable);
    }

    private Chart.Axis secondary;

    private static boolean vertical(XEl ax) {
        XEl pos = ax.child("c:axPos");
        String v = pos == null ? "l" : pos.attr("val", "l");
        return v.equals("l") || v.equals("r");
    }

    private static String axisId(XEl ax) {
        XEl id = ax.child("c:axId");
        return id == null ? "" : String.valueOf(id.val());
    }

    private static XEl valueAxisOf(XEl group, List<XEl> valAxes) {
        for (XEl id : group.children("c:axId")) {
            for (XEl ax : valAxes) {
                if (axisId(ax).equals(String.valueOf(id.val()))) {
                    return ax;
                }
            }
        }
        return null;
    }

    private boolean date1904;

    static Chart.Layout layout(XEl layout) {
        XEl m = layout == null ? null : layout.child("c:manualLayout");
        if (m == null) {
            return null;
        }
        Double x = decimal(m.child("c:x"));
        Double y = decimal(m.child("c:y"));
        Double w = decimal(m.child("c:w"));
        Double h = decimal(m.child("c:h"));
        if (x == null || y == null || w == null || h == null) {
            return null;
        }
        boolean inner = m.child("c:layoutTarget") != null && "inner".equals(m.child("c:layoutTarget").val());
        boolean xEdge = m.child("c:xMode") != null && "edge".equals(m.child("c:xMode").val());
        boolean yEdge = m.child("c:yMode") != null && "edge".equals(m.child("c:yMode").val());
        boolean wEdge = m.child("c:wMode") != null && "edge".equals(m.child("c:wMode").val());
        boolean hEdge = m.child("c:hMode") != null && "edge".equals(m.child("c:hMode").val());
        double ww = wEdge ? w - x : w;
        double hh = hEdge ? h - y : h;
        if (!(ww > 0.01 && hh > 0.01 && ww <= 1.5 && hh <= 1.5 && Math.abs(x) <= 1.5 && Math.abs(y) <= 1.5)) {
            return null;
        }
        return new Chart.Layout(inner, xEdge, yEdge, x.floatValue(), y.floatValue(), (float) ww, (float) hh);
    }

    // A chart whose own text size is set shows an unstyled title in bold at 1.2 times that size, as Office does
    private Chart.Text title(XEl chart, List<Chart.Group> groups, XEl global) {
        XEl t = chart.child("c:title");
        if (t == null) {
            return null;
        }
        float base = size(global, -1);
        return base > 0 ? titleText(t, base * 1.2f, true, groups) : titleText(t, 14, false, groups);
    }

    private Chart.Text titleText(XEl t, float defaultSize, boolean defaultBold, List<Chart.Group> groups) {
        float size = size(t.child("c:txPr"), defaultSize);
        Color color = color(t.child("c:txPr"), Color.BLACK);
        boolean bold = bold(t.child("c:txPr"), defaultBold);
        XEl rich = t.path("c:tx", "c:rich");
        String text = null;
        if (rich != null) {
            StringBuilder sb = new StringBuilder();
            for (XEl p : rich.children("a:p")) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                XEl ppr = p.path("a:pPr", "a:defRPr");
                if (ppr != null) {
                    size = sz(ppr, size);
                    bold = Ooxml.flag(ppr.attr("b"), bold);
                    Color c = Colors.drawing(ppr.child("a:solidFill"), theme, null);
                    color = c == null ? color : c;
                }
                for (XEl r : p.kids) {
                    if (r.is("a:r") || r.is("a:fld")) {
                        XEl rpr = r.child("a:rPr");
                        if (rpr != null) {
                            size = sz(rpr, size);
                        }
                        XEl tt = r.child("a:t");
                        if (tt != null) {
                            sb.append(tt.text());
                        }
                    }
                }
            }
            text = sb.toString();
        } else {
            XEl ref = t.path("c:tx", "c:strRef");
            if (ref != null) {
                text = capped(String.join(" ", strings(ref.child("c:strCache"))));
            }
        }
        if ((text == null || text.isBlank()) && groups == null) {
            return null;
        }
        if (text == null || text.isBlank()) {
            int series = 0;
            String name = null;
            for (Chart.Group g : groups) {
                series += g.series().size();
                if (!g.series().isEmpty()) {
                    name = g.series().get(0).name();
                }
            }
            text = series == 1 && name != null ? name : "Chart Title";
        }
        return new Chart.Text(text, size, bold, color);
    }

    private Chart.Group group(XEl g, List<String> categories) {
        Chart.Kind kind = switch (g.name) {
            case "c:barChart", "c:bar3DChart" -> Chart.Kind.BAR;
            case "c:lineChart", "c:line3DChart", "c:stockChart", "c:surfaceChart", "c:surface3DChart" ->
                    Chart.Kind.LINE;
            case "c:radarChart" -> Chart.Kind.RADAR;
            case "c:areaChart", "c:area3DChart" -> Chart.Kind.AREA;
            case "c:pieChart", "c:pie3DChart", "c:ofPieChart" -> Chart.Kind.PIE;
            case "c:doughnutChart" -> Chart.Kind.DOUGHNUT;
            case "c:scatterChart", "c:bubbleChart" -> Chart.Kind.SCATTER;
            default -> null;
        };
        if (kind == null) {
            return null;
        }
        boolean horizontal = kind == Chart.Kind.BAR && g.child("c:barDir") != null
                && "bar".equals(g.child("c:barDir").val());
        String grouping = kind == Chart.Kind.RADAR
                ? g.child("c:radarStyle") == null ? "standard" : g.child("c:radarStyle").attr("val", "standard")
                : g.child("c:grouping") == null ? "clustered" : g.child("c:grouping").attr("val", "clustered");
        boolean vary = g.child("c:varyColors") != null && Ooxml.flag(g.child("c:varyColors").val(), true);
        List<Chart.Series> series = new ArrayList<>();
        int index = 0;
        boolean autoMarkers = g.is("c:lineChart") && g.child("c:marker") != null
                && Ooxml.flag(g.child("c:marker").val(), true)
                || g.is("c:scatterChart") && g.child("c:scatterStyle") != null
                && String.valueOf(g.child("c:scatterStyle").val()).contains("arker")
                || kind == Chart.Kind.RADAR && grouping.equals("marker");
        Chart.Kind seriesKind = kind != Chart.Kind.RADAR ? kind
                : grouping.equals("filled") ? Chart.Kind.AREA : Chart.Kind.LINE;
        for (XEl s : g.children("c:ser")) {
            if (series.size() >= MAX_SERIES) {
                break;
            }
            XEl idx = s.child("c:idx");
            int colorIndex = idx == null ? index : Ooxml.integer(idx.val(), index);
            series.add(series(s, seriesKind, colorIndex, categories, autoMarkers));
            index++;
        }
        float gap = number(g.child("c:gapWidth"), 150);
        boolean stacked = grouping.equals("stacked") || grouping.equals("percentStacked");
        float overlap = number(g.child("c:overlap"), stacked ? 100 : 0);
        float hole = number(g.child("c:holeSize"), 50);
        float first = number(g.child("c:firstSliceAng"), 0);
        Chart.Group group = new Chart.Group(kind, horizontal, grouping, series, gap, overlap, hole, first, vary,
                labels(g.child("c:dLbls")));
        group = reversedOrder(g) ? group.inReversedOrder() : group;
        if (kind == Chart.Kind.LINE && (g.child("c:hiLowLines") != null || g.child("c:upDownBars") != null)) {
            group = group.withStock(stock(g));
        }
        return g.is("c:bar3DChart") || g.is("c:pie3DChart") ? group.inThreeD() : group;
    }

    private Chart.Stock stock(XEl g) {
        XEl hl = g.child("c:hiLowLines");
        Stroke hiLow = null;
        if (hl != null) {
            XEl sp = hl.child("c:spPr");
            hiLow = sp == null || sp.child("a:ln") == null ? Stroke.solid(0.75f, Color.BLACK) : line(sp);
        }
        XEl ud = g.child("c:upDownBars");
        if (ud == null) {
            return new Chart.Stock(hiLow, null, null, null, 150);
        }
        XEl up = ud.path("c:upBars", "c:spPr");
        XEl down = ud.path("c:downBars", "c:spPr");
        Stroke edge = up != null && up.child("a:ln") != null ? line(up) : Stroke.solid(0.75f, Color.BLACK);
        return new Chart.Stock(hiLow, barFill(up, Color.WHITE), barFill(down, Color.BLACK), edge,
                number(ud.child("c:gapWidth"), 150));
    }

    private Color barFill(XEl spPr, Color fallback) {
        if (spPr == null || spPr.child("a:noFill") == null && spPr.child("a:solidFill") == null
                && spPr.child("a:gradFill") == null) {
            return fallback;
        }
        return spPr.child("a:noFill") != null ? null : fill(spPr);
    }

    private static boolean reversedOrder(XEl g) {
        return marked(g, Charts.REVERSED_ORDER);
    }

    private static boolean marked(XEl g, String uri) {
        XEl ext = g.child("c:extLst");
        if (ext == null) {
            return false;
        }
        for (XEl e : ext.children("c:ext")) {
            if (uri.equals(e.attr("uri"))) {
                return true;
            }
        }
        return false;
    }

    private Chart.Series series(XEl s, Chart.Kind kind, int colorIndex, List<String> categories,
            boolean autoMarkers) {
        String name = null;
        XEl tx = s.child("c:tx");
        if (tx != null) {
            XEl ref = tx.child("c:strRef");
            if (ref != null) {
                name = capped(String.join(" ", strings(ref.child("c:strCache"))));
                if (name.isBlank() && workbook() != null) {
                    XEl f = ref.child("c:f");
                    String cell = f == null ? null : workbook().string(f.text());
                    if (cell != null && !cell.isBlank()) {
                        name = capped(cell);
                    }
                }
            } else if (tx.child("c:v") != null) {
                name = capped(tx.child("c:v").text());
            }
        }
        XEl spPr = s.child("c:spPr");
        Color accent = accent(colorIndex);
        Color fill = accent;
        Stroke line = null;
        if (spPr != null) {
            Color f = fill(spPr);
            if (spPr.child("a:noFill") != null) {
                fill = null;
            } else if (f != null) {
                fill = f;
            }
            line = line(spPr);
        }
        if (kind == Chart.Kind.LINE || kind == Chart.Kind.SCATTER) {
            if (line == null && (spPr == null || spPr.path("a:ln", "a:noFill") == null)) {
                line = Stroke.solid(2.25f, accent);
            }
            fill = line == null ? fill : line.color();
        }
        boolean markers = false;
        XEl marker = s.path("c:marker", "c:symbol");
        String symbol = null;
        if (marker != null) {
            markers = !"none".equals(marker.val());
            symbol = marker.val();
        } else if (autoMarkers && (kind == Chart.Kind.LINE || kind == Chart.Kind.SCATTER)) {
            markers = true;
            symbol = AUTO_MARKERS[Math.floorMod(colorIndex, AUTO_MARKERS.length)];
        }
        Chart.Marker mk = null;
        if (markers) {
            XEl m = s.child("c:marker");
            float msize = m == null ? AUTO_MARKER_SIZE : m.child("c:size") == null ? 5
                    : Math.max(2, Math.min(72, Ooxml.integer(m.child("c:size").val(), 5)));
            Color mfill = fill;
            Color mline = fill;
            XEl mp = m == null ? null : m.child("c:spPr");
            if (mp != null) {
                Color f = fill(mp);
                mfill = mp.child("a:noFill") != null ? null : f == null ? mfill : f;
                Stroke ml = line(mp);
                mline = mp.path("a:ln", "a:noFill") != null ? null : ml == null ? mline : ml.color();
            }
            mk = new Chart.Marker(symbol == null || symbol.equals("auto") ? "circle" : symbol, msize, mfill, mline);
        }
        boolean smooth = s.child("c:smooth") != null && Ooxml.flag(s.child("c:smooth").val(), true);
        Chart.Labels own = s.child("c:dLbls") == null ? null : labels(s.child("c:dLbls"));
        Stroke outline = kind == Chart.Kind.BAR ? line : null;
        XEl val = s.child(kind == Chart.Kind.SCATTER ? "c:yVal" : "c:val");
        double[] values = numbers(val);
        double[] xs = kind == Chart.Kind.SCATTER ? numbers(s.child("c:xVal")) : null;
        if (xs != null && Arrays.stream(xs).allMatch(Double::isNaN)) {
            // Excel plots x values that are text, or missing, at 1, 2, 3 and so on
            xs = new double[values.length];
            Arrays.setAll(xs, i -> i + 1);
        }
        if (categories.isEmpty()) {
            XEl cat = s.child("c:cat");
            if (cat != null) {
                categories.addAll(categoryStrings(cat));
            }
        }
        List<Chart.Point> points = new ArrayList<>();
        for (XEl dpt : s.children("c:dPt")) {
            int i = Ooxml.integer(dpt.child("c:idx") == null ? null : dpt.child("c:idx").val(), -1);
            if (i < 0 || i >= MAX_POINTS) {
                continue;
            }
            while (points.size() <= i) {
                points.add(null);
            }
            XEl p = dpt.child("c:spPr");
            points.set(i, new Chart.Point(p == null ? null : fill(p)));
        }
        return new Chart.Series(name, values, xs, fill, kind == Chart.Kind.BAR ? null : line, markers, points,
                smooth, mk, own, outline, spPr == null ? null : shadow(spPr.path("a:effectLst", "a:outerShdw")),
                errorBars(s), trends(s));
    }

    private List<Chart.ErrorBars> errorBars(XEl s) {
        List<Chart.ErrorBars> out = new ArrayList<>();
        for (XEl e : s.children("c:errBars")) {
            if (out.size() >= 2) {
                break;
            }
            String dir = e.child("c:errDir") == null ? "y" : e.child("c:errDir").attr("val", "y");
            String type = e.child("c:errBarType") == null ? "both" : e.child("c:errBarType").attr("val", "both");
            String kind = e.child("c:errValType") == null ? "fixedVal"
                    : e.child("c:errValType").attr("val", "fixedVal");
            Double value = decimal(e.child("c:val"));
            boolean cap = e.child("c:noEndCap") == null || !Ooxml.flag(e.child("c:noEndCap").val(), true);
            XEl spPr = e.child("c:spPr");
            Stroke stroke = spPr == null || spPr.child("a:ln") == null ? Stroke.solid(0.75f, Color.BLACK)
                    : line(spPr);
            if (stroke == null) {
                continue;
            }
            double amount = value == null || !Double.isFinite(value) ? 0 : value;
            out.add(new Chart.ErrorBars(dir.equals("x"), type, kind, amount, numbers(e.child("c:plus")),
                    numbers(e.child("c:minus")), cap, stroke));
        }
        return out;
    }

    private List<Chart.Trend> trends(XEl s) {
        List<Chart.Trend> out = new ArrayList<>();
        for (XEl t : s.children("c:trendline")) {
            if (out.size() >= 4) {
                break;
            }
            String type = t.child("c:trendlineType") == null ? "linear" : t.child("c:trendlineType").attr("val",
                    "linear");
            int order = Math.max(2, Math.min(6, Ooxml.integer(t.child("c:order") == null ? null
                    : t.child("c:order").val(), 2)));
            int period = Math.max(2, Math.min(255, Ooxml.integer(t.child("c:period") == null ? null
                    : t.child("c:period").val(), 2)));
            Double forward = decimal(t.child("c:forward"));
            Double backward = decimal(t.child("c:backward"));
            XEl spPr = t.child("c:spPr");
            Stroke stroke = spPr == null || spPr.child("a:ln") == null ? Stroke.solid(0.75f, Color.BLACK)
                    : line(spPr);
            if (stroke == null) {
                continue;
            }
            out.add(new Chart.Trend(type, order, period, finite(forward), finite(backward), stroke));
        }
        return out;
    }

    private static double finite(Double v) {
        return v == null || !Double.isFinite(v) ? 0 : Math.max(0, Math.min(1e6, v));
    }

    private Chart.Shadow shadow(XEl s) {
        if (s == null) {
            return null;
        }
        Color c = Colors.drawing(s, theme, null);
        if (c == null) {
            return null;
        }
        float dist = Ooxml.emu(s.attr("dist"), 0);
        double dir = Math.toRadians(Ooxml.integer(s.attr("dir"), 0) / 60000.0);
        float blur = Ooxml.emu(s.attr("blurRad"), 0);
        return new Chart.Shadow((float) (dist * Math.cos(dir)), (float) (dist * Math.sin(dir)), Math.min(20, blur), c);
    }

    // Office draws the markers a series gets automatically at size 7
    private static final float AUTO_MARKER_SIZE = 7;

    private static final String[] AUTO_MARKERS = {"diamond", "square", "triangle", "x", "star", "circle", "plus",
        "dash"};

    private List<String> categoryStrings(XEl cat) {
        XEl str = cat.child("c:strRef");
        if (str != null) {
            List<String> out = strings(str.child("c:strCache"));
            return blank(out) ? workbookStrings(str, out) : out;
        }
        XEl num = cat.child("c:numRef");
        if (num != null) {
            XEl cache = num.child("c:numCache");
            List<String> out = new ArrayList<>();
            String format = cache == null || cache.child("c:formatCode") == null ? "General"
                    : cache.child("c:formatCode").text();
            for (double d : points(cache)) {
                out.add(Double.isNaN(d) ? "" : capped(ChartPainter.format(d, format, date1904)));
            }
            return blank(out) ? workbookStrings(num, out) : out;
        }
        XEl multi = cat.child("c:multiLvlStrRef");
        if (multi != null) {
            XEl cache = multi.child("c:multiLvlStrCache");
            if (cache != null && !cache.children("c:lvl").isEmpty()) {
                return strings(cache.children("c:lvl").get(0));
            }
        }
        XEl lit = cat.child("c:strLit");
        return lit == null ? List.of() : strings(lit);
    }

    private static List<String> strings(XEl cache) {
        if (cache == null) {
            return new ArrayList<>();
        }
        TreeMap<Integer, String> map = new TreeMap<>();
        int count = Math.min(MAX_POINTS, Ooxml.integer(cache.child("c:ptCount") == null ? null
                : cache.child("c:ptCount").val(), 0));
        for (XEl pt : cache.children("c:pt")) {
            int i = Ooxml.integer(pt.attr("idx"), -1);
            XEl v = pt.child("c:v");
            if (i >= 0 && i < MAX_POINTS && v != null) {
                map.put(i, capped(v.text()));
                count = Math.max(count, i + 1);
            }
        }
        List<String> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(map.getOrDefault(i, ""));
        }
        return out;
    }

    private static String capped(String text) {
        if (text.length() <= MAX_TEXT_CHARS) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(MAX_TEXT_CHARS - 1)) ? MAX_TEXT_CHARS - 1 : MAX_TEXT_CHARS;
        return text.substring(0, end);
    }

    private double[] numbers(XEl holder) {
        if (holder == null) {
            return new double[0];
        }
        XEl ref = holder.child("c:numRef");
        XEl cache = ref != null ? ref.child("c:numCache") : holder.child("c:numLit");
        double[] out = points(cache);
        if (ref != null && allMissing(out) && workbook() != null) {
            XEl f = ref.child("c:f");
            if (f != null) {
                double[] values = workbook().numbers(f.text());
                if (values.length > 0) {
                    return values;
                }
            }
        }
        return out;
    }

    private List<String> workbookStrings(XEl ref, List<String> fallback) {
        if (ref == null || workbook() == null) {
            return fallback;
        }
        XEl f = ref.child("c:f");
        if (f == null) {
            return fallback;
        }
        List<String> values = workbook().strings(f.text());
        return values.isEmpty() || blank(values) ? fallback : values;
    }

    private static boolean blank(List<String> values) {
        return values.stream().allMatch(String::isBlank);
    }

    private static boolean allMissing(double[] values) {
        for (double v : values) {
            if (!Double.isNaN(v)) {
                return false;
            }
        }
        return true;
    }

    private static double[] points(XEl cache) {
        if (cache == null) {
            return new double[0];
        }
        int count = Math.min(MAX_POINTS, Ooxml.integer(cache.child("c:ptCount") == null ? null
                : cache.child("c:ptCount").val(), 0));
        TreeMap<Integer, Double> map = new TreeMap<>();
        for (XEl pt : cache.children("c:pt")) {
            int i = Ooxml.integer(pt.attr("idx"), -1);
            XEl v = pt.child("c:v");
            if (i < 0 || i >= MAX_POINTS || v == null) {
                continue;
            }
            try {
                double d = Double.parseDouble(v.text().strip());
                if (Double.isFinite(d)) {
                    map.put(i, d);
                    count = Math.max(count, i + 1);
                }
            } catch (NumberFormatException e) {
                continue;
            }
        }
        double[] out = new double[count];
        for (int i = 0; i < count; i++) {
            out[i] = map.getOrDefault(i, Double.NaN);
        }
        return out;
    }

    private Chart.Axis axis(XEl ax, float textSize, boolean midCat) {
        if (ax == null) {
            return null;
        }
        boolean deleted = ax.child("c:delete") != null && Ooxml.flag(ax.child("c:delete").val(), true);
        XEl grid = ax.child("c:majorGridlines");
        Color gridColor = AUTO_LINE;
        if (grid != null && grid.child("c:spPr") != null && grid.child("c:spPr").child("a:ln") != null) {
            Stroke s = line(grid.child("c:spPr"));
            gridColor = s == null ? null : s.color();
        }
        XEl spPr = ax.child("c:spPr");
        Color lineColor = AUTO_LINE;
        if (spPr != null && spPr.child("a:ln") != null) {
            Stroke s = line(spPr);
            lineColor = s == null ? null : s.color();
        }
        XEl scaling = ax.child("c:scaling");
        Double min = null;
        Double max = null;
        boolean reversed = false;
        if (scaling != null) {
            min = decimal(scaling.child("c:min"));
            max = decimal(scaling.child("c:max"));
            reversed = scaling.child("c:orientation") != null
                    && "maxMin".equals(scaling.child("c:orientation").val());
        }
        XEl fmt = ax.child("c:numFmt");
        String format = fmt == null ? "General" : fmt.attr("formatCode", "General");
        float gridWidth = 0.75f;
        if (grid != null && grid.child("c:spPr") != null && line(grid.child("c:spPr")) != null) {
            gridWidth = line(grid.child("c:spPr")).width();
        }
        Double unit = decimal(ax.child("c:majorUnit"));
        if (unit != null && unit <= 0) {
            unit = null;
        }
        XEl t = ax.child("c:title");
        Chart.Text title = t == null ? null : titleText(t, 10, false, null);
        Float rotation = null;
        XEl body = ax.path("c:txPr", "a:bodyPr");
        if (body != null) {
            String vert = body.attr("vert");
            Integer rot = Ooxml.integer(body.attr("rot"));
            if ("vert270".equals(vert)) {
                rotation = -90f;
            } else if ("vert".equals(vert) || "eaVert".equals(vert)) {
                rotation = 90f;
            } else if (rot != null && rot > -5400001 && rot < 5400001) {
                rotation = rot / 60000f;
            }
        }
        XEl skipEl = ax.child("c:tickLblSkip");
        int skip = skipEl == null ? 0 : Math.max(0, Ooxml.integer(skipEl.val(), 0));
        String lblPos = ax.child("c:tickLblPos") == null ? "nextTo" : ax.child("c:tickLblPos").attr("val", "nextTo");
        String tick = ax.child("c:majorTickMark") == null ? "cross" : ax.child("c:majorTickMark").attr("val", "cross");
        return new Chart.Axis(deleted, grid != null, gridColor, lineColor, min, max, format,
                size(ax.child("c:txPr"), textSize), reversed, unit, title, rotation, skip, ax.is("c:dateAx"),
                lblPos, midCat, gridWidth, tick, ownFont(ax.child("c:txPr")));
    }

    private Chart.Labels labels(XEl d) {
        Chart.Labels none = new Chart.Labels(false, false, false);
        if (d == null || deleted(d)) {
            return none;
        }
        Chart.Labels group = label(d, none);
        Map<Integer, Chart.Labels> points = new HashMap<>();
        for (XEl p : d.children("c:dLbl")) {
            Integer idx = p.child("c:idx") == null ? null : Ooxml.integer(p.child("c:idx").val());
            if (idx != null && idx >= 0 && points.size() < MAX_POINT_LABELS) {
                points.put(idx, deleted(p) ? none : label(p, group));
            }
        }
        return points.isEmpty() ? group : new Chart.Labels(group.value(), group.percent(), group.category(),
                group.series(), group.position(), group.format(), group.separator(), group.look(), null, 0, 0,
                Map.copyOf(points));
    }

    static final int MAX_POINT_LABELS = 4096;

    static final int MAX_LABEL_CHARS = 1024;

    static String clipped(String text) {
        if (text.length() <= MAX_LABEL_CHARS) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(MAX_LABEL_CHARS - 1)) ? MAX_LABEL_CHARS - 1 : MAX_LABEL_CHARS;
        return text.substring(0, end);
    }

    private static boolean deleted(XEl d) {
        return d.child("c:delete") != null && Ooxml.flag(d.child("c:delete").val(), true);
    }

    private Chart.Labels label(XEl d, Chart.Labels parent) {
        String pos = d.child("c:dLblPos") == null ? parent.position() : d.child("c:dLblPos").val();
        String fmt = d.child("c:numFmt") == null ? parent.format() : d.child("c:numFmt").attr("formatCode");
        String sep = d.child("c:separator") == null ? parent.separator() : clipped(d.child("c:separator").text());
        Chart.Look look = look(d.child("c:txPr"), parent.look());
        String text = null;
        XEl rich = d.path("c:tx", "c:rich");
        if (rich != null && rich.descendants("a:fld").isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (XEl p : rich.children("a:p")) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                for (XEl r : p.children("a:r")) {
                    XEl tt = r.child("a:t");
                    if (tt != null) {
                        sb.append(tt.text());
                    }
                }
            }
            text = clipped(sb.toString());
            look = look(rich, look);
        } else if (d.path("c:tx", "c:strRef") != null) {
            text = clipped(String.join(" ", strings(d.path("c:tx", "c:strRef").child("c:strCache"))));
        }
        float dx = 0;
        float dy = 0;
        XEl manual = d.path("c:layout", "c:manualLayout");
        if (manual != null) {
            Double x = decimal(manual.child("c:x"));
            Double y = decimal(manual.child("c:y"));
            dx = x == null || !Double.isFinite(x) ? 0 : (float) Math.max(-1, Math.min(1, x));
            dy = y == null || !Double.isFinite(y) ? 0 : (float) Math.max(-1, Math.min(1, y));
        }
        return new Chart.Labels(on(d, "c:showVal", parent.value()), on(d, "c:showPercent", parent.percent()),
                on(d, "c:showCatName", parent.category()), on(d, "c:showSerName", parent.series()), pos, fmt, sep,
                look, text, dx, dy, Map.of());
    }

    private Chart.Look look(XEl txBody, Chart.Look parent) {
        if (txBody == null) {
            return parent;
        }
        Float size = parent.size();
        Boolean bold = parent.bold();
        Color color = parent.color();
        XEl p = txBody.child("a:p");
        if (p != null) {
            for (XEl rpr : new XEl[] {p.path("a:pPr", "a:defRPr"), p.path("a:r", "a:rPr")}) {
                if (rpr == null) {
                    continue;
                }
                float sz = sz(rpr, -1);
                size = sz > 0 ? Float.valueOf(sz) : size;
                bold = rpr.attr("b") != null ? Boolean.valueOf(Ooxml.flag(rpr.attr("b"), false)) : bold;
                Color c = Colors.drawing(rpr.child("a:solidFill"), theme, null);
                color = c == null ? color : c;
            }
        }
        return new Chart.Look(size, bold, color);
    }

    private static boolean on(XEl d, String name) {
        return on(d, name, false);
    }

    private static boolean on(XEl d, String name, boolean fallback) {
        XEl e = d.child(name);
        return e == null ? fallback : Ooxml.flag(e.val(), true);
    }

    private static Double decimal(XEl e) {
        if (e == null || e.val() == null) {
            return null;
        }
        try {
            double d = Double.parseDouble(e.val());
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static float number(XEl e, float fallback) {
        return e == null ? fallback : Ooxml.integer(e.val(), Math.round(fallback));
    }

    private Color accent(int index) {
        int i = Math.floorMod(index, 6);
        Color c = theme.schemeColor("accent" + (i + 1));
        if (c == null) {
            c = TEXT;
        }
        int round = Math.floorMod(index, 18) / 6;
        if (round == 1) {
            return scale(c, 0.6f);
        } else if (round == 2) {
            return new Color(c.getRed() + (255 - c.getRed()) * 2 / 5, c.getGreen() + (255 - c.getGreen()) * 2 / 5,
                    c.getBlue() + (255 - c.getBlue()) * 2 / 5);
        }
        return c;
    }

    private static Color scale(Color c, float f) {
        return new Color(Math.round(c.getRed() * f), Math.round(c.getGreen() * f), Math.round(c.getBlue() * f));
    }

    private Color fill(XEl spPr) {
        XEl solid = spPr.child("a:solidFill");
        if (solid != null) {
            return Colors.drawing(solid, theme, null);
        }
        XEl grad = spPr.child("a:gradFill");
        if (grad != null && grad.child("a:gsLst") != null && !grad.child("a:gsLst").children("a:gs").isEmpty()) {
            return average(grad.child("a:gsLst").children("a:gs"));
        }
        return null;
    }

    private Color average(List<XEl> stops) {
        TreeMap<Double, Color> at = new TreeMap<>();
        for (XEl gs : stops) {
            Color c = Colors.drawing(gs, theme, null);
            if (c != null) {
                at.put(Math.max(0, Math.min(1, Ooxml.integer(gs.attr("pos"), 0) / 100000.0)), c);
            }
        }
        if (at.isEmpty()) {
            return null;
        }
        double[] sum = new double[3];
        double prev = 0;
        Color last = at.firstEntry().getValue();
        for (Map.Entry<Double, Color> e : at.entrySet()) {
            double span = e.getKey() - prev;
            add(sum, last, e.getValue(), span);
            prev = e.getKey();
            last = e.getValue();
        }
        add(sum, last, last, 1 - prev);
        return new Color(clip(sum[0]), clip(sum[1]), clip(sum[2]));
    }

    private static void add(double[] sum, Color a, Color b, double span) {
        sum[0] += span * (a.getRed() + b.getRed()) / 2;
        sum[1] += span * (a.getGreen() + b.getGreen()) / 2;
        sum[2] += span * (a.getBlue() + b.getBlue()) / 2;
    }

    private static int clip(double v) {
        return (int) Math.max(0, Math.min(255, Math.round(v)));
    }

    private Stroke line(XEl spPr) {
        XEl ln = spPr.child("a:ln");
        if (ln == null || ln.child("a:noFill") != null) {
            return null;
        }
        Color c = Colors.drawing(ln.child("a:solidFill"), theme, null);
        if (c == null) {
            return null;
        }
        float w = ln.attr("w") != null ? Ooxml.emu(ln.attr("w"), 0.75f) : 0.75f;
        return Stroke.solid(Math.max(0.25f, Math.min(20, w)), c);
    }

    private static float size(XEl txPr, float fallback) {
        if (txPr == null) {
            return fallback;
        }
        for (XEl p : txPr.children("a:p")) {
            XEl d = p.path("a:pPr", "a:defRPr");
            if (d != null && d.attr("sz") != null) {
                return sz(d, fallback);
            }
        }
        return fallback;
    }

    private static float sz(XEl rpr, float fallback) {
        int v = Ooxml.integer(rpr.attr("sz"), -1);
        return v >= 100 && v <= 400000 ? v / 100f : fallback;
    }

    private static boolean bold(XEl txPr, boolean fallback) {
        if (txPr == null) {
            return fallback;
        }
        for (XEl p : txPr.children("a:p")) {
            XEl d = p.path("a:pPr", "a:defRPr");
            if (d != null && d.attr("b") != null) {
                return Ooxml.flag(d.attr("b"), fallback);
            }
        }
        return fallback;
    }

    private Color color(XEl txPr, Color fallback) {
        if (txPr == null) {
            return fallback;
        }
        for (XEl p : txPr.children("a:p")) {
            XEl d = p.path("a:pPr", "a:defRPr");
            if (d != null && d.child("a:solidFill") != null) {
                Color c = Colors.drawing(d.child("a:solidFill"), theme, null);
                return c == null ? fallback : c;
            }
        }
        return fallback;
    }

    private String font(XEl txPr) {
        String face = ownFont(txPr);
        return face == null ? theme.font("minorHAnsi") : face;
    }

    // The typeface an element's own text properties set, or null when it inherits the chart's
    private String ownFont(XEl txPr) {
        String face = null;
        if (txPr != null) {
            for (XEl p : txPr.children("a:p")) {
                XEl latin = p.path("a:pPr", "a:defRPr", "a:latin");
                if (latin != null) {
                    face = latin.attr("typeface");
                    break;
                }
            }
        }
        if (face == null || face.isBlank()) {
            return null;
        }
        if (face.equals("+mn-lt")) {
            return theme.font("minorHAnsi");
        }
        return face.equals("+mj-lt") ? theme.font("majorHAnsi") : face;
    }
}
