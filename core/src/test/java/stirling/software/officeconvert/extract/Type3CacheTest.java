package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;
import org.junit.jupiter.api.Test;

class Type3CacheTest {

    private static final class CountingDrawer extends GuardedRenderer.Drawer {
        int glyphs;

        CountingDrawer(PageDrawerParameters parameters) throws IOException {
            super(parameters, "a test");
        }

        @Override
        protected void showType3Glyph(Matrix matrix, PDType3Font font, int code, Vector displacement)
                throws IOException {
            glyphs++;
            super.showType3Glyph(matrix, font, code, displacement);
        }
    }

    private static final class CountingRenderer extends PDFRenderer {
        CountingDrawer drawer;

        CountingRenderer(PDDocument doc) {
            super(doc);
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
            drawer = new CountingDrawer(parameters);
            return drawer;
        }
    }

    private static final class StockRenderer extends PDFRenderer {
        StockRenderer(PDDocument doc) {
            super(doc);
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
            return super.createPageDrawer(parameters);
        }
    }

    @Test
    void repeatedGlyphsAreParsedOncePerDistinctGlyph() throws IOException {
        try (PDDocument doc = repeated()) {
            CountingRenderer guarded = new CountingRenderer(doc);
            BufferedImage image = guarded.renderImage(0, 1f, ImageType.RGB);
            assertEquals(300, guarded.drawer.glyphs);
            assertEquals(3, guarded.drawer.type3Parses());
            assertArrayEquals(pixels(new StockRenderer(doc).renderImage(0, 1f, ImageType.RGB)), pixels(image));
        }
    }

    @Test
    void aD1GlyphsOwnColourOperatorsStayIgnoredAndAD0OnesApply() throws IOException {
        try (PDDocument doc = repeated()) {
            BufferedImage image = new CountingRenderer(doc).renderImage(0, 1f, ImageType.RGB);
            // first glyph on the first line: a d1 square at 50pt from (72, 700), painted with the page colour
            assertEquals(0x0000FF, image.getRGB(84, 792 - 712) & 0xFFFFFF);
            // next glyph: b is d0 and paints itself red inside the CharProc
            assertEquals(0xFF0000, image.getRGB(129, 792 - 712) & 0xFFFFFF);
        }
    }

    @Test
    void aD1GlyphWithScnKeepsTheStockColourBehaviour() throws IOException {
        try (PDDocument doc = document(new String[] {"d"}, new String[] {
                "800 0 0 0 500 500 d1 0 0.8 0 scn 0 0 500 500 re f"}, "aaaaaaaaaa")) {
            BufferedImage image = new CountingRenderer(doc).renderImage(0, 1f, ImageType.RGB);
            // the stock scn processor does not honour the d1 colour flag, so the glyph paints green;
            // this path is left to the stock engine rather than changing that inherited behaviour
            assertEquals(0x00CC00, image.getRGB(84, 792 - 712) & 0xFFFFFF);
            assertArrayEquals(pixels(new StockRenderer(doc).renderImage(0, 1f, ImageType.RGB)), pixels(image));
        }
    }

    @Test
    void aCodeWithoutACharProcDrawsNothingAndKeepsItsText() throws IOException {
        try (PDDocument doc = document(new String[] {"a"}, new String[] {
                "900 0 0 0 500 500 d1 0 0 500 500 re f"}, "ababababab")) {
            CountingRenderer guarded = new CountingRenderer(doc);
            BufferedImage image = guarded.renderImage(0, 1f, ImageType.RGB);
            assertEquals(100, guarded.drawer.glyphs);
            assertEquals(1, guarded.drawer.type3Parses());
            assertEquals(0x0000FF, image.getRGB(84, 792 - 712) & 0xFFFFFF);
            // b has no CharProc: the slot after the first a stays blank
            assertEquals(0xFFFFFF, image.getRGB(129, 792 - 712) & 0xFFFFFF);
            assertEquals("ab".repeat(50), text(doc));
        }
    }

    @Test
    void aGlyphThatShowsTextDrawsThroughTheStockPathDepthGuard() throws IOException {
        String nested = "900 0 0 0 500 500 d1 BT /F1 12 Tf (a) Tj ET 0 0 500 500 re f";
        try (PDDocument doc = document(new String[] {"a"}, new String[] {nested}, "aaaaaaaaaa")) {
            CountingRenderer guarded = new CountingRenderer(doc);
            guarded.renderImage(0, 1f, ImageType.RGB);
            assertEquals(1, guarded.drawer.type3Parses());
            assertTrue(guarded.drawer.leftOut());
        }
    }

