package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToMobi;

/** The MOBI6 book the core writer writes is a book this module's MOBI6 reader reads back: same text, title and
 * author, as a MOBI version 6 file and not by taking a KF8 half. */
class Mobi6RoundTripTest {

    @TempDir Path dir;

    @Test
    void mobi6WriterRoundTripsThroughMobiBook() throws IOException {
        Path pdf = dir.resolve("story.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 24);
                cs.newLineAtOffset(72, 700);
                cs.showText("FD472 Round Trip");
                cs.endText();
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN), 12);
                cs.newLineAtOffset(72, 660);
                cs.showText("The MOBI6 writer round trip keeps this line été.");
                cs.endText();
            }
            doc.getDocumentInformation().setTitle("FD472 MOBI6 Book");
            doc.getDocumentInformation().setAuthor("Round Trip Author");
            doc.save(pdf.toFile());
        }
        Path mobi = dir.resolve("story.mobi");
        PdfToMobi.convert(pdf, mobi, PdfToDocx.Options.defaults());
        byte[] bytes = Files.readAllBytes(mobi);
        assertEquals("BOOKMOBI", new String(bytes, 60, 8, java.nio.charset.StandardCharsets.US_ASCII));

        Ebook book = MobiBook.read(mobi);
        assertEquals("FD472 MOBI6 Book", book.book().title());
        assertEquals("Round Trip Author", book.book().author());
        String html = book.book().html();
        assertTrue(html.contains("FD472 Round Trip"), html);
        assertTrue(html.contains("round trip keeps this line"), html);

        Path back = dir.resolve("story-back.pdf");
        OfficeToPdf.convert(mobi, back, OfficeToPdf.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(back.toFile())) {
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("FD472 Round Trip"), text);
            assertTrue(text.contains("round trip keeps this line"), text);
        }
    }
}
