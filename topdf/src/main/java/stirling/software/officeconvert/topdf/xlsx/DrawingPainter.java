package stirling.software.officeconvert.topdf.xlsx;

import java.awt.Color;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.w3c.dom.Element;

import stirling.software.officeconvert.topdf.dml.DmlShapes;
import stirling.software.officeconvert.topdf.docx.Charts;
import stirling.software.officeconvert.topdf.io.DecodedPicture;
import stirling.software.officeconvert.topdf.pdf.Crop;
import stirling.software.officeconvert.topdf.pdf.Fill;
import stirling.software.officeconvert.topdf.pdf.PdfCanvas;
import stirling.software.officeconvert.topdf.pdf.Stroke;

final class DrawingPainter {

    private static final Color CONTROL_EDGE = new Color(0x45, 0x45, 0x45);

    private static final Color BUTTON_FACE = new Color(0xF0, 0xF0, 0xF0);

    private final Grid grid;

    private final PdfCanvas canvas;

    private final Band rows;

    private final Band cols;

    private final double originX;

    private final double originY;

    private final double colScale;

    private final double mirror;

    private final BandOffsets rowOffsets;

    private final BandOffsets colOffsets;

    private final String sheet;

    // A mirror width above zero places each drawing mirrored across it, as a right-to-left sheet shows it
    DrawingPainter(Grid grid, PdfCanvas canvas, Band rows, Band cols, double originX, double originY,
            double mirror, String sheet) {
        this.sheet = sheet;
        this.mirror = mirror;
        this.grid = grid;
        this.canvas = canvas;
        this.rows = rows;
        this.cols = cols;
        this.rowOffsets = new BandOffsets(rows);
        this.colOffsets = new BandOffsets(cols);
        this.originX = originX;
        this.originY = originY;
        PrintMetrics m = grid.book().metrics();
        this.colScale = m.printerDigit() * PrintMetrics.PX / (m.screenDigit() * 0.75);
    }

    void paint(Drawings drawings) throws IOException {
        for (Drawings.Item item : drawings.items) {
            grid.book().job().checkpoint();
            double[] r = rect(item);
            if (r == null || !(r[2] > 0 || r[3] > 0)) {
                continue;
            }
            double reach = item.rotation() % 180 == 0 ? 0 : Math.max(r[2], r[3]) / 2;
            if (r[0] - reach > cols.length() + originX + 2 || r[1] - reach > rows.length() + originY + 2
                    || r[0] + r[2] + reach < originX - 2 || r[1] + r[3] + reach < originY - 2) {
                continue;
            }
            if (mirror > 0) {
                r[0] = mirror - r[0] - r[2];
            }
            if (item.chart() != null) {
                Book book = grid.book();
                if (!Charts.draw(book.job(), item.chart(), book.workbook().themePart, canvas, (float) r[0],
                        (float) r[1], (float) r[2], (float) r[3], book.chartResolver(sheet))) {
                    if (item.fallback() == null || !drawn(item.fallback(), r, item)) {
                        book.job().warn("A chart on sheet " + sheet + " could not be drawn (" + item.chart() + ")");
                    }
                }
            } else if (item.picture() != null) {
                picture(item, r);
            } else if (item.control() != null) {
                control(item, r);
            } else {
                shape(item, r);
            }
        }
    }

    private double[] rect(Drawings.Item item) {
        double x0;
        double y0;
        double x1;
        double y1;
        if (item.from() != null) {
            x0 = x(item.from());
            y0 = y(item.from());
            if (item.to() != null) {
                x1 = x(item.to());
                y1 = y(item.to());
            } else {
                x1 = x0 + item.absW();
                y1 = y0 + item.absH();
            }
        } else {
            // Excel prints an extent, and an absolute position, at its size in points; only cells stretch
            x0 = originX + item.absX() - absolute(cols.first, true);
            y0 = originY + item.absY() - absolute(rows.first, false);
            x1 = x0 + item.absW();
            y1 = y0 + item.absH();
        }
        if (item.child() != null) {
            Drawings.Rect c = item.child();
            double w = x1 - x0;
            double h = y1 - y0;
            return new double[] {x0 + c.x() * w, y0 + c.y() * h, c.w() * w, c.h() * h};
        }
        return new double[] {x0, y0, x1 - x0, y1 - y0};
    }

    private double absolute(int index, boolean columns) {
        double at = 0;
        int limit = Math.min(index, columns ? Columns.MAX : 200_000);
        for (int i = 0; i < limit; i++) {
            at += columns ? grid.columnWidth(i) : grid.rowHeight(i);
        }
        return at;
    }

    private double x(Drawings.Anchor a) {
        double w = grid.columnWidth(a.col());
        return originX + colOffsets.start(a.col()) + Math.min(a.colOff() * colScale, w);
    }

