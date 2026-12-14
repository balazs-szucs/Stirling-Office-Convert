package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.OfficeConvert;

/**
 * An EPUB img alt must survive into the PDF. PDF has no img attribute: the carrier SOC
 * writes is the WCAG PDF1 text alternative, a /Figure marked-content property list whose
 * /Alt entry wraps the image, and the same text must come back out as EPUB alt on the
 * round trip (the PDF reader harvests that carrier into Picture.description, which the
 * EPUB writer emits). Before the fix the alt died between the intermediate DOCX the
 * HTML layout writes and the DOCX drawing reader.
 */
class EpubImageAltTest {

    private static final String ALT = "Bar chart of quarterly growth";

    @TempDir
    Path dir;

    private static byte[] png(Color c) throws IOException {
        BufferedImage img = new BufferedImage(60, 80, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(c);
        g.fillRect(0, 0, 60, 80);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private Path epub(String name, String imgTag) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("META-INF/container.xml", utf8("<?xml version=\"1.0\"?><container version=\"1.0\" "
                + "xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles>"
                + "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>"
                + "</rootfiles></container>"));
        entries.put("OEBPS/content.opf", utf8("<?xml version=\"1.0\"?><package xmlns=\"http://www.idpf.org/2007/opf\" "
                + "version=\"3.0\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>Alt Book"
                + "</dc:title><dc:creator>A. Writer</dc:creator></metadata><manifest>"
                + "<item id=\"c1\" href=\"one.xhtml\" media-type=\"application/xhtml+xml\"/>"
                + "<item id=\"fig\" href=\"figure.png\" media-type=\"image/png\"/>"
                + "</manifest><spine><itemref idref=\"c1\"/></spine></package>"));
        entries.put("OEBPS/one.xhtml", utf8("<?xml version='1.0' encoding='utf-8'?><html "
                + "xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>Chapter</title></head><body>"
                + "<h1>Chapter One</h1><p>Opening line of the chapter introduces the figure below.</p>"
                + "<p>" + imgTag + "</p><p>Closing line of the chapter follows the figure.</p>"
                + "</body></html>"));
        entries.put("OEBPS/figure.png", png(Color.BLUE));
        Path file = dir.resolve(name);
        try (OutputStream os = Files.newOutputStream(file); ZipOutputStream zip = new ZipOutputStream(os)) {
            byte[] mimetype = utf8("application/epub+zip");
            ZipEntry first = new ZipEntry("mimetype");
            first.setMethod(ZipEntry.STORED);
            first.setSize(mimetype.length);
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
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

    // /Alt entries in the pages' marked-content property lists (PDFBox writes them
    // as named resources, so the content stream alone only shows /Figure /PropN BDC)
    private static java.util.List<String> figureAlts(PDDocument doc) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (int i = 0; i < doc.getNumberOfPages(); i++) {
            var props = doc.getPage(i).getResources().getCOSObject()
                    .getDictionaryObject(org.apache.pdfbox.cos.COSName.PROPERTIES);
            if (props instanceof org.apache.pdfbox.cos.COSDictionary d) {
                for (org.apache.pdfbox.cos.COSName name : d.keySet()) {
                    if (d.getDictionaryObject(name) instanceof org.apache.pdfbox.cos.COSDictionary p) {
                        String alt = p.getString(org.apache.pdfbox.cos.COSName.ALT);
                        if (alt != null) {
                            out.add(alt.strip());
                        }
                    }
                }
            }
        }
        return out;
    }

    private static String contents(PDDocument doc) throws IOException {
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < doc.getNumberOfPages(); i++) {
            try (var in = doc.getPage(i).getContents()) {
                all.append(new String(in.readAllBytes(), StandardCharsets.ISO_8859_1));
            }
        }
        return all.toString();
    }

    private Path toPdf(String name, String imgTag) throws IOException {
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(epub(name + ".epub", imgTag), out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        return out;
    }

    @Test
    void imgAltReachesThePdfAsFigureAlternativeText() throws IOException {
        Path pdf = toPdf("with-alt", "<img src=\"figure.png\" alt=\"" + ALT + "\"/>");
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            String content = contents(doc);
            assertTrue(content.contains("/Figure"), "the image must be wrapped in Figure marked content: "
                    + content);
            assertTrue(figureAlts(doc).contains(ALT),
                    "the EPUB alt text must reach the PDF Figure /Alt: " + figureAlts(doc));
        }
    }

    @Test
    void imgWithoutAltGainsNoFigureAlternativeText() throws IOException {
        Path pdf = toPdf("no-alt", "<img src=\"figure.png\" alt=\"\"/>");
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            String content = contents(doc);
            assertTrue(new org.apache.pdfbox.text.PDFTextStripper().getText(doc).contains("Chapter One"), content);
            assertTrue(figureAlts(doc).isEmpty(), "a decorative picture gets no /Alt: " + figureAlts(doc));
        }
    }

    @Test
    void altSurvivesTheEpubPdfEpubRoundTrip() throws IOException {
        Path pdf = toPdf("round", "<img src=\"figure.png\" alt=\"" + ALT + "\"/>");
        Path epub = dir.resolve("round-out.epub");
        OfficeConvert.convert(pdf, epub);
        StringBuilder all = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(epub)))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                if (e.getName().endsWith(".xhtml")) {
                    all.append(new String(zip.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        assertTrue(all.toString().contains("alt=\"" + ALT + "\""),
                "alt must come back out of the PDF as EPUB alt: " + all);
    }
}
