package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;

import stirling.software.officeconvert.layout.ColumnFinder;
import stirling.software.officeconvert.layout.ColumnFinder.Band;
import stirling.software.officeconvert.layout.ColumnFinder.Item;

/**
 * Column detection on dense pages must keep the exact band decisions of the
 * original per-seed scan (cost pass): these shapes pin the bands and the
 * DOCX reading order. No timing assertions.
 */
class ColumnCostIdentityTest {

    private static List<Item> dense(int cols, int rows, boolean justified, float size, float pitch) {
        float margin = 36f;
        float gutter = 18f;
        float colW = (612f - 2 * margin - (cols - 1) * gutter) / cols;
        List<Item> items = new ArrayList<>();
        for (int c = 0; c < cols; c++) {
            float x = margin + c * (colW + gutter);
            for (int r = 0; r < rows; r++) {
                float top = 54f + r * pitch;
                float w = justified ? colW : colW * (0.65f + ((r * 37 + c * 11) % 35) / 100f);
                items.add(new Item(x, top, x + w, top + size, top + size, true, 30));
            }
        }
        return items;
    }

    private static Band multiColumnBand(List<Band> bands) {
        for (Band b : bands) {
            if (b.multiColumn()) {
                return b;
            }
        }
        throw new AssertionError("no multi-column band in " + bands.size() + " bands");
    }

    private static void assertColumns(Band band, float[][] expected) {
        assertEquals(expected.length, band.columns().size(), "column count");
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i][0], band.columns().get(i)[0], 0.5f, "column " + i + " left");
            assertEquals(expected[i][1], band.columns().get(i)[1], 0.5f, "column " + i + " right");
        }
    }

    @Test
    void denseThreeJustifiedColumnsAreDetected() {
        List<Band> bands = ColumnFinder.find(dense(3, 87, true, 6.5f, 8f), 36, 576, 792, 6.5f);
        assertColumns(multiColumnBand(bands), new float[][] {{36, 204}, {222, 390}, {408, 576}});
    }

    @Test
    void denseThreeRaggedColumnsAreDetected() {
        List<Band> bands = ColumnFinder.find(dense(3, 87, false, 6.5f, 8f), 36, 576, 792, 6.5f);
        Band band = multiColumnBand(bands);
        assertEquals(3, band.columns().size());
        assertEquals(1, band.columnAt(300f));
        assertEquals(2, band.columnAt(450f));
        assertEquals(0, band.columnAt(60f));
    }

    @Test
    void denseFourJustifiedColumnsAreDetected() {
        List<Band> bands = ColumnFinder.find(dense(4, 87, true, 6.5f, 8f), 36, 576, 792, 6.5f);
        assertEquals(4, multiColumnBand(bands).columns().size());
    }

    @Test
    void singleColumnStaysSingle() {
        List<Band> bands = ColumnFinder.find(dense(1, 400, true, 6.5f, 8f), 36, 576, 792, 6.5f);
        assertEquals(1, bands.size());
        assertEquals(1, bands.getFirst().columns().size());
    }

    private static List<Item> shortRows(int rows) {
        List<Item> items = new ArrayList<>();
        for (float x : new float[] {50f, 327f}) {
            for (int r = 0; r < rows; r++) {
                float top = 140f + r * 16f;
                items.add(new Item(x, top, x + 220f, top + 11f, top + 11f, true, 35));
            }
        }
        return items;
    }

    @Test
    void twoRowColumnsKeepTheBaseDecision() {
        // Genuine two-line columns stay undetected on origin/main (the lane
        // owns changing that); the cost pass must not change the decision.
        List<Band> bands = ColumnFinder.find(shortRows(2), 50, 562, 792, 11f);
        assertEquals(1, bands.size());
        assertEquals(1, bands.getFirst().columns().size());
    }

    @Test
    void threeRowColumnsAreDetected() {
        List<Band> bands = ColumnFinder.find(shortRows(3), 50, 562, 792, 11f);
        assertColumns(multiColumnBand(bands), new float[][] {{50, 270}, {327, 562}});
    }

    @Test
    void sidebarBesideMainColumnIsDetected() {
        List<Item> items = new ArrayList<>();
        for (int r = 0; r < 60; r++) {
            float top = 54f + r * 11f;
            items.add(new Item(36, top, 386, top + 8f, top + 8f, true, 40));
        }
        for (int r = 0; r < 30; r++) {
            float top = 60f + r * 13f;
            items.add(new Item(420, top, 570, top + 8f, top + 8f, true, 25));
        }
        Band band = multiColumnBand(ColumnFinder.find(items, 36, 576, 792, 8f));
        assertEquals(2, band.columns().size());
        assertEquals(420f, band.columns().get(1)[0], 0.5f);
    }

    @TempDir Path dir;

    @Test
    void denseThreeColumnPdfReadsInColumnOrder() throws Exception {
        PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        int rows = 14;
        float[] xs = {50f, 220f, 390f};
        String[][] tokens = new String[3][rows];
        for (int c = 0; c < 3; c++) {
            for (int r = 0; r < rows; r++) {
                tokens[c][r] = "" + "ABC".charAt(c) + String.format("%02d", r + 1);
            }
        }
        Path pdf = dir.resolve("dense3.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                for (int r = rows - 1; r >= 0; r--) {
                    for (int c = 2; c >= 0; c--) {
                        String text = tokens[c][r] + " alpha bravo charlie delta echo";
                        while (font.getStringWidth(text) / 1000f * 11f > 158f) {
                            text = text.substring(0, text.lastIndexOf(' '));
                        }
                        cs.beginText();
                        cs.setFont(font, 11f);
                        cs.newLineAtOffset(xs[c], 700f - r * 16f);
                        cs.showText(text);
                        cs.endText();
                    }
                }
            }
            doc.save(pdf.toFile());
        }
        Path docx = dir.resolve("dense3.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        List<String> expected = new ArrayList<>();
        for (String[] col : tokens) {
            expected.addAll(List.of(col));
        }
        assertEquals(expected, docxTokens(docx));
    }

    private static List<String> docxTokens(Path docx) throws Exception {
        Set<String> seen = new LinkedHashSet<>();
        Pattern marker = Pattern.compile("[ABC]\\d\\d");
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            var entry = zip.getEntry("word/document.xml");
            var root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                    .parse(zip.getInputStream(entry));
            var nodes = root.getElementsByTagName("w:t");
            for (int i = 0; i < nodes.getLength(); i++) {
                Matcher m = marker.matcher(((Element) nodes.item(i)).getTextContent());
                while (m.find()) {
                    seen.add(m.group());
                }
            }
        }
        return new ArrayList<>(seen);
    }
}
