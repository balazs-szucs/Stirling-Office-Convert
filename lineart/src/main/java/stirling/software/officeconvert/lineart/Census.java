package stirling.software.officeconvert.lineart;

import java.io.IOException;

/**
 * Sampled grey census of a source image, used to recognise continuous-tone
 * (photo-like) content before JBIG2 line art is attempted on it.
 *
 * <p>Synthetic probes (800x600, see {@code synth/jbig2-guard/README.txt}): a smooth
 * photo has 142 distinct sampled greys and a midtone fraction of 1.00, a gradient
 * 255 / 0.96 and a grainy photo about 180 / 0.95, while an unevenly lit scan is
 * 256 / 0.66, a drawing 256 / 0.03 and halftone dots or black-and-white noise at
 * most 2 distinct greys. The thresholds below sit between those groups: JBIG2 is
 * the right codec for the second group (and encodes repeated halftone dots in a
 * few kilobytes), but binarising the first group destroys tones JBIG2 cannot
 * represent, so the source encoding is kept instead.
 *
 * <p>Only page-sized images are censused (at least {@link #MIN_PIXELS} pixels):
 * a few-thousand-pixel image is a swatch or thumbnail, where JBIG2's fixed
 * segment overhead dominates any saving and the size guard in {@code LineArt}
 * applies instead.
 */
final class Census {

    private static final int GRID = 128;

    private static final int MIN_DISTINCT_GREYS = 32;

    private static final double MIN_MIDTONE_FRACTION = 0.85;

    static final long MIN_PIXELS = 100_000;

    private final boolean[] seen = new boolean[256];

    private long samples;

    private long midtones;

    static Census of(Source source, int rows) throws IOException {
        Census census = new Census();
        if ((long) source.width * source.height < MIN_PIXELS) {
            return census;
        }
        int stepX = Math.max(1, source.width / GRID);
        int stepY = Math.max(1, source.height / GRID);
        source.bands(rows, false, (y0, image) -> {
            for (int y = 0; y < image.getHeight(); y++) {
                if ((y0 + y) % stepY != 0) {
                    continue;
                }
                LineArt.checkpoint();
                for (int x = 0; x < image.getWidth(); x += stepX) {
                    census.sample(image.getRGB(x, y));
                }
            }
        });
        return census;
    }

    private void sample(int rgb) {
        int grey = (77 * ((rgb >>> 16) & 0xFF) + 150 * ((rgb >>> 8) & 0xFF) + 29 * (rgb & 0xFF)) >> 8;
        seen[grey] = true;
        samples++;
        if (grey > 24 && grey < 232) {
            midtones++;
        }
    }

    boolean photoLike() {
        return distinctGreys() >= MIN_DISTINCT_GREYS && midtoneFraction() >= MIN_MIDTONE_FRACTION;
    }

    int distinctGreys() {
        int distinct = 0;
        for (boolean grey : seen) {
            if (grey) {
                distinct++;
            }
        }
        return distinct;
    }

    double midtoneFraction() {
        return samples == 0 ? 0 : (double) midtones / samples;
    }
}