    @Test
    void theSynthFixtureDrawsAndExtractsTheSameAsTheStockEngine() throws IOException {
        byte[] pdf;
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/type3-cache/input.pdf");
                InputStream txt = getClass().getResourceAsStream("/synth/type3-cache/output.txt")) {
            assertTrue(in != null && txt != null);
            pdf = in.readAllBytes();
            expected = new String(txt.readAllBytes(), StandardCharsets.UTF_8).trim();
        }
        try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            CountingRenderer guarded = new CountingRenderer(doc);
            BufferedImage image = guarded.renderImage(0, 1f, ImageType.RGB);
            assertEquals(72, guarded.drawer.glyphs);
            assertEquals(4, guarded.drawer.type3Parses());
            assertArrayEquals(pixels(new StockRenderer(doc).renderImage(0, 1f, ImageType.RGB)), pixels(image));
            assertEquals(expected, text(doc));
        }
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    private static String text(PDDocument doc) throws IOException {
        List<PageData> pages = new ArrayList<>();
        new PageReader(doc).read(0, 0, false, pages::add);
        StringBuilder out = new StringBuilder();
        for (Glyph glyph : pages.getFirst().glyphs()) {
            out.append(glyph.text);
        }
        return out.toString();
    }

    private static PDDocument repeated() throws IOException {
        return document(new String[] {"a", "b", "c"}, new String[] {
                "900 0 0 0 500 500 d1 0 1 0 rg 0 0 500 500 re f",
                "600 0 d0 1 0 0 rg 0 0 500 500 re f",
                complex()}, "abc".repeat(10));
    }

    private static String complex() {
        StringBuilder ops = new StringBuilder("700 0 0 0 600 600 d1 0 0 m ");
        for (int i = 1; i <= 120; i++) {
            double angle = i * 0.37;
            ops.append(300 + (int) (280 * Math.cos(angle))).append(' ')
                    .append(300 + (int) (280 * Math.sin(angle))).append(" l ");
        }
        return ops.append("h f").toString();
    }

    private static PDDocument document(String[] names, String[] procs, String shown) throws IOException {
        PDDocument doc = new PDDocument();
        COSDictionary charProcs = new COSDictionary();
        COSArray differences = new COSArray();
        differences.add(COSInteger.get(97));
        COSArray widths = new COSArray();
        int[] advances = {900, 600, 700, 800};
        for (int i = 0; i < names.length; i++) {
            charProcs.setItem(COSName.getPDFName(names[i]), proc(doc, procs[i]));
            differences.add(COSName.getPDFName(names[i]));
            widths.add(COSInteger.get(advances[i]));
        }
        // codes past the supplied CharProcs (b in the missing-proc case) keep a declared width
        for (int code = 97 + names.length; code <= 100; code++) {
            if (shown.indexOf((char) code) >= 0) {
                differences.add(COSName.getPDFName(String.valueOf((char) code)));
                widths.add(COSInteger.get(advances[code - 97]));
            }
        }
        COSDictionary encoding = new COSDictionary();
        encoding.setItem(COSName.DIFFERENCES, differences);
        COSDictionary dict = new COSDictionary();
        dict.setItem(COSName.TYPE, COSName.FONT);
        dict.setItem(COSName.SUBTYPE, COSName.TYPE3);
        dict.setItem(COSName.FONT_MATRIX, numbers(0.001f, 0, 0, 0.001f, 0, 0));
        dict.setItem(COSName.FONT_BBOX, numbers(0, 0, 900, 600));
        dict.setItem(COSName.CHAR_PROCS, charProcs);
        dict.setItem(COSName.ENCODING, encoding);
        dict.setInt(COSName.FIRST_CHAR, 97);
        dict.setInt(COSName.LAST_CHAR, 96 + widths.size());
        dict.setItem(COSName.WIDTHS, widths);
        PDPage page = new PDPage(PDRectangle.LETTER);
        doc.addPage(page);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F1"), new PDType3Font(dict));
        page.setResources(resources);
        StringBuilder content = new StringBuilder("0 0 1 rg BT /F1 50 Tf 72 700 Td ");
        for (int line = 0; line < 10; line++) {
            content.append('(').append(shown).append(") Tj 0 -40 Td ");
        }
        content.append("ET");
        PDStream stream = new PDStream(doc);
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.toString().getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(stream);
        return doc;
    }

    private static COSStream proc(PDDocument doc, String ops) throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        try (OutputStream out = stream.createOutputStream(COSName.FLATE_DECODE)) {
            out.write(ops.getBytes(StandardCharsets.US_ASCII));
        }
        return stream;
    }

    private static COSArray numbers(float... values) {
        COSArray array = new COSArray();
        for (float value : values) {
            array.add(new COSFloat(value));
        }
        return array;
    }
}
