package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The synth trio in resources/synth/kf8-structural: a three-chapter PDF with a picture. */
class Kf8StructuralTest {

    @TempDir Path dir;

    @Test
    void trioInputConvertsToAStructurallySoundBook() throws IOException {
        Path pdf = dir.resolve("input.pdf");
        try (InputStream in = getClass().getResourceAsStream("/synth/kf8-structural/input.pdf")) {
            Files.copy(in, pdf);
        }
        Path azw3 = dir.resolve("output.azw3");
        OfficeConvert.convert(pdf, azw3);
        byte[] book = Files.readAllBytes(azw3);
        List<byte[]> records = records(book);
        byte[] r0 = records.get(0);
        assertEquals("BOOKMOBI", new String(book, 60, 8, StandardCharsets.US_ASCII));
        assertEquals(9, u32(r0, 92), "English locale from the PDF language");
        assertEquals(u32(r0, 248), u32(r0, 80), "first non-book record is the fragment index");
        assertEquals(3, u16(r0, 242), "trailing sequences follow the table of contents");
        assertEquals(2, u32(records.get((int) u32(r0, 248)), 16), "fragment index header field");
        assertEquals("FDST", new String(records.get((int) u32(r0, 192)), 0, 4, StandardCharsets.US_ASCII));
        assertEquals("FLIS", new String(records.get((int) u32(r0, 208)), 0, 4, StandardCharsets.US_ASCII));
        assertEquals("FCIS", new String(records.get((int) u32(r0, 200)), 0, 4, StandardCharsets.US_ASCII));
        assertNotEquals(0xFFFFFFFFL, u32(r0, 108), "the picture is a resource record");
        Map<Integer, String> exth = exth(r0);
        assertEquals("FD373 Structural Trio", exth.get(503));
        assertEquals("en", exth.get(524));
        assertTrue(exth.get(129) != null && exth.get(129).startsWith("kindle:embed:"), exth.get(129));
        byte[] snapshot;
        try (InputStream in = getClass().getResourceAsStream("/synth/kf8-structural/output.azw3")) {
            snapshot = in.readAllBytes();
        }
        byte[] sr0 = records(snapshot).get(0);
        assertEquals(u32(sr0, 248), u32(sr0, 80), "the snapshot carries the same invariants");
        assertEquals(9, u32(sr0, 92));
    }

    private static Map<Integer, String> exth(byte[] r0) {
        Map<Integer, String> out = new HashMap<>();
        int at = 16 + (int) u32(r0, 20);
        long count = u32(r0, at + 8);
        int p = at + 12;
        for (int i = 0; i < count; i++) {
            int type = (int) u32(r0, p);
            int size = (int) u32(r0, p + 4);
            out.put(type, new String(r0, p + 8, size - 8, StandardCharsets.UTF_8));
            p += size;
        }
        return out;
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
}
