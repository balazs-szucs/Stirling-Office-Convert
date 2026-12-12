package stirling.software.officeconvert.extract;

import java.awt.geom.Point2D;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.fontbox.afm.AFMParser;
import org.apache.fontbox.afm.FontMetrics;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.fontbox.util.BoundingBox;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDCIDFont;
import org.apache.pdfbox.pdmodel.font.PDCIDFontType2;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDSimpleFont;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.font.encoding.GlyphList;
import org.apache.pdfbox.pdmodel.graphics.state.PDGraphicsState;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;

final class TextPositions {

    private static final Log LOG = LogFactory.getLog(TextPositions.class);

    // Two bounded affine products stay below 5 * limit^3, safely below Float.MAX_VALUE.
    private static final float POINT_TRANSFORM_LIMIT = 1e12f;

    static final GlyphList GLYPHS = glyphs();

    final UnmappedGlyphs unmapped;
    private final Map<COSDictionary, Float> fontHeights = new WeakHashMap<>();
    private final Map<COSDictionary, String[]> builtInEncodings = new WeakHashMap<>();
    private int pageRotation;
    private PDRectangle pageSize;
    private Matrix translateMatrix;

    // The previous glyph's origin as PDFBox placed it, its corrected origin, and both advances.
    private COSDictionary runFont;
    private float runWrongX;
    private float runWrongY;
    private float runCorrX;
    private float runCorrY;
    private float runAdvX;
    private float runAdvY;
    private float runUsedX;
    private float runUsedY;

    TextPositions(UnmappedGlyphs unmapped) {
        this.unmapped = unmapped;
    }

    void page(PDPage page) {
        runFont = null;
        pageRotation = page.getRotation();
        pageSize = page.getCropBox();
        if (Float.compare(pageSize.getLowerLeftX(), 0) == 0 && Float.compare(pageSize.getLowerLeftY(), 0) == 0) {
            translateMatrix = null;
        } else {
            translateMatrix = Matrix.getTranslateInstance(-pageSize.getLowerLeftX(), -pageSize.getLowerLeftY());
        }
    }

