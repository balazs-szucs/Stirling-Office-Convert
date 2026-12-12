package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EpubTableCaptionTest {

    @TempDir
    Path dir;

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static String chapter(String body) {
        return "<?xml version='1.0' encoding='utf-8'?>\n<!DOCTYPE html>\n"
                + "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>t</title></head><body>"
                + body + "</body></html>";
    }

    private Path epub(String name, String body) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("META-INF/container.xml", utf8("<?xml version=\"1.0\"?><container version=\"1.0\" "
                + "xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles>"
                + "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>"
                + "</rootfiles></container>"));
        entries.put("OEBPS/content.opf", utf8("<?xml version=\"1.0\"?><package "
                + "xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\"><metadata "
                + "xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>Caption Book</dc:title>"
                + "</metadata><manifest>"
                + "<item id=\"c1\" href=\"text/one.xhtml\" media-type=\"application/xhtml+xml\"/>"
                + "</manifest><spine><itemref idref=\"c1\"/></spine></package>"));
        entries.put("OEBPS/text/one.xhtml", utf8(chapter(body)));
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

    private String convert(String name, String body) throws IOException {
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(epub(name + ".epub", body), out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            return new PDFTextStripper().getText(doc);
        }
    }

    @Test
    void assembledBookKeepsTheCaption() throws IOException {
        String body = "<table><caption>Table 1 - apples</caption>"
                + "<tr><td>cellone</td><td>celltwo</td></tr></table>";
        try (HtmlPackage pkg = HtmlPackage.open(epub("assembled.epub", body))) {
            String html = EpubBook.read(pkg).html();
            assertTrue(html.contains("Table 1 - apples"), html);
            assertTrue(html.contains("<caption>Table 1 - apples</caption>"), html);
        }
    }

    @Test
    void captionReadsAboveAndBelowItsTable() throws IOException {
        String top = convert("top", "<table><caption>Table 1 - apples</caption>"
                + "<tr><td>cellone</td><td>celltwo</td></tr></table>");
        assertTrue(top.contains("Table 1 - apples"), top);
        assertTrue(top.indexOf("Table 1 - apples") < top.indexOf("cellone"), top);

        String bottom = convert("bottom", "<table><caption style=\"caption-side:bottom\">Table 2 - pears</caption>"
                + "<tr><td>cellthree</td></tr></table><p>afterwards</p>");
        assertTrue(bottom.contains("Table 2 - pears"), bottom);
        assertTrue(bottom.indexOf("cellthree") < bottom.indexOf("Table 2 - pears"), bottom);
        assertTrue(bottom.indexOf("Table 2 - pears") < bottom.indexOf("afterwards"), bottom);
    }

    @Test
    void aCaptionAboveATableWithABreakBeforeStartsTheNewPageWithTheTable() throws IOException {
        Path in = epub("breakbefore.epub", "<p>BEFOREPARA</p>"
                + "<table style=\"border:1px solid #000;break-before:page\"><caption>TableBreakCap</caption>"
                + "<tr><td>cellbreak</td></tr></table>");
        Path out = dir.resolve("breakbefore.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertTrue(doc.getNumberOfPages() >= 2, "pages=" + doc.getNumberOfPages());
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setStartPage(1);
            stripper.setEndPage(1);
            String first = stripper.getText(doc);
            assertTrue(first.contains("BEFOREPARA"), first);
            assertTrue(!first.contains("TableBreakCap") && !first.contains("cellbreak"), first);
            stripper.setStartPage(2);
            stripper.setEndPage(2);
            String second = stripper.getText(doc);
            assertTrue(second.contains("TableBreakCap"), second);
            assertTrue(second.contains("cellbreak"), second);
            assertTrue(second.indexOf("TableBreakCap") < second.indexOf("cellbreak"), second);
        }
    }

    @Test
    void onlyTheFirstCaptionShows() throws IOException {
        String text = convert("first", "<table><caption>firstcap</caption><caption>secondcap</caption>"
                + "<tr><td>xcell</td></tr></table>");
        assertTrue(text.contains("firstcap"), text);
        assertTrue(!text.contains("secondcap"), text);
    }
}
