package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.contentstream.operator.DrawObject;
import org.apache.pdfbox.contentstream.operator.markedcontent.BeginMarkedContentSequence;
import org.apache.pdfbox.contentstream.operator.markedcontent.BeginMarkedContentSequenceWithProperties;
import org.apache.pdfbox.contentstream.operator.markedcontent.EndMarkedContentSequence;
import org.apache.pdfbox.contentstream.operator.state.Concatenate;
import org.apache.pdfbox.contentstream.operator.state.Restore;
import org.apache.pdfbox.contentstream.operator.state.Save;
import org.apache.pdfbox.contentstream.operator.state.SetGraphicsStateParameters;
import org.apache.pdfbox.contentstream.operator.state.SetMatrix;
import org.apache.pdfbox.contentstream.operator.text.BeginText;
import org.apache.pdfbox.contentstream.operator.text.EndText;
import org.apache.pdfbox.contentstream.operator.text.MoveText;
import org.apache.pdfbox.contentstream.operator.text.MoveTextSetLeading;
import org.apache.pdfbox.contentstream.operator.text.NextLine;
import org.apache.pdfbox.contentstream.operator.text.SetCharSpacing;
import org.apache.pdfbox.contentstream.operator.text.SetFontAndSize;
import org.apache.pdfbox.contentstream.operator.text.SetTextHorizontalScaling;
import org.apache.pdfbox.contentstream.operator.text.SetTextLeading;
import org.apache.pdfbox.contentstream.operator.text.SetTextRenderingMode;
import org.apache.pdfbox.contentstream.operator.text.SetTextRise;
import org.apache.pdfbox.contentstream.operator.text.SetWordSpacing;
import org.apache.pdfbox.contentstream.operator.text.ShowText;
import org.apache.pdfbox.contentstream.operator.text.ShowTextAdjusted;
import org.apache.pdfbox.contentstream.operator.text.ShowTextLine;
import org.apache.pdfbox.contentstream.operator.text.ShowTextLineAndSpace;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingColor;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingColorN;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingColorSpace;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingDeviceCMYKColor;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingDeviceGrayColor;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingDeviceRGBColor;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingColor;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingColorN;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingColorSpace;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingDeviceCMYKColor;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingDeviceGrayColor;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingDeviceRGBColor;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDSimpleFont;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.font.PDVectorFont;
import org.apache.pdfbox.pdmodel.font.encoding.DictionaryEncoding;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.state.PDGraphicsState;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;

final class GlyphCollector extends PDFStreamEngine {

    private static final int MAX_PAGE_GLYPHS = 200_000;

    private static final int MAX_SPAN_DEPTH = 256;

    private static final float MIN_SPACE_EM = 0.15f;

    private static final float MAX_SPACE_EM = 0.4f;

    private static final float DEFAULT_SPACE_EM = 0.27f;

    private static final float ITALIC_SHEAR = 0.12f;

    interface PageSink {
        void accept(int pageIndex, PDPage page, List<RawGlyph> glyphs, int firstAnnotationSeq) throws IOException;
    }

    record RawGlyph(Glyph glyph, int direction, boolean invisible, float originX, float originY) {}

    private static final String HIDDEN = new String(new char[] {'\uFFFC'});

    private static final class Span {
        final String actual;
        final int start;
        float lo = Float.MAX_VALUE;
        float hi = -Float.MAX_VALUE;
        float hiddenWidth;
        float hiddenBaseline;
        boolean partlyHidden;
        boolean bounds;
        float boundsBaseline;
        float boundsSize;
        int boundsRgb;

        Span(String actual, int start) {
            this.actual = actual;
            this.start = start;
        }
    }

    private final FontResolver fonts;
    // The TeX maths name test is a regex, so it runs once per resolved font rather than per glyph
    private FontInfo texChecked;
    private boolean texMath;
    private COSDictionary scaledFont;
    private float scale;
    private COSDictionary measuredFont;
    private float[] measured;
    private final PageSink sink;
    private final UnicodeRecovery recovery;
    private final Map<org.apache.pdfbox.cos.COSDictionary, float[]> metrics = new WeakHashMap<>();
    private final Map<COSDictionary, Map<Integer, float[]>> inks = new WeakHashMap<>();
    private final Map<COSDictionary, Float> type3Scales = new WeakHashMap<>();

    private final Map<COSDictionary, Float> outlineScales = new WeakHashMap<>();
    private final Deque<Span> spans = new ArrayDeque<>();
    private Map<COSDictionary, Map<Integer, String>> actualByPage = Map.of();
    private Span outerActual;
    private int actualDepth;
    private int untracked;
    private List<RawGlyph> current = new ArrayList<>();
    private final Map<Glyph, String> alternatives = new IdentityHashMap<>();
    private final Set<Glyph> marks = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Glyph> overlines = Collections.newSetFromMap(new IdentityHashMap<>());

    private final Set<Glyph> texCodes = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Glyph> bars = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean inPage;
    private int seq;
    private int annotationSeq;
    private int pageIndex;

    private int rotation;
    private float cropX;
    private float cropY;
    private int nextIndex;
    private PDDocument document;
    private OptionalContent layers;
    private HiddenContent hiddenContent = new HiddenContent(OptionalContent.of(null));
    private OperatorBudget budget = new OperatorBudget("reading text");
    private final StreamRunner runner;
    private final TextPositions positions;
    private final ClipPath clipPath = new ClipPath();
    private final ClipArea clipArea = new ClipArea();
    private final TextClips clips = new TextClips();

    private final TextObjects textObjects = new TextObjects();
    private int currentPageNo;
    private int startPage;
    private int endPage;

