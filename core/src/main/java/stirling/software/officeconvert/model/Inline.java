package stirling.software.officeconvert.model;

import java.util.List;

public sealed interface Inline {

    record Text(String text, RunStyle style, String link, int anchorPage) implements Inline {}

    record Tab(RunStyle style) implements Inline {}

    record Break() implements Inline {}

    record ColumnBreak() implements Inline {}

    record PageBreak() implements Inline {}

    record PageNumber(RunStyle style, boolean total) implements Inline {}

    record RunningText(String name, String fallback, RunStyle style) implements Inline {}

    record Image(Picture picture) implements Inline {}

    record FootnoteRef(int id, String marker, boolean custom, RunStyle style) implements Inline {}

    record FootnoteMark(String marker, boolean custom, RunStyle style) implements Inline {}

    record TextBox(
            float x,
            float y,
            float width,
            float height,
            int fillRgb,
            float insetLeft,
            float insetRight,
            float wrapGap,
            List<Paragraph> paragraphs,
            int lineRgb,
            float lineWidth,
            boolean rounded,
            boolean overlay,
            int direction,
            int groundRgb,
            boolean upright,
            float rotation,
            boolean fromParagraph,
            boolean grow,
            float fillAlpha,
            float lineAlpha)
            implements Inline {

        public TextBox {
            fillAlpha = Math.max(0, Math.min(1, Float.isFinite(fillAlpha) ? fillAlpha : 1));
            lineAlpha = Math.max(0, Math.min(1, Float.isFinite(lineAlpha) ? lineAlpha : 1));
        }

        public TextBox(float x, float y, float width, float height, int fillRgb, float insetLeft, float insetRight,
                float wrapGap, List<Paragraph> paragraphs, int lineRgb, float lineWidth, boolean rounded, boolean overlay,
                int direction, int groundRgb, boolean upright) {
            this(x, y, width, height, fillRgb, insetLeft, insetRight, wrapGap, paragraphs, lineRgb, lineWidth, rounded,
                    overlay, direction, groundRgb, upright, 0, false, false, 1, 1);
        }

        public TextBox(float x, float y, float width, float height, int fillRgb, float insetLeft, float insetRight,
                float wrapGap, List<Paragraph> paragraphs, int lineRgb, float lineWidth, boolean rounded, boolean overlay) {
            this(x, y, width, height, fillRgb, insetLeft, insetRight, wrapGap, paragraphs, lineRgb, lineWidth, rounded,
                    overlay, 0, -1, false, 0, false, false, 1, 1);
        }

        public TextBox(float x, float y, float width, float height, int fillRgb, float insetLeft, float insetRight,
                float wrapGap, List<Paragraph> paragraphs, int lineRgb, float lineWidth, boolean rounded, boolean overlay,
                int direction) {
            this(x, y, width, height, fillRgb, insetLeft, insetRight, wrapGap, paragraphs, lineRgb, lineWidth, rounded,
                    overlay, direction, -1, false, 0, false, false, 1, 1);
        }
    }

    record FormControl(FormField field, Paragraph shown, float width, float height, float insetLeft, float insetTop,
            float insetRight, float insetBottom, int fillRgb, int lineRgb, float lineWidth, float radius,
            boolean ellipse, float lower, boolean grows, boolean top, float fillAlpha, float lineAlpha)
            implements Inline {

        public FormControl {
            fillAlpha = Math.max(0, Math.min(1, Float.isFinite(fillAlpha) ? fillAlpha : 1));
            lineAlpha = Math.max(0, Math.min(1, Float.isFinite(lineAlpha) ? lineAlpha : 1));
        }

        public FormControl(FormField field, Paragraph shown, float width, float height, float insetLeft, float insetTop,
                float insetRight, float insetBottom, int fillRgb, int lineRgb, float lineWidth, float radius,
                boolean ellipse, float lower, boolean grows, boolean top) {
            this(field, shown, width, height, insetLeft, insetTop, insetRight, insetBottom, fillRgb, lineRgb, lineWidth,
                    radius, ellipse, lower, grows, top, 1, 1);
        }
    }

    record Shape(float x, float y, float width, float height, int rgb, int lineRgb, float lineWidth, boolean rounded,
            boolean ellipse, boolean fromParagraph, int z, float radius, float alpha, float lineAlpha)
            implements Inline {

        public Shape {
            alpha = Math.max(0, Math.min(1, Float.isFinite(alpha) ? alpha : 1));
            lineAlpha = Math.max(0, Math.min(1, Float.isFinite(lineAlpha) ? lineAlpha : 1));
        }

        public Shape(float x, float y, float width, float height, int rgb, int lineRgb, float lineWidth, boolean rounded,
                boolean ellipse, boolean fromParagraph, int z) {
            this(x, y, width, height, rgb, lineRgb, lineWidth, rounded, ellipse, fromParagraph, z, 0, 1, 1);
        }

        public Shape(float x, float y, float width, float height, int rgb) {
            this(x, y, width, height, rgb, -1, 0, false, false, false, 0, 0, 1, 1);
        }

        public Shape(float x, float y, float width, float height, int rgb, int lineRgb, float lineWidth, boolean rounded) {
            this(x, y, width, height, rgb, lineRgb, lineWidth, rounded, false, false, 0, 0, 1, 1);
        }

        public Shape riding(float offset) {
            return new Shape(x, offset, width, height, rgb, lineRgb, lineWidth, rounded, ellipse, true, z, radius,
                    alpha, lineAlpha);
        }

        public float corner() {
            return Math.min(radius > 0 ? radius : Stacking.CORNER, Math.min(width, height) / 2);
        }
    }
}
