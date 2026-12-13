package stirling.software.officeconvert.topdf.docx;

import java.awt.Color;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.util.List;

import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.GlyphRun;
import stirling.software.officeconvert.topdf.pdf.Fill;
import stirling.software.officeconvert.topdf.pdf.PdfCanvas;
import stirling.software.officeconvert.topdf.pdf.TextStyle;

// The copies behind a run that Word draws for w:shadow, w:emboss and w:imprint (engraved). They are the
// glyph outlines filled and offset, never a second copy of the text, so extraction still reads the run once.
// w:outline itself is drawn by the text style (stroke only); a DrawingML a:effectLst a:glow in run
// properties is not drawn at all, and colour emoji take none of these effects
final class TextEffects {

    private static final Color SHADOW = new Color(0x808080);

    private TextEffects() {}

    static boolean any(Look look) {
        return look != null && (look.shadow() || look.emboss() || look.imprint());
    }

    // Copies for an unshaped run, placed at x on the baseline, before the run itself is drawn
    static void paint(List<Op> ops, Look look, String text, TextStyle style, float x, float baseline) {
        if (!any(look) || text.isEmpty()) {
            return;
        }
        FontFace face = style.face();
        float scale = style.size() / face.unitsPerEm();
        float th = style.horizontalScale() / 100f;
        float skew = face.syntheticItalic() ? PdfCanvas.ITALIC_SKEW : 0;
        Path2D path = new Path2D.Float();
        float pen = x;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int glyph = face.covers(cp) ? face.glyph(cp) : 0;
            Shape g = glyph > 0 ? face.glyphOutline(glyph) : null;
            if (g != null) {
                AffineTransform t = new AffineTransform(scale * th, 0, -skew * scale, scale, pen, baseline);
                path.append(t.createTransformedShape(g), false);
            }
            pen += face.advance(cp) * scale * th + style.charSpacing()
                    + (cp == ' ' ? style.wordSpacing() : 0);
            i += Character.charCount(cp);
        }
        copies(ops, look, path, style.size());
    }

    // Copies for a shaped run, glyph by glyph at the positions the shaper gave them
    static void paintRun(List<Op> ops, Look look, GlyphRun run, TextStyle style, float x, float baseline) {
        if (!any(look) || run.size() == 0) {
            return;
        }
        FontFace face = run.face();
        float scale = style.size() / face.unitsPerEm();
        float th = style.horizontalScale() / 100f;
        float tz = th * run.stretch();
        float rise = scale;
        float skew = face.syntheticItalic() ? PdfCanvas.ITALIC_SKEW : 0;
        Path2D path = new Path2D.Float();
        for (int i = 0; i < run.size(); i++) {
            int glyph = run.glyph(i);
            Shape g = glyph > 0 ? face.glyphOutline(glyph) : null;
            if (g == null) {
                continue;
            }
            float gx = run.x(i) * scale * th;
            float gy = run.y(i) * rise;
            float originX = x + gx + skew * gy;
            float originY = baseline - gy;
            AffineTransform t = new AffineTransform(tz * scale, 0, -skew * scale, scale, originX, originY);
            path.append(t.createTransformedShape(g), false);
        }
        copies(ops, look, path, style.size());
    }

    // Word's shadow is a hard grey copy down and to the right; embossed type is raised, so its light edge
    // falls up-left and its dark edge down-right, and engraved type (imprint) presses the same edges in
    private static void copies(List<Op> ops, Look look, Path2D path, float size) {
        if (path.getBounds2D().isEmpty()) {
            return;
        }
        if (look.shadow()) {
            float d = Math.max(1.5f, Math.min(4f, size * 0.06f));
            ops.add(new Op.Path(offset(path, d, d), Fill.solid(SHADOW), null));
        }
        if (look.emboss()) {
            float d = Math.max(0.8f, Math.min(2f, size * 0.035f));
            ops.add(new Op.Path(offset(path, d, d), Fill.solid(Color.BLACK), null));
            ops.add(new Op.Path(offset(path, -d, -d), Fill.solid(Color.WHITE), null));
        }
        if (look.imprint()) {
            float d = Math.max(0.8f, Math.min(2f, size * 0.035f));
            ops.add(new Op.Path(offset(path, -d, -d), Fill.solid(Color.BLACK), null));
            ops.add(new Op.Path(offset(path, d, d), Fill.solid(Color.WHITE), null));
        }
    }

    private static Shape offset(Path2D path, float dx, float dy) {
        return AffineTransform.getTranslateInstance(dx, dy).createTransformedShape(path);
    }
}
