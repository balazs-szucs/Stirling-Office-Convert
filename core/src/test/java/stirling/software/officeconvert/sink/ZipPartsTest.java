package stirling.software.officeconvert.sink;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.OfficeConvert;

/**
 * JPEG media is already entropy-coded: storing it avoids a pure-loss deflate
 * pass in every zip-based writer that routes pictures through
 * {@link ZipParts#picture} (docx, odt, odp, pptx, epub and the epub that
 * azw3 is built from). Everything else keeps deflating.
 */
class ZipPartsTest {

    @TempDir Path dir;

    private record Entry(String name, int method, byte[] bytes) {}

    private List<Entry> read(Path file) throws IOException {
        List<Entry> out = new ArrayList<>();
        try (ZipFile zip = new ZipFile(file.toFile())) {
            for (var e : java.util.Collections.list(zip.entries())) {
                try (var in = zip.getInputStream(e)) {
                    out.add(new Entry(e.getName(), e.getMethod(), in.readAllBytes()));
                }
            }
        }
        return out;
    }

    private static byte[] jpegBytes() throws IOException {
        Random rnd = new Random(42);
        BufferedImage img = new BufferedImage(320, 240, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                img.setRGB(x, y, rnd.nextInt(1 << 24));
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(img, "jpeg", out));
        return out.toByteArray();
    }

    @Test
    void jpegPicturesAreStoredUnchanged() throws IOException {
        byte[] jpg = jpegBytes();
        Path file = dir.resolve("pics.zip");
        try (ZipOutputStream zip = ZipParts.open(Files.newOutputStream(file))) {
            ZipParts.picture(zip, "word/media/image1.jpeg", jpg);
            ZipParts.picture(zip, "ppt/media/image2.jpg", jpg);
            ZipParts.picture(zip, "OEBPS/images/p3.JPG", jpg);
            ZipParts.picture(zip, "Pictures/image4.JPEG", jpg);
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write("<document/>".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        List<Entry> entries = read(file);
        assertEquals(5, entries.size());
        for (int i = 0; i < 4; i++) {
            assertEquals(ZipEntry.STORED, entries.get(i).method(), entries.get(i).name());
            assertArrayEquals(jpg, entries.get(i).bytes(), entries.get(i).name());
        }
        assertEquals(ZipEntry.DEFLATED, entries.get(4).method(), "xml parts keep deflating");
    }

    @Test
    void pngPicturesStayStoredAndOthersDeflate() throws IOException {
        byte[] payload = new byte[4096];
        new Random(7).nextBytes(payload);
        Path file = dir.resolve("other.zip");
        try (ZipOutputStream zip = ZipParts.open(Files.newOutputStream(file))) {
            ZipParts.picture(zip, "ppt/media/image1.png", payload);
            ZipParts.picture(zip, "OEBPS/images/p2.gif", payload);
            ZipParts.picture(zip, "OEBPS/images/p3.svg",
                    "<svg><rect width=\"10\" height=\"10\"/></svg>".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        List<Entry> entries = read(file);
        assertEquals(ZipEntry.STORED, entries.get(0).method(), "png keeps its existing stored treatment");
        assertArrayEquals(payload, entries.get(0).bytes());
        assertEquals(ZipEntry.DEFLATED, entries.get(1).method(), "gif keeps deflating");
        assertArrayEquals(payload, entries.get(1).bytes());
        assertEquals(ZipEntry.DEFLATED, entries.get(2).method(), "svg (xml) keeps deflating");
    }

    @Test
    void epubOutputStoresItsJpegMedia() throws IOException {
        Path pdf = dir.resolve("photo.pdf");
        try (PDDocument doc = new PDDocument()) {
            Random rnd = new Random(99);
            BufferedImage img = new BufferedImage(200, 150, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < img.getHeight(); y++) {
                for (int x = 0; x < img.getWidth(); x++) {
                    img.setRGB(x, y, rnd.nextInt(1 << 24));
                }
            }
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 24);
                cs.showText("Chapter One");
                cs.endText();
                cs.drawImage(JPEGFactory.createFromImage(doc, img, 0.9f), 72, 300, 200, 150);
            }
            doc.getDocumentInformation().setTitle("Photo Book");
            doc.save(pdf.toFile());
        }
        Path epub = dir.resolve("photo.epub");
        OfficeConvert.convert(pdf, epub);
        List<Entry> entries = read(epub);
        Entry image = entries.stream()
                .filter(e -> e.name().toLowerCase(java.util.Locale.ROOT).endsWith(".jpg")
                        || e.name().toLowerCase(java.util.Locale.ROOT).endsWith(".jpeg"))
                .findFirst()
                .orElse(null);
        assertNotNull(image, "epub should carry jpeg media, got: " + entries.stream().map(Entry::name).toList());
        assertEquals(ZipEntry.STORED, image.method(), image.name());
        assertTrue(image.bytes().length > 2
                && (image.bytes()[0] & 0xff) == 0xff && (image.bytes()[1] & 0xff) == 0xd8,
                "stored bytes are the jpeg itself");
        Entry opf = entries.stream().filter(e -> e.name().endsWith(".opf")).findFirst().orElseThrow();
        assertEquals(ZipEntry.DEFLATED, opf.method(), "markup parts keep deflating");
    }
}
