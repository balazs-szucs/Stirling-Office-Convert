package stirling.software.officeconvert.svg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.color.PDICCBased;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceGray;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

class PicturesJpegTest {

    @Test
    void aGrayIccJpegIsNotCopiedRaw() throws IOException {
        // The JPEG bytes carry no profile; the PDF grey profile is the colour definition, so
        // copying the bytes into the SVG would lose it. null sends the caller down the decoded path.
        BufferedImage solid = new BufferedImage(16, 16, BufferedImage.TYPE_BYTE_GRAY);
        var g = solid.createGraphics();
        g.fillRect(0, 0, 16, 16);
        g.dispose();
        try (PDDocument doc = new PDDocument()) {
            PDICCBased gray = new PDICCBased(doc);
            try (OutputStream out = gray.getPDStream().createOutputStream()) {
                out.write(ICC_Profile.getInstance(ColorSpace.CS_GRAY).getData());
            }
            gray.getPDStream().getCOSObject().setInt(COSName.N, 1);
            gray.setAlternateColorSpaces(List.of(PDDeviceGray.INSTANCE));
            PDImageXObject image = JPEGFactory.createFromImage(doc, solid, 0.9f);
            image.setColorSpace(gray);
            assertNull(Pictures.jpeg(image));
        }
    }

    @Test
    void aDeviceGrayJpegStillIsCopiedRaw() throws IOException {
        BufferedImage solid = new BufferedImage(16, 16, BufferedImage.TYPE_BYTE_GRAY);
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = JPEGFactory.createFromImage(doc, solid, 0.9f);
            assertEquals("image/jpeg", Pictures.jpeg(image).mime());
        }
    }
}
