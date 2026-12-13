package stirling.software.officeconvert.topdf.docx;

import java.awt.Color;
import java.util.List;
import java.util.Map;

import stirling.software.officeconvert.topdf.pdf.Stroke;

record Chart(Text title, List<Group> groups, List<String> categories, Legend legend, Axis values, Axis categoryAxis,
        Color fill, Stroke border, String font, float textSize, Color textColor, Layout plotLayout, Color plotFill,
        Stroke plotBorder, boolean date1904, Axis secondary, boolean tightScale, DataTable dataTable) {

    Chart(Text title, List<Group> groups, List<String> categories, Legend legend, Axis values, Axis categoryAxis,
            Color fill, Stroke border, String font, float textSize, Color textColor, Layout plotLayout,
            Color plotFill, Stroke plotBorder, boolean date1904, Axis secondary, boolean tightScale) {
        this(title, groups, categories, legend, values, categoryAxis, fill, border, font, textSize, textColor,
                plotLayout, plotFill, plotBorder, date1904, secondary, tightScale, null);
    }

    Chart(Text title, List<Group> groups, List<String> categories, Legend legend, Axis values, Axis categoryAxis,
            Color fill, Stroke border, String font, float textSize, Color textColor) {
        this(title, groups, categories, legend, values, categoryAxis, fill, border, font, textSize, textColor, null,
                null, null, false, null, false, null);
    }

    record DataTable(boolean horizontal, boolean vertical, boolean outline, boolean keys) {}

    enum Kind {
        BAR,
        LINE,
        AREA,
        PIE,
        DOUGHNUT,
        SCATTER,
        RADAR
    }

    record Text(String text, float size, boolean bold, Color color, String font) {

        Text(String text, float size, boolean bold, Color color) {
            this(text, size, bold, color, null);
        }
    }

    record Point(Color fill) {}

    // A marker: symbol name (circle, square, diamond, triangle, x, star, plus, dash, dot, none), size in points
    record Marker(String symbol, float size, Color fill, Color line) {}

    record Series(String name, double[] values, double[] xs, Color fill, Stroke line, boolean markers,
            List<Point> points, boolean smooth, Marker marker, Labels labels, Stroke outline, Shadow shadow,
            List<ErrorBars> errorBars, List<Trend> trends) {

        Series(String name, double[] values, double[] xs, Color fill, Stroke line, boolean markers,
                List<Point> points) {
            this(name, values, xs, fill, line, markers, points, false, null, null, null, null, List.of(), List.of());
        }
    }

    record ErrorBars(boolean x, String type, String kind, double value, double[] plus, double[] minus,
            boolean endCap, Stroke line) {}

    record Trend(String type, int order, int period, double forward, double backward, Stroke line) {}

    // An outer shadow: offset in points, blur radius in points and a colour carrying its alpha
    record Shadow(float dx, float dy, float blur, Color color) {}

    record Look(Float size, Boolean bold, Color color, String font) {

        static final Look NONE = new Look(null, null, null, null);

        Look(Float size, Boolean bold, Color color) {
            this(size, bold, color, null);
        }
    }

    record Labels(boolean value, boolean percent, boolean category, boolean series, String position, String format,
            String separator, Look look, String text, float dx, float dy, Map<Integer, Labels> points) {

        Labels(boolean value, boolean percent, boolean category, boolean series, String position, String format) {
            this(value, percent, category, series, position, format, null, Look.NONE, null, 0, 0, Map.of());
        }

        Labels(boolean value, boolean percent, boolean category) {
            this(value, percent, category, false, null, null);
        }

        boolean any() {
            return value || percent || category || series || points.values().stream().anyMatch(Labels::shown);
        }

        boolean shown() {
            return text != null ? !text.isEmpty() : value || percent || category || series;
        }

        Labels at(int point) {
            return points.getOrDefault(point, this);
        }
    }

    record Group(Kind kind, boolean horizontal, String grouping, List<Series> series, float gapWidth, float overlap,
            float holeSize, float firstSliceAngle, boolean varyColors, Labels labels, boolean secondary,
            boolean reversedOrder, boolean threeD, Stock stock) {

        Group(Kind kind, boolean horizontal, String grouping, List<Series> series, float gapWidth, float overlap,
                float holeSize, float firstSliceAngle, boolean varyColors, Labels labels) {
            this(kind, horizontal, grouping, series, gapWidth, overlap, holeSize, firstSliceAngle, varyColors, labels,
                    false, false, false, null);
        }

        Group onSecondary() {
            return new Group(kind, horizontal, grouping, series, gapWidth, overlap, holeSize, firstSliceAngle,
                    varyColors, labels, true, reversedOrder, threeD, stock);
        }

        Group inReversedOrder() {
            return new Group(kind, horizontal, grouping, series, gapWidth, overlap, holeSize, firstSliceAngle,
                    varyColors, labels, secondary, true, threeD, stock);
        }

        Group inThreeD() {
            return new Group(kind, horizontal, grouping, series, gapWidth, overlap, holeSize, firstSliceAngle,
                    varyColors, labels, secondary, reversedOrder, true, stock);
        }

        Group withStock(Stock s) {
            return new Group(kind, horizontal, grouping, series, gapWidth, overlap, holeSize, firstSliceAngle,
                    varyColors, labels, secondary, reversedOrder, threeD, s);
        }
    }

    record Stock(Stroke hiLow, Color up, Color down, Stroke bars, float gapWidth) {
    }

    record Legend(String position, float size, Layout layout, String font, Color fill, Stroke border) {

        Legend(String position, float size) {
            this(position, size, null, null, null, null);
        }

        boolean boxed() {
            return fill != null || border != null;
        }
    }

    // A manual layout in fractions of the chart: x and y are edges or offsets (factor), w and h are sizes
    record Layout(boolean inner, boolean xEdge, boolean yEdge, float x, float y, float w, float h) {}

    record Axis(boolean deleted, boolean gridlines, Color gridColor, Color lineColor, Double min, Double max,
            String format, float size, boolean reversed, Double majorUnit, Text title, Float rotation, int skip,
            boolean date, String labelPosition, boolean midCategory, float gridWidth, String majorTick, String font) {

        Axis(boolean deleted, boolean gridlines, Color gridColor, Color lineColor, Double min, Double max,
                String format, float size, boolean reversed) {
            this(deleted, gridlines, gridColor, lineColor, min, max, format, size, reversed, null, null, null, 0,
                    false, "nextTo", false, 0.75f, "none", null);
        }

        boolean labelsShown() {
            return !deleted && !"none".equals(labelPosition);
        }
    }
}
