package stirling.software.officeconvert.model;

import java.util.List;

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
        List<TextShadow> shadows) {

    public RunStyle {
        shadows = shadows == null ? List.of() : List.copyOf(shadows);
    }

    public RunStyle(String font, float size, boolean bold, boolean italic, boolean underline, boolean strike,
            int rgb, int highlight, int vertAlign, boolean symbol, float spacing, int scale, boolean smallCaps,
            int border, float lineHeight, String math) {
        this(font, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale, smallCaps,
                border, lineHeight, math, List.of());
    }

    public RunStyle(String font, float size, boolean bold, boolean italic, boolean underline, boolean strike,
            int rgb, int highlight, int vertAlign, boolean symbol, float spacing, int scale, boolean smallCaps,
            int border, float lineHeight) {
        this(font, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale, smallCaps,
                border, lineHeight, null);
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
        return new RunStyle(f, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale, smallCaps, border, lineHeight, math, shadows);
    }

    public RunStyle withSize(float s) {
        return new RunStyle(font, s, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale, smallCaps, border, lineHeight, math, shadows);
    }

    public RunStyle withBorder(int b) {
        return new RunStyle(font, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale, smallCaps, b, lineHeight, math, shadows);
    }

    public RunStyle withVertAlign(int v) {
        return new RunStyle(font, size, bold, italic, underline, strike, rgb, highlight, v, symbol, spacing, scale, smallCaps, border, lineHeight, math, shadows);
    }

    public RunStyle withLineHeight(float l) {
        return new RunStyle(font, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale, smallCaps, border, l, math, shadows);
    }

    public RunStyle withShadows(List<TextShadow> list) {
        if (java.util.Objects.equals(shadows, list == null ? List.of() : List.copyOf(list))) {
            return this;
        }
        return new RunStyle(font, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale,
                smallCaps, border, lineHeight, math, list);
    }

    public RunStyle withMath(String m) {
        if (java.util.Objects.equals(m, math)) {
            return this;
        }
        return new RunStyle(font, size, bold, italic, underline, strike, rgb, highlight, vertAlign, symbol, spacing, scale,
                smallCaps, border, lineHeight, m, shadows);
    }
}
