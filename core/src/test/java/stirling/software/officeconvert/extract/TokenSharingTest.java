package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToText;

class TokenSharingTest {

    // The second graphics pass over a page and its form must replay the arrays the first pass recorded:
    // a re-parse would store a different array under the same keys.
    @Test
    void secondGraphicsPassReplaysTheRecordedPageAndFormTokens() throws IOException {
        try (PDDocument doc = docWithForm()) {
            PDPage page = doc.getPage(0);
            ParsedStreams parsed = new ParsedStreams();
            PageGraphics first = GraphicsCollector.read(page, PageReader.displayTransform(page.getCropBox(), 0), 612, 792, parsed);
            Object[] pageTokens = parsed.take(page.getCOSObject());
            Object[] formTokens = parsed.take(formCos(doc));
            assertNotNull(pageTokens);
            assertNotNull(formTokens);

            PageGraphics second = GraphicsCollector.read(page, PageReader.displayTransform(page.getCropBox(), 0), 612, 792, parsed);

            assertSame(pageTokens, parsed.take(page.getCOSObject()));
            assertSame(formTokens, parsed.take(formCos(doc)));
            assertEquals(first.fills().size(), second.fills().size());
            assertTrue(second.fills().size() > 0);
        }
    }

    // Extract, a second extract on the same reader, and glyph-only plus complete() all see the same text
    // and graphics, including the TJ array and the twice-placed form text.
    @Test
    void everyExtractPassOverOneDocumentSeesTheSameGlyphsAndGraphics() throws IOException {
        try (PDDocument doc = docWithForm()) {
            PageReader reader = new PageReader(doc);
            String first = summary(reader, true);
            String second = summary(reader, true);
            assertEquals("MoveFORMFORM|3", first);
            assertEquals(first, second);

            PageReader glyphsFirst = new PageReader(doc);
            List<PageData> glyphsOnly = new ArrayList<>();
            glyphsFirst.read(0, 0, false, glyphsOnly::add);
            assertEquals(first, summarize(glyphsFirst.complete(glyphsOnly.getFirst())));
        }
    }

    // The dict-with-a-reference shape ends the stream for every consumer on the stock lexer, and the
    // binary-garbage shape is skipped over; sharing the recorded tokens must not change either outcome.
    @Test
    void damagedStreamsKeepTheirSurvivingTextOnEveryPass() throws Exception {
        assertDamaged(controlBytes(), "BeforeAfter|1");
        assertDamaged(dictRefBytes(), "|0");
        assertDamaged(binaryGarbageBytes(), "FirstSecond|1");
    }

    @Test
    void damagedStreamsDrawTheSameStockAndReplayed() throws Exception {
        assertSameDrawing(controlBytes(), false);
        assertSameDrawing(dictRefBytes(), true);
        assertSameDrawing(binaryGarbageBytes(), false);
        assertSameDrawing(binaryControlBytes(), false);
    }

