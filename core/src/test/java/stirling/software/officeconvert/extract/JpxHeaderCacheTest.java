package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.jpx.JpxDecoder;
import stirling.software.officeconvert.jpx.JpxEncoder;
import stirling.software.officeconvert.jpx.JpxImageIO;

class JpxHeaderCacheTest {

    @Test
    void aSharedJpxHeaderIsParsedOnceAcrossAllConsumers() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            COSStream stream = jpx(doc, 20, 10, siz(20, 10, 1), COSName.DEVICEGRAY);
            PDImageXObject image = new PDImageXObject(new PDStream(stream), null);
            PDImageXObject sameStream = new PDImageXObject(new PDStream(stream), new PDResources());
            long before = ImageBudget.jpxHeaderParses();
            for (int i = 0; i < 25; i++) {
                assertTrue(ImageBudget.affordable(image));
                assertSame(image, ImageBudget.fitted(image));
                assertEquals(200L, ImageBudget.codedBytes(image));
                assertEquals(0L, ImageBudget.maskedRenderBytes(image));
                assertEquals(1, ImageBudget.step(image));
            }
            for (int i = 0; i < 5; i++) {
                assertTrue(ImageBudget.affordable(sameStream));
                assertEquals(200L, ImageBudget.codedBytes(sameStream));
                assertEquals(0L, ImageBudget.maskedRenderBytes(sameStream, 1));
            }
            assertEquals(1L, ImageBudget.jpxHeaderParses() - before);
        }
    }

    @Test
    void distinctJpxStreamsAreParsedOnceEach() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject first = image(doc, 20, 10, siz(20, 10, 1), COSName.DEVICEGRAY);
            PDImageXObject second = image(doc, 30, 5, siz(30, 5, 3), COSName.DEVICERGB);
            PDImageXObject flate = flateJpx(doc, 10, 10, 1 << 16);
            long before = ImageBudget.jpxHeaderParses();
            for (int round = 0; round < 3; round++) {
                assertEquals(200L, ImageBudget.codedBytes(first));
                assertEquals(450L, ImageBudget.codedBytes(second));
                assertEquals(100L, ImageBudget.codedBytes(flate));
                assertTrue(ImageBudget.affordable(first));
                assertTrue(ImageBudget.affordable(second));
                assertTrue(ImageBudget.affordable(flate));
                assertEquals(0L, ImageBudget.maskedRenderBytes(first));
                assertEquals(0L, ImageBudget.maskedRenderBytes(second));
            }
            assertEquals(3L, ImageBudget.jpxHeaderParses() - before);
        }
    }

    @Test
    void aCorruptJpxHeaderFallsBackAndIsParsedOnce() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject garbage = image(doc, 10, 10,
                    "not a jpx codestream".getBytes(StandardCharsets.US_ASCII), COSName.DEVICEGRAY);
            PDImageXObject truncated = image(doc, 10, 10, new byte[] {(byte) 0xFF, 0x4F, (byte) 0xFF, 0x51},
                    COSName.DEVICEGRAY);
            long before = ImageBudget.jpxHeaderParses();
            for (int i = 0; i < 10; i++) {
                assertEquals(Long.MAX_VALUE, ImageBudget.codedBytes(garbage));
                assertFalse(ImageBudget.affordable(garbage));
                assertNull(ImageBudget.fitted(garbage));
                assertEquals(0L, ImageBudget.maskedRenderBytes(garbage));
                assertEquals(Long.MAX_VALUE, ImageBudget.codedBytes(truncated));
                assertFalse(ImageBudget.affordable(truncated));
                assertNull(ImageBudget.fitted(truncated));
            }
            assertEquals(2L, ImageBudget.jpxHeaderParses() - before);
        }
    }

    @Test
    void decodedPixelsAreIdenticalWhenTheHeaderIsShared() throws IOException {
        JpxImageIO.install();
        BufferedImage source = new BufferedImage(6, 4, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 6; x++) {
                source.setRGB(x, y, sharedRgb(x, y));
            }
        }
        byte[] raw = JpxEncoder.encode(source, JpxEncoder.Options.exact());
        BufferedImage direct = JpxDecoder.decode(raw).toBufferedImage();
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = image(doc, 6, 4, raw, COSName.DEVICERGB);
            long before = ImageBudget.jpxHeaderParses();
            for (int i = 0; i < 5; i++) {
                assertTrue(ImageBudget.affordable(image));
                assertEquals(72L, ImageBudget.codedBytes(image));
                BufferedImage shown = ImageBudget.fitted(image).getImage();
                assertEquals(6, shown.getWidth());
                assertEquals(4, shown.getHeight());
                for (int y = 0; y < 4; y++) {
                    for (int x = 0; x < 6; x++) {
                        assertEquals(sharedRgb(x, y), shown.getRGB(x, y) & 0xFFFFFF, "pixel " + x + "," + y);
                        assertEquals(direct.getRGB(x, y) & 0xFFFFFF, shown.getRGB(x, y) & 0xFFFFFF,
                                "direct pixel " + x + "," + y);
                    }
                }
            }
            assertEquals(1L, ImageBudget.jpxHeaderParses() - before);
        }
    }

    @Test
    void theSynthFixtureKeepsItsPixelsAndParseCount() throws IOException {
        JpxImageIO.install();
        byte[] pdf;
        try (InputStream in = getClass().getResourceAsStream("/synth/jpx-header/input.pdf")) {
            pdf = in.readAllBytes();
        }
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            assertEquals(3, doc.getNumberOfPages());
            long before = ImageBudget.jpxHeaderParses();
            int sharedSeen = 0;
            int distinctSeen = 0;
            for (int p = 0; p < doc.getNumberOfPages(); p++) {
                PDPage page = doc.getPage(p);
                for (COSName name : page.getResources().getXObjectNames()) {
                    if (!(page.getResources().getXObject(name) instanceof PDImageXObject image)) {
                        continue;
                    }
                    for (int i = 0; i < 3; i++) {
                        assertTrue(ImageBudget.affordable(image));
                        ImageBudget.fitted(image);
                        ImageBudget.maskedRenderBytes(image);
                    }
                    if (image.getWidth() == 6 && image.getHeight() == 4) {
                        sharedSeen++;
                        assertEquals(72L, ImageBudget.codedBytes(image));
                        BufferedImage shown = ImageBudget.fitted(image).getImage();
                        for (int y = 0; y < 4; y++) {
                            for (int x = 0; x < 6; x++) {
                                assertEquals(sharedRgb(x, y), shown.getRGB(x, y) & 0xFFFFFF,
                                        "fixture pixel " + x + "," + y);
                            }
                        }
                    } else {
                        distinctSeen++;
                        assertEquals(12L, ImageBudget.codedBytes(image));
                    }
                }
            }
            assertEquals(3, sharedSeen);
            assertEquals(1, distinctSeen);
            assertEquals(2L, ImageBudget.jpxHeaderParses() - before);
        }
    }

    private static int sharedRgb(int x, int y) {
        int r = 30 * x + 10 * y;
        int g = 5 * x + 50 * y;
        int b = 200 - 10 * x - 20 * y;
        return (r << 16) | (g << 8) | b;
    }

    private static PDImageXObject image(PDDocument doc, int width, int height, byte[] raw, COSBase space)
            throws IOException {
        return new PDImageXObject(new PDStream(jpx(doc, width, height, raw, space)), null);
    }

    private static COSStream jpx(PDDocument doc, int width, int height, byte[] raw, COSBase space)
            throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, width);
        stream.setInt(COSName.HEIGHT, height);
        stream.setInt(COSName.BITS_PER_COMPONENT, 8);
        stream.setItem(COSName.COLORSPACE, space);
        stream.setItem(COSName.FILTER, COSName.JPX_DECODE);
        try (OutputStream out = stream.createRawOutputStream()) {
            out.write(raw);
        }
        return stream;
    }

    private static PDImageXObject flateJpx(PDDocument doc, int width, int height, int padding) throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, width);
        stream.setInt(COSName.HEIGHT, height);
        stream.setInt(COSName.BITS_PER_COMPONENT, 8);
        stream.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
        stream.setItem(COSName.FILTER, new COSArray(java.util.List.of(COSName.FLATE_DECODE, COSName.JPX_DECODE)));
        try (OutputStream out = new DeflaterOutputStream(stream.createRawOutputStream(), new Deflater(1))) {
            out.write(siz(width, height, 1));
            byte[] zeros = new byte[1 << 20];
            for (long left = padding; left > 0; left -= zeros.length) {
                out.write(zeros, 0, (int) Math.min(zeros.length, left));
            }
        }
        return new PDImageXObject(new PDStream(stream), null);
    }

    private static byte[] siz(int width, int height, int components) {
        ByteBuffer header = ByteBuffer.allocate(42 + 3 * components);
        header.putInt(0xFF4FFF51).putShort((short) (38 + 3 * components)).putShort((short) 0);
        header.putInt(width).putInt(height).putInt(0).putInt(0);
        header.putInt(width).putInt(height).putInt(0).putInt(0);
        header.putShort((short) components);
        for (int c = 0; c < components; c++) {
            header.put((byte) 7).put((byte) 1).put((byte) 1);
        }
        return header.array();
    }
}