    TextPosition of(PDGraphicsState state, Matrix textMatrix, Matrix trm, PDFont font, int code, Vector displacement)
            throws IOException {
        Matrix ctm = state.getCurrentTransformationMatrix();
        float fontSize = state.getTextState().getFontSize();
        float horizontalScaling = state.getTextState().getHorizontalScaling() / 100f;
        float displacementX = displacement.getX();
        if (font.isVertical()) {
            displacementX = font.getWidth(code) / 1000f;
            TrueTypeFont ttf = null;
            if (font instanceof PDTrueTypeFont tt) {
                ttf = tt.getTrueTypeFont();
            } else if (font instanceof PDType0Font t0) {
                PDCIDFont cid = t0.getDescendantFont();
                if (cid instanceof PDCIDFontType2 cid2) {
                    ttf = cid2.getTrueTypeFont();
                }
            }
            if (ttf != null && ttf.getUnitsPerEm() != 1000) {
                displacementX *= 1000f / ttf.getUnitsPerEm();
            }
        }
        float trueWidth = font.isVertical() ? Float.NaN : synthesizedWidth(font, code);
        // Only where the recovered width actually replaces the width PDFBox advanced by: when they agree.
        boolean correcting = Float.isFinite(trueWidth) && trueWidth > 0
                && Math.abs(trueWidth - displacementX * 1000f) > Math.max(1f, trueWidth * 0.005f);
        float effectiveX = correcting ? trueWidth / 1000f : displacementX;
        float tx = effectiveX * fontSize * horizontalScaling;
        float ty = displacement.getY() * fontSize;
        float nextX;
        float nextY;
        if (Math.abs(tx) <= POINT_TRANSFORM_LIMIT && Math.abs(ty) <= POINT_TRANSFORM_LIMIT
                && boundedAffine(textMatrix) && boundedAffine(ctm)) {
            Point2D.Float advanced = textMatrix.transformPoint(tx, ty);
            Point2D.Float next = ctm.transformPoint(advanced.x, advanced.y);
            nextX = next.x;
            nextY = next.y;
        } else {
            Matrix next = Matrix.getTranslateInstance(tx, ty).multiply(textMatrix).multiply(ctm);
            nextX = next.getTranslateX();
            nextY = next.getTranslateY();
        }
        if (correcting) {
            float wrongX = trm.getTranslateX();
            float wrongY = trm.getTranslateY();
            float advX = nextX - wrongX;
            float advY = nextY - wrongY;
            float corrX = wrongX;
            float corrY = wrongY;
            if (runFont == font.getCOSObject()) {
                float kernX = wrongX - (runWrongX + runUsedX);
                float kernY = wrongY - (runWrongY + runUsedY);
                float tol = Math.max(2f, fontSize * 1.25f * Math.max(0.5f, Math.abs(horizontalScaling)));
                if (Math.abs(kernX) <= tol && Math.abs(kernY) <= tol) {
                    corrX = runCorrX + runAdvX + kernX;
                    corrY = runCorrY + runAdvY + kernY;
                }
            }
            if (corrX != wrongX || corrY != wrongY) {
                trm = trm.clone();
                trm.setValue(2, 0, corrX);
                trm.setValue(2, 1, corrY);
                nextX += corrX - wrongX;
                nextY += corrY - wrongY;
            }
            runFont = font.getCOSObject();
            runWrongX = wrongX;
            runWrongY = wrongY;
            runCorrX = corrX;
            runCorrY = corrY;
            runAdvX = advX;
            runAdvY = advY;
            runUsedX = effectiveX > 0 ? advX * displacementX / effectiveX : 0;
            runUsedY = effectiveX > 0 ? advY * displacementX / effectiveX : 0;
        } else {
            runFont = null;
        }
        float dxDisplay = nextX - trm.getTranslateX();
        Float fontHeight = fontHeights.get(font.getCOSObject());
        if (fontHeight == null) {
            fontHeight = fontHeight(font);
            fontHeights.put(font.getCOSObject(), fontHeight);
        }
        float dyDisplay = fontHeight * trm.getScalingFactorY();
        float glyphToText = 0.001f;
        if (font instanceof PDType3Font) {
            glyphToText = font.getFontMatrix().getScaleX();
        }
        float spaceWidthText = 0;
        try {
            spaceWidthText = font.getSpaceWidth() * glyphToText;
        } catch (Exception e) {
            LOG.warn(e, e);
        }
        if (Float.compare(spaceWidthText, 0) == 0) {
            spaceWidthText = font.getAverageFontWidth() * glyphToText;
            spaceWidthText *= 0.8f;
        }
        if (Float.compare(spaceWidthText, 0) == 0) {
            spaceWidthText = 1.0f;
        }
        float spaceWidthDisplay = spaceWidthText * trm.getScalingFactorX();
        String unicode = builtInText(font, code);
        if (unicode == null) {
            unicode = font.toUnicode(code, GLYPHS);
        }
        if (unicode == null) {
            unicode = LigatureNames.text(font, code, GLYPHS);
        }
        if (unicode == null) {
            unicode = unmapped.text(font, code, trm);
            float along = (float) Math.hypot(trm.getScaleX(), trm.getShearY());
            float drawn = unicode == null || dxDisplay > 0 ? Float.NaN : unmapped.drawnWidth(font, code, trm);
            if (drawn > 0) {
                nextX = trm.getTranslateX() + drawn * trm.getScaleX() / along;
                nextY = trm.getTranslateY() + drawn * trm.getShearY() / along;
                dxDisplay = nextX - trm.getTranslateX();
            }
            float lift = unicode == null ? 0 : unmapped.rise(font, code, trm);
            if (lift != 0) {
                float dx = -lift * trm.getShearY() / along;
                float dy = lift * trm.getScaleX() / along;
                trm = trm.clone();
                trm.setValue(2, 0, trm.getTranslateX() + dx);
                trm.setValue(2, 1, trm.getTranslateY() + dy);
                nextX += dx;
                nextY += dy;
            }
        }
        if (unicode == null) {
            if (!(font instanceof PDSimpleFont)) {
                return null;
            }
            unicode = new String(new char[] {(char) code});
        }
        Matrix translated = trm;
        if (translateMatrix != null) {
            translated = Matrix.concatenate(translateMatrix, trm);
            nextX -= pageSize.getLowerLeftX();
            nextY -= pageSize.getLowerLeftY();
        }
        return new TextPosition(pageRotation, pageSize.getWidth(), pageSize.getHeight(), translated, nextX, nextY,
                Math.abs(dyDisplay), dxDisplay, Math.abs(spaceWidthDisplay), unicode, new int[] {code}, font, fontSize,
                (int) (fontSize * textMatrix.getScalingFactorX()));
    }

