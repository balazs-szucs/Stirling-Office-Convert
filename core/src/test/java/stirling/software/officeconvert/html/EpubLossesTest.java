package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.OfficeConvert;

class EpubLossesTest {

    @TempDir Path dir;

    private static final PDType1Font TIMES = new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN);
    private static final PDType1Font HELV_BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    private static void text(PDPageContentStream cs, PDFont font, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    @Test
    void serifFamiliesKeepTheirGenericFallback() {
        for (String family : new String[] {"Constantia", "Palatino Linotype", "Baskerville Old Face", "Caslon",
                "Minion Pro", "MS Mincho", "Century Schoolbook", "Bookman Old Style"}) {
            assertTrue(HtmlText.family(family).endsWith(", serif"), family + " -> " + HtmlText.family(family));
        }
        for (String family : new String[] {"Century Gothic", "Franklin Gothic Medium", "MS Gothic",
                "Lucida Sans Unicode", "Helvetica", "Calibri"}) {
            assertTrue(HtmlText.family(family).endsWith(", sans-serif"),
                    family + " -> " + HtmlText.family(family));
        }
        assertTrue(HtmlText.family("Courier New").endsWith(", monospace"));
        assertTrue(HtmlText.family("Times New Roman").endsWith(", serif"));
    }

    @Test
    void vectorDrawingsReachTheEpubAsFlowBlocks() throws Exception {
        Path pdf = dir.resolve("chart.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, HELV_BOLD, 18, 72, 730, "Chart Probe");
                text(cs, TIMES, 12, 72, 700, "The chart below shows three bars of data.");
                cs.setNonStrokingColor(Color.RED);
                cs.addRect(120, 400, 60, 200);
                cs.fill();
                cs.setNonStrokingColor(Color.GREEN);
                cs.addRect(240, 400, 60, 120);
                cs.fill();
                cs.setNonStrokingColor(Color.BLUE);
                cs.addRect(360, 400, 60, 260);
                cs.fill();
                cs.setNonStrokingColor(Color.BLACK);
                cs.setStrokingColor(Color.BLACK);
                cs.moveTo(100, 400);
                cs.lineTo(460, 400);
                cs.stroke();
                text(cs, TIMES, 12, 120, 380, "Alpha");
                text(cs, TIMES, 12, 240, 380, "Beta");
                text(cs, TIMES, 12, 360, 380, "Gamma");
                text(cs, TIMES, 12, 72, 300, "Caption after the vector chart region ends.");
            }
            doc.save(pdf.toFile());
        }
        Path epub = dir.resolve("chart.epub");
        OfficeConvert.convert(pdf, epub);
        Map<String, byte[]> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(epub)))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                parts.put(e.getName(), zip.readAllBytes());
            }
        }
        String chapter = new String(parts.get("OEBPS/text/ch1.xhtml"), StandardCharsets.UTF_8);
        assertTrue(chapter.contains("<svg class=\"drawing\""), chapter);
        assertTrue(chapter.contains("viewBox=\"0 0 36"), chapter);
        assertTrue(chapter.contains("<rect"), chapter);
        assertTrue(chapter.contains("#ff0000"), chapter);
        assertTrue(chapter.contains("Alpha") && chapter.contains("Gamma"), chapter);
        assertFalse(chapter.contains("\0"), "unresolved positioning marks leaked into the chapter: " + chapter);
        assertTrue(new String(parts.get("OEBPS/styles/book.css"), StandardCharsets.UTF_8)
                .contains("svg.drawing{max-width:100%}"));
    }
}
