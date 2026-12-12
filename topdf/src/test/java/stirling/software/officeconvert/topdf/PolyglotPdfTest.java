package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.UnsupportedFormatException;
import stirling.software.officeconvert.topdf.testing.Fixtures;

/** A file that is readable both as a PDF and as a ZIP/HTML office document must not be
 * silently converted through its office view: converted as the other format, its PDF
 * view is invisible to the caller. */
class PolyglotPdfTest {

    @TempDir
    Path dir;

    /** A docx whose first (stored) entry begins with a PDF header, inside the first 1024 bytes. */
    private static byte[] zipFirstDocxWithPdfHeader() throws IOException {
        byte[] hidden = "%PDF-1.4\n% a PDF header stored in a zip entry\n".getBytes(StandardCharsets.ISO_8859_1);
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream(); ZipOutputStream out = new ZipOutputStream(bytes)) {
            ZipEntry first = new ZipEntry("docProps/hidden.txt");
            first.setMethod(ZipEntry.STORED);
            first.setSize(hidden.length);
            first.setCompressedSize(hidden.length);
            CRC32 crc = new CRC32();
            crc.update(hidden);
            first.setCrc(crc.getValue());
            out.putNextEntry(first);
            out.write(hidden);
            out.closeEntry();
            entry(out, "[Content_Types].xml",
                    "<?xml version=\"1.0\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                            + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-"
                            + "officedocument.wordprocessingml.document.main+xml\"/></Types>");
            entry(out, "word/document.xml",
                    "<?xml version=\"1.0\"?><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                            + "<w:body><w:p><w:r><w:t>ZIPVIEW-MARKER</w:t></w:r></w:p></w:body></w:document>");
            entry(out, "_rels/.rels",
                    "<?xml version=\"1.0\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                            + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/"
                            + "officeDocument\" Target=\"word/document.xml\"/></Relationships>");
            out.finish();
            return bytes.toByteArray();
        }
    }

    private static void entry(ZipOutputStream out, String name, String text) throws IOException {
        out.putNextEntry(new ZipEntry(name));
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
    }

    private static int indexOf(byte[] data, String needle) {
        byte[] n = needle.getBytes(StandardCharsets.ISO_8859_1);
        outer: for (int i = 0; i + n.length <= data.length; i++) {
            for (int j = 0; j < n.length; j++) {
                if (data[i + j] != n[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    @Test
    void aZipFirstDocxWithAPdfHeaderInItsFirstEntryIsRefusedAsAPolyglot() throws IOException {
        byte[] data = zipFirstDocxWithPdfHeader();
        assertEquals('P', data[0]);
        assertEquals('K', data[1]);
        int pdf = indexOf(data, "%PDF-1.");
        assertTrue(pdf > 0 && pdf < 1024, "pdf header at " + pdf);
        Path in = Files.write(dir.resolve("polyglot.docx"), data);
        Path out = dir.resolve("polyglot.pdf");
        UnsupportedFormatException e = assertThrows(UnsupportedFormatException.class,
                () -> OfficeToPdf.convert(in, out));
        assertTrue(e.getMessage().contains("PDF"), e.getMessage());
        assertFalse(Files.exists(out));
        assertThrows(UnsupportedFormatException.class, () -> OfficeToPdf.memoryEstimate(in));
    }

    @Test
    void aPdfFirstHtmlFileIsRefusedAsAPolyglot() throws IOException {
        Path in = Files.writeString(dir.resolve("polyglot.html"),
                "%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n",
                StandardCharsets.ISO_8859_1);
        Path out = dir.resolve("polyglot.pdf");
        UnsupportedFormatException e = assertThrows(UnsupportedFormatException.class,
                () -> OfficeToPdf.convert(in, out));
        assertTrue(e.getMessage().contains("PDF"), e.getMessage());
        assertFalse(Files.exists(out));
    }

    @Test
    void anHtmlFirstFileWithAPdfHeaderIsRefusedAsAPolyglot() throws IOException {
        Path in = Files.writeString(dir.resolve("polyglot.html"),
                "<html><body><h1>HTMLVIEW-MARKER</h1><!--\n%PDF-1.4\n1 0 obj<<>>endobj trailer<</Root 1 0 R>>\n--></body></html>",
                StandardCharsets.ISO_8859_1);
        Path out = dir.resolve("polyglot.pdf");
        UnsupportedFormatException e = assertThrows(UnsupportedFormatException.class,
                () -> OfficeToPdf.convert(in, out));
        assertTrue(e.getMessage().contains("PDF"), e.getMessage());
        assertFalse(Files.exists(out));
    }

    @Test
    void honestOfficeAndHtmlFilesStillConvert() throws IOException {
        Path docx = Files.write(dir.resolve("honest.docx"), Fixtures.docx("Hello polyglot guard"));
        Path docxOut = dir.resolve("honest-docx.pdf");
        OfficeToPdf.convert(docx, docxOut);
        assertTrue(Files.exists(docxOut) && Files.size(docxOut) > 0);
        assertTrue(new String(Files.readAllBytes(docxOut), 0, 5, StandardCharsets.ISO_8859_1).startsWith("%PDF-"));

        Path html = Files.writeString(dir.resolve("honest.html"),
                "<html><body><h1>Hello</h1><p>An innocent page.</p></body></html>", StandardCharsets.UTF_8);
        Path htmlOut = dir.resolve("honest-html.pdf");
        OfficeToPdf.convert(html, htmlOut);
        assertTrue(Files.exists(htmlOut) && Files.size(htmlOut) > 0);
    }
}
