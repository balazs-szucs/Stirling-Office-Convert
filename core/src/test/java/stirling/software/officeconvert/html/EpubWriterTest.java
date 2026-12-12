package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;

class EpubWriterTest {

    static final RunStyle TEXT = new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false);

    @Test
    void chapterTitleExcludesBoxTextAfterHeading() throws Exception {
        Paragraph boxPara = new Paragraph();
        boxPara.inlines.add(new Inline.Text("RotatedAxisLabel", TEXT, null, -1));
        Paragraph heading = new Paragraph();
        heading.style = "Heading1";
        heading.sourceBottom = 100;
        heading.inlines.add(new Inline.Text("Merged Table Study", TEXT, null, -1));
        heading.inlines.add(new Inline.TextBox(0, 150, 120, 20, -1, 0, 0, 0, List.of(boxPara), -1, 0, false, false, 0,
                -1, false));
        Paragraph body = new Paragraph();
        body.inlines.add(new Inline.Text("Numeric columns and merged header cells follow.", TEXT, null, -1));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Section last = new Section();
        last.pageWidth = 595;
        last.pageHeight = 842;
        last.marginLeft = 60;
        last.marginRight = 60;
        last.marginTop = 72;
        last.marginBottom = 72;
        last.columns.add(new float[] {475f, 15});
        try (EpubWriter w = new EpubWriter(out, Pictures.COMPACT)) {
            StyleSheet styles = new StyleSheet(TEXT);
            w.begin(styles, null);
            w.block(heading);
            w.block(body);
            w.finish(last, null, null, styles, null, null);
        }
        String nav = entry(out.toByteArray(), "OEBPS/nav.xhtml");
        String chapter = entry(out.toByteArray(), "OEBPS/text/ch1.xhtml");
        assertTrue(nav.contains(">Merged Table Study</a>"), "nav entry is the heading alone: " + nav);
        assertFalse(nav.contains("Merged Table Study RotatedAxisLabel"), "nav title must not swallow box text");
        assertTrue(chapter.contains("<title>Merged Table Study</title>"), "chapter title is the heading alone");
        assertTrue(chapter.contains("RotatedAxisLabel"), "box text still appears in the chapter body");
    }

    private static String entry(byte[] epub, String name) throws IOException {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(epub))) {
            for (var e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                if (name.equals(e.getName())) {
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("missing entry " + name);
    }
}
