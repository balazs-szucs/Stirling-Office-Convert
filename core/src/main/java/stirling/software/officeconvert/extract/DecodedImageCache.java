package stirling.software.officeconvert.extract;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import org.apache.pdfbox.cos.COSStream;

/**
 * Bounded cache of decoded image rasters, shared across the conversions in one process.
 *
 * <p>PDFBox caches a decode only on the {@code PDImageXObject} instance that produced it, and
 * resources holding a named or default colour space get a fresh wrapper per page, so the same
 * image XObject is otherwise decoded again for every page and consumer. Entries here are keyed
 * by the image stream's identity plus a fingerprint of everything that can change the decoded
 * pixels for that stream (effective colour space, dictionary, masks), the fitted variant, and
 * the requested region, subsampling and stencil paint. Rasters are returned shared, exactly as
 * PDFBox itself returns its cached image; callers must not draw into them.
 *
 * <p>The bound is on charged bytes: each entry charges its raster's backing buffers plus a
 * fixed overhead, entries larger than the bound are never stored, and least-recently-used
 * entries are evicted to make room. The default bound is 64 MiB, set with the
 * {@code stirling.officeconvert.imageCacheMB} system property (clamped to 1..1024 MiB).
 */
final class DecodedImageCache {

    static final String PROPERTY = "stirling.officeconvert.imageCacheMB";

    static final long DEFAULT_BYTES = 64L << 20;

    private static final long OVERHEAD = 4096;

    static final DecodedImageCache DEFAULT = new DecodedImageCache(configured());

    static final int RGB = 0;

    static final int OPAQUE = 1;

    static final int STENCIL = 2;

    record Key(COSStream stream, String fingerprint, String kind, int mode, Rectangle region,
            int subsampling, int paint) {

        Key {
            region = region == null ? null : new Rectangle(region);
        }

        Key variant(int mode, Rectangle region, int subsampling, int paint) {
            return new Key(stream, fingerprint, kind, mode, region, subsampling, paint);
        }
    }

    private record Entry(BufferedImage image, long charge) {}

    private final long maxBytes;
    private final LinkedHashMap<Key, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);
    private long bytes;
    private long hits;
    private long misses;
    private long evictions;

    DecodedImageCache(long maxBytes) {
        this.maxBytes = Math.max(1, maxBytes);
    }

    synchronized BufferedImage get(Key key) {
        Entry entry = entries.get(key);
        if (entry == null) {
            misses++;
            return null;
        }
        hits++;
        return entry.image;
    }

    synchronized void put(Key key, BufferedImage image) {
        if (image == null) {
            return;
        }
        long charge = charge(image);
        if (charge > maxBytes) {
            return;
        }
        Entry old = entries.remove(key);
        if (old != null) {
            bytes -= old.charge();
        }
        while (bytes + charge > maxBytes && !entries.isEmpty()) {
            Iterator<Map.Entry<Key, Entry>> it = entries.entrySet().iterator();
            Map.Entry<Key, Entry> eldest = it.next();
            bytes -= eldest.getValue().charge();
            evictions++;
            it.remove();
        }
        entries.put(key, new Entry(image, charge));
        bytes += charge;
    }

    synchronized long bytes() {
        return bytes;
    }

    synchronized int entries() {
        return entries.size();
    }

    synchronized long hits() {
        return hits;
    }

    synchronized long misses() {
        return misses;
    }

    synchronized long evictions() {
        return evictions;
    }

    synchronized long maxBytes() {
        return maxBytes;
    }

    synchronized void reset() {
        entries.clear();
        bytes = 0;
        hits = 0;
        misses = 0;
        evictions = 0;
    }

    static long charge(BufferedImage image) {
        long raster = 0;
        try {
            var model = image.getRaster().getSampleModel();
            long element = Math.max(1, DataBuffer.getDataTypeSize(model.getDataType()) / 8);
            raster = (long) image.getWidth() * image.getHeight() * model.getNumDataElements() * element;
        } catch (RuntimeException e) {
            raster = 0;
        }
        if (raster <= 0) {
            raster = (long) image.getWidth() * image.getHeight() * 4;
        }
        return raster + OVERHEAD;
    }

    private static long configured() {
        String value = System.getProperty(PROPERTY);
        try {
            return value == null ? DEFAULT_BYTES
                    : Math.min(1024, Math.max(1, Long.parseLong(value.strip()))) << 20;
        } catch (NumberFormatException e) {
            return DEFAULT_BYTES;
        }
    }
}
