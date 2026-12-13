package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Synthetic EPUB → MOBI/KF8 (AZW3) record tests. The golden hashes are SHA-256 over the PDB
 * header (timestamps zeroed) and every record, so any change to record contents, anchor
 * fragment/offset arithmetic or trailing TSV entries fails the test. No wall-clock asserts.
 */
class MobiRecordsSynthTest {

    @TempDir Path dir;

    private static final String GOLDEN_LONG = "238c2b048c44513adb2421d2b27990bb67f9d1e6bc1bca3a0e4b7d1fab8bb7e5";
    private static final String GOLDEN_IMAGES = "5a87331995a87ee19a49a9f8f845e76e2c0ed8272655cfb592d41acbb74651d9";
    private static final String GOLDEN_TRICKY = "117c1a2811e5ee0658c7c8d10def34cc28d1b898544f3851b0a128cd3a9d9eff";

    private record Synth(int chapters, int paras, int words, int tocPerChapter, int linksPerPara,
            int imagesPerChapter, int imageBytes, boolean svg) {}

    @Test
    void longBookManyAnchorsKeepExactRecordBytes() throws Exception {
        Path epub = synthEpub(dir, new Synth(12, 30, 40, 4, 2, 1, 512, false));
        byte[] book = convert(epub);
        System.out.println("GOLDEN_LONG=" + recordsHash(book));
        assertEquals(GOLDEN_LONG, recordsHash(book));
        String text = flowText(book);
        assertTrue(!text.contains("&&&&"), "unresolved link placeholders");
        // Each of the two link rounds per paragraph carries a cross-chapter + a self link.
        assertEquals(12 * 30 * 2 * 2, count(text, "kindle:pos:fid:"));
        assertTrue(text.indexOf("Chapter 1") < text.indexOf("Chapter 12"));
        assertTrue(text.contains("kindle:flow:0001?mime=text/css"));
        assertEquals(12, count(text, "kindle:embed:"));
    }

    @Test
    void imageHeavyBookKeepsEmbedAndFlowContainers() throws Exception {
        Path epub = synthEpub(dir, new Synth(3, 8, 20, 1, 0, 20, 1024, true));
        byte[] book = convert(epub);
        System.out.println("GOLDEN_IMAGES=" + recordsHash(book));
        assertEquals(GOLDEN_IMAGES, recordsHash(book));
        String text = flowText(book);
        assertEquals(60, count(text, "kindle:embed:"));
        // One deduplicated svg flow, referenced once per chapter.
        assertEquals(3, count(text, "kindle:flow:0002?mime=image/svg+xml"));
        assertTrue(text.contains("<svg-marker>synth-drawing</svg-marker>"));
        // FDST flow table: text0, css flow, svg flow.
        List<byte[]> records = records(book);
        byte[] r0 = records.get(0);
        int fdstAt = (int) u32(r0, 192);
        assertEquals(3, u32(r0, 196));
        byte[] fdst = records.get(fdstAt);
        assertEquals("FDST", new String(fdst, 0, 4, StandardCharsets.US_ASCII));
        assertEquals(3, u32(fdst, 8));
        // Image records sit at first-resource and hold the source bytes verbatim.
        int firstResource = (int) u32(r0, 108);
        assertArrayEquals(png(1, 1024), records.get(firstResource));
        assertArrayEquals(png(60, 1024), records.get(firstResource + 59));
    }

