package stirling.software.officeconvert.pdfa;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.GeneralPath;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType3CharProc;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.font.PDVectorFont;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.state.PDSoftMask;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;

import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.extract.SetNonStrokingColourN;
import stirling.software.officeconvert.extract.SetStrokingColourN;

final class Type3Outlines extends PDFGraphicsStreamEngine {

    private static final double MIN_STROKE = 0.004;

    private static final long MAX_IMAGE_PIXELS = 4L << 20;

    private static final int MAX_RECTANGLES = 20_000;

    private static final int MAX_NESTING = 4;

    private static final int MAX_SHAPES = 5_000;

    private static final long MAX_SEGMENTS = 250_000;

    private static final long MAX_AREA_WORK = 4_000_000;

    static final long MAX_OPERATIONS = 1_000_000;

    private static final long MAX_FONT_AREA_WORK = 4 * MAX_AREA_WORK;

    static final class Budget {

        private long left = MAX_OPERATIONS;

        private long area = MAX_FONT_AREA_WORK;

        void spend(long n) throws IOException {
            PdfFiles.stopIfInterrupted();
            left -= n;
            if (left < 0) {
                throw new Decoded.TooLarge("The Type 3 glyphs need more than " + MAX_OPERATIONS + " operations");
            }
        }
    }

    private final Budget budget;

    private long segments;

    private long areaWork;

    private final GeneralPath current = new GeneralPath();

    private final List<Shape> shapes = new ArrayList<>();

    private int nesting;

    private int pendingClip = -1;

    private Area clip;

    private final java.util.ArrayDeque<java.util.Optional<Area>> clips = new java.util.ArrayDeque<>();

    private enum Mode {
        GLYPH,
        LUMINOSITY,
        ALPHA
    }

    private final Mode mode;

    private final Map<List<Object>, Area> masks;

    private Type3Outlines(Mode mode, Map<List<Object>, Area> masks, PDResources resources, Budget budget) {
        super(new PDPage());
        addOperator(new SetNonStrokingColourN(this));
        addOperator(new SetStrokingColourN(this));
        if (resources != null) {
            getPage().setResources(resources);
        }
        this.mode = mode;
        this.masks = masks;
        this.budget = budget;
    }

    static GeneralPath glyph(PDType3CharProc proc, PDResources resources, Budget budget) throws IOException {
        Type3Outlines engine = new Type3Outlines(Mode.GLYPH, new HashMap<>(), resources, budget);
        engine.processChildStream(proc, engine.getPage());
        return engine.outline();
    }

    private Area area() throws IOException {
        Area area = new Area();
        long areaSegments = 0;
        for (Shape s : shapes) {
            PdfFiles.stopIfInterrupted();
            long cost = areaSegments + conversion(s);
            if (!spendArea(cost)) {
                break;
            }
            area.add(s instanceof Area a ? a : new Area(s));
            areaSegments = segments(area);
        }
        return area;
    }

    private boolean spendArea(long cost) {
        if (areaWork + cost > MAX_AREA_WORK || cost > budget.area) {
            areaWork = MAX_AREA_WORK;
            return false;
        }
        areaWork += cost;
        budget.area -= cost;
        return true;
    }

    private static long conversion(Shape s) {
        long n = segments(s);
        return s instanceof Area ? n : n * n;
    }

    private static long segments(Shape s) {
        long n = 0;
        for (PathIterator it = s.getPathIterator(null); !it.isDone(); it.next()) {
            n++;
        }
        return n;
    }

    private GeneralPath outline() throws IOException {
        GeneralPath out = new GeneralPath(area());
        out.transform(AffineTransform.getScaleInstance(1000, 1000));
        return out;
    }

    private void paint(Shape s) throws IOException {
        paint(s, true);
    }

    private void paint(Shape s, boolean coloured) throws IOException {
        if (shapes.size() >= MAX_SHAPES || s.getBounds2D().isEmpty()) {
            return;
        }
        if (coloured && mode == Mode.LUMINOSITY && !light(getGraphicsState().getNonStrokingColor())) {
            return;
        }
        long size = segments(s);
        if (segments + size > MAX_SEGMENTS) {
            segments = MAX_SEGMENTS;
            return;
        }
        segments += size;
        Area clip = clip();
        Area mask = softMask();
        if (clip == null && mask == null) {
            shapes.add(s);
            return;
        }
        if (!spendArea(size * size + (clip == null ? 0 : segments(clip)) + (mask == null ? 0 : segments(mask)))) {
            return;
        }
        Area a = new Area(s);
        if (clip != null) {
            a.intersect(clip);
        }
        if (mask != null) {
            a.intersect(mask);
        }
        if (!a.isEmpty()) {
            shapes.add(a);
        }
    }

