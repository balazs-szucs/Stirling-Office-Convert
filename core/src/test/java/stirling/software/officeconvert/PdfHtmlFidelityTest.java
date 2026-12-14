package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PdfHtmlFidelityTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
    private static final String BODY = "The quick brown fox jumps over the lazy dog near the river bank today.";

    @TempDir Path dir;

    private Path headingsPdf() throws IOException {
        Path pdf = dir.resolve("headings.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                float y = 760;
                text(cs, BOLD, 24, 72, y, "Annual Report for the Northern Region");
                y -= 44;
                text(cs, BOLD, 18, 72, y, "Executive Summary");
                y -= 28;
                y = body(cs, y);
                text(cs, BOLD, 14, 72, y - 8, "Financial Highlights");
                y = body(cs, y - 36);
                text(cs, BOLD, 12, 72, y - 8, "Outlook for Next Year");
                body(cs, y - 34);
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    // The document Title owns h1; the first section heading must nest under it as h2, not become a second h1.
    @Test
    void titleOwnsH1AndHeadingsNestUnderIt() throws IOException {
        Path out = dir.resolve("headings.html");
        OfficeConvert.convert(headingsPdf(), out);
        String html = Files.readString(out, StandardCharsets.UTF_8);
        long h1 = Pattern.compile("<h1[\\s>]").matcher(html).results().count();
        assertEquals(1, h1, html);
        assertTrue(Pattern.compile("<h2[^>]*>Executive Summary<").matcher(html).find(), html);
        assertTrue(Pattern.compile("<h3[^>]*>Financial Highlights<").matcher(html).find(), html);
    }

    @Test
    void epubKeepsTheDeclaredHeadingLevelsUnshifted() throws IOException {
        // The h1 shift is HTML-only: EPUB chapters keep Heading1 as h1 even under a Title.
        Path out = dir.resolve("headings.epub");
        OfficeConvert.convert(headingsPdf(), out, OfficeConvert.Format.EPUB, OfficeConvert.Settings.defaults());
        String xhtml = "";
        try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(Files.newInputStream(out))) {
            for (java.util.zip.ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                if (e.getName().endsWith(".xhtml")) {
                    xhtml += new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        assertTrue(Pattern.compile("<h1[^>]*>Executive Summary<").matcher(xhtml).find(), xhtml);
        assertTrue(Pattern.compile("<h2[^>]*>Financial Highlights<").matcher(xhtml).find(), xhtml);
        assertTrue(Pattern.compile("<h1[^>]*>Annual Report").matcher(xhtml).find(), xhtml);
    }

    private static float body(PDPageContentStream cs, float y) throws IOException {
        text(cs, REGULAR, 11, 72, y, BODY);
        return y - 16;
    }

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }
}
