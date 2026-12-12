package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.zip.ZipFile;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A ruled inner grid sitting inside one cell of a ruled outer table must stay nested in that cell. */
class NestedTableTest {

    private static final PDType1Font FONT = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

    @TempDir Path dir;

    @Test
    void innerGridStaysInsideOuterCell() throws Exception {
        Path pdf = makePdf();
        Path docx = dir.resolve("nested.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        String xml;
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            xml = new String(zip.getInputStream(zip.getEntry("word/document.xml")).readAllBytes(), StandardCharsets.UTF_8);
        }
        assertEquals(2, count(xml, "<w:tbl>"), "outer table plus nested inner table");
        int outerText = xml.indexOf("Outer row one");
        int innerTable = xml.indexOf("<w:tbl>", xml.indexOf("<w:tbl>") + 1);
        assertTrue(outerText >= 0 && innerTable > outerText, "outer row text precedes the nested table");
        assertTrue(xml.contains("Inner A") && xml.contains("Inner D"), "inner cell text kept");
        // everything after the nested table start and before its matching close is inner content
        assertTrue(xml.indexOf("Inner A") > innerTable, "inner text inside the nested table");
    }

    private static int count(String s, String needle) {
        int n = 0;
        for (int i = s.indexOf(needle); i >= 0; i = s.indexOf(needle, i + 1)) {
            n++;
        }
        return n;
    }

    private Path makePdf() throws IOException {
        Path pdf = dir.resolve("nested.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                // PDF coordinates are bottom-up; page height 792.
                line(cs, 72, 692, 522, 692);
                line(cs, 72, 632, 522, 632);
                line(cs, 72, 572, 522, 572);
                line(cs, 72, 692, 72, 572);
                line(cs, 522, 692, 522, 572);
                // Inner grid x 100..400, top-down y 170..210 (pdf 622..582), mid pdf 602.
                line(cs, 100, 622, 400, 622);
                line(cs, 100, 602, 400, 602);
                line(cs, 100, 582, 400, 582);
                line(cs, 100, 622, 100, 582);
                line(cs, 250, 622, 250, 582);
                line(cs, 400, 622, 400, 582);
                text(cs, 82, 672, 11, "Outer row one spans the width");
                text(cs, 110, 607, 11, "Inner A");
                text(cs, 260, 607, 11, "Inner B");
                text(cs, 110, 587, 11, "Inner C");
                text(cs, 260, 587, 11, "Inner D");
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static void line(PDPageContentStream cs, float x1, float y1, float x2, float y2) throws IOException {
        cs.setLineWidth(1f);
        cs.moveTo(x1, y1);
        cs.lineTo(x2, y2);
        cs.stroke();
    }

    private static void text(PDPageContentStream cs, float x, float y, float size, String s) throws IOException {
        cs.beginText();
        cs.setFont(FONT, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }
}