    private GlyphCollector(FontResolver fonts, PageSink sink, ParsedStreams parsed) {
        this.fonts = fonts;
        this.positions = new TextPositions(fonts.unmapped());
        this.sink = sink;
        this.recovery = new UnicodeRecovery(fonts);
        this.runner = new StreamRunner(new StreamRunner.Host() {
            @Override
            public PDGraphicsState state() {
                return getGraphicsState();
            }

            @Override
            public Deque<PDGraphicsState> save() {
                return saveGraphicsStack();
            }

            @Override
            public void restore(Deque<PDGraphicsState> stack) {
                restoreGraphicsStack(stack);
            }

            @Override
            public void operator(Operator operator, List<COSBase> operands) throws IOException {
                processOperator(operator, operands);
            }
        }, parsed);
        addOperator(new BeginText(this));
        addOperator(new Concatenate(this));
        addOperator(new PictureSpan());
        addOperator(new EndText(this));
        addOperator(new SetGraphicsStateParameters(this));
        addOperator(new Save(this));
        addOperator(new Restore(this));
        addOperator(new NextLine(this));
        addOperator(new SetCharSpacing(this));
        addOperator(new MoveText(this));
        addOperator(new MoveTextSetLeading(this));
        addOperator(new SetFontAndSize(this));
        addOperator(new ShowText(this));
        addOperator(new ShowTextAdjusted(this));
        addOperator(new SetTextLeading(this));
        addOperator(new SetMatrix(this));
        addOperator(new SetTextRenderingMode(this));
        addOperator(new SetTextRise(this));
        addOperator(new SetWordSpacing(this));
        addOperator(new SetTextHorizontalScaling(this));
        addOperator(new ShowTextLine(this));
        addOperator(new ShowTextLineAndSpace(this));
        addOperator(new BeginMarkedContentSequenceWithProperties(this));
        addOperator(new BeginMarkedContentSequence(this));
        addOperator(new EndMarkedContentSequence(this));
        addOperator(new SetStrokingColorSpace(this));
        addOperator(new SetNonStrokingColorSpace(this));
        addOperator(new SetStrokingDeviceCMYKColor(this));
        addOperator(new SetNonStrokingDeviceCMYKColor(this));
        addOperator(new SetStrokingDeviceRGBColor(this));
        addOperator(new SetNonStrokingDeviceRGBColor(this));
        addOperator(new SetStrokingDeviceGrayColor(this));
        addOperator(new SetNonStrokingDeviceGrayColor(this));
        addOperator(new SetStrokingColor(this));
        addOperator(new SetStrokingColorN(this));
        addOperator(new SetNonStrokingColor(this));
        addOperator(new SetNonStrokingColorN(this));
        ClipOperators.all(this, clipPath).forEach(this::addOperator);
    }

    static void read(PDDocument doc, int first, int last, FontResolver fonts, ParsedStreams parsed, PageSink sink)
            throws IOException {
        read(doc, first, last, fonts, parsed, true, sink);
    }

    static void read(PDDocument doc, int first, int last, FontResolver fonts, ParsedStreams parsed, boolean slantAsArt,
            PageSink sink) throws IOException {
        read(doc, first, last, fonts, parsed, slantAsArt, ActualTexts.of(doc), sink);
    }

    static void read(PDDocument doc, int first, int last, FontResolver fonts, ParsedStreams parsed, boolean slantAsArt,
            Map<COSDictionary, Map<Integer, String>> actualByPage, PageSink sink) throws IOException {
        GlyphCollector collector = new GlyphCollector(fonts, sink, parsed);
        collector.slantAsArt = slantAsArt;
        collector.document = doc;
        collector.layers = OptionalContent.of(doc);
        collector.hiddenContent = new HiddenContent(collector.layers);
        collector.actualByPage = actualByPage;
        collector.startPage = first + 1;
        collector.endPage = last + 1;
        collector.nextIndex = first;
        collector.currentPageNo = 1;
        for (PDPage page : doc.getPages()) {
            if (page.hasContents() || Annotations.any(page)) {
                collector.processPage(page);
            }
            collector.currentPageNo++;
        }
        collector.blankPagesBefore(last + 1);
    }

