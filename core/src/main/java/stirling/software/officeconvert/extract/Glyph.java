package stirling.software.officeconvert.extract;

public final class Glyph {

    public final String text;
    public final float x;
    public final float width;
    public final float baseline;
    public final float size;
    public final float ascent;
    public final float descent;
    public final FontInfo font;
    public final int rgb;
    public final int seq;
    public final float spaceWidth;

    public boolean bold;
    public boolean italic;
    public boolean underline;
    public boolean strike;
    public int highlightRgb = -1;
    public int boxRgb = -1;
    public String link;
    public int footnote = -1;
    public int vertAlign;

    public float hscale = 1f;

    public boolean upright;

    public boolean invisible;

    // Tr 7 (invisible-clip) glyph that no later paint filled: its letters only shaped a clip.
    public boolean clipOnly;

    public IconShape icon;

    public String math;

    // Ink centre below the baseline for TeX math glyphs that hang from it (big delimiters, radicals).
    public float hang = Float.NaN;

    public Glyph(
            String text,
            float x,
            float width,
            float baseline,
            float size,
            float ascent,
            float descent,
            FontInfo font,
            int rgb,
            int seq,
            float spaceWidth,
            boolean bold,
            boolean italic) {
        this.text = text;
        this.x = x;
        this.width = width;
        this.baseline = baseline;
        this.size = size;
        this.ascent = ascent;
        this.descent = descent;
        this.font = font;
        this.rgb = rgb;
        this.seq = seq;
        this.spaceWidth = spaceWidth;
        this.bold = bold;
        this.italic = italic;
    }

    public Glyph scaled(float k) {
        Glyph g = new Glyph(text, x * k, width * k, baseline * k, size * k, ascent * k, descent * k, font, rgb, seq,
                spaceWidth * k, bold, italic);
        g.underline = underline;
        g.strike = strike;
        g.highlightRgb = highlightRgb;
        g.boxRgb = boxRgb;
        g.link = link;
        g.footnote = footnote;
        g.vertAlign = vertAlign;
        g.hscale = hscale;
        g.invisible = invisible;
        g.clipOnly = clipOnly;
        g.icon = icon == null ? null : new IconShape(icon.scaled(k), icon.rgb(), icon.key() + "|" + k);
        g.math = math;
        g.hang = hang * k;
        return g;
    }

    Glyph withText(String replacement) {
        return copy(replacement, rgb);
    }

    Glyph withColour(int colour) {
        return copy(text, colour);
    }

    private Glyph copy(String replacement, int colour) {
        Glyph g = new Glyph(replacement, x, width, baseline, size, ascent, descent, font, colour, seq, spaceWidth, bold,
                italic);
        g.underline = underline;
        g.strike = strike;
        g.highlightRgb = highlightRgb;
        g.boxRgb = boxRgb;
        g.link = link;
        g.footnote = footnote;
        g.vertAlign = vertAlign;
        g.hscale = hscale;
        g.upright = upright;
        g.invisible = invisible;
        g.clipOnly = clipOnly;
        g.icon = icon;
        g.math = math;
        g.hang = hang;
        return g;
    }

    public float right() {
        return x + width;
    }

    public float top() {
        return baseline - ascent;
    }

    public float bottom() {
        return baseline + descent;
    }

    public float centreX() {
        return x + width / 2f;
    }

    public boolean isSpace() {
        for (int i = 0; i < text.length(); i++) {
            if (!Character.isWhitespace(text.charAt(i)) && text.charAt(i) != ' ') {
                return false;
            }
        }
        return true;
    }

    @Override
    public String toString() {
        return text + "@" + x + "," + baseline;
    }
}
