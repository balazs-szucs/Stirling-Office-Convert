package stirling.software.officeconvert.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.ByteArrayInputStream;
import java.util.Random;
import java.util.zip.ZipFile;

import javax.imageio.ImageIO;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToEpub;
import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.extract.PageGraphics.ImageDraw;

class MediaEncoderJpegTest {

    @Test
    void aLargeJpegGoesThroughWithoutBeingDecoded() throws IOException {
        int width = 7016;
        int height = 9921;
        try (PDDocument doc = new PDDocument()) {
            COSStream s = doc.getDocument().createCOSStream();
            s.setItem(COSName.SUBTYPE, COSName.IMAGE);
            s.setInt(COSName.WIDTH, width);
            s.setInt(COSName.HEIGHT, height);
            s.setInt(COSName.BITS_PER_COMPONENT, 8);
            s.setItem(COSName.COLORSPACE, COSName.DEVICERGB);
            s.setItem(COSName.FILTER, COSName.DCT_DECODE);
            try (OutputStream out = s.createRawOutputStream()) {
                out.write(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xC0, 0, 17, 8, (byte) (height >> 8),
                    (byte) height, (byte) (width >> 8), (byte) width, 3});
                for (int i = 0; i < 3; i++) {
                    out.write(new byte[] {(byte) (i + 1), 0x11, 0});
                }
                out.write(new byte[] {(byte) 0xFF, (byte) 0xD9});
            }
            PDImageXObject scan = new PDImageXObject(new PDStream(s), null);
            ImageDraw draw = new ImageDraw(0, 0, 595, 842, 0, 0, 595, 842, scan, s, 0, false, false, false, -1, 1f);
            MediaEncoder.Encoded encoded = new MediaEncoder(doc, 150f, Pictures.LOSSLESS).image(draw);
            assertNotNull(encoded);
            assertEquals("jpeg", encoded.ext());
            assertEquals(width, encoded.width());
        }
    }

    @Test
    void aGreyPhotoEncodesAsASingleComponentJpeg() throws IOException {
        BufferedImage img = new BufferedImage(640, 480, BufferedImage.TYPE_INT_RGB);
        Random r = new Random(367);
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int v = r.nextInt(256);
                img.setRGB(x, y, v << 16 | v << 8 | v);
            }
        }
        MediaEncoder.Encoded encoded = MediaEncoder.jpeg(img, 0.9f);
        assertEquals("jpeg", encoded.ext());
        assertEquals(1, RgbPixelsTest.jpegComponents(encoded.bytes()));
    }

    @Test
    void aGreyJpegInAPdfStaysSingleComponentInTheEpub() throws IOException {
        Path dir = Files.createTempDirectory("fd367-grey-jpeg");
        Path pdf = dir.resolve("input.pdf");
        try (InputStream in = getClass().getResourceAsStream("/synth/grey-jpeg/input.pdf")) {
            assertNotNull(in, "synth/grey-jpeg/input.pdf fixture");
            Files.copy(in, pdf);
        }
        Path epub = dir.resolve("output.epub");
        PdfToEpub.convert(pdf, epub, PdfToDocx.Options.defaults());
        try (ZipFile zip = new ZipFile(epub.toFile())) {
            byte[] picture;
            try (InputStream in = zip.getInputStream(zip.getEntry("OEBPS/images/p1.jpg"))) {
                assertNotNull(in, "the book's first picture");
                picture = in.readAllBytes();
            }
            assertEquals(1, RgbPixelsTest.jpegComponents(picture));
            assertTrue(picture.length < 900_000, picture.length + " bytes for a downsampled grey photo");
            BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(picture));
            assertNotNull(decoded);
            assertEquals(2250, decoded.getWidth());
            assertEquals(1688, decoded.getHeight());
        }
    }
}
