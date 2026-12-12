package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PdfToTextFurnitureTest {

    @TempDir Path dir;

    private static final PDType1Font REG = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    private static void text(PDPageContentStream cs, PDType1Font f, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(f, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    private static int occurrences(String text, String needle) {
        int n = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + needle.length())) {
            n++;
        }
        return n;
    }

    // The running head belongs to pages 2+, so on a title-page document it must not be printed before the title page.
    @Test
    void titlePageHeaderIsDelayedAndFooterPageStubIsDropped() throws Exception {
        PDDocument doc = new PDDocument();
        for (int i = 0; i < 4; i++) {
            PDPage pg = new PDPage(PDRectangle.LETTER);
            doc.addPage(pg);
            try (PDPageContentStream cs = new PDPageContentStream(doc, pg)) {
                if (i == 0) {
                    text(cs, BOLD, 20, 72, 700, "Title Page Heading Unique");
                } else {
                    text(cs, REG, 9, 72, 765, "Quarterly Running Head");
                }
                text(cs, REG, 11, 72, 660, "Body paragraph alpha " + i + " starts here now with enough words to wrap onto the next visual line for sure yes.");
                text(cs, REG, 11, 72, 644, "Body sentence second line follows the first one here.");
                text(cs, REG, 9, 72, 40, "Quarterly Report confidential");
                text(cs, REG, 9, 520, 40, "Page " + (i + 1) + " of 4");
            }
        }
        Path pdf = dir.resolve("furniture.pdf");
        try (doc) {
            doc.save(pdf.toFile());
        }
        Path txt = dir.resolve("furniture.txt");
        PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
        String text = Files.readString(txt, StandardCharsets.UTF_8);

        int title = text.indexOf("Title Page Heading Unique");
        int body0 = text.indexOf("Body paragraph alpha 0");
        int header = text.indexOf("Quarterly Running Head");
        int body1 = text.indexOf("Body paragraph alpha 1");
        assertTrue(title >= 0 && body0 > title, text);
        assertTrue(header > body0 && header < body1, text);
        assertEquals(1, occurrences(text, "Quarterly Running Head"), text);
        assertEquals(1, occurrences(text, "Quarterly Report confidential"), text);
        assertTrue(!text.contains("Page  of") && !text.contains("Page of"), text);
    }
}