    @Test
    void trickyTagsRewriteExactlyAsThePatternsDid() throws Exception {
        String chapter = "<!DOCTYPE html>\n<html xmlns:epub=\"http://www.idpf.org/2007/ops\"><head>"
                + "<meta charset=\"utf-8\"/><link rel=\"stylesheet\" type=\"text/css\" href=\"../styles/book.css\"/></head>"
                + "<body><h1 id=\"top\">Tricky</h1>"
                + "<p title=\"x>y\" id=\"q1\">quoted gt</p>"
                + "<p title=\"x/>y\" id=\"q2\">quoted slash gt</p>"
                + "<br/><hr />"
                + "<a href=\"#q1\">back</a> <a href='single.html'>single</a> "
                + "<a href=\"https://example.org/x\">ext</a>"
                + "<P ID=\"up\">upper</P>"
                + "<!-- <p id=\"incomment\">commented</p> -->"
                + "<svg:rect id=\"svg1\"/><p/>tail <3 hearts "
                + "<a title=\"a<b\" id=\"lt\">lt attr</a>"
                + "</body></html>\n";
        Path epub = wrapChapter(dir, chapter.getBytes(StandardCharsets.UTF_8), png(7, 256));
        byte[] book = convert(epub);
        System.out.println("GOLDEN_TRICKY=" + recordsHash(book));
        assertEquals(GOLDEN_TRICKY, recordsHash(book));
        String text = flowText(book);
        // A '>' inside a quoted attribute ends the tag match there; the rest stays text.
        assertTrue(text.contains("title=\"x aid=\""), text);
        assertTrue(text.contains("y\" id=\"q1\">quoted gt"));
        assertTrue(text.contains("y\" id=\"q2\">quoted slash gt"));
        assertTrue(text.contains("<br aid=\""));
        assertTrue(text.contains("<hr  aid=\""));
        assertTrue(text.contains("href='single.html' aid=\""));
        assertTrue(text.contains("href=\"https://example.org/x\" aid=\""));
        assertTrue(text.contains("<P ID=\"up\" aid=\""));
        assertTrue(text.contains("<!-- <p id=\"incomment\" aid=\""));
        assertTrue(text.contains("<svg:rect id=\"svg1\" aid=\""));
        assertTrue(text.contains("<p aid=\""));
        assertTrue(text.contains("tail <3 hearts"));
        // The '<' inside the quoted attribute defeats the tag match entirely.
        assertTrue(text.contains("<a title=\"a<b\" id=\"lt\">lt attr"));
        // The one rewritten link resolved; the scheme and single-quoted hrefs were left alone.
        assertEquals(1, count(text, "kindle:pos:fid:"));
        assertTrue(!text.contains("&&&&"));
        assertTrue(!text.contains("epub:type"));
    }

