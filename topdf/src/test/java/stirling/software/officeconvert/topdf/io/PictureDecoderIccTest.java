package stirling.software.officeconvert.topdf.io;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.color.PDICCBased;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

/** A JPEG's APP2 ICC profile and a PNG's iCCP chunk say which colour space its samples are in; a PDF image
 * carries that as ICCBased (or converts through it), never as device values that readers take for sRGB. */
class PictureDecoderIccTest {

    private static byte[] profile(int space) {
        return ICC_Profile.getInstance(space).getData();
    }

    private static byte[] plainJpeg() throws Exception {
        BufferedImage img = new BufferedImage(32, 16, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 32; x++) {
            for (int y = 0; y < 16; y++) {
                img.setRGB(x, y, x < 16 ? Color.RED.getRGB() : Color.GREEN.getRGB());
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(img, "jpeg", out)) {
            throw new IllegalStateException("no jpeg writer");
        }
        return out.toByteArray();
    }

    // APP2 segments spliced after the first segment, as real encoders emit them; each entry is {sequence, count, data}
    private static byte[] withApp2(byte[] jpeg, byte[][]... chunks) throws Exception {
        int firstLen = ((jpeg[4] & 0xFF) << 8) | (jpeg[5] & 0xFF);
        int afterFirst = 4 + firstLen;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, afterFirst);
        for (byte[][] chunk : chunks) {
            byte[] data = chunk[2];
            int segLen = data.length + 16;
            out.write(0xFF);
            out.write(0xE2);
            out.write((segLen >> 8) & 0xFF);
            out.write(segLen & 0xFF);
            out.write("ICC_PROFILE\0".getBytes(StandardCharsets.US_ASCII));
            out.write(chunk[0][0]);
            out.write(chunk[1][0]);
            out.write(data);
        }
        out.write(jpeg, afterFirst, jpeg.length - afterFirst);
        return out.toByteArray();
    }

    private static byte[][] chunk(int seq, int count, byte[] data) {
        return new byte[][] {{(byte) seq}, {(byte) count}, data};
    }

    private static byte[] colourSpaceProfile(PDImageXObject image) throws Exception {
        COSArray space = (COSArray) image.getCOSObject().getDictionaryObject(COSName.COLORSPACE);
        COSStream stream = (COSStream) space.getObject(1);
        try (InputStream in = stream.createInputStream()) {
            return in.readAllBytes();
        }
    }

