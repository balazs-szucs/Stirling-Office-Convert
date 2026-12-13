package stirling.software.officeconvert.pptx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.Paragraph.Align;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Scripts;
import stirling.software.officeconvert.slides.Frame;
import stirling.software.officeconvert.slides.Slide;
import stirling.software.officeconvert.slides.TextPara;
import stirling.software.officeconvert.slides.TextShape;

class PptxAutofitXmlTest {

    private static TextShape shape(Frame frame, boolean wrap, boolean title, boolean vertical, int lines,
            float textWidth) {
        Paragraph p = new Paragraph();
        p.sourceLines = lines;
        p.textWidth = textWidth;
        p.inlines.add(new Inline.Text("Autofit probe text",
                new RunStyle("Calibri", 20, false, false, false, false, 0, -1, 0, false, 0f, 100, false), null, -1));
        TextPara para = new TextPara(p, Align.LEFT, 0, 0, 0, 24, 0, 20, 20, 20, null, Set.of());
        return new TextShape(frame, List.of(para), 0, 0, 0, -1, -1, 0, 0, wrap, title, vertical, false);
    }

    private static String xml(TextShape shape) {
        Slide slide = new Slide(1, -1, List.of(shape));
        return new SlideXml(slide, page -> 1, new HashMap<>(), new Scripts.Profile()).xml(slide);
    }

    @Test
    void textThatFitsShrinksOnOverflowInsteadOfGrowingTheShape() {
        String x = xml(shape(new Frame(0, 0, 400, 100), false, false, false, 2, 300));
        assertTrue(x.contains("<a:normAutofit/>"), x);
        assertFalse(x.contains("spAutoFit"), x);
        assertFalse(x.contains("noAutofit"), x);
    }

    @Test
    void aTitleThatFitsAlsoUsesNormAutofit() {
        String x = xml(shape(new Frame(0, 0, 400, 100), false, true, false, 2, 300));
        assertTrue(x.contains("<a:normAutofit/>"), x);
        assertFalse(x.contains("noAutofit"), x);
    }

    @Test
    void heightOverflowSplitsTheScaleBetweenFontAndLineSpacing() {
        // 4 lines at 24pt pitch need 96pt in a 48pt frame: fontScale sqrt(0.5),
        // lnSpcReduction the same share, so the product is the fitting ratio.
        String x = xml(shape(new Frame(0, 0, 400, 48), true, false, false, 4, 300));
        assertTrue(x.contains("<a:normAutofit fontScale=\"70711\" lnSpcReduction=\"29289\"/>"), x);
    }

    @Test
    void widthOverflowOnANoWrapLineShrinksOnlyTheFont() {
        // 400pt of text in a 200pt frame: fontScale 50000, no spacing reduction.
        String x = xml(shape(new Frame(0, 0, 200, 100), false, false, false, 1, 400));
        assertTrue(x.contains("<a:normAutofit fontScale=\"50000\"/>"), x);
        assertFalse(x.contains("lnSpcReduction"), x);
    }

    @Test
    void wrappedTextDoesNotShrinkForWidthAlone() {
        String x = xml(shape(new Frame(0, 0, 200, 200), true, false, false, 2, 400));
        assertTrue(x.contains("<a:normAutofit/>"), x);
        assertEquals(1, x.split("normAutofit", -1).length - 1);
    }

    @Test
    void verticalTextScalesAgainstTheFrameWidth() {
        String x = xml(shape(new Frame(0, 0, 48, 400), false, false, true, 4, 300));
        assertTrue(x.contains("<a:normAutofit fontScale=\"70711\" lnSpcReduction=\"29289\"/>"), x);
    }
}
