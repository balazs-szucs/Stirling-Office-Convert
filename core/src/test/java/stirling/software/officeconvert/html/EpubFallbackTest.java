package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TTFSubsetter;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToEpub;
import stirling.software.officeconvert.PdfToHtml;

/**
 * A PDF whose two pages embed disjoint subsets of one family (Latin on the first, Greek and
 * digits on the second): neither subset alone draws the whole document, so the EPUB and HTML
 * writers must emit one face per subset, each limited by unicode-range to the codepoints it
 * really has. See {@code synth/epub-fallback/README.txt}.
 */
class EpubFallbackTest {

    private static final String LATIN = "Quarterly revenue";
    private static final String GREEK = "αβγ δευ";
    private static final String DIGITS = "0123";
    private static final int ALPHA = 0x3B1;
    private static final int CJK = 0x4E2D;

    @TempDir Path dir;

    private static byte[] liberation() throws IOException {
        try (InputStream in = PDDocument.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            return in.readAllBytes();
        }
    }

    private static byte[] subsetProgram(String text) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (TrueTypeFont ttf = new TTFParser(true).parse(new RandomAccessReadBuffer(liberation()))) {
            TTFSubsetter subsetter = new TTFSubsetter(ttf, List.of("head", "hhea", "loca", "maxp", "cvt ", "prep",
                    "glyf", "hmtx", "fpgm", "name", "OS/2", "post", "cmap"));
            subsetter.addAll(text.codePoints().boxed().collect(java.util.stream.Collectors.toSet()));
            subsetter.writeToStream(out);
        }
        return out.toByteArray();
    }

    private static PDFont arial(PDDocument doc, String subsetText) throws IOException {
        PDType0Font font = PDType0Font.load(doc, new ByteArrayInputStream(subsetProgram(subsetText)), false);
        font.getFontDescriptor().setFontFamily("Arial");
        return font;
    }

    private static PDDocument document(boolean greekPage) throws IOException {
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            PDPage first = new PDPage(PDRectangle.A4);
            doc.addPage(first);
            try (PDPageContentStream cs = new PDPageContentStream(doc, first)) {
                cs.beginText();
                cs.setFont(arial(doc, LATIN), 11);
                cs.newLineAtOffset(72, 700);
                cs.showText(LATIN);
                cs.endText();
            }
            if (greekPage) {
                PDPage second = new PDPage(PDRectangle.A4);
                doc.addPage(second);
                try (PDPageContentStream cs = new PDPageContentStream(doc, second)) {
                    cs.beginText();
                    cs.setFont(arial(doc, GREEK + " " + DIGITS), 11);
                    cs.newLineAtOffset(72, 700);
                    cs.showText(GREEK + " " + DIGITS);
                    cs.endText();
                }
            }
            doc.save(pdf);
        }
        return Loader.loadPDF(pdf.toByteArray());
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = EpubFallbackTest.class.getResourceAsStream("/synth/epub-fallback/" + name)) {
            assertNotNull(in, name);
            return in.readAllBytes();
        }
    }

    private static Map<String, byte[]> parts(byte[] zipBytes) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) {
                out.put(e.getName(), zip.readAllBytes());
            }
        }
        return out;
    }

    private static List<Set<Integer>> ranges(String css) {
        List<Set<Integer>> out = new ArrayList<>();
        Matcher m = Pattern.compile("unicode-range:([^}]+)").matcher(css);
        while (m.find()) {
            Set<Integer> set = new HashSet<>();
            for (String token : m.group(1).split(",")) {
                String[] ends = token.trim().substring(2).split("-");
                int from = Integer.parseInt(ends[0], 16);
                int to = ends.length > 1 ? Integer.parseInt(ends[1], 16) : from;
                for (int cp = from; cp <= to; cp++) {
                    set.add(cp);
                }
            }
            out.add(set);
        }
        return out;
    }

    private static Set<Integer> codePoints(String text) {
        Set<Integer> out = new HashSet<>();
        text.codePoints().forEach(out::add);
        return out;
    }

    private static int glyphId(byte[] sfnt, int cp) throws IOException {
        try (TrueTypeFont ttf = new TTFParser(true).parse(new RandomAccessReadBuffer(sfnt))) {
            return ttf.getUnicodeCmapLookup(false).getGlyphId(cp);
        }
    }

    private static byte[] sfnt(byte[] woff) {
        ByteBuffer in = ByteBuffer.wrap(woff);
        int count = in.getShort(12) & 0xFFFF;
        ByteBuffer out = ByteBuffer.allocate(in.getInt(16));
        out.putInt(in.getInt(4)).putShort((short) count).putShort((short) 0).putShort((short) 0)
                .putShort((short) 0);
        int at = 12 + 16 * count;
        for (int i = 0; i < count; i++) {
            int e = 44 + 20 * i;
            int offset = in.getInt(e + 4);
            int comp = in.getInt(e + 8);
            int orig = in.getInt(e + 12);
            byte[] table = new byte[orig];
            if (comp < orig) {
                Inflater inflater = new Inflater();
                inflater.setInput(woff, offset, comp);
                try {
                    inflater.inflate(table);
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
                inflater.end();
            } else {
                System.arraycopy(woff, offset, table, 0, orig);
            }
            out.putInt(12 + 16 * i, in.getInt(e)).putInt(16 + 16 * i, in.getInt(e + 16))
                    .putInt(20 + 16 * i, at).putInt(24 + 16 * i, orig);
            out.put(at, table);
            at += (orig + 3) & ~3;
        }
        return out.array();
    }

    @Test
    void synthTrioMixedCoverageSplitsPerCodepointInEpub() throws Exception {
        Path pdf = dir.resolve("input.pdf");
        Files.write(pdf, resource("input.pdf"));
        Path epub = dir.resolve("actual.epub");
        PdfToEpub.convert(pdf, epub, PdfToDocx.Options.defaults());
        Map<String, byte[]> actual = parts(Files.readAllBytes(epub));
        Map<String, byte[]> expected = parts(resource("output.epub"));

        assertArrayEquals(expected.get("OEBPS/fonts/font1.ttf"), actual.get("OEBPS/fonts/font1.ttf"));
        assertArrayEquals(expected.get("OEBPS/fonts/font2.ttf"), actual.get("OEBPS/fonts/font2.ttf"));
        assertArrayEquals(expected.get("OEBPS/styles/book.css"), actual.get("OEBPS/styles/book.css"));
        assertEquals(2, actual.keySet().stream().filter(n -> n.startsWith("OEBPS/fonts/")).count(),
                actual.keySet().toString());

        String css = new String(actual.get("OEBPS/styles/book.css"), StandardCharsets.UTF_8);
        List<Set<Integer>> split = ranges(css);
        assertEquals(2, split.size(), css);
        assertTrue(split.get(0).contains((int) 'Q') && !split.get(0).contains(ALPHA), split.toString());
        assertTrue(split.get(1).contains(ALPHA) && split.get(1).contains((int) '2')
                && !split.get(1).contains((int) 'Q'), split.toString());
        Set<Integer> overlap = new HashSet<>(split.get(0));
        overlap.retainAll(split.get(1));
        assertTrue(overlap.isEmpty(), overlap.toString());
        Set<Integer> union = new HashSet<>(split.get(0));
        union.addAll(split.get(1));
        Set<Integer> usedText = codePoints(LATIN);
        usedText.addAll(codePoints(GREEK));
        usedText.addAll(codePoints(DIGITS));
        assertEquals(usedText, union);

        assertTrue(glyphId(actual.get("OEBPS/fonts/font1.ttf"), 'Q') > 0);
        assertEquals(0, glyphId(actual.get("OEBPS/fonts/font1.ttf"), ALPHA));
        assertEquals(0, glyphId(actual.get("OEBPS/fonts/font1.ttf"), '2'));
        assertTrue(glyphId(actual.get("OEBPS/fonts/font2.ttf"), ALPHA) > 0);
        assertTrue(glyphId(actual.get("OEBPS/fonts/font2.ttf"), '2') > 0);
        assertEquals(0, glyphId(actual.get("OEBPS/fonts/font2.ttf"), 'Q'));

        String opf = new String(actual.get("OEBPS/content.opf"), StandardCharsets.UTF_8);
        assertTrue(opf.contains("<item id=\"font1\" href=\"fonts/font1.ttf\" "
                + "media-type=\"application/font-sfnt\"/>"), opf);
        assertTrue(opf.contains("<item id=\"font2\" href=\"fonts/font2.ttf\" "
                + "media-type=\"application/font-sfnt\"/>"), opf);
        String chapter = new String(actual.get("OEBPS/text/ch1.xhtml"), StandardCharsets.UTF_8);
        assertTrue(chapter.contains(LATIN), chapter);
        assertTrue(chapter.contains(GREEK), chapter);
    }

    @Test
    void htmlFacesSplitMixedCoverageWithUnicodeRanges() throws Exception {
        String html;
        try (PDDocument doc = document(true)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToHtml.convert(doc, out, new PdfToDocx.Options(1, 0, true, 150, null));
            html = out.toString(StandardCharsets.UTF_8);
        }
        List<Set<Integer>> split = ranges(html);
        assertEquals(2, split.size(), html.substring(0, Math.min(html.length(), 2000)));
        assertTrue(split.get(0).contains((int) 'Q') && !split.get(0).contains(ALPHA), split.toString());
        assertTrue(split.get(1).contains(ALPHA) && !split.get(1).contains((int) 'Q'), split.toString());
        List<byte[]> sfnt = new ArrayList<>();
        Matcher m = Pattern.compile("base64,([A-Za-z0-9+/=]+)").matcher(html);
        while (m.find()) {
            sfnt.add(sfnt(Base64.getDecoder().decode(m.group(1))));
        }
        assertEquals(2, sfnt.size(), html.substring(0, Math.min(html.length(), 2000)));
        assertTrue(glyphId(sfnt.get(0), 'Q') > 0 && glyphId(sfnt.get(0), ALPHA) == 0);
        assertTrue(glyphId(sfnt.get(1), ALPHA) > 0 && glyphId(sfnt.get(1), 'Q') == 0);
    }

    @Test
    void codepointsNoSubsetCoversStayOutOfEveryRange() throws Exception {
        try (PDDocument doc = document(true)) {
            PdfWebFonts fonts = PdfWebFonts.of(doc, 1, 0);
            fonts.use("Arial", false, false, LATIN + GREEK + DIGITS + "\u4e2d");
            StringBuilder css = new StringBuilder();
            fonts.faces(css);
            List<Set<Integer>> split = ranges(css.toString());
            assertEquals(2, split.size(), css.toString());
            assertTrue(split.stream().noneMatch(s -> s.contains(CJK)), split.toString());

            List<PdfWebFonts.FaceSubset> subsets = fonts.faceSubsets();
            assertEquals(2, subsets.size());
            Set<Integer> union = new TreeSet<>();
            subsets.forEach(s -> union.addAll(s.codePoints()));
            assertFalse(union.contains(CJK));
            Set<Integer> usedText = codePoints(LATIN);
            usedText.addAll(codePoints(GREEK));
            usedText.addAll(codePoints(DIGITS));
            assertEquals(usedText, union);
        }
    }

    @Test
    void singleCoverageDocumentEmbedsOneFontInEpub() throws Exception {
        ByteArrayOutputStream epub = new ByteArrayOutputStream();
        try (PDDocument doc = document(false)) {
            PdfToEpub.convert(doc, epub, PdfToDocx.Options.defaults());
        }
        Map<String, byte[]> book = parts(epub.toByteArray());
        assertEquals(List.of("OEBPS/fonts/font1.ttf"),
                book.keySet().stream().filter(n -> n.startsWith("OEBPS/fonts/")).toList(),
                book.keySet().toString());
        String css = new String(book.get("OEBPS/styles/book.css"), StandardCharsets.UTF_8);
        List<Set<Integer>> split = ranges(css);
        assertEquals(1, split.size(), css);
        assertTrue(split.get(0).contains((int) 'Q') && !split.get(0).contains(ALPHA), split.toString());
        assertTrue(glyphId(book.get("OEBPS/fonts/font1.ttf"), 'Q') > 0);
        assertEquals(0, glyphId(book.get("OEBPS/fonts/font1.ttf"), ALPHA));
    }
}
