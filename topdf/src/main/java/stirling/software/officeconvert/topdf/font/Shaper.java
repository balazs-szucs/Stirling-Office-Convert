package stirling.software.officeconvert.topdf.font;

import java.awt.AWTError;
import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.util.Arrays;

final class Shaper {

    private static final FontRenderContext FRC = new FontRenderContext(null, false, true);

    private static final int INVISIBLE = 0xFFFE;

    private Shaper() {}

    static GlyphRun shape(FontFace face, String text, boolean rightToLeft) {
        return shape(face, text, rightToLeft, false);
    }

    // Kerning is the caller's to gate (DOCX w:kern is a size threshold on the run): the AWT layout
    // above the threshold needs the attribute-carrying font, below it the plain one never kerns.
    static GlyphRun shape(FontFace face, String text, boolean rightToLeft, boolean kerning) {
        Font awt = text.isEmpty() ? null : kerning ? face.program().kernedAwtFont() : face.program().awtFont();
        if (awt != null) {
            try {
                GlyphRun run = layout(face, awt, text, rightToLeft);
                if (run != null) {
                    float k = face.glyphStretch(text);
                    return k == 1 ? run : run.stretched(k);
                }
            } catch (RuntimeException | LinkageError | InternalError | AWTError e) {
                return simple(face, text, rightToLeft, kerning);
            }
        }
        return simple(face, text, rightToLeft, kerning);
    }

    private static GlyphRun layout(FontFace face, Font awt, String text, boolean rightToLeft) {
        char[] chars = text.toCharArray();
        int flags = rightToLeft ? Font.LAYOUT_RIGHT_TO_LEFT : Font.LAYOUT_LEFT_TO_RIGHT;
        GlyphVector gv = awt.layoutGlyphVector(FRC, chars, 0, chars.length, flags);
        int n = gv.getNumGlyphs();
        int glyphCount = face.program().glyphCount();
        float[] pos = gv.getGlyphPositions(0, n + 1, null);
        int[] codes = gv.getGlyphCodes(0, n, null);
        int[] chars2 = gv.getGlyphCharIndices(0, n, null);
        int[] glyphs = new int[n];
        float[] x = new float[n];
        float[] y = new float[n];
        int[] clusters = new int[n];
        int m = 0;
        for (int i = 0; i < n; i++) {
            int code = codes[i];
            if (code >= INVISIBLE) {
                continue;
            }
            if (code < 0 || code >= glyphCount) {
                return null;
            }
            glyphs[m] = code;
            x[m] = pos[2 * i];
            y[m] = -pos[2 * i + 1];
            clusters[m] = Math.max(0, Math.min(chars.length - 1, chars2[i]));
            m++;
        }
        return new GlyphRun(face, text, rightToLeft, true, Arrays.copyOf(glyphs, m), Arrays.copyOf(x, m),
                Arrays.copyOf(y, m), Arrays.copyOf(clusters, m), pos[2 * n]);
    }

    static GlyphRun simple(FontFace face, String text, boolean rightToLeft, boolean kerning) {
        int count = text.codePointCount(0, text.length());
        int[] glyphs = new int[count];
        int[] clusters = new int[count];
        int[] advances = new int[count];
        int[] points = new int[count];
        int m = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (!FontFace.ignorable(cp) && cp != FontFace.SOFT_HYPHEN) {
                glyphs[m] = face.glyph(cp);
                advances[m] = face.advance(cp);
                clusters[m] = i;
                points[m] = cp;
                m++;
            }
            i += Character.charCount(cp);
        }
        // kern[i] adjusts the pair of logical glyphs i, i+1; the last glyph's advance runs to the end of the run
        int[] kern = new int[m];
        for (int i = 0; kerning && i + 1 < m; i++) {
            kern[i] = face.kerning(points[i], points[i + 1]);
        }
        float[] logical = new float[m];
        float pen = 0;
        if (rightToLeft) {
            // stepping leftwards over glyph i-1 adds glyph i's advance and the pair kern kern[i-1],
            // so each kern falls between the two glyphs it belongs to
            for (int i = m - 1; i >= 0; i--) {
                logical[i] = pen;
                pen += advances[i] + (i > 0 ? kern[i - 1] : 0);
            }
        } else {
            for (int i = 0; i < m; i++) {
                logical[i] = pen;
                pen += advances[i] + kern[i];
            }
        }
        int[] g = new int[m];
        int[] c = new int[m];
        float[] x = new float[m];
        for (int k = 0; k < m; k++) {
            int from = rightToLeft ? m - 1 - k : k;
            g[k] = glyphs[from];
            c[k] = clusters[from];
            x[k] = logical[from];
        }
        GlyphRun run = new GlyphRun(face, text, rightToLeft, false, g, x, new float[m], c, pen);
        float k = face.glyphStretch(text);
        return k == 1 ? run : run.drawnAt(k);
    }
}
