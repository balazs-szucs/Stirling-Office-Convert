package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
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

import stirling.software.officeconvert.layout.ColumnFinder;

/**
 * Two-column pages whose lines align row-for-row must read column by column,
 * not interleaved line by line, even when a column is narrow or its script
 * packs fewer glyphs into a line (fd400).
 */
class PdfToEpubColumnsFd400Test {

    @TempDir Path dir;

    @Test
    void narrowAlignedColumnsReadColumnByColumn() throws IOException {
        Path pdf = dir.resolve("columns.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                for (int i = 1; i <= 10; i++) {
                    float y = 660f - i * 20f;
                    text(cs, 72f, y, "LEFT" + i + " left column text");
                    text(cs, 330f, y, "RIGHT" + i + " right column text");
                }
            }
            doc.save(pdf.toFile());
        }
        Path epub = dir.resolve("columns.epub");
        OfficeConvert.convert(pdf, epub);
        StringBuilder text = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(epub)))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                String part = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                if (e.getName().endsWith(".xhtml") && !e.getName().contains("nav")) {
                    text.append(part.replaceAll("<[^>]+>", " "));
                }
            }
        }
        String body = text.toString();
        int lastLeft = body.indexOf("LEFT10");
        int firstRight = body.indexOf("RIGHT1");
        assertTrue(lastLeft >= 0 && firstRight > lastLeft, "columns interleaved: " + body);
    }

    @Test
    void wideGlyphPoorLinesStillCountAsProseColumns() {
        // 18 glyphs per line, ~198pt wide at 11pt: a CJK-width line, not a table cell.
        List<ColumnFinder.Item> items = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            float base = 120f + i * 22f;
            items.add(new ColumnFinder.Item(72f, base - 9f, 270f, base + 3f, base, true, 18));
            items.add(new ColumnFinder.Item(330f, base - 9f, 528f, base + 3f, base, true, 18));
        }
        List<ColumnFinder.Band> bands = ColumnFinder.find(items, 72f, 540f, 792f, 11f);
        assertTrue(bands.stream().anyMatch(ColumnFinder.Band::multiColumn),
                "expected a two-column band, got " + bands);
    }

    private static void text(PDPageContentStream cs, float x, float y, String s) throws IOException {
        var font = new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN);
        cs.beginText();
        cs.setFont(font, 12);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }
}
