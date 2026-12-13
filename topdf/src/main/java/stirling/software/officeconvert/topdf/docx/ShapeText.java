package stirling.software.officeconvert.topdf.docx;

import java.awt.Color;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.util.List;

import stirling.software.officeconvert.topdf.font.BidiRuns;
import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontMetrics;
import stirling.software.officeconvert.topdf.pdf.Fill;
import stirling.software.officeconvert.topdf.pdf.Gradient;
import stirling.software.officeconvert.topdf.pdf.TextStyle;

final class ShapeText {

    private static final float SIZE = 100;

    private ShapeText() {}

    // Classic WordArt (a VML text path, as in Word's watermarks) is set at the shape's height as its em size and its
    // advance is stretched to the shape's width, the baseline where the font's Windows ascent puts it. Slant warps
    // shear that band; a gradient fill or a letter outline is drawn from the glyph outlines, the text kept hidden
    static void wordArt(Drawing.WordArt a, float x, float y, float w, float h, List<Op> ops, Ctx ctx) {
        if (w <= 0 || h <= 0 || a.text().isEmpty()) {
            return;
        }
        FontFace face = ctx.fonts.face(a.family(), a.bold(), a.italic());
        float advance = face.width(a.text(), SIZE);
        if (advance <= 0) {
            return;
        }
        FontMetrics m = face.metrics();
        float em = Math.max(1, m.unitsPerEm());
        int cell = m.winAscent() + m.winDescent();
        float ascent = cell > 0 ? (float) m.winAscent() / cell : 0.8f;
        float[] first = face.inkBounds(a.text().codePointAt(0));
        float lead = first == null ? 0 : first[0] * SIZE / em;
        AffineTransform t = frame(a, x, y, w, h, advance, ascent, lead);
        boolean outlined = plain(a.text(), face);
        Shape glyphs = outlined && (a.outline() != null || a.shade() != null) ? glyphOutline(face, a.text(), em)
                : null;
        if (a.shadow() != null) {
            AffineTransform s = new AffineTransform(1, 0, 0, 1, a.shadow().dx(), a.shadow().dy());
            s.concatenate(t);
            Fill shadowFill = Fill.solid(a.shadow().color());
            if (glyphs != null) {
                ops.add(new Op.Path(s.createTransformedShape(glyphs), shadowFill, null));
            } else {
                TextStyle ss = TextStyle.of(face, SIZE).color(a.shadow().color());
                ops.add(new Op.Group(0, 0, s, null, List.of(new Op.Text(0, 0, a.text(), ss))));
            }
        }
        if (glyphs != null && a.shade() != null) {
            Fill fill = gradient(a.shade(), x, y, w, h, a.fill());
            ops.add(new Op.Path(t.createTransformedShape(glyphs), fill, a.outline()));
            TextStyle hidden = TextStyle.of(face, SIZE).color(a.fill() == null ? Color.BLACK : a.fill());
            ops.add(new Op.Group(0, 0, t, null, List.of(new Op.HiddenGlyphs(0, 0, face.shape(a.text(), false),
                    hidden))));
            return;
        }
        if (a.fill() != null) {
            Color c = a.shade() != null && !a.shade().stops().isEmpty()
                    ? new Gradient(Gradient.Kind.LINEAR, 0, 0, 1, 0, 0, a.shade().stops()).average() : a.fill();
            TextStyle style = TextStyle.of(face, SIZE).color(c);
            ops.add(new Op.Group(0, 0, t, null, List.of(new Op.Text(0, 0, a.text(), style))));
        }
        if (glyphs != null && a.outline() != null) {
            ops.add(new Op.Path(t.createTransformedShape(glyphs), null, a.outline()));
        }
    }

    // The stretch every WordArt shares, with a slant warp shearing the baseline across the box by its adjustment
    private static AffineTransform frame(Drawing.WordArt a, float x, float y, float w, float h, float advance,
            float ascent, float lead) {
        float sx = w / advance;
        if (!a.warp().equals("textSlantUp") && !a.warp().equals("textSlantDown")) {
            AffineTransform t = new AffineTransform();
            t.translate(x, y + h * ascent);
            t.scale(sx, h / SIZE);
            t.translate(-lead, 0);
            return t;
        }
        float dy = Math.max(0, Math.min(1, a.adj())) * h;
        float band = Math.max(1, h - dy);
        double shear = (a.warp().equals("textSlantUp") ? -dy : dy) / (double) advance;
        float top = a.warp().equals("textSlantUp") ? dy : 0;
        return new AffineTransform(sx, shear, 0, band / SIZE, x - lead * sx,
                y + top + band * ascent - shear * lead);
    }

    // Glyph outlines follow the text only where shaping keeps one glyph per letter in reading order
    private static boolean plain(String text, FontFace face) {
        if (BidiRuns.needed(text) || FontFace.needsShaping(text)) {
            return false;
        }
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (!Character.isWhitespace(cp) && !face.covers(cp)) {
                return false;
            }
            i += Character.charCount(cp);
        }
        return true;
    }

    private static Fill gradient(Drawing.Shade shade, float x, float y, float w, float h, Color fallback) {
        try {
            float cx = x + w / 2;
            float cy = y + h / 2;
            if (shade.path() != null) {
                float r = (float) Math.hypot(w, h) / 2;
                return Fill.of(Gradient.radial(cx, cy, Math.max(0.1f, r), shade.stops()));
            }
            double ang = Math.toRadians(shade.angle());
            float dx = (float) Math.cos(ang);
            float dy = (float) Math.sin(ang);
            float half = (Math.abs(w * dx) + Math.abs(h * dy)) / 2;
            return Fill.of(Gradient.linear(cx - dx * half, cy - dy * half, cx + dx * half, cy + dy * half,
                    shade.stops()));
        } catch (IllegalArgumentException e) {
            return Fill.solid(fallback == null ? Color.BLACK : fallback);
        }
    }

    private static Path2D glyphOutline(FontFace face, String text, float em) {
        Path2D out = new Path2D.Float();
        float pen = 0;
        float scale = SIZE / em;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            int glyph = face.covers(cp) ? face.glyph(cp) : 0;
            Shape g = glyph > 0 ? face.glyphOutline(glyph) : null;
            if (g != null) {
                float skew = face.syntheticItalic() ? 0.2126f * scale : 0;
                out.append(new AffineTransform(scale * face.glyphScale(cp), 0, -skew, scale, pen, 0)
                        .createTransformedShape(g), false);
            }
            pen += face.advance(cp, SIZE);
        }
        return out;
    }
}
