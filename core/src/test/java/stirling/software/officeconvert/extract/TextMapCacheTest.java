package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDCIDFontType2;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.junit.jupiter.api.Test;

// The embedded-program lookup behind text recovery used to be rebuilt for every new font
// instance: once by TextMaps seeding, again by glyph recovery, and again on every later pass
// over the same loaded document. These tests pin the build counts by font-object identity:
// a shared font is built once, distinct font objects are never merged.
class TextMapCacheTest {

    private static final String LINE = "Hello cached world 42";

    @Test
    void sameType0FontAcrossManyPagesBuildsOnce() throws IOException {
        byte[] pdf = type0Pdf(1, new int[] {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0},
                texts(LINE, 12).toArray(new String[0]), true);
        try (PDDocument document = Loader.loadPDF(pdf)) {
            long seed0 = TextMaps.seedBuilds();
            long builds0 = UnicodeRecovery.lookupBuilds();
            List<String> first = extract(document);
            assertEquals(texts(LINE, 12), first);
            assertEquals(1, TextMaps.seedBuilds() - seed0);
            assertEquals(1, UnicodeRecovery.lookupBuilds() - builds0);

            long seed1 = TextMaps.seedBuilds();
            long builds1 = UnicodeRecovery.lookupBuilds();
            assertEquals(first, extract(document));
            assertEquals(0, TextMaps.seedBuilds() - seed1);
            assertEquals(0, UnicodeRecovery.lookupBuilds() - builds1);
        }
    }

    @Test
    void reseedingUsesTheCachedScan() throws IOException {
        byte[] pdf = type0Pdf(1, new int[] {0, 0}, texts(LINE, 2).toArray(new String[0]), true);
        try (PDDocument document = Loader.loadPDF(pdf)) {
            COSDictionary dict = document.getPage(0).getResources()
                    .getFont(COSName.getPDFName("F1")).getCOSObject();
            long seed0 = TextMaps.seedBuilds();
            long builds0 = UnicodeRecovery.lookupBuilds();
            TextMaps.seed(document);
            assertEquals(1, TextMaps.seedBuilds() - seed0);
            assertEquals(1, UnicodeRecovery.lookupBuilds() - builds0);
            byte[] first = streamBytes(dict);

            dict.removeItem(COSName.TO_UNICODE);
            long seed1 = TextMaps.seedBuilds();
            long builds1 = UnicodeRecovery.lookupBuilds();
            TextMaps.seed(document);
            assertEquals(0, TextMaps.seedBuilds() - seed1);
            assertEquals(0, UnicodeRecovery.lookupBuilds() - builds1);
            assertArrayEquals(first, streamBytes(dict));
        }
    }

    @Test
    void replacingTheProgramStreamMissesTheWeakCache() throws Exception {
        byte[] pdf = type0Pdf(1, new int[] {0, 0}, texts(LINE, 2).toArray(new String[0]), true);
        try (PDDocument document = Loader.loadPDF(pdf)) {
            COSDictionary dict = document.getPage(0).getResources()
                    .getFont(COSName.getPDFName("F1")).getCOSObject();
            TextMaps.seed(document);
            dict.removeItem(COSName.TO_UNICODE);
            // Swap in a byte-identical but distinct program stream object: the weak entry's
            // program component no longer matches, so the scan runs again instead of serving
            // the stale reading.
            COSDictionary descendant = (COSDictionary) dict.getCOSArray(COSName.DESCENDANT_FONTS).getObject(0);
            COSDictionary descriptor = (COSDictionary) descendant.getDictionaryObject(COSName.FONT_DESC);
            org.apache.pdfbox.cos.COSStream program = (org.apache.pdfbox.cos.COSStream) descriptor
                    .getDictionaryObject(COSName.FONT_FILE2);
            byte[] programBytes;
            try (InputStream in = program.createInputStream()) {
                programBytes = in.readAllBytes();
            }
            org.apache.pdfbox.cos.COSStream replacement = document.getDocument().createCOSStream();
            try (OutputStream out = replacement.createOutputStream()) {
                out.write(programBytes);
            }
            descriptor.setItem(COSName.FONT_FILE2, replacement);
            long seed0 = TextMaps.seedBuilds();
            long builds0 = UnicodeRecovery.lookupBuilds();
            TextMaps.seed(document);
            assertEquals(1, TextMaps.seedBuilds() - seed0, "a replaced program object rescans");
            assertEquals(1, UnicodeRecovery.lookupBuilds() - builds0, "a replaced program object rebuilds");
            assertEquals(texts(LINE, 2), extract(document));
        }
    }

    @Test
    void twoType0FontsAlternatingBuildTwice() throws IOException {
        List<String> expected = List.of("Alpha font one", "Bravo font two", "Alpha font one",
                "Bravo font two", "Alpha font one", "Bravo font two");
        byte[] pdf = type0Pdf(2, new int[] {0, 1, 0, 1, 0, 1}, expected.toArray(new String[0]), true);
        try (PDDocument document = Loader.loadPDF(pdf)) {
            long seed0 = TextMaps.seedBuilds();
            long builds0 = UnicodeRecovery.lookupBuilds();
            assertEquals(expected, extract(document));
            assertEquals(2, TextMaps.seedBuilds() - seed0);
            assertEquals(2, UnicodeRecovery.lookupBuilds() - builds0);

            long builds1 = UnicodeRecovery.lookupBuilds();
            assertEquals(expected, extract(document));
            assertEquals(0, UnicodeRecovery.lookupBuilds() - builds1);
        }
    }

