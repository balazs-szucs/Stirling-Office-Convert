package stirling.software.officeconvert.extract;

import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.Shape;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.fontbox.FontBoxFont;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.OperatorName;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.pdfparser.PDFStreamParser;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.PDType3CharProc;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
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

        // Device colour operators the stock engine ignores inside a d1 glyph (its colour flag is
        // false there); sc/scn/SC/SCN are not ignored by the stock processors and keep that behaviour
        private static final Set<String> IGNORED_IN_D1 = Set.of("g", "G", "rg", "RG", "k", "K");

        // Operators that look names up in the glyph's resources or start a nested stream or text;
        // glyphs using them are drawn by the stock engine, which handles their resources natively
        private static final Set<String> STOCK_TYPE3 = Set.of("Tf", "Do", "gs", "sh", "cs", "CS", "BI", "sc", "scn",
                "SC", "SCN", "Tj", "TJ", "'", "\"", "BDC", "DP", "MP");

        private static final Object[] NO_TYPE3 = new Object[0];

        private final OperatorBudget budget;
        private int annotations;
        private int type3;
        private int type3Parses;
        private int colourless;
        private final ParsedStreams type3Tokens = new ParsedStreams();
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
            if (colourless > 0 && IGNORED_IN_D1.contains(operator.getName())) {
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

        int type3Parses() {
            return type3Parses;
        }

        // The stock engine parses the CharProc afresh for every instance of a glyph; parse it once
        // and replay the tokens through this drawer, exactly as PageTokens replays a page. Glyphs
        // that need their own resources, a nested stream or nested text keep the stock path, as do
        // calls made while the stock colour flag is already off (inside a stock d1 glyph)
        @Override
        protected void processType3Stream(PDType3CharProc charProc, Matrix textRenderingMatrix) throws IOException {
            Object[] tokens = charProcTokens(charProc);
            if (tokens == NO_TYPE3 || getCurrentPage() == null || !isShouldProcessColorOperators()
                    || getGraphicsState().getNonStrokingColorSpace() instanceof PDPattern
                    || getGraphicsState().getStrokingColorSpace() instanceof PDPattern) {
                super.processType3Stream(charProc, textRenderingMatrix);
                return;
            }
            Deque<PDGraphicsState> saved = saveGraphicsStack();
            PDGraphicsState state = getGraphicsState();
            state.setCurrentTransformationMatrix(textRenderingMatrix);
            textRenderingMatrix.concatenate(charProc.getMatrix());
            state.setTextMatrix(new Matrix());
            state.setTextLineMatrix(new Matrix());
            boolean d1 = d1(tokens);
            if (d1) {
                colourless++;
            }
            try {
                List<COSBase> arguments = new ArrayList<>();
                for (Object token : tokens) {
                    if (token instanceof Operator operator) {
                        processOperator(operator, arguments);
                        arguments.clear();
                    } else {
                        arguments.add((COSBase) token);
                    }
                }
            } finally {
                if (d1) {
                    colourless--;
                }
                restoreGraphicsStack(saved);
            }
        }

        private static boolean d1(Object[] tokens) {
            for (Object token : tokens) {
                if (token instanceof Operator operator) {
                    return OperatorName.TYPE3_D1.equals(operator.getName());
                }
            }
            return false;
        }

        private Object[] charProcTokens(PDType3CharProc charProc) {
            COSBase key = charProc.getCOSObject();
            Object[] kept = type3Tokens.take(key);
            if (kept != null) {
                return kept;
            }
            type3Parses++;
            List<Object> tokens = new ArrayList<>();
            long bytes = 0;
            boolean parseable = true;
            PDFStreamParser parser = null;
            try {
                parser = new PDFStreamParser(charProc);
                for (Object token = parser.parseNextToken(); token != null; token = parser.parseNextToken()) {
                    bytes += ParsedStreams.weight(token);
                    if (token instanceof Operator operator && STOCK_TYPE3.contains(operator.getName())
                            || tokens.size() >= ParsedStreams.MAX_TOKENS || bytes > ParsedStreams.MAX_BYTES) {
                        parseable = false;
                        break;
                    }
                    tokens.add(token);
                }
            } catch (IOException | RuntimeException e) {
                parseable = false;
            } finally {
                if (parser != null) {
                    try {
                        parser.close();
                    } catch (IOException e) {
                        // the stock engine leaves the parser to EOF; a close failure changes nothing
                    }
                }
            }
            Object[] parsed = parseable && !tokens.isEmpty() ? tokens.toArray() : NO_TYPE3;
            type3Tokens.put(key, parsed, true);
            return parsed;
        }
    }
}