    private double y(Drawings.Anchor a) {
        double h = grid.rowHeight(a.row());
        return originY + rowOffsets.start(a.row()) + Math.min(a.rowOff() * grid.rowFactor(), h);
    }

    // A chart's fallback picture, drawn where the chart itself could not be
    private boolean drawn(String part, double[] r, Drawings.Item item) throws IOException {
        DecodedPicture pic = grid.book().picture(part);
        if (pic == null) {
            return false;
        }
        canvas.image(pic, (float) r[0], (float) r[1], (float) r[2], (float) r[3], Crop.NONE,
                (float) item.rotation(), item.flipH(), item.flipV(), 1);
        return true;
    }

    private void picture(Drawings.Item item, double[] r) throws IOException {
        DecodedPicture pic = grid.book().picture(item.picture());
        if (pic == null) {
            return;
        }
        Crop crop = crop(item.crop());
        canvas.image(pic, (float) r[0], (float) r[1], (float) r[2], (float) r[3], crop, (float) item.rotation(),
                item.flipH(), item.flipV(), 1);
    }

    // A form control as Excel prints it: its box, button or frame, then its label
    private void control(Drawings.Item item, double[] r) throws IOException {
        float x = (float) r[0];
        float y = (float) r[1];
        float w = (float) r[2];
        float h = (float) r[3];
        Stroke edge = Stroke.solid(0.75f, CONTROL_EDGE);
        float s = Math.min(9.5f, Math.min(w, h) - 1);
        float bx = x + 3.6f;
        float by = y + (h - s) / 2;
        switch (item.control()) {
            case "checkbox" -> {
                if (s > 2) {
                    canvas.rect(bx, by, s, s, Fill.solid(Color.WHITE), edge);
                    if (item.checked()) {
                        Path2D.Float tick = new Path2D.Float();
                        tick.moveTo(bx + 0.2f * s, by + 0.5f * s);
                        tick.lineTo(bx + 0.42f * s, by + 0.72f * s);
                        tick.lineTo(bx + 0.8f * s, by + 0.28f * s);
                        canvas.draw(tick, null, Stroke.solid(Math.max(0.75f, s / 8), Color.BLACK));
                    }
                }
            }
            case "radio" -> {
                if (s > 2) {
                    canvas.ellipse(bx, by, s, s, Fill.solid(Color.WHITE), edge);
                    if (item.checked()) {
                        canvas.ellipse(bx + 0.3f * s, by + 0.3f * s, 0.4f * s, 0.4f * s, Fill.solid(Color.BLACK), null);
                    }
                }
            }
            case "button" -> canvas.rect(x, y, w, h, Fill.solid(BUTTON_FACE), edge);
            case "gbox" -> canvas.rect(x, y + Math.min(4, h / 2), w, h - Math.min(4, h / 2), null, edge);
            case "drop", "list" -> {
                canvas.rect(x, y, w, h, Fill.solid(Color.WHITE), edge);
                float b = Math.min(h, w / 2);
                if (item.control().equals("drop") && b > 4) {
                    canvas.rect(x + w - b, y, b, h, Fill.solid(BUTTON_FACE), edge);
                    Path2D.Float arrow = new Path2D.Float();
                    arrow.moveTo(x + w - b * 0.7f, y + h / 2 - b * 0.1f);
                    arrow.lineTo(x + w - b * 0.3f, y + h / 2 - b * 0.1f);
                    arrow.lineTo(x + w - b * 0.5f, y + h / 2 + b * 0.12f);
                    arrow.closePath();
                    canvas.draw(arrow, Fill.solid(Color.BLACK), null);
                }
            }
            default -> {
            }
        }
        if (item.text() != null && !item.text().isEmpty()) {
            canvas.save();
            try {
                text(item, x, y, w, h);
            } finally {
                canvas.restore();
            }
        }
    }

    private static Crop crop(Element src) {
        if (src == null) {
            return Crop.NONE;
        }
        float l = (float) (Dml.number(src, "l", 0) / 100000.0);
        float t = (float) (Dml.number(src, "t", 0) / 100000.0);
        float rr = (float) (Dml.number(src, "r", 0) / 100000.0);
        float b = (float) (Dml.number(src, "b", 0) / 100000.0);
        if (!(l + rr < 0.99 && t + b < 0.99)) {
            return Crop.NONE;
        }
        return new Crop(l, t, rr, b);
    }