    @Override
    protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
        if (!budget.run(operator)) {
            return;
        }
        try {
            Operator implied = textObjects.before(this, operator);
            if (implied != null) {
                super.processOperator(implied, List.of());
            }
            hiddenContent.operator(operator.getName(), operands, getResources());
            super.processOperator(operator, TextObjects.sized(operator, operands));
            clips.operator(operator.getName(), this::clipPaintRgb);
        } catch (IOException | RuntimeException e) {
            BrokenOperators.skip(operator, e);
        }
    }

    @Override
    public void saveGraphicsState() {
        super.saveGraphicsState();
        clips.save();
    }

    @Override
    public void restoreGraphicsState() {
        super.restoreGraphicsState();
        clips.restore();
    }

    @Override
    public void showForm(PDFormXObject form) throws IOException {
        if (hiddenContent.hidden(form)) {
            skippedHidden();
        } else if (budget.form()) {
            int mark = clips.mark();
            int level = clips.level();
            try {
                runner.showForm(form);
            } finally {
                clips.leave(mark, level);
            }
        }
    }

    @Override
    public void showTransparencyGroup(PDTransparencyGroup form) throws IOException {
        if (hiddenContent.hidden(form)) {
            skippedHidden();
        } else if (budget.form()) {
            super.showTransparencyGroup(form);
        }
    }

    @Override
    protected void processTransparencyGroup(PDTransparencyGroup group) throws IOException {
        int mark = clips.mark();
        int level = clips.level();
        try {
            runner.processTransparencyGroup(group);
        } finally {
            clips.leave(mark, level);
        }
    }

    @Override
    protected void processAnnotation(PDAnnotation annotation, PDAppearanceStream appearance) throws IOException {
        int mark = clips.mark();
        int level = clips.level();
        try {
            runner.processAnnotation(annotation, appearance);
        } finally {
            clips.leave(mark, level);
        }
    }

    @Override
    public PDResources getResources() {
        return runner.resources();
    }

    @Override
    public PDPage getCurrentPage() {
        return runner.page();
    }

    @Override
    public Matrix getInitialMatrix() {
        return runner.initialMatrix();
    }

    @Override
    public boolean isShouldProcessColorOperators() {
        return runner.colors();
    }

    @Override
    public void processPage(PDPage page) throws IOException {
        if (currentPageNo < startPage || currentPageNo > endPage) {
            return;
        }
        try {
            startPage(page);
            positions.page(page);
            runner.processPage(page);
            hiddenContent.reset();
            annotationSeq = seq;
            Annotations.show(this, page, layers);
            endPage(page);
            page.removePageResourceFromCache();
        } catch (IOException e) {
            if (!inPage) {
                throw e;
            }
            BrokenOperators.brokenStream(e);
            endPage(page);
        }
    }

    private void startPage(PDPage page) throws IOException {
        budget = new OperatorBudget("reading text");
        inPage = true;
        pageIndex = currentPageNo - 1;
        rotation = page.getRotation();
        cropX = page.getCropBox().getLowerLeftX();
        cropY = page.getCropBox().getLowerLeftY();
        blankPagesBefore(pageIndex);
        current = new ArrayList<>();
        clips.reset();
        textObjects.reset();
        hiddenContent.reset();
        spans.clear();
        outerActual = null;
        actualDepth = 0;
        untracked = 0;
        seq = 0;
        annotationSeq = Integer.MAX_VALUE;
    }

    @Override
    public void beginMarkedContentSequence(COSName tag, COSDictionary properties) {
        super.beginMarkedContentSequence(tag, properties);
        if (spans.size() >= MAX_SPAN_DEPTH) {
            untracked++;
            return;
        }
        String actual = properties == null ? null : properties.getString(COSName.ACTUAL_TEXT);
        if (actual == null && properties != null) {
            actual = actualFor(properties.getInt(COSName.MCID));
        }
        Span span = new Span(actual, current.size());
        spans.push(span);
        if (actual != null && actualDepth++ == 0) {
            outerActual = span;
        }
    }

    @Override
    public void endMarkedContentSequence() {
        super.endMarkedContentSequence();
        if (untracked > 0) {
            untracked--;
            return;
        }
        Span span = spans.poll();
        if (span == null || span.actual == null) {
            return;
        }
        if (--actualDepth == 0) {
            outerActual = null;
            actualText(span);
        }
    }

    @Override
    protected void showGlyph(Matrix trm, PDFont font, int code, Vector displacement) throws IOException {
        if (hiddenContent.active()) {
            skippedHidden();
            return;
        }
        TextPosition position = clippedAway(trm, displacement) ? null
                : positions.of(getGraphicsState(), getTextMatrix(), trm, font, code, displacement);
        if (position != null) {
            processTextPosition(position);
        }
        Span open = outerActual;
        if (open == null || font instanceof PDSimpleFont || font.toUnicode(code) != null
                || rotation % 360 != 0 || Math.abs(trm.getShearX()) > 0.01f * Math.abs(trm.getScaleX())
                || Math.abs(trm.getShearY()) > 0.01f * Math.abs(trm.getScaleX()) || !(trm.getScaleX() > 0)) {
            return;
        }
        float x = trm.getTranslateX() - getCurrentPage().getCropBox().getLowerLeftX();
        float advance = Math.max(0, displacement.getX() * trm.getScaleX());
        open.lo = Math.min(open.lo, x);
        open.hi = Math.max(open.hi, x + advance);
        if (advance > open.hiddenWidth) {
            open.hiddenWidth = advance;
            open.hiddenBaseline = getCurrentPage().getCropBox().getUpperRightY() - trm.getTranslateY();
            open.bounds = true;
            open.boundsBaseline = open.hiddenBaseline;
            if (open.boundsSize == 0) {
                open.boundsSize = Math.abs(trm.getScaleY());
            }
            open.boundsRgb = PdfColours.toRgb(getGraphicsState().getNonStrokingColor(), 0);
        }
    }

    private String actualFor(int mcid) {
        if (mcid < 0 || actualByPage.isEmpty()) {
            return null;
        }
        PDPage page = getCurrentPage();
        if (page == null) {
            return null;
        }
        Map<Integer, String> byMcid = actualByPage.get(page.getCOSObject());
        return byMcid == null ? null : byMcid.get(mcid);
    }

    private final class PictureSpan extends DrawObject {

        PictureSpan() {
            super(GlyphCollector.this);
        }

        @Override
        public void process(Operator operator, List<COSBase> operands) throws IOException {
            capturePicture(operands);
            super.process(operator, operands);
        }
    }

    private void capturePicture(List<COSBase> operands) {
        Span open = outerActual;
        if (open == null || rotation % 360 != 0 || operands == null || operands.isEmpty()
                || !(operands.getFirst() instanceof COSName name)) {
            return;
        }
        PDResources resources = getResources();
        if (resources == null || !resources.isImageXObject(name)) {
            return;
        }
        AffineTransform at = getGraphicsState().getCurrentTransformationMatrix().createAffineTransform();
        float minX = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE;
        float minY = Float.MAX_VALUE;
        float maxY = -Float.MAX_VALUE;
        Point2D.Float point = new Point2D.Float();
        for (float cornerX = 0; cornerX <= 1; cornerX += 1) {
            for (float cornerY = 0; cornerY <= 1; cornerY += 1) {
                at.transform(new Point2D.Float(cornerX, cornerY), point);
                minX = Math.min(minX, point.x);
                maxX = Math.max(maxX, point.x);
                minY = Math.min(minY, point.y);
                maxY = Math.max(maxY, point.y);
            }
        }
        if (!(maxX > minX) || !(maxY > minY)) {
            return;
        }
        org.apache.pdfbox.pdmodel.common.PDRectangle crop = getCurrentPage().getCropBox();
        open.lo = Math.min(open.lo, minX - crop.getLowerLeftX());
        open.hi = Math.max(open.hi, maxX - crop.getLowerLeftX());
        if (!open.bounds) {
            float height = maxY - minY;
            open.boundsBaseline = crop.getUpperRightY() - (minY + 0.2f * height);
            open.boundsSize = height / 1.2f;
            open.boundsRgb = PdfColours.toRgb(getGraphicsState().getNonStrokingColor(), 0);
        }
        open.bounds = true;
    }

    private boolean clippedAway(Matrix trm, Vector displacement) {
        PDGraphicsState gs = getGraphicsState();
        List<Path2D> clips = gs.getCurrentClippingPaths();
        RenderingMode mode = gs.getTextState().getRenderingMode();
        if (clips.isEmpty() || mode == RenderingMode.NEITHER || mode == RenderingMode.NEITHER_CLIP) {
            return false;
        }
        Point2D.Float centre = trm.transformPoint(displacement.getX() / 2f, GLYPH_MIDDLE);
        ClipArea area = clipArea.of(clips);
        if (area.contains(centre.x, centre.y)) {
            return false;
        }
        if (!(Math.abs(trm.getScaleX()) > STRETCHED * Math.abs(trm.getScaleY())) || trm.getShearX() != 0
                || trm.getShearY() != 0) {
            return true;
        }
        Rectangle2D bounds = area.bounds();
        float left = trm.getTranslateX();
        float right = left + displacement.getX() * trm.getScaleX();
        return bounds == null || bounds.getMaxX() <= Math.min(left, right) || bounds.getMinX() >= Math.max(left, right)
                || !area.contains(bounds.getCenterX(), centre.y);
    }

    private static final float GLYPH_MIDDLE = 0.3f;

    private void actualText(Span s) {
        if (s.start < 0) {
            return;
        }
        if (s.start >= current.size()) {
            emitActual(s);
            return;
        }
        List<RawGlyph> span = current.subList(s.start, current.size());
        if (!s.partlyHidden && replaceAllLines(s, span)) {
            return;
        }
        if (s.partlyHidden || !merge(s, span)) {
            span.removeIf(r -> r.glyph().text == HIDDEN);
        }
    }

    private boolean replaceAllLines(Span s, List<RawGlyph> span) {
        if (span.size() < 2) {
            return false;
        }
        float top = Float.MAX_VALUE;
        float bottom = -Float.MAX_VALUE;
        float maxSize = 0f;
        float lo = Float.MAX_VALUE;
        float hi = -Float.MAX_VALUE;
        for (RawGlyph r : span) {
            Glyph g = r.glyph();
            top = Math.min(top, g.baseline);
            bottom = Math.max(bottom, g.baseline);
            maxSize = Math.max(maxSize, g.size);
            lo = Math.min(lo, g.x);
            hi = Math.max(hi, g.right());
        }
        if (bottom - top <= 0.9f * maxSize) {
            return false;
        }
        String text = clean(s.actual);
        Glyph first = span.getFirst().glyph();
        RawGlyph head = span.getFirst();
        span.clear();
        if (text == null || text.isBlank()) {
            return true;
        }
        Glyph merged = new Glyph(text, lo, hi - lo, first.baseline, first.size, first.ascent, first.descent,
                first.font, first.rgb, first.seq, first.spaceWidth, first.bold, first.italic);
        merged.hscale = first.hscale;
        current.add(new RawGlyph(merged, head.direction(), head.invisible(), head.originX(), head.originY()));
        return true;
    }

    private void skippedHidden() {
        if (outerActual != null) {
            outerActual.partlyHidden = true;
        }
    }

    private void emitActual(Span s) {
        String text = clean(s.actual);
        if (text == null || text.isBlank() || !s.bounds || rotation % 360 != 0) {
            return;
        }
        if (current.size() >= MAX_PAGE_GLYPHS) {
            return;
        }
        float size = s.boundsSize > 0 ? s.boundsSize : 12f;
        float width = s.hi - s.lo;
        if (!(width > 0)) {
            width = Math.max(1, text.codePointCount(0, text.length())) * size * 0.5f;
        }
        float baseline = s.boundsBaseline;
        Glyph glyph = new Glyph(
                text,
                s.lo,
                width,
                baseline,
                size,
                size * 0.8f,
                size * 0.2f,
                FontInfo.DEFAULT,
                s.boundsRgb,
                seq++,
                size * DEFAULT_SPACE_EM,
                false,
                false);
        current.add(new RawGlyph(glyph, 0, false, s.lo, baseline));
    }

    private boolean merge(Span s, List<RawGlyph> span) {
        String text = clean(s.actual);
        if (text == null || text.isBlank()) {
            return false;
        }
        RawGlyph main = span.getFirst();
        for (RawGlyph r : span) {
            if (r.glyph().width > main.glyph().width) {
                main = r;
            }
        }
        Glyph m = main.glyph();
        StringBuilder drawn = new StringBuilder();
        boolean upright = main.direction() == 0 && rotation % 360 == 0;
        float lo = upright ? s.lo : Float.MAX_VALUE;
        float hi = upright ? s.hi : -Float.MAX_VALUE;
        for (RawGlyph r : span) {
            Glyph g = r.glyph();
            if (r.direction() != main.direction() || r.invisible() != main.invisible()
                    || Math.abs(g.baseline - m.baseline) > 0.9f * Math.max(g.size, m.size)) {
                return false;
            }
            if (g.text == HIDDEN) {
                s.hiddenWidth = Math.max(s.hiddenWidth, Float.MIN_VALUE);
            } else {
                drawn.append(g.text);
            }
            lo = Math.min(lo, g.x);
            hi = Math.max(hi, g.right());
        }
        if (joiners(text)) {
            hi = lo + 0.01f;
        }
        if (drawn.toString().equals(text) && s.hiddenWidth == 0) {
            return true;
        }
        float baseline = upright && s.hiddenWidth > m.width ? s.hiddenBaseline : m.baseline;
        Glyph merged = new Glyph(text, lo, hi - lo, baseline, m.size, m.ascent, m.descent, m.font, m.rgb, m.seq,
                m.spaceWidth, m.bold, m.italic);
        merged.hscale = m.hscale;
        span.clear();
        current.add(new RawGlyph(merged, main.direction(), main.invisible(), main.originX(), main.originY()));
        return true;
    }

    private void endPage(PDPage page) throws IOException {
        inPage = false;
        List<RawGlyph> glyphs = current;
        glyphs.removeIf(r -> r.glyph().text == HIDDEN);
        revealClipText(glyphs);
        TexControlCodes.resolve(glyphs, texCodes);
        texCodes.clear();
        composeOverlines(glyphs);
        assembleRadicals(glyphs);
        composeMarks(glyphs);
        settleAlternatives(glyphs);
        current = new ArrayList<>();
        nextIndex = pageIndex + 1;
        sink.accept(pageIndex, page, glyphs, annotationSeq);
    }

    private void revealClipText(List<RawGlyph> glyphs) {
        for (int i = 0; i < glyphs.size(); i++) {
            RawGlyph r = glyphs.get(i);
            if (r.invisible() && clips.painted(r.glyph())) {
                Glyph g = recoloured(r.glyph(), clips.colour(r.glyph()));
                glyphs.set(i, new RawGlyph(g, r.direction(), false, r.originX(), r.originY()));
            }
        }
    }

    private Glyph recoloured(Glyph glyph, int colour) {
        if (colour == TextClips.KEEP || colour == glyph.rgb) {
            return glyph;
        }
        Glyph g = glyph.withColour(colour);
        if (marks.remove(glyph)) {
            marks.add(g);
        }
        String alternative = alternatives.remove(glyph);
        if (alternative != null) {
            alternatives.put(g, alternative);
        }
        if (texCodes.remove(glyph)) {
            texCodes.add(g);
        }
        return g;
    }

    private int clipPaintRgb() {
        PDColor colour = getGraphicsState().getNonStrokingColor();
        return colour.getColorSpace() instanceof PDPattern ? TextClips.KEEP : PdfColours.toRgb(colour, 0);
    }

    private void composeOverlines(List<RawGlyph> glyphs) {
        if (!bars.isEmpty()) {
            Map<Integer, List<Glyph>> byLeft = new HashMap<>();
            for (RawGlyph r : glyphs) {
                byLeft.computeIfAbsent(Math.round(r.glyph().x), k -> new ArrayList<>()).add(r.glyph());
            }
            for (Glyph bar : bars) {
                if (alignedBase(bar, byLeft)) {
                    overlines.add(bar);
                }
            }
            bars.clear();
        }
        if (overlines.isEmpty() || overlines.size() > MAX_OVERLINES) {
            overlines.clear();
            return;
        }
        Integer[] byBaseline = new Integer[glyphs.size()];
        for (int i = 0; i < byBaseline.length; i++) {
            byBaseline[i] = i;
        }
        Arrays.sort(byBaseline, Comparator.comparingDouble(i -> glyphs.get(i).glyph().baseline));
        float[] baselines = new float[byBaseline.length];
        for (int i = 0; i < baselines.length; i++) {
            baselines[i] = glyphs.get(byBaseline[i]).glyph().baseline;
        }
        Set<Integer> drop = new HashSet<>();
        for (int i = 0; i < glyphs.size(); i++) {
            Glyph bar = glyphs.get(i).glyph();
            if (!overlines.contains(bar)) {
                continue;
            }
            float size = Math.max(bar.size, 1e-3f);
            int from = lowerBound(baselines, bar.baseline - 0.4f * size);
            float nearest = Float.MAX_VALUE;
            for (int k = from; k < baselines.length && baselines[k] <= bar.baseline + 1.5f * size; k++) {
                Glyph g = glyphs.get(byBaseline[k]).glyph();
                if (!overlines.contains(g) && WordContext.under(g, bar)) {
                    nearest = Math.min(nearest, g.baseline);
                }
            }
            if (nearest == Float.MAX_VALUE) {
                continue;
            }
            int count = 0;
            for (int k = from; k < baselines.length && baselines[k] <= nearest; k++) {
                Glyph g = glyphs.get(byBaseline[k]).glyph();
                count += !overlines.contains(g) && g.baseline == nearest && WordContext.under(g, bar) ? 1 : 0;
            }
            String accent = count == 1 ? "\u0304" : "\u0305";
            for (int k = from; k < baselines.length && baselines[k] <= nearest; k++) {
                int j = byBaseline[k];
                Glyph g = glyphs.get(j).glyph();
                if (overlines.contains(g) || g.baseline != nearest || !WordContext.under(g, bar)) {
                    continue;
                }
                RawGlyph base = glyphs.get(j);
                glyphs.set(j, new RawGlyph(g.withText(Normalizer.normalize(g.text + accent, Normalizer.Form.NFC)),
                        base.direction(), base.invisible(), base.originX(), base.originY()));
                alternatives.remove(g);
            }
            drop.add(i);
        }
        if (!drop.isEmpty()) {
            List<RawGlyph> kept = new ArrayList<>(glyphs.size());
            for (int i = 0; i < glyphs.size(); i++) {
                if (!drop.contains(i)) {
                    kept.add(glyphs.get(i));
                }
            }
            glyphs.clear();
            glyphs.addAll(kept);
        }
        overlines.clear();
    }

    private static int lowerBound(float[] sorted, float value) {
        int lo = 0;
        int hi = sorted.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (sorted[mid] < value) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private static void assembleRadicals(List<RawGlyph> glyphs) {
        List<Glyph> bottoms = new ArrayList<>();
        for (RawGlyph r : glyphs) {
            if (r.glyph().text.equals(RADICAL_BOTTOM)) {
                bottoms.add(r.glyph());
            }
        }
        if (bottoms.isEmpty()) {
            return;
        }
        Map<Integer, List<Glyph>> byLeft = new HashMap<>();
        for (Glyph b : bottoms) {
            byLeft.computeIfAbsent(Math.round(b.x), k -> new ArrayList<>()).add(b);
        }
        glyphs.removeIf(r -> privateUse(r.glyph().text) && stackedOnAny(r.glyph(), byLeft));
        glyphs.replaceAll(r -> r.glyph().text.equals(RADICAL_BOTTOM)
                ? new RawGlyph(r.glyph().withText("\u221A"), r.direction(), r.invisible(), r.originX(), r.originY())
                : r);
    }

    private static boolean stackedOnAny(Glyph piece, Map<Integer, List<Glyph>> byLeft) {
        int left = Math.round(piece.x);
        for (int key = left - 1; key <= left + 1; key++) {
            for (Glyph b : byLeft.getOrDefault(key, List.of())) {
                if (stacked(piece, b)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean stacked(Glyph piece, Glyph bottom) {
        float slack = BAR_SLACK * Math.max(bottom.size, 1e-3f);
        return Math.abs(piece.x - bottom.x) <= slack && Math.abs(piece.width - bottom.width) <= slack
                && piece.baseline < bottom.baseline;
    }

    private static boolean privateUse(String text) {
        return text.length() == 1 && Character.getType(text.charAt(0)) == Character.PRIVATE_USE;
    }

    private static final String RADICAL_BOTTOM = "\u23B7";

    private static final float BAR_SLACK = 0.1f;

    private static boolean alignedBase(Glyph bar, Map<Integer, List<Glyph>> byLeft) {
        int left = Math.round(bar.x);
        for (int key = left - 1; key <= left + 1; key++) {
            for (Glyph g : byLeft.getOrDefault(key, List.of())) {
                if (g != bar && WordContext.exactlyUnder(g, bar)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void composeMarks(List<RawGlyph> glyphs) {
        if (marks.isEmpty()) {
            return;
        }
        for (int i = 0; i < glyphs.size(); i++) {
            Glyph mark = glyphs.get(i).glyph();
            if (!marks.contains(mark)) {
                continue;
            }
            for (int j : new int[] {i - 1, i + 1}) {
                if (j < 0 || j >= glyphs.size()) {
                    continue;
                }
                RawGlyph base = glyphs.get(j);
                String composed = WordContext.composed(base.glyph(), mark);
                if (composed != null) {
                    glyphs.set(j, new RawGlyph(base.glyph().withText(composed), base.direction(), base.invisible(),
                            base.originX(), base.originY()));
                    alternatives.remove(base.glyph());
                    glyphs.remove(i);
                    i--;
                    break;
                }
            }
        }
        marks.clear();
    }

    private void settleAlternatives(List<RawGlyph> glyphs) {
        if (alternatives.isEmpty()) {
            return;
        }
        List<Glyph> plain = new ArrayList<>(glyphs.size());
        for (RawGlyph r : glyphs) {
            plain.add(r.glyph());
        }
        for (int i = 0; i < glyphs.size(); i++) {
            RawGlyph r = glyphs.get(i);
            String alternative = alternatives.get(r.glyph());
            if (alternative == null) {
                continue;
            }
            String chosen = WordContext.choose(plain, i, alternative, alternatives);
            if (!chosen.equals(r.glyph().text)) {
                glyphs.set(i, new RawGlyph(r.glyph().withText(chosen), r.direction(), r.invisible(), r.originX(),
                        r.originY()));
            }
        }
        alternatives.clear();
    }

    private void blankPagesBefore(int index) throws IOException {
        while (nextIndex < index) {
            int blank = nextIndex++;
            sink.accept(blank, document.getPage(blank), List.of(), Integer.MAX_VALUE);
        }
    }

    private boolean slantAsArt = true;

    private void processTextPosition(TextPosition tp) {
        if (slantAsArt && tp.getFont() instanceof PDVectorFont && getGraphicsState().getTextState().getRenderingMode().isFill()
                && SkewedText.skewed(tp.getTextMatrix())) {
            return;
        }
        boolean notdef = notdef(tp);
        if (notdef && outerActual == null) {
            return;
        }
        String raw = notdef ? null : recovery.text(tp, tp.getUnicode());
        String tex = notdef ? null : TexControlCodes.placeholder(tp, raw);
        String unicode = notdef ? null : tex != null ? tex : clean(raw);
        if (unicode == null && outerActual != null) {
            unicode = HIDDEN;
        }
        if (unicode == null) {
            return;
        }
        PDGraphicsState gs = getGraphicsState();
        RenderingMode mode = gs.getTextState().getRenderingMode();
        boolean invisible = mode == RenderingMode.NEITHER || mode == RenderingMode.NEITHER_CLIP;
        PDColor colour =
                mode.isStroke() && !mode.isFill() ? gs.getStrokingColor() : gs.getNonStrokingColor();
        int rgb = colour.getColorSpace() instanceof PDPattern ? patternRgb(colour, tp) : PdfColours.toRgb(colour, 0);

        PDFont pdFont = tp.getFont();
        FontInfo font = fonts.resolve(pdFont);
        int[] codes = tp.getCharacterCodes();
        float drawnSize = codes != null && codes.length == 1
                ? positions.unmapped.size(pdFont, codes[0], tp.getTextMatrix()) : Float.NaN;
        if (drawnSize > 0 && pdFont.toUnicode(codes[0], TextPositions.GLYPHS) != null) {
            drawnSize = Float.NaN;
        }
        float size = drawnSize > 0 && drawnSize < 400f ? drawnSize : fontSize(tp, fontScale(pdFont));
        float[] m = metrics(pdFont);
        float space = spaceWidth(tp, pdFont, size, m[2]);

        int drawnStyle = positions.unmapped.style(pdFont);
        boolean bold = font.bold() || (drawnStyle & GlyphRef.BOLD) != 0
                || mode == RenderingMode.FILL_STROKE && strokeIsVisible(gs, size);
        boolean italic = font.italic() || (drawnStyle & GlyphRef.ITALIC) != 0 || isSheared(tp);
        float width = tp.getWidthDirAdj();
        if (!(width > 0)) {
            width = Math.max(size * 0.1f, 0.1f);
        }
        if (joiners(unicode)) {
            width = 0.01f;
        }
        if (!onPage(tp, size, width)) {
            return;
        }
        float x = tp.getXDirAdj();
        float[] ink = combiningMarks(unicode) ? ink(tp) : null;
        if (ink != null) {
            x += ink[0];
            width = Math.max(ink[1] - ink[0], size * 0.05f);
        }
        boolean overline = false;
        if (stretchedAcross(tp)) {
            float[] shown = clippedSpan(tp.getTextMatrix(), width);
            if (shown == null) {
                return;
            }
            x += shown[0];
            width = shown[1] - shown[0];
            if (rule(unicode)) {
                unicode = OVERLINE;
                overline = true;
            }
        }
        Glyph g =
                new Glyph(
                        unicode,
                        x,
                        width,
                        tp.getYDirAdj(),
                        size,
                        size * m[0],
                        size * m[1],
                        font,
                        rgb,
                        seq++,
                        space,
                        bold,
                        italic);
        g.hscale = horizontalScale(tp);
        if (font != texChecked) {
            texChecked = font;
            texMath = FontNames.isTexMath(font.postScriptName());
        }
        if (texMath) {
            g.hang = hang(tp, size);
        }
        boolean dingbat = font.symbolic() && pdFont.isEmbedded()
                && (size >= DINGBAT_SIZE && !textLike(unicode) || belowSymbolRange(unicode));
        if ((font.icons() || dingbat) && codes != null && codes.length == 1) {
            g.icon = IconShape.of(pdFont, codes[0], size, rgb);
        }
        if (g.icon == null && unicode.equals(UnmappedGlyphs.STAND_IN) && codes != null && codes.length == 1) {
            g.icon = positions.unmapped.icon(pdFont, codes[0], tp.getTextMatrix(), rgb);
        }
        String alternative = codes != null && codes.length == 1
                ? positions.unmapped.alternative(pdFont, codes[0], unicode) : null;
        if (alternative != null) {
            alternatives.put(g, alternative);
        }
        if (WordContext.mark(unicode) && codes != null && codes.length == 1
                && (positions.mapped(pdFont, codes[0]) || positions.unmapped.shapeRead(pdFont, codes[0], unicode))) {
            marks.add(g);
        }
        if (tex != null) {
            texCodes.add(g);
        }
        if (overline) {
            overlines.add(g);
        } else if (BARS.contains(unicode)) {
            bars.add(g);
        }
        if (mode == RenderingMode.NEITHER_CLIP) {
            clips.clip(g);
        }
        Matrix tm = tp.getTextMatrix();
        if (current.size() >= MAX_PAGE_GLYPHS) {
            throw new PageTooComplexException("More than " + MAX_PAGE_GLYPHS + " characters on one page");
        }
        current.add(
                new RawGlyph(
                        g,
                        Math.floorMod(Math.round(tp.getDir()), 360),
                        invisible,
                        tm.getTranslateX(),
                        tm.getTranslateY()));
    }

    private static boolean notdef(TextPosition tp) {
        int[] codes = tp.getCharacterCodes();
        if (codes == null || codes.length != 1 || !(tp.getFont() instanceof PDSimpleFont simple)
                || simple instanceof PDType3Font
                || !(simple.getEncoding() instanceof DictionaryEncoding encoding)) {
            return false;
        }
        try {
            return NOTDEF.equals(encoding.getDifferences().get(codes[0])) && simple.toUnicode(codes[0]) == null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static final String NOTDEF = ".notdef";

    private boolean stretchedAcross(TextPosition tp) {
        Matrix m = tp.getTextMatrix();
        return Math.round(tp.getDir()) == 0 && rotation % 360 == 0 && Math.abs(m.getShearX()) < 1e-3f
                && Math.abs(m.getShearY()) < 1e-3f && Math.abs(m.getScaleX()) > STRETCHED * Math.abs(m.getScaleY());
    }

    private float[] clippedSpan(Matrix trm, float width) {
        List<Path2D> paths = getGraphicsState().getCurrentClippingPaths();
        Rectangle2D clip = paths.isEmpty() ? null : clipArea.of(paths).bounds();
        if (clip == null) {
            return new float[] {0, width};
        }
        float left = trm.getTranslateX();
        float lo = Math.max(0, (float) clip.getMinX() - left);
        float hi = Math.min(width, (float) clip.getMaxX() - left);
        return hi > lo ? new float[] {lo, hi} : null;
    }

    private static boolean rule(String unicode) {
        if (unicode.length() != 1) {
            return false;
        }
        char c = unicode.charAt(0);
        return Character.getType(c) == Character.DASH_PUNCTUATION || "_\u00AF\u203E\u2212\u2500".indexOf(c) >= 0;
    }

    private static final float STRETCHED = 20f;

    private static final int MAX_OVERLINES = 2_000;

    private static final String OVERLINE = "\u00AF";

    private static final Set<String> BARS = Set.of("\u2013", "\u203E");

    private static boolean belowSymbolRange(String unicode) {
        return unicode.length() == 1 && unicode.charAt(0) >= SYMBOL_BASE && unicode.charAt(0) < SYMBOL_FIRST;
    }

    private static final char SYMBOL_BASE = '\uF000';

    private static final char SYMBOL_FIRST = '\uF020';

    private static final float DINGBAT_SIZE = 36f;

    private static boolean textLike(String unicode) {
        int cp = unicode.codePointAt(0);
        return switch (Character.getType(cp)) {
            case Character.MATH_SYMBOL -> cp <= 0x7F;
            case Character.DECIMAL_DIGIT_NUMBER, Character.CURRENCY_SYMBOL,
                    Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
                    Character.END_PUNCTUATION, Character.OTHER_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION,
                    Character.FINAL_QUOTE_PUNCTUATION -> true;
            default -> Character.isLetter(cp) && cp > 0x7F;
        };
    }

    private static boolean joiners(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!(c >= 0x200B && c <= 0x200D || c == 0x2060)) {
                return false;
            }
        }
        return true;
    }

    static boolean combiningMarks(String s) {
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            int type = Character.getType(cp);
            if (type != Character.NON_SPACING_MARK && type != Character.ENCLOSING_MARK) {
                return false;
            }
            i += Character.charCount(cp);
        }
        return !s.isEmpty();
    }

    private float[] ink(TextPosition tp) {
        int[] codes = tp.getCharacterCodes();
        if (!(tp.getFont() instanceof PDVectorFont vector) || codes == null || codes.length != 1) {
            return null;
        }
        float along = Math.round(tp.getDir()) % 180 != 0 ? tp.getYScale() : tp.getXScale();
        if (!(along > 0)) {
            return null;
        }
        float[] em = inks.computeIfAbsent(tp.getFont().getCOSObject(), k -> new HashMap<>()).computeIfAbsent(codes[0], c -> {
            try {
                Rectangle2D box = vector.getNormalizedPath(c).getBounds2D();
                return box.isEmpty() ? new float[0] : new float[] {(float) box.getMinX(), (float) box.getMaxX(),
                        (float) box.getMinY(), (float) box.getMaxY()};
            } catch (IOException | RuntimeException e) {
                return new float[0];
            }
        });
        return em.length == 4 ? new float[] {em[0] / 1000f * along, em[1] / 1000f * along, em[2], em[3]} : null;
    }

    private float hang(TextPosition tp, float size) {
        if (Math.round(tp.getDir()) != 0) {
            return Float.NaN;
        }
        float[] ink = ink(tp);
        if (ink == null || ink[3] > 250 || ink[2] > -500) {
            return Float.NaN;
        }
        return -(ink[2] + ink[3]) / 2000f * size;
    }

    private boolean onPage(TextPosition tp, float size, float width) {
        float x = tp.getXDirAdj();
        float y = tp.getYDirAdj();
        if (!(size > 0) || !Float.isFinite(x) || !Float.isFinite(y)) {
            return false;
        }
        float w = tp.getPageWidth();
        float h = tp.getPageHeight();
        if (Math.round(tp.getDir()) == 0 && rotation % 360 == 0) {
            return x < w + 1 && x + width > -1 && y > -1 && y - size < h + 1;
        }
        float side = Math.max(w, h) + size;
        return x < side && x + width > -size && y > -size && y - size < side;
    }

    private static boolean strokeIsVisible(PDGraphicsState gs, float size) {
        Matrix ctm = gs.getCurrentTransformationMatrix();
        float lw = gs.getLineWidth() * (float) Math.sqrt(Math.abs(
                ctm.getScaleX() * ctm.getScaleY() - ctm.getShearX() * ctm.getShearY()));
        return lw > size * 0.005f;
    }

    private static boolean isSheared(TextPosition tp) {
        if (Math.round(tp.getDir()) != 0) {
            return false;
        }
        Matrix tm = tp.getTextMatrix();
        float d = tm.getScaleY();
        return d > 0 && Math.abs(tm.getShearY()) < 0.01f * d && Math.abs(tm.getShearX() / d) > ITALIC_SHEAR;
    }

    private int patternRgb(PDColor colour, TextPosition tp) {
        Matrix trm = tp.getTextMatrix();
        float[] centre = {trm.getTranslateX() + cropX + 0.25f * trm.getScaleX() + 0.3f * trm.getShearX(),
            trm.getTranslateY() + cropY + 0.25f * trm.getShearY() + 0.3f * trm.getScaleY()};
        int tone = PatternPaint.at(colour, getResources(), centre[0], centre[1]);
        return tone >= 0 ? tone : PdfColours.toRgb(colour, 0);
    }

    // Glyphs run in one font, so its scale and metrics are kept for the next glyph instead of looked up again
    private float fontScale(PDFont font) {
        COSDictionary key = font == null ? null : font.getCOSObject();
        if (key == null || key != scaledFont) {
            scale = type3Scale(font) * outlineScale(font);
            scaledFont = key;
        }
        return scale;
    }

    private float type3Scale(PDFont font) {
        if (!(font instanceof PDType3Font t3)) {
            return 1f;
        }
        return type3Scales.computeIfAbsent(font.getCOSObject(), k -> Type3Size.scale(t3, positions.unmapped));
    }

    private float outlineScale(PDFont font) {
        if (font == null || font instanceof PDType3Font) {
            return 1f;
        }
        return outlineScales.computeIfAbsent(font.getCOSObject(), k -> OutlineScale.of(font));
    }

    private float[] metrics(PDFont font) {
        if (font == null) {
            return new float[] {0.8f, 0.2f, Float.NaN};
        }
        if (font.getCOSObject() == measuredFont) {
            return measured;
        }
        final PDFont f = font;
        float[] found = metrics.computeIfAbsent(
                font.getCOSObject(),
                key -> {
                    float ascent = 0.8f;
                    float descent = 0.2f;
                    PDFontDescriptor fd = f.getFontDescriptor();
                    if (fd != null) {
                        float a = fd.getAscent() / 1000f;
                        float d = Math.abs(fd.getDescent()) / 1000f;
                        if (a >= 0.5f && a <= 1.2f) {
                            ascent = a;
                        }
                        if (d >= 0.05f && d <= 0.45f) {
                            descent = d;
                        }
                    }
                    return new float[] {ascent, descent, GlyphShapes.spaceEm(f)};
                });
        measuredFont = font.getCOSObject();
        measured = found;
        return found;
    }

    private static float spaceWidth(TextPosition tp, PDFont font, float size, float spaceEm) {
        float space = !Float.isNaN(spaceEm) ? spaceEm * size * horizontalScale(tp)
                : font instanceof PDType3Font ? tp.getWidthOfSpace() : size * DEFAULT_SPACE_EM;
        return space > 0 ? Math.clamp(space, size * MIN_SPACE_EM, size * MAX_SPACE_EM) : size * DEFAULT_SPACE_EM;
    }

    static float horizontalScale(TextPosition tp) {
        boolean vertical = Math.round(tp.getDir()) % 180 != 0;
        float along = vertical ? tp.getYScale() : tp.getXScale();
        float across = vertical ? tp.getXScale() : tp.getYScale();
        float s = across > 0.5f ? along / across : 1f;
        return Float.isFinite(s) && s > 0.2f && s < 5f ? s : 1f;
    }

    static float fontSize(TextPosition tp, float scale) {
        float size = Math.abs(tp.getYScale());
        if (Math.round(tp.getDir()) % 180 != 0) {
            size = Math.abs(tp.getXScale());
        }
        size *= scale;
        if (size <= 0.5f || size > 400f) {
            size = tp.getFontSizeInPt();
        }
        if (size <= 0.5f || size > 400f) {
            size = Math.max(tp.getHeightDir() * 1.4f, 4f);
        }
        return size;
    }

    private static final String CP1252 =
            "\u20AC\u0000\u201A\u0192\u201E\u2026\u2020\u2021\u02C6\u2030\u0160\u2039\u0152\u0000\u017D\u0000"
                    + "\u0000\u2018\u2019\u201C\u201D\u2022\u2013\u2014\u02DC\u2122\u0161\u203A\u0153\u0000\u017E\u0178";

    static String clean(String unicode) {
        if (unicode == null || unicode.isEmpty()) {
            return null;
        }
        boolean needsWork = false;
        for (int i = 0; i < unicode.length(); i++) {
            char c = unicode.charAt(i);
            if (c < 0x20 || c >= 0x80 && c <= 0x9F || (c >= 0xFB00 && c <= 0xFDFF) || (c >= 0xFE70 && c <= 0xFEFF)
                    || c == 0xFFFE || c == 0xFFFF || c == 0xFFFD || bidiControl(c)) {
                needsWork = true;
                break;
            }
        }
        if (!needsWork) {
            return unicode;
        }
        StringBuilder sb = new StringBuilder(unicode.length() + 2);
        for (int i = 0; i < unicode.length(); i++) {
            char c = unicode.charAt(i);
            if (c >= 0xFB00 && c <= 0xFDFF || c >= 0xFE70 && c <= 0xFEFE) {
                String base = Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFKC);
                boolean carrier = base.length() > 1 && (base.charAt(0) == ' ' || base.charAt(0) == '\u0640')
                        && combiningMarks(base.substring(1));
                sb.append(carrier ? base.substring(1) : base);
            } else if (c == '\t' || c == '\n' || c == '\r') {
                sb.append(' ');
            } else if (c >= 0x80 && c <= 0x9F) {
                char w = CP1252.charAt(c - 0x80);
                if (w != 0) {
                    sb.append(w);
                }
            } else if (c >= 0x20 && c != 0xFFFE && c != 0xFFFF && c != 0xFFFD && !bidiControl(c)) {
                sb.append(c);
            }
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    private static boolean bidiControl(char c) {
        return c >= 0x202A && c <= 0x202E || c >= 0x2066 && c <= 0x2069;
    }
}
