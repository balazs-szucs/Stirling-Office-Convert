package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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

class NumberedListSpaceGapTest {

    private static final PDType1Font FONT = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

    @TempDir Path dir;

    @Test
    void punctuatedNumbersWithOrdinarySpacesBecomeLists() throws Exception {
        Path pdf = makePdf();
        Path docx = dir.resolve("list.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        String xml = entry(docx, "word/document.xml");
        assertTrue(xml.contains("<w:numPr"), "numbered items carry list numbering: " + xml);
        assertTrue(xml.contains("DotStep one text"), "item text kept");
        Path html = dir.resolve("list.html");
        PdfToHtml.convert(pdf, html, PdfToDocx.Options.defaults());
        String page = Files.readString(html);
        assertTrue(page.contains("<ol"), "numbered items become an ordered list in HTML: " + page);
        Path md = dir.resolve("list.md");
        PdfToMarkdown.convert(pdf, md, PdfToDocx.Options.defaults());
        String text = Files.readString(md);
        assertTrue(text.contains("1. DotStep one text"), "markdown keeps a numbered list: " + text);
        assertTrue(text.contains("2. DotStep two text"), "markdown keeps second item: " + text);
    }

    private Path makePdf() throws IOException {
        Path pdf = dir.resolve("list.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                line(cs, 760, 11, "Steps for the numbered list test are listed below for reading.");
                line(cs, 725, 10, "1. DotStep one text");
                line(cs, 708, 10, "2. DotStep two text");
                line(cs, 691, 10, "3. DotStep three text");
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static void line(PDPageContentStream cs, float y, float size, String s) throws IOException {
        cs.beginText();
        cs.setFont(FONT, size);
        cs.newLineAtOffset(72, y);
        cs.showText(s);
        cs.endText();
    }

    private static String entry(Path zipPath, String name) throws IOException {
        try (ZipFile zip = new ZipFile(zipPath.toFile())) {
            return new String(zip.getInputStream(zip.getEntry(name)).readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
