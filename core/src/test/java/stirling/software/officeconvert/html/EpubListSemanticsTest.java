package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;

/** EPUB lists must be lists (`<ol>`/`<ul>`/`<li>`), not labelled paragraphs (mammoth #167/#479 semantics). */
class EpubListSemanticsTest {

    private static final RunStyle TEXT = new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false);

    private static Paragraph para(String text) {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text(text, TEXT, null, -1));
        p.sourceTop = 100;
        return p;
    }

    private static Paragraph item(String text, int numId, int level) {
        Paragraph p = para(text);
        p.list = new Paragraph.ListRef(numId, level);
        p.style = "ListParagraph";
        return p;
    }

    private static String chapter(Numbering numbering, List<Paragraph> blocks) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        EpubWriter w = new EpubWriter(out, Pictures.COMPACT);
        StyleSheet styles = new StyleSheet(TEXT);
        styles.use("ListParagraph", TEXT);
        w.begin(styles, null);
        for (Paragraph p : blocks) {
            w.block(p);
        }
        w.finish(new Section(), null, numbering, styles, "t", null);
        w.close();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                String text = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                if (text.contains("GHLIST")) {
                    return text;
                }
            }
        }
        return "";
    }

    @Test
    void epubListsAreSemanticListsWithLiteralLabels() throws IOException {
        Numbering numbering = new Numbering();
        Numbering.Instance steps = numbering.create();
        steps.definition.levels[0] = new Numbering.Level("decimal", "%1.", TEXT, 36, 18);
        steps.starts[0] = 3;
        Numbering.Instance bullets = numbering.create();
        bullets.definition.levels[0] = new Numbering.Level("bullet", "\u2022", TEXT, 36, 18);

        String html = chapter(numbering, List.of(
                para("Intro paragraph GHLIST"),
                item("GHLISTTHREE first step", 1, 0),
                item("GHLISTFOUR second step", 1, 0),
                item("GHLISTBULLET a bullet", 2, 0),
                para("Closing paragraph GHEND")));

        assertTrue(html.contains("<ol"), html);
        assertTrue(html.contains("<li>"), html);
        assertTrue(html.contains("</ol>"), html);
        assertTrue(html.contains("<ul"), html);
        assertTrue(html.contains("</ul>"), html);
        // numbering from the model start survives as literal labels (no browser re-numbering)
        assertTrue(html.contains("3. "), html);
        assertTrue(html.contains("4. "), html);
        assertTrue(html.contains("GHEND"), html);
        assertFalse(html.contains("\0"), html);
    }
}
