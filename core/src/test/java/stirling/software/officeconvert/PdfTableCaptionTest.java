package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertTrue;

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
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PdfTableCaptionTest {

    @TempDir Path dir;

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    @Test
    void captionLineAboveRuledTableStaysBeforeItInEpub() throws Exception {
        Path pdf = dir.resolve("captioned.pdf");
        PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        PDType1Font bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, bold, 14, 72, 720, "Inventory");
                float top = 640;
                text(cs, bold, 12, 72, top + 16, "Table 1 - apples and pears");
                text(cs, regular, 10, 72, top + 90, "Intro paragraph before the table.");
                cs.setLineWidth(0.5f);
                for (int r = 0; r <= 3; r++) {
                    cs.moveTo(72, top - r * 18);
                    cs.lineTo(400, top - r * 18);
                    cs.stroke();
                }
                for (int x : new int[] {72, 236, 400}) {
                    cs.moveTo(x, top);
                    cs.lineTo(x, top - 54);
                    cs.stroke();
                }
                text(cs, bold, 10, 76, top - 13, "Fruit");
                text(cs, bold, 10, 240, top - 13, "Count");
                text(cs, regular, 10, 76, top - 31, "Apples");
                text(cs, regular, 10, 240, top - 31, "cellone");
                text(cs, regular, 10, 76, top - 49, "Pears");
                text(cs, regular, 10, 240, top - 49, "celltwo");
                text(cs, regular, 10, 72, top - 80, "Closing paragraph after the table.");
            }
            doc.save(pdf.toFile());
        }
        Path epub = dir.resolve("captioned.epub");
        OfficeConvert.convert(pdf, epub);
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(epub)))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                parts.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        String chapter = parts.entrySet().stream()
                .filter(e -> e.getKey().startsWith("OEBPS/text/ch"))
                .map(Map.Entry::getValue).reduce("", String::concat);
        assertTrue(chapter.contains("<table"), chapter);
        assertTrue(chapter.contains("cellone"), chapter);
        // A PDF has no caption element: its caption line is ordinary text, so the
        // EPUB keeps it as the block before the table rather than dropping it.
        assertTrue(chapter.contains("Table 1 - apples and pears"), chapter);
        assertTrue(chapter.indexOf("Table 1 - apples and pears") < chapter.indexOf("<table"), chapter);
    }
}
