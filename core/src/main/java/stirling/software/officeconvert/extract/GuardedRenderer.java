package stirling.software.officeconvert.extract;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.Rectangle;
import java.awt.Shape;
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
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDTilingPattern;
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

    public static final int MAX_PATTERN_DEPTH = 8;

    // Sequential stamps of one form per page draw, as in the collectors (StreamRunner).
    public static final int MAX_FORM_REPEATS = 100;

    // Total tile work per page draw: rasterized tile pixels plus repeated cells.
    public static final long MAX_TILE_WORK = 100_000_000L;

    // PDFBox's own tile edge cap (pdfbox.rendering.tilingpaint.maxedge).
    static final double MAX_TILE_EDGE = 3000;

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

    // Work one pattern fill asks the rasterizer for: the pixels of the tile cell it
    // rasterizes once (clamped as PDFBox clamps it) plus the cells it repeats the
    // cell over the clipped area. A step far below a device pixel repeats without
    // bound; a step far above the page rasterizes a clamped 3000x3000 cell per fill.
    static long tileCharge(double deviceStepW, double deviceStepH, double clipPixels) {
        if (!Double.isFinite(deviceStepW) || !Double.isFinite(deviceStepH) || deviceStepW <= 0
                || deviceStepH <= 0) {
            return Long.MAX_VALUE;
        }
        double area = deviceStepW * deviceStepH;
        double tileW = deviceStepW;
        double tileH = deviceStepH;
        if (area > MAX_TILE_EDGE * MAX_TILE_EDGE) {
            tileW = Math.min(deviceStepW, MAX_TILE_EDGE);
            tileH = Math.min(deviceStepH, MAX_TILE_EDGE);
        }
        long tilePixels = Math.max(1, (long) Math.ceil(tileW)) * Math.max(1, (long) Math.ceil(tileH));
        double cells = clipPixels > 0 && Double.isFinite(clipPixels) ? clipPixels / area : tilePixels;
        long repeated = cells >= (double) Long.MAX_VALUE ? Long.MAX_VALUE
                : Math.max(1, (long) Math.ceil(cells));
        return tilePixels >= Long.MAX_VALUE - repeated ? Long.MAX_VALUE : tilePixels + repeated;
    }

    public static class Drawer extends PageDrawer {

        private static final String[] NONE = new String[0];

        private static final int MAX_FONTS = 256;

        private static final Set<String> PAINTS = Set.of("sh", "f", "F", "f*", "B", "B*", "b", "b*", "S", "s");

        private final OperatorBudget budget;
        private int annotations;
        private int type3;
        private int patterns;
        private long tileWork;
        private boolean left;
        private final Map<COSDictionary, Integer> formRepeats = new HashMap<>();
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
            if (patterns >= MAX_PATTERN_DEPTH || !chargeTiling(color)) {
                // A tiling pattern that fills with itself recurses through the tile
                // painter; one whose cells overrun the tile budget repeats without
                // bound. Paint the deepest or costliest tiles flat (transparent).
                left = true;
                return new Color(0, 0, 0, 0);
            }
            patterns++;
            try {
                return super.getPaint(color);
            } finally {
                patterns--;
            }
        }

        private boolean chargeTiling(PDColor color) {
            try {
                if (!(((PDPattern) color.getColorSpace()).getPattern(color) instanceof PDTilingPattern tiling)) {
                    return true;
                }
                PDRectangle bbox = tiling.getBBox();
                if (bbox == null || !(bbox.getWidth() > 0) || !(bbox.getHeight() > 0)) {
                    return false;
                }
                float xStep = tiling.getXStep() == 0 ? bbox.getWidth() : tiling.getXStep();
                float yStep = tiling.getYStep() == 0 ? bbox.getHeight() : tiling.getYStep();
                Matrix matrix = Matrix.concatenate(getInitialMatrix(), tiling.getMatrix());
                double deviceW = Math.abs((double) xStep * matrix.getScalingFactorX());
                double deviceH = Math.abs((double) yStep * matrix.getScalingFactorY());
                long charge = tileCharge(deviceW, deviceH, clipPixels());
                if (charge == Long.MAX_VALUE || tileWork > MAX_TILE_WORK - charge) {
                    return false;
                }
                tileWork += charge;
                return true;
            } catch (IOException | RuntimeException e) {
                return true;
            }
        }

        private double clipPixels() {
            Rectangle clip = getGraphics().getClipBounds();
            return clip == null || clip.width <= 0 || clip.height <= 0 ? 0
                    : (double) clip.width * clip.height;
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
            if (budget.form() && formRepeat(form.getCOSObject())) {
                super.showForm(form);
            } else {
                left = true;
            }
        }

        @Override
        public void showTransparencyGroup(PDTransparencyGroup form) throws IOException {
            if (budget.form() && formRepeat(form.getCOSObject())) {
                super.showTransparencyGroup(form);
            } else {
                left = true;
            }
        }

        // One form stamped over and over (itself included, nested or fanned out)
        // draws without bound under the total-forms budget alone; cap its repeats
        // per page draw, as the collectors do, and leave the excess stamps out.
        private boolean formRepeat(COSDictionary form) {
            return form == null || formRepeats.merge(form, 1, Integer::sum) <= MAX_FORM_REPEATS;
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
