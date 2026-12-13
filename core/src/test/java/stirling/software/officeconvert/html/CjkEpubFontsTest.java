package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;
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
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToAzw3;
import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToEpub;
import stirling.software.officeconvert.PdfToHtml;

// Synthetic CJK book: two embedded subset faces of one family (font-a.ttf and
// font-b.ttf from synth/cjk-epubfonts, see generate.py there) cover disjoint
// runs of kanji/hanzi between them, like subset instances on different pages.
class CjkEpubFontsTest {

    private static final String COMMON = "\u65e5\u672c\u8a9e\u6f22\u5b57\u9f8d";
    private static final String RARE = "\u9f9c\u9e93\u9b31\u5b30";
    private static final String LINE_A = "A " + COMMON;
    private static final String LINE_B = "B " + RARE;
    private static final String ALL = LINE_A + LINE_B;
    private static final String FAMILY = "Noto Serif CJK JP";

    private static byte[] fontFile(String name) throws IOException {
        try (InputStream in = CjkEpubFontsTest.class.getResourceAsStream("/synth/cjk-epubfonts/" + name)) {
            return in.readAllBytes();
        }
    }

    private static PDDocument document() throws IOException {
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDFont a = PDType0Font.load(doc, new ByteArrayInputStream(fontFile("font-a.ttf")), false);
            PDFont b = PDType0Font.load(doc, new ByteArrayInputStream(fontFile("font-b.ttf")), false);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                line(cs, a, 700, LINE_A);
                line(cs, b, 660, LINE_B);
            }
            doc.save(pdf);
        }
        return Loader.loadPDF(pdf.toByteArray());
    }

    private static void line(PDPageContentStream cs, PDFont font, float y, String text) throws IOException {
        cs.beginText();
        cs.setFont(font, 12);
        cs.newLineAtOffset(72, y);
        cs.showText(text);
        cs.endText();
    }

    private static PdfToDocx.Options options() {
        return new PdfToDocx.Options(1, 0, true, 150, null);
    }

    private static Map<String, byte[]> zipParts(byte[] zip) throws IOException {
        Map<String, byte[]> parts = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                parts.put(e.getName(), in.readAllBytes());
            }
        }
        return parts;
    }

    private static String text(Map<String, byte[]> parts, String name) {
        byte[] b = parts.get(name);
        return b == null ? "" : new String(b, StandardCharsets.UTF_8);
    }

    private static Set<Integer> covered(byte[] sfnt) throws IOException {
        if (sfnt == null || sfnt.length < 12) {
            return Set.of();
        }
        boolean otf = sfnt[0] == 'O' && sfnt[1] == 'T' && sfnt[2] == 'T' && sfnt[3] == 'O';
        TrueTypeFont font = otf ? new org.apache.fontbox.ttf.OTFParser(true).parse(new RandomAccessReadBuffer(sfnt))
                : new TTFParser(true).parse(new RandomAccessReadBuffer(sfnt));
        try (font) {
            Set<Integer> got = new HashSet<>();
            var cmap = font.getUnicodeCmapLookup(false);
            if (cmap == null) {
                return got;
            }
            ALL.codePoints().forEach(cp -> {
                if (cmap.getGlyphId(cp) > 0) {
                    got.add(cp);
                }
            });
            return got;
        }
    }

    private static Set<Integer> union(List<byte[]> fonts) throws IOException {
        Set<Integer> all = new HashSet<>();
        for (byte[] f : fonts) {
            all.addAll(covered(f));
        }
        return all;
    }

    private static void assertCoversAll(Set<Integer> got) {
        for (int cp : ALL.codePoints().boxed().toList()) {
            if (!Character.isWhitespace(cp)) {
                assertTrue(got.contains(cp), "missing U+" + Integer.toHexString(cp));
            }
        }
    }

    private static int occurrences(String text, String needle) {
        int n = 0;
        int at = 0;
        while ((at = text.indexOf(needle, at)) >= 0) {
            n++;
            at += needle.length();
        }
        return n;
    }

    @Test
    void epubEmbedsBothSubsetFacesCoveringEveryExtractedChar() throws Exception {
        Map<String, byte[]> parts;
        try (PDDocument doc = document()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToEpub.convert(doc, out, options());
            parts = zipParts(out.toByteArray());
        }
        List<Map.Entry<String, byte[]>> fonts = parts.entrySet().stream()
                .filter(e -> e.getKey().startsWith("OEBPS/fonts/")).toList();
        assertEquals(2, fonts.size(), parts.keySet().toString());
        String css = text(parts, "OEBPS/styles/book.css");
        assertEquals(2, occurrences(css, "@font-face"), css);
        assertTrue(css.contains("font-family:'" + FAMILY + "'"), css);
        assertTrue(css.contains("url(../fonts/font1.ttf)"), css);
        assertTrue(css.contains("url(../fonts/font2.ttf)"), css);
        String opf = text(parts, "OEBPS/content.opf");
        assertTrue(opf.contains("<item id=\"font1\" href=\"fonts/font1.ttf\""), opf);
        assertTrue(opf.contains("<item id=\"font2\" href=\"fonts/font2.ttf\""), opf);
        String chapter = text(parts, "OEBPS/text/ch1.xhtml");
        assertTrue(chapter.contains(COMMON), chapter);
        assertTrue(chapter.contains(RARE), chapter);
        List<byte[]> files = fonts.stream().map(Map.Entry::getValue).toList();
        assertCoversAll(union(files));
        for (byte[] f : files) {
            assertFalse(covered(f).containsAll(ALL.codePoints().boxed().toList()),
                    "one subset face alone must not cover the whole book text");
        }
    }

    @Test
    void embeddedReturnsOneSubsetPerFaceWhoseUnionCoversTheText() throws Exception {
        List<PdfWebFonts.Embedded> embedded;
        try (PDDocument doc = document()) {
            PdfWebFonts fonts = PdfWebFonts.of(doc, 1, 0);
            fonts.use(FAMILY, false, false, ALL);
            embedded = fonts.embedded();
        }
        assertEquals(2, embedded.size());
        assertTrue(embedded.stream().allMatch(e -> e.family().equals(FAMILY)));
        assertCoversAll(union(embedded.stream().map(PdfWebFonts.Embedded::sfnt).toList()));
    }

    @Test
    void htmlFacesCoverEveryExtractedChar() throws Exception {
        String html;
        try (PDDocument doc = document()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToHtml.convert(doc, out, options());
            html = out.toString(StandardCharsets.UTF_8);
        }
        assertTrue(html.contains(COMMON), html);
        assertTrue(html.contains(RARE), html);
        Matcher face = Pattern.compile("url\\(data:font/woff;base64,([A-Za-z0-9+/=]+)\\)").matcher(html);
        List<byte[]> woffs = new ArrayList<>();
        while (face.find()) {
            woffs.add(woffSfnt(Base64.getDecoder().decode(face.group(1))));
        }
        assertEquals(2, woffs.size(), html.substring(0, Math.min(2000, html.length())));
        assertCoversAll(union(woffs));
    }

    @Test
    void azw3CarriesTheFontFilesAsKindleEmbedResources() throws Exception {
        byte[] azw3;
        List<byte[]> epubFonts;
        try (PDDocument doc = document()) {
            ByteArrayOutputStream epub = new ByteArrayOutputStream();
            PdfToEpub.convert(doc, epub, options());
            epubFonts = zipParts(epub.toByteArray()).entrySet().stream()
                    .filter(e -> e.getKey().startsWith("OEBPS/fonts/"))
                    .map(Map.Entry::getValue).toList();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToAzw3.convert(doc, out, options());
            azw3 = out.toByteArray();
        }
        assertEquals(2, epubFonts.size());
        for (byte[] f : epubFonts) {
            assertTrue(indexOf(azw3, f) >= 0, "font bytes missing from the AZW3 resources");
        }
        String text = azw3Text(azw3);
        assertTrue(text.contains("kindle:embed:"), text.substring(0, Math.min(2000, text.length())));
        assertTrue(text.contains("?mime=application/x-font-ttf"), text);
        assertFalse(text.contains("../fonts/"), text);
        assertTrue(text.contains(COMMON), text);
        assertTrue(text.contains(RARE), text);
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer: for (int i = 0; i + needle.length <= haystack.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static byte[] woffSfnt(byte[] woff) {
        ByteBuffer in = ByteBuffer.wrap(woff);
        assertEquals(0x774F4646, in.getInt(0));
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
                    assertEquals(orig, inflater.inflate(table));
                } catch (Exception ex) {
                    throw new AssertionError(ex);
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

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xFF) << 8 | (b[i + 1] & 0xFF);
    }

    private static long u32(byte[] b, int i) {
        return (long) (b[i] & 0xFF) << 24 | (b[i + 1] & 0xFF) << 16 | (b[i + 2] & 0xFF) << 8 | (b[i + 3] & 0xFF);
    }

    private static String azw3Text(byte[] book) {
        int n = u16(book, 76);
        List<byte[]> records = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int from = (int) u32(book, 78 + 8 * i);
            int to = i + 1 < n ? (int) u32(book, 78 + 8 * (i + 1)) : book.length;
            byte[] r = new byte[to - from];
            System.arraycopy(book, from, r, 0, r.length);
            records.add(r);
        }
        byte[] r0 = records.get(0);
        int count = u16(r0, 8);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (int i = 1; i <= count; i++) {
            byte[] r = records.get(i);
            int tbs = 0;
            int shift = 0;
            for (int p = r.length - 1; p >= 0; p--) {
                tbs |= (r[p] & 0x7F) << shift;
                shift += 7;
                if ((r[p] & 0x80) != 0) {
                    break;
                }
            }
            int end = r.length - tbs;
            end -= (r[end - 1] & 3) + 1;
            all.writeBytes(palmDoc(r, end));
        }
        return all.toString(StandardCharsets.UTF_8);
    }

    private static byte[] palmDoc(byte[] in, int end) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 16];
        int o = 0;
        int i = 0;
        while (i < end) {
            int c = in[i++] & 0xFF;
            if (c >= 1 && c <= 8) {
                System.arraycopy(in, i, buf, o, c);
                i += c;
                o += c;
            } else if (c < 0x80) {
                buf[o++] = (byte) c;
            } else if (c < 0xC0) {
                int m = c << 8 | (in[i++] & 0xFF);
                int distance = (m >> 3) & 0x7FF;
                for (int k = 0; k < (m & 7) + 3; k++, o++) {
                    buf[o] = buf[o - distance];
                }
            } else {
                buf[o++] = ' ';
                buf[o++] = (byte) (c ^ 0x80);
            }
        }
        out.write(buf, 0, o);
        return out.toByteArray();
    }
}
