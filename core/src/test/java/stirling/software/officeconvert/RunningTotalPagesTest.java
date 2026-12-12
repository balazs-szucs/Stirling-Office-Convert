package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RunningTotalPagesTest {

    private static final PDType1Font FONT = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

    @TempDir
    Path dir;

    private Path pdf() throws IOException {
        Path pdf = dir.resolve("running.pdf");
        String[] body = {"Alpha body text for the first page.", "Beta body text for the second page.",
                "Gamma body text for the third page."};
        try (PDDocument doc = new PDDocument()) {
            for (int i = 0; i < 3; i++) {
                PDPage page = new PDPage(PDRectangle.LETTER);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    text(cs, 72, 770, "webreader-v3 19.03.2021");
                    text(cs, 72, 700, body[i]);
                    text(cs, 72, 40, (i + 1) + " von 3");
                }
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static void text(PDPageContentStream cs, float x, float y, String s) throws IOException {
        cs.beginText();
        cs.setFont(FONT, 11);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    @Test
    void constantDigitsEqualToThePageCountAreNotTotalFields() throws IOException {
        String text = OfficeConvert.text(pdf());
        assertTrue(text.contains("Alpha body"), text);
        assertTrue(text.contains("webreader-v3"), text);
        assertTrue(text.contains("19.03.2021"), text);
    }
}
