package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Base64;
import java.util.Random;
import java.util.zip.Deflater;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DecodedImageCacheTest {

    // Group 4 stream for a 64x48 pattern: border, filled block and diagonal.
    private static final String CCITT_64X48 = "zAFdFD9kcFjZHAo2RwJ9kcDjZHA32RwJNkuDT///////////////kMsfsjg07I4NGyOGbsjhmbI4ZeyOGVsjgY2RwL7I4KNkcG+y"
            + "OGzZHDRsjhn2RwI2RwY2RwXiOACACA==";

    @BeforeEach
    void resetDefaultCache() {
        DecodedImageCache.DEFAULT.reset();
    }

    @Test
    void aTinyBoundEvictsLeastRecentlyUsedAndNeverStoresOversizedRasters() {
        BufferedImage small = picture(8, 8, 1);
        long charge = DecodedImageCache.charge(small);
        DecodedImageCache cache = new DecodedImageCache(charge);
        DecodedImageCache.Key first = key();
        DecodedImageCache.Key second = key();
        cache.put(first, small);
        assertSame(small, cache.get(first));
        cache.put(second, picture(8, 8, 2));
        assertNull(cache.get(first), "the only fitting entry is evicted for the new one");
        assertEquals(1, cache.entries());
        assertEquals(1, cache.evictions());
        assertTrue(cache.bytes() <= cache.maxBytes());

        cache.put(key(), picture(64, 64, 3));
        assertEquals(1, cache.entries(), "a raster larger than the bound is not stored");
        assertEquals(1, cache.evictions(), "and it evicts nothing either");
    }

    @Test
    void aHitProtectsAnEntryFromEviction() {
        BufferedImage small = picture(8, 8, 1);
        long charge = DecodedImageCache.charge(small);
        DecodedImageCache cache = new DecodedImageCache(charge * 2);
        DecodedImageCache.Key first = key();
        DecodedImageCache.Key second = key();
        DecodedImageCache.Key third = key();
        cache.put(first, small);
        cache.put(second, picture(8, 8, 2));
        assertNotNull(cache.get(first));
        cache.put(third, picture(8, 8, 3));
        assertNotNull(cache.get(first), "the just-used entry survives");
        assertNull(cache.get(second), "the untouched entry is evicted instead");
        assertNotNull(cache.get(third));
        assertEquals(2, cache.entries());
        assertTrue(cache.bytes() <= cache.maxBytes());
    }

    @Test
    void oneJpegIsDecodedOnceAcrossFreshWrappers() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject jpeg = JPEGFactory.createFromImage(doc, picture(320, 240, 7), 0.9f);
            BufferedImage first = ImageBudget.fitted(wrapper(jpeg, null)).getImage();
            BufferedImage second = ImageBudget.fitted(wrapper(jpeg, null)).getImage();
            assertSame(first, second);
            assertEquals(1, DecodedImageCache.DEFAULT.misses());
            assertEquals(1, DecodedImageCache.DEFAULT.hits());
            assertPixelsEqual(wrapper(jpeg, null).getImage(), first);
        }
    }

    @Test
    void oneCcittImageIsDecodedOnceAcrossFreshWrappers() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject ccitt = ccitt(doc);
            BufferedImage first = ImageBudget.fitted(wrapper(ccitt, null)).getImage();
            BufferedImage second = ImageBudget.fitted(wrapper(ccitt, null)).getImage();
            assertSame(first, second);
            assertEquals(1, DecodedImageCache.DEFAULT.misses());
            assertPixelsEqual(wrapper(ccitt, null).getImage(), first);
        }
    }

    @Test
    void aMaskedJpegIsDecodedOnceAcrossFreshWrappers() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject jpeg = JPEGFactory.createFromImage(doc, picture(120, 90, 11), 0.9f);
            PDImageXObject mask = LosslessFactory.createFromImage(doc, gray(60, 45));
            jpeg.getCOSObject().setItem(COSName.SMASK, mask.getCOSObject());
            BufferedImage first = ImageBudget.fitted(wrapper(jpeg, null)).getImage();
            BufferedImage second = ImageBudget.fitted(wrapper(jpeg, null)).getImage();
            assertSame(first, second);
            assertEquals(1, DecodedImageCache.DEFAULT.misses());
            assertPixelsEqual(wrapper(jpeg, null).getImage(), first);
        }
    }

    @Test
    void subsampledDecodesAreCachedPerStep() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject jpeg = JPEGFactory.createFromImage(doc, picture(320, 240, 13), 0.9f);
            PDImage full = ImageBudget.fitted(wrapper(jpeg, null));
            BufferedImage fullImage = full.getImage();
            BufferedImage coarse = ImageBudget.fitted(wrapper(jpeg, null)).getImage(null, 3);
            BufferedImage coarseAgain = ImageBudget.fitted(wrapper(jpeg, null)).getImage(null, 3);
            assertNotSame(fullImage, coarse);
            assertSame(coarse, coarseAgain);
            assertEquals(107, coarse.getWidth());
            assertEquals(80, coarse.getHeight());
            assertEquals(2, DecodedImageCache.DEFAULT.misses());
            assertEquals(1, DecodedImageCache.DEFAULT.hits());
            assertPixelsEqual(wrapper(jpeg, null).getImage(null, 3), coarse);
        }
    }

    @Test
    void stencilPaintsAreCachedPerColour() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject stencil = stencil(doc);
            Color first = new Color(0x10, 0x20, 0x30);
            Color second = new Color(0xA0, 0xB0, 0xC0);
            BufferedImage painted = ImageBudget.fitted(wrapper(stencil, null)).getStencilImage(first);
            BufferedImage repainted = ImageBudget.fitted(wrapper(stencil, null)).getStencilImage(first);
            BufferedImage other = ImageBudget.fitted(wrapper(stencil, null)).getStencilImage(second);
            assertSame(painted, repainted);
            assertNotSame(painted, other);
            assertPixelsEqual(wrapper(stencil, null).getStencilImage(first), painted);
            assertPixelsEqual(wrapper(stencil, null).getStencilImage(second), other);
        }
    }

    @Test
    void theSameStreamUnderDifferentColourSpacesIsNotServedTheWrongRaster() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = LosslessFactory.createFromImage(doc, gray(48, 32));
            image.getCOSObject().setItem(COSName.COLORSPACE, COSName.getPDFName("Cs1"));

            PDImageXObject firstContext = wrapper(image, resourcesWith(COSName.getPDFName("Cs1"), indexed(0)));
            PDImageXObject secondContext = wrapper(image, resourcesWith(COSName.getPDFName("Cs1"), indexed(128)));
            BufferedImage one = ImageBudget.fitted(firstContext).getImage();
            assertPixelsEqual(wrapper(image, resourcesWith(COSName.getPDFName("Cs1"), indexed(0))).getImage(), one);

            BufferedImage two = ImageBudget.fitted(secondContext).getImage();
            assertNotSame(one, two);
            assertPixelsEqual(wrapper(image, resourcesWith(COSName.getPDFName("Cs1"), indexed(128))).getImage(), two);
            assertTrue(anyDifferent(one, two), "different lookup tables must not decode to the same pixels");

            PDImageXObject firstContextCopy = wrapper(image, resourcesWith(COSName.getPDFName("Cs1"), indexed(0)));
            assertSame(one, ImageBudget.fitted(firstContextCopy).getImage(),
                    "a structurally identical colour space in fresh resources still hits");
        }
    }

    private static final java.util.concurrent.atomic.AtomicInteger KEYS =
            new java.util.concurrent.atomic.AtomicInteger();

    private static DecodedImageCache.Key key() {
        return new DecodedImageCache.Key(new COSStream(), "k" + KEYS.getAndIncrement(), "raw", 0, null, 1, 0);
    }

    private static PDImageXObject wrapper(PDImageXObject image, PDResources resources) throws IOException {
        return new PDImageXObject(new PDStream(image.getCOSObject()), resources);
    }

    private static void assertPixelsEqual(BufferedImage expected, BufferedImage actual) {
        assertEquals(expected.getWidth(), actual.getWidth(), "width");
        assertEquals(expected.getHeight(), actual.getHeight(), "height");
        int[] a = expected.getRGB(0, 0, expected.getWidth(), expected.getHeight(), null, 0, expected.getWidth());
        int[] b = actual.getRGB(0, 0, actual.getWidth(), actual.getHeight(), null, 0, actual.getWidth());
        assertArrayEquals(a, b);
    }

    private static boolean anyDifferent(BufferedImage a, BufferedImage b) {
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                if (a.getRGB(x, y) != b.getRGB(x, y)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static BufferedImage picture(int width, int height, int seed) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(seed);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, (x * 255 / Math.max(1, width - 1)) << 16
                        | (y * 255 / Math.max(1, height - 1)) << 8 | random.nextInt(64));
            }
        }
        return image;
    }

    private static BufferedImage gray(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, (x * 4 + y) & 0xFF);
            }
        }
        return image;
    }

    private static PDImageXObject ccitt(PDDocument doc) throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, 64);
        stream.setInt(COSName.HEIGHT, 48);
        stream.setInt(COSName.BITS_PER_COMPONENT, 1);
        stream.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
        stream.setItem(COSName.FILTER, COSName.CCITTFAX_DECODE);
        COSDictionary parms = new COSDictionary();
        parms.setInt(COSName.K, -1);
        parms.setInt(COSName.COLUMNS, 64);
        parms.setInt(COSName.ROWS, 48);
        parms.setBoolean(COSName.BLACK_IS_1, true);
        stream.setItem(COSName.DECODE_PARMS, parms);
        try (OutputStream out = stream.createRawOutputStream()) {
            out.write(Base64.getDecoder().decode(CCITT_64X48));
        }
        return new PDImageXObject(new PDStream(stream), null);
    }

    private static PDImageXObject stencil(PDDocument doc) throws IOException {
        int width = 32;
        int height = 24;
        byte[] packed = new byte[width / 8 * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if ((x / 8 + y / 8) % 2 == 0) {
                    packed[y * width / 8 + x / 8] |= (byte) (0x80 >> x % 8);
                }
            }
        }
        Deflater deflater = new Deflater();
        deflater.setInput(packed);
        deflater.finish();
        byte[] compressed = new byte[packed.length + 64];
        int length = deflater.deflate(compressed);
        deflater.end();

        COSStream stream = doc.getDocument().createCOSStream();
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, width);
        stream.setInt(COSName.HEIGHT, height);
        stream.setInt(COSName.BITS_PER_COMPONENT, 1);
        stream.setBoolean(COSName.IMAGE_MASK, true);
        stream.setItem(COSName.FILTER, COSName.FLATE_DECODE);
        try (OutputStream out = stream.createRawOutputStream()) {
            out.write(compressed, 0, length);
        }
        return new PDImageXObject(new PDStream(stream), null);
    }

    private static PDResources resourcesWith(COSName name, COSBase colourSpace) {
        COSDictionary spaces = new COSDictionary();
        spaces.setItem(name, colourSpace);
        COSDictionary resources = new COSDictionary();
        resources.setItem(COSName.COLORSPACE, spaces);
        return new PDResources(resources);
    }

    private static COSArray indexed(int shift) {
        byte[] lookup = new byte[256 * 3];
        for (int i = 0; i < 256; i++) {
            lookup[i * 3] = (byte) ((i + shift) & 0xFF);
            lookup[i * 3 + 1] = (byte) (255 - i);
            lookup[i * 3 + 2] = (byte) 128;
        }
        COSArray space = new COSArray();
        space.add(COSName.INDEXED);
        space.add(COSName.DEVICERGB);
        space.add(org.apache.pdfbox.cos.COSInteger.get(255));
        space.add(new org.apache.pdfbox.cos.COSString(lookup));
        return space;
    }
}
