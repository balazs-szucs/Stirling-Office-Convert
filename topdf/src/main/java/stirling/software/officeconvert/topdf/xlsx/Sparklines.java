package stirling.software.officeconvert.topdf.xlsx;

import java.awt.Color;
import java.awt.geom.Path2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.poi.ss.util.CellRangeAddress;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorksheet;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import stirling.software.officeconvert.topdf.io.Dom;
import stirling.software.officeconvert.topdf.pdf.Fill;
import stirling.software.officeconvert.topdf.pdf.PdfCanvas;
import stirling.software.officeconvert.topdf.pdf.Stroke;

// Sparklines (x14:sparklineGroups in the worksheet extLst): mini line/column/winLoss charts drawn
// inside a destination cell from the cached values of the source range. The skeleton keeps extLst
// content, so the groups are read off its DOM by local name, which also finds them nested in
// mc:AlternateContent. A source on another sheet is skipped: only this sheet's grid is built here.
final class Sparklines {

    enum Kind {
        LINE, COLUMN, WIN_LOSS
    }

    record Spark(int row, int col, Kind kind, List<Double> values, boolean[] present, double min, double max,
            double weight, boolean markers, boolean high, boolean low, boolean first, boolean last,
            boolean negative, boolean axis, String emptyAs, Color series, Color negativeColor, Color axisColor,
            Color markersColor, Color firstColor, Color lastColor, Color highColor, Color lowColor) {}

    private static final int MAX_SPARKS = 10_000;

    private static final int MAX_POINTS = 100_000;

    private static final Color DEFAULT_SERIES = new Color(0x44, 0x72, 0xC4);

    private static final Color DEFAULT_NEGATIVE = new Color(0xC0, 0x00, 0x00);

    private final Map<Long, Spark> byCell = new HashMap<>();

    private final List<Spark> all = new ArrayList<>();

    private Sparklines() {}

    boolean isEmpty() {
        return all.isEmpty();
    }

    List<Spark> all() {
        return all;
    }

    Spark at(int row, int col) {
        return byCell.get(key(row, col));
    }

    private static long key(int row, int col) {
        return (long) row << 16 | col;
    }

    static Sparklines read(Book book, CTWorksheet ws, String sheetName, Grid grid) {
        Sparklines out = new Sparklines();
        try {
            Node dom = ws == null ? null : ws.getDomNode();
            if (dom == null) {
                return out;
            }
            List<Element> groups = new ArrayList<>();
            collect(dom, "sparklineGroup", groups);
            for (Element group : groups) {
                if (out.all.size() >= MAX_SPARKS) {
                    break;
                }
                try {
                    out.group(book, group, sheetName, grid);
                } catch (RuntimeException ignored) {
                    // One malformed group must not lose the sheet
                }
            }
        } catch (RuntimeException ignored) {
            return new Sparklines();
        }
        return out;
    }

