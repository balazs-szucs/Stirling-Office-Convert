package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Kf8WriterChunkIndexTest {

    @TempDir Path dir;

    private record Chunk(long file, long seq, long start, long length) {}

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xFF) << 8 | (b[i + 1] & 0xFF);
    }

    private static long u32(byte[] b, int i) {
        return (long) (b[i] & 0xFF) << 24 | (b[i + 1] & 0xFF) << 16 | (b[i + 2] & 0xFF) << 8 | (b[i + 3] & 0xFF);
    }

    private static String chapter(String title, String marker) {
        StringBuilder sb = new StringBuilder("<html><head><title>" + title + "</title></head><body><h1>" + title
                + "</h1>");
        for (int i = 0; i < 90; i++) {
            sb.append("<p>").append(marker).append(" paragraph ").append(i).append(' ')
                    .append("filler words stay here. ".repeat(5)).append("</p>");
        }
        return sb.append("</body></html>").toString();
    }

    private static long varint(byte[] r, int[] p) {
        long v = 0;
        int b;
        do {
            b = r[p[0]++] & 0xFF;
            v = v << 7 | (b & 0x7F);
        } while ((b & 0x80) == 0);
        return v;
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

    @Test
    void chunkStartsAreAbsoluteFlowOffsets() throws IOException {
        String opf = "<?xml version=\"1.0\"?><package><metadata><dc:title>Two Chapters</dc:title>"
                + "<dc:language>en</dc:language></metadata><manifest>"
                + "<item id=\"ch1\" href=\"text/ch1.xhtml\" media-type=\"application/xhtml+xml\"/>"
                + "<item id=\"ch2\" href=\"text/ch2.xhtml\" media-type=\"application/xhtml+xml\"/></manifest>"
                + "<spine><itemref idref=\"ch1\"/><itemref idref=\"ch2\"/></spine></package>";
        Path epub = dir.resolve("book.epub");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(epub))) {
            zip.putNextEntry(new ZipEntry("OEBPS/content.opf"));
            zip.write(opf.getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry("OEBPS/text/ch1.xhtml"));
            zip.write(chapter("Alpha Chapter", "Alpha marker").getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry("OEBPS/text/ch2.xhtml"));
            zip.write(chapter("Beta Chapter", "Beta marker").getBytes(StandardCharsets.UTF_8));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Kf8Writer.write(epub, out);
        byte[] book = out.toByteArray();
        List<byte[]> records = new ArrayList<>();
        int n = u16(book, 76);
        for (int i = 0; i < n; i++) {
            int from = (int) u32(book, 78 + 8 * i);
            int to = i + 1 < n ? (int) u32(book, 78 + 8 * (i + 1)) : book.length;
            byte[] r = new byte[to - from];
            System.arraycopy(book, from, r, 0, r.length);
            records.add(r);
        }
        byte[] r0 = records.get(0);
        int head = (int) u32(r0, 248);
        assertEquals("INDX", new String(records.get(head), 0, 4, StandardCharsets.US_ASCII));
        List<Chunk> chunks = new ArrayList<>();
        for (int d = 0, data = (int) u32(records.get(head), 24); d < data; d++) {
            byte[] r = records.get(head + 1 + d);
            int idxt = (int) u32(r, 20);
            for (int e = 0, count = (int) u32(r, 24); e < count; e++) {
                int[] p = {u16(r, idxt + 4 + 2 * e) + 1 + (r[u16(r, idxt + 4 + 2 * e)] & 0xFF)};
                assertEquals(15, r[p[0]++] & 0xFF);
                varint(r, p);
                long file = varint(r, p);
                long seq = varint(r, p);
                chunks.add(new Chunk(file, seq, varint(r, p), varint(r, p)));
            }
        }
        assertEquals(4, chunks.size(), chunks.toString());
        int textRecords = u16(r0, 8);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (int i = 1; i <= textRecords; i++) {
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
        byte[] fdst = records.get((int) u32(r0, 192));
        assertEquals("FDST", new String(fdst, 0, 4, StandardCharsets.US_ASCII));
        String flow0 = all.toString(StandardCharsets.UTF_8).substring(0, (int) u32(fdst, 16));
        long previous = -1;
        for (Chunk chunk : chunks) {
            assertEquals(chunks.indexOf(chunk), chunk.seq());
            assertTrue(chunk.start() > previous, "absolute offsets increase: " + chunks);
            previous = chunk.start();
            int from = (int) chunk.start();
            assertTrue(from + chunk.length() <= flow0.length(), chunk.toString());
            assertEquals('<', flow0.charAt(from), chunk.toString());
            String slice = flow0.substring(from, from + (int) chunk.length());
            assertTrue(slice.contains(chunk.file() == 0 ? "Alpha marker" : "Beta marker"), chunk.toString());
        }
    }
}
