package stirling.software.officeconvert.sink;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.html.Azw3Writer;
import stirling.software.officeconvert.html.EpubWriter;
import stirling.software.officeconvert.markdown.MarkdownWriter;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.Picture;
import stirling.software.officeconvert.model.StyleSheet;

class MediaStoreTest {

    private static final byte[] SVG = ("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 400 200\">"
            + "<rect x=\"0\" y=\"0\" width=\"400\" height=\"200\" fill=\"#ff0000\"/>"
            + "<text x=\"20\" y=\"100\" font-size=\"28\">SVGEXTLABEL</text></svg>")
            .getBytes(StandardCharsets.UTF_8);

    @Test
    void svgKeepsItsContentTypeAndBytes() throws IOException {
        try (MediaStore store = new MediaStore()) {
            Picture.MediaRef ref = store.add(SVG, "svg", 400, 200, "diagram");
            assertEquals("image1.svg", ref.name());
            assertEquals("image/svg+xml", ref.contentType());
            assertArrayEquals(SVG, store.bytes(ref));
        }
    }

    @Test
    void gifAndJpegExtensionsKeepTheirContentTypes() throws IOException {
        try (MediaStore store = new MediaStore()) {
            assertEquals("image/gif", store.add(new byte[] {1}, "gif", 1, 1, "g").contentType());
            assertEquals("image/jpeg", store.add(new byte[] {1}, "jpg", 1, 1, "j1").contentType());
            assertEquals("image/jpeg", store.add(new byte[] {1}, "jpeg", 1, 1, "j2").contentType());
            assertEquals("image/png", store.add(new byte[] {1}, "png", 1, 1, "p").contentType());
            assertEquals("image/png", store.add(new byte[] {1}, "webp", 1, 1, "w").contentType(),
                    "an unknown extension still falls back to PNG");
        }
    }

    @Test
    void epubStoresAnSvgPictureAsSvg() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        StyleSheet styles = new StyleSheet(SampleDocument.BODY);
        try (EpubWriter w = new EpubWriter(out, Pictures.COMPACT)) {
            w.begin(styles, null);
            Picture.MediaRef ref = w.media(SVG, "svg", 400, 200, "diagram");
            Paragraph p = SampleDocument.paragraph("Before the diagram.");
            p.inlines.add(new Inline.Image(new Picture(ref, 100, 50)));
            w.block(p);
            w.finish(SampleDocument.section(1), null, new Numbering(), styles, "t", "a");
        }
        List<String> names = new ArrayList<>();
        byte[] svg = null;
        String opf = null;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()),
                StandardCharsets.UTF_8)) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                names.add(e.getName());
                if (e.getName().endsWith(".svg")) {
                    svg = zip.readAllBytes();
                } else if (e.getName().endsWith(".opf")) {
                    opf = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                } else {
                    zip.readAllBytes();
                }
            }
        }
        assertArrayEquals(SVG, svg, "the SVG bytes are stored unaltered: " + names);
        assertTrue(opf != null && opf.contains("href=\"images/p1.svg\" media-type=\"image/svg+xml\""),
                opf);
    }

    @Test
    void azw3CarriesAnSvgPictureAsAnSvgFlow() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        StyleSheet styles = new StyleSheet(SampleDocument.BODY);
        try (Azw3Writer w = new Azw3Writer(out, Pictures.COMPACT)) {
            w.begin(styles, null);
            Picture.MediaRef ref = w.media(SVG, "svg", 400, 200, "diagram");
            Paragraph p = SampleDocument.paragraph("Before the diagram.");
            p.inlines.add(new Inline.Image(new Picture(ref, 100, 50)));
            w.block(p);
            w.finish(SampleDocument.section(1), null, new Numbering(), styles, "t", "a");
        }
        String text = mobiText(out.toByteArray());
        assertTrue(text.contains("?mime=image/svg+xml"), text);
        assertTrue(text.contains("SVGEXTLABEL"), text);
    }

    @Test
    void markdownPackageNamesAnSvgPictureSvg() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        StyleSheet styles = new StyleSheet(SampleDocument.BODY);
        try (MarkdownWriter w = new MarkdownWriter(out, Pictures.COMPACT, MarkdownWriter.Layout.PACKAGE)) {
            w.begin(styles, null);
            Picture.MediaRef ref = w.media(SVG, "svg", 400, 200, "diagram");
            Paragraph p = SampleDocument.paragraph("Before the diagram.");
            p.inlines.add(new Inline.Image(new Picture(ref, 100, 50)));
            w.block(p);
            w.finish(SampleDocument.section(1), null, new Numbering(), styles, "t", "a");
        }
        byte[] svg = null;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()),
                StandardCharsets.UTF_8)) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                if (e.getName().endsWith(".svg")) {
                    svg = zip.readAllBytes();
                } else {
                    zip.readAllBytes();
                }
            }
        }
        assertArrayEquals(SVG, svg);
    }

    // PalmDoc text records of a BOOKMOBI file, TBS trailers stripped (the fd347 reader)
    private static String mobiText(byte[] data) {
        int records = ((data[76] & 0xFF) << 8) | data[77] & 0xFF;
        List<byte[]> recs = new ArrayList<>();
        for (int i = 0; i < records; i++) {
            int at = 78 + 8 * i;
            int from = u32(data, at);
            int to = i + 1 < records ? u32(data, 78 + 8 * (i + 1)) : data.length;
            recs.add(java.util.Arrays.copyOfRange(data, from, to));
        }
        byte[] r0 = recs.getFirst();
        int textRecords = ((r0[8] & 0xFF) << 8) | r0[9] & 0xFF;
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (int i = 1; i <= textRecords && i < recs.size(); i++) {
            byte[] r = recs.get(i);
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
            if (end <= 0) {
                continue;
            }
            end -= (r[end - 1] & 3) + 1;
            if (end > 0) {
                all.writeBytes(palmDoc(r, end));
            }
        }
        return all.toString(StandardCharsets.UTF_8);
    }

    private static int u32(byte[] b, int at) {
        return ((b[at] & 0xFF) << 24) | ((b[at + 1] & 0xFF) << 16) | ((b[at + 2] & 0xFF) << 8) | b[at + 3] & 0xFF;
    }

    private static byte[] palmDoc(byte[] in, int end) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] back = new byte[Math.max(end * 4, 8192) + 4096];
        int o = 0;
        int i = 0;
        while (i < end) {
            int c = in[i++] & 0xFF;
            if (c >= 1 && c <= 8) {
                for (int k = 0; k < c && i < end; k++) {
                    back[o++] = in[i++];
                }
            } else if (c < 0x80) {
                back[o++] = (byte) c;
            } else if (c < 0xC0) {
                int m = (c << 8) | (in[i++] & 0xFF);
                int distance = (m >> 3) & 0x7FF;
                for (int k = 0; k < (m & 7) + 3; k++) {
                    back[o] = back[o - distance];
                    o++;
                }
            } else {
                back[o++] = ' ';
                back[o++] = (byte) (c ^ 0x80);
            }
        }
        out.write(back, 0, o);
        return out.toByteArray();
    }
}
