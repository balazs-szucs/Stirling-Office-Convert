package stirling.software.officeconvert.topdf.html;

import java.util.Map;

import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.Picture;

/** Paints the CSS box around an image: padding, background, border and rounded corners. */
final class ImageBox {

    private ImageBox() {}

    static Inline frame(Map<String, String> d, Look look, Picture pic, float room) {
        float em = look.size;
        float padLeft = BoxCss.padding(d.get("padding-left"), em, room);
        float padTop = BoxCss.padding(d.get("padding-top"), em, room);
        float padRight = BoxCss.padding(d.get("padding-right"), em, room);
        float padBottom = BoxCss.padding(d.get("padding-bottom"), em, room);
        float[] border = {BoxCss.border(d, "top"), BoxCss.border(d, "right"), BoxCss.border(d, "bottom"),
                BoxCss.border(d, "left")};
        int[] borderColor = {borderColor(d, "top", look), borderColor(d, "right", look),
                borderColor(d, "bottom", look), borderColor(d, "left", look)};
        boolean uniform = true;
        for (int i = 1; i < 4; i++) {
            uniform &= Math.abs(border[i] - border[0]) < 0.01f && borderColor[i] == borderColor[0];
        }
        float edge = uniform ? border[0] : 0;
        int line = edge > 0 ? borderColor[0] : -1;
        Integer fill = Css.color(d.get("background-color"));
        boolean rounded = BoxCss.corner(d, look, pic.width, pic.height) > 0;
        if (padLeft + padTop + padRight + padBottom <= 0 && line < 0 && (fill == null || fill < 0) && !rounded) {
            return null;
        }
        float outsideX = padLeft + padRight + 2 * edge;
        float outsideY = padTop + padBottom + 2 * edge;
        boolean borderBox = "border-box".equalsIgnoreCase(d.getOrDefault("box-sizing", "").strip());
        if (borderBox) {
            Float cssW = BoxCss.boxLength(d.get("width"), look, room);
            Float cssH = BoxCss.boxLength(d.get("height"), look, room);
            if (cssW != null) {
                pic.width = Math.max(1, cssW - outsideX);
            }
            if (cssH != null) {
                pic.height = Math.max(1, cssH - outsideY);
            }
        }
        float width = pic.width + outsideX;
        float height = pic.height + outsideY;
        float radius = BoxCss.corner(d, look, width, height);
        Paragraph shown = new Paragraph();
        shown.lineRule = Paragraph.LineRule.AT_LEAST;
        shown.lineHeight = pic.height;
        shown.inlines.add(new Inline.Image(pic));
        return new Inline.FormControl(null, shown, width, height, padLeft + edge, padTop + edge, padRight + edge,
                padBottom + edge, fill == null || fill < 0 ? -1 : fill, line, edge, radius, false, 0, false, false);
    }

    private static int borderColor(Map<String, String> d, String side, Look look) {
        String v = d.get("border-" + side + "-color");
        Integer c = v == null ? null : Css.color(v);
        if (c == null) {
            String all = d.get("border-" + side);
            if (all != null) {
                c = BoxCss.shorthand(all).color();
            }
        }
        return c == null || c < 0 ? look.color : c;
    }
}
