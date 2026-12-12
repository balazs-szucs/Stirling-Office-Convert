package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.WeakHashMap;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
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
    private COSDictionary lastMetricKey;
    private float lastFontHeight;
    private float lastSpaceWidthText;
    private COSDictionary lastEncodingKey;
    private String[] lastEncoding;

    TextPositions(UnmappedGlyphs unmapped) {
        this.unmapped = unmapped;
    }

    void page(PDPage page) {
        pageRotation = page.getRotation();
        pageSize = page.getCropBox();
        if (Float.compare(pageSize.getLowerLeftX(), 0) == 0 && Float.compare(pageSize.getLowerLeftY(), 0) == 0) {
            translateMatrix = null;
        } else {
            translateMatrix = Matrix.getTranslateInstance(-pageSize.getLowerLeftX(), -pageSize.getLowerLeftY());
        }
    }

    // Reused for every glyph; valid only until the next fill, which the collector respects.
    static final class Position {
        Matrix textMatrix;
        PDFont font;
        int code;
        String unicode;
        float endX;
        float endY;
        float dxDisplay;
        float fontSize;
        int fontSizePt;
        int direction;
        float xDirAdj;
        float yDirAdj;
        float widthDirAdj;
        float xScale;
        float yScale;
        float widthOfSpace;
        float heightDir;
        float pageWidth;
        float pageHeight;
    }

    private final Position fast = new Position();

    TextPosition of(PDGraphicsState state, Matrix textMatrix, Matrix trm, PDFont font, int code, Vector displacement)
            throws IOException {
        Position p = fill(state, textMatrix, trm, font, code, displacement);
        if (p == null) {
            return null;
        }
        return new TextPosition(pageRotation, p.pageWidth, p.pageHeight, p.textMatrix, p.endX, p.endY,
                p.heightDir, p.dxDisplay, p.widthOfSpace, p.unicode, new int[] {code}, p.font, p.fontSize,
                p.fontSizePt);
    }

    Position ofFast(PDGraphicsState state, Matrix textMatrix, Matrix trm, PDFont font, int code,
            Vector displacement) throws IOException {
        return fill(state, textMatrix, trm, font, code, displacement);
    }

    private Position fill(PDGraphicsState state, Matrix textMatrix, Matrix trm, PDFont font, int code,
            Vector displacement) throws IOException {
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
        float tx = displacementX * fontSize * horizontalScaling;
        float ty = displacement.getY() * fontSize;
        float nextX;
        float nextY;
        if (Math.abs(tx) <= POINT_TRANSFORM_LIMIT && Math.abs(ty) <= POINT_TRANSFORM_LIMIT
                && boundedAffine(textMatrix) && boundedAffine(ctm)) {
            // Matrix.transformPoint arithmetic, without allocating its points.
            float advancedX = tx * textMatrix.getScaleX() + ty * textMatrix.getShearX()
                    + textMatrix.getTranslateX();
            float advancedY = tx * textMatrix.getShearY() + ty * textMatrix.getScaleY()
                    + textMatrix.getTranslateY();
            nextX = advancedX * ctm.getScaleX() + advancedY * ctm.getShearX() + ctm.getTranslateX();
            nextY = advancedX * ctm.getShearY() + advancedY * ctm.getScaleY() + ctm.getTranslateY();
        } else {
            Matrix next = Matrix.getTranslateInstance(tx, ty).multiply(textMatrix).multiply(ctm);
            nextX = next.getTranslateX();
            nextY = next.getTranslateY();
        }
        float dxDisplay = nextX - trm.getTranslateX();
        COSDictionary fontKey = font.getCOSObject();
        float dyDisplay;
        float spaceWidthText;
        if (fontKey != null && fontKey == lastMetricKey) {
            dyDisplay = lastFontHeight * trm.getScalingFactorY();
            spaceWidthText = lastSpaceWidthText;
        } else {
            Float cachedHeight = fontKey == null ? null : fontHeights.get(fontKey);
            float height = cachedHeight == null ? fontHeight(font) : cachedHeight;
            if (fontKey != null) {
                fontHeights.put(fontKey, height);
            }
            float glyphToText = 0.001f;
            if (font instanceof PDType3Font) {
                glyphToText = font.getFontMatrix().getScaleX();
            }
            float space = 0;
            try {
                space = font.getSpaceWidth() * glyphToText;
            } catch (Exception e) {
                LOG.warn(e, e);
            }
            if (Float.compare(space, 0) == 0) {
                space = font.getAverageFontWidth() * glyphToText;
                space *= 0.8f;
            }
            if (Float.compare(space, 0) == 0) {
                space = 1.0f;
            }
            dyDisplay = height * trm.getScalingFactorY();
            spaceWidthText = space;
            lastMetricKey = fontKey;
            lastFontHeight = height;
            lastSpaceWidthText = space;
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
        Position p = fast;
        p.textMatrix = translated;
        p.font = font;
        p.code = code;
        p.unicode = unicode;
        p.endX = nextX;
        p.endY = nextY;
        p.dxDisplay = dxDisplay;
        p.fontSize = fontSize;
        p.fontSizePt = (int) (fontSize * textMatrix.getScalingFactorX());
        p.heightDir = Math.abs(dyDisplay);
        p.widthOfSpace = Math.abs(spaceWidthDisplay);
        p.pageWidth = pageSize.getWidth();
        p.pageHeight = pageSize.getHeight();
        float a = translated.getScaleY();
        float b = translated.getShearY();
        float c = translated.getShearX();
        float d = translated.getScaleX();
        int dir;
        if (a > 0 && Math.abs(b) < d && Math.abs(c) < a && d > 0) {
            dir = 0;
        } else if (a < 0 && Math.abs(b) < Math.abs(d) && Math.abs(c) < Math.abs(a) && d < 0) {
            dir = 180;
        } else if (Math.abs(a) < Math.abs(c) && b > 0 && c < 0 && Math.abs(d) < b) {
            dir = 90;
        } else if (Math.abs(a) < c && b < 0 && c > 0 && Math.abs(d) < Math.abs(b)) {
            dir = 270;
        } else {
            dir = 0;
        }
        p.direction = dir;
        float translateX = translated.getTranslateX();
        float translateY = translated.getTranslateY();
        p.xDirAdj = switch (dir) {
            case 90 -> translateY;
            case 180 -> p.pageWidth - translateX;
            case 270 -> p.pageHeight - translateY;
            default -> translateX;
        };
        p.yDirAdj = switch (dir) {
            case 180 -> p.pageHeight - (p.pageHeight - translateY);
            case 90 -> p.pageWidth - (p.pageWidth - translateX);
            case 270 -> p.pageWidth - translateX;
            default -> p.pageHeight - translateY;
        };
        p.widthDirAdj = dir == 90 || dir == 270 ? Math.abs(nextY - translateY) : Math.abs(nextX - translateX);
        p.xScale = translated.getScalingFactorX();
        p.yScale = translated.getScalingFactorY();
        return p;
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

    private String builtInText(PDFont font, int code) {
        COSDictionary key = font.getCOSObject();
        String[] encoding;
        if (key != null && key == lastEncodingKey) {
            encoding = lastEncoding;
        } else {
            encoding = builtInEncodings.computeIfAbsent(key, k -> {
                String[] found = BuiltInEncodings.of(font);
                return found == null ? NO_ENCODING : found;
            });
            lastEncodingKey = key;
            lastEncoding = encoding;
        }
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
