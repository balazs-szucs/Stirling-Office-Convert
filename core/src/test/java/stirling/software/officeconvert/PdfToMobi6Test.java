package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PdfToMobi6Test {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    private static final String[] CHAPTERS = {"Getting Started", "Daily Use", "Troubleshooting"};

    @TempDir static Path dir;
    static byte[] book;
    static List<byte[]> records;

    @BeforeAll
    static void convert() throws IOException {
        Path pdf = dir.resolve("manual.pdf");
        try (PDDocument doc = new PDDocument()) {
            BufferedImage img = new BufferedImage(120, 80, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setColor(Color.ORANGE);
            g.fillRect(0, 0, 120, 80);
            g.dispose();
            var picture = LosslessFactory.createFromImage(doc, img);
            for (int c = 0; c < CHAPTERS.length; c++) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    text(cs, BOLD, 24, 72, 700, CHAPTERS[c]);
                    float y = 660;
                    for (int line = 0; line < 12; line++, y -= 16) {
                        text(cs, REGULAR, 12, 72, y, "Chapter " + (c + 1) + " body line " + (line + 1)
                                + " explains the steps & checks <carefully> – in order été.");
                    }
                    if (c == 1) {
                        cs.drawImage(picture, 72, 300, 180, 120);
                        text(cs, BOLD, 16, 72, 260, "Weekly Checks");
                        text(cs, REGULAR, 12, 72, 236, "The section body follows its heading.");
                    }
                }
            }
            doc.getDocumentInformation().setTitle("Field Manual");
            doc.getDocumentInformation().setAuthor("Ops Team");
            doc.save(pdf.toFile());
        }
        Path mobi = dir.resolve("manual.mobi");
        OfficeConvert.convert(pdf, mobi);
        book = Files.readAllBytes(mobi);
        records = records(book);
    }

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xFF) << 8 | (b[i + 1] & 0xFF);
    }

    private static long u32(byte[] b, int i) {
        return (long) (b[i] & 0xFF) << 24 | (b[i + 1] & 0xFF) << 16 | (b[i + 2] & 0xFF) << 8 | (b[i + 3] & 0xFF);
    }

    private static List<byte[]> records(byte[] book) {
        int n = u16(book, 76);
        List<byte[]> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int from = (int) u32(book, 78 + 8 * i);
            int to = i + 1 < n ? (int) u32(book, 78 + 8 * (i + 1)) : book.length;
            out.add(Arrays.copyOfRange(book, from, to));
        }
        return out;
    }

    private static Map<Integer, byte[]> exthBytes() {
        byte[] r0 = records.get(0);
        int at = 16 + (int) u32(r0, 20);
        assertEquals("EXTH", new String(r0, at, 4, StandardCharsets.US_ASCII));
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

    private static String text() {
        byte[] r0 = records.get(0);
        assertEquals(0, u16(r0, 0xF2), "no trailing data: text records split on UTF-8 boundaries");
        int count = u16(r0, 8);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (int i = 1; i <= count; i++) {
            all.writeBytes(palmDoc(records.get(i)));
        }
        assertEquals(u32(r0, 4), all.size());
        return all.toString(StandardCharsets.UTF_8);
    }

    private static byte[] palmDoc(byte[] in) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 16];
        int o = 0;
        int i = 0;
        while (i < in.length) {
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
    void headersDescribeAMobi6BookNotAKf8One() {
        assertEquals("BOOKMOBI", new String(book, 60, 8, StandardCharsets.US_ASCII));
        byte[] r0 = records.get(0);
        assertEquals(2, u16(r0, 0), "PalmDOC compression, no HuffCDIC");
        assertEquals(0, u16(r0, 12), "no encryption");
        assertEquals("MOBI", new String(r0, 16, 4, StandardCharsets.US_ASCII));
        assertEquals(65001, u32(r0, 28), "UTF-8");
        assertEquals(6, u32(r0, 36), "MOBI version 6, not KF8 version 8");
        assertEquals(0xFFFFFFFFL, u32(r0, 112), "no HuffCDIC record");
        assertEquals(0, u32(r0, 116), "no HuffCDIC count");
        assertEquals(0x40, u32(r0, 128) & 0x40, "EXTH present");
        int firstImage = (int) u32(r0, 108);
        assertEquals(1 + u16(r0, 8), firstImage, "images follow the text records");
        for (int at : new int[] {192, 200, 208, 244, 248, 252}) {
            assertEquals(0xFFFFFFFFL, u32(r0, at), "no KF8 index at " + at);
        }
        Map<Integer, String> exth = new HashMap<>();
        exthBytes().forEach((type, value) -> exth.put(type, new String(value, StandardCharsets.UTF_8)));
        assertEquals("Field Manual", exth.get(503));
        assertEquals("Ops Team", exth.get(100));
        assertEquals("EBOK", exth.get(501));
        assertTrue(exth.get(113) != null && exth.get(113).contains("uuid:"), String.valueOf(exth.get(113)));
        assertFalse(exth.containsKey(121), "no KF8 boundary, so no reader takes the KF8 half");
    }

    @Test
    void textHoldsEveryChapterWithRecindexAndFileposIndirection() {
        String text = text();
        int last = -1;
        for (String chapter : CHAPTERS) {
            int at = text.indexOf(chapter);
            assertTrue(at > last, chapter);
            last = at;
        }
        assertTrue(text.contains("Chapter 1 body line 12 explains the steps &amp; checks &lt;carefully&gt;"));
        assertTrue(text.contains("Chapter 3 body line 12"));
        assertTrue(text.contains("été"), "UTF-8 survives the PalmDOC records");
        assertTrue(text.contains("<guide>"), text);
        assertTrue(text.contains("recindex=\"00001\""), "the cover page references the first image record");
        assertTrue(text.contains("recindex=\"00002\""), "the inline picture references the second image record");
        assertFalse(text.contains("kindle:"), "no KF8 flows or embeds");
        assertFalse(text.contains("../images/"), "no EPUB paths left");
        assertTrue(text.contains("filepos=\""), "guide indirection by byte offset");
        Matcher guide = Pattern.compile("filepos=\"(\\d{10})\"").matcher(text);
        List<Long> points = new ArrayList<>();
        while (guide.find()) {
            points.add(Long.parseLong(guide.group(1)));
        }
        assertFalse(points.isEmpty());
        for (long point : points) {
            assertTrue(point >= 0 && point < text.length(), "guide filepos " + point);
        }
        long toc = points.get(0);
        assertTrue(text.substring((int) toc).contains(CHAPTERS[0]),
                "the toc guide entry points at the first chapter: " + text.substring((int) toc, (int) toc + 80));
    }

    @Test
    void coverIsAJpegRecordNamedInTheExth() {
        Map<Integer, byte[]> exth = exthBytes();
        long cover = u32(exth.get(201), 0);
        byte[] r0 = records.get(0);
        byte[] picture = records.get((int) (u32(r0, 108) + cover));
        assertEquals(0xFF, picture[0] & 0xFF);
        assertEquals(0xD8, picture[1] & 0xFF);
        assertTrue(records.size() > (int) u32(r0, 108) + 1, "the inline picture has its own record too");
    }

    @Test
    void mobi6TrioMatchesWhatTheWriterWrites() throws IOException {
        byte[] expected = resource("output.mobi");
        assertEquals("BOOKMOBI", new String(expected, 60, 8, StandardCharsets.US_ASCII));
        assertEquals(6, u32(records(expected).get(0), 36), "the fixture is MOBI6");
        Path input = dir.resolve("input.pdf");
        Files.write(input, resource("input.pdf"));
        Path mobi = dir.resolve("trio.mobi");
        OfficeConvert.convert(input, mobi);
        // PalmDB header timestamps outside the records may differ between runs; the records must not
        List<byte[]> want = records(expected);
        List<byte[]> got = records(Files.readAllBytes(mobi));
        assertEquals(want.size(), got.size());
        for (int i = 0; i < want.size(); i++) {
            assertArrayEquals(want.get(i), got.get(i), "record " + i);
        }
    }

    @Test
    void calibreReadsTheMobi6BackWhenItIsPresent() throws IOException, InterruptedException {
        Path calibre = calibre();
        assumeTrue(calibre != null, "no ebook-convert on this machine");
        Path input = dir.resolve("input.pdf");
        Files.write(input, resource("input.pdf"));
        Path mobi = dir.resolve("calibre.mobi");
        OfficeConvert.convert(input, mobi);
        Path txt = dir.resolve("calibre.txt");
        Process process = new ProcessBuilder(calibre.toString(), mobi.toString(), txt.toString())
                .redirectErrorStream(true).redirectOutput(dir.resolve("calibre.log").toFile()).start();
        assertTrue(process.waitFor(5, TimeUnit.MINUTES), "ebook-convert timed out");
        assertEquals(0, process.exitValue(), "ebook-convert could not read the MOBI6 book");
        String text = Files.readString(txt, StandardCharsets.UTF_8);
        assertTrue(text.contains("FD472 MOBI6"), text);
        assertTrue(text.contains("synthetic MOBI6 book"), text);
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = PdfToMobi6Test.class.getResourceAsStream("/synth/mobi6-writer/" + name)) {
            assertTrue(in != null, name);
            return in.readAllBytes();
        }
    }

    private static Path calibre() {
        String path = System.getenv("PATH");
        List<Path> dirs = new ArrayList<>();
        if (path != null) {
            for (String entry : path.split(":")) {
                if (!entry.isEmpty()) {
                    dirs.add(Path.of(entry));
                }
            }
        }
        dirs.add(Path.of("/opt/homebrew/bin"));
        dirs.add(Path.of("/usr/local/bin"));
        dirs.add(Path.of("/Applications/calibre.app/Contents/MacOS"));
        for (Path dir : dirs) {
            Path candidate = dir.resolve("ebook-convert");
            if (Files.isExecutable(candidate)) {
                return candidate;
            }
        }
        return null;
    }
}
