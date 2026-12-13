package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.OfficeConvert;

/**
 * Synthetic EPUB-to-MOBI tests. The checked-in trio is the PDF SOC made from a scripted EPUB
 * (styled chapters, images, links, nested TOC, table and footnote; see the fixture README) and
 * the MOBI core made from that PDF. The MOBI NCX lists the book's own headings only: the EPUB
 * writer's synthetic "Start" entry for the untitled cover chapter appears in the guide, which
 * already carries the start-reading position, not again in the table of contents.
 */
class EpubMobiSynthTest {

    @TempDir Path dir;

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = EpubMobiSynthTest.class.getResourceAsStream("/synth/epub-mobi/" + name)) {
            assertNotNull(in, name);
            return in.readAllBytes();
        }
    }

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xFF) << 8 | (b[i + 1] & 0xFF);
    }

    private static long u32(byte[] b, int i) {
        return (long) (b[i] & 0xFF) << 24 | (b[i + 1] & 0xFF) << 16 | (b[i + 2] & 0xFF) << 8 | (b[i + 3] & 0xFF);
    }

    private static List<byte[]> records(byte[] book) {
        List<byte[]> out = new ArrayList<>();
        int n = u16(book, 76);
        for (int i = 0; i < n; i++) {
            int from = (int) u32(book, 78 + 8 * i);
            int to = i + 1 < n ? (int) u32(book, 78 + 8 * (i + 1)) : book.length;
            out.add(Arrays.copyOfRange(book, from, to));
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
        assertEquals(u32(r0, 4), all.size());
        return all.toString(StandardCharsets.UTF_8);
    }

    private record NcxEntry(String title, long offset, long depth, long parent, long firstChild) {}

    private static List<NcxEntry> ncx(List<byte[]> records) {
        byte[] r0 = records.get(0);
        int head = (int) u32(r0, 244);
        byte[] header = records.get(head);
        int dataRecords = (int) u32(header, 24);
        byte[] strings = records.get(head + 1 + dataRecords);
        List<NcxEntry> out = new ArrayList<>();
        for (int d = 0; d < dataRecords; d++) {
            byte[] r = records.get(head + 1 + d);
            int idxt = (int) u32(r, 20);
            int count = (int) u32(r, 24);
            for (int e = 0; e < count; e++) {
                int p = u16(r, idxt + 4 + 2 * e);
                p += 1 + (r[p] & 0xFF);
                int control = r[p] & 0xFF;
                p += 2;
                long[] values = new long[9];
                int[] tags = {1, 2, 3, 4, 21, 22, 23, 6};
                int[] counts = {1, 1, 1, 1, 1, 1, 1, 2};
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
                out.add(new NcxEntry(title, values[0], values[3], values[4], values[5]));
            }
        }
        return out;
    }

    @Test
    void trioFixtureRecordsMatchTheCheckedInMobi() throws Exception {
        Path pdf = dir.resolve("input.pdf");
        Files.write(pdf, resource("input.pdf"));
        byte[] expected = resource("output.mobi");
        Path mobi = dir.resolve("output.azw3");
        OfficeConvert.convert(pdf, mobi);
        List<byte[]> actual = records(Files.readAllBytes(mobi));
        List<byte[]> wanted = records(expected);
        assertEquals(wanted.size(), actual.size());
        for (int i = 0; i < wanted.size(); i++) {
            assertArrayEquals(wanted.get(i), actual.get(i), "record " + i);
        }
        assertEquals("BOOKMOBI", new String(expected, 60, 8, StandardCharsets.US_ASCII));
    }

    @Test
    void mobiCarriesChaptersTableFootnoteAndLinks() throws Exception {
        String flow = text(records(resource("output.mobi")));
        for (String marker : new String[] {"Chapter One Alpha", "Section One Alpha", "Chapter Two Beta",
                "Chapter Three Gamma", "FD346-CH1-BODY", "FD346-BOLD", "FD346-ITALIC", "FD346-QUOTE",
                "FD346-CH2-BODY", "Head A", "Head B", "FD346-CELL-A1", "FD346-CELL-B2", "FD346-CELL-C3",
                "FD346-CELL-D4", "FD346-FNREF", "FD346-FOOTNOTE-TEXT", "FD346-CH3-BODY", "FD346-LIST-1",
                "FD346-LIST-2", "FD346-END"}) {
            assertTrue(flow.contains(marker), marker);
        }
        assertTrue(flow.contains("https://example.com/fd346"), "external link");
        assertTrue(flow.contains("kindle:pos:"), "internal links resolved to reading positions");
        assertTrue(flow.contains("kindle:embed:"), "pictures embedded");
    }

    @Test
    void pictureRecordsHoldTheContentImagesAndTheCover() throws Exception {
        List<byte[]> records = records(resource("output.mobi"));
        byte[] r0 = records.get(0);
        int first = (int) u32(r0, 108);
        int fdst = (int) u32(r0, 192);
        int png = 0;
        int jpeg = 0;
        for (int i = first; i < fdst; i++) {
            byte[] r = records.get(i);
            if ((r[0] & 0xFF) == 0x89 && r[1] == 'P') {
                png++;
            } else if ((r[0] & 0xFF) == 0xFF && (r[1] & 0xFF) == 0xD8) {
                jpeg++;
            }
        }
        assertEquals(3, png, "cover page, figure and photo PNGs");
        assertEquals(1, jpeg, "rendered cover");
    }

    @Test
    void ncxListsTheChaptersWithoutRepeatingTheGuideStart() throws Exception {
        List<byte[]> records = records(resource("output.mobi"));
        List<NcxEntry> entries = ncx(records);
        assertTrue(entries.stream().noneMatch(e -> e.title().equals("Start")),
                "no synthetic Start entry: " + entries);
        List<String> titles = entries.stream().map(NcxEntry::title).toList();
        for (String title : new String[] {"FD346 Synth Book", "Chapter One Alpha", "Section One Alpha",
                "Chapter Two Beta", "Chapter Three Gamma"}) {
            assertTrue(titles.contains(title), title);
        }
        NcxEntry section = entries.stream().filter(e -> e.title().equals("Section One Alpha")).findFirst()
                .orElseThrow();
        assertEquals(1, section.depth());
        assertEquals("Chapter One Alpha", entries.get((int) section.parent()).title());
        // The guide still carries the start-reading position, labelled "Start".
        int guideHead = (int) u32(records.get(0), 260);
        byte[] guide = records.get(guideHead + 1);
        int idxt = (int) u32(guide, 20);
        int entry = u16(guide, idxt + 4);
        assertEquals("text", new String(guide, entry + 1, guide[entry], StandardCharsets.US_ASCII));
        byte[] guideStrings = records.get(guideHead + 1 + (int) u32(records.get(guideHead), 24));
        assertTrue(new String(guideStrings, StandardCharsets.UTF_8).contains("Start"), "guide Start label");
    }
}
