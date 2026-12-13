package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.Fixtures;

/** AVIF and JPEG XL pictures are valid files the reference decoders accept, but no decoder for either is
 * on this classpath. They must be left out loudly, by name, with a placeholder where the picture stood, and
 * never counted among the pictures drawn. The PNG control beside them is drawn. */
class AvifJxlTest {

    @TempDir
    Path dir;

    // a real 24x12 AVIF written by avifenc 1.4.2 (aom) and a real 24x12 JPEG XL codestream written by cjxl 0.12.0;
    // see synth/avif-jxl/README.txt for how they were made and checked
    private static final String AVIF_B64 = "AAAAIGZ0eXBhdmlmAAAAAGF2aWZtaWYxbWlhZk1BMUEAAADrbWV0YQAAAAAAAAAhaGRscgAAAAAAAAAAcGljdAAAAAAAAAAAAAAAAAAAAAAOcGl0bQAAAAAAAQAAAB5pbG9jAAAAAEQAAAEAAQAAAAEAAAETAAAARwAAAChpaW5mAAAAAAABAAAAGmluZmUCAAAAAAEAAGF2MDFDb2xvcgAAAABqaXBycAAAAEtpcGNvAAAAFGlzcGUAAAAAAAAAGAAAAAwAAAAQcGl4aQAAAAADCAgIAAAADGF2MUOBIAAAAAAAE2NvbHJuY2x4AAEADQAGgAAAABdpcG1hAAAAAAAAAAEAAQQBAoMEAAAAT21kYXQSAAoIOBDvbaAhoNIyOReCYwTAADKAAAAAAMY1qaP9W02WYZY3zjjF8u0z7YLG8PPLt23Z/9bNipMc3HUVquvZ9G8VELFNEA==";

    private static final String JXL_B64 = "/wpY8AEAE4gCACgCtZ8gAAAVKqOMe7yc6/nyQ4fFtI3rDG21bWEJY7O9MEhIOIK5KbTvVnPMZC7M4Xontlug0D3w9F8pXR0709uRIQ+GACBOqZACabArUYwxkoxVvHgxHopIAYCIsLxJBIc9Hzt3Aq3dSwt8OM7nNJP32OAhBIXlRj8X3O7w241HHTJJqRlihz9IX5AG";

    private static byte[] avif() {
        return Base64.getDecoder().decode(AVIF_B64);
    }

    private static byte[] jpegXl() {
        return Base64.getDecoder().decode(JXL_B64);
    }

    private record Pdf(String text, int images, OfficeToPdf.Result result) {}

