package stirling.software.officeconvert.text;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;

/** Short runs inside a paragraph: a same-size letter is text and stays; only a run far larger than the
 * paragraph's own size (a watermark glyph) is dropped. */
class TextRunDropTest {

    private static final RunStyle PLAIN = new RunStyle("Arial", 10, false, false, false, false, 0, -1, 0, false);
    private static final RunStyle ITALIC = new RunStyle("Arial", 10, false, true, false, false, 0, -1, 0, false);
    private static final RunStyle HUGE = PLAIN.withSize(30);

    private static String paragraphText(Paragraph p) {
        StringBuilder sb = new StringBuilder();
        new TextBlocks().paragraph(sb, p, new ArrayList<>());
        return sb.toString();
    }

    private static Paragraph of(Inline... inlines) {
        Paragraph p = new Paragraph();
        p.inlines.addAll(java.util.List.of(inlines));
        return p;
    }

    @Test
    void aShortSameSizeRunBetweenLettersIsKept() {
        String out = paragraphText(of(new Inline.Text("ban", PLAIN, null, -1),
                new Inline.Text("a", ITALIC, null, -1), new Inline.Text("na split", PLAIN, null, -1)));
        assertTrue(out.contains("banana split"), out);
    }

    @Test
    void aHugeShortRunBetweenWordsIsDroppedAsWatermark() {
        String out = paragraphText(of(new Inline.Text("leading body words here ", PLAIN, null, -1),
                new Inline.Text("X", HUGE, null, -1), new Inline.Text("trailing body words", PLAIN, null, -1)));
        assertFalse(out.contains("X"), out);
        assertTrue(out.contains("leading body words here trailing body words"), out);
    }
}
