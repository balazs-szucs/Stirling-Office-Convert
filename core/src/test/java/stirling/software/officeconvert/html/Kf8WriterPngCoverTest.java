package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Kf8WriterPngCoverTest {

    @TempDir Path dir;

    private static byte[] fixture(String name) throws IOException {
        try (InputStream in = Kf8WriterPngCoverTest.class.getResourceAsStream("/synth/azw3-png-cover/" + name)) {
            assertTrue(in != null, name);
            return in.readAllBytes();
        }
    }

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xFF) << 8 | (b[i + 1] & 0xFF);
    }

    private static long u32(byte[] b, int i) {
        return (long) (b[i] & 0xFF) << 24 | (b[i + 1] & 0xFF) << 16 | (b[i + 2] & 0xFF) << 8 | (b[i + 3] & 0xFF);
    }

    @Test
    void pngCoverBecomesTheCoverResource() throws IOException {
        byte[] cover = fixture("cover.png");
        Path epub = dir.resolve("book.epub");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(epub))) {
            zip.putNextEntry(new ZipEntry("OEBPS/content.opf"));
            zip.write(fixture("content.opf"));
            zip.putNextEntry(new ZipEntry("OEBPS/text/ch1.xhtml"));
            zip.write(fixture("ch1.xhtml"));
            zip.putNextEntry(new ZipEntry("OEBPS/images/cover.png"));
            zip.write(cover);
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
        int at = 16 + (int) u32(r0, 20);
        Map<Integer, byte[]> exth = new HashMap<>();
        int p = at + 12;
        for (long count = u32(r0, at + 8); count > 0; count--) {
            int type = (int) u32(r0, p);
            int size = (int) u32(r0, p + 4);
            byte[] value = new byte[size - 8];
            System.arraycopy(r0, p + 8, value, 0, value.length);
            exth.put(type, value);
            p += size;
        }
        assertTrue(exth.containsKey(201), "cover offset present");
        long offset = u32(exth.get(201), 0);
        assertEquals(0, u32(exth.get(203), 0));
        assertEquals(1, u32(exth.get(125), 0));
        byte[] picture = records.get((int) (u32(r0, 108) + offset));
        assertEquals(0x89, picture[0] & 0xFF);
        assertArrayEquals(cover, picture);
    }
}
