package stirling.software.officeconvert.model;

public record RunStyle(
        String font,
        float size,
        boolean bold,
        boolean italic,
        boolean underline,
        boolean strike,
        int rgb,
        int highlight,
        int vertAlign,
        boolean symbol,
        float spacing,
        int scale,
        boolean smallCaps,
        int border,
        float lineHeight,
        String math,
        float wordSpacing) {

    public RunStyle(String font, float size, boolean bold, boolean italic, boolean underline, boolean strike,
            int rgb, int highlight, int vertAlign, boolean symbol, float spacing, int scale, boolean smallCaps,
            int border, float lineHeight, String math) {
        this(font, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale, smallCaps,
                border, lineHeight, math, 0f);
    }

    public RunStyle(String font, float size, boolean bold, boolean italic, boolean underline, boolean strike,
            int rgb, int highlight, int vertAlign, boolean symbol, float spacing, int scale, boolean smallCaps,
            int border, float lineHeight) {
        this(font, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale, smallCaps,
                border, lineHeight, null, 0f);
    }

    public RunStyle(String font, float size, boolean bold, boolean italic, boolean underline, boolean strike,
            int rgb, int highlight, int vertAlign, boolean symbol, float spacing, int scale, boolean smallCaps,
            int border) {
        this(font, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale, smallCaps,
                border, 0f);
    }

    public RunStyle(String font, float size, boolean bold, boolean italic, boolean underline, boolean strike,
            int rgb, int highlight, int vertAlign, boolean symbol, float spacing, int scale, boolean smallCaps) {
        this(font, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale, smallCaps, -1);
    }

    public RunStyle(String font, float size, boolean bold, boolean italic, boolean underline, boolean strike,
            int rgb, int highlight, int vertAlign, boolean symbol) {
        this(font, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, 0f, 100, false);
    }

    public RunStyle(String font, float size, boolean bold, boolean italic, boolean underline, boolean strike,
            int rgb, int highlight, int vertAlign, boolean symbol, float spacing, int scale) {
        this(font, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale, false);
    }

    public RunStyle withFont(String f) {
        return new RunStyle(f, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale, smallCaps, border, lineHeight, math, wordSpacing);
    }

    public RunStyle withSize(float s) {
        return new RunStyle(font, s, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale, smallCaps, border, lineHeight, math, wordSpacing);
    }

    public RunStyle withBorder(int b) {
        return new RunStyle(font, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale, smallCaps, b, lineHeight, math, wordSpacing);
    }

    public RunStyle withVertAlign(int v) {
        return new RunStyle(font, size, bold, italic, underline, strike, rgb, highlight, v, symbol, spacing, scale, smallCaps, border, lineHeight, math, wordSpacing);
    }

    public RunStyle withLineHeight(float l) {
        return new RunStyle(font, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale, smallCaps, border, l, math, wordSpacing);
    }

    public RunStyle withWordSpacing(float w) {
        if (w == wordSpacing) {
            return this;
        }
        return new RunStyle(font, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale,
                smallCaps, border, lineHeight, math, w);
    }

    public RunStyle withMath(String m) {
        if (java.util.Objects.equals(m, math)) {
            return this;
        }
        return new RunStyle(font, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale,
                smallCaps, border, lineHeight, m, wordSpacing);
    }
}
