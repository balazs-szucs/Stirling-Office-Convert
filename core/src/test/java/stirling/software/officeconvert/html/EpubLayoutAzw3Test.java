package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The KF8 writer reads the EPUB its own EpubWriter produced (OEBPS/content.opf,
 * styles/book.css). Real EPUBs name their package document in
 * META-INF/container.xml and may keep it anywhere (here OPS/content.opf with
 * css/main.css and media/), which Calibre accepts. Both layouts must convert
 * with the same text, CSS flow, image embeds and nested TOC.
 */
class EpubLayoutAzw3Test {

    @TempDir
    Path dir;

    private static final String CSS = "body{font-family:serif}\n.fd347marker{color:#123456}\n";

    private Path epub(String opfDir, String cssHref, String imgDir) throws Exception {
        String opf = """
                <?xml version="1.0" encoding="utf-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid">
                <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:identifier id="uid">urn:uuid:fd347-layout</dc:identifier>
                <dc:title>Layout Book</dc:title><dc:language>en</dc:language>
                <dc:creator>Layout Author</dc:creator></metadata>
                <manifest>
                <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                <item id="css" href="%s" media-type="text/css"/>
                <item id="ch1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                <item id="ch2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/>
                <item id="cover" href="%s/cover.jpg" media-type="image/jpeg" properties="cover-image"/>
                </manifest>
                <spine toc="ncx"><itemref idref="ch1"/><itemref idref="ch2"/></spine>
                </package>
                """.formatted(cssHref, imgDir);
        // stylesheet hrefs inside chapters are relative to text/
        String sheet = "../" + cssHref;
        String ch1 = """
                <?xml version="1.0" encoding="utf-8"?>
                <!DOCTYPE html>
                <html xmlns="http://www.w3.org/1999/xhtml"><head><title>One</title>
                <link rel="stylesheet" type="text/css" href="%s"/></head>
                <body><h1 id="top">Part One</h1>
                <p>LAYOUT-CH1 opening with <a href="ch2.xhtml#deep">deep link</a>.</p>
                <h2 id="s1">Chapter One</h2><p>LAYOUT-CH1-BODY chapter one body.</p>
                </body></html>
                """.formatted(sheet);
        String ch2 = """
                <?xml version="1.0" encoding="utf-8"?>
                <!DOCTYPE html>
                <html xmlns="http://www.w3.org/1999/xhtml"><head><title>Two</title>
                <link rel="stylesheet" type="text/css" href="%s"/></head>
                <body><h2 id="s2">Chapter Two</h2>
                <p>LAYOUT-CH2 chapter two body.</p>
                <h3 id="deep">Deep Section</h3><p>LAYOUT-DEEP deep anchor body.</p>
                <img src="../%s/photo.jpg" alt="photo"/>
                </body></html>
                """.formatted(sheet, imgDir);
        String nav = """
                <?xml version="1.0" encoding="utf-8"?>
                <!DOCTYPE html>
                <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
                <head><title>Contents</title></head><body>
                <nav epub:type="toc"><ol><li><a href="text/ch1.xhtml#top">Part One</a><ol>
                <li><a href="text/ch1.xhtml#s1">Chapter One</a><ol>
                <li><a href="text/ch2.xhtml#deep">Deep Section</a></li></ol></li></ol></li></ol></nav>
                <nav epub:type="landmarks"><ol><li><a epub:type="bodymatter" href="text/ch1.xhtml#top">Start</a></li></ol></nav>
                </body></html>
                """;
        String ncx = """
                <?xml version="1.0" encoding="utf-8"?>
                <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
                <head><meta name="dtb:uid" content="urn:uuid:fd347-layout"/><meta name="dtb:depth" content="3"/></head>
                <docTitle><text>Layout Book</text></docTitle><navMap>
                <navPoint id="np1" playOrder="1"><navLabel><text>Part One</text></navLabel><content src="text/ch1.xhtml#top"/>
                <navPoint id="np2" playOrder="2"><navLabel><text>Chapter One</text></navLabel><content src="text/ch1.xhtml#s1"/>
                <navPoint id="np3" playOrder="3"><navLabel><text>Deep Section</text></navLabel><content src="text/ch2.xhtml#deep"/></navPoint>
                </navPoint></navPoint></navMap></ncx>
                """;
        String container = """
                <?xml version="1.0" encoding="UTF-8"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                <rootfiles><rootfile full-path="%s/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>
                """.formatted(opfDir);
        BufferedImage img = new BufferedImage(16, 12, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        ImageIO.write(img, "jpeg", jpeg);
        Path epub = dir.resolve("book-" + opfDir + ".epub");
        try (OutputStream os = Files.newOutputStream(epub); ZipOutputStream zip = new ZipOutputStream(os)) {
            put(zip, "mimetype", "application/epub+zip".getBytes(StandardCharsets.US_ASCII), true);
            put(zip, "META-INF/container.xml", container.getBytes(StandardCharsets.UTF_8), false);
            put(zip, opfDir + "/content.opf", opf.getBytes(StandardCharsets.UTF_8), false);
            put(zip, opfDir + "/" + cssHref, CSS.getBytes(StandardCharsets.UTF_8), false);
            put(zip, opfDir + "/text/ch1.xhtml", ch1.getBytes(StandardCharsets.UTF_8), false);
            put(zip, opfDir + "/text/ch2.xhtml", ch2.getBytes(StandardCharsets.UTF_8), false);
            put(zip, opfDir + "/nav.xhtml", nav.getBytes(StandardCharsets.UTF_8), false);
            put(zip, opfDir + "/toc.ncx", ncx.getBytes(StandardCharsets.UTF_8), false);
            put(zip, opfDir + "/" + imgDir + "/cover.jpg", jpeg.toByteArray(), false);
            put(zip, opfDir + "/" + imgDir + "/photo.jpg", jpeg.toByteArray(), false);
        }
        return epub;
    }

    private static void put(ZipOutputStream zip, String name, byte[] bytes, boolean stored) throws Exception {
        ZipEntry e = new ZipEntry(name);
        if (stored) {
            e.setMethod(ZipEntry.STORED);
            e.setSize(bytes.length);
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            crc.update(bytes);
            e.setCrc(crc.getValue());
        }
        zip.putNextEntry(e);
        zip.write(bytes);
        zip.closeEntry();
    }

    private record Book(byte[] bytes, List<byte[]> records) {}

    private static Book convert(Path epub) throws Exception {
        Path out = epub.resolveSibling(epub.getFileName() + ".azw3");
        try (OutputStream os = Files.newOutputStream(out)) {
            Kf8Writer.write(epub, os);
        }
        byte[] bytes = Files.readAllBytes(out);
        List<byte[]> records = new ArrayList<>();
        int n = u16(bytes, 76);
        for (int i = 0; i < n; i++) {
            int from = (int) u32(bytes, 78 + 8 * i);
            int to = i + 1 < n ? (int) u32(bytes, 78 + 8 * (i + 1)) : bytes.length;
            records.add(Arrays.copyOfRange(bytes, from, to));
        }
        return new Book(bytes, records);
    }

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xFF) << 8 | (b[i + 1] & 0xFF);
    }

    private static long u32(byte[] b, int i) {
        return (long) (b[i] & 0xFF) << 24 | (b[i + 1] & 0xFF) << 16 | (b[i + 2] & 0xFF) << 8 | (b[i + 3] & 0xFF);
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

    private static String text(Book book) {
        byte[] r0 = book.records().get(0);
        int count = u16(r0, 8);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (int i = 1; i <= count; i++) {
            byte[] r = book.records().get(i);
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

    private static List<String> ncxTitlesAndDepths(Book book) {
        byte[] r0 = book.records().get(0);
        int head = (int) u32(r0, 244);
        assertTrue(head >= 0 && head < book.records().size(), "NCX index record present");
        byte[] header = book.records().get(head);
        assertEquals("INDX", new String(header, 0, 4, StandardCharsets.US_ASCII));
        int dataRecords = (int) u32(header, 24);
        byte[] strings = book.records().get(head + 1 + dataRecords);
        List<String> out = new ArrayList<>();
        int[] tags = {1, 2, 3, 4, 21, 22, 23, 6};
        int[] counts = {1, 1, 1, 1, 1, 1, 1, 2};
        for (int d = 0; d < dataRecords; d++) {
            byte[] r = book.records().get(head + 1 + d);
            int idxt = (int) u32(r, 20);
            int count = (int) u32(r, 24);
            for (int e = 0; e < count; e++) {
                int p = u16(r, idxt + 4 + 2 * e);
                p += 1 + (r[p] & 0xFF);
                int control = r[p] & 0xFF;
                p += 2;
                long[] values = new long[9];
                Arrays.fill(values, -1);
                for (int t = 0; t < tags.length; t++) {
                    if ((control & (1 << t)) == 0) {
                        continue;
                    }
                    for (int k = 0; k < counts[t]; k++) {
                        long v = 0;
                        int b;
                        do {
                            b = r[p++] & 0xFF;
                            v = v << 7 | (b & 0x7F);
                        } while ((b & 0x80) == 0);
                        if (k == 0) {
                            values[t] = v;
                        }
                    }
                }
                int at = (int) values[2];
                int len = strings[at] & 0x7F;
                String title = new String(strings, at + 1, len, StandardCharsets.UTF_8);
                out.add(title + "@" + values[3]);
            }
        }
        return out;
    }

    private void assertLayoutBook(Path epub) throws Exception {
        Book book = convert(epub);
        assertEquals("BOOKMOBI", new String(book.bytes(), 60, 8, StandardCharsets.US_ASCII));
        String text = text(book);
        int ch1 = text.indexOf("LAYOUT-CH1");
        int deep = text.indexOf("LAYOUT-DEEP");
        int ch2 = text.indexOf("LAYOUT-CH2");
        assertTrue(ch1 >= 0 && deep > ch1 && ch2 > ch1, text);
        assertTrue(text.contains("kindle:flow:0001?mime=text/css"), text);
        assertTrue(text.contains("kindle:embed:"), text);
        assertTrue(text.contains("kindle:pos:fid:"), text);
        // the manifest stylesheet (wherever it lives) is flow 0001, in the FDST text
        assertTrue(text.contains(".fd347marker"), "manifest CSS became flow 1");
        // nested NCX survives with its depths (entries are stored depth-first by level)
        assertEquals(List.of("Part One@0", "Chapter One@1", "Deep Section@2"), ncxTitlesAndDepths(book));
    }

    @Test
    void oebpsLayoutConverts() throws Exception {
        assertLayoutBook(epub("OEBPS", "styles/book.css", "images"));
    }

    @Test
    void containerLayoutConverts() throws Exception {
        assertLayoutBook(epub("OPS", "css/main.css", "media"));
    }
}
