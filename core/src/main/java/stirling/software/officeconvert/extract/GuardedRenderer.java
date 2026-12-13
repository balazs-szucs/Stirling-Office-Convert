package stirling.software.officeconvert.extract;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.PathIterator;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.fontbox.FontBoxFont;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceGray;
import org.apache.pdfbox.pdmodel.graphics.color.PDICCBased;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroupAttributes;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.PDGraphicsState;
import org.apache.pdfbox.pdmodel.graphics.state.PDSoftMask;
import org.apache.pdfbox.pdmodel.graphics.state.PDTextState;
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

        private static final int MAX_CACHED_MASKS = 16;

        private static final long MAX_CACHED_MASK_PIXELS = 32_000_000L;

        private static final Field GRAPHICS = graphicsField();

        private static Field graphicsField() {
            try {
                Field field = PageDrawer.class.getDeclaredField("graphics");
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException | RuntimeException e) {
                return null;
            }
        }

        private final OperatorBudget budget;
        private int annotations;
        private int type3;
        private int patterns;
        private boolean left;
        private final Map<COSDictionary, String[]> builtIn = new HashMap<>();
        private final PageTokens pageTokens;
        private Object[] replay;
        int softMaskRenders;
        int softMaskCacheHits;
        private int softMaskDepth;
        private boolean softMaskUncacheable;
        private final Map<SoftMaskKey, BufferedImage> softMasks = new LinkedHashMap<>(16, 0.75f, true);
        private long softMaskPixels;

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
            if (softMaskDepth > 0) {
                PDTransparencyGroupAttributes attributes = form.getGroup();
                if (attributes == null || !attributes.isIsolated()) {
                    softMaskUncacheable = true;
                }
            }
            if (budget.form()) {
                super.showTransparencyGroup(form);
            } else {
                left = true;
            }
        }

        protected boolean softMaskCacheEnabled() {
            return true;
        }

        @Override
        protected void processSoftMask(PDTransparencyGroup group) throws IOException {
            if (!softMaskCacheEnabled()) {
                softMaskRenders++;
                super.processSoftMask(group);
                return;
            }
            if (softMaskDepth > 0) {
                softMaskUncacheable = true;
                softMaskDepth++;
                try {
                    super.processSoftMask(group);
                } finally {
                    softMaskDepth--;
                }
                return;
            }
            Prepared prepared = prepare(group);
            if (prepared == null) {
                softMaskRenders++;
                super.processSoftMask(group);
                return;
            }
            BufferedImage hit = softMasks.get(prepared.key());
            if (hit != null) {
                softMaskCacheHits++;
                copyInto(getGraphics(), hit);
                return;
            }
            softMaskRenders++;
            renderAndCache(group, prepared);
        }

        private void renderAndCache(PDTransparencyGroup group, Prepared prepared) throws IOException {
            Graphics2D original = getGraphics();
            BufferedImage captured = prepared.gray() ? grayAlphaImage(prepared.width(), prepared.height())
                    : new BufferedImage(prepared.width(), prepared.height(), BufferedImage.TYPE_INT_ARGB);
            Graphics2D capture = captured.createGraphics();
            AffineTransform transform = original.getTransform();
            capture.setTransform(new AffineTransform());
            capture.setClip(original.getClip());
            capture.setTransform(transform);
            capture.addRenderingHints(original.getRenderingHints());
            capture.setBackground(original.getBackground());
            capture.setComposite(original.getComposite());
            if (prepared.backdrop() != null) {
                capture.setBackground(prepared.backdrop());
                AffineTransform saved = capture.getTransform();
                capture.setTransform(new AffineTransform());
                capture.setClip(null);
                capture.clearRect(0, 0, prepared.width(), prepared.height());
                capture.setClip(original.getClip());
                capture.setTransform(saved);
            }
            Graphics2D saved;
            try {
                saved = (Graphics2D) GRAPHICS.get(this);
                GRAPHICS.set(this, capture);
            } catch (IllegalAccessException | RuntimeException e) {
                capture.dispose();
                super.processSoftMask(group);
                return;
            }
            softMaskUncacheable = false;
            softMaskDepth++;
            try {
                super.processSoftMask(group);
            } catch (IOException | RuntimeException | Error e) {
                restoreGraphics(saved);
                capture.dispose();
                throw e;
            } finally {
                softMaskDepth--;
            }
            restoreGraphics(saved);
            copyInto(saved, captured);
            capture.dispose();
            if (!softMaskUncacheable) {
                putSoftMask(prepared.key(), captured);
            }
        }

        private void restoreGraphics(Graphics2D saved) throws IOException {
            try {
                GRAPHICS.set(this, saved);
            } catch (IllegalAccessException e) {
                throw new IOException(e);
            }
        }

        private void putSoftMask(SoftMaskKey key, BufferedImage image) {
            BufferedImage previous = softMasks.remove(key);
            if (previous != null) {
                softMaskPixels -= (long) previous.getWidth() * previous.getHeight();
            }
            softMaskPixels += (long) image.getWidth() * image.getHeight();
            softMasks.put(key, image);
            while (!softMasks.isEmpty()
                    && (softMasks.size() > MAX_CACHED_MASKS || softMaskPixels > MAX_CACHED_MASK_PIXELS)) {
                Map.Entry<SoftMaskKey, BufferedImage> eldest = softMasks.entrySet().iterator().next();
                softMaskPixels -= (long) eldest.getValue().getWidth() * eldest.getValue().getHeight();
                softMasks.remove(eldest.getKey());
            }
        }

        private Prepared prepare(PDTransparencyGroup group) {
            if (GRAPHICS == null || group == null) {
                return null;
            }
            try {
                PDGraphicsState state = getGraphicsState();
                PDSoftMask mask = state == null ? null : state.getSoftMask();
                if (mask == null || mask.getInitialTransformationMatrix() == null) {
                    return null;
                }
                PDTransparencyGroup maskGroup = mask.getGroup();
                if (maskGroup == null || maskGroup.getCOSObject() != group.getCOSObject()) {
                    return null;
                }
                COSName subtype = mask.getSubType();
                boolean luminosity = COSName.LUMINOSITY.equals(subtype);
                if (!luminosity && !COSName.ALPHA.equals(subtype)) {
                    return null;
                }
                PDTransparencyGroupAttributes attributes = group.getGroup();
                if (attributes == null) {
                    return null;
                }
                PDColorSpace colourSpace = attributes.getColorSpace(group.getResources());
                Color backdrop = null;
                if (luminosity) {
                    COSArray backdropArray = mask.getBackdropColor();
                    if (backdropArray != null && colourSpace != null
                            && colourSpace.getNumberOfComponents() == backdropArray.size()) {
                        backdrop = new Color(new PDColor(backdropArray, colourSpace).toRGB());
                    }
                }
                Graphics2D graphics = getGraphics();
                if (graphics == null) {
                    return null;
                }
                AffineTransform device = graphics.getTransform();
                double scaleX = Math.abs(device.getScaleX());
                double scaleY = Math.abs(device.getScaleY());
                if (scaleX == 0 || scaleY == 0) {
                    return null;
                }
                PDRectangle bbox = group.getBBox();
                if (bbox == null) {
                    return null;
                }
                Matrix transform = Matrix.concatenate(mask.getInitialTransformationMatrix(), group.getMatrix());
                Area currentClip = state.getCurrentClippingPath();
                Area clipped = new Area(bbox.transform(transform));
                clipped.intersect(currentClip);
                Rectangle2D clipRect = clipped.getBounds2D();
                if (clipRect.isEmpty()) {
                    return null;
                }
                Rectangle2D bounds = AffineTransform.getScaleInstance(scaleX, scaleY)
                        .createTransformedShape(clipRect).getBounds2D();
                int minX = (int) Math.floor(bounds.getMinX());
                int minY = (int) Math.floor(bounds.getMinY());
                int width = (int) Math.floor(bounds.getMaxX()) + 1 - minX;
                int height = (int) Math.floor(bounds.getMaxY()) + 1 - minY;
                if (width <= 0 || height <= 0 || (long) width * height > MAX_CACHED_MASK_PIXELS) {
                    return null;
                }
                boolean gray = isGray(colourSpace);
                String backdropKey = backdropKey(mask, attributes);
                SoftMaskKey key = new SoftMaskKey(mask.getCOSObject(), group.getCOSObject(),
                        String.valueOf(subtype), backdropKey,
                        mask.getInitialTransformationMatrix().createAffineTransform(),
                        group.getMatrix().createAffineTransform(), bboxKey(bbox),
                        clipKey(currentClip), new AffineTransform(device),
                        stateKey(state), resourcesKey(), hintsKey(graphics.getRenderingHints()),
                        gray, width, height);
                return new Prepared(key, backdrop, gray, width, height);
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }

        private static boolean isGray(PDColorSpace colourSpace) throws IOException {
            if (colourSpace instanceof PDDeviceGray) {
                return true;
            }
            return colourSpace instanceof PDICCBased icc
                    && icc.getAlternateColorSpace() instanceof PDDeviceGray;
        }

        private static String backdropKey(PDSoftMask mask, PDTransparencyGroupAttributes attributes) {
            COSArray backdrop = mask.getBackdropColor();
            return (backdrop == null ? "none" : backdrop.toString()) + "|"
                    + String.valueOf(attributes.getCOSObject().getDictionaryObject(COSName.CS));
        }

        private static String bboxKey(PDRectangle bbox) {
            return bbox.getLowerLeftX() + "," + bbox.getLowerLeftY() + "," + bbox.getUpperRightX() + ","
                    + bbox.getUpperRightY();
        }

        private static String clipKey(Area area) {
            long hash = 1123;
            double[] coords = new double[6];
            PathIterator iterator = area.getPathIterator(null);
            while (!iterator.isDone()) {
                int segment = iterator.currentSegment(coords);
                hash = 31 * hash + segment;
                int count = segment == PathIterator.SEG_CLOSE ? 0
                        : segment == PathIterator.SEG_CUBICTO ? 6
                        : segment == PathIterator.SEG_QUADTO ? 4 : 2;
                for (int i = 0; i < count; i++) {
                    hash = 31 * hash + Double.doubleToLongBits(coords[i]);
                }
                iterator.next();
            }
            return area.getBounds2D() + "|" + hash;
        }

        private static String stateKey(PDGraphicsState state) {
            StringBuilder key = new StringBuilder(128);
            key.append(Float.floatToIntBits(state.getLineWidth())).append(';');
            key.append(state.getLineCap()).append(';').append(state.getLineJoin()).append(';');
            key.append(Float.floatToIntBits(state.getMiterLimit())).append(';');
            key.append(Double.doubleToLongBits(state.getFlatness())).append(';');
            key.append(Double.doubleToLongBits(state.getSmoothness())).append(';');
            key.append(state.getOverprintMode()).append(';');
            key.append(state.getRenderingIntent()).append(';');
            if (state.getLineDashPattern() != null) {
                for (float value : state.getLineDashPattern().getDashArray()) {
                    key.append(Float.floatToIntBits(value)).append(',');
                }
                key.append(Float.floatToIntBits(state.getLineDashPattern().getPhase()));
            }
            key.append(';');
            PDTextState text = state.getTextState();
            if (text != null) {
                key.append(text.getFont() == null ? 0
                        : System.identityHashCode(text.getFont().getCOSObject())).append(';');
                key.append(Float.floatToIntBits(text.getFontSize())).append(';');
                key.append(Float.floatToIntBits(text.getCharacterSpacing())).append(';');
                key.append(Float.floatToIntBits(text.getWordSpacing())).append(';');
                key.append(Float.floatToIntBits(text.getHorizontalScaling())).append(';');
                key.append(Float.floatToIntBits(text.getLeading())).append(';');
                key.append(Float.floatToIntBits(text.getRise())).append(';');
                key.append(text.getRenderingMode()).append(';');
                key.append(text.getKnockoutFlag()).append(';');
            }
            COSBase transfer = state.getTransfer();
            key.append(transfer == null ? "null"
                    : transfer.getClass().getName() + System.identityHashCode(transfer));
            return key.toString();
        }

        private String resourcesKey() {
            PDResources resources = getResources();
            if (resources == null || resources.getCOSObject() == null) {
                return "null";
            }
            return Integer.toHexString(System.identityHashCode(resources.getCOSObject()));
        }

        private static String hintsKey(RenderingHints hints) {
            List<String> entries = new ArrayList<>();
            for (Object key : hints.keySet()) {
                entries.add(key + "=" + hints.get(key));
            }
            entries.sort(null);
            return entries.toString();
        }

        private static BufferedImage grayAlphaImage(int width, int height) {
            ColorSpace colourSpace = ColorSpace.getInstance(ColorSpace.CS_GRAY);
            ComponentColorModel model = new ComponentColorModel(colourSpace, true, false,
                    Transparency.TRANSLUCENT, DataBuffer.TYPE_BYTE);
            DataBuffer buffer = new DataBufferByte(width * height * 2);
            WritableRaster raster = Raster.createInterleavedRaster(buffer, width, height, width * 2, 2,
                    new int[] {1, 0}, new java.awt.Point(0, 0));
            return new BufferedImage(model, raster, false, null);
        }

        private static void copyInto(Graphics2D dest, BufferedImage image) {
            AffineTransform transform = dest.getTransform();
            Shape clip = dest.getClip();
            Composite composite = dest.getComposite();
            dest.setTransform(new AffineTransform());
            dest.setClip(null);
            dest.setComposite(AlphaComposite.Src);
            dest.drawImage(image, 0, 0, null);
            dest.setTransform(new AffineTransform());
            dest.setClip(clip);
            dest.setComposite(composite);
            dest.setTransform(transform);
        }

        private record Prepared(SoftMaskKey key, Color backdrop, boolean gray, int width, int height) {
        }

        private record SoftMaskKey(COSDictionary mask, COSStream group, String subtype, String backdrop,
                AffineTransform initial, AffineTransform matrix, String bbox, String clip,
                AffineTransform device, String state, String resources, String hints, boolean gray,
                int width, int height) {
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
