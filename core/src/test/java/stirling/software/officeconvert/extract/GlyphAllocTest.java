package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.state.PDGraphicsState;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;
import org.junit.jupiter.api.Test;

class GlyphAllocTest {

    @Test
    void denseTextOnSeveralPagesKeepsEveryWord() throws Exception {
        StringBuilder content = new StringBuilder("BT /F1 10 Tf 14 TL 72 756 Td\n");
        for (int line = 0; line < 6; line++) {
            content.append("(Line ").append(line).append(" jumps over the lazy dog) Tj T*\n");
        }
        content.append("ET\n");
        try (PDDocument document = Loader.loadPDF(pdf(3, content.toString()))) {
            List<PageData> pages = read(document);
            assertEquals(3, pages.size());
            String expected = "Line 0 jumps over the lazy dog"
                    + "Line 1 jumps over the lazy dog"
                    + "Line 2 jumps over the lazy dog"
                    + "Line 3 jumps over the lazy dog"
                    + "Line 4 jumps over the lazy dog"
                    + "Line 5 jumps over the lazy dog";
            for (PageData page : pages) {
                assertEquals(expected, joined(page.glyphs()));
            }
        }
    }

    @Test
    void tjKerningArraysKeepTheirText() throws Exception {
        String content = "BT /F1 12 Tf 72 700 Td\n"
                + "[(TJ kern) -180 (ing arra) 120 (y here)] TJ ET\n"
                + "BT /F1 12 Tf 72 660 Td [(A) -137 (B) 200 (C) -50 (D)] TJ ET\n";
        try (PDDocument document = Loader.loadPDF(pdf(1, content))) {
            assertEquals("TJ kerning array hereABCD", joined(read(document).getFirst().glyphs()));
        }
    }

    @Test
    void ligatureDifferencesDecomposeToFi() throws Exception {
        try (PDDocument document = new PDDocument()) {
            document.addPage(page(document, "BT /F2 12 Tf 72 700 Td (A) Tj ET\n"
                    + "BT /F1 12 Tf 72 660 Td (After ligature line) Tj ET\n", true, false));
            assertEquals("fiAfter ligature line", joined(read(document).getFirst().glyphs()));
        }
    }

    @Test
    void combiningAccentAttachesToItsBase() throws Exception {
        try (PDDocument document = new PDDocument()) {
            document.addPage(page(document, "BT /F2 12 Tf 72 700 Td (AB) Tj ET\n", false, true));
            List<Glyph> glyphs = read(document).getFirst().glyphs();
            assertEquals(1, glyphs.size());
            assertEquals("\u00E9", glyphs.getFirst().text);
        }
    }

    @Test
    void twoColumnsKeepBothColumns() throws Exception {
        String content = "BT /F1 10 Tf 320 700 Td (Right column line) Tj ET\n"
                + "BT /F1 10 Tf 72 700 Td (Left column line) Tj ET\n";
        try (PDDocument document = Loader.loadPDF(pdf(1, content))) {
            List<Glyph> glyphs = read(document).getFirst().glyphs();
            assertEquals("Right column lineLeft column line", joined(glyphs));
            assertTrue(glyphs.stream().anyMatch(g -> g.x < 100));
            assertTrue(glyphs.stream().anyMatch(g -> g.x > 300));
        }
    }

    @Test
    void rotatedTextStaysInTheRotatedList() throws Exception {
        String content = "BT /F1 12 Tf 72 700 Td (Horizontal) Tj ET\n"
                + "BT /F1 12 Tf 0 1 -1 0 540 100 Tm (Rotated) Tj ET\n"
                + "BT /F1 12 Tf -1 0 0 -1 300 200 Tm (Upside) Tj ET\n";
        try (PDDocument document = Loader.loadPDF(pdf(1, content))) {
            PageData page = read(document).getFirst();
            assertEquals("Horizontal", joined(page.glyphs()));
            assertEquals("RotatedUpside", joined(page.rotated()));
        }
    }

    @Test
    void fixtureExtractionMatchesTheRecordedOutput() throws Exception {
        byte[] input = getClass().getResourceAsStream("/synth/glyph-alloc/input.pdf").readAllBytes();
        String expected = new String(
                getClass().getResourceAsStream("/synth/glyph-alloc/output.txt").readAllBytes(),
                StandardCharsets.UTF_8);
        assertEquals(expected, extractAll(input));
    }