    private static boolean light(org.apache.pdfbox.pdmodel.graphics.color.PDColor colour) {
        try {
            int rgb = colour.toRGB();
            return ((rgb >> 16 & 0xFF) * 299 + (rgb >> 8 & 0xFF) * 587 + (rgb & 0xFF) * 114) >= 128_000;
        } catch (IOException | RuntimeException e) {
            return true;
        }
    }

    private Area softMask() throws IOException {
        PDSoftMask mask = getGraphicsState().getSoftMask();
        if (mask == null || nesting >= MAX_NESTING) {
            return null;
        }
        Matrix m = mask.getInitialTransformationMatrix();
        List<Object> key = List.of(mask.getCOSObject(), m == null ? "" : java.util.Arrays.toString(m.getValues()[0])
                + java.util.Arrays.toString(m.getValues()[1]) + java.util.Arrays.toString(m.getValues()[2]));
        Area known = masks.get(key);
        if (known != null) {
            return known;
        }
        Area area = new Area();
        masks.put(key, area);
        try {
            PDTransparencyGroup group = mask.getGroup();
            if (group != null) {
                Type3Outlines engine = new Type3Outlines(COSName.ALPHA.equals(mask.getSubType()) ? Mode.ALPHA
                        : Mode.LUMINOSITY, masks, getResources(), budget);
                engine.nesting = nesting + 1;
                engine.processChildStream(group, engine.getPage());
                area = engine.area();
                if (m != null) {
                    area.transform(m.createAffineTransform());
                }
                masks.put(key, area);
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof IOException io) {
                Decoded.rethrowFatal(io);
            }
            masks.put(key, area);
        }
        return area;
    }

    private Area clip() {
        return clip;
    }

    @Override
    public void saveGraphicsState() {
        super.saveGraphicsState();
        clips.push(java.util.Optional.ofNullable(clip == null ? null : new Area(clip)));
    }

    @Override
    public void restoreGraphicsState() {
        super.restoreGraphicsState();
        if (!clips.isEmpty()) {
            clip = clips.pop().orElse(null);
        }
    }

    private void endOfPath() {
        if (pendingClip >= 0) {
            GeneralPath p = new GeneralPath(current);
            p.setWindingRule(pendingClip);
            if (!spendArea(conversion(p) + (clip == null ? 0 : segments(clip)))) {
                clip = new Area();
            } else if (clip == null) {
                clip = new Area(p);
            } else {
                clip.intersect(new Area(p));
            }
            pendingClip = -1;
        }
        current.reset();
    }

    private void fill(int windingRule) throws IOException {
        GeneralPath p = new GeneralPath(current);
        p.setWindingRule(windingRule);
        paint(p);
    }

    private void stroke() throws IOException {
        Matrix ctm = getGraphicsState().getCurrentTransformationMatrix();
        double scale = Math.sqrt(Math.abs(ctm.getScaleX() * ctm.getScaleY() - ctm.getShearX() * ctm.getShearY()));
        float width = (float) Math.max(MIN_STROKE, getGraphicsState().getLineWidth() * scale);
        int cap = Math.max(0, Math.min(2, getGraphicsState().getLineCap()));
        int join = Math.max(0, Math.min(2, getGraphicsState().getLineJoin()));
        float miter = Math.max(1, getGraphicsState().getMiterLimit());
        int[] caps = {BasicStroke.CAP_BUTT, BasicStroke.CAP_ROUND, BasicStroke.CAP_SQUARE};
        int[] joins = {BasicStroke.JOIN_MITER, BasicStroke.JOIN_ROUND, BasicStroke.JOIN_BEVEL};
        if (mode == Mode.LUMINOSITY && !light(getGraphicsState().getStrokingColor())) {
            return;
        }
        paint(new BasicStroke(width, caps[cap], joins[join], miter).createStrokedShape(current), false);
    }

    @Override
    public void appendRectangle(Point2D p0, Point2D p1, Point2D p2, Point2D p3) {
        current.moveTo(p0.getX(), p0.getY());
        current.lineTo(p1.getX(), p1.getY());
        current.lineTo(p2.getX(), p2.getY());
        current.lineTo(p3.getX(), p3.getY());
        current.closePath();
    }

