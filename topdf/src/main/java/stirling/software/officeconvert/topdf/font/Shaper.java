package stirling.software.officeconvert.topdf.font;

import java.awt.AWTError;
import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import stirling.software.officeconvert.model.FontFeatures;

final class Shaper {

    private static final FontRenderContext FRC = new FontRenderContext(null, false, true);

    private static final int INVISIBLE = 0xFFFE;

    private Shaper() {}

    static GlyphRun shape(FontFace face, String text, boolean rightToLeft) {
        return shape(face, text, rightToLeft, 0);
    }

    static GlyphRun shape(FontFace face, String text, boolean rightToLeft, int ligatureMask) {
        return shape(face, text, rightToLeft, ligatureMask, null);
    }

    static GlyphRun shape(FontFace face, String text, boolean rightToLeft, int ligatureMask, String storedFeatures) {
        FontFeatures features = FontFeatures.fromStored(storedFeatures);
        Integer kern = features.value("kern");
        // Kerning off cannot be kept out of the platform layout, so those runs take the plain path
        // and are ligated and substituted here instead, at their unkerned advances
        boolean unkerned = kern != null && kern == 0;
        Font awt = text.isEmpty() || unkerned ? null : face.program().awtFont();
        GlyphRun run = null;
        if (awt != null) {
            try {
                run = layout(face, awt, text, rightToLeft);
            } catch (RuntimeException | LinkageError | InternalError | AWTError e) {
                run = null;
            }
        }
        if (run != null) {
            run = substitute(ligate(run, face, ligatureMask), face, features);
            float k = face.glyphStretch(text);
            return k == 1 ? run : run.stretched(k);
        }
        return substitute(ligate(simple(face, text, rightToLeft), face, ligatureMask), face, features);
    }

    // Replaces glyphs with the variants the switched-on features name (onum figures, ss01 shapes and
    // the rest), shifting what follows by the difference in advances at the run's own scale
    private static GlyphRun substitute(GlyphRun run, FontFace face, FontFeatures features) {
        List<String> tags = features.substitutionTags();
        if (tags.isEmpty() || run.size() == 0) {
            return run;
        }
        FontProgram program = face.program();
        Map<Integer, Integer> remap = new LinkedHashMap<>();
        for (String tag : tags) {
            program.featureSubstitutions(tag).forEach(remap::putIfAbsent);
        }
        if (remap.isEmpty()) {
            return run;
        }
        int n = run.size();
        int[] glyphs = new int[n];
        float[] xs = new float[n];
        float[] ys = new float[n];
        int[] clusters = new int[n];
        float offset = 0;
        boolean changed = false;
        for (int i = 0; i < n; i++) {
            int glyph = run.glyph(i);
            int variant = remap.getOrDefault(glyph, glyph);
            float end = i + 1 < n ? run.x(i + 1) : run.advance();
            float consumed = Math.max(0, end - run.x(i));
            float own = program.advanceOfGlyph(glyph);
            float width = own > 0 ? consumed * program.advanceOfGlyph(variant) / own : consumed;
            glyphs[i] = variant;
            xs[i] = run.x(i) + offset;
            ys[i] = run.y(i);
            clusters[i] = run.cluster(i);
            offset += width - consumed;
            changed |= variant != glyph;
        }
        if (!changed) {
            return run;
        }
        return run.substituted(glyphs, xs, ys, clusters, run.advance() + offset);
    }

    // Replaces glyph sequences the font ligates (for the classes in mask) with the single ligature glyph.
    // The platform layout above often leaves Latin sequences split, so the merge happens here, on glyph
    // ids, whichever path produced them. Right-to-left runs keep their layout: their glyph order is
    // visual, not the logical order a ligature sequence is written in.
    private static GlyphRun ligate(GlyphRun run, FontFace face, int mask) {
        if (mask == 0 || run.rightToLeft() || run.size() < 2) {
            return run;
        }
        FontProgram program = face.program();
        int longest = program.ligatureLongest();
        if (longest < 2) {
            return run;
        }
        int n = run.size();
        int[] glyphs = new int[n];
        float[] xs = new float[n];
        float[] ys = new float[n];
        int[] clusters = new int[n];
        int m = 0;
        float offset = 0;
        boolean merged = false;
        int i = 0;
        while (i < n) {
            int bestLength = 0;
            int bestGlyph = 0;
            for (int len = Math.min(longest, n - i); len >= 2; len--) {
                List<Integer> seq = new ArrayList<>(len);
                for (int k = i; k < i + len; k++) {
                    seq.add(run.glyph(k));
                }
                int glyph = program.ligatureGlyph(seq, mask);
                if (glyph > 0) {
                    bestLength = len;
                    bestGlyph = glyph;
                    break;
                }
            }
            if (bestLength == 0) {
                glyphs[m] = run.glyph(i);
                xs[m] = run.x(i) + offset;
                ys[m] = run.y(i);
                clusters[m] = run.cluster(i);
                m++;
                i++;
                continue;
            }
            float end = i + bestLength < n ? run.x(i + bestLength) : run.advance();
            float consumed = Math.max(0, end - run.x(i));
            float own = 0;
            for (int k = i; k < i + bestLength; k++) {
                own += program.advanceOfGlyph(run.glyph(k));
            }
            float scale = own > 0 ? consumed / own : 1;
            float ligatureWidth = program.advanceOfGlyph(bestGlyph) * scale;
            glyphs[m] = bestGlyph;
            xs[m] = run.x(i) + offset;
            ys[m] = run.y(i);
            clusters[m] = run.cluster(i);
            m++;
            offset += ligatureWidth - consumed;
            merged = true;
            i += bestLength;
        }
        if (!merged) {
            return run;
        }
        return run.ligated(Arrays.copyOf(glyphs, m), Arrays.copyOf(xs, m), Arrays.copyOf(ys, m),
                Arrays.copyOf(clusters, m), run.advance() + offset);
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

    static GlyphRun simple(FontFace face, String text, boolean rightToLeft) {
        int count = text.codePointCount(0, text.length());
        int[] glyphs = new int[count];
        int[] clusters = new int[count];
        int[] advances = new int[count];
        int m = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (!FontFace.ignorable(cp) && cp != FontFace.SOFT_HYPHEN) {
                glyphs[m] = face.glyph(cp);
                advances[m] = face.advance(cp);
                clusters[m] = i;
                m++;
            }
            i += Character.charCount(cp);
        }
        int[] g = new int[m];
        int[] c = new int[m];
        float[] x = new float[m];
        float pen = 0;
        for (int k = 0; k < m; k++) {
            int from = rightToLeft ? m - 1 - k : k;
            g[k] = glyphs[from];
            c[k] = clusters[from];
            x[k] = pen;
            pen += advances[from];
        }
        GlyphRun run = new GlyphRun(face, text, rightToLeft, false, g, x, new float[m], c, pen);
        float k = face.glyphStretch(text);
        return k == 1 ? run : run.drawnAt(k);
    }
}
