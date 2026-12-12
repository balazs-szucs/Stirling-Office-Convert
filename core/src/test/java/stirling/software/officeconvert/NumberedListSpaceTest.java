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

class NumberedListSpaceTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

    @TempDir Path dir;

    private Path pdf() throws IOException {
        Path pdf = dir.resolve("numbered-list.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, 72, 700, "1. Numbered alpha item");
                text(cs, 72, 684, "2. Numbered beta item");
                text(cs, 72, 668, "3. Numbered gamma item");
                text(cs, 72, 640, "2021. A year in review of events.");
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static void text(PDPageContentStream cs, float x, float y, String s) throws IOException {
        cs.beginText();
        cs.setFont(REGULAR, 11);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    @Test
    void ordinarySpaceNumberedItemsFormuallyAnOrderedList() throws IOException {
        Path pdf = pdf();

        Path md = dir.resolve("numbered-list.md");
        OfficeConvert.convert(pdf, md);
        String markdown = Files.readString(md, StandardCharsets.UTF_8);
        assertTrue(markdown.contains("1. Numbered alpha item\n2. Numbered beta item\n3. Numbered gamma item"),
                "ordered list in Markdown:\n" + markdown);
        assertTrue(markdown.contains("2021\\. A year in review"), "year paragraph stays literal prose:\n" + markdown);

        Path html = dir.resolve("numbered-list.html");
        OfficeConvert.convert(pdf, html);
        String htmlText = Files.readString(html, StandardCharsets.UTF_8);
        assertTrue(htmlText.contains("<ol"), "ordered list in HTML:\n" + htmlText);
        assertEquals(3, htmlText.split("<li", -1).length - 1, "three list items in HTML:\n" + htmlText);

        String text = OfficeConvert.text(pdf);
        assertTrue(text.contains("1. Numbered alpha item"), text);
        assertTrue(text.indexOf("Numbered alpha") < text.indexOf("Numbered beta")
                && text.indexOf("Numbered beta") < text.indexOf("Numbered gamma"), "reading order:\n" + text);
    }
}
