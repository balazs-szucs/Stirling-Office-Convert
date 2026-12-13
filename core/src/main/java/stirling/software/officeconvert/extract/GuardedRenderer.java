package stirling.software.officeconvert.extract;

import java.awt.BasicStroke;
import java.awt.Composite;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.GeneralPath;
import java.awt.geom.PathIterator;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.fontbox.FontBoxFont;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.font.PDVectorFont;
import org.apache.pdfbox.pdmodel.graphics.PDLineDashPattern;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.PDGraphicsState;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;

import stirling.software.officeconvert.memory.Admission;

public class GuardedRenderer extends PDFRenderer {

    public static final int MAX_ANNOTATIONS = 10_000;

    public static final int MAX_TYPE3_DEPTH = 8;

    private final String pass;

    public GuardedRenderer(PDDocument document, String pass) throws IOException {
        super(document);
        FontGuard.check(document);
        this.pass = pass;
    }

    public BufferedImage draw(int page, float scale, ImageType type) throws IOException {
        try {
            BufferedImage image = renderImage(page, scale, type);
            PdfFiles.stopIfInterrupted();
            return image;
        } catch (StackOverflowError e) {
            throw new IOException("The page is nested too deeply to draw", e);
        } catch (OutOfMemoryError e) {
            throw Admission.NeedsMemory.causedBy(e);
        }
    }

