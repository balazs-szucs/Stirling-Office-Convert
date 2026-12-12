package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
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

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A short spine document that ends in a footnotes section is still a chapter when the part
 * before the notes has a heading, a table or a picture: it starts on its own page like any
 * other chapter instead of flowing on from the previous one. A document that is notes
 * through and through keeps flowing on, as before.
 */
class EpubBriefNotesTest {

    @TempDir
    Path dir;

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] png() throws IOException {
        BufferedImage img = new BufferedImage(60, 80, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.BLUE);
        g.fillRect(0, 0, 60, 80);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private Path epub(String name, String secondBody) throws IOException {
        Map<String, byte[]> e = new LinkedHashMap<>();
        e.put("META-INF/container.xml", utf8("<?xml version=\"1.0\"?><container version=\"1.0\" "
                + "xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles>"
                + "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>"
                + "</rootfiles></container>"));
        e.put("OEBPS/content.opf", utf8("<?xml version=\"1.0\"?><package xmlns=\"http://www.idpf.org/2007/opf\" "
                + "version=\"3.0\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                + "<dc:title>Brief Notes Book</dc:title><dc:creator>A. Writer</dc:creator></metadata><manifest>"
                + "<item id=\"c1\" href=\"one.xhtml\" media-type=\"application/xhtml+xml\"/>"
                + "<item id=\"c2\" href=\"two.xhtml\" media-type=\"application/xhtml+xml\"/>"
                + "<item id=\"fig\" href=\"figure.png\" media-type=\"image/png\"/>"
                + "</manifest><spine><itemref idref=\"c1\"/><itemref idref=\"c2\"/></spine>"
                + "</package>"));
        e.put("OEBPS/one.xhtml", utf8(chapter("<h1>First Chapter</h1><p>First chapter body text that "
                + "ends the opening spine document of this small synthetic book.</p>")));
        e.put("OEBPS/two.xhtml", utf8(chapter(secondBody)));
        e.put("OEBPS/figure.png", png());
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
            for (Map.Entry<String, byte[]> entry : e.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return file;
    }

    private static String chapter(String body) {
        return "<?xml version='1.0' encoding='utf-8'?>\n<!DOCTYPE html>\n"
                + "<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\">"
                + "<head><title>t</title></head><body>" + body + "</body></html>";
    }

    private static final String NOTES = "<aside epub:type=\"footnote\" id=\"fn1\"><p>Footnote text of the "
            + "second chapter.</p></aside>";

    private void startsOwnPage(String name, String secondBody, String marker) throws IOException {
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(epub(name + ".epub", secondBody), out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(2, doc.getNumberOfPages(), "second chapter starts on its own page");
            var stripper = new PDFTextStripper();
            stripper.setStartPage(1);
            stripper.setEndPage(1);
            assertFalse(striperText(stripper, doc).contains(marker), "marker stays off the first page");
            stripper = new PDFTextStripper();
            stripper.setStartPage(2);
            stripper.setEndPage(2);
            assertTrue(striperText(stripper, doc).contains(marker), "marker is on the second page");
        }
    }

    private static String striperText(PDFTextStripper stripper, PDDocument doc) throws IOException {
        return stripper.getText(doc);
    }

    @Test
    void notesChapterWithHeadingStartsOwnPage() throws IOException {
        startsOwnPage("heading",
                "<h1>Second Heading Marker</h1><p>Short prose of the second chapter before its notes.</p>" + NOTES,
                "Second Heading Marker");
    }

    @Test
    void notesChapterWithTableStartsOwnPage() throws IOException {
        startsOwnPage("table",
                "<p>Short prose of the second chapter before its table and notes.</p>"
                        + "<table><tr><td>TableMarkerCell</td></tr></table>" + NOTES,
                "TableMarkerCell");
    }

    @Test
    void notesChapterWithPictureStartsOwnPage() throws IOException {
        startsOwnPage("picture",
                "<p>Short prose of the second chapter before its picture and notes.</p>"
                        + "<p><img src=\"figure.png\" alt=\"figure\"/></p><p>PictureMarkerText</p>" + NOTES,
                "PictureMarkerText");
    }
}
