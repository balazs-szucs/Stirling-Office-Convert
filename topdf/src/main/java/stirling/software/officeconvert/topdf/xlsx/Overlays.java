package stirling.software.officeconvert.topdf.xlsx;

import java.awt.Color;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import javax.xml.namespace.QName;

import org.apache.poi.ss.usermodel.BorderFormatting;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.DifferentialStyleProvider;
import org.apache.poi.ss.usermodel.FontFormatting;
import org.apache.poi.ss.usermodel.PatternFormatting;
import org.apache.poi.ss.usermodel.TableStyle;
import org.apache.poi.ss.usermodel.TableStyleType;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFDxfStyleProvider;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlException;
import org.apache.xmlbeans.XmlObject;
import org.apache.xmlbeans.XmlOptions;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCfRule;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCfvo;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTColor;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTConditionalFormatting;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTDxf;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTExtension;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorksheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STCfType;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STConditionalFormattingOperator;
import org.w3c.dom.Element;

import stirling.software.officeconvert.topdf.RenderJob;
import stirling.software.officeconvert.topdf.io.ActiveContent;
import stirling.software.officeconvert.topdf.io.Dom;
import stirling.software.officeconvert.topdf.io.OfficeZip;
import stirling.software.officeconvert.topdf.io.Relationship;

// Formatting Excel draws on top of the cell styles: table styles (under direct formatting) and conditional formats
// whose rules need only cached values and constants (over it); formula rules are never evaluated
final class Overlays {

    record Delta(Color fill, Color font, boolean bold, boolean italic, BorderLine top, BorderLine bottom,
            BorderLine left, BorderLine right, String format) {

        static final Delta EMPTY = new Delta(null, null, false, false, null, null, null, null, null);

        Delta then(Delta o) {
            return new Delta(o.fill != null ? o.fill : fill, o.font != null ? o.font : font, bold || o.bold,
                    italic || o.italic, o.top != null ? o.top : top, o.bottom != null ? o.bottom : bottom,
                    o.left != null ? o.left : left, o.right != null ? o.right : right,
                    o.format != null ? o.format : format);
        }
    }

    record Bar(double fraction, Color color, String iconSet, int icon, boolean valueHidden) {}

    // One sparkline: the values read from its source range (NaN where a cell was blank or not a number),
    // the group colours and point flags, the effective axis when the group set a custom or shared one,
    // and how blanks are plotted ("gap", "span" or "zero")
    record Spark(String type, double[] values, Color series, Color negative, Color markers, Color first,
            Color last, Color high, Color low, boolean showMarkers, boolean highShown, boolean lowShown,
            boolean firstShown, boolean lastShown, boolean negativeShown, double lineWeight,
            Double manualMin, Double manualMax, String emptyAs, boolean rightToLeft) {}

    private record Pending(long key, double[] values) {}

    private static final int MAX_CELLS = 500_000;

    private final Book book;

    private final Map<Long, Delta> under = new HashMap<>();

    private final Map<Long, Delta> over = new HashMap<>();

    private final Map<Long, Bar> bars = new HashMap<>();

    private final Map<Long, Spark> sparks = new HashMap<>();

    private final Map<CTCfRule, CTDxf> inline = new IdentityHashMap<>();

    private static final String X14 = "http://schemas.microsoft.com/office/spreadsheetml/2009/9/main";

    private static final String XM = "http://schemas.microsoft.com/office/excel/2006/main";

    private static final String NS = "declare namespace x14='" + X14 + "' declare namespace xm='" + XM + "' ";

    /** Rule types whose second formula names the text they match; the others never read it. */
    private static final Set<STCfType.Enum> TEXT_RULES = Set.of(STCfType.CONTAINS_TEXT, STCfType.NOT_CONTAINS_TEXT,
            STCfType.BEGINS_WITH, STCfType.ENDS_WITH);

    private long budget = 5_000_000;

    private final CfFormula.Work formulaWork = new CfFormula.Work(50_000_000);

    private Overlays(Book book) {
        this.book = book;
    }

