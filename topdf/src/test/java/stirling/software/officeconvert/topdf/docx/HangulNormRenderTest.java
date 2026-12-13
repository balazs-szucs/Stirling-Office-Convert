package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.font.Clusters;
import stirling.software.officeconvert.topdf.font.FontLibrary;

class HangulNormRenderTest {

    @TempDir Path dir;

    private static final String NFC = "\uC11C\uC6B8 \uD55C\uAD6D \uD55C\uAE00 \uC0AC\uB791\uD569\uB2C8\uB2E4";

    @BeforeAll
    static void koreanFontPresent() {
        assumeTrue(FontLibrary.system().fallback(0xAC00, false, false) != null, "no Hangul font here");
    }

    private static String nfd(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD);
    }

    private static String textOf(Path pdf) throws IOException {
        try (PDDocument d = Loader.loadPDF(Files.readAllBytes(pdf))) {
            return new PDFTextStripper().getText(d);
        }
    }

    private Path convert(String name, Path in) throws IOException {
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        return out;
    }

    private static void assertComposed(String label, String text) {
        assertTrue(text.contains(NFC), label + " keeps NFC line: " + text);
        assertTrue(text.contains("\uAC00\uB098\uB2E4"), label + " composes LV jamo: " + text);
        assertFalse(text.contains(nfd("\uC11C\uC6B8")), label + " still carries NFD jamo: " + text);
    }

    @Test
    void docxNfdJamoRendersWithSyllableText() throws Exception {
        String mixed = "\uC11C" + nfd("\uC6B8");
        String body = DocxDoc.p(NFC) + DocxDoc.p(nfd(NFC)) + DocxDoc.p(nfd("\uAC00\uB098\uB2E4")) + DocxDoc.p(mixed);
        Path in = Files.write(dir.resolve("hangul.docx"), new DocxDoc().body(body).bytes());
        String text = textOf(convert("hangul-docx", in));
        assertComposed("docx", text);
        assertTrue(text.contains("\uC11C\uC6B8\n") || text.contains("\uC11C\uC6B8\r\n"), "mixed run composes: " + text);
    }

    @Test
    void htmlNfdJamoRendersWithSyllableText() throws Exception {
        String mixed = "\uC11C" + nfd("\uC6B8");
        String html = "<html><body><p>" + NFC + "</p><p>" + nfd(NFC) + "</p><p>" + nfd("\uAC00\uB098\uB2E4")
                + "</p><p>" + mixed + "</p></body></html>";
        Path in = Files.write(dir.resolve("hangul.html"), html.getBytes(StandardCharsets.UTF_8));
        assertComposed("html", textOf(convert("hangul-html", in)));
    }

    @Test
    void epubNfdJamoRendersWithSyllableText() throws Exception {
        String mixed = "\uC11C" + nfd("\uC6B8");
        String chapter = "<?xml version='1.0' encoding='utf-8'?>\n<html xmlns=\"http://www.w3.org/1999/xhtml\">"
                + "<head><title>t</title></head><body><p>" + NFC + "</p><p>" + nfd(NFC) + "</p><p>"
                + nfd("\uAC00\uB098\uB2E4") + "</p><p>" + mixed + "</p></body></html>";
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("META-INF/container.xml", utf8("<?xml version=\"1.0\"?><container version=\"1.0\" "
                + "xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles>"
                + "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>"
                + "</rootfiles></container>"));
        entries.put("OEBPS/content.opf", utf8("<?xml version=\"1.0\"?><package xmlns=\"http://www.idpf.org/2007/opf\" "
                + "version=\"3.0\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>T</dc:title>"
                + "<dc:identifier id=\"id\">x</dc:identifier><dc:language>ko</dc:language></metadata><manifest>"
                + "<item id=\"c1\" href=\"c1.xhtml\" media-type=\"application/xhtml+xml\"/></manifest>"
                + "<spine><itemref idref=\"c1\"/></spine></package>"));
        entries.put("OEBPS/c1.xhtml", utf8(chapter));
        Path in = epub(entries);
        assertComposed("epub", textOf(convert("hangul-epub", in)));
    }

    @Test
    void jamoOfOneSyllableAreNeverABreak() {
        String jamo = "\u1100\u1161\u11A8\u1102\u1161";
        assertTrue(Clusters.joined(jamo, 1), "vowel after initial");
        assertTrue(Clusters.joined(jamo, 2), "final after vowel");
        assertFalse(Clusters.joined(jamo, 3), "next initial may break");
        assertTrue(Clusters.joined("\uAC00\u11A8", 1), "final after LV syllable");
        assertFalse(Clusters.joined("\uAC01\u1100", 1), "initial after LVT syllable may break");
    }

    private Path epub(Map<String, byte[]> entries) throws IOException {
        Path file = dir.resolve("hangul.epub");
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

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