    private Pdf convert(Path in) throws IOException {
        Path out = dir.resolve(in.getFileName() + ".pdf");
        OfficeToPdf.Result r = OfficeToPdf.convert(in, out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        return inspect(Files.readAllBytes(out), r);
    }

    private static Pdf inspect(byte[] pdf, OfficeToPdf.Result r) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            int images = 0;
            for (PDPage page : doc.getPages()) {
                for (var n : page.getResources().getXObjectNames()) {
                    if (page.getResources().getXObject(n) instanceof PDImageXObject) {
                        images++;
                    }
                }
            }
            return new Pdf(new PDFTextStripper().getText(doc), images, r);
        }
    }

    private static void assertNamedDrops(Pdf pdf, String avifAlt, String jxlAlt) {
        assertTrue(pdf.text().contains("[AVIF not drawn - unsupported format: " + avifAlt + "]"), pdf.text());
        assertTrue(pdf.text().contains("[JPEG XL not drawn - unsupported format: " + jxlAlt + "]"), pdf.text());
        assertTrue(pdf.result().warnings().stream().anyMatch(w -> w.contains("AVIF")
                && w.contains("cannot be decoded")), pdf.result().warnings().toString());
        assertTrue(pdf.result().warnings().stream().anyMatch(w -> w.contains("JPEG XL")
                && w.contains("cannot be decoded")), pdf.result().warnings().toString());
        assertTrue(pdf.result().warnings().stream().noneMatch(w -> w.contains("(AVIF is not drawn)")),
                pdf.result().warnings().toString());
    }

    @Test
    void epubDropsAvifAndJpegXlOutLoudButDrawsThePngControl() throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("META-INF/container.xml", utf8("<?xml version=\"1.0\"?><container version=\"1.0\" "
                + "xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles>"
                + "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>"
                + "</rootfiles></container>"));
        entries.put("OEBPS/content.opf", utf8("<?xml version=\"1.0\"?><package xmlns=\"http://www.idpf.org/2007/opf\" "
                + "version=\"3.0\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>Trio"
                + "</dc:title></metadata><manifest>"
                + "<item id=\"c1\" href=\"text/one.xhtml\" media-type=\"application/xhtml+xml\"/>"
                + "<item id=\"png\" href=\"images/control.png\" media-type=\"image/png\"/>"
                + "<item id=\"avif\" href=\"images/photo.avif\" media-type=\"image/avif\"/>"
                + "<item id=\"jxl\" href=\"images/photo.jxl\" media-type=\"image/jxl\"/>"
                + "</manifest><spine><itemref idref=\"c1\"/></spine></package>"));
        entries.put("OEBPS/text/one.xhtml", utf8("<?xml version='1.0' encoding='utf-8'?>"
                + "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>t</title></head><body>"
                + "<h1>Chapter One</h1><p>TRIOTOKEN opener.</p>"
                + "<p><img src=\"../images/control.png\" alt=\"control photo\"/></p>"
                + "<p><img src=\"../images/photo.avif\" alt=\"sample avif photo\"/></p>"
                + "<p><img src=\"../images/photo.jxl\" alt=\"sample jpeg xl photo\"/></p>"
                + "</body></html>"));
        entries.put("OEBPS/images/control.png", Fixtures.png(60, 40, Color.GREEN));
        entries.put("OEBPS/images/photo.avif", avif());
        entries.put("OEBPS/images/photo.jxl", jpegXl());
        Pdf pdf = convert(epub("trio.epub", entries));
        assertTrue(pdf.text().contains("TRIOTOKEN"), pdf.text());
        assertEquals(1, pdf.images(), pdf.result().warnings().toString());
        assertNamedDrops(pdf, "sample avif photo", "sample jpeg xl photo");
    }

    @Test
    void htmlDataUrisNameTheDroppedFormats() throws IOException {
        String png = Base64.getEncoder().encodeToString(Fixtures.png(48, 32, Color.BLUE));
        Path page = Files.writeString(dir.resolve("trio.html"),
                "<html><body><p>DATATOKEN</p>"
                        + "<p><img src='data:image/png;base64," + png + "' alt='control photo'></p>"
                        + "<p><img src='data:image/avif;base64," + AVIF_B64 + "' alt='sample avif photo'></p>"
                        + "<p><img src='data:image/jxl;base64," + JXL_B64 + "' alt='sample jpeg xl photo'></p>"
                        + "</body></html>");
        Pdf pdf = convert(page);
        assertTrue(pdf.text().contains("DATATOKEN"), pdf.text());
        assertEquals(1, pdf.images(), pdf.result().warnings().toString());
        assertNamedDrops(pdf, "sample avif photo", "sample jpeg xl photo");
    }

    @Test
    void cssBackgroundInAvifIsNamedToo() throws IOException {
        Path page = Files.writeString(dir.resolve("bg.html"),
                "<html><body><div style=\"background-image:url(data:image/avif;base64," + AVIF_B64
                        + ");height:40px\">BGTOTOKEN</div></body></html>");
        Pdf pdf = convert(page);
        assertTrue(pdf.text().contains("BGTOTOKEN"), pdf.text());
        assertEquals(0, pdf.images(), pdf.result().warnings().toString());
        assertTrue(pdf.result().warnings().stream().anyMatch(w -> w.contains("AVIF")
                && w.contains("cannot be decoded")), pdf.result().warnings().toString());
    }

    @Test
    void svgEmbeddedAvifIsNamedToo() throws IOException {
        // a standalone SVG drawing, whose embedded pictures go through the vector painter
        Path page = Files.writeString(dir.resolve("drawing.svg"),
                "<svg xmlns='http://www.w3.org/2000/svg' width='60' height='30'>"
                        + "<image href='data:image/avif;base64," + AVIF_B64 + "' width='60' height='30'/></svg>");
        Pdf pdf = convert(page);
        assertEquals(0, pdf.images(), pdf.result().warnings().toString());
        assertTrue(pdf.result().warnings().stream().anyMatch(w -> w.contains("AVIF")
                && w.contains("inside an SVG drawing")), pdf.result().warnings().toString());
    }

    @Test
    void jsonMediaInAvifIsNamedToo() throws IOException {
        Path in = Files.writeString(dir.resolve("doc.json"),
                "{\"format\":\"stirling-office-convert\",\"version\":1,"
                        + "\"media\":[{\"id\":\"photo\",\"data\":\"" + AVIF_B64 + "\"}],"
                        + "\"body\":[{\"content\":[{\"text\":\"JSONTOKEN\"}]}]}", StandardCharsets.UTF_8);
        Pdf pdf = convert(in);
        assertTrue(pdf.text().contains("JSONTOKEN"), pdf.text());
        assertEquals(0, pdf.images(), pdf.result().warnings().toString());
        assertTrue(pdf.result().warnings().stream().anyMatch(w -> w.contains("\"photo\"")
                && w.contains("AVIF") && w.contains("cannot be decoded")), pdf.result().warnings().toString());
    }

    @Test
    void synthFixtureAgreesWithTheConversion() throws IOException {
        byte[] html = resource("/synth/avif-jxl/input.html");
        byte[] expected = resource("/synth/avif-jxl/output.pdf");
        Path page = dir.resolve("input.html");
        Files.write(page, html);
        Pdf pdf = convert(page);
        assertEquals(1, pdf.images(), pdf.result().warnings().toString());
        assertNamedDrops(pdf, "avif-photo-token", "jxl-photo-token");
        Pdf fixture = inspect(expected, pdf.result());
        assertEquals(1, fixture.images());
        assertTrue(fixture.text().contains("[AVIF not drawn - unsupported format: avif-photo-token]"),
                fixture.text());
        assertTrue(fixture.text().contains("[JPEG XL not drawn - unsupported format: jxl-photo-token]"),
                fixture.text());
        assertTrue(pdf.text().contains("AVIFJXLTOKEN"), pdf.text());
        assertTrue(fixture.text().contains("AVIFJXLTOKEN"), fixture.text());
        // the control PNG is drawn, so its alt text appears nowhere: the token only names the file inside input.html
        assertFalse(pdf.text().contains("control-png-token"), pdf.text());
    }

    private static byte[] resource(String path) throws IOException {
        try (var in = AvifJxlTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path);
            return in.readAllBytes();
        }
    }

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
}
