package stirling.software.officeconvert.extract;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.filter.Filter;
import org.apache.pdfbox.filter.FilterFactory;

/**
 * Trial decoding for CCITTFaxDecode streams whose declared DecodeParms lie about the data
 * (wrong K, wrong Columns, or an EndOfLine claim the data does not keep).
 *
 * <p>A trial counts as proven only when the decoder accepts the whole stream in the strict
 * sense: no exception, exactly the expected number of decoded bytes (when the caller knows
 * it), the input consumed to its end or to within its trailing 24-bit end-of-block marker
 * (a wrong mode stops far short, throws, or runs into the end still searching, and the
 * PDFBox decoder otherwise fills its pre-sized output buffer without complaining), and --
 * for the Group 3 modes that are written with end-of-line markers -- the stream actually
 * starting with one. BlackIs1 cannot be proved or disproved this way (both readings
 * decode cleanly) and is always kept as declared.
 */
public final class CcittParms {

    /** A proven decoding: the decoded bytes, the parameters that produced them, and whether they differ from the declared ones. */
    public record Trial(byte[] decoded, COSDictionary parms, boolean repaired) {}

    private CcittParms() {}

    public static boolean isFax(COSName filter) {
        return COSName.CCITTFAX_DECODE.equals(filter) || COSName.CCITTFAX_DECODE_ABBREVIATION.equals(filter);
    }

    /**
     * Decodes {@code data} with the declared parameters first, then with corrected
     * candidates in a fixed order (declared K with the image's own dimensions, Group 4,
     * Group 3 one-dimensional without and then with end-of-line markers, Group 3
     * two-dimensional). Returns the first proven decoding, or {@code null} when no
     * parameter set proves clean (the caller then keeps its previous behaviour).
     *
     * @param declared the stream's declared DecodeParms, or {@code null} when it has none
     * @param expect   the exact decoded length a clean decoding must produce, or -1 for any
     */
    public static Trial repair(byte[] data, COSDictionary declared, COSName filter, int width, int height,
            long expect) throws IOException {
        if (width < 1 || height < 1 || data.length < 8) {
            return null;
        }
        Filter decoder;
        try {
            decoder = FilterFactory.INSTANCE.getFilter(filter);
        } catch (IOException | RuntimeException e) {
            return null;
        }
        int declaredK = declared == null ? 0 : declared.getInt(COSName.K, 0);
        int declaredColumns = declared == null ? 1728 : declared.getInt(COSName.COLUMNS, 1728);
        int declaredRows = declared == null ? 0 : declared.getInt(COSName.ROWS, 0);
        Boolean declaredEol = declared != null && declared.containsKey(COSName.END_OF_LINE)
                ? declared.getBoolean(COSName.END_OF_LINE, false) : null;
        Set<String> tried = new HashSet<>();
        // The declared decoding cannot prove clean when its own dimensions already
        // contradict the image (wrong byte count, or a Columns/Rows that is not the
        // image's Width/Height); skip the wasteful (and possibly huge) trial then.
        boolean declaredTried = false;
        if (declaredColumns == width && (declaredRows == 0 || declaredRows == height)
                && !(declaredK < 0 && Boolean.TRUE.equals(declaredEol))
                && (expect < 0 || declaredBytes(declared, height) == expect)) {
            declaredTried = true;
            tried.add(declaredK + "/" + declaredEol + "/" + declaredColumns);
            PdfFiles.stopIfInterrupted();
            Trial done = attempt(data, decoder, filter, declared == null ? new COSDictionary() : declared,
                    width, height, expect, false);
            if (done != null) {
                return done;
            }
        }
        record Candidate(int k, Boolean eol) {}
        java.util.List<Candidate> candidates = java.util.List.of(
                new Candidate(declaredK, declaredEol),
                new Candidate(-1, null),
                new Candidate(0, Boolean.FALSE),
                new Candidate(0, Boolean.TRUE),
                new Candidate(2, null),
                new Candidate(1, null));
        for (Candidate c : candidates) {
            if (!tried.add(c.k() + "/" + c.eol() + "/" + width)) {
                continue;
            }
            if (declaredTried && declaredColumns == width && c.k() == declaredK
                    && Objects.equals(c.eol(), declaredEol)) {
                continue;
            }
            PdfFiles.stopIfInterrupted();
            COSDictionary parms = declared == null ? new COSDictionary() : new COSDictionary(declared);
            parms.setInt(COSName.K, c.k());
            parms.setInt(COSName.COLUMNS, width);
            parms.setInt(COSName.ROWS, height);
            if (c.k() != 0 || c.eol() == null) {
                parms.removeItem(COSName.END_OF_LINE);
            } else {
                parms.setBoolean(COSName.END_OF_LINE, c.eol());
            }
            parms.setDirect(true);
            Trial done = attempt(data, decoder, filter, parms, width, height, expect, true);
            if (done != null) {
                return done;
            }
        }
        return null;
    }

    // Group 3 two-dimensional data and Group 3 data declared to carry end-of-line markers
    // start every line, including the first, with the 12-bit EOL code 000000000001.
    private static boolean needsLeadingEol(COSDictionary parms) {
        int k = parms.getInt(COSName.K, 0);
        return k > 0 || k == 0 && parms.containsKey(COSName.END_OF_LINE)
                && parms.getBoolean(COSName.END_OF_LINE, false);
    }

    private static boolean startsWithEol(byte[] data) {
        return data.length >= 2 && ((data[0] & 0xFF) << 4 | (data[1] & 0xF0) >>> 4) == 1;
    }

    private static long declaredBytes(COSDictionary declared, int height) {
        int columns = declared == null ? 1728 : declared.getInt(COSName.COLUMNS, 1728);
        int rows = declared == null ? 0 : declared.getInt(COSName.ROWS, 0);
        long healed = rows > 0 && height > 0 ? height : Math.max(rows, height);
        if (columns <= 0 || healed <= 0) {
            return -1;
        }
        return (columns + 7L) / 8 * healed;
    }

    private static Trial attempt(byte[] data, Filter decoder, COSName filter, COSDictionary parms,
            int width, int height, long expect, boolean repaired) {
        Counting in = new Counting(new ByteArrayInputStream(data));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (COSStream probe = new COSStream()) {
            probe.setInt(COSName.WIDTH, width);
            probe.setInt(COSName.HEIGHT, height);
            probe.setItem(COSName.FILTER, filter);
            probe.setItem(COSName.DECODE_PARMS, parms);
            decoder.decode(in, out, probe, 0);
        } catch (IOException | RuntimeException e) {
            return null;
        }
        long consumed = in.consumed;
        if (consumed != data.length && consumed != data.length - 3L) {
            return null;
        }
        if (needsLeadingEol(parms) && !startsWithEol(data)) {
            return null;
        }
        if (expect >= 0 && out.size() != expect) {
            return null;
        }
        return new Trial(out.toByteArray(), parms, repaired);
    }

    private static final class Counting extends FilterInputStream {
        private long consumed;

        Counting(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                consumed++;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                consumed += n;
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long skipped = super.skip(n);
            if (skipped > 0) {
                consumed += skipped;
            }
            return skipped;
        }
    }
}
