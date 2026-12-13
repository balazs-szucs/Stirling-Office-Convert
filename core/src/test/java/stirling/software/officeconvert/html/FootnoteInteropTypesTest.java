package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;

/** Notebook interop semantics. EPUB refs carry epub:type="noteref", notes link back;
 *  KF8 (AZW3) keeps the tokens in Kindle's plain type attribute and both directions as kindle:pos links. */
class FootnoteInteropTypesTest {

    private static final RunStyle TEXT = new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false);

    @TempDir
    Path dir;

    private static Paragraph noted(String text, int id) {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text(text, TEXT, null, -1));
        p.inlines.add(new Inline.FootnoteRef(id, Integer.toString(id), false, TEXT));
        p.inlines.add(new Inline.Text(" continues.", TEXT, null, -1));
        p.sourceTop = 100;
        return p;
    }

    private static Paragraph note(String text) {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text(text, TEXT, null, -1));
        p.sourceTop = 100;
        return p;
    }

    private static void write(DocSink sink) throws IOException {
        StyleSheet styles = new StyleSheet(TEXT);
        sink.begin(styles, null);
        sink.block(noted("Body text FD390NOTEONE", 1));
        sink.footnote(1, List.of(note("FD390NOTETEXT alpha note.")));
        sink.finish(new Section(), null, new Numbering(), styles, "t", null);
    }

    private static Map<String, String> epubParts(byte[] bytes) throws IOException {
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) {
                parts.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parts;
    }

    @Test
    void epubFootnoteRefCarriesNoterefTypeAndNoteLinksBack() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        EpubWriter w = new EpubWriter(out, Pictures.COMPACT);
        write(w);
        w.close();
        Map<String, String> parts = epubParts(out.toByteArray());
        String chapter = parts.values().stream().filter(s -> s.contains("FD390NOTEONE")).findFirst().orElseThrow();
        String notes = parts.get("OEBPS/text/notes.xhtml");
        assertTrue(chapter.contains("epub:type=\"noteref\""), chapter);
        assertTrue(chapter.contains("href=\"notes.xhtml#fn-1\""), chapter);
        assertTrue(chapter.contains("id=\"fnref-1\""), chapter);
        assertTrue(notes.contains("epub:type=\"footnote\""), notes);
        assertTrue(notes.contains("FD390NOTETEXT alpha note."), notes);
        assertTrue(notes.contains("epub:type=\"backlink\""), notes);
        assertTrue(notes.contains("href=\"ch1.xhtml#fnref-1\""), notes);
    }

    @Test
    void azw3KeepsNoteTokensAsPlainTypeAndLinksBothWays() throws IOException {
        Path azw3 = dir.resolve("noted.azw3");
        try (OutputStream os = Files.newOutputStream(azw3); Azw3Writer w = new Azw3Writer(os, Pictures.COMPACT)) {
            write(w);
        }
        String text = azw3Text(Files.readAllBytes(azw3));
        assertTrue(text.contains("FD390NOTEONE"), text);
        assertTrue(text.contains("FD390NOTETEXT alpha note."), text);
        assertTrue(text.contains("type=\"noteref\""), text);
        assertTrue(text.contains("type=\"footnote\""), text);
        assertTrue(text.contains("type=\"backlink\""), text);
        assertTrue(text.contains("kindle:pos:"), text);
        assertFalse(text.contains("epub:type"), text);
    }

    @Test
    void htmlFootnoteNoteLinksBackWithoutEpubTypes() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (HtmlWriter w = new HtmlWriter(out, Pictures.COMPACT)) {
            StyleSheet styles = new StyleSheet(TEXT);
            w.begin(styles, null);
            w.block(noted("Body text FD390NOTEONE", 1));
            w.footnote(1, List.of(note("FD390NOTETEXT alpha note.")));
            Section s = new Section();
            s.pageWidth = 595;
            s.pageHeight = 842;
            s.marginLeft = 60;
            s.marginBottom = 72;
            s.marginTop = 72;
            s.marginRight = 60;
            s.columns.add(new float[] {475f, 15});
            w.finish(s, null, new Numbering(), styles, "t", null);
        }
        String html = out.toString(StandardCharsets.UTF_8);
        assertTrue(html.contains("href=\"#fn-1\""), html);
        assertTrue(html.contains("FD390NOTETEXT alpha note."), html);
        assertTrue(html.contains("href=\"#fnref-1\""), html);
        assertFalse(html.contains("epub:type"), html);
    }

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xFF) << 8 | (b[i + 1] & 0xFF);
    }

    private static long u32(byte[] b, int i) {
        return (long) (b[i] & 0xFF) << 24 | (b[i + 1] & 0xFF) << 16 | (b[i + 2] & 0xFF) << 8 | (b[i + 3] & 0xFF);
    }

    private static String azw3Text(byte[] book) {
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
            byte[] buf = new byte[1 << 16];
            int o = 0;
            int at = 0;
            while (at < end) {
                int c = r[at++] & 0xFF;
                if (c >= 1 && c <= 8) {
                    System.arraycopy(r, at, buf, o, c);
                    at += c;
                    o += c;
                } else if (c < 0x80) {
                    buf[o++] = (byte) c;
                } else if (c < 0xC0) {
                    int m = c << 8 | (r[at++] & 0xFF);
                    int distance = (m >> 3) & 0x7FF;
                    for (int k = 0; k < (m & 7) + 3; k++, o++) {
                        buf[o] = buf[o - distance];
                    }
                } else {
                    buf[o++] = ' ';
                    buf[o++] = (byte) (c ^ 0x80);
                }
            }
            all.write(buf, 0, o);
        }
        return all.toString(StandardCharsets.UTF_8);
    }
}
