package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Kf8PartsTest {

    private static byte[] decompress(byte[] in) {
        byte[] out = new byte[1 << 16];
        int o = 0;
        int i = 0;
        while (i < in.length) {
            int c = in[i++] & 0xFF;
            if (c >= 1 && c <= 8) {
                System.arraycopy(in, i, out, o, c);
                i += c;
                o += c;
            } else if (c < 0x80) {
                out[o++] = (byte) c;
            } else if (c < 0xC0) {
                int m = c << 8 | (in[i++] & 0xFF);
                int distance = (m >> 3) & 0x7FF;
                for (int k = 0; k < (m & 7) + 3; k++, o++) {
                    out[o] = out[o - distance];
                }
            } else {
                out[o++] = ' ';
                out[o++] = (byte) (c ^ 0x80);
            }
        }
        return java.util.Arrays.copyOf(out, o);
    }

    @Test
    void palmDocRoundTripsTextAndBinary() {
        byte[] text = ("<p class=\"x\">The quick brown fox jumps over the lazy dog. The quick brown fox é中</p>"
                .repeat(60)).getBytes(StandardCharsets.UTF_8);
        byte[] slice = java.util.Arrays.copyOf(text, 4096);
        byte[] packed = PalmDoc.compress(slice, 0, slice.length);
        assertArrayEquals(slice, decompress(packed));
        assertTrue(packed.length < slice.length / 3, packed.length + " bytes");
        byte[] noise = new byte[4096];
        new Random(7).nextBytes(noise);
        assertArrayEquals(noise, decompress(PalmDoc.compress(noise, 0, noise.length)));
        byte[] offset = PalmDoc.compress(text, 100, 300);
        assertArrayEquals(java.util.Arrays.copyOfRange(text, 100, 300), decompress(offset));
    }

    @Test
    void varintsMarkTheirLastByte() {
        assertArrayEquals(new byte[] {(byte) 0x80}, Kf8Index.varint(0));
        assertArrayEquals(new byte[] {(byte) 0xFF}, Kf8Index.varint(127));
        assertArrayEquals(new byte[] {0x02, (byte) 0xAC}, Kf8Index.varint(300));
    }

    @Test
    void trailingSequencesFollowTheTableOfContents() {
        List<Tbs.Node> toc = List.of(node(0, 310, 196, 0, null), node(1, 506, 2853, 0, null),
                node(2, 3359, 1750, 0, null), node(3, 5109, 4000, 0, null));
        List<byte[]> tbs = Tbs.sequences(toc, 10_000, 4096);
        assertEquals(List.of("868803", "968802", "9a88"), hex(tbs));
        assertArrayEquals(new byte[] {(byte) 0x81}, Tbs.trailingEntry(new byte[0]));
        byte[] entry = Tbs.trailingEntry(new byte[] {1, 2, 3});
        assertEquals((byte) 0x84, entry[entry.length - 1]);
    }

    @Test
    void trailingSequencesMatchCalibreForNestedEntries() {
        List<Tbs.Node> twoLevels = List.of(node(0, 100, 8900, 0, null), node(1, 9000, 6000, 0, null),
                node(2, 15000, 5000, 0, null), node(3, 500, 4500, 1, 0), node(4, 5000, 4000, 1, 0),
                node(5, 9500, 5500, 1, 1), node(6, 12000, 3000, 2, 5));
        assertEquals(List.of("8288b0", "838880b402", "8288c0b8c090", "8a88c090c8", "9288"),
                hex(Tbs.sequences(twoLevels, 20_000, 4096)));
        List<Tbs.Node> deep = List.of(node(0, 0, 30000, 0, null), node(1, 40000, 1000, 0, null),
                node(2, 100, 2000, 1, 0), node(3, 2100, 27900, 1, 0), node(4, 3000, 9000, 2, 3),
                node(5, 12000, 18000, 2, 3), node(6, 12500, 100, 3, 5), node(7, 12600, 17400, 3, 5));
        assertEquals(List.of("8288a40290", "8288b09180", "8288b1809402", "8288b0a1809402", "8288b0a0a180",
                "8288b0a0a180", "8288b0a0a180", "8288b0a0a0", "", "8a88", "8a88"),
                hex(Tbs.sequences(deep, 41_000, 4096)));
    }

    private static Tbs.Node node(int index, long start, long length, int depth, Integer parent) {
        return new Tbs.Node(index, start, length, depth, parent);
    }

    private static List<String> hex(List<byte[]> sequences) {
        return sequences.stream().map(HexFormat.of()::formatHex).toList();
    }

    @TempDir Path dir;

    @Test
    void aBookWithoutATableOfContentsCarriesNoTrailingSequences() throws IOException {
        Path epub = dir.resolve("tiny.epub");
        String opf = "<?xml version=\"1.0\"?><package xmlns=\"http://www.idpf.org/2007/opf\" "
                + "unique-identifier=\"BookID\" version=\"3.0\">"
                + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                + "<dc:identifier id=\"BookID\">urn:uuid:tiny</dc:identifier>"
                + "<dc:title>Tiny Only</dc:title><dc:language>en</dc:language>"
                + "<dc:creator>Tiny Author</dc:creator></metadata>"
                + "<manifest><item id=\"ch1\" href=\"text/ch1.xhtml\" "
                + "media-type=\"application/xhtml+xml\"/></manifest>"
                + "<spine><itemref idref=\"ch1\"/></spine></package>";
        String chapter = "<!DOCTYPE html><html><head><title>Only</title></head>"
                + "<body><h1 id=\"only\">Only Title</h1><p>Tiny body.</p></body></html>";
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(epub))) {
            zip.putNextEntry(new ZipEntry("OEBPS/content.opf"));
            zip.write(opf.getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry("OEBPS/text/ch1.xhtml"));
            zip.write(chapter.getBytes(StandardCharsets.UTF_8));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Kf8Writer.write(epub, out);
        byte[] book = out.toByteArray();
        List<byte[]> recordsFound = records(book);
        byte[] r0 = recordsFound.get(0);
        assertEquals(1, u16(r0, 242), "no table of contents means no trailing sequences");
        assertEquals(u32(r0, 248), u32(r0, 80), "first non-book record is the fragment index");
        assertEquals(0xFFFFFFFFL, u32(r0, 108), "no pictures means no first image record");
        assertEquals(0xFFFFFFFFL, u32(r0, 244), "no table of contents index");
        assertEquals(9, u32(r0, 92), "English locale");
        byte[] text = recordsFound.get(1);
        int extra = (text[text.length - 1] & 3) + 1;
        byte[] plain = decompress(java.util.Arrays.copyOf(text, text.length - extra));
        assertEquals(u32(r0, 4), plain.length);
        assertTrue(new String(plain, StandardCharsets.UTF_8).contains("Only Title"));
    }

    private static List<byte[]> records(byte[] book) {
        int n = u16(book, 76);
        List<byte[]> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int from = (int) u32(book, 78 + 8 * i);
            int to = i + 1 < n ? (int) u32(book, 78 + 8 * (i + 1)) : book.length;
            out.add(java.util.Arrays.copyOfRange(book, from, to));
        }
        return out;
    }

    private static int u16(byte[] b, int at) {
        return (b[at] & 0xFF) << 8 | (b[at + 1] & 0xFF);
    }

    private static long u32(byte[] b, int at) {
        return (long) (b[at] & 0xFF) << 24 | (b[at + 1] & 0xFF) << 16 | (b[at + 2] & 0xFF) << 8 | (b[at + 3] & 0xFF);
    }

    @Test
    void base32IsUpperCaseAndPadded() {
        assertEquals("0000", Kf8Writer.base32(0, 4));
        assertEquals("000V", Kf8Writer.base32(31, 4));
        assertEquals("0000000010", Kf8Writer.base32(32, 10));
    }
}
