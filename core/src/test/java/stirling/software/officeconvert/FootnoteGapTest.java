package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipFile;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A footnote block whose first note sits about two line heights below the separator rule. */
class FootnoteGapTest {

    private static final PDType1Font FONT = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final float PAGE_H = 792f;

    @TempDir Path dir;

    @Test
    void notesBelowASeparatorBecomeRealFootnotes() throws Exception {
        Path pdf = makePdf();
        Path docx = dir.resolve("notes.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        Map<String, String> parts = parts(docx);
        String footnotes = parts.get("word/footnotes.xml");
        assertTrue(footnotes != null, "docx has a footnotes part");
        assertTrue(footnotes.contains("Survey of household spending"), "first note text kept");
        assertTrue(footnotes.contains("Interview notes"), "second note text kept");
        assertEquals(2, count(footnotes, "<w:footnote w:id="), "two real footnote entries (separators carry w:type)");
        String body = parts.get("word/document.xml");
        assertEquals(2, count(body, "<w:footnoteReference"), "both references in body");
        assertFalse(body.contains("Survey of household spending"), "note text not duplicated in body");
    }

    private static Map<String, String> parts(Path docx) throws IOException {
        Map<String, String> out = new java.util.HashMap<>();
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                var e = entries.nextElement();
                if (e.getName().endsWith(".xml")) {
                    out.put(e.getName(), new String(zip.getInputStream(e).readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        return out;
    }

    private static int count(String s, String needle) {
        int n = 0;
        for (int i = s.indexOf(needle); i >= 0; i = s.indexOf(needle, i + 1)) {
            n++;
        }
        return n;
    }

    private Path makePdf() throws IOException {
        Path pdf = dir.resolve("notes.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, 72, 712, 11,
                        "The main text discusses revenue growth in detail and cites an external source for the");
                String line = "underlying survey data used in the analysis of household spending patterns here.";
                text(cs, 72, 695, 11, line);
                float afterHere = 72 + FONT.getStringWidth(line) / 1000f * 11;
                text(cs, afterHere + 1, 699, 7, "1");
                text(cs, 72, 655, 11,
                        "Later discussion continues with a second reference mentioned in passing and more");
                String line2 = "ordinary prose follows here today in the final sentence of this short section fully.";
                text(cs, 72, 638, 11, line2);
                float afterToday = 72 + FONT.getStringWidth("ordinary prose follows here today") / 1000f * 11;
                text(cs, afterToday, 642, 7, "2");
                cs.setLineWidth(0.7f);
                cs.moveTo(72, PAGE_H - 700);
                cs.lineTo(250, PAGE_H - 700);
                cs.stroke();
                text(cs, 72, PAGE_H - 720, 9, "1. Survey of household spending, 2024 edition, table 4.");
                text(cs, 72, PAGE_H - 738, 9, "2. Interview notes, March 2024.");
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static void text(PDPageContentStream cs, float x, float y, float size, String s) throws IOException {
        cs.beginText();
        cs.setFont(FONT, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }
}
