package stirling.software.officeconvert.slides;

import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.GeneralPath;
import java.awt.geom.NoninvertibleTransformException;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType3CharProc;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.blend.BlendMode;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDShadingPattern;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.PDGraphicsState;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;

import stirling.software.officeconvert.extract.HiddenContent;
import stirling.software.officeconvert.extract.OperatorBudget;
import stirling.software.officeconvert.extract.PdfColours;
import stirling.software.officeconvert.extract.StrictFilters;
import stirling.software.officeconvert.layout.Box;

final class PaintOrder extends PDFGraphicsStreamEngine {

    enum Kind {
        FILL,
        STROKE,
        IMAGE,
        SHADING,
        TEXT,
        EFFECT_TEXT
    }

    enum Outline {
        RECT,
        ROUNDED,
        OTHER
    }

    record Mark(Kind kind, Box box, int order, float alpha, boolean opaque, Outline outline, float radius, int from,
            boolean blended, int rgb, Path2D shape, LineShape line, Gradient gradient, Stroke stroke) {}

    record Slant(float x, float y, float angle, float advance, int order) {}

    private static final int MAX_MARKS = 30_000;

    private static final double MIN_SLANT = 1.0;

    private static final double DISPLAY_SIZE = 18.0;

    private static final int MAX_SHAPES = 256;

    private static final int MAX_SEGMENTS = 512;

    private static final int MAX_CLIP_SEGMENTS = 16;

    private static final int MAX_PAGE_SEGMENTS = 3000;

    private final AffineTransform toDisplay;
    private HiddenContent hiddenContent;
    private final float width;
    private final float height;
    private final List<Mark> marks = new ArrayList<>();

    private final double[] glyphCorners = new double[8];
    private final List<int[]> groups = new ArrayList<>();
    private final List<Slant> slants = new ArrayList<>();
    private final GeneralPath path = new GeneralPath();
    private Point2D current = new Point2D.Float();
    private int order;
    private final OperatorBudget budget = new OperatorBudget("ordering paint");
    private float radius;
    private int maskedGroups;
    private int blendedGroups;
    private int transparentGroups;
    private int shapes;
    private int pageSegments;
    private final Map<PDGraphicsState, List<Path2D>> clipped = new WeakHashMap<>();
    private final Map<PDGraphicsState, Boolean> textClipped = new WeakHashMap<>();
    private boolean clipsText;
    private final Deque<List<Path2D>> formClips = new ArrayDeque<>();
    private List<Path2D> clipPaths;
    private int clipPathCount = -1;
    private Rectangle2D cachedClipBounds;

    private PaintOrder(PDPage page, AffineTransform toDisplay, float width, float height) {
        super(page);
        this.toDisplay = toDisplay;
        this.width = width;
        this.height = height;
    }

    static PaintOrder read(PDPage page, AffineTransform toDisplay, float width, float height, HiddenContent hidden) {
        PaintOrder p = new PaintOrder(page, toDisplay, width, height);
        p.hiddenContent = hidden;
        hidden.reset();
        try {
            p.processPage(page);
        } catch (IOException | RuntimeException | StackOverflowError e) {
        }
        return p;
    }

    List<Mark> marks() {
        return marks;
    }

    List<Slant> slants() {
        return slants;
    }

    int drew(Box box, float tolerance, Kind... kinds) {
        int best = -1;
        for (Mark m : marks) {
            if (m.order() > best && is(m.kind(), kinds) && near(m.box(), box, tolerance)) {
                best = m.order();
            }
        }
        return best;
    }

    int outlineWith(Box rule, float tolerance) {
        boolean horizontal = rule.width() >= rule.height();
        int best = -1;
        for (Mark m : marks) {
            if (m.kind() != Kind.STROKE || m.order() <= best) {
                continue;
            }
            Box b = m.box();
            boolean along = horizontal
                    ? (Math.abs(rule.centreY() - b.top()) <= tolerance || Math.abs(rule.centreY() - b.bottom()) <= tolerance)
                            && rule.x() >= b.x() - tolerance && rule.right() <= b.right() + tolerance
                    : (Math.abs(rule.centreX() - b.x()) <= tolerance || Math.abs(rule.centreX() - b.right()) <= tolerance)
                            && rule.top() >= b.top() - tolerance && rule.bottom() <= b.bottom() + tolerance;
            if (along) {
                best = m.order();
            }
        }
        return best;
    }

    Mark drewMark(Box box, float tolerance, Kind... kinds) {
        Mark best = null;
        for (Mark m : marks) {
            if ((best == null || m.order() > best.order()) && is(m.kind(), kinds) && near(m.box(), box, tolerance)) {
                best = m;
            }
        }
        return best;
    }

    Mark drewAround(Box box, float tolerance, Kind... kinds) {
        Mark best = null;
        for (Mark m : marks) {
            Box b = m.box();
            if (!is(m.kind(), kinds) || b.x() > box.x() + tolerance || b.top() > box.top() + tolerance
                    || b.right() < box.right() - tolerance || b.bottom() < box.bottom() - tolerance) {
                continue;
            }
            if (best == null || b.area() < best.box().area() - 1 || b.area() <= best.box().area() + 1 && m.order() > best.order()) {
                best = m;
            }
        }
        return best;
    }

