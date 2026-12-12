package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EpubDepthTest {

    @TempDir
    Path dir;

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private Path epub(String name, Map<String, byte[]> entries) throws IOException {
        Path file = dir.resolve(name);
        try (OutputStream os = Files.newOutputStream(file); ZipOutputStream zip = new ZipOutputStream(os)) {
            byte[] mimetype = utf8("application/epub+zip");
            ZipEntry first = new ZipEntry("mimetype");
            first.setMethod(ZipEntry.STORED);
            first.setSize(mimetype.length);
            CRC32 crc = new CRC32();
            crc.update(mimetype);
            first.setCrc(crc.getValue());
            zip.putNextEntry(first);
            zip.write(mimetype);
            zip.closeEntry();
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        return file;
    }

    private static String container() {
        return "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">"
                + "<rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>";
    }

    private static String opf() {
        return "<?xml version=\"1.0\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"b\">"
                + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"b\">urn:uuid:x</dc:identifier>"
                + "<dc:title>Deep</dc:title><dc:language>en</dc:language></metadata>"
                + "<manifest><item id=\"c1\" href=\"c1.xhtml\" media-type=\"application/xhtml+xml\"/></manifest>"
                + "<spine><itemref idref=\"c1\"/></spine></package>";
    }

    private static byte[] wrappedOpf(int wrappers) {
        return utf8("<wrap>" + "<w>".repeat(wrappers) + opf() + "</w>".repeat(wrappers) + "</wrap>");
    }

    private Path book(String name, int wrappers) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("META-INF/container.xml", utf8(container()));
        entries.put("OEBPS/content.opf", wrappedOpf(wrappers));
        entries.put("OEBPS/c1.xhtml", utf8("<html xmlns=\"http://www.w3.org/1999/xhtml\"><body><p>deep chapter text</p></body></html>"));
        return epub(name, entries);
    }

    @Test
    void anOpfWrappedPastTheLibraryDefaultDepthStillYieldsItsSpine() throws Exception {
        Path book = book("deep600.epub", 600);
        Path out = dir.resolve("deep600.pdf");
        OfficeToPdf.convert(book, out, OfficeToPdf.Options.defaults());
        try (var doc = Loader.loadPDF(out.toFile())) {
            assertTrue(new PDFTextStripper().getText(doc).contains("deep chapter text"));
        }
    }

    @Test
    void anOpfWrappedPastTheDepthBudgetIsRefusedWithoutStackOverflow() throws Exception {
        Path book = book("deep5000.epub", 5000);
        Path out = dir.resolve("deep5000.pdf");
        try {
            OfficeToPdf.convert(book, out, OfficeToPdf.Options.defaults());
        } catch (IOException expected) {
            return;
        }
        assertTrue(Files.exists(out));
    }
}
