package stirling.software.officeconvert.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

import javax.imageio.ImageIO;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.color.PDICCBased;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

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
    void anIccJpegIsConvertedThroughItsProfileNotCopiedRaw() throws IOException {
        // The JPEG bytes carry no profile; the PDF colours are linear-light RGB, so a raw
        // copy would be read back as plain sRGB (128, 64, 32) instead of the converted colour.
        BufferedImage solid = new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB);
        var g = solid.createGraphics();
        g.setColor(new Color(128, 64, 32));
        g.fillRect(0, 0, 32, 32);
        g.dispose();
        ByteArrayOutputStream saved = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            PDICCBased linear = new PDICCBased(doc);
            try (OutputStream out = linear.getPDStream().createOutputStream()) {
                out.write(ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB).getData());
            }
            linear.getPDStream().getCOSObject().setInt(COSName.N, 3);
            linear.setAlternateColorSpaces(List.of(PDDeviceRGB.INSTANCE));
            PDImageXObject image = JPEGFactory.createFromImage(doc, solid, 0.9f);
            image.setColorSpace(linear);
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawImage(image, 0, 0, 32, 32);
            }
            doc.save(saved);
        }
        try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(saved.toByteArray())) {
            PDResources resources = doc.getPage(0).getResources();
            COSName key = resources.getXObjectNames().iterator().next();
            PDImageXObject image = (PDImageXObject) resources.getXObject(key);
            var stream = image.getCOSObject();
            ImageDraw draw = new ImageDraw(0, 0, 32, 32, 0, 0, 32, 32, image, stream, 0, false, false, false, -1, 1f);
            MediaEncoder.Encoded encoded = new MediaEncoder(doc, 150f, Pictures.LOSSLESS).image(draw);
            assertNotNull(encoded);
            assertEquals("png", encoded.ext(), "an ICCBased JPEG takes the decoded path, not the raw copy");
            BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(encoded.bytes()));
            int rgb = decoded.getRGB(16, 16) & 0xFFFFFF;
            // linear (128, 64, 32) -> sRGB is about (188, 137, 99); the raw samples are far from it
            assertTrue(Math.abs((rgb >> 16 & 0xFF) - 188) <= 4 && Math.abs((rgb >> 8 & 0xFF) - 137) <= 4
                    && Math.abs((rgb & 0xFF) - 99) <= 4, "pixel was " + Integer.toHexString(rgb));
        }
    }

    @Test
    void anSrgbIccJpegIsCopiedRaw() throws IOException {
        // The JPEG bytes carry no profile, but the PDF profile is sRGB, so reading the raw copy
        // as plain sRGB is the same interpretation: the raw copy path may be taken.
        BufferedImage solid = new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB);
        var g = solid.createGraphics();
        g.setColor(new Color(128, 64, 32));
        g.fillRect(0, 0, 32, 32);
        g.dispose();
        ByteArrayOutputStream saved = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            PDICCBased srgb = new PDICCBased(doc);
            try (OutputStream out = srgb.getPDStream().createOutputStream()) {
                out.write(ICC_Profile.getInstance(ColorSpace.CS_sRGB).getData());
            }
            srgb.getPDStream().getCOSObject().setInt(COSName.N, 3);
            srgb.setAlternateColorSpaces(List.of(PDDeviceRGB.INSTANCE));
            PDImageXObject image = JPEGFactory.createFromImage(doc, solid, 0.9f);
            image.setColorSpace(srgb);
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawImage(image, 0, 0, 32, 32);
            }
            doc.save(saved);
        }
        try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(saved.toByteArray())) {
            PDResources resources = doc.getPage(0).getResources();
            COSName key = resources.getXObjectNames().iterator().next();
            PDImageXObject image = (PDImageXObject) resources.getXObject(key);
            var stream = image.getCOSObject();
            ImageDraw draw = new ImageDraw(0, 0, 32, 32, 0, 0, 32, 32, image, stream, 0, false, false, false, -1, 1f);
            MediaEncoder.Encoded encoded = new MediaEncoder(doc, 150f, Pictures.LOSSLESS).image(draw);
            assertNotNull(encoded);
            assertEquals("jpeg", encoded.ext(), "an sRGB ICCBased JPEG may be copied raw");
            assertTrue(encoded.bytes().length > 2 && (encoded.bytes()[0] & 0xFF) == 0xFF
                    && (encoded.bytes()[1] & 0xFF) == 0xD8, "the raw JPEG bytes are kept");
        }
    }
}
