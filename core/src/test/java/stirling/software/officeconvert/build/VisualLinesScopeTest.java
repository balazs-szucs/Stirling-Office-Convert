package stirling.software.officeconvert.build;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.layout.DocStats;
import stirling.software.officeconvert.layout.LineBuilder;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;

class VisualLinesScopeTest {

    private static final FontInfo TIMES = new FontInfo("Times New Roman", false, false, true, false, false,
            "NimbusRomNo9L-Regu", true);

    private static Paragraph filled(String style, String... rows) {
        List<Glyph> glyphs = new ArrayList<>();
        for (int r = 0; r < rows.length; r++) {
            float x = 72;
            for (char c : rows[r].toCharArray()) {
                glyphs.add(new Glyph(String.valueOf(c), x, 5f, 100 + 12 * r, 10, 7f, 2f, TIMES, 0, glyphs.size(),
                        2.5f, false, false));
                x += 5f;
            }
        }
        Paragraph p = new Paragraph();
        p.style = style;
        new RunBuilder(true, new DocStats(), true).fill(p, LineBuilder.build(glyphs), 0, 72, 540, 10);
        return p;
    }

    @Test
    void visualLinesAreKeptInNormalBodyParagraphsOnly() {
        Paragraph body = filled("Normal", "first visual line here", "second visual line follows");
        assertTrue(body.inlines.stream().anyMatch(in -> in instanceof Inline.Break), body.inlines.toString());

        Paragraph heading = filled("Heading1", "first visual line here", "second visual line follows");
        assertFalse(heading.inlines.stream().anyMatch(in -> in instanceof Inline.Break),
                heading.inlines.toString());

        Paragraph list = filled("ListParagraph", "first visual line here", "second visual line follows");
        assertFalse(list.inlines.stream().anyMatch(in -> in instanceof Inline.Break), list.inlines.toString());
    }
}