    private static void collect(Node node, String local, List<Element> out) {
        if (node instanceof Element e && local.equals(localName(e))) {
            out.add(e);
            return;
        }
        for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            collect(child, local, out);
        }
    }

    // XmlBeans' DOM store does not implement getTextContent (DOM Level 3), so text is gathered by hand
    private static String textOf(Node node) {
        StringBuilder out = new StringBuilder();
        textInto(node, out);
        return out.toString();
    }

    private static void textInto(Node node, StringBuilder out) {
        if (node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) {
            String v = node.getNodeValue();
            if (v != null) {
                out.append(v);
            }
            return;
        }
        for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            textInto(child, out);
        }
    }

    private static String localName(Node node) {
        String l = Dom.local(node);
        int colon = l.indexOf(':');
        return colon >= 0 ? l.substring(colon + 1) : l;
    }

    private void group(Book book, Element group, String sheetName, Grid grid) {
        String type = Dml.attr(group, "type");
        Kind kind = switch (type == null ? "line" : type.toLowerCase(Locale.ROOT)) {
            case "column" -> Kind.COLUMN;
            case "winloss" -> Kind.WIN_LOSS;
            default -> Kind.LINE;
        };
        double weight = number(Dml.attr(group, "lineWeight"), 1);
        if (!(weight > 0) || weight > 10) {
            weight = 1;
        }
        String emptyAs = Dml.attr(group, "displayEmptyCellsAs");
        if (emptyAs == null) {
            emptyAs = Dml.attr(group, "displayEmpty");
        }
        emptyAs = emptyAs == null ? "zero" : emptyAs.toLowerCase(Locale.ROOT);
        Color series = color(book, child(group, "colorSeries"), DEFAULT_SERIES);
        Color negative = color(book, child(group, "colorNegative"), DEFAULT_NEGATIVE);
        Color axis = color(book, child(group, "colorAxis"), Color.BLACK);
        Color markers = color(book, child(group, "colorMarkers"), series);
        Color first = color(book, child(group, "colorFirst"), series);
        Color last = color(book, child(group, "colorLast"), series);
        Color high = color(book, child(group, "colorHigh"), series);
        Color low = color(book, child(group, "colorLow"), series);
        boolean showMarkers = Dml.flag(group, "markers") || Dml.flag(group, "showMarkers");
        boolean showHigh = Dml.flag(group, "high");
        boolean showLow = Dml.flag(group, "low");
        boolean showFirst = Dml.flag(group, "first");
        boolean showLast = Dml.flag(group, "last");
        boolean showNegative = Dml.flag(group, "negative");
        boolean showAxis = Dml.flag(group, "axis");
        String minType = lower(Dml.attr(group, "minAxisType"), "individual");
        String maxType = lower(Dml.attr(group, "maxAxisType"), "individual");
        double manualMin = number(Dml.attr(group, "manualMin"), 0);
        double manualMax = number(Dml.attr(group, "manualMax"), 0);

        Element sparksEl = child(group, "sparklines");
        if (sparksEl == null) {
            return;
        }
        List<Element> sparks = new ArrayList<>();
        collect(sparksEl, "sparkline", sparks);

        // Group axis limits need every sparkline's values first
        record Pending(CellRangeAddress dest, List<Double> values) {}
        List<Pending> pending = new ArrayList<>();
        double groupMin = Double.POSITIVE_INFINITY;
        double groupMax = Double.NEGATIVE_INFINITY;
        for (Element spark : sparks) {
            Element f = child(spark, "f");
            Element sqref = child(spark, "sqref");
            if (f == null || sqref == null) {
                continue;
            }
            CellRangeAddress source = range(textOf(f), sheetName);
            CellRangeAddress dest = range(textOf(sqref), null);
            if (source == null || dest == null) {
                continue;
            }
            long points = (long) (source.getLastRow() - source.getFirstRow() + 1)
                    * (source.getLastColumn() - source.getFirstColumn() + 1);
            long destCells = (long) (dest.getLastRow() - dest.getFirstRow() + 1)
                    * (dest.getLastColumn() - dest.getFirstColumn() + 1);
            if (points < 1 || points > MAX_POINTS || destCells < 1 || destCells > 1024) {
                continue;
            }
            List<Double> values = new ArrayList<>((int) points);
            boolean any = false;
            for (int r = source.getFirstRow(); r <= source.getLastRow(); r++) {
                for (int c = source.getFirstColumn(); c <= source.getLastColumn(); c++) {
                    CellText t = grid.storedValue(r, c);
                    Double v = t != null && t.numeric() ? t.number() : null;
                    if (v != null && !Double.isFinite(v)) {
                        v = null;
                    }
                    values.add(v);
                    if (v != null) {
                        any = true;
                        groupMin = Math.min(groupMin, v);
                        groupMax = Math.max(groupMax, v);
                    }
                }
            }
            if (!any) {
                continue;
            }
            pending.add(new Pending(dest, values));
        }
        for (Pending p : pending) {
            double ownMin = Double.POSITIVE_INFINITY;
            double ownMax = Double.NEGATIVE_INFINITY;
            for (Double v : p.values()) {
                if (v != null) {
                    ownMin = Math.min(ownMin, v);
                    ownMax = Math.max(ownMax, v);
                }
            }
            double min = axisLimit(minType, manualMin, groupMin, ownMin);
            double max = axisLimit(maxType, manualMax, groupMax, ownMax);
            if (min == max) {
                min -= 1;
                max += 1;
            }
            boolean[] present = new boolean[p.values().size()];
            List<Double> shown = new ArrayList<>(p.values().size());
            for (int i = 0; i < p.values().size(); i++) {
                Double v = p.values().get(i);
                if (v == null && emptyAs.equals("zero")) {
                    v = 0.0;
                }
                present[i] = v != null;
                shown.add(v);
            }
            for (int r = p.dest().getFirstRow(); r <= p.dest().getLastRow(); r++) {
                for (int c = p.dest().getFirstColumn(); c <= p.dest().getLastColumn(); c++) {
                    Spark s = new Spark(r, c, kind, shown, present, min, max, weight, showMarkers, showHigh,
                            showLow, showFirst, showLast, showNegative, showAxis, emptyAs, series, negative,
                            axis, markers, first, last, high, low);
                    byCell.put(key(r, c), s);
                    all.add(s);
                    if (all.size() >= MAX_SPARKS) {
                        return;
                    }
                }
            }
        }
    }

    private static double axisLimit(String type, double manual, double group, double own) {
        return switch (type) {
            case "group" -> group;
            case "custom" -> manual;
            default -> own;
        };
    }

    private static Element child(Element parent, String local) {
        for (Element e : Dom.kids(parent)) {
            if (local.equals(localName(e))) {
                return e;
            }
        }
        return null;
    }

    private static Color color(Book book, Element e, Color fallback) {
        if (e == null) {
            return fallback;
        }
        String rgb = Dml.attr(e, "rgb");
        if (rgb != null) {
            try {
                String v = rgb.trim();
                if (v.length() == 8) {
                    v = v.substring(2);
                }
                if (v.length() == 6) {
                    return new Color(Integer.parseInt(v, 16));
                }
            } catch (NumberFormatException ignored) {
            }
        }
        String theme = Dml.attr(e, "theme");
        if (theme != null) {
            try {
                Color base = book.colors().themeColor(Integer.parseInt(theme.trim()));
                if (base != null) {
                    double tint = number(Dml.attr(e, "tint"), 0);
                    return tint == 0 ? base : ExcelColors.tint(base, tint);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        String indexed = Dml.attr(e, "indexed");
        if (indexed != null) {
            try {
                Color c = book.colors().indexedColor(Integer.parseInt(indexed.trim()), fallback);
                if (c != null) {
                    return c;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private static String lower(String v, String fallback) {
        return v == null ? fallback : v.trim().toLowerCase(Locale.ROOT);
    }

    private static double number(String v, double fallback) {
        if (v == null) {
            return fallback;
        }
        try {
            double d = Double.parseDouble(v.trim());
            return Double.isFinite(d) ? d : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    // "<sheet>!$A$1:$F$1", "$A$1:$F$1" or a single cell; a named sheet other than this sheet is refused
    static CellRangeAddress range(String text, String sheetName) {
        if (text == null) {
            return null;
        }
        String ref = text.trim();
        if (ref.startsWith("=")) {
            ref = ref.substring(1).trim();
        }
        int bang = sheetPrefixEnd(ref);
        if (bang >= 0) {
            String sheet = ref.substring(0, bang).trim();
            if (sheet.startsWith("'") && sheet.endsWith("'") && sheet.length() >= 2) {
                sheet = sheet.substring(1, sheet.length() - 1).replace("''", "'");
            }
            if (sheetName != null && !sheet.equalsIgnoreCase(sheetName)) {
                return null;
            }
            ref = ref.substring(bang + 1).trim();
        }
        // A union of ranges cannot be one sparkline series
        for (int i = 0; i < ref.length(); i++) {
            char ch = ref.charAt(i);
            if (ch == ',' || ch == ';' || ch == ' ' || ch == '\t') {
                return null;
            }
        }
        try {
            CellRangeAddress r = CellRangeAddress.valueOf(ref);
            if (r.getFirstRow() < 0 || r.getFirstColumn() < 0 || r.getLastRow() >= Grid.MAX_ROWS
                    || r.getLastColumn() >= Columns.MAX) {
                return null;
            }
            return r;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static int sheetPrefixEnd(String ref) {
        boolean quoted = false;
        for (int i = 0; i < ref.length(); i++) {
            char ch = ref.charAt(i);
            if (ch == '\'') {
                quoted = !quoted;
            } else if (ch == '!' && !quoted) {
                return i;
            }
        }
        return -1;
    }

    static void draw(PdfCanvas canvas, Spark spark, CellPainter.Box box) throws IOException {
        if (box.width() < 2 || box.height() < 2 || spark.values().isEmpty()) {
            return;
        }
        switch (spark.kind()) {
            case LINE -> line(canvas, spark, box);
            case COLUMN -> columns(canvas, spark, box, false);
            case WIN_LOSS -> columns(canvas, spark, box, true);
        }
    }

    private static final double PAD_X = 1.5;

    private static void line(PdfCanvas canvas, Spark spark, CellPainter.Box box) throws IOException {
        int n = spark.values().size();
        boolean span = spark.emptyAs().equals("span");
        double w = Math.max(0, box.width() - 2 * PAD_X);
        double padY = Math.min(2, box.height() * 0.15);
        Path2D.Float path = new Path2D.Float();
        boolean open = false;
        for (int i = 0; i < n; i++) {
            if (!spark.present()[i]) {
                if (!span) {
                    open = false;
                }
                continue;
            }
            double x = n == 1 ? box.x0() + box.width() / 2 : box.x0() + PAD_X + w * i / (n - 1);
            double y = y(spark, box, padY, spark.values().get(i));
            if (!open) {
                path.moveTo((float) x, (float) y);
                open = true;
            } else {
                path.lineTo((float) x, (float) y);
            }
        }
        if (spark.axis()) {
            double ay = y(spark, box, padY, 0);
            canvas.line((float) box.x0(), (float) ay, (float) box.x1(), (float) ay,
                    Stroke.solid(Math.max(0.5f, (float) spark.weight() * 0.75f), spark.axisColor()));
        }
        if (open) {
            canvas.draw(path, null, Stroke.solid((float) spark.weight(), spark.series()).cap(Stroke.Cap.ROUND)
                    .join(Stroke.Join.ROUND));
        }
        marker(canvas, spark, box, padY, w);
    }

    private static void marker(PdfCanvas canvas, Spark spark, CellPainter.Box box, double padY, double w)
            throws IOException {
        int n = spark.values().size();
        int highAt = -1;
        int lowAt = -1;
        int firstAt = -1;
        int lastAt = -1;
        double hi = Double.NEGATIVE_INFINITY;
        double lo = Double.POSITIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            if (!spark.present()[i]) {
                continue;
            }
            double v = spark.values().get(i);
            if (firstAt < 0) {
                firstAt = i;
            }
            lastAt = i;
            if (v > hi) {
                hi = v;
                highAt = i;
            }
            if (v < lo) {
                lo = v;
                lowAt = i;
            }
        }
        float r = Math.max(1.2f, (float) spark.weight() * 1.1f);
        for (int i = 0; i < n; i++) {
            if (!spark.present()[i]) {
                continue;
            }
            Color c = null;
            if (spark.markers()) {
                c = spark.markersColor();
            }
            if (spark.negative() && spark.values().get(i) < 0) {
                c = spark.negativeColor();
            }
            if (spark.first() && i == firstAt) {
                c = spark.firstColor();
            }
            if (spark.last() && i == lastAt) {
                c = spark.lastColor();
            }
            if (spark.high() && i == highAt) {
                c = spark.highColor();
            }
            if (spark.low() && i == lowAt) {
                c = spark.lowColor();
            }
            if (c == null) {
                continue;
            }
            double x = n == 1 ? box.x0() + box.width() / 2 : box.x0() + PAD_X + w * i / (n - 1);
            double yy = y(spark, box, padY, spark.values().get(i));
            canvas.ellipse((float) (x - r), (float) (yy - r), 2 * r, 2 * r, Fill.solid(c), null);
        }
    }

    private static void columns(PdfCanvas canvas, Spark spark, CellPainter.Box box, boolean winLoss)
            throws IOException {
        int n = spark.values().size();
        if (n == 0) {
            return;
        }
        double slot = box.width() / n;
        double barW = Math.max(0.5, slot * 0.8);
        double padY = 1;
        double top = box.y0() + padY;
        double bottom = box.y1() - padY;
        double maxAbs = Math.max(Math.abs(spark.min()), Math.abs(spark.max()));
        for (int i = 0; i < n; i++) {
            if (!spark.present()[i]) {
                continue;
            }
            double v = spark.values().get(i);
            double x = box.x0() + i * slot + (slot - barW) / 2;
            Color c = spark.negative() && v < 0 ? spark.negativeColor() : spark.series();
            if (winLoss) {
                double mid = (top + bottom) / 2;
                double h = maxAbs <= 0 ? 0 : Math.abs(v) / maxAbs * ((bottom - top) / 2);
                double y0 = v < 0 ? mid : mid - h;
                if (h > 0) {
                    canvas.rect((float) x, (float) y0, (float) barW, (float) h, Fill.solid(c), null);
                }
            } else {
                double yv = y(spark, box, padY, v);
                double base;
                if (spark.min() < 0 && spark.max() > 0) {
                    base = y(spark, box, padY, 0);
                } else if (spark.max() <= 0) {
                    base = top;
                } else {
                    base = bottom;
                }
                double y0 = Math.min(yv, base);
                double h = Math.abs(yv - base);
                if (h > 0) {
                    canvas.rect((float) x, (float) y0, (float) barW, (float) h, Fill.solid(c), null);
                } else {
                    canvas.line((float) x, (float) yv, (float) (x + barW), (float) yv, Stroke.solid(0.75f, c));
                }
            }
        }
        if (spark.axis()) {
            double ay = winLoss ? (top + bottom) / 2 : y(spark, box, padY, 0);
            ay = Math.max(top, Math.min(bottom, ay));
            canvas.line((float) box.x0(), (float) ay, (float) box.x1(), (float) ay,
                    Stroke.solid(0.5f, spark.axisColor()));
        }
    }

    private static double y(Spark spark, CellPainter.Box box, double padY, double v) {
        double range = spark.max() - spark.min();
        double t = range <= 0 ? 0.5 : (Math.max(spark.min(), Math.min(spark.max(), v)) - spark.min()) / range;
        double top = box.y0() + padY;
        double bottom = box.y1() - padY;
        return bottom - t * (bottom - top);
    }
}