    boolean mapped(PDFont font, int code) {
        return builtInText(font, code) != null || font.toUnicode(code, GLYPHS) != null
                || LigatureNames.text(font, code, GLYPHS) != null;
    }

    private static boolean boundedAffine(Matrix matrix) {
        return matrix.getValue(0, 2) == 0 && matrix.getValue(1, 2) == 0 && matrix.getValue(2, 2) == 1
                && Math.abs(matrix.getScaleX()) <= POINT_TRANSFORM_LIMIT
                && Math.abs(matrix.getShearY()) <= POINT_TRANSFORM_LIMIT
                && Math.abs(matrix.getShearX()) <= POINT_TRANSFORM_LIMIT
                && Math.abs(matrix.getScaleY()) <= POINT_TRANSFORM_LIMIT
                && Math.abs(matrix.getTranslateX()) <= POINT_TRANSFORM_LIMIT
                && Math.abs(matrix.getTranslateY()) <= POINT_TRANSFORM_LIMIT;
    }

    // The width PDFBox should have advanced by, for a font that carries no usable width array for this code.
    private static float synthesizedWidth(PDFont font, int code) throws IOException {
        // Composite fonts: a CID font whose /W array is gone has no fallback, PDFBox advances by the default width alone.
        if (font instanceof PDSimpleFont && !(font instanceof PDType3Font)) {
            try {
                if (font.getWidth(code) > 0) {
                    return Float.NaN;
                }
            } catch (IOException | RuntimeException e) {
                return Float.NaN;
            }
            try {
                float w = font.getWidthFromFont(code);
                return w > 0 ? w : Float.NaN;
            } catch (IOException | RuntimeException e) {
                return Float.NaN;
            }
        }
        if (!(font instanceof PDType0Font t0) || t0.hasExplicitWidth(code)) {
            return Float.NaN;
        }
        float fromFont = Float.NaN;
        try {
            fromFont = t0.getWidthFromFont(code);
        } catch (IOException | RuntimeException e) {
            fromFont = Float.NaN;
        }
        if (Float.isFinite(fromFont) && fromFont > 0) {
            return fromFont;
        }
        String unicode = font.toUnicode(code, GLYPHS);
        if (unicode != null && !unicode.isEmpty()) {
            FontMetrics afm = afmFor(font);
            if (afm != null) {
                String name = GLYPHS.codePointToName(unicode.codePointAt(0));
                if (name != null) {
                    float w = afm.getCharacterWidth(name);
                    if (w > 0) {
                        return w;
                    }
                }
            }
        }
        PDFontDescriptor fd = font.getFontDescriptor();
        if (fd == null && t0.getDescendantFont() != null) {
            fd = t0.getDescendantFont().getFontDescriptor();
        }
        return fd != null && fd.getAverageWidth() > 0 ? fd.getAverageWidth() : Float.NaN;
    }

