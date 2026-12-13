package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.StyleSheet;

class EpubWriterTest {

    private static final RunStyle TEXT = new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false);

    private static Paragraph heading(String style, String text) {
        Paragraph p = new Paragraph();
        p.style = style;
        p.inlines.add(new Inline.Text(text, TEXT, null, -1));
        p.sourceTop = 100;
        return p;
    }

    private static Map<String, String> epub(Paragraph... blocks) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (EpubWriter w = new EpubWriter(out, Pictures.COMPACT)) {
            StyleSheet styles = new StyleSheet(TEXT);
            for (String id : new String[] {"Heading1", "Heading2", "Heading3", "Heading4"}) {
                styles.use(id, TEXT);
            }
            w.begin(styles, null);
            for (Paragraph p : blocks) {
                w.block(p);
            }
            w.finish(null, null, null, styles, "A Book", null);
        }
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                parts.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parts;
    }

    @Test
    void fourthLevelHeadingsAreInTheContents() throws IOException {
        Map<String, String> parts = epub(
                heading("Heading1", "Chapter heading"),
                heading("Heading2", "Section heading"),
                heading("Heading3", "Subsection heading"),
                heading("Heading4", "Detail heading"));
        String nav = parts.get("OEBPS/nav.xhtml");
        String ncx = parts.get("OEBPS/toc.ncx");
        for (String title : new String[] {"Chapter heading", "Section heading", "Subsection heading", "Detail heading"}) {
            assertTrue(nav.contains(title), nav);
            assertTrue(ncx.contains(title), ncx);
        }
        assertEquals(4, ncx.split("<navPoint", -1).length - 1, ncx);
        assertTrue(nav.indexOf("Chapter heading") < nav.indexOf("Detail heading"), nav);
    }
}