    private void shape(Drawings.Item item, double[] r) throws IOException {
        float x = (float) r[0];
        float y = (float) r[1];
        float w = (float) r[2];
        float h = (float) r[3];
        canvas.save();
        try {
            if (item.rotation() != 0) {
                canvas.rotate((float) item.rotation(), x + w / 2, y + h / 2);
            }
            Fill fill = item.fill() == null ? null : Fill.solid(item.fill());
            Stroke stroke = item.line() == null ? null : Stroke.solid((float) Math.max(0.25, item.lineWidth()),
                    item.line());
            String g = item.geometry() == null ? "rect" : item.geometry();
            List<DmlShapes.Outline> outlines = item.custom() != null
                    ? DmlShapes.custom(item.custom(), new Rectangle2D.Float(x, y, w, h))
                    : g.equals("line") || g.startsWith("straightConnector") ? null
                    : DmlShapes.preset(g, item.adjust(), new Rectangle2D.Float(x, y, w, h));
            if (item.connector() && outlines == null || g.equals("line") || g.startsWith("straightConnector")) {
                if (stroke != null) {
                    boolean down = item.flipV() == item.flipH();
                    float x0 = x;
                    float y0 = down ? y : y + h;
                    float x1 = x + w;
                    float y1 = down ? y + h : y;
                    if (item.flipH()) {
                        x0 = x + w;
                        x1 = x;
                        y0 = down ? y + h : y;
                        y1 = down ? y : y + h;
                    }
                    canvas.line(x0, y0, x1, y1, stroke);
                    arrow(item.head(), x1, y1, x0, y0, stroke);
                    arrow(item.tail(), x0, y0, x1, y1, stroke);
                }
            } else if (outlines != null) {
                canvas.save();
                try {
                    if (item.flipH() || item.flipV()) {
                        canvas.translate(x + w / 2, y + h / 2);
                        canvas.scale(item.flipH() ? -1 : 1, item.flipV() ? -1 : 1);
                        canvas.translate(-(x + w / 2), -(y + h / 2));
                    }
                    for (DmlShapes.Outline o : outlines) {
                        canvas.draw(o.shape(), o.filled() ? fill : null, o.stroked() ? stroke : null);
                        if (o.stroked() && stroke != null && (item.head() != null || item.tail() != null)) {
                            pathArrows(item, o.shape(), stroke);
                        }
                    }
                } finally {
                    canvas.restore();
                }
            } else if (g.equals("ellipse") || g.equals("flowChartConnector")) {
                canvas.ellipse(x, y, w, h, fill, stroke);
            } else if (g.startsWith("roundRect") || g.equals("flowChartAlternateProcess")) {
                float rad = Math.min(w, h) * 0.16667f;
                canvas.roundRect(x, y, w, h, rad, rad, fill, stroke);
            } else if (g.equals("triangle")) {
                Path2D.Float p = new Path2D.Float();
                p.moveTo(x + w / 2, y);
                p.lineTo(x + w, y + h);
                p.lineTo(x, y + h);
                p.closePath();
                canvas.draw(p, fill, stroke);
            } else if (g.equals("diamond") || g.equals("flowChartDecision")) {
                Path2D.Float p = new Path2D.Float();
                p.moveTo(x + w / 2, y);
                p.lineTo(x + w, y + h / 2);
                p.lineTo(x + w / 2, y + h);
                p.lineTo(x, y + h / 2);
                p.closePath();
                canvas.draw(p, fill, stroke);
            } else {
                canvas.rect(x, y, w, h, fill, stroke);
            }
            if (item.text() != null && !item.text().isEmpty()) {
                text(item, x, y, w, h);
            }
        } finally {
            canvas.restore();
        }
    }

    // A line end drawn at (tipX, tipY), pointing away from (fromX, fromY), sized from the line width like Excel's
    private void pathArrows(Drawings.Item item, java.awt.Shape shape, Stroke stroke) throws IOException {
        double[] c = new double[6];
        double[] start = null;
        double[] afterStart = null;
        double[] end = null;
        double[] beforeEnd = null;
        double[] cursor = null;
        boolean firstPath = true;
        for (java.awt.geom.PathIterator it = shape.getPathIterator(null); !it.isDone(); it.next()) {
            int type = it.currentSegment(c);
            if (type == java.awt.geom.PathIterator.SEG_CLOSE) {
                return;
            }
            if (type == java.awt.geom.PathIterator.SEG_MOVETO) {
                cursor = new double[] {c[0], c[1]};
                firstPath = start == null;
                start = start == null ? cursor : start;
                continue;
            }
            if (cursor == null) {
                continue;
            }
            int count = type == java.awt.geom.PathIterator.SEG_CUBICTO ? 3
                    : type == java.awt.geom.PathIterator.SEG_QUADTO ? 2 : 1;
            double[][] pts = new double[count + 1][];
            pts[0] = cursor;
            for (int k = 0; k < count; k++) {
                pts[k + 1] = new double[] {c[2 * k], c[2 * k + 1]};
            }
            for (int k = 1; firstPath && afterStart == null && k <= count; k++) {
                afterStart = distinct(pts[k], start) ? pts[k] : null;
            }
            for (int k = count - 1; k >= 0; k--) {
                if (distinct(pts[k], pts[count])) {
                    end = pts[count];
                    beforeEnd = pts[k];
                    break;
                }
            }
            cursor = pts[count];
        }
        if (start != null && afterStart != null) {
            aimedArrow(item.head(), afterStart, start, stroke);
        }
        if (beforeEnd != null) {
            aimedArrow(item.tail(), beforeEnd, end, stroke);
        }
    }