    private static FontMetrics afmFor(PDFont font) {
        String resource = afmResource(font.getName());
        if (resource == null) {
            return null;
        }
        FontMetrics cached = AFMS.get(resource);
        if (cached != null) {
            return cached;
        }
        try (InputStream in = TextPositions.class.getResourceAsStream(resource)) {
            if (in == null) {
                return null;
            }
            FontMetrics parsed = new AFMParser(in).parse();
            AFMS.put(resource, parsed);
            return parsed;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static final Map<String, FontMetrics> AFMS = new ConcurrentHashMap<>();

    private static String afmResource(String baseFont) {
        if (baseFont == null) {
            return null;
        }
        String n = FontNames.stripSubset(baseFont);
        String lower = n.toLowerCase(Locale.ROOT);
        if (lower.contains("zapfdin") || lower.contains("dingbats")) {
            return "/org/apache/pdfbox/resources/afm/ZapfDingbats.afm";
        }
        if (lower.contains("symbol")) {
            return "/org/apache/pdfbox/resources/afm/Symbol.afm";
        }
        boolean bold = lower.contains("bold");
        boolean italic = lower.contains("italic") || lower.contains("oblique");
        String family;
        if (lower.contains("times") || lower.contains("serif")) {
            family = "Times";
        } else if (lower.contains("courier") || lower.contains("mono")) {
            family = "Courier";
        } else if (lower.contains("arial") || lower.contains("helvetica") || lower.contains("sans")) {
            family = "Helvetica";
        } else {
            // No standard-14 twin: a wrong family's metrics drift monotonically, while the descriptor average.
            return null;
        }
        String suffix;
        if ("Times".equals(family)) {
            suffix = bold && italic ? "-BoldItalic" : bold ? "-Bold" : italic ? "-Italic" : "-Roman";
        } else {
            suffix = bold && italic ? "-BoldOblique" : bold ? "-Bold" : italic ? "-Oblique" : "";
        }
        return "/org/apache/pdfbox/resources/afm/" + family + suffix + ".afm";
    }

    private String builtInText(PDFont font, int code) {
        String[] encoding = builtInEncodings.computeIfAbsent(font.getCOSObject(), k -> {
            String[] found = BuiltInEncodings.of(font);
            return found == null ? NO_ENCODING : found;
        });
        return code >= 0 && code < encoding.length ? encoding[code] : null;
    }

    private static final String[] NO_ENCODING = new String[0];

    private static float fontHeight(PDFont font) throws IOException {
        BoundingBox bbox = font.getBoundingBox();
        if (bbox.getLowerLeftY() < Short.MIN_VALUE) {
            bbox.setLowerLeftY(-(bbox.getLowerLeftY() + 65536));
        }
        float glyphHeight = bbox.getHeight() / 2;
        PDFontDescriptor fd = font.getFontDescriptor();
        if (fd != null) {
            float capHeight = fd.getCapHeight();
            if (Float.compare(capHeight, 0) != 0 && (capHeight < glyphHeight || Float.compare(glyphHeight, 0) == 0)) {
                glyphHeight = capHeight;
            }
            float ascent = fd.getAscent();
            float descent = fd.getDescent();
            if (capHeight > ascent && ascent > 0 && descent < 0
                    && ((ascent - descent) / 2 < glyphHeight || Float.compare(glyphHeight, 0) == 0)) {
                glyphHeight = (ascent - descent) / 2;
            }
        }
        if (font instanceof PDType3Font) {
            return font.getFontMatrix().transformPoint(0, glyphHeight).y;
        }
        return glyphHeight / 1000;
    }

    private static GlyphList glyphs() {
        try (InputStream extra = GlyphList.class.getResourceAsStream("/org/apache/pdfbox/resources/glyphlist/additional.txt")) {
            return new GlyphList(GlyphList.getAdobeGlyphList(), extra);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