    @Override
    public void drawImage(PDImage image) throws IOException {
        long pixels = (long) image.getWidth() * image.getHeight();
        if (pixels <= 0 || pixels > MAX_IMAGE_PIXELS) {
            return;
        }
        budget.spend(pixels >> 8);
        boolean stencil = image.isStencil();
        if (stencil && mode == Mode.LUMINOSITY && !light(getGraphicsState().getNonStrokingColor())) {
            return;
        }
        BufferedImage img = stencil ? image.getStencilImage(Color.BLACK) : image.getImage();
        if (img == null) {
            return;
        }
        int w = img.getWidth();
        int h = img.getHeight();
        Path2D.Double ink = new Path2D.Double(Path2D.WIND_NON_ZERO);
        int rectangles = 0;
        Map<Long, Integer> open = new HashMap<>();
        for (int y = 0; y <= h && rectangles < MAX_RECTANGLES; y++) {
            PdfFiles.stopIfInterrupted();
            Set<Long> runs = new HashSet<>();
            for (int x = 0; y < h && x < w; x++) {
                if (inked(img.getRGB(x, y), stencil)) {
                    int end = x;
                    while (end < w && inked(img.getRGB(end, y), stencil)) {
                        end++;
                    }
                    runs.add((long) x << 32 | end);
                    x = end;
                }
            }
            for (Iterator<Map.Entry<Long, Integer>> it = open.entrySet().iterator(); it.hasNext();) {
                Map.Entry<Long, Integer> e = it.next();
                if (!runs.contains(e.getKey())) {
                    rectangle(ink, (int) (e.getKey() >>> 32), (int) (long) e.getKey(), e.getValue(), y, w, h);
                    rectangles++;
                    it.remove();
                }
            }
            for (long run : runs) {
                open.putIfAbsent(run, y);
            }
        }
        if (rectangles == 0) {
            return;
        }
        Shape glyph = getGraphicsState().getCurrentTransformationMatrix().createAffineTransform()
                .createTransformedShape(ink);
        paint(glyph, false);
    }

    private static void rectangle(Path2D.Double out, int x0, int x1, int y0, int y1, int w, int h) {
        out.append(new Rectangle2D.Double((double) x0 / w, 1 - (double) y1 / h, (double) (x1 - x0) / w,
                (double) (y1 - y0) / h), false);
    }

    private boolean inked(int argb, boolean stencil) {
        int alpha = argb >>> 24;
        if (stencil || mode == Mode.ALPHA) {
            return alpha >= 128;
        }
        int r = argb >> 16 & 0xFF;
        int g = argb >> 8 & 0xFF;
        int b = argb & 0xFF;
        boolean dark = r * 299 + g * 587 + b * 114 < 128_000;
        return alpha >= 128 && (mode == Mode.LUMINOSITY) != dark;
    }

    @Override
    protected void showFontGlyph(Matrix trm, PDFont font, int code, Vector displacement) throws IOException {
        budget.spend(1);
        if (!(font instanceof PDVectorFont v)) {
            return;
        }
        GeneralPath p = v.getNormalizedPath(code);
        if (p == null) {
            return;
        }
        AffineTransform at = trm.createAffineTransform();
        at.scale(0.001, 0.001);
        paint(at.createTransformedShape(p));
    }

    @Override
    protected void showType3Glyph(Matrix trm, PDType3Font font, int code, Vector displacement) throws IOException {
        budget.spend(1);
        if (nesting >= MAX_NESTING) {
            return;
        }
        nesting++;
        try {
            super.showType3Glyph(trm, font, code, displacement);
        } finally {
            nesting--;
        }
    }

    @Override
    protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
        budget.spend(1);
        super.processOperator(operator, operands);
    }

    @Override
    protected void operatorException(Operator operator, List<COSBase> operands, IOException e) throws IOException {
        if (e instanceof Decoded.TooLarge || e instanceof InterruptedIOException) {
            throw e;
        }
        super.operatorException(operator, operands, e);
    }

    @Override
    public void clip(int windingRule) {
        pendingClip = windingRule;
    }

    @Override
    public void moveTo(float x, float y) {
        current.moveTo(x, y);
    }

    @Override
    public void lineTo(float x, float y) {
        if (current.getCurrentPoint() == null) {
            current.moveTo(x, y);
        } else {
            current.lineTo(x, y);
        }
    }

    @Override
    public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
        if (current.getCurrentPoint() == null) {
            current.moveTo(x3, y3);
        } else {
            current.curveTo(x1, y1, x2, y2, x3, y3);
        }
    }

    @Override
    public Point2D getCurrentPoint() {
        return current.getCurrentPoint();
    }

    @Override
    public void closePath() {
        if (current.getCurrentPoint() != null) {
            current.closePath();
        }
    }

    @Override
    public void endPath() {
        endOfPath();
    }

    @Override
    public void strokePath() throws IOException {
        stroke();
        endOfPath();
    }

    @Override
    public void fillPath(int windingRule) throws IOException {
        fill(windingRule);
        endOfPath();
    }

    @Override
    public void fillAndStrokePath(int windingRule) throws IOException {
        fill(windingRule);
        stroke();
        endOfPath();
    }

    @Override
    public void shadingFill(COSName shadingName) throws IOException {
        Area clip = clip();
        if (clip != null) {
            paint(clip);
        }
    }
}