    // Pages drawn interleaved stay parsed once each while they fit the shared budget.
    @Test
    void interleavedPagesStayParsedOnceEach() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage first = page(doc, "1 0 0 rg 10 10 50 50 re f");
            PDPage second = page(doc, "0 0 1 rg 10 10 50 50 re f");
            PageTokens tokens = new PageTokens();
            Object[] firstTokens = tokens.of(first);
            Object[] secondTokens = tokens.of(second);
            assertNotSame(firstTokens, secondTokens);
            assertSame(firstTokens, tokens.of(first));
            assertSame(secondTokens, tokens.of(second));
        }
    }

    @Test
    void theSynthFixtureExtractsTheSameTextOnEveryPass() throws Exception {
        byte[] pdf;
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/token-sharing/input.pdf")) {
            pdf = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/token-sharing/output.txt")) {
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PageReader reader = new PageReader(doc);
            List<String> first = glyphTexts(reader);
            List<String> second = glyphTexts(reader);
            assertEquals(List.of("AlphaBetaFORMTEXTFORMTEXT", "GammaFORMTEXT"), first);
            assertEquals(first, second);
            assertEquals(expected, PdfToText.text(doc, new PdfToDocx.Options(0, 0, true, 72f, null)));
        }
    }

    private static List<String> glyphTexts(PageReader reader) throws IOException {
        List<String> texts = new ArrayList<>();
        reader.read(0, 1, true, p -> {
            StringBuilder sb = new StringBuilder();
            p.glyphs().forEach(g -> sb.append(g.text));
            texts.add(sb.toString());
        });
        return texts;
    }

    private static String summary(PageReader reader, boolean graphics) throws IOException {
        List<String> out = new ArrayList<>();
        reader.read(0, 0, graphics, p -> out.add(summarize(p)));
        return out.getFirst();
    }

    private static String summarize(PageData page) {
        StringBuilder sb = new StringBuilder();
        page.glyphs().forEach(g -> sb.append(g.text));
        return sb.append('|').append(page.graphics().fills().size()).toString();
    }

    private static void assertDamaged(byte[] content, String expected) throws Exception {
        try (PDDocument doc = damagedDoc(content)) {
            PageReader reader = new PageReader(doc);
            assertEquals(expected, summary(reader, true), "first pass");
            assertEquals(expected, summary(reader, true), "second pass");
            PageReader glyphsFirst = new PageReader(doc);
            List<PageData> glyphsOnly = new ArrayList<>();
            glyphsFirst.read(0, 0, false, glyphsOnly::add);
            assertEquals(expected, summarize(glyphsFirst.complete(glyphsOnly.getFirst())), "complete");
        }
    }

    private static void assertSameDrawing(byte[] content, boolean blank) throws Exception {
        try (PDDocument doc = damagedDoc(content)) {
            PageTokens tokens = new PageTokens();
            assertNotNull(tokens.of(doc.getPage(0)));
            int[] stock = pixels(new Drawing(doc, null).renderImage(0, 0.5f, ImageType.ARGB));
            int[] replayed = pixels(new Drawing(doc, tokens).renderImage(0, 0.5f, ImageType.ARGB));
            int[] replayedAgain = pixels(new Drawing(doc, tokens).renderImage(0, 0.5f, ImageType.ARGB));
            assertArrayEquals(stock, replayed);
            assertArrayEquals(stock, replayedAgain);
            long distinct = Arrays.stream(stock).distinct().count();
            if (blank) {
                assertEquals(1, distinct, "stock draws nothing on this shape");
            } else {
                assertTrue(distinct > 1, "stock draws on this shape");
            }
        }
    }

    private static byte[] controlBytes() throws IOException {
        return ("BT /F1 18 Tf 72 700 Td (Before) Tj ET BT /F1 18 Tf 72 650 Td (After) Tj ET"
                + " 1 0 0 rg 50 50 100 100 re f").getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] dictRefBytes() throws IOException {
        return ("<< /Type /Catalog /Pages 99 0 R >> BT /F1 18 Tf 72 700 Td (Before) Tj ET"
                + " BT /F1 18 Tf 72 650 Td (After) Tj ET 1 0 0 rg 50 50 100 100 re f")
                .getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] binaryGarbageBytes() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("BT /F1 18 Tf 72 700 Td (First) Tj ET ".getBytes(StandardCharsets.ISO_8859_1));
        out.write(new byte[] {(byte) 0x80, (byte) 0xFF, 0x01});
        out.write(" BT /F1 18 Tf 72 650 Td (Second) Tj ET 1 0 0 rg 50 50 100 100 re f".getBytes(StandardCharsets.ISO_8859_1));
        return out.toByteArray();
    }

    private static byte[] binaryControlBytes() throws IOException {
        return ("BT /F1 18 Tf 72 700 Td (First) Tj ET BT /F1 18 Tf 72 650 Td (Second) Tj ET"
                + " 1 0 0 rg 50 50 100 100 re f").getBytes(StandardCharsets.ISO_8859_1);
    }

    private static PDDocument damagedDoc(byte[] content) throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(PDRectangle.LETTER);
        PDResources res = new PDResources();
        res.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        page.setResources(res);
        COSStream stream = doc.getDocument().createCOSStream();
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content);
        }
        page.getCOSObject().setItem(COSName.CONTENTS, stream);
        doc.addPage(page);
        return doc;
    }

    private static PDDocument docWithForm() throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(PDRectangle.LETTER);
        PDResources res = new PDResources();
        res.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        PDFormXObject form = new PDFormXObject(doc);
        form.setBBox(new PDRectangle(200, 200));
        PDResources formRes = new PDResources();
        formRes.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        form.setResources(formRes);
        write(form.getContentStream(), "BT /F1 10 Tf 5 150 Td (FORM) Tj ET 1 0 0 rg 0 0 50 20 re f");
        res.put(COSName.getPDFName("Fm1"), form);
        page.setResources(res);
        writeStream(doc, page,
                "BT /F1 18 Tf 72 700 Td [(Mo) 100 (ve)] TJ ET q 1 0 0 1 0 0 cm /Fm1 Do Q"
                        + " q 1 0 0 1 0 100 cm /Fm1 Do Q 1 0 0 rg 50 50 100 100 re f");
        doc.addPage(page);
        return doc;
    }

    private static org.apache.pdfbox.cos.COSBase formCos(PDDocument doc) throws IOException {
        return doc.getPage(0).getResources().getXObject(COSName.getPDFName("Fm1")).getCOSObject();
    }

    private static PDPage page(PDDocument doc, String content) throws IOException {
        PDPage page = new PDPage(new PDRectangle(300, 300));
        PDStream stream = new PDStream(doc);
        write(stream, content);
        page.setContents(stream);
        doc.addPage(page);
        return page;
    }

    private static void writeStream(PDDocument doc, PDPage page, String content) throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.ISO_8859_1));
        }
        page.getCOSObject().setItem(COSName.CONTENTS, stream);
    }

    private static void write(PDStream stream, String text) throws IOException {
        try (OutputStream out = stream.createOutputStream()) {
            out.write(text.getBytes(StandardCharsets.ISO_8859_1));
        }
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    private static final class Drawing extends PDFRenderer {
        private final PageTokens tokens;

        Drawing(PDDocument doc, PageTokens tokens) {
            super(doc);
            this.tokens = tokens;
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
            return new GuardedRenderer.Drawer(parameters, "a test", tokens);
        }
    }
}
