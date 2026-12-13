package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A running head sits at a header distance from the edge, not at a share of the page height: on a
 * pocket page (300x400pt here) 13% of the height is 52pt, so a head baselined 62pt from the top fell
 * outside the sampled zone and was copied into every chapter of the EPUB.
 */
class SmallPageRunningHeadTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
    private static final PDType1Font PLAIN = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

    @TempDir Path dir;

    @Test
    void aRepeatedHeadOnASmallPageIsRunningContentNotBody() throws IOException {
        String text = epubText(pdf("small.pdf", new PDRectangle(300, 400), i -> "Small Page Running Head"));
        assertFalse(text.contains("Small Page Running Head"), text);
        assertTrue(text.contains("Small Heading 1"), text);
        assertTrue(text.contains("Small Heading 4"), text);
    }

    @Test
    void aTopLineThatChangesEverySmallPageStaysBody() throws IOException {
        String text = epubText(pdf("varying.pdf", new PDRectangle(300, 400), i -> "Top Line Variant " + (char) ('A' + i)));
        assertTrue(text.contains("Top Line Variant A"), text);
        assertTrue(text.contains("Top Line Variant D"), text);
    }

    @Test
    void aRepeatedHeadOnALetterPageIsStillRunningContent() throws IOException {
        String text = epubText(pdf("letter.pdf", PDRectangle.LETTER, i -> "Small Page Running Head"));
        assertFalse(text.contains("Small Page Running Head"), text);
        assertTrue(text.contains("Small Heading 1"), text);
    }

    private interface Header {
        String on(int page);
    }

    private Path pdf(String name, PDRectangle box, Header header) throws IOException {
        Path pdf = dir.resolve(name);
        float w = box.getWidth();
        float h = box.getHeight();
        try (PDDocument doc = new PDDocument()) {
            for (int p = 0; p < 4; p++) {
                PDPage page = new PDPage(box);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    boolean small = h < 500;
                    // Header baselined 62pt from the top on the small page, 42pt on Letter.
                    text(cs, PLAIN, 8, 36, h - (small ? 62 : 42), header.on(p));
                    text(cs, BOLD, small ? 14 : 20, 36, h - (small ? 100 : 120), "Small Heading " + (p + 1));
                    float y = h - (small ? 122 : 150);
                    for (int line = 1; line <= 6; line++) {
                        text(cs, REGULAR, small ? 9 : 11, 36, y,
                                "Body sentence " + line + " explains the steps in order.");
                        y -= small ? 13 : 16;
                    }
                }
            }
            doc.getDocumentInformation().setTitle("Small Page Book");
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private String epubText(Path pdf) throws IOException {
        Path epub = pdf.resolveSibling(pdf.getFileName().toString().replace(".pdf", ".epub"));
        OfficeConvert.convert(pdf, epub);
        StringBuilder out = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(epub)))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                if (e.getName().endsWith(".xhtml") && !e.getName().contains("nav")) {
                    out.append(new String(zip.readAllBytes(), StandardCharsets.UTF_8)).append('\n');
                }
            }
        }
        return out.toString();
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