    @Test
    void fastPositionMatchesTextPositionGetters() throws Exception {
        PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        Random random = new Random(101101);
        List<Matrix> fixed = List.of(
                new Matrix(1, 0, 0, 1, 30, 40),
                new Matrix(0, 1, -1, 0, 300, 40),
                new Matrix(-1, 0, 0, -1, 300, 700),
                new Matrix(0, -1, 1, 0, 40, 700),
                new Matrix(1, 0.3f, 0.2f, 1, 30, 40),
                new Matrix(-2, 0, 0, 3, 300, 40));
        for (int crop = 0; crop < 2; crop++) {
            PDRectangle box = new PDRectangle(crop * -7, crop * -11, 612, 792);
            for (int rotation = 0; rotation < 360; rotation += 90) {
                PDPage page = new PDPage(box);
                page.setRotation(rotation);
                TextPositions positions = new TextPositions(new UnmappedGlyphs(TextPositions.GLYPHS));
                positions.page(page);
                for (int i = 0; i < 100; i++) {
                    Matrix text = i < fixed.size() ? fixed.get(i) : matrix(random);
                    Matrix ctm = i < fixed.size() ? new Matrix(1, 0, 0, 1, 0, 0) : matrix(random);
                    float size = random.nextFloat(6, 40);
                    float scaling = random.nextFloat(50, 200);
                    PDGraphicsState state = new PDGraphicsState(box);
                    state.setCurrentTransformationMatrix(ctm);
                    state.getTextState().setFontSize(size);
                    state.getTextState().setHorizontalScaling(scaling);
                    Matrix trm = new Matrix(size * scaling / 100f, 0, 0, size, 0, 0)
                            .multiply(text).multiply(ctm);
                    Vector displacement = font.getDisplacement('A');
                    TextPosition expected = positions.of(state, text, trm, font, 'A', displacement);
                    TextPositions.Position actual =
                            positions.ofFast(state, text, trm, font, 'A', displacement);
                    assertNotNull(expected);
                    assertNotNull(actual);
                    assertBits(expected.getEndX(), actual.endX);
                    assertBits(expected.getEndY(), actual.endY);
                    assertEquals(expected.getDir(), actual.direction, 0.0f);
                    assertBits(expected.getXDirAdj(), actual.xDirAdj);
                    assertBits(expected.getYDirAdj(), actual.yDirAdj);
                    assertBits(expected.getWidthDirAdj(), actual.widthDirAdj);
                    assertBits(expected.getXScale(), actual.xScale);
                    assertBits(expected.getYScale(), actual.yScale);
                    assertBits(expected.getWidthOfSpace(), actual.widthOfSpace);
                    assertBits(expected.getHeightDir(), actual.heightDir);
                    assertEquals(expected.getFontSizeInPt(), actual.fontSizePt);
                    assertBits(expected.getPageWidth(), actual.pageWidth);
                    assertBits(expected.getPageHeight(), actual.pageHeight);
                    assertEquals(expected.getUnicode(), actual.unicode);
                    assertEquals(expected.getCharacterCodes()[0], actual.code);
                    assertSame(font, actual.font);
                }
            }
        }
    }

    private static void assertBits(float expected, float actual) {
        assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(actual));
    }

    private static Matrix matrix(Random random) {
        return new Matrix(random.nextFloat(-8, 8), random.nextFloat(-8, 8),
                random.nextFloat(-8, 8), random.nextFloat(-8, 8),
                random.nextFloat(-2000, 2000), random.nextFloat(-2000, 2000));
    }

    private static List<PageData> read(PDDocument document) throws Exception {
        List<PageData> pages = new ArrayList<>();
        new PageReader(document).read(0, document.getNumberOfPages() - 1, false, pages::add);
        return pages;
    }

    private static String joined(List<Glyph> glyphs) {
        StringBuilder sb = new StringBuilder();
        for (Glyph g : glyphs) {
            sb.append(g.text);
        }
        return sb.toString();
    }

    static String extractAll(byte[] pdfBytes) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            int[] index = {0};
            new PageReader(document).read(0, document.getNumberOfPages() - 1, false, page -> {
                sb.append("==PAGE ").append(index[0]++).append(" dir=").append(page.direction()).append('\n');
                sb.append("G:").append(joined(page.glyphs())).append('\n');
                sb.append("H:").append(joined(page.hidden())).append('\n');
                sb.append("R:").append(joined(page.rotated())).append('\n');
            });
        }
        return sb.toString();
    }

    private static byte[] pdf(int pages, String content) throws Exception {
        try (PDDocument document = new PDDocument()) {
            for (int i = 0; i < pages; i++) {
                document.addPage(page(document, content, false, false));
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    private static PDPage page(PDDocument document, String content, boolean ligature, boolean combining)
            throws Exception {
        PDPage page = new PDPage();
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        if (ligature) {
            resources.put(COSName.getPDFName("F2"), differencesFont(document, new String[] {"fi"}, new float[] {278, 600}));
        }
        if (combining) {
            resources.put(COSName.getPDFName("F2"),
                    differencesFont(document, new String[] {"e", "acutecomb"}, new float[] {600, 0}));
        }
        page.setResources(resources);
        PDStream stream = new PDStream(document);
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(stream);
        return page;
    }

    private static PDFont differencesFont(PDDocument document, String[] names, float[] widths) throws Exception {
        COSDictionary dict = new COSDictionary();
        dict.setItem(COSName.TYPE, COSName.FONT);
        dict.setItem(COSName.SUBTYPE, COSName.TYPE1);
        dict.setName(COSName.BASE_FONT, "Helvetica");
        dict.setInt(COSName.FIRST_CHAR, 65);
        dict.setInt(COSName.LAST_CHAR, 64 + widths.length);
        COSArray widthArray = new COSArray();
        for (float width : widths) {
            widthArray.add(new COSFloat(width));
        }
        dict.setItem(COSName.WIDTHS, widthArray);
        COSDictionary encoding = new COSDictionary();
        encoding.setItem(COSName.TYPE, COSName.ENCODING);
        COSArray differences = new COSArray();
        differences.add(COSInteger.get(65));
        for (String name : names) {
            differences.add(COSName.getPDFName(name));
        }
        encoding.setItem(COSName.DIFFERENCES, differences);
        dict.setItem(COSName.ENCODING, encoding);
        return new PDType1Font(dict);
    }
}