    int textOver(Box box) {
        int best = -1;
        for (Mark m : marks) {
            if (m.kind() == Kind.TEXT && m.order() > best
                    && m.box().overlapArea(box) >= 0.5f * Math.min(m.box().area(), box.area())) {
                best = m.order();
            }
        }
        return best;
    }

    boolean effectGlyph(Box glyph) {
        float cx = glyph.centreX();
        float cy = glyph.centreY();
        boolean masked = false;
        for (Mark m : marks) {
            if (!m.box().grow(1f).contains(cx, cy)) {
                continue;
            }
            if (m.kind() == Kind.TEXT) {
                return false;
            }
            masked |= m.kind() == Kind.EFFECT_TEXT;
        }
        return masked;
    }

    void drewAll(Box box, float tolerance, Collection<Integer> out) {
        for (Mark m : marks) {
            if ((m.kind() == Kind.FILL || m.kind() == Kind.STROKE) && near(m.box(), box, tolerance)) {
                out.add(m.order());
            }
        }
    }

    boolean covered(Box box, int order) {
        for (Mark m : marks) {
            Box b = m.box();
            if (m.order() > order && m.opaque() && (m.kind() == Kind.FILL || m.kind() == Kind.IMAGE || m.kind() == Kind.SHADING)
                    && b.x() <= box.x() + 0.5f && b.top() <= box.top() + 0.5f && b.right() >= box.right() - 0.5f
                    && b.bottom() >= box.bottom() - 0.5f) {
                return true;
            }
        }
        return false;
    }

    void inside(Box box, Collection<Integer> out) {
        Box grown = box.grow(1f);
        for (Mark m : marks) {
            Box b = m.box();
            if (m.kind() != Kind.EFFECT_TEXT && grown.contains(b.centreX(), b.centreY())
                    && b.width() <= grown.width() + 1 && b.height() <= grown.height() + 1) {
                out.add(m.order());
            }
        }
    }

    int firstInside(Box box, Kind... kinds) {
        Box grown = box.grow(1f);
        int best = -1;
        for (Mark m : marks) {
            Box b = m.box();
            if ((best < 0 || m.order() < best) && is(m.kind(), kinds) && grown.contains(b.centreX(), b.centreY())
                    && b.width() <= grown.width() + 1 && b.height() <= grown.height() + 1) {
                best = m.order();
            }
        }
        return best;
    }

    int lastInside(Box box, Kind... kinds) {
        Box grown = box.grow(1f);
        int best = -1;
        for (Mark m : marks) {
            Box b = m.box();
            if (m.order() > best && is(m.kind(), kinds) && grown.contains(b.centreX(), b.centreY())
                    && b.width() <= grown.width() + 1 && b.height() <= grown.height() + 1) {
                best = m.order();
            }
        }
        return best;
    }

    private static boolean is(Kind k, Kind[] kinds) {
        for (Kind want : kinds) {
            if (k == want) {
                return true;
            }
        }
        return false;
    }

    private static boolean near(Box a, Box b, float t) {
        return Math.abs(a.x() - b.x()) <= t && Math.abs(a.top() - b.top()) <= t && Math.abs(a.right() - b.right()) <= t
                && Math.abs(a.bottom() - b.bottom()) <= t;
    }

