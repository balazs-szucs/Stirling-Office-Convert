package stirling.software.officeconvert.sink;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.docx.DocxWriter;
import stirling.software.officeconvert.model.Block;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.StyleSheet;

class WordSpacingDocxTest {

    private static Paragraph para(RunStyle style) {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text("alpha beta gamma", style, null, -1));
        return p;
    }

    private static String docx(Block... blocks) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DocxWriter w = new DocxWriter(out)) {
            StyleSheet styles = new StyleSheet(SampleDocument.BODY);
            w.begin(styles, null);
            for (Block b : blocks) {
                w.block(b);
            }
            w.finish(SampleDocument.section(2), null, new Numbering(), styles, "Spacing", "Tester");
        }
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                if (e.getName().equals("word/document.xml")) {
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("document.xml missing");
    }

    @Test
    void wordSpacingRidesTheDocxCarrier() throws IOException {
        RunStyle spaced = SampleDocument.BODY.withWordSpacing(15f);
        String xml = docx(para(spaced));
        assertTrue(xml.contains("<so:wordSpacing so:val=\"300\"/>"), xml);
        assertFalse(docx(para(SampleDocument.BODY)).contains("so:wordSpacing"));
    }

    @Test
    void zeroWordSpacingEmitsNothing() throws IOException {
        assertFalse(docx(para(SampleDocument.BODY.withWordSpacing(0f))).contains("wordSpacing"));
    }
}
