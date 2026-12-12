package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.imageio.ImageIO;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PdfExifEpubTest {

    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN);
    private static final Pattern DATA_URI = Pattern.compile("data:image/(png|jpeg);base64,([A-Za-z0-9+/=]+)");

    @TempDir Path dir;

    private Path pdf(int orientation) throws IOException {
        Path file = dir.resolve("exif" + orientation + ".pdf");
        try (PDDocument doc = new PDDocument()) {
            COSStream s = doc.getDocument().createCOSStream();
            s.setItem(COSName.SUBTYPE, COSName.IMAGE);
            s.setInt(COSName.WIDTH, ExifJpeg.WIDTH);
            s.setInt(COSName.HEIGHT, ExifJpeg.HEIGHT);
            s.setInt(COSName.BITS_PER_COMPONENT, 8);
            s.setItem(COSName.COLORSPACE, COSName.DEVICERGB);
            s.setItem(COSName.FILTER, COSName.DCT_DECODE);
            try (OutputStream out = s.createRawOutputStream()) {
                out.write(ExifJpeg.redBlue(orientation));
            }
            PDImageXObject picture = new PDImageXObject(new PDStream(s), null);
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, BOLD, 24, 72, 700, "Exif Page");
                text(cs, REGULAR, 12, 72, 660, "Body line under the heading.");
                cs.drawImage(picture, 72, 300, 200, 100);
            }
            doc.getDocumentInformation().setTitle("Exif Page");
            doc.save(file.toFile());
        }
        return file;
    }

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    private static Map<String, byte[]> parts(Path zip) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(zip)))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                out.put(e.getName(), in.readAllBytes());
            }
        }
        return out;
    }

    private static BufferedImage epubPicture(Path epub) throws IOException {
        for (Map.Entry<String, byte[]> part : parts(epub).entrySet()) {
            if (part.getKey().matches("OEBPS/images/p\\d+\\..*")) {
                BufferedImage img = ImageIO.read(new ByteArrayInputStream(part.getValue()));
                assertNotNull(img, part.getKey());
                return img;
            }
        }
        return null;
    }

    private static BufferedImage docxPicture(Path docx) throws IOException {
        for (Map.Entry<String, byte[]> part : parts(docx).entrySet()) {
            if (part.getKey().startsWith("word/media/")) {
                BufferedImage img = ImageIO.read(new ByteArrayInputStream(part.getValue()));
                assertNotNull(img, part.getKey());
                return img;
            }
        }
        return null;
    }

    private static BufferedImage htmlPicture(Path html) throws IOException {
        Matcher m = DATA_URI.matcher(Files.readString(html, StandardCharsets.UTF_8));
        assertTrue(m.find(), "html carries the picture as a data URI");
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(m.group(2))));
        assertNotNull(img);
        return img;
    }

    private static void assertUpright(BufferedImage img) {
        assertNotNull(img);
        assertEquals(ExifJpeg.HEIGHT, img.getWidth(), "upright width");
        assertEquals(ExifJpeg.WIDTH, img.getHeight(), "upright height");
        int top = img.getRGB(10, 5);
        int bottom = img.getRGB(10, 34);
        assertTrue((top >> 16 & 0xFF) > 150 && (top >> 8 & 0xFF) < 120, "red (stored left) is on top");
        assertTrue((bottom & 0xFF) > 120 && (bottom >> 16 & 0xFF) < 120, "blue (stored right) is at the bottom");
    }

    private static void assertStored(BufferedImage img) {
        assertNotNull(img);
        assertEquals(ExifJpeg.WIDTH, img.getWidth(), "stored width");
        assertEquals(ExifJpeg.HEIGHT, img.getHeight(), "stored height");
        int left = img.getRGB(5, 10);
        int right = img.getRGB(34, 10);
        assertTrue((left >> 16 & 0xFF) > 150 && (left >> 8 & 0xFF) < 120, "left is red");
        assertTrue((right & 0xFF) > 120 && (right >> 16 & 0xFF) < 120, "right is blue");
    }

    @Test
    void anExif6JpegInAPdfBecomesAnUprightEpubPicture() throws IOException {
        Path epub = dir.resolve("exif6.epub");
        OfficeConvert.convert(pdf(6), epub);
        assertUpright(epubPicture(epub));
    }

    @Test
    void aJpegWithoutExifStaysAsStoredInTheEpub() throws IOException {
        Path epub = dir.resolve("plain.epub");
        OfficeConvert.convert(pdf(0), epub);
        assertStored(epubPicture(epub));
    }

    @Test
    void theSamePictureIsUprightInDocxAndHtml() throws IOException {
        Path source = pdf(6);
        Path docx = dir.resolve("exif6.docx");
        OfficeConvert.convert(source, docx);
        assertUpright(docxPicture(docx));
        Path html = dir.resolve("exif6.html");
        OfficeConvert.convert(source, html);
        assertUpright(htmlPicture(html));
    }

    @Test
    void theSynthFixtureConvertsUpright() throws IOException {
        Path source = dir.resolve("fixture.pdf");
        try (InputStream in = getClass().getResourceAsStream("/synth/pdf-exif-epub/input.pdf")) {
            assertNotNull(in, "synth input.pdf is committed with this test");
            Files.copy(in, source);
        }
        Path epub = dir.resolve("fixture.epub");
        OfficeConvert.convert(source, epub);
        assertUpright(epubPicture(epub));
        Path expected = dir.resolve("expected.epub");
        try (InputStream in = getClass().getResourceAsStream("/synth/pdf-exif-epub/output.epub")) {
            assertNotNull(in, "synth output.epub is committed with this test");
            Files.copy(in, expected);
        }
        assertUpright(epubPicture(expected));
    }

    // Regenerates the committed synth trio (core/src/test/resources/synth/pdf-exif-epub) when PD03_REGEN=1.
    @Test
    void regenerateSynthFixture() throws IOException {
        assumeTrue("1".equals(System.getenv("PD03_REGEN")));
        Path out = Path.of("src/test/resources/synth/pdf-exif-epub");
        Files.createDirectories(out);
        Path input = out.resolve("input.pdf");
        try (PDDocument doc = new PDDocument()) {
            COSStream s = doc.getDocument().createCOSStream();
            s.setItem(COSName.SUBTYPE, COSName.IMAGE);
            s.setInt(COSName.WIDTH, ExifJpeg.WIDTH);
            s.setInt(COSName.HEIGHT, ExifJpeg.HEIGHT);
            s.setInt(COSName.BITS_PER_COMPONENT, 8);
            s.setItem(COSName.COLORSPACE, COSName.DEVICERGB);
            s.setItem(COSName.FILTER, COSName.DCT_DECODE);
            try (OutputStream stream = s.createRawOutputStream()) {
                stream.write(ExifJpeg.redBlue(6));
            }
            PDImageXObject picture = new PDImageXObject(new PDStream(s), null);
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, BOLD, 24, 72, 700, "Exif Page");
                text(cs, REGULAR, 12, 72, 660, "Body line under the heading.");
                cs.drawImage(picture, 72, 300, 200, 100);
            }
            doc.getDocumentInformation().setTitle("Exif Page");
            doc.save(input.toFile());
        }
        OfficeConvert.convert(input, out.resolve("output.epub"));
    }
}
