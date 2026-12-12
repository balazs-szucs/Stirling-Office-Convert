package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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
 * Reading order for PDF&rarr;DOCX on synthesised short layouts (fd83): two-line
 * two- and three-column blocks and a two-line boxed sidebar. Content-stream
 * paint order deliberately differs from logical order; the DOCX body must
 * follow logical order (column by column), not paint order and not the
 * row-by-row interleave MuPDF {@code blocks(sort=True)} produces. Short
 * columns used to be read row-by-row because column gutter detection
 * demanded at least three rows on each side.
 */
class PdfToDocxReadingOrderTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    private static final float H = PDRectangle.LETTER.getHeight();

    @TempDir Path dir;

    @Test
    void twoLineColumnsReadColumnByColumnBetweenFullWidthBands() throws IOException {
        Path pdf = dir.resolve("twocol2.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                // Painted bottom-up, right column first; title/closer painted late.
                for (int i = 2; i >= 1; i--) {
                    float y = top(140 + (i - 1) * 16f);
                    text(cs, REGULAR, 11, 327, y, "RR0" + i + " delta echo foxtrot golf hotel india");
                    text(cs, REGULAR, 11, 50, y, "LL0" + i + " alpha bravo charlie delta echo foxtrot");
                }
                text(cs, BOLD, 16, 50, top(84), "TT00 alpha bravo charlie delta echo foxtrot golf hotel");
                text(cs, REGULAR, 11, 50, top(202),
                        "CC00 alpha bravo charlie delta echo foxtrot golf hotel india juliet kilo");
            }
            doc.save(pdf.toFile());
        }
        assertOrder(bodyText(convert(pdf)),
                List.of("TT00", "LL01", "LL02", "RR01", "RR02", "CC00"));
    }

    @Test
    void threeTwoLineColumnsReadColumnByColumn() throws IOException {
        Path pdf = dir.resolve("threecol2.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                String[][] lines = {
                    {"A01 alpha bravo charlie delta", "A02 delta echo foxtrot golf"},
                    {"B01 bravo charlie delta echo", "B02 echo foxtrot golf hotel"},
                    {"C01 charlie delta echo foxtrot", "C02 foxtrot golf hotel india"},
                };
                float[] xs = {50, 220, 390};
                for (int i = 1; i >= 0; i--) {
                    for (int c = 2; c >= 0; c--) {
                        text(cs, REGULAR, 11, xs[c], top(140 + i * 16f), lines[c][i]);
                    }
                }
                text(cs, BOLD, 16, 50, top(84), "TT00 alpha bravo charlie delta echo foxtrot golf hotel");
            }
            doc.save(pdf.toFile());
        }
        assertOrder(bodyText(convert(pdf)),
                List.of("TT00", "A01", "A02", "B01", "B02", "C01", "C02"));
    }

    @Test
    void twoLineBoxedSidebarFollowsMainText() throws IOException {
        Path pdf = dir.resolve("sidebar-box2.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.setLineWidth(1);
                cs.addRect(378, top(188), 186, 50);
                cs.stroke();
                // Sidebar painted first, main text second (paint order scrambled).
                text(cs, REGULAR, 11, 390, top(162), "SS01 india juliet kilo lima");
                text(cs, REGULAR, 11, 390, top(178), "SS02 juliet kilo lima alpha");
                for (int i = 1; i <= 9; i++) {
                    text(cs, REGULAR, 11, 50, top(120 + (i - 1) * 16f),
                            "MM0" + i + " alpha bravo charlie delta echo foxtrot");
                }
            }
            doc.save(pdf.toFile());
        }
        assertOrder(bodyText(convert(pdf)), List.of(
                "MM01", "MM02", "MM03", "MM04", "MM05", "MM06", "MM07", "MM08", "MM09",
                "SS01", "SS02"));
    }

    private static float top(float fromTop) {
        return H - fromTop;
    }

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    private String convert(Path pdf) throws IOException {
        Path docx = pdf.resolveSibling(pdf.getFileName().toString().replace(".pdf", ".docx"));
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(docx))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) {
                if (e.getName().equals("word/document.xml")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("no document.xml part in " + docx);
    }

    private static String bodyText(String xml) {
        return xml.replaceAll("<[^>]+>", " ");
    }

    private static void assertOrder(String text, List<String> expected) {
        List<String> byPosition = new ArrayList<>(expected);
        for (String marker : expected) {
            assertTrue(text.contains(marker), "missing " + marker + " in " + text);
        }
        byPosition.sort((a, b) -> Integer.compare(text.indexOf(a), text.indexOf(b)));
        assertEquals(expected, byPosition, () -> "reading order in " + text);
    }
}
