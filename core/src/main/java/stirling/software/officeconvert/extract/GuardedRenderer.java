package stirling.software.officeconvert.extract;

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
import java.awt.image.WritableRaster;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.lang.reflect.Field;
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
import org.apache.pdfbox.pdmodel.common.function.PDFunction;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.PDSoftMask;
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
        private int annotations;
        private int type3;
        private int patterns;
        private boolean left;
        private final Map<COSDictionary, String[]> builtIn = new HashMap<>();
        private final PageTokens pageTokens;
        private Object[] replay;
        // While a fill/stroke inside a tiling pattern is being painted, the soft mask to
        // re-wrap with flipped mask rows (see wrapCorrected). Null disables it.
        private PDSoftMask wrappingMask;
        private boolean correcting;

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
                Paint paint = super.getPaint(color);
                return wrapCorrected(paint);
            }
            patterns++;
            try {
                Paint paint = super.getPaint(color);
                return wrapCorrected(paint);
            } finally {
                patterns--;
            }
        }

        // A soft mask applied inside a tiling pattern is sampled by PDFBox from a gray
        // image that adjustImage flipped for page-device coordinates, but the paint is
        // consumed by the tile scratch raster (whose rows run the other way), so a
        // gradient mask comes out inverted and the backdrop bleeds through (the
        // PDFBOX-6232 pattern: tiling pattern, luminosity mask driven by a shading
        // gradient). Re-wrap the parent paint sampling the mask rows flipped, and clear
        // the graphics-state mask so PDFBox does not wrap it a second time;
        // fillPath/strokePath restore it after painting.
        private Paint wrapCorrected(Paint parent) throws IOException {
            if (correcting || wrappingMask == null || parent == null) {
                return parent;
            }
            PDSoftMask mask = getGraphicsState().getSoftMask();
            if (mask == null || mask.getGroup() == null) {
                return parent;
            }
            correcting = true;
            Paint soft;
            try {
                soft = getNonStrokingPaint();
            } finally {
                correcting = false;
            }
            if (soft == null || !"org.apache.pdfbox.rendering.SoftMask".equals(soft.getClass().getName())) {
                return parent;
            }
            BufferedImage gray = softMaskField(soft, "mask", BufferedImage.class);
            Integer bc = softMaskField(soft, "bc", Integer.class);
            Rectangle2D bounds = softMaskField(soft, "bboxDevice", Rectangle2D.class);
            if (gray == null || bc == null || bounds == null) {
                return parent;
            }
            int[] origin = {(int) bounds.getX(), (int) bounds.getY()};
            PDFunction transfer = mask.getTransferFunction();
            if (transfer instanceof org.apache.pdfbox.pdmodel.common.function.PDFunctionTypeIdentity) {
                transfer = null;
            }
            getGraphicsState().setSoftMask(null);
            return new CorrectedSoftMask(parent, gray, origin[0], origin[1], bc, transfer);
        }

        private static <T> T softMaskField(Object softMask, String name, Class<T> type) {
            try {
                Field field = softMask.getClass().getDeclaredField(name);
                field.setAccessible(true);
                Object value = field.get(softMask);
                return type.isInstance(value) ? type.cast(value) : null;
            } catch (ReflectiveOperationException | RuntimeException e) {
                return null;
            }
        }

        private PDSoftMask beginMaskWrap() {
            if (!inPattern()) {
                return null;
            }
            PDSoftMask mask = getGraphicsState().getSoftMask();
            if (mask == null) {
                return null;
            }
            wrappingMask = mask;
            return mask;
        }

        private void endMaskWrap(PDSoftMask saved) {
            if (saved != null) {
                getGraphicsState().setSoftMask(saved);
                wrappingMask = null;
            }
        }

        @Override
        public void fillPath(int windingRule) throws IOException {
            PDSoftMask saved = beginMaskWrap();
            try {
                super.fillPath(windingRule);
            } finally {
                endMaskWrap(saved);
            }
        }

        @Override
        public void strokePath() throws IOException {
            PDSoftMask saved = beginMaskWrap();
            try {
                super.strokePath();
            } finally {
                endMaskWrap(saved);
            }
        }

        // SoftMask paint with the mask origin in the consuming device's coordinates,
        // mirroring PDFBox's SoftMask alpha multiplication and transfer handling.
        private static final class CorrectedSoftMask implements Paint {

            private static final ColorModel ARGB_COLOR_MODEL =
                    new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).getColorModel();

            private final Paint paint;
            private final BufferedImage mask;
            private final int originX;
            private final int originY;
            private final int bc;
            private final PDFunction transferFunction;

            CorrectedSoftMask(Paint paint, BufferedImage mask, int originX, int originY, int bc,
                              PDFunction transferFunction) {
                this.paint = paint;
                this.mask = mask;
                this.originX = originX;
                this.originY = originY;
                this.bc = bc;
                this.transferFunction = transferFunction;
            }

            @Override
            public PaintContext createContext(ColorModel cm, Rectangle deviceBounds,
                                              Rectangle2D userBounds, AffineTransform xform,
                                              RenderingHints hints) {
                return new Context(paint.createContext(cm, deviceBounds, userBounds, xform, hints));
            }

            @Override
            public int getTransparency() {
                return TRANSLUCENT;
            }

            private final class Context implements PaintContext {

                private final PaintContext context;

                Context(PaintContext context) {
                    this.context = context;
                }

                @Override
                public ColorModel getColorModel() {
                    return ARGB_COLOR_MODEL;
                }

                @Override
                public Raster getRaster(int x1, int y1, int w, int h) {
                    Raster contextRaster = context.getRaster(x1, y1, w, h);
                    ColorModel contextRasterColorModel = context.getColorModel();
                    float[] input = null;
                    Float[] map = null;
                    if (transferFunction != null) {
                        map = new Float[256];
                        input = new float[1];
                    }
                    WritableRaster outputRaster = getColorModel().createCompatibleWritableRaster(w, h);
                    int mx = x1 - originX;
                    int my = y1 - originY;
                    int[] gray = new int[4];
                    Object pixelInput = null;
                    int[] pixelOutput = new int[4];
                    WritableRaster maskRaster = mask.getRaster();
                    for (int y = 0; y < h; y++) {
                        for (int x = 0; x < w; x++) {
                            pixelInput = contextRaster.getDataElements(x, y, pixelInput);
                            pixelOutput[0] = contextRasterColorModel.getRed(pixelInput);
                            pixelOutput[1] = contextRasterColorModel.getGreen(pixelInput);
                            pixelOutput[2] = contextRasterColorModel.getBlue(pixelInput);
                            pixelOutput[3] = contextRasterColorModel.getAlpha(pixelInput);
                            int row = maskRaster.getHeight() - 1 - (my + y);
                            if (mx + x >= 0 && row >= 0
                                    && mx + x < maskRaster.getWidth() && row < maskRaster.getHeight()) {
                                maskRaster.getPixel(mx + x, row, gray);
                                int g = gray[0];
                                if (transferFunction != null) {
                                    try {
                                        if (map[g] != null) {
                                            pixelOutput[3] = Math.round(pixelOutput[3] * map[g]);
                                        } else {
                                            input[0] = g / 255f;
                                            float f = transferFunction.eval(input)[0];
                                            map[g] = f;
                                            pixelOutput[3] = Math.round(pixelOutput[3] * f);
                                        }
                                    } catch (IOException e) {
                                        pixelOutput[3] = Math.round(pixelOutput[3] * (bc / 255f));
                                    }
                                } else {
                                    pixelOutput[3] = Math.round(pixelOutput[3] * (g / 255f));
                                }
                            } else {
                                pixelOutput[3] = Math.round(pixelOutput[3] * (bc / 255f));
                            }
                            outputRaster.setPixel(x, y, pixelOutput);
                        }
                    }
                    return outputRaster;
                }

                @Override
                public void dispose() {
                    context.dispose();
                }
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
