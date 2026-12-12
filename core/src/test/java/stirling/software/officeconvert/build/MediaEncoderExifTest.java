package stirling.software.officeconvert.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;

import javax.imageio.ImageIO;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.ExifJpeg;
import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.extract.PageGraphics.ImageDraw;

class MediaEncoderExifTest {

    private static PDImageXObject scan(PDDocument doc, byte[] jpeg) throws IOException {
        COSStream s = doc.getDocument().createCOSStream();
        s.setItem(COSName.SUBTYPE, COSName.IMAGE);
        s.setInt(COSName.WIDTH, ExifJpeg.WIDTH);
        s.setInt(COSName.HEIGHT, ExifJpeg.HEIGHT);
        s.setInt(COSName.BITS_PER_COMPONENT, 8);
        s.setItem(COSName.COLORSPACE, COSName.DEVICERGB);
        s.setItem(COSName.FILTER, COSName.DCT_DECODE);
        try (OutputStream out = s.createRawOutputStream()) {
            out.write(jpeg);
        }
        return new PDImageXObject(new PDStream(s), null);
    }

    private static ImageDraw draw(PDImageXObject image, COSStream key, int quarterTurns) {
        return new ImageDraw(0, 0, 200, 100, 0, 0, 200, 100, image, key, quarterTurns, false, false, false, -1, 1f);
    }

    private static BufferedImage decode(MediaEncoder.Encoded enc) throws IOException {
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(enc.bytes()));
        assertNotNull(img);
        return img;
    }

    private static void assertRedTopBlueBottom(BufferedImage img) {
        int top = img.getRGB(10, 5);
        int bottom = img.getRGB(10, 34);
        assertTrue((top >> 16 & 0xFF) > 150 && (top >> 8 & 0xFF) < 120, "top is red");
        assertTrue((bottom & 0xFF) > 120 && (bottom >> 16 & 0xFF) < 120, "bottom is blue");
    }

    @Test
    void anAxisAlignedExif6JpegIsTurnedUpright() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject scan = scan(doc, ExifJpeg.redBlue(6));
            MediaEncoder.Encoded enc = new MediaEncoder(doc, 150f, Pictures.COMPACT)
                    .image(draw(scan, scan.getCOSObject(), 0));
            assertNotNull(enc);
            assertEquals("png", enc.ext());
            assertEquals(ExifJpeg.HEIGHT, enc.width());
            assertEquals(ExifJpeg.WIDTH, enc.height());
            assertRedTopBlueBottom(decode(enc));
        }
    }

    @Test
    void aTurnedPlacementKeepsTheStoredJpeg() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject scan = scan(doc, ExifJpeg.redBlue(6));
            MediaEncoder.Encoded enc = new MediaEncoder(doc, 150f, Pictures.COMPACT)
                    .image(draw(scan, scan.getCOSObject(), 1));
            assertNotNull(enc);
            assertEquals("jpeg", enc.ext());
            assertEquals(ExifJpeg.WIDTH, enc.width());
            assertEquals(ExifJpeg.HEIGHT, enc.height());
        }
    }

    @Test
    void aJpegWithoutExifKeepsTheStoredJpeg() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject scan = scan(doc, ExifJpeg.redBlue(0));
            MediaEncoder.Encoded enc = new MediaEncoder(doc, 150f, Pictures.COMPACT)
                    .image(draw(scan, scan.getCOSObject(), 0));
            assertNotNull(enc);
            assertEquals("jpeg", enc.ext());
            assertEquals(ExifJpeg.WIDTH, enc.width());
            assertEquals(ExifJpeg.HEIGHT, enc.height());
        }
    }
}
