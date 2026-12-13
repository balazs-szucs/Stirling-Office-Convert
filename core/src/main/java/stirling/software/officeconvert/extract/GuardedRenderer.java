package stirling.software.officeconvert.extract;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.PaintContext;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.Raster;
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
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDAbstractPattern;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDShadingPattern;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType2;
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

    private Drawer drawer;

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
        drawer = new Drawer(parameters, pass);
        return drawer;
    }

    int shadingPaintConstructions() {
        return drawer == null ? 0 : drawer.shadingPaintsBuilt;
    }

    int shadingContextConstructions() {
        return drawer == null ? 0 : drawer.shadingContextsBuilt;
    }

    public static class Drawer extends PageDrawer {

        private static final String[] NONE = new String[0];

        private static final int MAX_FONTS = 256;

        private static final Set<String> PAINTS = Set.of("sh", "f", "F", "f*", "B", "B*", "b", "b*", "S", "s");

        private static final int MAX_CACHED_PAINTS = 128;

        private static final int MAX_CACHED_CONTEXTS = 512;

        private final OperatorBudget budget;
        private int annotations;
        private int type3;
        private int patterns;
        private boolean left;
        private final Map<COSDictionary, String[]> builtIn = new HashMap<>();

        // Shading paints and their contexts depend only on the pattern
        // dictionary and the page initial matrix; the current transform and
        // device bounds are supplied again on every fill through the context.
        private final Map<PaintKey, Paint> shadingPaints = new HashMap<>();

        private final Map<ContextKey, PaintContext> shadingContexts = new HashMap<>();

        int shadingPaintsBuilt;

        int shadingContextsBuilt;

        private record MatrixParts(double m00, double m01, double m02, double m10, double m11,
                double m12) {}

        private record PaintKey(COSDictionary pattern, MatrixParts initial) {}

        private record ContextKey(COSDictionary shading, MatrixParts matrix, MatrixParts transform,
                int factor, ColorModel colorModel) {}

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
            if (!(color.getColorSpace() instanceof PDPattern patternSpace)) {
                return super.getPaint(color);
            }
            patterns++;
            try {
                Matrix initial = getInitialMatrix();
                PDAbstractPattern pattern = patternSpace.getPattern(color);
                if (!(pattern instanceof PDShadingPattern shadingPattern) || pattern.getCOSObject() == null
                        || initial == null) {
                    return super.getPaint(color);
                }
                PaintKey key = new PaintKey(pattern.getCOSObject(), matrixParts(initial));
                Paint cached = shadingPaints.get(key);
                if (cached != null) {
                    return cached;
                }
                PDShading shading = shadingPattern.getShading();
                Paint paint;
                if (shading == null) {
                    paint = new Color(0, 0, 0, 0);
                } else {
                    Matrix matrix = Matrix.concatenate(initial, shadingPattern.getMatrix());
                    paint = new CachedShadingPaint(shading.toPaint(matrix), shading, matrix);
                    shadingPaintsBuilt++;
                }
                if (shadingPaints.size() >= MAX_CACHED_PAINTS) {
                    shadingPaints.clear();
                }
                shadingPaints.put(key, paint);
                return paint;
            } finally {
                patterns--;
            }
        }

        private static MatrixParts matrixParts(Matrix matrix) {
            return new MatrixParts(matrix.getScaleX(), matrix.getShearX(), matrix.getTranslateX(),
                    matrix.getShearY(), matrix.getScaleY(), matrix.getTranslateY());
        }

        private static MatrixParts matrixParts(AffineTransform transform) {
            return new MatrixParts(transform.getScaleX(), transform.getShearX(), transform.getTranslateX(),
                    transform.getShearY(), transform.getScaleY(), transform.getTranslateY());
        }

        private final class CachedShadingPaint implements Paint {

            private final Paint delegate;
            private final PDShading shading;
            private final MatrixParts matrix;

            CachedShadingPaint(Paint delegate, PDShading shading, Matrix matrix) {
                this.delegate = delegate;
                this.shading = shading;
                this.matrix = matrixParts(matrix);
            }

            @Override
            public int getTransparency() {
                return delegate.getTransparency();
            }

            @Override
            public PaintContext createContext(ColorModel colorModel, Rectangle deviceBounds,
                    Rectangle2D userBounds, AffineTransform transform, RenderingHints hints) {
                if (!(shading instanceof PDShadingType2)) {
                    return delegate.createContext(colorModel, deviceBounds, userBounds, transform, hints);
                }
                // Axial and radial contexts use the device bounds only through
                // this factor when they build their colour table, so contexts
                // with the same factor render identically.
                double dist = Math.sqrt(Math.pow(deviceBounds.getMaxX() - deviceBounds.getMinX(), 2)
                        + Math.pow(deviceBounds.getMaxY() - deviceBounds.getMinY(), 2));
                ContextKey key = new ContextKey(shading.getCOSObject(), matrix,
                        matrixParts(transform), (int) Math.ceil(dist), colorModel);
                PaintContext context = shadingContexts.get(key);
                if (context == null) {
                    context = delegate.createContext(colorModel, deviceBounds, userBounds, transform, hints);
                    shadingContextsBuilt++;
                    if (shadingContexts.size() >= MAX_CACHED_CONTEXTS) {
                        shadingContexts.clear();
                    }
                    shadingContexts.put(key, context);
                }
                return new SharedContext(context);
            }
        }

        private static final class SharedContext implements PaintContext {

            private final PaintContext delegate;

            SharedContext(PaintContext delegate) {
                this.delegate = delegate;
            }

            @Override
            public void dispose() {
                // The underlying context is shared between fills.
            }

            @Override
            public ColorModel getColorModel() {
                return delegate.getColorModel();
            }

            @Override
            public Raster getRaster(int x, int y, int w, int h) {
                return delegate.getRaster(x, y, w, h);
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
                super.showFontGlyph(textRenderingMatrix, font, code, displacement);
                return;
            }
            Graphics2D graphics = getGraphics();
            setClip();
            graphics.setComposite(getGraphicsState().getNonStrokingJavaComposite());
            graphics.setPaint(getNonStrokingPaint());
            graphics.fill(textRenderingMatrix.createAffineTransform().createTransformedShape(substitute));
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
