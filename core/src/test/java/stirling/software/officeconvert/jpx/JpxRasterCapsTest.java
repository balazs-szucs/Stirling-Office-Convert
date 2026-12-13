package stirling.software.officeconvert.jpx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * The sample charge in {@link JpxRaster} must not wrap when the SIZ
 * geometry is at the int ceiling. Three INT_MAX x INT_MAX components sum
 * past Long.MAX_VALUE; a wrapping sum reads as a small raster and the
 * allocation loop then sizes buffers from wrapped int products.
 */
class JpxRasterCapsTest {

    private static Siz siz(int width, int height, int components) {
        int[] depth = new int[components];
        boolean[] signed = new boolean[components];
        int[] dx = new int[components];
        int[] dy = new int[components];
        java.util.Arrays.fill(depth, 8);
        java.util.Arrays.fill(dx, 1);
        java.util.Arrays.fill(dy, 1);
        return new Siz(width, height, 0, 0, width, height, 0, 0, depth, signed, dx, dy);
    }

    @Test
    void maximalComponentsCannotWrapTheSampleCharge() {
        assertThrows(JpxException.class,
                () -> new JpxRaster(siz(Integer.MAX_VALUE, Integer.MAX_VALUE, 3), 0, 1L << 27, 3));
    }

    @Test
    void aSmallRasterIsStillAllocated() throws JpxException {
        JpxRaster raster = new JpxRaster(siz(10, 12, 1), 0, 1L << 27, 1);
        assertEquals(10, raster.width());
        assertEquals(12, raster.height());
    }
}
