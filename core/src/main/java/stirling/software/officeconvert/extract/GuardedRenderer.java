package stirling.software.officeconvert.extract;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.Shape;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.fontbox.FontBoxFont;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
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

        // An unreadable or cyclic colour space paints nothing, rather than a solid black fill.
        private static final Color TRANSPARENT = new Color(0, 0, 0, 0);

        private final OperatorBudget budget;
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
            if (cyclicColourSpace(color.getColorSpace())) {
                left = true;
                return TRANSPARENT;
            }
            if (!(color.getColorSpace() instanceof PDPattern)) {
                try {
                    return super.getPaint(color);
                } catch (StackOverflowError e) {
                    left = true;
                    return TRANSPARENT;
                } catch (IOException | RuntimeException e) {
                    if (e instanceof InterruptedIOException stop) {
                        throw stop;
                    }
                    left = true;
                    return TRANSPARENT;
                }
            }
            patterns++;
            try {
                return super.getPaint(color);
            } catch (StackOverflowError e) {
                left = true;
                return TRANSPARENT;
            } catch (IOException | RuntimeException e) {
                if (e instanceof InterruptedIOException stop) {
                    throw stop;
                }
                left = true;
                return TRANSPARENT;
            } finally {
                patterns--;
            }
        }

        // An ICCBased (or Separation/DeviceN/Indexed) colour space whose alternate/base is itself recurses inside PDFBox.
        private static boolean cyclicColourSpace(PDColorSpace space) {
            return space != null && cyclic(space.getCOSObject());
        }

        private static boolean cyclic(COSBase space) {
            try {
                return cyclic(space, Collections.newSetFromMap(new IdentityHashMap<>()));
            } catch (RuntimeException e) {
                return false;
            }
        }

        private static boolean cyclic(COSBase base, Set<COSBase> path) {
            if (base == null) {
                return false;
            }
            COSBase obj = base instanceof COSObject ref ? ref.getObject() : base;
            if (obj == null) {
                return false;
            }
            if (!path.add(obj)) {
                return true;
            }
            try {
                if (obj instanceof COSArray array && array.size() >= 2) {
                    String head = head(array.get(0));
                    return switch (head) {
                        case "ICCBased", "Indexed" -> cyclic(array.get(1), path);
                        case "Separation", "DeviceN" -> array.size() > 2 && cyclic(array.get(2), path);
                        case "Pattern" -> cyclic(array.get(1), path);
                        default -> false;
                    };
                }
                if (obj instanceof COSDictionary dict) {
                    COSBase alternate = dict.getItem(COSName.ALTERNATE);
                    return alternate != null && cyclic(alternate, path);
                }
                return false;
            } finally {
                path.remove(obj);
            }
        }

        private static String head(COSBase base) {
            COSBase obj = base instanceof COSObject ref ? ref.getObject() : base;
            if (!(obj instanceof COSName name)) {
                return "";
            }
            String n = name.getName();
            return n.startsWith("/") ? n.substring(1) : n;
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
                try {
                    super.processOperator(operator, operands);
                } catch (StackOverflowError e) {
                    BrokenOperators.skip(operator, e);
                    left = true;
                } catch (IOException | RuntimeException e) {
                    BrokenOperators.skip(operator, e);
                    left = true;
                }
                return;
            }
            try {
                super.processOperator(operator, operands);
            } catch (RuntimeException e) {
                getLinePath().reset();
                left = true;
            } catch (StackOverflowError e) {
                getLinePath().reset();
                BrokenOperators.skip(operator, e);
                left = true;
            } catch (IOException e) {
                if (e instanceof InterruptedIOException stop) {
                    throw stop;
                }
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
            try {
                if (pdImage instanceof PDImageXObject x && !StrictFilters.decodable(x.getCOSObject())) {
                    return;
                }
                COSBase space = pdImage.getCOSObject() == null ? null
                        : pdImage.getCOSObject().getDictionaryObject(COSName.COLORSPACE);
                if (cyclic(space)) {
                    left = true;
                    return;
                }
                PDImage fitted = ImageBudget.fitted(pdImage);
                if (fitted != null) {
                    super.drawImage(fitted);
                } else {
                    left = true;
                }
            } catch (StackOverflowError e) {
                // e.g. a cyclic JBIG2Globals or colour space reached while decoding the image
                left = true;
            } catch (IOException | RuntimeException e) {
                if (e instanceof InterruptedIOException stop) {
                    throw stop;
                }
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