    private void aimedArrow(String type, double[] from, double[] tip, Stroke stroke) throws IOException {
        double dx = tip[0] - from[0];
        double dy = tip[1] - from[1];
        double len = Math.hypot(dx, dy);
        arrow(type, (float) (tip[0] - dx / len), (float) (tip[1] - dy / len), (float) tip[0], (float) tip[1], stroke);
    }

    private static boolean distinct(double[] a, double[] b) {
        return Math.abs(a[0] - b[0]) > 1e-6 || Math.abs(a[1] - b[1]) > 1e-6;
    }

    private void arrow(String type, float fromX, float fromY, float tipX, float tipY, Stroke stroke)
            throws IOException {
        if (type == null) {
            return;
        }
        double dx = tipX - fromX;
        double dy = tipY - fromY;
        double len = Math.hypot(dx, dy);
        if (len < 0.01) {
            return;
        }
        float size = Math.max(3, stroke.width() * 3);
        double ux = dx / len;
        double uy = dy / len;
        Fill fill = Fill.solid(stroke.color());
        if (type.equals("oval")) {
            canvas.ellipse(tipX - size / 2, tipY - size / 2, size, size, fill, null);
            return;
        }
        Path2D.Float p = new Path2D.Float();
        p.moveTo(tipX, tipY);
        p.lineTo(tipX - ux * size - uy * size / 2, tipY - uy * size + ux * size / 2);
        if (type.equals("diamond")) {
            p.lineTo(tipX - 2 * ux * size, tipY - 2 * uy * size);
        } else if (type.equals("stealth")) {
            p.lineTo(tipX - ux * size * 0.6, tipY - uy * size * 0.6);
        }
        p.lineTo(tipX - ux * size + uy * size / 2, tipY - uy * size - ux * size / 2);
        if (type.equals("arrow")) {
            Path2D.Float open = new Path2D.Float();
            open.moveTo(tipX - ux * size - uy * size / 2, tipY - uy * size + ux * size / 2);
            open.lineTo(tipX, tipY);
            open.lineTo(tipX - ux * size + uy * size / 2, tipY - uy * size - ux * size / 2);
            canvas.draw(open, null, stroke);
            return;
        }
        p.closePath();
        canvas.draw(p, fill, null);
    }

    private void text(Drawings.Item item, double x, double y, double w, double h) throws IOException {
        double[] ins = item.insets();
        double left = x + ins[0];
        double width = Math.max(1, w - ins[0] - ins[2]);
        Typesetter t = grid.book().typesetter();
        List<Object[]> lines = new ArrayList<>();
        double total = 0;
        for (Drawings.Para p : item.text()) {
            List<TextRun> runs = p.runs();
            double size = 0;
            for (TextRun r : runs) {
                size = Math.max(size, r.font().size());
            }
            double pitch = Math.max(1, size) * 1.22;
            boolean empty = runs.stream().allMatch(r -> r.text().isEmpty());
            if (empty) {
                lines.add(new Object[] {List.of(), 0.0, pitch, p.align()});
                total += pitch;
                continue;
            }
            for (CellLayout.Line l : CellLayout.wrap(t, runs, width, 1)) {
                lines.add(new Object[] {l.runs(), l.width(), pitch, p.align()});
                total += pitch;
            }
        }
        double top = switch (item.textAnchor() == null ? "t" : item.textAnchor()) {
            case "ctr" -> y + (h - total) / 2;
            case "b" -> y + h - ins[3] - total;
            default -> y + ins[1];
        };
        canvas.save();
        try {
            canvas.clipRect((float) x, (float) y, (float) w, (float) h);
            double at = top;
            for (Object[] l : lines) {
                @SuppressWarnings("unchecked")
                List<TextRun> runs = (List<TextRun>) l[0];
                double lw = (Double) l[1];
                double pitch = (Double) l[2];
                String align = (String) l[3];
                double lx = left;
                if ("ctr".equals(align)) {
                    lx += (width - lw) / 2;
                } else if ("r".equals(align)) {
                    lx += width - lw;
                }
                double baseline = at + pitch * 0.8;
                for (TextRun r : runs) {
                    lx += t.draw(canvas, r.text(), r.font(), r.font().size(), lx, baseline);
                }
                at += pitch;
            }
        } finally {
            canvas.restore();
        }
    }
}