    static Overlays read(Book book, String sheetPart, CTWorksheet ws, String sheetName, Grid grid,
            RenderJob job) throws InterruptedIOException {
        Overlays o = new Overlays(book);
        try {
            o.tables(sheetPart, job);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (java.io.IOException | RuntimeException e) {
            job.warn("A table style could not be read");
        }
        try {
            o.sparklines(ws, grid, sheetName, job);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (RuntimeException e) {
            job.warn("A sparkline could not be read");
        }
        try {
            o.conditional(ws, grid, job);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (RuntimeException e) {
            job.warn("A conditional format could not be read");
        }
        return o;
    }

    boolean isEmpty() {
        return under.isEmpty() && over.isEmpty() && bars.isEmpty() && sparks.isEmpty();
    }

    Map<Long, Delta> under() {
        return under;
    }

    Map<Long, Delta> over() {
        return over;
    }

    boolean hasBars() {
        return !bars.isEmpty();
    }

    Map<Long, Bar> bars() {
        return bars;
    }

    Bar bar(int row, int col) {
        return bars.get(key(row, col));
    }

    boolean hasSparklines() {
        return !sparks.isEmpty();
    }

    Spark spark(int row, int col) {
        return sparks.get(key(row, col));
    }

    Map<Long, Spark> sparks() {
        return sparks;
    }

    static long key(int row, int col) {
        return (long) row << 16 | col;
    }

    private void tables(String sheetPart, RenderJob job) throws java.io.IOException {
        OfficeZip zip = job.zip();
        StylesTable styles = book.workbook().styles;
        for (Relationship r : zip.relationships(sheetPart).ofType("table")) {
            if (!ActiveContent.mayFollow(r) || under.size() > MAX_CELLS) {
                continue;
            }
            Element t;
            try {
                t = zip.xml(r).getDocumentElement();
            } catch (java.io.IOException e) {
                continue;
            }
            Element info = Dom.kid(t, "tableStyleInfo");
            String name = Dml.attr(info, "name");
            TableStyle style = null;
            if (name != null && styles != null) {
                try {
                    style = styles.getTableStyle(name);
                } catch (RuntimeException e) {
                    style = null;
                }
            }
            String ref = Dml.attr(t, "ref");
            if (style == null || ref == null) {
                continue;
            }
            CellRangeAddress range = CellRangeAddress.valueOf(ref);
            int header = (int) Dml.number(t, "headerRowCount", 1);
            int totals = (int) Dml.number(t, "totalsRowCount", 0);
            table(style, range, header, totals, Dml.flag(info, "showFirstColumn"), Dml.flag(info, "showLastColumn"),
                    Dml.flag(info, "showRowStripes"), Dml.flag(info, "showColumnStripes"), job);
        }
    }

    private void table(TableStyle style, CellRangeAddress range, int header, int totals, boolean firstCol,
            boolean lastCol, boolean rowStripes, boolean colStripes, RenderJob job) throws InterruptedIOException {
        int r0 = range.getFirstRow();
        int r1 = range.getLastRow();
        int c0 = range.getFirstColumn();
        int c1 = range.getLastColumn();
        if ((long) (r1 - r0 + 1) * (c1 - c0 + 1) > MAX_CELLS) {
            return;
        }
        int dataFirst = r0 + header;
        int dataLast = r1 - totals;
        Map<Long, Delta> cells = new HashMap<>();
        region(cells, style.getStyle(TableStyleType.wholeTable), r0, r1, c0, c1);
        if (colStripes) {
            stripes(cells, style, TableStyleType.firstColumnStripe, TableStyleType.secondColumnStripe, c0, c1, false,
                    dataFirst, dataLast);
        }
        if (rowStripes) {
            stripes(cells, style, TableStyleType.firstRowStripe, TableStyleType.secondRowStripe, dataFirst, dataLast,
                    true, c0, c1);
        }
        if (lastCol) {
            region(cells, style.getStyle(TableStyleType.lastColumn), r0, r1, c1, c1);
        }
        if (firstCol) {
            region(cells, style.getStyle(TableStyleType.firstColumn), r0, r1, c0, c0);
        }
        if (header > 0) {
            region(cells, style.getStyle(TableStyleType.headerRow), r0, dataFirst - 1, c0, c1);
        }
        if (totals > 0) {
            region(cells, style.getStyle(TableStyleType.totalRow), dataLast + 1, r1, c0, c1);
        }
        if (header > 0 && firstCol) {
            region(cells, style.getStyle(TableStyleType.firstHeaderCell), r0, r0, c0, c0);
        }
        if (header > 0 && lastCol) {
            region(cells, style.getStyle(TableStyleType.lastHeaderCell), r0, r0, c1, c1);
        }
        if (totals > 0 && firstCol) {
            region(cells, style.getStyle(TableStyleType.firstTotalCell), r1, r1, c0, c0);
        }
        if (totals > 0 && lastCol) {
            region(cells, style.getStyle(TableStyleType.lastTotalCell), r1, r1, c1, c1);
        }
        job.checkpoint();
        for (Map.Entry<Long, Delta> e : cells.entrySet()) {
            under.merge(e.getKey(), e.getValue(), Delta::then);
        }
    }

    private void stripes(Map<Long, Delta> cells, TableStyle style, TableStyleType first, TableStyleType second,
            int from, int to, boolean rows, int a0, int a1) {
        DifferentialStyleProvider s1 = style.getStyle(first);
        DifferentialStyleProvider s2 = style.getStyle(second);
        int n1 = Math.max(1, s1 == null ? 1 : s1.getStripeSize());
        int n2 = Math.max(1, s2 == null ? 1 : s2.getStripeSize());
        int at = from;
        boolean odd = true;
        while (at <= to) {
            int size = odd ? n1 : n2;
            int end = Math.min(to, at + size - 1);
            DifferentialStyleProvider s = odd ? s1 : s2;
            if (rows) {
                region(cells, s, at, end, a0, a1);
            } else {
                region(cells, s, a0, a1, at, end);
            }
            at = end + 1;
            odd = !odd;
        }
    }

    private void region(Map<Long, Delta> cells, DifferentialStyleProvider s, int r0, int r1, int c0, int c1) {
        if (s == null || r1 < r0 || c1 < c0) {
            return;
        }
        Color fill = fill(s.getPatternFormatting());
        FontFormatting f = s.getFontFormatting();
        Color font = f == null ? null : color(f.getFontColor());
        boolean bold = f != null && f.isBold();
        boolean italic = f != null && f.isItalic();
        BorderFormatting b = s.getBorderFormatting();
        for (int r = r0; r <= r1; r++) {
            for (int c = c0; c <= c1; c++) {
                BorderLine top = null;
                BorderLine bottom = null;
                BorderLine left = null;
                BorderLine right = null;
                if (b != null) {
                    top = r == r0 ? line(b.getBorderTop(), b.getTopBorderColorColor())
                            : line(b.getBorderHorizontal(), b.getHorizontalBorderColorColor());
                    bottom = r == r1 ? line(b.getBorderBottom(), b.getBottomBorderColorColor())
                            : line(b.getBorderHorizontal(), b.getHorizontalBorderColorColor());
                    left = c == c0 ? line(b.getBorderLeft(), b.getLeftBorderColorColor())
                            : line(b.getBorderVertical(), b.getVerticalBorderColorColor());
                    right = c == c1 ? line(b.getBorderRight(), b.getRightBorderColorColor())
                            : line(b.getBorderVertical(), b.getVerticalBorderColorColor());
                }
                Delta d = new Delta(fill, font, bold, italic, top, bottom, left, right, null);
                cells.merge(key(r, c), d, Delta::then);
            }
        }
    }

    private BorderLine line(BorderStyle style, org.apache.poi.ss.usermodel.Color color) {
        if (style == null || style == BorderStyle.NONE) {
            return null;
        }
        return new BorderLine(style, color == null ? Color.BLACK : color(color));
    }

    private Color fill(PatternFormatting p) {
        if (p == null) {
            return null;
        }
        Color c = color(p.getFillBackgroundColorColor());
        return c != null ? c : color(p.getFillForegroundColorColor());
    }

    private Color color(org.apache.poi.ss.usermodel.Color c) {
        if (!(c instanceof XSSFColor x)) {
            return null;
        }
        return book.colors().resolve(x, null);
    }

    private void conditional(CTWorksheet ws, Grid grid, RenderJob job) throws InterruptedIOException {
        if (ws == null) {
            return;
        }
        List<Object[]> rules = new ArrayList<>();
        for (CTConditionalFormatting cf : ws.getConditionalFormattingArray()) {
            List<CellRangeAddress> ranges = ranges(cf.getSqref() == null ? List.of() : cf.getSqref());
            for (CTCfRule rule : cf.getCfRuleArray()) {
                rules.add(new Object[] {rule, ranges});
            }
            if (rules.size() > 1000) {
                break;
            }
        }
        extended(ws, grid, rules);
        if (rules.isEmpty()) {
            return;
        }
        rules.sort(Comparator.comparingInt((Object[] x) -> ((CTCfRule) x[0]).getPriority()).reversed());
        for (Object[] x : rules) {
            job.checkpoint();
            @SuppressWarnings("unchecked")
            List<CellRangeAddress> ranges = (List<CellRangeAddress>) x[1];
            rule((CTCfRule) x[0], ranges, grid, job);
        }
    }

    private static List<CellRangeAddress> ranges(List<?> sqref) {
        List<CellRangeAddress> ranges = new ArrayList<>();
        for (Object o : sqref) {
            for (String part : o.toString().strip().split("\\s+")) {
                try {
                    ranges.add(CellRangeAddress.valueOf(part));
                } catch (RuntimeException e) {
                    continue;
                }
            }
        }
        return ranges;
    }

    private void extended(CTWorksheet ws, Grid grid, List<Object[]> rules) {
        if (!ws.isSetExtLst()) {
            return;
        }
        int visited = rules.size();
        for (CTExtension ext : ws.getExtLst().getExtArray()) {
            for (XmlObject cf : ext.selectPath(NS + "./x14:conditionalFormattings/x14:conditionalFormatting")) {
                XmlObject[] sqref = cf.selectPath(NS + "./xm:sqref");
                List<CellRangeAddress> ranges = ranges(List.of(sqref.length == 0 ? "" : text(sqref[0])));
                for (XmlObject r : cf.selectPath(NS + "./x14:cfRule")) {
                    // Counts skipped rules too: dataBar and iconSet entries carry no dxf, and a file can hold
                    // millions of them.
                    if (++visited > 1000) {
                        return;
                    }
                    CTCfRule rule = extendedRule(r, grid);
                    if (rule != null) {
                        rules.add(new Object[] {rule, ranges});
                    }
                }
            }
        }
    }

    private static String text(XmlObject o) {
        try (XmlCursor c = o.newCursor()) {
            return c.getTextValue();
        }
    }

    private static String attribute(XmlObject o, String name) {
        try (XmlCursor c = o.newCursor()) {
            String v = c.getAttributeText(new QName(name));
            return v == null ? "" : v;
        }
    }

    private static void flag(XmlObject r, String name, Consumer<Boolean> set) {
        String v = attribute(r, name).strip();
        if (!v.isEmpty()) {
            set.accept(v.equals("1") || v.equalsIgnoreCase("true"));
        }
    }

    private CTCfRule extendedRule(XmlObject r, Grid grid) {
        XmlObject[] dxf = r.selectPath(NS + "./x14:dxf");
        STCfType.Enum type = STCfType.Enum.forString(attribute(r, "type"));
        if (dxf.length == 0 || type == null) {
            return null;
        }
        try {
            CTCfRule rule = CTCfRule.Factory.newInstance();
            rule.setType(type);
            STConditionalFormattingOperator.Enum op = STConditionalFormattingOperator.Enum.forString(
                    attribute(r, "operator"));
            if (op != null) {
                rule.setOperator(op);
            }
            String priority = attribute(r, "priority");
            rule.setPriority(Integer.parseInt(priority.isEmpty() ? "0" : priority));
            flag(r, "aboveAverage", rule::setAboveAverage);
            flag(r, "equalAverage", rule::setEqualAverage);
            flag(r, "bottom", rule::setBottom);
            flag(r, "percent", rule::setPercent);
            if (!attribute(r, "stdDev").isEmpty()) {
                rule.setStdDev(Integer.parseInt(attribute(r, "stdDev")));
            }
            if (!attribute(r, "rank").isEmpty()) {
                rule.setRank(Long.parseLong(attribute(r, "rank")));
            }
            List<String> formulas = new ArrayList<>();
            for (XmlObject f : r.selectPath(NS + "./xm:f")) {
                formulas.add(text(f));
                rule.addFormula(text(f));
            }
            String text = !attribute(r, "text").isEmpty() ? attribute(r, "text")
                    : formulas.size() > 1 && TEXT_RULES.contains(type) ? literal(formulas.get(1), grid) : null;
            if (text != null) {
                rule.setText(text);
            }
            inline.put(rule, CTDxf.Factory.parse(dxf[0].getDomNode(),
                    new XmlOptions().setLoadReplaceDocumentElement(null)));
            return rule;
        } catch (XmlException | RuntimeException e) {
            return null;
        }
    }

    private static String literal(String formula, Grid grid) {
        String f = formula.strip();
        if (f.length() >= 2 && f.startsWith("\"") && f.endsWith("\"")) {
            return f.substring(1, f.length() - 1).replace("\"\"", "\"");
        }
        if (!f.matches("\\$[A-Za-z]{1,3}\\$\\d+")) {
            return null;
        }
        CellReference ref = new CellReference(f);
        CellEntry e = grid.cell(ref.getRow(), ref.getCol());
        return e == null || e.text() == null ? "" : e.text().plain();
    }

    private static final int MAX_SPARK_POINTS = 1024;

    private static final int MAX_SPARKS = 10_000;

    // Sparkline groups live in the sheet's extLst beside the extended conditional formats; the values
    // come from the cached cells of this sheet, so a group whose source is another sheet is left out
    private void sparklines(CTWorksheet ws, Grid grid, String sheetName, RenderJob job)
            throws InterruptedIOException {
        if (ws == null || !ws.isSetExtLst()) {
            return;
        }
        int visited = 0;
        for (CTExtension ext : ws.getExtLst().getExtArray()) {
            for (XmlObject grp : ext.selectPath(NS + "./x14:sparklineGroups/x14:sparklineGroup")) {
                job.checkpoint();
                String type = attribute(grp, "type").strip().toLowerCase(Locale.ROOT);
                if (type.isEmpty()) {
                    type = "line";
                }
                if (type.equals("stacked") || type.equals("winloss")) {
                    type = "winloss";
                }
                if (!type.equals("line") && !type.equals("column") && !type.equals("winloss")) {
                    continue;
                }
                Color theme = book.colors().themeColor(4);
                Color series = sparkColor(grp, "colorSeries", theme != null ? theme : new Color(0x44, 0x72, 0xC4));
                double weight = numberAttr(grp, "lineWeight", 0.75);
                weight = Math.max(0.25, Math.min(6, weight));
                String minAxis = attribute(grp, "minAxisType").strip().toLowerCase(Locale.ROOT);
                String maxAxis = attribute(grp, "maxAxisType").strip().toLowerCase(Locale.ROOT);
                double minValue = numberAttr(grp, "manualMin", Double.NaN);
                double maxValue = numberAttr(grp, "manualMax", Double.NaN);
                String emptyAs = attribute(grp, "displayEmptyCellsAs").strip().toLowerCase(Locale.ROOT);
                if (emptyAs.isEmpty()) {
                    emptyAs = attribute(grp, "displayEmpty").strip().toLowerCase(Locale.ROOT);
                }
                if (!emptyAs.equals("gap") && !emptyAs.equals("span")) {
                    emptyAs = "zero";
                }
                Spark proto = new Spark(type, new double[0], series,
                        sparkColor(grp, "colorNegative", Color.RED),
                        sparkColor(grp, "colorMarkers", series),
                        sparkColor(grp, "colorFirst", Color.BLACK),
                        sparkColor(grp, "colorLast", Color.BLACK),
                        sparkColor(grp, "colorHigh", new Color(0x00, 0xB0, 0x50)),
                        sparkColor(grp, "colorLow", Color.RED),
                        flagAttr(grp, "markers"),
                        flagAttr(grp, "high"), flagAttr(grp, "low"), flagAttr(grp, "first"),
                        flagAttr(grp, "last"), flagAttr(grp, "negative"), weight,
                        minAxis.equals("custom") && Double.isFinite(minValue) ? minValue : null,
                        maxAxis.equals("custom") && Double.isFinite(maxValue) ? maxValue : null,
                        emptyAs, flagAttr(grp, "rightToLeft"));
                boolean showHidden = flagAttr(grp, "displayHidden");
                List<Pending> pending = new ArrayList<>();
                for (XmlObject sp : grp.selectPath(NS
                        + "./x14:sparklines/x14:sparkline")) {
                    if (++visited > MAX_SPARKS || sparks.size() + pending.size() >= MAX_SPARKS) {
                        return;
                    }
                    XmlObject[] f = sp.selectPath(NS + "./xm:f");
                    XmlObject[] sqref = sp.selectPath(NS + "./xm:sqref");
                    if (f.length == 0 || sqref.length == 0) {
                        continue;
                    }
                    spark(proto, text(f[0]), text(sqref[0]), grid, sheetName, showHidden, pending);
                }
                double groupMin = Double.POSITIVE_INFINITY;
                double groupMax = Double.NEGATIVE_INFINITY;
                for (Pending p : pending) {
                    for (double d : p.values()) {
                        double v = Double.isFinite(d) ? d : emptyAs.equals("zero") ? 0 : Double.NaN;
                        if (Double.isFinite(v)) {
                            groupMin = Math.min(groupMin, v);
                            groupMax = Math.max(groupMax, v);
                        }
                    }
                }
                for (Pending p : pending) {
                    Double axisMin = proto.manualMin();
                    if (minAxis.equals("group") && Double.isFinite(groupMin)) {
                        axisMin = groupMin;
                    }
                    Double axisMax = proto.manualMax();
                    if (maxAxis.equals("group") && Double.isFinite(groupMax)) {
                        axisMax = groupMax;
                    }
                    sparks.put(p.key(), new Spark(proto.type(), p.values(), proto.series(), proto.negative(),
                            proto.markers(), proto.first(), proto.last(), proto.high(), proto.low(),
                            proto.showMarkers(), proto.highShown(), proto.lowShown(), proto.firstShown(),
                            proto.lastShown(), proto.negativeShown(), proto.lineWeight(), axisMin, axisMax,
                            proto.emptyAs(), proto.rightToLeft()));
                }
            }
        }
    }

    private void spark(Spark proto, String formula, String sqref, Grid grid, String sheetName,
            boolean showHidden, List<Pending> out) {
        String f = formula == null ? "" : formula.strip();
        int bang = sheetBang(f);
        String sheet = bang >= 0 ? f.substring(0, bang).strip() : "";
        String ref = (bang >= 0 ? f.substring(bang + 1) : f).replace("$", "").strip();
        if (sheet.length() >= 2 && sheet.startsWith("'") && sheet.endsWith("'")) {
            sheet = sheet.substring(1, sheet.length() - 1).replace("''", "'");
        }
        if (!sheet.isEmpty() && sheetName != null && !sheet.equalsIgnoreCase(sheetName)) {
            return;
        }
        CellRangeAddress range;
        List<int[]> targets = cells(sqref);
        try {
            range = CellRangeAddress.valueOf(ref);
        } catch (RuntimeException e) {
            return;
        }
        if (targets == null || targets.isEmpty()
                || range.getFirstRow() < 0 || range.getFirstColumn() < 0
                || range.getLastRow() >= Grid.MAX_ROWS || range.getLastColumn() >= Columns.MAX) {
            return;
        }
        int rows = range.getLastRow() - range.getFirstRow() + 1;
        int cols = range.getLastColumn() - range.getFirstColumn() + 1;
        if ((long) rows * cols > MAX_SPARK_POINTS) {
            return;
        }
        List<double[]> series = new ArrayList<>();
        if (range.getFirstRow() == range.getLastRow()) {
            series.add(rowValues(grid, range.getFirstRow(), range.getFirstColumn(),
                    range.getLastColumn(), showHidden));
        } else if (range.getFirstColumn() == range.getLastColumn()) {
            series.add(columnValues(grid, range.getFirstColumn(), range.getFirstRow(),
                    range.getLastRow(), showHidden));
        } else if (targets.size() == rows) {
            for (int r = range.getFirstRow(); r <= range.getLastRow(); r++) {
                series.add(rowValues(grid, r, range.getFirstColumn(), range.getLastColumn(), showHidden));
            }
        } else if (targets.size() == 1) {
            double[] all = new double[rows * cols];
            int at = 0;
            for (int r = range.getFirstRow(); r <= range.getLastRow(); r++) {
                for (int c = range.getFirstColumn(); c <= range.getLastColumn(); c++) {
                    all[at++] = value(grid, r, c, showHidden);
                }
            }
            series.add(all);
        } else {
            return;
        }
        for (int i = 0; i < targets.size(); i++) {
            double[] values = (series.size() == 1 ? series.get(0) : series.get(i)).clone();
            if (proto.rightToLeft()) {
                for (int a = 0, b = values.length - 1; a < b; a++, b--) {
                    double t = values[a];
                    values[a] = values[b];
                    values[b] = t;
                }
            }
            int[] t = targets.get(i);
            out.add(new Pending(key(t[0], t[1]), values));
        }
    }

    private static int sheetBang(String f) {
        int bang = -1;
        boolean quoted = false;
        for (int i = 0; i < f.length(); i++) {
            char c = f.charAt(i);
            if (c == '\'') {
                if (quoted && i + 1 < f.length() && f.charAt(i + 1) == '\'') {
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (c == '!' && !quoted) {
                bang = i;
            }
        }
        return bang;
    }

    private static List<int[]> cells(String sqref) {
        if (sqref == null) {
            return null;
        }
        List<int[]> out = new ArrayList<>();
        for (String part : sqref.strip().split("\\s+")) {
            if (part.isEmpty()) {
                continue;
            }
            try {
                CellRangeAddress r = CellRangeAddress.valueOf(part.replace("$", ""));
                if (r.getFirstRow() < 0 || r.getFirstColumn() < 0 || r.getLastRow() >= Grid.MAX_ROWS
                        || r.getLastColumn() >= Columns.MAX) {
                    return null;
                }
                for (int row = r.getFirstRow(); row <= r.getLastRow(); row++) {
                    for (int col = r.getFirstColumn(); col <= r.getLastColumn(); col++) {
                        out.add(new int[] {row, col});
                        if (out.size() > MAX_SPARKS) {
                            return null;
                        }
                    }
                }
            } catch (RuntimeException e) {
                return null;
            }
        }
        return out;
    }

    private static double[] rowValues(Grid grid, int row, int first, int last, boolean showHidden) {
        double[] out = new double[last - first + 1];
        for (int c = first; c <= last; c++) {
            out[c - first] = value(grid, row, c, showHidden);
        }
        return out;
    }

    private static double[] columnValues(Grid grid, int col, int first, int last, boolean showHidden) {
        double[] out = new double[last - first + 1];
        for (int r = first; r <= last; r++) {
            out[r - first] = value(grid, r, col, showHidden);
        }
        return out;
    }

    private static double value(Grid grid, int row, int col, boolean showHidden) {
        if (!showHidden && grid.cellHidden(row, col)) {
            return Double.NaN;
        }
        CellText t = grid.storedValue(row, col);
        return t != null && t.numeric() && Double.isFinite(t.number()) ? t.number() : Double.NaN;
    }

    private static boolean flagAttr(XmlObject o, String name) {
        String v = attribute(o, name).strip();
        return v.equals("1") || v.equalsIgnoreCase("true");
    }

    private static double numberAttr(XmlObject o, String name, double fallback) {
        try {
            double d = Double.parseDouble(attribute(o, name).strip());
            return Double.isFinite(d) ? d : fallback;
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private Color sparkColor(XmlObject group, String child, Color fallback) {
        XmlObject[] found = group.selectPath(NS + "./x14:" + child + "/xm:color");
        if (found.length == 0) {
            // The colour element itself carries the CT_Color attributes in files that do not wrap xm:color
            XmlObject[] direct = group.selectPath(NS + "./x14:" + child);
            if (direct.length == 0 || attribute(direct[0], "rgb").strip().isEmpty()
                    && attribute(direct[0], "theme").strip().isEmpty()) {
                return fallback;
            }
            found = direct;
        }
        try {
            XmlObject el = found[0];
            CTColor c = CTColor.Factory.newInstance();
            String rgb = attribute(el, "rgb").strip();
            if (rgb.length() == 8) {
                byte[] v = new byte[4];
                for (int i = 0; i < 4; i++) {
                    v[i] = (byte) Integer.parseInt(rgb.substring(i * 2, i * 2 + 2), 16);
                }
                c.setRgb(v);
            } else if (rgb.length() == 6) {
                byte[] v = new byte[4];
                v[0] = (byte) 0xFF;
                for (int i = 0; i < 3; i++) {
                    v[i + 1] = (byte) Integer.parseInt(rgb.substring(i * 2, i * 2 + 2), 16);
                }
                c.setRgb(v);
            }
            String theme = attribute(el, "theme").strip();
            if (!theme.isEmpty()) {
                c.setTheme(Long.parseLong(theme));
            }
            String tint = attribute(el, "tint").strip();
            if (!tint.isEmpty()) {
                c.setTint(Double.parseDouble(tint));
            }
            String indexed = attribute(el, "indexed").strip();
            if (!indexed.isEmpty()) {
                c.setIndexed(Long.parseLong(indexed));
            }
            String auto = attribute(el, "auto").strip();
            if (!auto.isEmpty()) {
                c.setAuto(auto.equals("1") || auto.equalsIgnoreCase("true"));
            }
            return book.colors().resolve(c, fallback);
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private record Value(int row, int col, CellEntry entry) {

        boolean numeric() {
            return entry.text() != null && entry.text().numeric();
        }

        double number() {
            return entry.text().number();
        }

        String text() {
            return entry.text() == null ? "" : entry.text().plain();
        }
    }

    private List<Value> values(List<CellRangeAddress> ranges, Grid grid) {
        List<Value> out = new ArrayList<>();
        for (CellRangeAddress r : ranges) {
            for (Grid.RowInfo row : grid.rows(r.getFirstRow(), r.getLastRow()).values()) {
                for (CellEntry e : row.cells(r.getFirstColumn(), r.getLastColumn())) {
                    out.add(new Value(row.index, e.col(), e));
                    if (out.size() > MAX_CELLS) {
                        return out;
                    }
                }
            }
        }
        return out;
    }

    private void rule(CTCfRule rule, List<CellRangeAddress> ranges, Grid grid, RenderJob job)
            throws InterruptedIOException {
        String type = rule.getType() == null ? "" : rule.getType().toString();
        if (budget <= 0) {
            return;
        }
        List<Value> values = values(ranges, grid);
        budget -= values.size();
        if (values.isEmpty()) {
            return;
        }
        switch (type) {
            case "colorScale" -> colorScale(rule, values);
            case "dataBar" -> dataBar(rule, values);
            case "iconSet" -> iconSet(rule, values);
            default -> {
                Delta d = dxf(rule);
                if (d == null) {
                    return;
                }
                List<Value> hits = type.equals("expression")
                        ? expression(rule, ranges, grid, values, job) : matches(rule, type, values);
                for (Value v : hits) {
                    over.merge(key(v.row, v.col), d, Delta::then);
                }
            }
        }
    }

    private List<Value> expression(CTCfRule rule, List<CellRangeAddress> ranges, Grid grid, List<Value> values,
            RenderJob job) throws InterruptedIOException {
        List<Value> out = new ArrayList<>();
        String[] f = rule.getFormulaArray();
        CfFormula.Node node = f.length > 0 ? CfFormula.parse(f[0]) : null;
        if (node == null || !grid.storedValuesComplete()) {
            return out;
        }
        CellRangeAddress first = ranges.get(0);
        CfFormula.Cells cells = grid::storedValue;
        for (Value v : values) {
            job.checkpoint();
            Boolean hit = CfFormula.test(node, first.getFirstRow(), first.getFirstColumn(), v.row, v.col, cells,
                    formulaWork);
            if (Boolean.TRUE.equals(hit)) {
                out.add(v);
            }
        }
        if (formulaWork.spent()) {
            job.warn("Some conditional formats were not applied: their formulas are too large to evaluate");
        }
        return out;
    }

    private List<Value> matches(CTCfRule rule, String type, List<Value> values) {
        List<Value> out = new ArrayList<>();
        switch (type) {
            case "cellIs" -> {
                String[] f = rule.getFormulaArray();
                String op = rule.isSetOperator() ? rule.getOperator().toString() : "equal";
                Object a = f.length > 0 ? constant(f[0]) : null;
                Object b = f.length > 1 ? constant(f[1]) : null;
                if (a == null || (op.endsWith("etween") && b == null)) {
                    return out;
                }
                for (Value v : values) {
                    if (cellIs(v, op, a, b)) {
                        out.add(v);
                    }
                }
            }
            case "containsText", "notContainsText", "beginsWith", "endsWith" -> {
                String text = rule.getText();
                if (text == null) {
                    return out;
                }
                String t = text.toLowerCase(Locale.ROOT);
                for (Value v : values) {
                    String s = v.text().toLowerCase(Locale.ROOT);
                    boolean hit = switch (type) {
                        case "containsText" -> s.contains(t);
                        case "notContainsText" -> !s.contains(t);
                        case "beginsWith" -> s.startsWith(t);
                        default -> s.endsWith(t);
                    };
                    if (hit) {
                        out.add(v);
                    }
                }
            }
            case "containsBlanks", "notContainsBlanks" -> {
                for (Value v : values) {
                    if (v.text().isBlank() == type.equals("containsBlanks")) {
                        out.add(v);
                    }
                }
            }
            case "top10" -> {
                double[] nums = values.stream().filter(Value::numeric).mapToDouble(Value::number).sorted().toArray();
                if (nums.length == 0) {
                    return out;
                }
                long rank = rule.isSetRank() ? rule.getRank() : 10;
                int n = (int) Math.max(1, rule.getPercent() ? Math.floor(nums.length * rank / 100.0) : rank);
                n = Math.min(n, nums.length);
                double cut = rule.getBottom() ? nums[n - 1] : nums[nums.length - n];
                for (Value v : values) {
                    if (v.numeric() && (rule.getBottom() ? v.number() <= cut : v.number() >= cut)) {
                        out.add(v);
                    }
                }
            }
            case "aboveAverage" -> {
                double[] nums = values.stream().filter(Value::numeric).mapToDouble(Value::number).toArray();
                if (nums.length == 0) {
                    return out;
                }
                double mean = Arrays.stream(nums).average().orElse(0);
                double sd = Math.sqrt(Arrays.stream(nums).map(x -> (x - mean) * (x - mean)).sum()
                        / Math.max(1, nums.length - 1));
                boolean above = !rule.isSetAboveAverage() || rule.getAboveAverage();
                double limit = mean + (above ? 1 : -1) * (rule.isSetStdDev() ? rule.getStdDev() * sd : 0);
                for (Value v : values) {
                    if (!v.numeric()) {
                        continue;
                    }
                    double x = v.number();
                    boolean hit = above ? x > limit || rule.getEqualAverage() && x == limit
                            : x < limit || rule.getEqualAverage() && x == limit;
                    if (hit) {
                        out.add(v);
                    }
                }
            }
            case "duplicateValues", "uniqueValues" -> {
                Map<String, Integer> counts = new HashMap<>();
                for (Value v : values) {
                    counts.merge(identity(v), 1, Integer::sum);
                }
                for (Value v : values) {
                    if (!v.text().isEmpty() && (counts.get(identity(v)) > 1) == type.equals("duplicateValues")) {
                        out.add(v);
                    }
                }
            }
            default -> {
            }
        }
        return out;
    }

    private static String identity(Value v) {
        return v.numeric() ? "n" + v.number() : "t" + v.text().toLowerCase(Locale.ROOT);
    }

    // Only a number or a quoted string counts; a reference or a function would need evaluation and is skipped
    private static Object constant(String formula) {
        if (formula == null) {
            return null;
        }
        String f = formula.strip();
        if (f.length() >= 2 && f.startsWith("\"") && f.endsWith("\"")) {
            return f.substring(1, f.length() - 1).replace("\"\"", "\"");
        }
        try {
            return Double.parseDouble(f);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean cellIs(Value v, String op, Object a, Object b) {
        int ca;
        int cb = 0;
        if (a instanceof Double x) {
            if (!v.numeric()) {
                return false;
            }
            ca = Double.compare(v.number(), x);
            if (b instanceof Double y) {
                cb = Double.compare(v.number(), y);
            }
        } else {
            if (v.numeric()) {
                return false;
            }
            ca = v.text().compareToIgnoreCase((String) a);
            if (b instanceof String y) {
                cb = v.text().compareToIgnoreCase(y);
            }
        }
        return switch (op) {
            case "equal" -> ca == 0;
            case "notEqual" -> ca != 0;
            case "greaterThan" -> ca > 0;
            case "greaterThanOrEqual" -> ca >= 0;
            case "lessThan" -> ca < 0;
            case "lessThanOrEqual" -> ca <= 0;
            case "between" -> b != null && (ca >= 0 && cb <= 0 || ca <= 0 && cb >= 0);
            case "notBetween" -> b != null && !(ca >= 0 && cb <= 0 || ca <= 0 && cb >= 0);
            default -> false;
        };
    }

    private Delta dxf(CTCfRule rule) {
        StylesTable styles = book.workbook().styles;
        CTDxf dxf = inline.get(rule);
        if (dxf == null) {
            if (!rule.isSetDxfId() || styles == null || rule.getDxfId() < 0
                    || rule.getDxfId() >= styles._getDXfsSize()) {
                return null;
            }
            dxf = styles.getDxfAt((int) rule.getDxfId());
        }
        Map<Long, Delta> one = new HashMap<>();
        region(one, new XSSFDxfStyleProvider(dxf, 1, styles == null ? null : styles.getIndexedColors()), 0, 0, 0, 0);
        Delta d = one.getOrDefault(0L, Delta.EMPTY);
        String format = dxf.isSetNumFmt() ? dxf.getNumFmt().getFormatCode() : null;
        return format == null || format.isEmpty() ? d : d.then(new Delta(null, null, false, false, null, null, null,
                null, format));
    }

    private double[] scale(CTCfvo[] cfvo, List<Value> values) {
        double[] nums = values.stream().filter(Value::numeric).mapToDouble(Value::number).sorted().toArray();
        if (nums.length == 0) {
            return null;
        }
        double[] out = new double[cfvo.length];
        for (int i = 0; i < cfvo.length; i++) {
            String type = cfvo[i].getType() == null ? "num" : cfvo[i].getType().toString();
            Object c = cfvo[i].getVal() == null ? null : constant(cfvo[i].getVal());
            double v = c instanceof Double d ? d : 0;
            out[i] = switch (type) {
                case "min" -> nums[0];
                case "max" -> nums[nums.length - 1];
                case "num" -> {
                    if (!(c instanceof Double)) {
                        yield Double.NaN;
                    }
                    yield v;
                }
                case "percent" -> nums[0] + (nums[nums.length - 1] - nums[0]) * v / 100;
                case "percentile" -> percentile(nums, v);
                default -> Double.NaN;
            };
            if (Double.isNaN(out[i])) {
                return null;
            }
        }
        return out;
    }

    private static double percentile(double[] sorted, double p) {
        double pos = Math.max(0, Math.min(1, p / 100)) * (sorted.length - 1);
        int lo = (int) Math.floor(pos);
        int hi = Math.min(sorted.length - 1, lo + 1);
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo);
    }

    private void colorScale(CTCfRule rule, List<Value> values) {
        if (!rule.isSetColorScale()) {
            return;
        }
        CTCfvo[] cfvo = rule.getColorScale().getCfvoArray();
        var ctColors = rule.getColorScale().getColorArray();
        if (cfvo.length < 2 || ctColors.length != cfvo.length) {
            return;
        }
        double[] at = scale(cfvo, values);
        if (at == null) {
            return;
        }
        Color[] colors = new Color[ctColors.length];
        for (int i = 0; i < colors.length; i++) {
            colors[i] = book.colors().resolve(ctColors[i], Color.WHITE);
        }
        for (Value v : values) {
            if (!v.numeric()) {
                continue;
            }
            double x = v.number();
            Color c = colors[colors.length - 1];
            if (x <= at[0]) {
                c = colors[0];
            } else {
                for (int i = 0; i + 1 < at.length; i++) {
                    if (x <= at[i + 1]) {
                        double t = at[i + 1] == at[i] ? 1 : (x - at[i]) / (at[i + 1] - at[i]);
                        c = mix(colors[i], colors[i + 1], t);
                        break;
                    }
                }
            }
            over.merge(key(v.row, v.col), new Delta(c, null, false, false, null, null, null, null, null), Delta::then);
        }
    }

    private static Color mix(Color a, Color b, double t) {
        return new Color((int) Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
                (int) Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                (int) Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    private void iconSet(CTCfRule rule, List<Value> values) {
        if (!rule.isSetIconSet()) {
            return;
        }
        String set = rule.getIconSet().isSetIconSet() ? rule.getIconSet().getIconSet().toString() : "3TrafficLights1";
        CTCfvo[] cfvo = rule.getIconSet().getCfvoArray();
        int count = Character.isDigit(set.charAt(0)) ? set.charAt(0) - '0' : 3;
        if (cfvo.length != count) {
            return;
        }
        double[] at = scale(cfvo, values);
        if (at == null) {
            return;
        }
        boolean reverse = rule.getIconSet().isSetReverse() && rule.getIconSet().getReverse();
        boolean hidden = rule.getIconSet().isSetShowValue() && !rule.getIconSet().getShowValue();
        for (Value v : values) {
            if (!v.numeric()) {
                continue;
            }
            int icon = 0;
            for (int i = 1; i < at.length; i++) {
                boolean gte = !cfvo[i].isSetGte() || cfvo[i].getGte();
                if (gte ? v.number() >= at[i] : v.number() > at[i]) {
                    icon = i;
                }
            }
            bars.put(key(v.row, v.col), new Bar(0, null, set, reverse ? count - 1 - icon : icon, hidden));
        }
    }

    private void dataBar(CTCfRule rule, List<Value> values) {
        if (!rule.isSetDataBar()) {
            return;
        }
        CTCfvo[] cfvo = rule.getDataBar().getCfvoArray();
        if (cfvo.length < 2) {
            return;
        }
        double[] at = scale(cfvo, values);
        if (at == null) {
            return;
        }
        Color color = book.colors().resolve(rule.getDataBar().getColor(), new Color(0x638EC6));
        double min = rule.getDataBar().isSetMinLength() ? rule.getDataBar().getMinLength() / 100.0 : 0.1;
        double max = rule.getDataBar().isSetMaxLength() ? rule.getDataBar().getMaxLength() / 100.0 : 0.9;
        boolean hidden = rule.getDataBar().isSetShowValue() && !rule.getDataBar().getShowValue();
        for (Value v : values) {
            if (!v.numeric()) {
                continue;
            }
            double t = at[1] == at[0] ? 1 : (v.number() - at[0]) / (at[1] - at[0]);
            t = Math.max(0, Math.min(1, t));
            bars.put(key(v.row, v.col), new Bar(min + (max - min) * t, color, null, 0, hidden));
        }
    }
}
