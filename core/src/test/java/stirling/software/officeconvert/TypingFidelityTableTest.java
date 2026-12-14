package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A document can hold tables in different number conventions. */
class TypingFidelityTableTest {

    @TempDir Path dir;

    @Test
    void eachTableSettlesAmbiguousCellsByItsOwnConventions() throws IOException {
        Path pdf = dir.resolve("two-locales.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage us = new PDPage(PDRectangle.A4);
            doc.addPage(us);
            try (PDPageContentStream cs = new PDPageContentStream(doc, us)) {
                SpreadsheetPdfs.text(cs, SpreadsheetPdfs.BOLD, 16, 50, 790, "US ledger");
                table(cs, new float[] {50, 120, 200, 340, 445, 545}, 740, 24, new String[][] {
                    {"Ref", "Qty", "Amount", "In USD", "Note"},
                    {"U-1", "1,250", "$1,111.11", "USD1,000.00", "first"},
                    {"U-2", "980", "$2,222.22", "USD750.25", "second"},
                    {"U-3", "1,431", "$3,333.33", "USD2,500.50", "third"},
                    {"U-4", "875", "$4,444.44", "USD9.99", "fourth"},
                });
            }
            PDPage eu = new PDPage(PDRectangle.A4);
            doc.addPage(eu);
            try (PDPageContentStream cs = new PDPageContentStream(doc, eu)) {
                SpreadsheetPdfs.text(cs, SpreadsheetPdfs.BOLD, 16, 50, 790, "European ledger");
                table(cs, new float[] {50, 120, 200, 340, 545}, 740, 24, new String[][] {
                    {"Ref", "Qty", "Amount", "Ordered"},
                    {"A-1", "1.250", "1.234,56 \u20AC", "5th Jan 2024"},
                    {"A-2", "980", "5.678,90 \u20AC", "31st Jan 2024"},
                    {"A-3", "1.431", "9.308,03 \u20AC", "2nd Feb 2024"},
                });
            }
            doc.save(pdf.toFile());
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PdfToXlsx.convert(doc, out, PdfToXlsx.Options.defaults());
        }
        Map<String, byte[]> parts = SpreadsheetPdfs.parts(out.toByteArray());
        String sheet = SpreadsheetPdfs.part(parts, "xl/worksheets/sheet2.xml");
        assertTrue(sheet.contains("<v>1250</v>"), "1.250 in the European table is 1250 units: " + sheet);
        assertTrue(sheet.contains("<v>1431</v>"), "1.431 in the European table is 1431 units");
        assertFalse(sheet.contains("<v>1.25</v>"), "no unit count shrunk a thousandfold");
        assertTrue(sheet.contains("<v>1234.56</v>"), "European amount as a number");
        String usSheet = SpreadsheetPdfs.part(parts, "xl/worksheets/sheet1.xml");
        assertTrue(usSheet.contains("<v>1000</v>"), "USD1,000.00 without a space is a number");
        assertTrue(usSheet.contains("<v>750.25</v>"), "USD750.25 without a space is a number");
        assertTrue(sheet.contains("<v>45296</v>"), "5th Jan 2024 as its serial");
        assertTrue(sheet.contains("<v>45322</v>"), "31st Jan 2024 as its serial");
        assertTrue(sheet.contains("<v>45324</v>"), "2nd Feb 2024 as its serial");
        String strings = SpreadsheetPdfs.part(parts, "xl/sharedStrings.xml");
        assertFalse(strings.contains("USD1,000.00"), "the unspaced amount is not left as text");
        assertFalse(strings.contains("5th Jan 2024"), "the ordinal date is not left as text");
    }

    private static void table(PDPageContentStream cs, float[] cols, float top, float rowH, String[][] rows)
            throws IOException {
        float bottom = top - rows.length * rowH;
        for (int r = 0; r <= rows.length; r++) {
            cs.moveTo(cols[0], top - r * rowH);
            cs.lineTo(cols[cols.length - 1], top - r * rowH);
        }
        for (float x : cols) {
            cs.moveTo(x, top);
            cs.lineTo(x, bottom);
        }
        cs.stroke();
        for (int r = 0; r < rows.length; r++) {
            for (int c = 0; c < rows[r].length; c++) {
                SpreadsheetPdfs.text(cs, r == 0 ? SpreadsheetPdfs.BOLD : SpreadsheetPdfs.REGULAR, 10,
                        cols[c] + 4, top - r * rowH - 16, rows[r][c]);
            }
        }
    }
}
