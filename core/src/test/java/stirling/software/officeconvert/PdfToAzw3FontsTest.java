package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.InflaterInputStream;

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

class PdfToAzw3FontsTest {

    private static final String TEXT = "Quarterly revenue grew in every region";

    private static final Pattern FONT_EMBED = Pattern.compile("url\\(kindle:embed:([0-9A-V]{4})\\)");

    private static byte[] liberation() throws IOException {
        try (InputStream in = PDDocument.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            return in.readAllBytes();
        }
    }

    private static byte[] pdf(boolean embedded) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            var font = embedded ? PDType0Font.load(doc, new ByteArrayInputStream(liberation()), false)
                    : new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            if (embedded) {
                font.getFontDescriptor().setFontFamily("Arial");
            }
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 12);
                cs.newLineAtOffset(72, 700);
                cs.showText(TEXT);
                cs.endText();
                cs.beginText();
                cs.setFont(font, 12);
                cs.newLineAtOffset(72, 684);
                cs.showText("Office flowers offer waffles and Stuffing flows.");
                cs.endText();
            }
            doc.save(bytes);
        }
        return bytes.toByteArray();
    }

    private static byte[] azw3(byte[] pdf, EbookOptions book) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf);
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfToAzw3.convert(doc, out, new PdfToDocx.Options(1, 0, true, 150, null), book);
            return out.toByteArray();
        }
    }

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xFF) << 8 | (b[i + 1] & 0xFF);
    }

    private static long u32(byte[] b, int i) {
        return (long) (b[i] & 0xFF) << 24 | (b[i + 1] & 0xFF) << 16 | (b[i + 2] & 0xFF) << 8 | (b[i + 3] & 0xFF);
    }

    private static List<byte[]> records(byte[] book) {
        List<byte[]> records = new ArrayList<>();
        int n = u16(book, 76);
        for (int i = 0; i < n; i++) {
            int from = (int) u32(book, 78 + 8 * i);
            int to = i + 1 < n ? (int) u32(book, 78 + 8 * (i + 1)) : book.length;
            records.add(Arrays.copyOfRange(book, from, to));
        }
        return records;
    }

    private static Map<Integer, byte[]> exth(List<byte[]> records) {
        byte[] r0 = records.get(0);
        int at = 16 + (int) u32(r0, 20);
        assertEquals("EXTH", new String(r0, at, 4, StandardCharsets.US_ASCII));
        Map<Integer, byte[]> out = new HashMap<>();
        long count = u32(r0, at + 8);
        int p = at + 12;
        for (int i = 0; i < count; i++) {
            int type = (int) u32(r0, p);
            int size = (int) u32(r0, p + 4);
            out.put(type, Arrays.copyOfRange(r0, p + 8, p + size));
            p += size;
        }
        return out;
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

    private static String text(List<byte[]> records) {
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

    // Independent decode of the documented FONT record layout.
    private static byte[] fontData(byte[] record) throws IOException {
        assertEquals("FONT", new String(record, 0, 4, StandardCharsets.US_ASCII));
        long size = u32(record, 4);
        long flags = u32(record, 8);
        long start = u32(record, 12);
        long keyLength = u32(record, 16);
        long keyStart = u32(record, 20);
        byte[] data = Arrays.copyOfRange(record, (int) start, record.length);
        if ((flags & 2) != 0) {
            assertTrue(keyLength >= 1 && keyStart + keyLength <= record.length);
            for (int i = 0, n = Math.min(1040, data.length); i < n; i++) {
                data[i] ^= record[(int) (keyStart + i % keyLength)];
            }
        }
        if ((flags & 1) != 0) {
            try (InputStream in = new InflaterInputStream(new ByteArrayInputStream(data))) {
                data = in.readAllBytes();
            }
        }
        assertEquals(size, data.length);
        return data;
    }

    @Test
    void embeddedPdfFontsBecomeFontRecords() throws IOException {
        for (EbookOptions.Device device : EbookOptions.Device.values()) {
            List<byte[]> records = records(azw3(pdf(true), EbookOptions.defaults().device(device)));
            byte[] r0 = records.get(0);
            long exthFlags = u32(r0, 128);
            assertTrue((exthFlags & 0x1000) != 0, device + ": embedded-fonts flag in " + exthFlags);
            assertTrue((exthFlags & 0x40) != 0, device + ": EXTH present in " + exthFlags);
            Map<Integer, byte[]> exth = exth(records);
            assertEquals("true", new String(exth.get(528), StandardCharsets.US_ASCII), device + ": EXTH 528");
            long firstResource = u32(r0, 108);
            long fdst = u32(r0, 192);
            assertEquals(fdst - firstResource, u32(exth.get(125), 0),
                    device + ": EXTH 125 counts every resource record");

            List<byte[]> fonts = records.stream()
                    .filter(r -> r.length >= 4 && "FONT".equals(new String(r, 0, 4, StandardCharsets.US_ASCII)))
                    .toList();
            assertEquals(1, fonts.size(), device + ": one FONT record");
            byte[] sfnt = fontData(fonts.get(0));
            assertTrue(sfnt.length < liberation().length / 10, device + ": subset font is " + sfnt.length);
            try (TrueTypeFont ttf = new TTFParser().parse(new RandomAccessReadBuffer(sfnt))) {
                assertTrue(ttf.getUnicodeCmapLookup().getGlyphId('Q') > 0);
                assertEquals(0, ttf.getUnicodeCmapLookup().getGlyphId('Z'), "unused letters stay out");
            }

            String text = text(records);
            assertTrue(text.contains(TEXT), device + ": body text");
            assertTrue(text.contains("@font-face{font-family:'Arial'"), device + ": @font-face");
            assertFalse(text.contains("../fonts/"), device + ": font file path rewritten");
            Matcher embed = FONT_EMBED.matcher(text);
            assertTrue(embed.find(), device + ": kindle:embed font reference without mime");
            assertFalse(FONT_EMBED.matcher(text).region(embed.end(), text.length()).find(),
                    device + ": exactly one font embed");
            int index = (int) Long.parseLong(embed.group(1), 32);
            byte[] pointed = records.get((int) (firstResource + index - 1));
            assertEquals("FONT", new String(pointed, 0, 4, StandardCharsets.US_ASCII),
                    device + ": embed index points at the FONT record");
            assertTrue(Arrays.equals(pointed, fonts.get(0)), device + ": the pointed record is the font");
        }
    }

    @Test
    void fontsThatAreNotEmbeddedAddNoFontRecords() throws IOException {
        List<byte[]> records = records(azw3(pdf(false), EbookOptions.defaults()));
        assertTrue(records.stream()
                        .noneMatch(r -> r.length >= 4 && "FONT".equals(new String(r, 0, 4, StandardCharsets.US_ASCII))),
                "no FONT record");
        assertEquals(0, u32(records.get(0), 128) & 0x1000, "embedded-fonts flag stays clear");
        assertFalse(exth(records).containsKey(528), "no publisher-font override");
        String text = text(records);
        assertFalse(text.contains("@font-face"), text);
        assertFalse(text.contains("kindle:embed:") && text.contains("font"), text);
    }
}
