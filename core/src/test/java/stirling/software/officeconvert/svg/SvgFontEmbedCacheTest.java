package stirling.software.officeconvert.svg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToHtml;
import stirling.software.officeconvert.PdfToSvg;
import stirling.software.officeconvert.html.FixedHtml;

class SvgFontEmbedCacheTest {

    private static final String TEXT =
            "Quarterly revenue grew in every region 0123456789 ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    private static byte[] liberation() throws IOException {
        try (InputStream in = PDDocument.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            return in.readAllBytes();
        }
    }

    private static final class CountingSource implements FixedHtml.FontSource {
        private final byte[] ttf;
        int calls;

        CountingSource(byte[] ttf) {
            this.ttf = ttf;
        }

        @Override
        public byte[] webFont(org.apache.pdfbox.pdmodel.font.PDFont font) {
            calls++;
            return ttf;
        }
    }

    private static byte[] document(List<String> texts, boolean sharedFont) throws IOException {
        byte[] ttf = liberation();
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            PDType0Font shared = sharedFont ? PDType0Font.load(doc, new ByteArrayInputStream(ttf)) : null;
            for (String text : texts) {
                PDPage page = new PDPage(new PDRectangle(600, 200));
                doc.addPage(page);
                PDType0Font font = shared != null ? shared
                        : PDType0Font.load(doc, new ByteArrayInputStream(ttf));
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(font, 12);
                    cs.newLineAtOffset(20, 150);
                    cs.showText(text);
                    cs.endText();
                }
            }
            doc.save(pdf);
        }
        return pdf.toByteArray();
    }

    private static Map<String, String> svgPages(byte[] pdf, CountingSource source) throws IOException {
        Map<String, String> pages = new LinkedHashMap<>();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PdfToSvg.writeZip(doc, out, PdfToSvg.Options.defaults().fonts(source));
        }
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                pages.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return pages;
    }

    private static String payload(String svg) {
        int start = svg.indexOf("base64,");
        assertTrue(start >= 0, svg.substring(0, Math.min(svg.length(), 500)));
        int end = svg.indexOf(") format('truetype')", start);
        assertTrue(end > start, svg);
        return svg.substring(start + "base64,".length(), end);
    }

    private static int glyphId(String base64Font, int codePoint) throws IOException {
        byte[] bytes = Base64.getDecoder().decode(base64Font);
        try (TrueTypeFont font = new TTFParser(true).parse(new RandomAccessReadBuffer(bytes))) {
            return font.getUnicodeCmapLookup(false).getGlyphId(codePoint);
        }
    }

    @Test
    void sharedFontAcrossManyPagesSubsetsOncePerGlyphSet() throws IOException {
        // twelve pages carrying the same text and the same font object
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            texts.add(TEXT);
        }
        byte[] pdf = document(texts, true);
        CountingSource source = new CountingSource(liberation());
        long subsetsBefore = SvgFonts.SUBSET_COMPUTATIONS.get();
        long parsesBefore = SvgFonts.PROGRAM_COMPUTATIONS.get();
        Map<String, String> pages = svgPages(pdf, source);
        assertEquals(1, source.calls, "the shared program is fetched once per conversion");
        assertEquals(1, SvgFonts.PROGRAM_COMPUTATIONS.get() - parsesBefore,
                "the shared program is parsed once per conversion");
        assertEquals(1, SvgFonts.SUBSET_COMPUTATIONS.get() - subsetsBefore,
                "one glyph set is subset and encoded once, not once per page");
        assertEquals(12, pages.size());
        String shared = null;
        for (String svg : pages.values()) {
            assertTrue(svg.contains("@font-face{font-family:'f1'"), "each standalone page embeds the font");
            assertTrue(svg.contains(">" + TEXT + "</text>"), svg.substring(0, Math.min(svg.length(), 500)));
            String embedded = payload(svg);
            if (shared == null) {
                shared = embedded;
            }
            assertEquals(shared, embedded, "identical glyph sets embed identical font bytes");
        }
    }

    @Test
    void distinctGlyphSetsDoNotCollideAndDuplicateProgrammesShareOneSubset() throws IOException {
        String plain = "Quarterly revenue grew";
        String wide = plain + " Zz9!";
        byte[] pdf = document(List.of(plain, wide, plain, wide, plain, wide), false);
        CountingSource source = new CountingSource(liberation());
        long subsetsBefore = SvgFonts.SUBSET_COMPUTATIONS.get();
        long parsesBefore = SvgFonts.PROGRAM_COMPUTATIONS.get();
        Map<String, String> pages = svgPages(pdf, source);
        assertEquals(6, pages.size());
        assertEquals(1, SvgFonts.PROGRAM_COMPUTATIONS.get() - parsesBefore,
                "one program content is parsed once even when each page carries its own font dictionary");
        assertEquals(2, SvgFonts.SUBSET_COMPUTATIONS.get() - subsetsBefore,
                "one subset computation per distinct glyph set, not per page");
        String plainPayload = payload(pages.get("page-1.svg"));
        String widePayload = payload(pages.get("page-2.svg"));
        assertEquals(plainPayload, payload(pages.get("page-3.svg")));
        assertEquals(widePayload, payload(pages.get("page-4.svg")));
        assertFalse(plainPayload.equals(widePayload), "different glyph sets embed different subsets");
        assertTrue(glyphId(widePayload, 'Z') > 0, "the wide subset keeps Z");
        assertEquals(0, glyphId(plainPayload, 'Z'), "the plain subset does not gain glyphs it never used");
        assertTrue(glyphId(plainPayload, 'Q') > 0);
    }

    @Test
    void nonEmbeddedFontStaysFallbackAndEmbedsNothing() throws IOException {
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            for (int p = 0; p < 3; p++) {
                PDPage page = new PDPage(new PDRectangle(400, 200));
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    cs.newLineAtOffset(20, 150);
                    cs.showText(TEXT);
                    cs.endText();
                }
            }
            doc.save(pdf);
        }
        CountingSource source = new CountingSource(liberation());
        long subsetsBefore = SvgFonts.SUBSET_COMPUTATIONS.get();
        long parsesBefore = SvgFonts.PROGRAM_COMPUTATIONS.get();
        Map<String, String> pages = svgPages(pdf.toByteArray(), source);
        assertEquals(0, source.calls, "a font without a program is never offered to the font source");
        assertEquals(0, SvgFonts.SUBSET_COMPUTATIONS.get() - subsetsBefore);
        assertEquals(0, SvgFonts.PROGRAM_COMPUTATIONS.get() - parsesBefore);
        for (String svg : pages.values()) {
            assertFalse(svg.contains("@font-face"), svg);
            assertTrue(svg.contains("Helvetica"), svg.substring(0, Math.min(svg.length(), 500)));
            assertFalse(svg.contains("'f1'"), svg);
        }
    }

    @Test
    void fixedHtmlEmbedsSharedFontOnceForTheWholeDocument() throws IOException {
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            texts.add(TEXT);
        }
        byte[] pdf = document(texts, true);
        CountingSource source = new CountingSource(liberation());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PdfToHtml.convertFixed(doc, out,
                    new FixedHtml.Options(1, Integer.MAX_VALUE, 36, null, FixedHtml.Text.LIVE, source));
        }
        String html = out.toString(StandardCharsets.UTF_8);
        assertEquals(1, source.calls);
        assertEquals(1, count(html, "@font-face{font-family:'pdf-f1'"), html);
        assertTrue(count(html, "'pdf-f1',") >= 6, "every page references the one embedded face");
    }

    @Test
    void trioFixtureConvertsByteIdentically() throws IOException {
        byte[] input;
        byte[] expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/font-embed/input.pdf")) {
            assertNotNull(in, "trio input fixture");
            input = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/font-embed/output.svg")) {
            assertNotNull(in, "trio output fixture");
            expected = in.readAllBytes();
        }
        CountingSource source = new CountingSource(liberation());
        long subsetsBefore = SvgFonts.SUBSET_COMPUTATIONS.get();
        Map<String, String> pages = svgPages(input, source);
        assertEquals(1, source.calls);
        assertEquals(1, SvgFonts.SUBSET_COMPUTATIONS.get() - subsetsBefore);
        assertFalse(pages.isEmpty());
        List<String> names = new ArrayList<>(pages.keySet());
        String first = pages.get(names.get(0));
        assertEquals(new String(expected, StandardCharsets.UTF_8), first);
        for (String svg : pages.values()) {
            assertEquals(first, svg, "the trio pages repeat one glyph set and embed identical bytes");
        }
    }

    private static int count(String text, String needle) {
        int found = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) {
            found++;
        }
        return found;
    }
}