    @Override
    protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
        if (!budget.run(operator)) {
            return;
        }
        try {
            Operator painted = hiddenContent == null ? operator : hiddenContent.painted(operator, operands, getResources());
            if (painted != null) {
                super.processOperator(painted, painted == operator ? operands : List.of());
            }
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
        }
    }

    @Override
    public void showForm(PDFormXObject form) throws IOException {
        if (hiddenContent != null && hiddenContent.hidden(form)) {
            return;
        }
        int span = enterGroup();
        formClips.push(clips());
        try {
            if (budget.form()) {
                super.showForm(form);
            }
        } finally {
            formClips.pop();
            exitGroup(span);
        }
    }

    @Override
    public void showTransparencyGroup(PDTransparencyGroup form) throws IOException {
        if (hiddenContent != null && hiddenContent.hidden(form)) {
            return;
        }
        int span = enterGroup();
        formClips.push(clips());
        transparentGroups++;
        try {
            if (budget.form()) {
                transparencyGroup(form);
            }
        } finally {
            transparentGroups--;
            formClips.pop();
            exitGroup(span);
        }
    }

    private void transparencyGroup(PDTransparencyGroup form) throws IOException {
        boolean masked = getGraphicsState().getSoftMask() != null;
        boolean blended = masked || blending();
        maskedGroups += masked ? 1 : 0;
        blendedGroups += blended ? 1 : 0;
        try {
            super.showTransparencyGroup(form);
        } finally {
            maskedGroups -= masked ? 1 : 0;
            blendedGroups -= blended ? 1 : 0;
        }
    }

    private int enterGroup() {
        groups.add(new int[] {order, order, groups.size() + 1});
        return groups.size() - 1;
    }

    private void exitGroup(int span) {
        int[] g = groups.get(span);
        g[1] = order;
        g[2] = groups.size();
    }

    List<int[]> groups() {
        return groups;
    }

    private boolean masked() {
        return maskedGroups > 0 || getGraphicsState().getSoftMask() != null;
    }

    private boolean patterned(RenderingMode mode) {
        return mode.isFill() && getGraphicsState().getNonStrokingColor().getColorSpace() instanceof PDPattern
                || mode.isStroke() && getGraphicsState().getStrokingColor().getColorSpace() instanceof PDPattern;
    }

    private boolean blending() {
        BlendMode blend = getGraphicsState().getBlendMode();
        return blend != null && blend != BlendMode.NORMAL && blend != BlendMode.COMPATIBLE;
    }

    private void mark(Kind kind, Rectangle2D device) {
        mark(kind, device, null);
    }

    private void mark(Kind kind, Rectangle2D device, Path2D shape) {
        mark(kind, device, shape, null);
    }

    private void mark(Kind kind, Rectangle2D device, Path2D shape, Gradient gradient) {
        mark(kind, device, shape, gradient, null);
    }

    private void mark(Kind kind, Rectangle2D device, Path2D shape, Gradient gradient, Stroke stroke) {
        float alpha = kind == Kind.STROKE ? (float) getGraphicsState().getAlphaConstant()
                : (float) getGraphicsState().getNonStrokeAlphaConstant();
        boolean path = kind == Kind.FILL || kind == Kind.STROKE;
        mark(kind, device, alpha, alpha >= 0.99f && !masked(),
                path ? outline(this.path) : Outline.OTHER, path ? radius : 0, shape, gradient, stroke);
    }

    boolean drawsShapes() {
        return shapes <= MAX_SHAPES;
    }

    private Path2D flat(int windingRule) {
        if (shapes > MAX_SHAPES || transparentGroups > 0 || blendedGroups > 0 || masked() || blending()
                || getGraphicsState().getNonStrokeAlphaConstant() < 0.01 || segments(path) > MAX_SEGMENTS) {
            return null;
        }
        Path2D.Double fill = new Path2D.Double(path);
        fill.setWindingRule(windingRule);
        Area area = new Area(fill);
        for (Path2D c : getGraphicsState().getCurrentClippingPaths()) {
            if (!clipTo(area, c)) {
                return null;
            }
        }
        for (Path2D c : clips()) {
            if (!clipTo(area, c)) {
                return null;
            }
        }
        int n = segments(area);
        if (area.isEmpty() || n > MAX_SEGMENTS) {
            return null;
        }
        pageSegments += n;
        shapes = pageSegments > MAX_PAGE_SEGMENTS ? MAX_SHAPES + 1 : shapes + 1;
        return new Path2D.Float(area.createTransformedArea(toDisplay));
    }

    private static boolean clipTo(Area area, Path2D clip) {
        if (segments(clip) > MAX_CLIP_SEGMENTS) {
            return false;
        }
        Area c = new Area(clip);
        if (!c.isRectangular()) {
            return false;
        }
        if (!c.contains(area.getBounds2D())) {
            area.intersect(c);
        }
        return true;
    }

    private static int segments(Shape s) {
        int n = 0;
        for (PathIterator it = s.getPathIterator(null); !it.isDone() && n <= MAX_SEGMENTS; it.next()) {
            n++;
        }
        return n;
    }

    private List<Path2D> clips() {
        List<Path2D> own = clipped.get(getGraphicsState());
        return own != null ? own : formClips.isEmpty() ? List.of() : formClips.peek();
    }

    @Override
    public void saveGraphicsState() {
        List<Path2D> c = clips();
        boolean textClip = textClipped.containsKey(getGraphicsState());
        super.saveGraphicsState();
        clipped.put(getGraphicsState(), c);
        if (textClip) {
            textClipped.put(getGraphicsState(), Boolean.TRUE);
        }
    }

    @Override
    public void endText() throws IOException {
        super.endText();
        if (clipsText) {
            clipsText = false;
            textClipped.put(getGraphicsState(), Boolean.TRUE);
        }
    }

    private boolean solidThroughText() {
        PDColor colour = getGraphicsState().getNonStrokingColor();
        return textClipped.containsKey(getGraphicsState()) && !(colour != null && colour.getColorSpace() instanceof PDPattern);
    }

    private Outline outline(GeneralPath p) {
        int lines = 0;
        int curves = 0;
        int subpaths = 0;
        double curveSpan = 0;
        double[] c = new double[6];
        double lx = 0;
        double ly = 0;
        double sx = 0;
        double sy = 0;
        for (var it = p.getPathIterator(null); !it.isDone(); it.next()) {
            int seg = it.currentSegment(c);
            double tx = lx;
            double ty = ly;
            switch (seg) {
                case PathIterator.SEG_MOVETO -> {
                    subpaths++;
                    lx = sx = c[0];
                    ly = sy = c[1];
                    continue;
                }
                case PathIterator.SEG_CUBICTO -> {
                    curves++;
                    curveSpan += Math.max(Math.abs(c[4] - lx), Math.abs(c[5] - ly));
                    lx = c[4];
                    ly = c[5];
                    continue;
                }
                case PathIterator.SEG_QUADTO -> {
                    curves++;
                    curveSpan += Math.max(Math.abs(c[2] - lx), Math.abs(c[3] - ly));
                    lx = c[2];
                    ly = c[3];
                    continue;
                }
                case PathIterator.SEG_LINETO -> {
                    tx = c[0];
                    ty = c[1];
                }
                default -> {
                    tx = sx;
                    ty = sy;
                }
            }
            double dx = Math.abs(tx - lx);
            double dy = Math.abs(ty - ly);
            if (dx > 0.5 && dy > 0.5) {
                double corner = polylineCorner(p);
                radius = (float) (Math.max(0, corner) * Math.sqrt(Math.abs(toDisplay.getDeterminant())));
                return corner > 0 ? Outline.ROUNDED : Outline.OTHER;
            }
            if (dx > 0.1 || dy > 0.1) {
                lines++;
            }
            lx = tx;
            ly = ty;
        }
        radius = 0;
        if (subpaths != 1 || lines > 4) {
            return Outline.OTHER;
        }
        if (curves == 0) {
            return lines >= 3 ? Outline.RECT : Outline.OTHER;
        }
        if (curves == 4) {
            radius = (float) (curveSpan / 4 * Math.sqrt(Math.abs(toDisplay.getDeterminant())));
            return Outline.ROUNDED;
        }
        return Outline.OTHER;
    }

    private static double polylineCorner(GeneralPath p) {
        Rectangle2D b = p.getBounds2D();
        double zone = Math.min(b.getWidth(), b.getHeight()) / 2;
        double[] c = new double[6];
        int points = 0;
        int drawn = 0;
        boolean moved = false;
        double radius = 0;
        for (var it = p.getPathIterator(null); !it.isDone(); it.next()) {
            int seg = it.currentSegment(c);
            if (seg == PathIterator.SEG_CUBICTO || seg == PathIterator.SEG_QUADTO) {
                return -1;
            }
            if (seg == PathIterator.SEG_CLOSE) {
                continue;
            }
            if (seg == PathIterator.SEG_LINETO && moved) {
                drawn++;
            }
            moved = seg == PathIterator.SEG_MOVETO;
            double dx = Math.min(c[0] - b.getMinX(), b.getMaxX() - c[0]);
            double dy = Math.min(c[1] - b.getMinY(), b.getMaxY() - c[1]);
            if (dx < 0.75 && dy < 0.75) {
                return -1;
            }
            if (dx >= 0.75 && dy >= 0.75) {
                if (dx > zone || dy > zone) {
                    return -1;
                }
                radius = Math.max(radius, dx + dy + Math.sqrt(2 * dx * dy));
            }
            points++;
        }
        return drawn == 1 && points >= 12 && zone >= 1 ? Math.min(radius, zone) : -1;
    }

    private void mark(Kind kind, Rectangle2D device, float alpha, boolean opaque) {
        mark(kind, device, alpha, opaque, Outline.OTHER, 0);
    }

    private void mark(Kind kind, Rectangle2D device, float alpha, boolean opaque, Outline outline, float radius) {
        mark(kind, device, alpha, opaque, outline, radius, null, null, null);
    }

    private void mark(Kind kind, Rectangle2D device, float alpha, boolean opaque, Outline outline, float radius,
            Path2D shape, Gradient gradient, Stroke stroke) {
        if (marks.size() >= MAX_MARKS || device == null || device.isEmpty() && kind != Kind.STROKE) {
            order++;
            return;
        }
        Rectangle2D clip = clipBounds();
        Rectangle2D painted = clip == null ? device : device.createIntersection(clip);
        if (painted.getWidth() < 0 || painted.getHeight() < 0) {
            order++;
            return;
        }
        Box b = display(painted);
        if (b.right() < 0 || b.bottom() < 0 || b.x() > width || b.top() > height) {
            order++;
            return;
        }
        boolean blended = blendedGroups > 0 || masked() || blending();
        if (kind == Kind.TEXT && !marks.isEmpty()) {
            Mark last = marks.getLast();
            if (last.kind() == Kind.TEXT && last.order() == order - 1 && sameLine(last.box(), b)) {
                marks.set(marks.size() - 1, new Mark(Kind.TEXT, last.box().union(b), order++, alpha, opaque, outline,
                        radius, last.from(), last.blended() || blended, -1, null, null, null, null));
                return;
            }
        }
        int rgb = kind == Kind.FILL ? fillRgb() : -1;
        LineShape line = kind == Kind.STROKE && !blended ? straight() : null;
        Gradient fill = rgb < 0 && shape != null ? gradient : null;
        marks.add(new Mark(kind, b, order, alpha, opaque, outline, radius, order, blended, rgb,
                rgb >= 0 || fill != null ? shape : null, line, fill, stroke));
        order++;
    }

    private int fillRgb() {
        PDColor colour = getGraphicsState().getNonStrokingColor();
        if (colour == null || colour.getColorSpace() instanceof PDPattern) {
            return -1;
        }
        return PdfColours.toRgb(colour, -1);
    }

    private LineShape straight() {
        PDGraphicsState state = getGraphicsState();
        if (shapes > MAX_SHAPES || transparentGroups > 0 || state.getAlphaConstant() < 0.99
                || state.getLineDashPattern().getDashArray().length > 0
                || state.getStrokingColor().getColorSpace() instanceof PDPattern) {
            return null;
        }
        double[] c = new double[6];
        double[] ends = new double[4];
        int segments = 0;
        for (PathIterator it = path.getPathIterator(null); !it.isDone(); it.next()) {
            int seg = it.currentSegment(c);
            if (segments == 0 && seg == PathIterator.SEG_MOVETO) {
                ends[0] = c[0];
                ends[1] = c[1];
            } else if (segments == 1 && seg == PathIterator.SEG_LINETO) {
                ends[2] = c[0];
                ends[3] = c[1];
            } else {
                return null;
            }
            segments++;
        }
        if (segments != 2) {
            return null;
        }
        int rgb = PdfColours.toRgb(state.getStrokingColor(), -1);
        if (rgb < 0) {
            return null;
        }
        AffineTransform ctm = state.getCurrentTransformationMatrix().createAffineTransform();
        double det = Math.abs(ctm.getDeterminant());
        int cap = state.getLineCap();
        double dx = ends[2] - ends[0];
        double dy = ends[3] - ends[1];
        double along = Math.hypot(dx, dy);
        if (det < 1e-9 || along < 1e-6 || cap != 0 && !conformal(ctm)) {
            return null;
        }
        double[] user = new double[2];
        try {
            ctm.createInverse().deltaTransform(new double[] {dx, dy}, 0, user, 0, 1);
        } catch (NoninvertibleTransformException e) {
            return null;
        }
        double thickness = state.getLineWidth() * det * Math.hypot(user[0], user[1]) / along;
        double half = thickness / 2;
        double ux = dx / along;
        double uy = dy / along;
        double reach = cap == 0 ? 0 : half;
        double[] outline = {
            ends[0] - ux * reach - uy * half, ends[1] - uy * reach + ux * half,
            ends[0] - ux * reach + uy * half, ends[1] - uy * reach - ux * half,
            ends[2] + ux * reach - uy * half, ends[3] + uy * reach + ux * half,
            ends[2] + ux * reach + uy * half, ends[3] + uy * reach - ux * half};
        List<Path2D> all = new ArrayList<>(getGraphicsState().getCurrentClippingPaths());
        all.addAll(clips());
        for (Path2D clip : all) {
            if (!holds(clip, outline)) {
                return null;
            }
        }
        double[] d = new double[4];
        toDisplay.transform(ends, 0, d, 0, 2);
        if (Math.hypot(d[2] - d[0], d[3] - d[1]) < 1) {
            return null;
        }
        shapes++;
        return new LineShape((float) d[0], (float) d[1], (float) d[2], (float) d[3], rgb,
                (float) Math.max(0.25, thickness * Math.sqrt(Math.abs(toDisplay.getDeterminant()))), cap);
    }

    private boolean holds(Path2D clip, double[] points) {
        if (segments(clip) > MAX_CLIP_SEGMENTS || !new Area(clip).isRectangular()) {
            return false;
        }
        Rectangle2D page;
        try {
            page = toDisplay.createInverse().createTransformedShape(new Rectangle2D.Float(0, 0, width, height)).getBounds2D();
        } catch (NoninvertibleTransformException e) {
            return false;
        }
        Rectangle2D b = clip.getBounds2D();
        double x0 = b.getMinX() <= page.getMinX() + 0.5 ? Double.NEGATIVE_INFINITY : b.getMinX() - 0.5;
        double y0 = b.getMinY() <= page.getMinY() + 0.5 ? Double.NEGATIVE_INFINITY : b.getMinY() - 0.5;
        double x1 = b.getMaxX() >= page.getMaxX() - 0.5 ? Double.POSITIVE_INFINITY : b.getMaxX() + 0.5;
        double y1 = b.getMaxY() >= page.getMaxY() - 0.5 ? Double.POSITIVE_INFINITY : b.getMaxY() + 0.5;
        for (int i = 0; i < points.length; i += 2) {
            if (points[i] < x0 || points[i] > x1 || points[i + 1] < y0 || points[i + 1] > y1) {
                return false;
            }
        }
        return true;
    }

    private static boolean conformal(AffineTransform t) {
        double a = t.getScaleX();
        double b = t.getShearY();
        double c = t.getShearX();
        double d = t.getScaleY();
        double eps = 1e-3 * Math.max(Math.max(Math.abs(a), Math.abs(b)), Math.max(Math.abs(c), Math.abs(d)));
        return Math.abs(a - d) <= eps && Math.abs(b + c) <= eps || Math.abs(a + d) <= eps && Math.abs(b - c) <= eps;
    }

    private static boolean sameLine(Box a, Box b) {
        float h = Math.max(a.height(), b.height());
        return Math.abs(a.centreY() - b.centreY()) < 0.5f * h && b.x() - a.right() < 2 * h;
    }

    private Box display(Rectangle2D r) {
        Point2D a = toDisplay.transform(new Point2D.Double(r.getMinX(), r.getMinY()), null);
        Point2D c = toDisplay.transform(new Point2D.Double(r.getMaxX(), r.getMaxY()), null);
        Point2D b = toDisplay.transform(new Point2D.Double(r.getMinX(), r.getMaxY()), null);
        Point2D d = toDisplay.transform(new Point2D.Double(r.getMaxX(), r.getMinY()), null);
        float x0 = (float) Math.min(Math.min(a.getX(), b.getX()), Math.min(c.getX(), d.getX()));
        float x1 = (float) Math.max(Math.max(a.getX(), b.getX()), Math.max(c.getX(), d.getX()));
        float y0 = (float) Math.min(Math.min(a.getY(), b.getY()), Math.min(c.getY(), d.getY()));
        float y1 = (float) Math.max(Math.max(a.getY(), b.getY()), Math.max(c.getY(), d.getY()));
        return new Box(x0, y0, x1, y1);
    }

    private Rectangle2D clipBounds() {
        List<Path2D> paths = getGraphicsState().getCurrentClippingPaths();
        // PDFBox appends immutable paths and copies the list when a saved graphics state needs its own clip.
        if (paths == clipPaths && paths.size() == clipPathCount) {
            return cachedClipBounds;
        }
        Rectangle2D b = null;
        for (Path2D p : paths) {
            Rectangle2D pb = p.getBounds2D();
            b = b == null ? pb : b.createIntersection(pb);
        }
        clipPaths = paths;
        clipPathCount = paths.size();
        cachedClipBounds = b;
        return b;
    }

    @Override
    public void appendRectangle(Point2D p0, Point2D p1, Point2D p2, Point2D p3) {
        path.moveTo(p0.getX(), p0.getY());
        path.lineTo(p1.getX(), p1.getY());
        path.lineTo(p2.getX(), p2.getY());
        path.lineTo(p3.getX(), p3.getY());
        path.closePath();
        current = p0;
    }

    @Override
    public void moveTo(float x, float y) {
        path.moveTo(x, y);
        current = new Point2D.Float(x, y);
    }

    @Override
    public void lineTo(float x, float y) {
        if (path.getCurrentPoint() == null) {
            path.moveTo(x, y);
        } else {
            path.lineTo(x, y);
        }
        current = new Point2D.Float(x, y);
    }

    @Override
    public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
        if (path.getCurrentPoint() == null) {
            path.moveTo(x3, y3);
        } else {
            path.curveTo(x1, y1, x2, y2, x3, y3);
        }
        current = new Point2D.Float(x3, y3);
    }

    @Override
    public Point2D getCurrentPoint() {
        return current;
    }

    @Override
    public void closePath() {
        if (path.getCurrentPoint() != null) {
            path.closePath();
        }
    }

    @Override
    public void endPath() {
        path.reset();
    }

    @Override
    public void strokePath() {
        stroke();
        path.reset();
    }

    @Override
    public void fillPath(int windingRule) {
        if (solidThroughText()) {
            order++;
            path.reset();
            return;
        }
        Path2D shape = flat(windingRule);
        Patterned patterned = shape == null ? null : patterned(shape);
        mark(Kind.FILL, path.getBounds2D(), patterned == null ? shape : patterned.shape(),
                patterned == null ? null : patterned.gradient());
        path.reset();
    }

    private static Rectangle2D framed(Path2D shape) {
        Rectangle2D tight = shape.getBounds2D();
        Rectangle2D hull = Art.hull(shape);
        boolean same = Math.abs(tight.getMinX() - hull.getMinX()) <= 0.5 && Math.abs(tight.getMinY() - hull.getMinY()) <= 0.5
                && Math.abs(tight.getMaxX() - hull.getMaxX()) <= 0.5 && Math.abs(tight.getMaxY() - hull.getMaxY()) <= 0.5;
        return same ? tight : null;
    }

    private record Patterned(Path2D shape, Gradient gradient) {}

    private Patterned patterned(Path2D shape) {
        PDColor colour = getGraphicsState().getNonStrokingColor();
        if (colour == null || !(colour.getColorSpace() instanceof PDPattern space)) {
            return new Patterned(shape, null);
        }
        try {
            if (!(space.getPattern(colour) instanceof PDShadingPattern pattern) || pattern.getShading() == null) {
                return new Patterned(shape, null);
            }
            AffineTransform t = new AffineTransform(toDisplay);
            t.concatenate(getInitialMatrix().createAffineTransform());
            t.concatenate(pattern.getMatrix().createAffineTransform());
            Path2D clipped = withinBBox(shape, pattern.getShading(), t);
            if (clipped == null) {
                return new Patterned(null, null);
            }
            Rectangle2D box = framed(clipped);
            return new Patterned(clipped, box == null ? null : Shadings.of(pattern.getShading(), t, box));
        } catch (IOException | RuntimeException e) {
            return new Patterned(shape, null);
        }
    }

    private static Path2D withinBBox(Path2D shape, PDShading shading, AffineTransform toDisplaySpace) throws IOException {
        PDRectangle bbox = shading.getBBox();
        if (bbox == null) {
            return shape;
        }
        Area area = new Area(shape);
        area.intersect(new Area(toDisplaySpace.createTransformedShape(bbox.toGeneralPath())));
        return area.isEmpty() || segments(area) > MAX_SEGMENTS ? null : new Path2D.Float(area);
    }

    @Override
    public void fillAndStrokePath(int windingRule) {
        if (solidThroughText()) {
            order++;
            path.reset();
            return;
        }
        Path2D shape = flat(windingRule);
        Patterned patterned = shape == null ? null : patterned(shape);
        Path2D painted = patterned == null ? shape : patterned.shape();
        Gradient gradient = patterned == null ? null : patterned.gradient();
        Stroke stroke = painted == null ? null : strokeOf(painted);
        if (painted != null && stroke == null) {
            painted = null;
            gradient = null;
        }
        mark(Kind.FILL, path.getBounds2D(), painted, gradient, stroke);
        path.reset();
    }

    private Stroke strokeOf(Path2D shape) {
        PDGraphicsState state = getGraphicsState();
        if (state.getLineDashPattern().getDashArray().length > 0) {
            return null;
        }
        float alpha = (float) state.getAlphaConstant();
        int cap = state.getLineCap();
        int join = state.getLineJoin();
        double det = Math.abs(state.getCurrentTransformationMatrix().createAffineTransform().getDeterminant());
        float width = (float) Math.max(0.25,
                state.getLineWidth() * Math.sqrt(det) * Math.sqrt(Math.abs(toDisplay.getDeterminant())));
        PDColor colour = state.getStrokingColor();
        if (colour == null) {
            return null;
        }
        if (!(colour.getColorSpace() instanceof PDPattern space)) {
            int rgb = PdfColours.toRgb(colour, -1);
            return rgb < 0 ? null : new Stroke(rgb, width, alpha, null, cap, join);
        }
        try {
            if (!(space.getPattern(colour) instanceof PDShadingPattern pattern) || pattern.getShading() == null) {
                return null;
            }
            AffineTransform t = new AffineTransform(toDisplay);
            t.concatenate(getInitialMatrix().createAffineTransform());
            t.concatenate(pattern.getMatrix().createAffineTransform());
            PDShading shading = pattern.getShading();
            Rectangle2D box = framed(shape);
            if (box == null) {
                return null;
            }
            PDRectangle bbox = shading.getBBox();
            if (bbox != null) {
                Rectangle2D clip = t.createTransformedShape(bbox.toGeneralPath()).getBounds2D();
                if (!clip.contains(box.getMinX(), box.getMinY()) || !clip.contains(box.getMaxX(), box.getMaxY())) {
                    return null;
                }
            }
            Gradient gradient = Shadings.of(shading, t, box);
            return gradient == null ? null : new Stroke(-1, width, alpha, gradient, cap, join);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private void stroke() {
        Rectangle2D b = path.getBounds2D();
        Matrix ctm = getGraphicsState().getCurrentTransformationMatrix();
        double scale = Math.sqrt(Math.abs(ctm.getScaleX() * ctm.getScaleY() - ctm.getShearX() * ctm.getShearY()));
        double w = Math.max(getGraphicsState().getLineWidth() * scale, 1.0) / 2.0;
        mark(Kind.STROKE, new Rectangle2D.Double(b.getX() - w, b.getY() - w, b.getWidth() + 2 * w, b.getHeight() + 2 * w));
    }

    @Override
    public void clip(int windingRule) {
        List<Path2D> c = new ArrayList<>(clips());
        Path2D.Double p = new Path2D.Double(path);
        p.setWindingRule(windingRule);
        c.add(p);
        clipped.put(getGraphicsState(), List.copyOf(c));
    }

    @Override
    public void shadingFill(COSName shadingName) {
        Rectangle2D device = clipBounds();
        for (Path2D c : clips()) {
            device = device == null ? c.getBounds2D() : device.createIntersection(c.getBounds2D());
        }
        if (device == null) {
            device = new Rectangle2D.Double(-1e6, -1e6, 2e6, 2e6);
        }
        Path2D shape = shaded();
        Gradient gradient = null;
        if (shape != null) {
            try {
                PDShading shading = getResources().getShading(shadingName);
                AffineTransform t = new AffineTransform(toDisplay);
                t.concatenate(getGraphicsState().getCurrentTransformationMatrix().createAffineTransform());
                Path2D clipped = shading == null ? shape : withinBBox(shape, shading, t);
                if (clipped == null) {
                    shape = null;
                } else {
                    shape = clipped;
                    Rectangle2D box = framed(shape);
                    gradient = shading == null || box == null ? null : Shadings.of(shading, t, box);
                }
            } catch (IOException | RuntimeException e) {
                gradient = null;
            }
        }
        mark(Kind.SHADING, device, shape, gradient);
    }

    private Path2D shaded() {
        if (shapes > MAX_SHAPES || transparentGroups > 0 || blendedGroups > 0 || masked() || blending()
                || getGraphicsState().getNonStrokeAlphaConstant() < 0.01) {
            return null;
        }
        AffineTransform fromDisplay;
        try {
            fromDisplay = toDisplay.createInverse();
        } catch (NoninvertibleTransformException e) {
            return null;
        }
        Area area = new Area(fromDisplay.createTransformedShape(new Rectangle2D.Float(0, 0, width, height)));
        List<Path2D> all = new ArrayList<>(getGraphicsState().getCurrentClippingPaths());
        all.addAll(clips());
        for (Path2D c : all) {
            if (segments(c) > MAX_SEGMENTS) {
                return null;
            }
            area.intersect(new Area(c));
        }
        int n = segments(area);
        if (area.isEmpty() || n > MAX_SEGMENTS) {
            return null;
        }
        pageSegments += n;
        shapes++;
        return new Path2D.Float(area.createTransformedArea(toDisplay));
    }

    @Override
    public void drawImage(PDImage pdImage) {
        if (hiddenContent != null && pdImage instanceof PDXObject x && hiddenContent.hidden(x)
                || pdImage instanceof PDImageXObject image && !StrictFilters.decodable(image.getCOSObject())) {
            return;
        }
        AffineTransform ctm = getGraphicsState().getCurrentTransformationMatrix().createAffineTransform();
        float alpha = (float) getGraphicsState().getNonStrokeAlphaConstant();
        boolean opaque = alpha >= 0.99f && getGraphicsState().getSoftMask() == null && !pdImage.isStencil()
                && !(pdImage instanceof PDImageXObject x && (x.getCOSObject().containsKey(COSName.SMASK)
                        || x.getCOSObject().containsKey(COSName.MASK)));
        mark(Kind.IMAGE, ctm.createTransformedShape(new Rectangle2D.Double(0, 0, 1, 1)).getBounds2D(), alpha, opaque);
    }

    // Reused for every glyph's slant test rather than copied from the display transform each time
    private final AffineTransform glyphToDisplay = new AffineTransform();

    @Override
    protected void showGlyph(Matrix textRenderingMatrix, PDFont font, int code, Vector displacement) throws IOException {
        if (hiddenContent != null && hiddenContent.active()) {
            return;
        }
        RenderingMode mode = getGraphicsState().getTextState().getRenderingMode();
        if (mode == RenderingMode.NEITHER || mode == RenderingMode.NEITHER_CLIP) {
            clipsText |= mode == RenderingMode.NEITHER_CLIP;
            return;
        }
        AffineTransform trm = textRenderingMatrix.createAffineTransform();
        double w = Math.max(0.1, displacement.getX());
        slant(trm, w);
        boolean display = Math.hypot(trm.getShearX(), trm.getScaleY()) >= DISPLAY_SIZE;
        boolean effect = masked() || patterned(mode);
        Kind kind = effect && display ? Kind.EFFECT_TEXT : Kind.TEXT;
        mark(kind, glyphBounds(trm, w, glyphCorners));
    }

    /** Bounds of the glyph-advance rectangle in user space; overwrites eight scratch entries. */
    static Rectangle2D glyphBounds(AffineTransform transform, double advance, double[] scratch) {
        scratch[0] = 0;
        scratch[1] = -0.2;
        scratch[2] = advance;
        scratch[3] = -0.2;
        scratch[4] = advance;
        scratch[5] = -0.2 + 1.0;
        scratch[6] = 0;
        scratch[7] = -0.2 + 1.0;
        transform.transform(scratch, 0, scratch, 0, 4);
        double left = scratch[0];
        double right = scratch[0];
        double top = scratch[1];
        double bottom = scratch[1];
        for (int i = 2; i < 8; i += 2) {
            if (scratch[i] < left) left = scratch[i];
            if (scratch[i] > right) right = scratch[i];
            if (scratch[i + 1] < top) top = scratch[i + 1];
            if (scratch[i + 1] > bottom) bottom = scratch[i + 1];
        }
        return new Rectangle2D.Double(left, top, right - left, bottom - top);
    }

    private void slant(AffineTransform trm, double advance) {
        AffineTransform t = glyphToDisplay;
        t.setTransform(toDisplay);
        t.concatenate(trm);
        double angle = Math.toDegrees(Math.atan2(t.getShearY(), t.getScaleX()));
        if (Math.abs(angle - 90 * Math.round(angle / 90)) < MIN_SLANT || slants.size() >= MAX_MARKS) {
            return;
        }
        Point2D origin = t.transform(new Point2D.Double(), null);
        slants.add(new Slant((float) origin.getX(), (float) origin.getY(), (float) angle,
                (float) (advance * Math.hypot(t.getScaleX(), t.getShearY())), order));
    }

    @Override
    protected void showType3Glyph(Matrix textRenderingMatrix, PDType3Font font, int code, Vector displacement) {
    }

    @Override
    protected void processType3Stream(PDType3CharProc charProc, Matrix textRenderingMatrix) {}
}
