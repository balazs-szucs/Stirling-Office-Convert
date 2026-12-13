package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Trio fixture: {@code synth/kf8-writer/input.epub} (PNG cover not referenced by any chapter,
 * HD JPEG, deep TOC, multi-fragment chapters) converted by {@link Kf8Writer} must match the
 * checked-in {@code output.azw3} record-for-record and must carry the cover/thumbnail EXTH
 * records Calibre writes.
 */
class Kf8WriterSynthTest {

    @TempDir Path dir;

    private record Book(byte[] bytes, List<byte[]> records) {}

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xFF) << 8 | (b[i + 1] & 0xFF);
    }

    private static long u32(byte[] b, int i) {
        return (long) (b[i] & 0xFF) << 24 | (b[i + 1] & 0xFF) << 16 | (b[i + 2] & 0xFF) << 8 | (b[i + 3] & 0xFF);
    }

    private static Book parse(byte[] bytes) {
        int n = u16(bytes, 76);
        List<byte[]> records = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int from = (int) u32(bytes, 78 + 8 * i);
            int to = i + 1 < n ? (int) u32(bytes, 78 + 8 * (i + 1)) : bytes.length;
            byte[] r = new byte[to - from];
            System.arraycopy(bytes, from, r, 0, r.length);
            records.add(r);
        }
        return new Book(bytes, records);
    }

    private static Map<Integer, byte[]> exth(Book book) {
        byte[] r0 = book.records().get(0);
        int at = 16 + (int) u32(r0, 20);
        Map<Integer, byte[]> out = new HashMap<>();
        long count = u32(r0, at + 8);
        int p = at + 12;
        for (int i = 0; i < count; i++) {
            int type = (int) u32(r0, p);
            int size = (int) u32(r0, p + 4);
            byte[] value = new byte[size - 8];
            System.arraycopy(r0, p + 8, value, 0, value.length);
            out.put(type, value);
            p += size;
        }
        return out;
    }

    private static byte[] resource(Book book, Map<Integer, byte[]> exth, int type) {
        long offset = u32(exth.get(type), 0);
        int first = (int) u32(book.records().get(0), 108);
        return book.records().get(first + (int) offset);
    }

    private static Path resourceFile(String name) throws IOException {
        try (InputStream in = Kf8WriterSynthTest.class.getResourceAsStream("/synth/kf8-writer/" + name)) {
            assertNotNull(in, name);
            Path p = Files.createTempFile("kf8-writer-", ".tmp");
            Files.copy(in, p, StandardCopyOption.REPLACE_EXISTING);
            return p;
        }
    }

    private static Book convert(Path epub, Path outDir) throws IOException {
        Path out = outDir.resolve("book.azw3");
        try (OutputStream os = Files.newOutputStream(out)) {
            Kf8Writer.write(epub, os);
        }
        return parse(Files.readAllBytes(out));
    }

    private static byte[] convertBytes(Path epub) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Kf8Writer.write(epub, out);
        return out.toByteArray();
    }

    private static BufferedImage decode(byte[] bytes) throws IOException {
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
        assertNotNull(img, "decodable image");
        return img;
    }

    private static byte[] jpeg(int w, int h) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(200, 60, 40));
        g.fillRect(0, 0, w, h);
        g.setColor(Color.WHITE);
        g.fillRect(w / 4, h / 4, w / 2, h / 2);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "jpg", out);
        return out.toByteArray();
    }

    /** Rewrites the trio EPUB with a JPEG cover (or no cover) by patching the OPF and entries. */
    private static Path variant(Path epub, String coverHref, String mediaType, byte[] coverBytes, Path dir)
            throws IOException {
        Path out = dir.resolve("variant.epub");
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipFile zip = new ZipFile(epub.toFile(), StandardCharsets.UTF_8)) {
            var e = zip.entries();
            while (e.hasMoreElements()) {
                ZipEntry entry = e.nextElement();
                try (InputStream in = zip.getInputStream(entry)) {
                    entries.put(entry.getName(), in.readAllBytes());
                }
            }
        }
        String coverItem = coverHref == null
                ? "href=\"images/cover.png\" media-type=\"image/png\""
                : "href=\"" + coverHref + "\" media-type=\"" + mediaType + "\" properties=\"cover-image\"";
        String opf = new String(entries.get("OEBPS/content.opf"), StandardCharsets.UTF_8).replace(
                "href=\"images/cover.png\" media-type=\"image/png\" properties=\"cover-image\"", coverItem);
        entries.put("OEBPS/content.opf", opf.getBytes(StandardCharsets.UTF_8));
        if (coverBytes != null) {
            entries.put("OEBPS/" + coverHref, coverBytes);
        }
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(out), StandardCharsets.UTF_8)) {
            for (var entry : new TreeMap<>(entries).entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return out;
    }

    private static boolean contains(List<byte[]> records, byte[] needle) {
        return records.stream().anyMatch(r -> Arrays.equals(r, needle));
    }

    @Test
    void pngCoverIsEmbeddedWithThumbnail() throws IOException {
        Book book = convert(resourceFile("input.epub"), dir);
        Map<Integer, byte[]> exth = exth(book);
        byte[] cover = resource(book, exth, 201);
        assertEquals(0x89, cover[0] & 0xFF);
        assertEquals(600, decode(cover).getWidth());
        assertEquals(800, decode(cover).getHeight());
        assertEquals(0, u32(exth.get(203), 0));
        long thumbOffset = u32(exth.get(202), 0);
        byte[] thumb = resource(book, exth, 202);
        assertEquals(0xFF, thumb[0] & 0xFF);
        assertEquals(0xD8, thumb[1] & 0xFF);
        BufferedImage thumbImg = decode(thumb);
        assertTrue(thumbImg.getWidth() <= 180 && thumbImg.getHeight() <= 240,
                thumbImg.getWidth() + "x" + thumbImg.getHeight());
        assertTrue(thumb.length <= 16 * 1024, thumb.length + " bytes");
        assertEquals("kindle:embed:" + Kf8Writer.base32(thumbOffset, 4),
                new String(exth.get(129), StandardCharsets.US_ASCII));
        assertEquals(3, u32(exth.get(125), 0), "HD photo, cover and thumbnail");
    }

    @Test
    void jpegCoverGetsThumbnailAndHdPhotoStaysVerbatim() throws IOException {
        Path epub = variant(resourceFile("input.epub"), "images/cover.jpg", "image/jpeg", jpeg(600, 800), dir);
        Book book = convert(epub, dir);
        Map<Integer, byte[]> exth = exth(book);
        BufferedImage cover = decode(resource(book, exth, 201));
        assertEquals(600, cover.getWidth());
        assertEquals(800, cover.getHeight());
        BufferedImage thumb = decode(resource(book, exth, 202));
        assertTrue(thumb.getWidth() <= 180 && thumb.getHeight() <= 240);
        assertEquals(3, u32(exth.get(125), 0));
        byte[] hd;
        try (ZipFile zip = new ZipFile(epub.toFile(), StandardCharsets.UTF_8);
                InputStream in = zip.getInputStream(zip.getEntry("OEBPS/images/hd.jpg"))) {
            hd = in.readAllBytes();
        }
        assertTrue(contains(book.records(), hd), "HD photo record verbatim");
    }

    @Test
    void bookWithoutCoverHasNoCoverRecords() throws IOException {
        Path epub = variant(resourceFile("input.epub"), null, null, null, dir);
        Book book = convert(epub, dir);
        Map<Integer, byte[]> exth = exth(book);
        assertNull(exth.get(201));
        assertNull(exth.get(202));
        assertNull(exth.get(129));
        assertEquals(1, u32(exth.get(125), 0), "only the HD photo");
    }

    @Test
    void trioFixtureRecordsMatchTheCheckedInAzw3() throws IOException {
        Book book = parse(convertBytes(resourceFile("input.epub")));
        Book golden = parse(Files.readAllBytes(resourceFile("output.azw3")));
        assertEquals(golden.records().size(), book.records().size());
        for (int i = 0; i < golden.records().size(); i++) {
            assertArrayEquals(golden.records().get(i), book.records().get(i), "record " + i);
        }
    }
}
