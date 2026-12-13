package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.model.RunStyle;

class HtmlTextSpacingTest {

    private static RunStyle style(float spacing) {
        return new RunStyle("Times New Roman", 12, false, false, false, false, 0, -1, 0, false, spacing, 100);
    }

    @Test
    void aStylesheetRunKeepsItsLetterSpacing() {
        assertTrue(HtmlText.css(style(2)).contains(";letter-spacing:2pt"), HtmlText.css(style(2)));
        assertTrue(HtmlText.css(style(-1.5f)).contains(";letter-spacing:-1.5pt"), HtmlText.css(style(-1.5f)));
    }

    @Test
    void anUnspacedStylesheetRunHasNoLetterSpacing() {
        assertFalse(HtmlText.css(style(0)).contains("letter-spacing"), HtmlText.css(style(0)));
    }

    @Test
    void aRunDiffersFromItsBaseByItsOwnSpacing() {
        assertEquals("letter-spacing:-1.5pt;", HtmlText.diff(style(-1.5f), style(0), false));
        assertEquals("letter-spacing:2pt;", HtmlText.diff(style(2), style(2), false));
    }

    @Test
    void anUnspacedRunInsideASpacedStyleResetsToNormal() {
        assertEquals("letter-spacing:normal;", HtmlText.diff(style(0), style(2), false));
    }
}
