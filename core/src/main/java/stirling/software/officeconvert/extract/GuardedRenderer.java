package stirling.software.officeconvert.extract;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.GeneralPath;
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
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.font.PDVectorFont;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.PDLineDashPattern;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;
import org.apache.pdfbox.pdmodel.graphics.state.PDGraphicsState;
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

        private static final Color ERASED = new Color(0, 0, 0, 0);

        private final OperatorBudget budget;
        private int annotations;
        private int type3;
        private int patterns;
        // >0 while painting a knockout transparency group on a plain group surface:
        // each element first erases earlier group content inside its shape, then paints
        // over the group's initial backdrop (ISO 32000-1 11.4.8). PDFBox 3.0.8 parses
        // /K (PDTransparencyGroupAttributes.isKnockout) but never reads it, so without
        // this elements accumulate instead of knocking out.
        private int knockout;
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
        protected void processTransparencyGroup(PDTransparencyGroup group) throws IOException {
            int saved = knockout;
            knockout = knockingOut(group) ? 1 : 0;
            try {
                super.processTransparencyGroup(group);
            } finally {
                knockout = saved;
            }
        }

        // Knockout compositing needs a plain group surface we can erase into. A non-isolated
        // group whose elements use blend modes renders through PDFBox's GroupGraphics (backdrop
        // copy + separate alpha surface, both package-private), so those groups keep PDFBox's
        // accumulating behaviour for now.
        private boolean knockingOut(PDTransparencyGroup group) {
            return group.getGroup() != null
                    && group.getGroup().isKnockout()
                    && !getGraphics().getClass().getName().endsWith("GroupGraphics");
        }

        @Override
        public void fillPath(int windingRule) throws IOException {
            if (knockout > 0) {
                GeneralPath shape = (GeneralPath) getLinePath().clone();
                shape.setWindingRule(windingRule);
                erase(shape);
            }
            super.fillPath(windingRule);
        }

        @Override
        public void strokePath() throws IOException {
            if (knockout > 0) {
                Stroke stroke = knockoutStroke();
                if (stroke != null) {
                    eraseStroke(getLinePath(), stroke);
                }
            }
            super.strokePath();
        }

        @Override
        public void shadingFill(COSName shadingName) throws IOException {
            if (knockout > 0) {
                PDShading shading = getResources() == null ? null : getResources().getShading(shadingName);
                if (shading != null) {
                    Area area = new Area(getGraphicsState().getCurrentClippingPath());
                    PDRectangle bbox = shading.getBBox();
                    if (bbox != null) {
                        area.intersect(new Area(
                                bbox.transform(getGraphicsState().getCurrentTransformationMatrix())));
                    }
                    erase(area);
                }
            }
            super.shadingFill(shadingName);
        }

        // Erase earlier group content inside the element shape back to the initial backdrop.
        // Isolated groups start transparent and non-isolated Normal groups render on a
        // transparent surface that is composited over the backdrop afterwards, so erasing to
        // transparent matches the initial backdrop in both cases. Anti-aliased edges erase
        // partially, approximating the spec's shape-weighted average.
        private void erase(Shape shape) {
            Graphics2D graphics = getGraphics();
            Composite composite = graphics.getComposite();
            Paint paint = graphics.getPaint();
            Shape clip = graphics.getClip();
            try {
                setClip();
                graphics.setComposite(AlphaComposite.Src);
                graphics.setPaint(ERASED);
                graphics.fill(shape);
            } finally {
                graphics.setComposite(composite);
                graphics.setPaint(paint);
                graphics.setClip(clip);
            }
        }

        private void eraseStroke(Shape path, Stroke stroke) {
            Graphics2D graphics = getGraphics();
            Composite composite = graphics.getComposite();
            Paint paint = graphics.getPaint();
            Stroke current = graphics.getStroke();
            Shape clip = graphics.getClip();
            try {
                setClip();
                graphics.setComposite(AlphaComposite.Src);
                graphics.setPaint(ERASED);
                graphics.setStroke(stroke);
                graphics.draw(path);
            } finally {
                graphics.setComposite(composite);
                graphics.setPaint(paint);
                graphics.setStroke(current);
                graphics.setClip(clip);
            }
        }

        // Mirrors PageDrawer's private stroke construction (transformed width and dash).
        private Stroke knockoutStroke() {
            PDGraphicsState state = getGraphicsState();
            float lineWidth = Math.max(0.25f, transformWidth(state.getLineWidth()));
            PDLineDashPattern dash = state.getLineDashPattern();
            float[] dashArray = dash.getDashArray();
            if (dashArray.length == 0) {
                return new BasicStroke(lineWidth);
            }
            boolean allZero = true;
            for (int i = 0; i < dashArray.length; i++) {
                dashArray[i] = transformWidth(dashArray[i]);
                if (dashArray[i] != 0) {
                    allZero = false;
                }
            }
            if (allZero) {
                return null;
            }
            int cap = Math.min(2, Math.max(0, state.getLineCap()));
            int join = Math.min(2, Math.max(0, state.getLineJoin()));
            float miter = Math.max(1f, state.getMiterLimit());
            float phase = Math.min(transformWidth(dash.getPhase()), Short.MAX_VALUE);
            return new BasicStroke(lineWidth, cap, join, miter, dashArray, phase);
        }


        @Override
        public void drawImage(PDImage pdImage) throws IOException {
            if (pdImage instanceof PDImageXObject x && !StrictFilters.decodable(x.getCOSObject())) {
                return;
            }
            PDImage fitted = ImageBudget.fitted(pdImage);
            if (fitted != null) {
                // An image with only SMask alpha has shape == alpha, so accumulating paint
                // already matches the knockout formula; erasure is only needed when a
                // constant alpha below 1 makes the element shape exceed its alpha.
                if (knockout > 0 && getGraphicsState().getNonStrokeAlphaConstant() < 1.0) {
                    AffineTransform at = getGraphicsState()
                            .getCurrentTransformationMatrix()
                            .createAffineTransform();
                    erase(at.createTransformedShape(new Rectangle2D.Float(0, 0, 1, 1)));
                }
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
                if (knockout > 0) {
                    eraseGlyph(textRenderingMatrix, font, code);
                }
                super.showFontGlyph(textRenderingMatrix, font, code, displacement);
                return;
            }
            Shape glyph = textRenderingMatrix.createAffineTransform().createTransformedShape(substitute);
            if (knockout > 0) {
                erase(glyph);
            }
            Graphics2D graphics = getGraphics();
            setClip();
            graphics.setComposite(getGraphicsState().getNonStrokingJavaComposite());
            graphics.setPaint(getNonStrokingPaint());
            graphics.fill(glyph);
        }

        private void eraseGlyph(Matrix textRenderingMatrix, PDFont font, int code) {
            Shape glyph = glyphShape(textRenderingMatrix, font, code);
            if (glyph == null) {
                return;
            }
            var mode = getGraphicsState().getTextState().getRenderingMode();
            if (mode.isFill()) {
                erase(glyph);
            } else if (mode.isStroke()) {
                Stroke stroke = knockoutStroke();
                if (stroke != null) {
                    erase(stroke.createStrokedShape(glyph));
                }
            }
        }

        private Shape glyphShape(Matrix textRenderingMatrix, PDFont font, int code) {
            if (!(font instanceof PDVectorFont vectorFont)) {
                return null;
            }
            try {
                GeneralPath path = vectorFont.getPath(code);
                if (path == null) {
                    return null;
                }
                AffineTransform at = textRenderingMatrix.createAffineTransform();
                at.concatenate(font.getFontMatrix().createAffineTransform());
                return at.createTransformedShape(path);
            } catch (IOException | RuntimeException e) {
                return null;
            }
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
            // A Type3 glyph paints as one element; its charproc operations accumulate
            // among themselves instead of knocking each other out.
            int saved = knockout;
            knockout = 0;
            try {
                super.showType3Glyph(textRenderingMatrix, font, code, displacement);
            } finally {
                knockout = saved;
                type3--;
            }
        }
    }
}
