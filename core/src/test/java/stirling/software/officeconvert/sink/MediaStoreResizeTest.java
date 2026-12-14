package stirling.software.officeconvert.sink;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Random;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.model.Picture;

/** In the EPUB lane a resized picture replaces the original only when the resized bytes are smaller. */
class MediaStoreResizeTest {

    private static byte[] jpeg(BufferedImage img) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        javax.imageio.ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        javax.imageio.ImageWriteParam param = writer.getDefaultWriteParam();
        param.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality(0.92f);
        try (var ios = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(ios);
            writer.write(null, new javax.imageio.IIOImage(img, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    /** A noisy gradient: compact as JPEG, but its lossless PNG re-encode stays large after shrinking. */
    private static BufferedImage noisyGradient(int w, int h, long seed) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Random r = new Random(seed);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int red = Math.min(255, x * 200 / w + r.nextInt(56));
                int green = Math.min(255, y * 200 / h + r.nextInt(56));
                int blue = Math.min(255, (x + y) * 100 / (w + h) + 100 + r.nextInt(56));
                img.setRGB(x, y, red << 16 | green << 8 | blue);
            }
        }
        return img;
    }

    @Test
    void aResizedResultThatIsNotSmallerKeepsTheOriginalBytes() throws Exception {
        // Displayed at 144x108 pt, so the EPUB target is 384x288; a 600x450 source far exceeds it.
        byte[] original = jpeg(noisyGradient(600, 450, 11));
        ImageShaping.Result resized = ImageShaping.downscale(original, "image/jpeg", 384, 288, true);
        assertTrue(resized != null && resized.bytes().length >= original.length,
                "premise: lossless resize grows (" + (resized == null ? -1 : resized.bytes().length)
                        + " vs " + original.length + ")");

        try (MediaStore store = new MediaStore(Pictures.LOSSLESS, true)) {
            Picture.MediaRef ref = store.add(original, "jpeg", 600, 450, "k");
            Picture pic = new Picture(ref, 144, 108);
            Picture.MediaRef shaped = store.shaped(pic);
            assertEquals(ref, shaped);
            assertArrayEquals(original, store.bytes(shaped));
        }
    }

    @Test
    void aSmallerResizedResultStillReplacesTheOriginal() throws Exception {
        byte[] original = jpeg(noisyGradient(2400, 1800, 22));
        try (MediaStore store = new MediaStore(Pictures.COMPACT, true)) {
            Picture.MediaRef ref = store.add(original, "jpeg", 2400, 1800, "k");
            Picture pic = new Picture(ref, 144, 108);
            Picture.MediaRef shaped = store.shaped(pic);
            assertTrue(!ref.equals(shaped), "huge jpeg should be downscaled in the EPUB lane");
            assertEquals(384, shaped.pixelWidth());
            assertEquals(288, shaped.pixelHeight());
            assertTrue(store.bytes(shaped).length < original.length);
        }
    }
}
