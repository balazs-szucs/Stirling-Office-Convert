package stirling.software.officeconvert.extract;

import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.apache.fontbox.FontBoxFont;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.font.PDCIDFontType2;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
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
        private final Map<COSDictionary, Optional<ColourGlyphs>> colours = new HashMap<>();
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
            if (colourGlyph(textRenderingMatrix, font, code)) {
                return;
            }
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

        // PDFBox paints only the glyf outline, so a COLRv0 glyph (whose paint
        // lives in layer glyphs) would come out blank. Fill its layers with
        // their palette colours instead, in glyph order, as a colour renderer
        // would. Stroking and clipping keep the default outline behaviour.
        private boolean colourGlyph(Matrix textRenderingMatrix, PDFont font, int code) throws IOException {
            var mode = getGraphicsState().getTextState().getRenderingMode();
            if (!mode.isFill() || mode.isClip()) {
                return false;
            }
            ColourGlyphs paint = paints(font);
            if (paint == null) {
                return false;
            }
            int gid;
            try {
                gid = font instanceof PDType0Font t0 ? t0.codeToGID(code) : ((PDTrueTypeFont) font).codeToGID(code);
            } catch (IOException | RuntimeException e) {
                return false;
            }
            List<ColourGlyphs.Layer> layers = paint.layers(gid);
            if (layers.isEmpty()) {
                return false;
            }
            AffineTransform at = textRenderingMatrix.createAffineTransform();
            at.concatenate(font.getFontMatrix().createAffineTransform());
            Graphics2D graphics = getGraphics();
            setClip();
            graphics.setComposite(getGraphicsState().getNonStrokingJavaComposite());
            for (ColourGlyphs.Layer layer : layers) {
                graphics.setPaint(layer.colour() == null ? getNonStrokingPaint() : layer.colour());
                graphics.fill(at.createTransformedShape(layer.path()));
            }
            return true;
        }

        private ColourGlyphs paints(PDFont font) {
            if (!(font instanceof PDTrueTypeFont || font instanceof PDType0Font) || !font.isEmbedded()) {
                return null;
            }
            COSDictionary key = font.getCOSObject();
            Optional<ColourGlyphs> known = colours.get(key);
            if (known == null) {
                if (colours.size() >= MAX_FONTS) {
                    return null;
                }
                TrueTypeFont ttf = null;
                try {
                    ttf = font instanceof PDTrueTypeFont tt ? tt.getTrueTypeFont()
                            : ((PDCIDFontType2) ((PDType0Font) font).getDescendantFont()).getTrueTypeFont();
                } catch (RuntimeException e) {
                    ttf = null;
                }
                known = Optional.ofNullable(ColourGlyphs.of(ttf));
                colours.put(key, known);
            }
            return known.orElse(null);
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
