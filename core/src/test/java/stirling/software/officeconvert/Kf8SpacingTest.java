package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Kf8SpacingTest {

    private static final Pattern SPACING = Pattern.compile("letter-spacing:(-?[0-9]+(?:\\.[0-9]+)?)pt");

    @TempDir Path dir;

    @Test
    void trackedTextReachesTheEpubAsLetterSpacing() throws IOException {
        Path pdf = dir.resolve("tracked.pdf");
        writePdf(pdf);
        Path epub = dir.resolve("tracked.epub");
        OfficeConvert.convert(pdf, epub);
        Map<String, String> parts = new TreeMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(epub)))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) {
                parts.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        String book = String.join("\n", parts.values());
        List<Float> values = spacings(book);
        assertFalse(values.isEmpty(), "tracked text keeps letter-spacing in the EPUB: " + book);
        assertTrue(values.stream().mapToDouble(Float::doubleValue).max().orElse(0) >= 2,
                "the 3pt-tracked heading is loosened by about 3pt: " + values);
        assertTrue(values.stream().mapToDouble(Float::doubleValue).min().orElse(0) <= -0.8,
                "the -1pt-tight line is tightened by about 1pt: " + values);
        String normal = paragraphContaining(book, "Normal body text follows here now");
        assertFalse(normal.contains("letter-spacing"), "untracked text stays untracked: " + normal);
    }

    @Test
    void trackedTextReachesTheAzw3Text() throws IOException {
        Path pdf = dir.resolve("tracked-azw3.pdf");
        writePdf(pdf);
        assertTrue(spacings(azw3Text(pdf)).stream().mapToDouble(Float::doubleValue).max().orElse(0) >= 2,
                "the KF8 text carries the tracked heading's letter-spacing");
    }

    @Test
    void theSynthTrioKeepsItsTracking() throws IOException {
        Path pdf = dir.resolve("kf8-spacing.pdf");
        try (InputStream in = getClass().getResourceAsStream("/synth/kf8-spacing/kf8-spacing.pdf")) {
            assertNotNull(in, "the synth trio PDF is on the test classpath");
            Files.copy(in, pdf);
        }
        String text = azw3Text(pdf);
        assertTrue(text.contains("Tracked Heading"), text);
        assertTrue(spacings(text).stream().mapToDouble(Float::doubleValue).max().orElse(0) >= 2, text);
        assertTrue(spacings(text).stream().mapToDouble(Float::doubleValue).min().orElse(0) <= -0.8, text);
    }

    private static String paragraphContaining(String html, String text) {
        int at = html.indexOf(text);
        int open = html.lastIndexOf('<', at);
        int close = html.indexOf("</p>", at);
        return html.substring(open, close < 0 ? at : close);
    }

    private static List<Float> spacings(String s) {
        List<Float> out = new ArrayList<>();
        Matcher m = SPACING.matcher(s);
        while (m.find()) {
            out.add(Float.parseFloat(m.group(1)));
        }
        return out;
    }

    private String azw3Text(Path pdf) throws IOException {
        Path azw3 = dir.resolve("tracked.azw3");
        OfficeConvert.convert(pdf, azw3);
        byte[] book = Files.readAllBytes(azw3);
        int n = u16(book, 76);
        List<byte[]> records = new ArrayList<>();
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
            all.writeBytes(palmDoc(r, end));
        }
        return all.toString(StandardCharsets.UTF_8);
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

    static void writePdf(Path pdf) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD));
            resources.put(COSName.getPDFName("F2"), new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN));
            page.setResources(resources);
            PDStream stream = new PDStream(doc);
            try (OutputStream out = stream.createOutputStream()) {
                out.write(content().getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            doc.getDocumentInformation().setTitle("KF8 Letter Spacing");
            doc.save(pdf.toFile());
        }
    }

    static String content() {
        return "BT /F1 24 Tf 3 Tc 72 700 Td (Tracked Heading) Tj ET "
                + "BT /F2 12 Tf 2 Tc 72 640 Td (Tracking widens every glyph advance here) Tj ET "
                + "BT /F2 12 Tf 2 Tc 72 622 Td (A second tracked line follows the first) Tj ET "
                + "BT /F2 12 Tf 2 Tc 72 604 Td (And a third tracked line closes the set) Tj ET "
                + "BT /F2 12 Tf 0 Tc 72 570 Td (Normal body text follows here now) Tj ET "
                + "BT /F2 12 Tf 0 Tc 72 552 Td (A second normal line of body text) Tj ET "
                + "BT /F2 12 Tf -1 Tc 72 518 Td (Tight tracking pulls glyphs together) Tj ET";
    }
}