    @Test
    void fontPerPageControlBuildsPerFont() throws IOException {
        List<String> expected = List.of("First page", "Second page", "Third page");
        byte[] pdf = type0Pdf(3, new int[] {0, 1, 2}, expected.toArray(new String[0]), true);
        try (PDDocument document = Loader.loadPDF(pdf)) {
            long seed0 = TextMaps.seedBuilds();
            long builds0 = UnicodeRecovery.lookupBuilds();
            assertEquals(expected, extract(document));
            assertEquals(3, TextMaps.seedBuilds() - seed0);
            assertEquals(3, UnicodeRecovery.lookupBuilds() - builds0);
        }
    }

    @Test
    void simpleTrueTypeBuildsOnceAcrossPasses() throws IOException {
        byte[] pdf = simplePdf(6);
        try (PDDocument document = Loader.loadPDF(pdf)) {
            long builds0 = UnicodeRecovery.lookupBuilds();
            assertEquals(texts(LINE, 6), extract(document));
            assertEquals(1, UnicodeRecovery.lookupBuilds() - builds0);

            long builds1 = UnicodeRecovery.lookupBuilds();
            assertEquals(texts(LINE, 6), extract(document));
            assertEquals(0, UnicodeRecovery.lookupBuilds() - builds1);
        }
    }

    @Test
    void trioFixtureExtractsExpectedTextWithTwoBuilds() throws IOException {
        byte[] pdf;
        String expected;
        try (InputStream in = TextMapCacheTest.class.getResourceAsStream("/synth/textmap-cache/input.pdf")) {
            assertTrue(in != null, "trio input.pdf missing");
            pdf = in.readAllBytes();
        }
        try (InputStream in = TextMapCacheTest.class.getResourceAsStream("/synth/textmap-cache/output.txt")) {
            assertTrue(in != null, "trio output.txt missing");
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        }
        try (PDDocument document = Loader.loadPDF(pdf)) {
            long builds0 = UnicodeRecovery.lookupBuilds();
            List<String> pages = extract(document);
            // Type0 and simple TrueType programs are each built once; Type1C has no program lookup
            assertEquals(2, UnicodeRecovery.lookupBuilds() - builds0);
            assertEquals(expected, String.join("\n", pages));
        }
    }

    private static byte[] streamBytes(COSDictionary dict) throws IOException {
        try (InputStream in = dict.getCOSStream(COSName.TO_UNICODE).createInputStream()) {
            return in.readAllBytes();
        }
    }

    private static List<String> texts(String line, int count) {
        List<String> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            out.add(line);
        }
        return out;
    }

    private static List<String> extract(PDDocument document) throws IOException {
        List<PageData> pages = new ArrayList<>();
        new PageReader(document).read(0, document.getNumberOfPages() - 1, false, pages::add);
        List<String> out = new ArrayList<>(pages.size());
        for (PageData page : pages) {
            StringBuilder sb = new StringBuilder();
            for (Glyph g : page.glyphs()) {
                sb.append(g.text);
            }
            out.add(sb.toString());
        }
        return out;
    }

    private static byte[] type0Pdf(int fontCount, int[] fontPerPage, String[] texts, boolean stripTu)
            throws IOException {
        try (PDDocument document = new PDDocument()) {
            List<PDType0Font> fonts = new ArrayList<>();
            for (int i = 0; i < fontCount; i++) {
                PDType0Font font;
                try (InputStream in = PDDocument.class.getResourceAsStream(
                        "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
                    font = PDType0Font.load(document, in, false);
                }
                if (stripTu) {
                    font.getCOSObject().removeItem(COSName.TO_UNICODE);
                }
                fonts.add(font);
            }
            for (int p = 0; p < texts.length; p++) {
                PDType0Font font = fonts.get(fontPerPage[p]);
                PDPage page = new PDPage(PDRectangle.LETTER);
                document.addPage(page);
                PDResources resources = new PDResources();
                resources.put(COSName.getPDFName("F1"), font);
                page.setResources(resources);
                TrueTypeFont ttf = ((PDCIDFontType2) font.getDescendantFont()).getTrueTypeFont();
                StringBuilder hex = new StringBuilder();
                for (char c : texts[p].toCharArray()) {
                    hex.append(String.format("%04X", ttf.getUnicodeCmapLookup().getGlyphId(c)));
                }
                PDStream content = new PDStream(document);
                try (OutputStream out = content.createOutputStream()) {
                    out.write(("BT /F1 14 Tf 72 700 Td <" + hex + "> Tj ET")
                            .getBytes(StandardCharsets.US_ASCII));
                }
                page.setContents(content);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] simplePdf(int pages) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDFont font;
            try (InputStream in = PDDocument.class.getResourceAsStream(
                    "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
                font = PDTrueTypeFont.load(document, in, WinAnsiEncoding.INSTANCE);
            }
            for (int p = 0; p < pages; p++) {
                PDPage page = new PDPage(PDRectangle.LETTER);
                document.addPage(page);
                PDResources resources = new PDResources();
                resources.put(COSName.getPDFName("F1"), font);
                page.setResources(resources);
                StringBuilder hex = new StringBuilder();
                for (byte b : LINE.getBytes(StandardCharsets.US_ASCII)) {
                    hex.append(String.format("%02X", b));
                }
                PDStream content = new PDStream(document);
                try (OutputStream out = content.createOutputStream()) {
                    out.write(("BT /F1 14 Tf 72 700 Td <" + hex + "> Tj ET")
                            .getBytes(StandardCharsets.US_ASCII));
                }
                page.setContents(content);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }
}
