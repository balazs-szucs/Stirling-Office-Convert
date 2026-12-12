package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tables-only output keeps value lines outside every detected table. A wrapped first value
 * continues at tight leading on the line below, under its own column: that second line is part
 * of the kept cell, not a lone value to leave out.
 */
class ValueLinesContinuationTest {

    private static final PDFont FONT = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final float H = 842;

    @TempDir Path dir;

    @Test
    void aWrappedFirstValueKeepsItsSecondLine() throws IOException {
        String csv = convert(wrapped(157), PdfToXlsx.Format.CSV);
        assertTrue(csv.contains("\"Alpha first\nalpha second\",3"), csv);
        assertTrue(csv.contains("Beta only,2"), csv);
        assertTrue(csv.contains("Gamma only,5"), csv);
    }

    @Test
    void aLoneLineAtOrdinaryLeadingIsStillLeftOut() throws IOException {
        String csv = convert(wrapped(174), PdfToXlsx.Format.CSV);
        assertFalse(csv.contains("alpha second"), csv);
        assertTrue(csv.contains("Alpha first,3"), csv);
    }

    @Test
    void theXlsxTableSheetCarriesTheWholeCell() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument doc = Loader.loadPDF(wrapped(157))) {
            PdfToXlsx.convert(doc, out,
                    PdfToXlsx.Options.defaults().withSheets(PdfToXlsx.Sheets.TABLE));
        }
        Map<String, byte[]> parts = SpreadsheetPdfs.parts(out.toByteArray());
        String strings = SpreadsheetPdfs.part(parts, "xl/sharedStrings.xml");
        assertTrue(strings.contains("alpha second"), strings);
        String book = SpreadsheetPdfs.part(parts, "xl/workbook.xml");
        assertTrue(book.contains("$A$1:$B$4"), book);
    }

    /** Baseline of the wrapped second line, from the top of the page. */
    private byte[] wrapped(float continuationY) throws IOException {
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, "Name", 60, 110);
                text(cs, "Qty", 300, 110);
                text(cs, "Alpha first", 60, 144);
                text(cs, "3", 300, 144);
                text(cs, "alpha second", 60, continuationY);
                text(cs, "Beta only", 60, 178);
                text(cs, "2", 300, 178);
                text(cs, "Gamma only", 60, 212);
                text(cs, "5", 300, 212);
            }
            doc.save(pdf);
        }
        return pdf.toByteArray();
    }

    private String convert(byte[] pdf, PdfToXlsx.Format format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PdfToXlsx.convert(doc, out, PdfToXlsx.Options.defaults().withFormat(format));
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    /** Text whose baseline is {@code y} points from the top of the page. */
    private static void text(PDPageContentStream cs, String s, float x, float y) throws IOException {
        cs.beginText();
        cs.setFont(FONT, 10);
        cs.newLineAtOffset(x, H - y);
        cs.showText(s);
        cs.endText();
    }
}
