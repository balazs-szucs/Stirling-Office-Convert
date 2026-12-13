package stirling.software.officeconvert.extract;

import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.PaintContext;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.TexturePaint;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Arrays;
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
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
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

        private static final int MAX_TILE_IMAGES = 64;

        private static final long MAX_TILE_PIXELS = 8_000_000L;

        private static final long MAX_ONE_TILE_PIXELS = 4_000_000L;

        private final OperatorBudget budget;
        private int annotations;
        private int type3;
        private int patterns;
        private boolean left;
        private final Map<COSDictionary, String[]> builtIn = new HashMap<>();
        private final Map<TileKey, BufferedImage> tileImages = new HashMap<>();
        private long tilePixels;
        int tileHits;
        int tileMisses;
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

        // PDFBox keys its tile cache on the PDColor instance, so an uncoloured pattern whose
        // colour is set again before every fill is re-rasterised for every fill, and its weak
        // entries vanish under GC pressure. Cache the rasterised tile image instead, keyed on
        // colour values, and rebuild the (cheap) paint per fill: the paint carries the pattern
        // anchoring for this invocation, which differs when only the translation differs.
        private record TileKey(COSBase pattern, COSBase resources, COSBase underlying, String components,
                               float a, float b, float c, float d, float deviceX, float deviceY,
                               long pixels) {
        }

        private record Tile(PDTilingPattern tiling, Matrix combined) {
        }

        @Override
        protected Paint getPaint(PDColor color) throws IOException {
            if (!(color.getColorSpace() instanceof PDPattern patternSpace)) {
                return super.getPaint(color);
            }
            Tile tile = tile(patternSpace, color);
            if (tile == null) {
                return paintUncached(color);
            }
            TileKey key = tileKey(tile, patternSpace, color);
            BufferedImage image = key == null ? null : tileImages.get(key);
            if (image != null) {
                tileHits++;
                return new CachedTilePaint(image, tile.tiling(), tile.combined());
            }
            tileMisses++;
            Paint paint = paintUncached(color);
            if (key != null) {
                cacheTile(key, paint);
            }
            return paint;
        }

        private Paint paintUncached(PDColor color) throws IOException {
            patterns++;
            try {
                return super.getPaint(color);
            } finally {
                patterns--;
            }
        }

        private Tile tile(PDPattern patternSpace, PDColor color) {
            try {
                if (!(patternSpace.getPattern(color) instanceof PDTilingPattern tiling)
                        || getGraphics() == null || getInitialMatrix() == null) {
                    return null;
                }
                return new Tile(tiling, Matrix.concatenate(getInitialMatrix(), tiling.getMatrix()));
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }

        private TileKey tileKey(Tile tile, PDPattern patternSpace, PDColor color) {
            try {
                PDTilingPattern tiling = tile.tiling();
                boolean uncoloured = tiling.getPaintType() != PDTilingPattern.PAINT_COLORED;
                COSBase underlying = null;
                String components = "";
                if (uncoloured) {
                    PDColorSpace space = patternSpace.getUnderlyingColorSpace();
                    underlying = space == null ? null : space.getCOSObject();
                    components = Arrays.toString(color.getComponents());
                }
                // The raster depends on the pattern matrix through its linear part only:
                // scaling and rotation change the raster; translation is normalised away
                // when the tile is drawn, and is reapplied by the paint per fill.
                Matrix combined = tile.combined();
                AffineTransform device = getGraphics().getTransform();
                COSBase resources = tiling.getResources() == null && getResources() != null
                        ? getResources().getCOSObject() : null;
                double deviceX = Math.hypot(device.getScaleX(), device.getShearY());
                double deviceY = Math.hypot(device.getShearX(), device.getScaleY());
                long pixels = tilePixelEstimate(tiling, combined, deviceX, deviceY);
                return new TileKey(tiling.getCOSObject(), resources, underlying, components,
                        combined.getScaleX(), combined.getShearY(), combined.getShearX(),
                        combined.getScaleY(), (float) deviceX, (float) deviceY, pixels);
            } catch (RuntimeException e) {
                return null;
            }
        }

        private void cacheTile(TileKey key, Paint paint) {
            long pixels = key.pixels();
            if (pixels < 0 || pixels > MAX_ONE_TILE_PIXELS || tilePixels + pixels > MAX_TILE_PIXELS
                    || tileImages.size() >= MAX_TILE_IMAGES) {
                return;
            }
            BufferedImage image = tileImageOf(paint);
            if (image != null) {
                tileImages.put(key, image);
                tilePixels += pixels;
            }
        }

        private static BufferedImage tileImageOf(Paint paint) {
            if (paint instanceof TexturePaint texture) {
                return texture.getImage();
            }
            try {
                java.lang.reflect.Field field = paint.getClass().getDeclaredField("paint");
                field.setAccessible(true);
                return field.get(paint) instanceof TexturePaint texture ? texture.getImage() : null;
            } catch (ReflectiveOperationException | RuntimeException e) {
                return null;
            }
        }

        // Mirrors the raster size PDFBox chooses: step (or the bounding box when the step
        // is zero) scaled by the pattern matrix and the device transform.
        private static long tilePixelEstimate(PDTilingPattern tiling, Matrix combined,
                                              double deviceX, double deviceY) {
            PDRectangle bbox = tiling.getBBox();
            if (bbox == null) {
                return -1;
            }
            double stepX = tiling.getXStep() == 0 ? bbox.getWidth() : Math.abs(tiling.getXStep());
            double stepY = tiling.getYStep() == 0 ? bbox.getHeight() : Math.abs(tiling.getYStep());
            double width = Math.ceil(stepX * Math.abs(combined.getScalingFactorX()) * deviceX);
            double height = Math.ceil(stepY * Math.abs(combined.getScalingFactorY()) * deviceY);
            double pixels = width * height;
            return !Double.isFinite(pixels) || pixels <= 0 ? -1 : (long) Math.ceil(pixels);
        }

        // Texture paint over a cached tile raster, anchored exactly as PDFBox anchors its
        // own tile paint for the current invocation (same anchor rectangle and context
        // transform); only the rasterisation is shared.
        private static final class CachedTilePaint extends TexturePaint {

            private static final int MAX_EDGE = maxEdge();

            private final Matrix patternMatrix;

            CachedTilePaint(BufferedImage image, PDTilingPattern tiling, Matrix patternMatrix)
                    throws IOException {
                super(image, anchor(tiling, patternMatrix));
                this.patternMatrix = patternMatrix.clone();
            }

            @Override
            public PaintContext createContext(ColorModel cm,
                                                       Rectangle deviceBounds,
                                                       Rectangle2D userBounds,
                                                       AffineTransform xform,
                                                       RenderingHints hints) {
                AffineTransform combined = (AffineTransform) xform.clone();
                AffineTransform noScale = patternMatrix.createAffineTransform();
                // Float division, as in PDFBox: the last-bit difference against a double
                // reciprocal flips anti-aliased edge pixels under rotated pattern matrices.
                noScale.scale(1 / patternMatrix.getScalingFactorX(),
                        1 / patternMatrix.getScalingFactorY());
                combined.concatenate(noScale);
                return super.createContext(cm, deviceBounds, userBounds, combined, hints);
            }

            private static int maxEdge() {
                try {
                    return Integer.parseInt(System.getProperty(
                            "pdfbox.rendering.tilingpaint.maxedge", "3000"));
                } catch (NumberFormatException e) {
                    return 3000;
                }
            }

            private static Rectangle2D anchor(PDTilingPattern tiling, Matrix combined)
                    throws IOException {
                PDRectangle bbox = tiling.getBBox();
                if (bbox == null) {
                    throw new IOException("Pattern /BBox is missing");
                }
                float xStep = tiling.getXStep();
                if (Float.compare(xStep, 0) == 0) {
                    xStep = bbox.getWidth();
                }
                float yStep = tiling.getYStep();
                if (Float.compare(yStep, 0) == 0) {
                    yStep = bbox.getHeight();
                }
                float xScale = combined.getScalingFactorX();
                float yScale = combined.getScalingFactorY();
                float width = xStep * xScale;
                float height = yStep * yScale;
                if (Math.abs(width * height) > MAX_EDGE * MAX_EDGE) {
                    width = Math.min(MAX_EDGE, Math.abs(width)) * Math.signum(width);
                    height = Math.min(MAX_EDGE, Math.abs(height)) * Math.signum(height);
                }
                return new Rectangle2D.Float(bbox.getLowerLeftX() * xScale,
                        bbox.getLowerLeftY() * yScale, width, height);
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