    @Override
    protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
        return new Drawer(parameters, pass);
    }

    public static class Drawer extends PageDrawer {

        private static final String[] NONE = new String[0];

        private static final int MAX_FONTS = 256;

        private static final Set<String> PAINTS = Set.of("sh", "f", "F", "f*", "B", "B*", "b", "b*", "S", "s");

        private final OperatorBudget budget;
        private final java.util.ArrayDeque<Boolean> markedStack = new java.util.ArrayDeque<>();
        private int annotations;
        private int type3;
        private int patterns;
        private boolean left;
        private final Map<COSDictionary, String[]> builtIn = new HashMap<>();
        private final PageTokens pageTokens;
        private Object[] replay;

        public Drawer(PageDrawerParameters parameters, String pass) throws IOException {
            this(parameters, pass, OperatorBudget.MAX_FORMS, null);
        }

        public Drawer(PageDrawerParameters parameters, String pass, PageTokens pageTokens) throws IOException {
            this(parameters, pass, OperatorBudget.MAX_FORMS, pageTokens);
        }

        Drawer(PageDrawerParameters parameters, String pass, int maxForms) throws IOException {
            this(parameters, pass, maxForms, null);
        }

        private Drawer(PageDrawerParameters parameters, String pass, int maxForms, PageTokens pageTokens)
                throws IOException {
            super(parameters);
            budget = new OperatorBudget(pass, maxForms);
            this.pageTokens = pageTokens;
        }

        @Override
        public void processPage(PDPage page) throws IOException {
            Object[] tokens = null;
            if (pageTokens != null && page.hasContents()) {
                try {
                    tokens = pageTokens.of(page);
                } catch (InterruptedIOException e) {
                    throw e;
                } catch (IOException | RuntimeException e) {
                    tokens = null;
                }
            }
            if (tokens == null) {
                super.processPage(page);
                return;
            }
            replay = tokens;
            try {
                super.processPage(new PageTokens.Replayed(page));
            } finally {
                replay = null;
            }
        }

        // True for the stand-in operator that replays the page's recorded content in place
        public boolean replays(Operator operator) {
            return replay != null && PageTokens.REPLAY.equals(operator.getName());
        }

        private void replayPage() throws IOException {
            Object[] tokens = replay;
            replay = null;
            List<COSBase> arguments = new ArrayList<>();
            for (Object token : tokens) {
                if (token instanceof Operator operator) {
                    processOperator(operator, arguments);
                    arguments.clear();
                } else {
                    arguments.add((COSBase) token);
                }
            }
        }

        public boolean leftOut() {
            return left;
        }

        protected boolean inPattern() {
            return patterns > 0;
        }

        @Override
        protected Paint getPaint(PDColor color) throws IOException {
            if (!(color.getColorSpace() instanceof PDPattern)) {
                return super.getPaint(color);
            }
            patterns++;
            try {
                return super.getPaint(color);
            } finally {
                patterns--;
            }
        }

        @Override
        protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
            if (replays(operator)) {
                replayPage();
                return;
            }
            if (!budget.run(operator)) {
                left = true;
                return;
            }
            if ("gs".equals(operator.getName())) {
                super.processOperator(operator, operands);
                fixOverprintDefault(operands);
                return;
            }
            if (!PAINTS.contains(operator.getName())) {
                super.processOperator(operator, operands);
                return;
            }
            try {
                super.processOperator(operator, operands);
            } catch (RuntimeException e) {
                getLinePath().reset();
                left = true;
            }
        }

        private void fixOverprintDefault(List<COSBase> operands) {
            try {
                if (operands != null && !operands.isEmpty() && operands.get(0) instanceof COSName name
                        && getResources() != null) {
                    PDExtendedGraphicsState ext = getResources().getExtGState(name);
                    if (ext != null) {
                        Overprint.fixDefault(getGraphicsState(), ext.getCOSObject());
                    }
                }
            } catch (RuntimeException e) {
                // keep the state PDFBox applied
            }
        }

        // PageDrawer's hidden-OCG check is private; inside any /OC sequence the
        // overprint overrides fall back to PageDrawer so hidden content stays hidden.
        @Override
        public void beginMarkedContentSequence(COSName tag, COSDictionary properties) {
            markedStack.push(COSName.OC.equals(tag));
            super.beginMarkedContentSequence(tag, properties);
        }

        @Override
        public void endMarkedContentSequence() {
            if (!markedStack.isEmpty()) {
                markedStack.pop();
            }
            super.endMarkedContentSequence();
        }

        private boolean inOptionalContent() {
            return markedStack.contains(Boolean.TRUE);
        }

        @Override
        public void fillPath(int windingRule) throws IOException {
            Composite overprint = inOptionalContent() ? null : Overprint.composite(getGraphicsState(), false);
            if (overprint == null) {
                super.fillPath(windingRule);
                return;
            }
            Graphics2D graphics = getGraphics();
            graphics.setComposite(overprint);
            setClip();
            getLinePath().setWindingRule(windingRule);
            Rectangle2D bounds = getLinePath().getBounds2D();
            boolean noAntiAlias = isRectangular(getLinePath()) && bounds.getWidth() > 1 && bounds.getHeight() > 1;
            Object hint = null;
            if (noAntiAlias) {
                hint = graphics.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
                graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
            }
            if (!getLinePath().getPathIterator(null).isDone()) {
                graphics.setPaint(getNonStrokingPaint());
                graphics.fill(getLinePath());
            }
            getLinePath().reset();
            if (noAntiAlias) {
                graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, hint);
            }
        }

        @Override
        public void strokePath() throws IOException {
            PDGraphicsState state = getGraphicsState();
            Composite overprint = inOptionalContent() || state.getSoftMask() != null ? null
                    : Overprint.composite(state, true);
            if (overprint == null) {
                super.strokePath();
                return;
            }
            {
                Graphics2D graphics = getGraphics();
                graphics.setComposite(overprint);
                graphics.setPaint(getPaint(state.getStrokingColor()));
                graphics.setStroke(overprintStroke());
                setClip();
                graphics.draw(getLinePath());
            }
            getLinePath().reset();
        }

        private static boolean isRectangular(GeneralPath path) {
            PathIterator iter = path.getPathIterator(null);
            double[] coords = new double[6];
            int count = 0;
            int[] xs = new int[4];
            int[] ys = new int[4];
            while (!iter.isDone()) {
                int seg = iter.currentSegment(coords);
                if (seg == PathIterator.SEG_CUBICTO || seg == PathIterator.SEG_QUADTO) {
                    return false;
                }
                if (seg == PathIterator.SEG_MOVETO || seg == PathIterator.SEG_LINETO) {
                    if (count >= 4 || seg == PathIterator.SEG_MOVETO && count > 0) {
                        return false;
                    }
                    xs[count] = (int) Math.floor(coords[0]);
                    ys[count] = (int) Math.floor(coords[1]);
                    count++;
                }
                iter.next();
            }
            return count == 4
                    && (xs[0] == xs[1] || xs[0] == xs[2] || ys[0] == ys[1] || ys[0] == ys[3]);
        }

        // Mirrors PageDrawer's stroke (line width, dash clamps, all-zero dash) for overprint strokes.
        private java.awt.Stroke overprintStroke() {
            PDGraphicsState state = getGraphicsState();
            float lineWidth = transformWidth(state.getLineWidth());
            if (lineWidth < 0.25) {
                lineWidth = 0.25f;
            }
            PDLineDashPattern dashPattern = state.getLineDashPattern();
            float[] rawDash = dashPattern.getDashArray();
            boolean allZero = rawDash.length > 0;
            for (float v : rawDash) {
                if (v != 0) {
                    allZero = false;
                    break;
                }
            }
            if (allZero) {
                return s -> new java.awt.geom.Area();
            }
            float[] dashArray = null;
            if (rawDash.length > 0) {
                boolean bad = false;
                for (float v : rawDash) {
                    if (Float.isInfinite(v) || Float.isNaN(v)) {
                        bad = true;
                        break;
                    }
                }
                if (!bad) {
                    float scaleX = Math.abs(new Matrix(getGraphics().getTransform()).getScalingFactorX());
                    dashArray = new float[rawDash.length];
                    for (int i = 0; i < rawDash.length; i++) {
                        float w = transformWidth(rawDash[i]);
                        dashArray[i] = Math.max(w, scaleX < 0.5f ? 0.2f : 0.062f);
                    }
                }
            }
            float phase = Math.min(transformWidth(dashPattern.getPhase()), Short.MAX_VALUE);
            int cap = Math.min(2, Math.max(0, state.getLineCap()));
            int join = Math.min(2, Math.max(0, state.getLineJoin()));
            float miter = state.getMiterLimit() < 1 ? 10 : state.getMiterLimit();
            return new BasicStroke(lineWidth, cap, join, miter, dashArray, phase);
        }

        @Override
        public void showForm(PDFormXObject form) throws IOException {
            if (budget.form()) {
                super.showForm(form);
            } else {
                left = true;
            }
        }

        @Override
        public void showTransparencyGroup(PDTransparencyGroup form) throws IOException {
            if (budget.form()) {
                super.showTransparencyGroup(form);
            } else {
                left = true;
            }
        }

        @Override
        public void drawImage(PDImage pdImage) throws IOException {
            if (pdImage instanceof PDImageXObject x && !StrictFilters.decodable(x.getCOSObject())) {
                return;
            }
            PDImage fitted = ImageBudget.fitted(pdImage);
            if (fitted != null) {
                super.drawImage(fitted);
            } else {
                left = true;
            }
        }

        @Override
        public void showAnnotation(PDAnnotation annotation) throws IOException {
            if (++annotations <= MAX_ANNOTATIONS) {
                super.showAnnotation(annotation);
            } else {
                left = true;
            }
        }

        @Override
        protected void showFontGlyph(Matrix textRenderingMatrix, PDFont font, int code, Vector displacement)
                throws IOException {
            Shape substitute = substitute(font, code, displacement);
            if (substitute == null) {
                if (!drawOverprintGlyph(textRenderingMatrix, font, code, displacement)) {
                    super.showFontGlyph(textRenderingMatrix, font, code, displacement);
                }
                return;
            }
            Graphics2D graphics = getGraphics();
            setClip();
            Composite overprint = Overprint.composite(getGraphicsState(), false);
            graphics.setComposite(overprint != null ? overprint : getGraphicsState().getNonStrokingJavaComposite());
            graphics.setPaint(getNonStrokingPaint());
            graphics.fill(textRenderingMatrix.createAffineTransform().createTransformedShape(substitute));
        }

        // PageDrawer's glyph painting is private, so overprint glyphs (text clip modes excepted)
        // are painted here from the same normalized outline and width stretch it uses.
        private boolean drawOverprintGlyph(Matrix textRenderingMatrix, PDFont font, int code, Vector displacement)
                throws IOException {
            PDGraphicsState state = getGraphicsState();
            if (inOptionalContent()) {
                return false;
            }
            Composite fillOver = Overprint.composite(state, false);
            Composite strokeOver = state.getSoftMask() == null ? Overprint.composite(state, true) : null;
            RenderingMode mode = state.getTextState().getRenderingMode();
            if ((fillOver == null && strokeOver == null) || mode.isClip()
                    || (state.getSoftMask() != null && mode.isStroke())
                    || !(font instanceof PDVectorFont vector)) {
                return false;
            }
            GeneralPath path;
            try {
                if (!vector.hasGlyph(code)) {
                    return false;
                }
                path = vector.getNormalizedPath(code);
            } catch (IOException | RuntimeException e) {
                return false;
            }
            if (path == null) {
                return true;
            }
            AffineTransform at = textRenderingMatrix.createAffineTransform();
            at.concatenate(font.getFontMatrix().createAffineTransform());
            if (!font.isEmbedded() && !font.isVertical() && !font.isStandard14() && font.hasExplicitWidth(code)) {
                float fontWidth = font.getWidthFromFont(code);
                if (displacement.getX() > 0 && fontWidth > 0
                        && Math.abs(fontWidth - displacement.getX() * 1000) > 0.0001) {
                    at.scale(displacement.getX() * 1000 / fontWidth, 1);
                }
            }
            Shape glyph = at.createTransformedShape(path);
            Graphics2D graphics = getGraphics();
            if (mode.isFill()) {
                graphics.setComposite(fillOver != null ? fillOver : state.getNonStrokingJavaComposite());
                graphics.setPaint(getNonStrokingPaint());
                setClip();
                graphics.fill(glyph);
            }
            if (mode.isStroke()) {
                graphics.setComposite(strokeOver != null ? strokeOver : state.getStrokingJavaComposite());
                graphics.setPaint(getPaint(state.getStrokingColor()));
                graphics.setStroke(overprintStroke());
                setClip();
                graphics.draw(glyph);
            }
            return true;
        }

        private Shape substitute(PDFont font, int code, Vector displacement) {
            if (!(font instanceof PDType1Font type1) || font.isEmbedded()
                    || !getGraphicsState().getTextState().getRenderingMode().isFill()
                    || getGraphicsState().getTextState().getRenderingMode().isClip()) {
                return null;
            }
            if (builtIn.size() >= MAX_FONTS && !builtIn.containsKey(font.getCOSObject())) {
                return null;
            }
            String[] encoding = builtIn.computeIfAbsent(font.getCOSObject(), k -> {
                String[] found = ownProgram(type1) ? null : BuiltInEncodings.of(font);
                return found == null ? NONE : found;
            });
            String text = code >= 0 && code < encoding.length ? encoding[code] : null;
            return text == null ? null : SubstituteGlyphs.outline(font, text, displacement.getX());
        }

        private static boolean ownProgram(PDType1Font font) {
            FontBoxFont program = font.getFontBoxFont();
            try {
                return program != null && FontNames.stripSubset(font.getName()).equalsIgnoreCase(program.getName());
            } catch (IOException e) {
                return false;
            }
        }

        @Override
        protected void showType3Glyph(Matrix textRenderingMatrix, PDType3Font font, int code, Vector displacement)
                throws IOException {
            if (type3 >= MAX_TYPE3_DEPTH) {
                left = true;
                return;
            }
            type3++;
            try {
                super.showType3Glyph(textRenderingMatrix, font, code, displacement);
            } finally {
                type3--;
            }
        }
    }
}
