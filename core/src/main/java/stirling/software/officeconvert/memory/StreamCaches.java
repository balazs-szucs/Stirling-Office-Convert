package stirling.software.officeconvert.memory;

import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.io.RandomAccessStreamCache.StreamCacheCreateFunction;

/** The stream cache for a PDF opened by this converter: buffers stay in memory up to a per-open share of the
 * {@link Admission} budget and spill to a temporary file past it, instead of every stream going to a temporary
 * file as before. The spill is unbounded, so a document of any size still opens; only the in-memory part is
 * capped. The cap is the budget divided by the number of conversions the gate admits at once, clamped to
 * [{@link #MIN_IN_MEMORY_BYTES}, {@link #MAX_IN_MEMORY_BYTES}] like the other budget shares (see
 * {@code XmlElements.share} in the topdf module and {@code PdfOutput.memoryBytes}): at most 64&nbsp;MiB per open,
 * and at most the whole budget across all admitted conversions while the share is at or above the floor. The bound
 * is per open document: the one seam that holds two documents at once ({@code BookPages.finish}) can transiently
 * hold twice its share. */
public final class StreamCaches {

    public static final long MAX_IN_MEMORY_BYTES = 64L << 20;

    public static final long MIN_IN_MEMORY_BYTES = 4L << 20;

    private StreamCaches() {}

    /** A cache function for one {@code PDDocument} open: in memory up to {@link #inMemoryBytes()}, then temp file. */
    public static StreamCacheCreateFunction create() {
        return create(inMemoryBytes());
    }

    static StreamCacheCreateFunction create(long inMemoryBytes) {
        if (inMemoryBytes <= 0) {
            throw new IllegalArgumentException("inMemoryBytes must be more than 0, was " + inMemoryBytes);
        }
        return MemoryUsageSetting.setupMixed(inMemoryBytes).streamCache;
    }

    /** The most stream-buffer bytes one open may hold in the heap; the rest goes to the scratch file. */
    public static long inMemoryBytes() {
        Admission.Status status = Admission.jvm().status();
        return inMemoryBytes(status.budgetBytes(), status.slots());
    }

    static long inMemoryBytes(long budgetBytes, int slots) {
        long share = budgetBytes / Math.max(1, slots);
        return Math.max(MIN_IN_MEMORY_BYTES, Math.min(MAX_IN_MEMORY_BYTES, share));
    }
}
