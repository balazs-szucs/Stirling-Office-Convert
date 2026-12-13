package stirling.software.officeconvert.topdf.ppt;

import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.font.TextLayout;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.poi.hslf.usermodel.HSLFGroupShape;
import org.apache.poi.hslf.usermodel.HSLFShape;
import org.apache.poi.hslf.usermodel.HSLFSheet;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.hslf.usermodel.HSLFTextParagraph;
import org.apache.poi.hslf.usermodel.HSLFTextRun;
import org.apache.poi.hslf.usermodel.HSLFTextShape;
import org.apache.poi.sl.usermodel.TextParagraph.TextAlign;
import org.apache.poi.sl.usermodel.TextShape.TextDirection;
import org.apache.poi.util.Units;

// POI's text layout honours the vertical part of a shape's text anchor but never its horizontal centring
// (TEXT__ANCHORTEXT values 3/4/5/8/9), so a centred shape's text sits at the left edge. Widening both
// insets by half the spare width moves a left-aligned block right and a right-aligned block left by the
// same amount, which is the block centring PowerPoint and LibreOffice apply; centred paragraphs and
// wrapped text (whose widest line fills the box) are left where they were.
final class CenteredText {

    private static final int MAX_DEPTH = 64;

    private static final FontRenderContext FRC = new FontRenderContext(null, true, true);

    private CenteredText() {}

    static void apply(HSLFSlideShow ppt) {
        Map<String, Font> fonts = new HashMap<>();
        for (HSLFSheet sheet : ppt.getSlides()) {
            shapes(sheet.getShapes(), 0, fonts);
        }
        for (HSLFSheet sheet : ppt.getSlideMasters()) {
            shapes(sheet.getShapes(), 0, fonts);
        }
        for (HSLFSheet sheet : ppt.getTitleMasters()) {
            shapes(sheet.getShapes(), 0, fonts);
        }
    }

    private static void shapes(List<HSLFShape> list, int depth, Map<String, Font> fonts) {
        if (list == null || depth > MAX_DEPTH) {
            return;
        }
        for (HSLFShape s : list) {
            if (s instanceof HSLFGroupShape group) {
                shapes(group.getShapes(), depth + 1, fonts);
            } else if (s instanceof HSLFTextShape t) {
                shape(t, fonts);
            }
        }
    }

    private static void shape(HSLFTextShape t, Map<String, Font> fonts) {
        try {
            if (!t.isHorizontalCentered()) {
                return;
            }
            TextDirection dir = t.getTextDirection();
            if (dir == TextDirection.VERTICAL || dir == TextDirection.VERTICAL_270
                    || dir == TextDirection.STACKED) {
                return;
            }
            Rectangle2D anchor = t.getAnchor();
            List<HSLFTextParagraph> paras = t.getTextParagraphs();
            if (anchor == null || paras == null || paras.isEmpty() || anchor.getWidth() <= 0) {
                return;
            }
            double leftInset = t.getLeftInset();
            double rightInset = t.getRightInset();
            double areaW = anchor.getWidth() - leftInset - rightInset;
            if (!(areaW > 1)) {
                return;
            }
            boolean wrap = t.getWordWrap();
            double blockMin = Double.POSITIVE_INFINITY;
            double blockMax = Double.NEGATIVE_INFINITY;
            boolean anyLeft = false;
            boolean anyRight = false;
            for (HSLFTextParagraph para : paras) {
                TextAlign align = para.getTextAlign();
                if (align == TextAlign.RIGHT) {
                    anyRight = true;
                } else if (align != TextAlign.CENTER) {
                    anyLeft = true;
                }
                double leftMargin = margin(para.getLeftMargin(), para.getIndentLevel());
                double indent = margin(para.getIndent(), para.getIndentLevel());
                double paraMin = para.isBullet() ? Math.min(leftMargin, indent) : leftMargin;
                for (double lineW : lines(para, fonts)) {
                    double extentL;
                    double extentR;
                    if (wrap && lineW + leftMargin > areaW && areaW - leftMargin > 0) {
                        extentL = paraMin;
                        extentR = areaW;
                    } else if (align == TextAlign.CENTER) {
                        extentL = leftMargin + (areaW - lineW - leftMargin) / 2;
                        extentR = extentL + lineW;
                    } else if (align == TextAlign.RIGHT) {
                        extentL = leftMargin + areaW - lineW;
                        extentR = leftMargin + areaW;
                    } else {
                        extentL = paraMin;
                        extentR = leftMargin + lineW;
                    }
                    blockMin = Math.min(blockMin, extentL);
                    blockMax = Math.max(blockMax, extentR);
                }
            }
            if (!Double.isFinite(blockMin) || !Double.isFinite(blockMax)) {
                return;
            }
            double shift = (areaW - (blockMax - blockMin)) / 2 - blockMin;
            double d = anyRight && !anyLeft ? -shift : shift;
            if (!(Math.abs(d) > 0.5)) {
                return;
            }
            d = Math.max(d, -Math.min(leftInset, rightInset));
            d = Math.min(d, (areaW - 1) / 2);
            if (d == 0) {
                return;
            }
            t.setLeftInset(leftInset + d);
            t.setRightInset(rightInset + d);
        } catch (RuntimeException ignored) {
            return;
        }
    }

    private static double margin(Double value, int level) {
        return value == null ? Units.toPoints(347663L * level) : value;
    }

    // The width of each unwrapped line of a paragraph, split where a run breaks the line
    private static List<Double> lines(HSLFTextParagraph para, Map<String, Font> fonts) {
        List<Double> out = new ArrayList<>();
        double line = 0;
        boolean seen = false;
        List<HSLFTextRun> runs = para.getTextRuns();
        if (runs != null) {
            for (HSLFTextRun run : runs) {
                String text = run.getRawText();
                if (text == null) {
                    continue;
                }
                Font font = font(run, para, fonts);
                int start = 0;
                for (int i = 0; i <= text.length(); i++) {
                    char c = i < text.length() ? text.charAt(i) : '\n';
                    if (c == '\n' || c == '\u000b' || c == '\r') {
                        if (i > start) {
                            line += width(text.substring(start, i), font);
                            seen = true;
                        }
                        out.add(line);
                        line = 0;
                        start = i + 1;
                    }
                }
            }
        }
        if (seen || out.isEmpty()) {
            out.add(line);
        }
        return out;
    }

    private static double width(String text, Font font) {
        return new TextLayout(text.replace("\t", "    "), font, FRC).getAdvance();
    }

    private static Font font(HSLFTextRun run, HSLFTextParagraph para, Map<String, Font> fonts) {
        String family = run.getFontFamily();
        if (family == null || family.isBlank()) {
            family = para.getDefaultFontFamily();
        }
        if (family == null || family.isBlank()) {
            family = "SansSerif";
        }
        Double size = run.getFontSize();
        if (size == null) {
            size = para.getDefaultFontSize();
        }
        double pts = size == null || !(size > 0) ? 18 : size;
        if (run.getSuperscript() != 0) {
            pts *= 0.6;
        }
        int style = (run.isBold() ? Font.BOLD : 0) | (run.isItalic() ? Font.ITALIC : 0);
        int px = Math.max(1, (int) Math.round(pts));
        String key = family + '\u0000' + style + '\u0000' + px;
        final String fam = family;
        final int sty = style;
        final int pxv = px;
        return fonts.computeIfAbsent(key, k -> new Font(fam, sty, pxv));
    }
}
