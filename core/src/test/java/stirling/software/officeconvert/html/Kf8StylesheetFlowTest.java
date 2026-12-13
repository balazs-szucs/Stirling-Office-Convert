package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Stylesheets reach the Kindle as kindle:flow entries, whatever shape the EPUB link takes. */
class Kf8StylesheetFlowTest {

    @TempDir
    Path dir;

    @Test
    void standardShapeLinksAndImportsBecomeFlows() throws Exception {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("OEBPS/content.opf", opf(
                "<item id=\"css1\" href=\"css/main.css\" media-type=\"text/css\"/>\n"
                        + "<item id=\"css2\" href=\"css/second.css\" media-type=\"text/css\"/>\n"
                        + "<item id=\"ch1\" href=\"Text/ch1.xhtml\" media-type=\"application/xhtml+xml\"/>\n"
                        + "<item id=\"ch2\" href=\"Text/ch2.xhtml\" media-type=\"application/xhtml+xml\"/>",
                "<itemref idref=\"ch1\"/><itemref idref=\"ch2\"/>"));
        files.put("OEBPS/Text/ch1.xhtml", chapter(
                "<link href=\"../css/main.css\" rel=\"stylesheet\">", "First"));
        files.put("OEBPS/Text/ch2.xhtml", chapter(
                "<link href='../css/main.css' rel='stylesheet' type='text/css'/>", "Second"));
        files.put("OEBPS/css/main.css", "@import url(\"second.css\");\n.from-main { color: #b00000; }\n");
        files.put("OEBPS/css/second.css", ".from-second { font-weight: bold; }\n");
        String text = textOf(files);
        assertTrue(text.contains("href=\"kindle:flow:0001?mime=text/css\""), text);
        assertTrue(text.contains("href='kindle:flow:0001?mime=text/css'"), text);
        assertTrue(text.contains(".from-main { color: #b00000; }"), text);
        assertTrue(text.contains(".from-second { font-weight: bold; }"), text);
        assertFalse(text.contains("../css/main.css"), text);
        assertFalse(text.contains("@import"), text);
    }

    @Test
    void socShapeBookCssStaysFlowOne() throws Exception {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("OEBPS/content.opf", opf(
                "<item id=\"css\" href=\"styles/book.css\" media-type=\"text/css\"/>\n"
                        + "<item id=\"ch1\" href=\"Text/ch1.xhtml\" media-type=\"application/xhtml+xml\"/>",
                "<itemref idref=\"ch1\"/>"));
        files.put("OEBPS/Text/ch1.xhtml", chapter(
                "<link rel=\"stylesheet\" type=\"text/css\" href=\"../styles/book.css\"/>", "First"));
        files.put("OEBPS/styles/book.css", ".legacy { color: #007000; }\n");
        String text = textOf(files);
        assertTrue(text.contains(
                "<link rel=\"stylesheet\" type=\"text/css\" href=\"kindle:flow:0001?mime=text/css\"/>"), text);
        assertTrue(text.contains(".legacy { color: #007000; }"), text);
    }

    @Test
    void missingSheetLinkIsLeftAlone() throws Exception {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("OEBPS/content.opf", opf(
                "<item id=\"ch1\" href=\"Text/ch1.xhtml\" media-type=\"application/xhtml+xml\"/>",
                "<itemref idref=\"ch1\"/>"));
        files.put("OEBPS/Text/ch1.xhtml", chapter(
                "<link href=\"../css/gone.css\" rel=\"stylesheet\"/>", "First"));
        String text = textOf(files);
        assertTrue(text.contains("href=\"../css/gone.css\""), text);
        assertFalse(text.contains("kindle:flow:"), text);
    }

    private String textOf(Map<String, String> files) throws Exception {
        Path epub = dir.resolve("book.epub");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(epub))) {
            for (Map.Entry<String, String> e : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        Path azw3 = dir.resolve("book.azw3");
        try (OutputStream out = Files.newOutputStream(azw3)) {
            Kf8Writer.write(epub, out);
        }
        return decompressed(Files.readAllBytes(azw3));
    }

    private static String opf(String manifest, String spine) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\"><metadata "
                + "xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"id\">urn:uuid:x</dc:identifier>"
                + "<dc:title>Flow Test</dc:title><dc:language>en</dc:language></metadata><manifest>"
                + manifest + "</manifest><spine>" + spine + "</spine></package>";
    }

    private static String chapter(String link, String marker) {
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<html xmlns=\"http://www.w3.org/1999/xhtml\"><head>"
                + "<meta charset=\"utf-8\"/><title>c</title>" + link + "</head><body><p>Words "
                + marker + " here.</p></body></html>";
    }

    /** Expands the PalmDoc text records of a book written by Kf8Writer. */
    private static String decompressed(byte[] book) {
        int records = ((book[76] & 0xFF) << 8) | book[77] & 0xFF;
        int[] offsets = new int[records + 1];
        for (int i = 0; i < records; i++) {
            int at = 78 + 8 * i;
            offsets[i] = (book[at] & 0xFF) << 24 | (book[at + 1] & 0xFF) << 16
                    | (book[at + 2] & 0xFF) << 8 | book[at + 3] & 0xFF;
        }
        offsets[records] = book.length;
        int zero = offsets[0];
        int textRecords = (book[zero + 8] & 0xFF) << 8 | book[zero + 9] & 0xFF;
        StringBuilder out = new StringBuilder();
        for (int r = 1; r <= textRecords; r++) {
            byte[] record = java.util.Arrays.copyOfRange(book, offsets[r], offsets[r + 1]);
            int end = record.length - ((record[record.length - 1] & 0x80) != 0 ? record[record.length - 1] & 0x7F : 0);
            int extra = record[end - 1] & 0xFF;
            out.append(expand(record, 0, end - 1 - extra));
            out.append(new String(record, end - 1 - extra, extra, StandardCharsets.UTF_8));
        }
        return out.toString();
    }

    private static String expand(byte[] in, int from, int to) {
        byte[] out = new byte[1 << 16];
        int o = 0;
        int i = from;
        while (i < to) {
            int c = in[i++] & 0xFF;
            if (c >= 1 && c <= 8) {
                System.arraycopy(in, i, out, o, c);
                i += c;
                o += c;
            } else if (c < 0x80) {
                out[o++] = (byte) c;
            } else if (c < 0xC0) {
                int m = c << 8 | in[i++] & 0xFF;
                int distance = (m >> 3) & 0x7FF;
                for (int k = 0; k < (m & 7) + 3; k++, o++) {
                    out[o] = out[o - distance];
                }
            } else {
                out[o++] = ' ';
                out[o++] = (byte) (c ^ 0x80);
            }
        }
        return new String(out, 0, o, StandardCharsets.UTF_8);
    }
}