    @Test
    void jpegApp2ProfileBecomesIccBased() throws Exception {
        byte[] profile = profile(ColorSpace.CS_sRGB);
        byte[] jpeg = withApp2(plainJpeg(), chunk(1, 1, profile));
        assertArrayEquals(profile, PictureDecoder.iccProfile(jpeg));
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = PictureDecoder.decode(doc, jpeg).image();
            assertEquals(PDICCBased.class, image.getColorSpace().getClass());
            assertEquals(3, image.getColorSpace().getNumberOfComponents());
            assertArrayEquals(profile, colourSpaceProfile(image));
        }
    }

    @Test
    void jpegApp2ChunksReassembleOutOfOrder() throws Exception {
        byte[] profile = profile(ColorSpace.CS_sRGB);
        int half = profile.length / 2;
        byte[] first = Arrays.copyOfRange(profile, 0, half);
        byte[] second = Arrays.copyOfRange(profile, half, profile.length);
        byte[] jpeg = withApp2(plainJpeg(), chunk(2, 2, second), chunk(1, 2, first));
        assertArrayEquals(profile, PictureDecoder.iccProfile(jpeg));
    }

    @Test
    void jpegWithoutProfileStaysDeviceRgb() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = PictureDecoder.decode(doc, plainJpeg()).image();
            assertEquals(PDDeviceRGB.INSTANCE, image.getColorSpace());
        }
    }

    @Test
    void incompleteOrMismatchedProfileStaysDeviceRgb() throws Exception {
        byte[] profile = profile(ColorSpace.CS_sRGB);
        byte[] missingChunk = withApp2(plainJpeg(), chunk(2, 2, Arrays.copyOfRange(profile, profile.length / 2,
                profile.length)));
        assertNull(PictureDecoder.iccProfile(missingChunk));
        byte[] grayProfile = withApp2(plainJpeg(), chunk(1, 1, profile(ColorSpace.CS_GRAY)));
        try (PDDocument doc = new PDDocument()) {
            assertEquals(PDDeviceRGB.INSTANCE, PictureDecoder.decode(doc, missingChunk).image().getColorSpace());
            assertEquals(PDDeviceRGB.INSTANCE, PictureDecoder.decode(doc, grayProfile).image().getColorSpace());
        }
    }

    private static byte[] png(int colorType, byte[] profile) throws Exception {
        int w = 16;
        int h = 8;
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] ihdr = new byte[13];
        ihdr[3] = (byte) w;
        ihdr[7] = (byte) h;
        ihdr[8] = 8;
        ihdr[9] = (byte) colorType;
        chunk(body, "IHDR", ihdr);
        if (profile != null) {
            ByteArrayOutputStream iccp = new ByteArrayOutputStream();
            iccp.write("ICC\0".getBytes(StandardCharsets.US_ASCII));
            iccp.write(0);
            Deflater deflater = new Deflater();
            deflater.setInput(profile);
            deflater.finish();
            byte[] compressed = new byte[4096];
            int n = deflater.deflate(compressed);
            deflater.end();
            iccp.write(compressed, 0, n);
            chunk(body, "iCCP", iccp.toByteArray());
        }
        int channels = colorType == 6 ? 4 : 3;
        byte[] row = new byte[w * channels + 1];
        for (int x = 0; x < w; x++) {
            row[1 + x * channels] = (byte) 255;
            if (colorType == 6) {
                row[1 + x * channels + 3] = (byte) 255;
            }
        }
        ByteArrayOutputStream rows = new ByteArrayOutputStream();
        for (int y = 0; y < h; y++) {
            rows.write(row);
        }
        Deflater deflater = new Deflater();
        deflater.setInput(rows.toByteArray());
        deflater.finish();
        ByteArrayOutputStream idat = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int n;
        while ((n = deflater.deflate(buffer)) > 0) {
            idat.write(buffer, 0, n);
        }
        deflater.end();
        chunk(body, "IDAT", idat.toByteArray());
        chunk(body, "IEND", new byte[0]);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        png.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10});
        body.writeTo(png);
        return png.toByteArray();
    }

    private static void chunk(ByteArrayOutputStream out, String type, byte[] data) {
        out.write((data.length >> 24) & 0xFF);
        out.write((data.length >> 16) & 0xFF);
        out.write((data.length >> 8) & 0xFF);
        out.write(data.length & 0xFF);
        byte[] name = type.getBytes(StandardCharsets.US_ASCII);
        out.write(name, 0, 4);
        out.write(data, 0, data.length);
        CRC32 crc = new CRC32();
        crc.update(name, 0, 4);
        crc.update(data, 0, data.length);
        long value = crc.getValue();
        out.write((int) (value >> 24) & 0xFF);
        out.write((int) (value >> 16) & 0xFF);
        out.write((int) (value >> 8) & 0xFF);
        out.write((int) value & 0xFF);
    }

    @Test
    void pngProfileChunksAreDetectedAndRgbStaysIccBased() throws Exception {
        byte[] profile = profile(ColorSpace.CS_sRGB);
        byte[] rgb = png(2, profile);
        assertTrue(PictureDecoder.carriesProfile(rgb));
        assertFalse(PictureDecoder.carriesProfile(png(2, null)));
        try (PDDocument doc = new PDDocument()) {
            PDICCBased space = assertInstanceOf(PDICCBased.class,
                    PictureDecoder.decode(doc, rgb).image().getColorSpace());
            assertEquals(3, space.getNumberOfComponents());
        }
    }

    @Test
    void pngRgbaWithProfileDecodesThroughTheProfile() throws Exception {
        byte[] rgba = png(6, profile(ColorSpace.CS_sRGB));
        try (PDDocument doc = new PDDocument()) {
            BufferedImage image = PictureDecoder.decode(doc, rgba).image().getImage();
            assertEquals(Color.RED.getRGB(), image.getRGB(4, 4));
        }
    }

    @Test
    void app2SurvivesInTheSavedPdf() throws Exception {
        byte[] jpeg = withApp2(plainJpeg(), chunk(1, 1, profile(ColorSpace.CS_sRGB)));
        ByteArrayOutputStream saved = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = PictureDecoder.decode(doc, jpeg).image();
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                content.drawImage(image, 0, 0, 32, 16);
            }
            doc.save(saved);
        }
        try (PDDocument doc = Loader.loadPDF(saved.toByteArray())) {
            PDPage page = doc.getPage(0);
            for (COSName name : page.getResources().getXObjectNames()) {
                PDXObject xobject = page.getResources().getXObject(name);
                if (xobject instanceof PDImageXObject image) {
                    assertEquals(PDICCBased.class, image.getColorSpace().getClass());
                    assertArrayEquals(profile(ColorSpace.CS_sRGB), colourSpaceProfile(image));
                    return;
                }
            }
            throw new AssertionError("no image XObject on the reloaded page");
        }
    }
}
