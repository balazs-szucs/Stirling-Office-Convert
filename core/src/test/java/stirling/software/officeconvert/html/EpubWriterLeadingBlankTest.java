package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;

class EpubWriterLeadingBlankTest {

    private static final RunStyle TEXT = new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false);

    @Test
    void aLeadingBlankLineDoesNotStartAnEmptyChapter() throws IOException {
        Map<String, String> parts = write(new Paragraph());
        assertTrue(parts.containsKey("OEBPS/text/ch1.xhtml"), parts.keySet().toString());
        assertFalse(parts.containsKey("OEBPS/text/ch2.xhtml"), parts.keySet().toString());
        String chapter = parts.get("OEBPS/text/ch1.xhtml");
        assertTrue(chapter.contains("Chapter One"), chapter);
        String nav = parts.get("OEBPS/nav.xhtml");
        assertTrue(nav.contains("Chapter One"), nav);
        assertTrue(nav.contains("text/ch1.xhtml#h1"), nav);
    }

    @Test
    void aBookOfOnlyBlankLinesStillHasAChapter() throws IOException {
        Map<String, String> parts = write(null);
        assertNotNull(parts.get("OEBPS/text/ch1.xhtml"));
        assertTrue(parts.containsKey("OEBPS/content.opf"));
    }

    private static Map<String, String> write(Paragraph leading) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (EpubWriter writer = new EpubWriter(out, Pictures.COMPACT)) {
            StyleSheet styles = new StyleSheet(TEXT);
            writer.begin(styles, null);
            if (leading != null) {
                writer.block(leading);
            }
            Paragraph heading = new Paragraph();
            heading.style = "Heading1";
            heading.inlines.add(new Inline.Text("Chapter One", TEXT, null, -1));
            writer.block(heading);
            Paragraph body = new Paragraph();
            body.inlines.add(new Inline.Text("Body text.", TEXT, null, -1));
            writer.block(body);
            writer.finish(page(), null, null, styles, "Book", "Author");
        }
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                parts.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parts;
    }

    private static Section page() {
        Section s = new Section();
        s.pageWidth = 595;
        s.pageHeight = 842;
        s.marginLeft = 60;
        s.marginRight = 60;
        s.marginTop = 72;
        s.marginBottom = 72;
        s.columns.add(new float[] {475, 15});
        return s;
    }
}