    @Test
    void trioFixtureRecordsMatchTheCheckedInMobi() throws Exception {
        byte[] html;
        byte[] expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/mobi-records/input.html")) {
            html = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/mobi-records/output.mobi")) {
            expected = in.readAllBytes();
        }
        Path epub = wrapChapter(dir, html, png(3, 256));
        byte[] book = convert(epub);
        List<byte[]> actual = records(book);
        List<byte[]> wanted = records(expected);
        assertEquals(wanted.size(), actual.size());
        for (int i = 0; i < wanted.size(); i++) {
            assertArrayEquals(wanted.get(i), actual.get(i), "record " + i);
        }
        assertEquals(recordsHash(expected), recordsHash(book));
    }

    // -- synth EPUB construction (mirrors EpubWriter package layout Kf8Writer reads) --

    static Path synthEpub(Path dir, Synth s) throws Exception {
        int images = s.chapters() * s.imagesPerChapter();
        Path epub = dir.resolve("synth-" + System.nanoTime() + ".epub");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(epub), StandardCharsets.UTF_8)) {
            StringBuilder opf = new StringBuilder();
            opf.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"uid\">\n");
            opf.append("<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n<dc:identifier id=\"uid\">urn:uuid:x</dc:identifier>\n");
            opf.append("<dc:title>Synth Long Book</dc:title>\n<dc:language>en</dc:language>\n<dc:creator>Probe</dc:creator>\n</metadata>\n<manifest>\n");
            opf.append("<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n");
            opf.append("<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n");
            opf.append("<item id=\"css\" href=\"styles/book.css\" media-type=\"text/css\"/>\n");
            for (int c = 0; c < s.chapters(); c++) {
                opf.append("<item id=\"ch").append(c + 1).append("\" href=\"text/ch").append(c + 1)
                        .append(".xhtml\" media-type=\"application/xhtml+xml\"/>\n");
            }
            for (int i = 0; i < images; i++) {
                opf.append("<item id=\"img").append(i + 1).append("\" href=\"images/p").append(i + 1)
                        .append(".png\" media-type=\"image/png\"/>\n");
            }
            if (s.svg()) {
                opf.append("<item id=\"svg\" href=\"images/drawing.svg\" media-type=\"image/svg+xml\"/>\n");
            }
            opf.append("</manifest>\n<spine toc=\"ncx\">\n");
            for (int c = 0; c < s.chapters(); c++) {
                opf.append("<itemref idref=\"ch").append(c + 1).append("\"/>\n");
            }
            opf.append("</spine>\n</package>\n");
            entry(z, "OEBPS/content.opf", opf.toString().getBytes(StandardCharsets.UTF_8));
            entry(z, "OEBPS/styles/book.css", "body{margin:0}\n".repeat(20).getBytes(StandardCharsets.UTF_8));
            entry(z, "OEBPS/nav.xhtml", navXhtml(s.chapters()).getBytes(StandardCharsets.UTF_8));
            StringBuilder ncx = new StringBuilder();
            ncx.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\"><head><meta name=\"dtb:uid\" content=\"urn:uuid:x\"/><meta name=\"dtb:depth\" content=\"2\"/><meta name=\"dtb:totalPageCount\" content=\"0\"/><meta name=\"dtb:maxPageNumber\" content=\"0\"/></head><docTitle><text>Synth Long Book</text></docTitle><navMap>\n");
            int order = 0;
            for (int c = 0; c < s.chapters(); c++) {
                order++;
                ncx.append("<navPoint id=\"np").append(order).append("\" playOrder=\"").append(order)
                        .append("\"><navLabel><text>Chapter ").append(c + 1)
                        .append("</text></navLabel><content src=\"text/ch").append(c + 1).append(".xhtml#h").append(c)
                        .append("\">\n");
                for (int t = 0; t < s.tocPerChapter(); t++) {
                    order++;
                    ncx.append("<navPoint id=\"np").append(order).append("\" playOrder=\"").append(order)
                            .append("\"><navLabel><text>Section ").append(c).append('-').append(t)
                            .append("</text></navLabel><content src=\"text/ch").append(c + 1).append(".xhtml#s").append(c)
                            .append('-').append(t).append("\"/></navPoint>\n");
                }
                ncx.append("</navPoint>\n");
            }
            ncx.append("</navMap></ncx>\n");
            entry(z, "OEBPS/toc.ncx", ncx.toString().getBytes(StandardCharsets.UTF_8));
            for (int i = 0; i < images; i++) {
                entry(z, "OEBPS/images/p" + (i + 1) + ".png", png(i + 1, s.imageBytes()));
            }
            if (s.svg()) {
                entry(z, "OEBPS/images/drawing.svg",
                        "<svg><svg-marker>synth-drawing</svg-marker></svg>".getBytes(StandardCharsets.UTF_8));
            }
            for (int c = 0; c < s.chapters(); c++) {
                entry(z, "OEBPS/text/ch" + (c + 1) + ".xhtml",
                        chapter(c, s).getBytes(StandardCharsets.UTF_8));
            }
        }
        return epub;
    }

    static Path wrapChapter(Path dir, byte[] html, byte[] image) throws Exception {
        Path epub = dir.resolve("wrap-" + System.nanoTime() + ".epub");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(epub), StandardCharsets.UTF_8)) {
            String opf = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"uid\">"
                    + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                    + "<dc:identifier id=\"uid\">urn:uuid:x</dc:identifier><dc:title>Synth Chapter</dc:title>"
                    + "<dc:language>en</dc:language><dc:creator>Probe</dc:creator></metadata><manifest>"
                    + "<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>"
                    + "<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>"
                    + "<item id=\"css\" href=\"styles/book.css\" media-type=\"text/css\"/>"
                    + "<item id=\"ch1\" href=\"text/ch1.xhtml\" media-type=\"application/xhtml+xml\"/>"
                    + "<item id=\"img1\" href=\"images/pic.png\" media-type=\"image/png\"/>"
                    + "</manifest><spine toc=\"ncx\"><itemref idref=\"ch1\"/></spine></package>\n";
            entry(z, "OEBPS/content.opf", opf.getBytes(StandardCharsets.UTF_8));
            entry(z, "OEBPS/styles/book.css", "body{margin:0}\n".getBytes(StandardCharsets.UTF_8));
            entry(z, "OEBPS/nav.xhtml", navXhtml(1).getBytes(StandardCharsets.UTF_8));
            String ncx = "<?xml version=\"1.0\"?><ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">"
                    + "<head><meta name=\"dtb:uid\" content=\"urn:uuid:x\"/><meta name=\"dtb:depth\" content=\"1\"/>"
                    + "<meta name=\"dtb:totalPageCount\" content=\"0\"/><meta name=\"dtb:maxPageNumber\" content=\"0\"/></head>"
                    + "<docTitle><text>Synth Chapter</text></docTitle><navMap>"
                    + "<navPoint id=\"np1\" playOrder=\"1\"><navLabel><text>Chapter 1</text></navLabel>"
                    + "<content src=\"text/ch1.xhtml#top\"/></navPoint></navMap></ncx>\n";
            entry(z, "OEBPS/toc.ncx", ncx.getBytes(StandardCharsets.UTF_8));
            entry(z, "OEBPS/images/pic.png", image);
            entry(z, "OEBPS/text/ch1.xhtml", html);
        }
        return epub;
    }

    private static String navXhtml(int chapters) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\"?>\n<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><head><title>Contents</title></head><body>");
        sb.append("<nav epub:type=\"toc\"><ol>");
        for (int c = 0; c < chapters; c++) {
            sb.append("<li><a href=\"text/ch").append(c + 1).append(".xhtml\">Chapter ").append(c + 1)
                    .append("</a></li>");
        }
        sb.append("</ol></nav><nav epub:type=\"landmarks\"><ol><li><a epub:type=\"bodymatter\" href=\"text/ch1.xhtml\">Start</a></li></ol></nav></body></html>");
        return sb.toString();
    }

    private static String chapter(int c, Synth s) {
        StringBuilder ch = new StringBuilder();
        ch.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<!DOCTYPE html>\n");
        ch.append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" lang=\"en\"><head><meta charset=\"utf-8\"/><title>Chapter ")
                .append(c + 1).append("</title><link rel=\"stylesheet\" type=\"text/css\" href=\"../styles/book.css\"/></head>\n<body>\n");
        ch.append("<h1 id=\"h").append(c).append("\">Chapter ").append(c + 1).append("</h1>\n");
        for (int t = 0; t < s.tocPerChapter(); t++) {
            ch.append("<h2 id=\"s").append(c).append('-').append(t).append("\">Section ").append(c).append('-')
                    .append(t).append("</h2>\n");
        }
        for (int p = 0; p < s.paras(); p++) {
            ch.append("<p id=\"p").append(c).append('-').append(p).append("\">")
                    .append(sentence(c * 1000 + p, s.words())).append("</p>\n");
            for (int l = 0; l < s.linksPerPara(); l++) {
                int tc = (c * 7 + p + l) % s.chapters();
                ch.append("<p><a href=\"ch").append(tc + 1).append(".xhtml#s").append(tc).append('-')
                        .append((p + l) % Math.max(1, s.tocPerChapter())).append("\">link ").append(p)
                        .append("</a> <a href=\"#p").append(c).append('-').append(p).append("\">self ").append(l)
                        .append("</a></p>\n");
            }
        }
        for (int i = 0; i < s.imagesPerChapter(); i++) {
            int img = c * s.imagesPerChapter() + i;
            ch.append("<p><img src=\"../images/p").append(img + 1).append(".png\" alt=\"pic\"/></p>\n");
        }
        if (s.svg()) {
            ch.append("<p><img src=\"../images/drawing.svg\" alt=\"drawing\"/></p>\n");
        }
        ch.append("</body>\n</html>\n");
        return ch.toString();
    }

    private static String sentence(int seed, int words) {
        String[] w = ("the quick brown fox jumps over lazy dog and runs through forest "
                + "reading every chapter carefully in order with notes and pictures").split(" ");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(w[(seed * 31 + i * 7) % w.length]);
        }
        return sb.append(" café — fin.").toString();
    }

    static byte[] png(int seed, int size) {
        byte[] b = new byte[size];
        b[0] = (byte) 0x89;
        b[1] = 'P';
        b[2] = 'N';
        b[3] = 'G';
        for (int i = 4; i < size; i++) {
            b[i] = (byte) (seed * 131 + i * 17 + (i >>> 3));
        }
        return b;
    }

    private static void entry(ZipOutputStream z, String name, byte[] bytes) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(bytes);
        z.closeEntry();
    }

    private static byte[] convert(Path epub) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Kf8Writer.write(epub, out);
        return out.toByteArray();
    }

    // -- record parsing helpers --

    static List<byte[]> records(byte[] book) {
        int n = (book[76] & 0xFF) << 8 | (book[77] & 0xFF);
        List<byte[]> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int from = (int) u32(book, 78 + 8 * i);
            int to = i + 1 < n ? (int) u32(book, 78 + 8 * (i + 1)) : book.length;
            byte[] r = new byte[to - from];
            System.arraycopy(book, from, r, 0, r.length);
            out.add(r);
        }
        return out;
    }

    static String recordsHash(byte[] book) throws Exception {
        byte[] copy = book.clone();
        for (int i = 36; i < 44 && i < copy.length; i++) {
            copy[i] = 0;
        }
        int n = (copy[76] & 0xFF) << 8 | (copy[77] & 0xFF);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(copy, 0, 78 + 8 * n + 2);
        for (int i = 0; i < n; i++) {
            int from = (int) u32(copy, 78 + 8 * i);
            int to = i + 1 < n ? (int) u32(copy, 78 + 8 * (i + 1)) : copy.length;
            md.update(copy, from, to - from);
        }
        return HexFormat.of().formatHex(md.digest());
    }

    private static String flowText(byte[] book) {
        List<byte[]> records = records(book);
        int textRecords = (records.get(0)[8] & 0xFF) << 8 | (records.get(0)[9] & 0xFF);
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

    private static int count(String text, String needle) {
        int n = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + 1)) {
            n++;
        }
        return n;
    }

    private static long u32(byte[] b, int i) {
        return (long) (b[i] & 0xFF) << 24 | (b[i + 1] & 0xFF) << 16 | (b[i + 2] & 0xFF) << 8 | (b[i + 3] & 0xFF);
    }
}
