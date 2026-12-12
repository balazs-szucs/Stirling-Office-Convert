package stirling.software.officeconvert.extract;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSDocument;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObjectKey;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.filter.Filter;
import org.apache.pdfbox.filter.FilterFactory;
import org.apache.pdfbox.pdmodel.PDDocument;

public final class StreamGuard {

    private static final Log LOG = LogFactory.getLog(StreamGuard.class);

    public static final long MAX_DECODED = 256L << 20;

    private static final String PICTURE_LEFT_OUT = "A picture inflates past " + (MAX_DECODED >> 20) + " MB and was left out";

    private static final Map<COSStream, Boolean> FITS = Collections.synchronizedMap(new WeakHashMap<>());

    private static final Map<COSStream, Boolean> EMPTIED = Collections.synchronizedMap(new WeakHashMap<>());

    private StreamGuard() {}

    public static int check(PDDocument doc) throws InterruptedIOException {
        COSDocument cos = doc.getDocument();
        int emptied = 0;
        for (Map.Entry<COSObjectKey, Long> e : new ArrayList<>(cos.getXrefTable().entrySet())) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("Conversion interrupted");
            }
            if (e.getValue() == null || e.getValue() <= 0) {
                continue;
            }
            try {
                if (cos.getObjectFromPool(e.getKey()).getObject() instanceof COSStream s) {
                    if (BrotliStreams.uses(s)) {
                        BrotliStreams.decode(s, cos);
                    }
                    // The subtype is the document's claim, so a stream labelled as an image is checked too.
                    if (EMPTIED.containsKey(s)) {
                        emptied++;
                    } else if (overflows(s)) {
                        empty(s);
                        FITS.put(s, false);
                        EMPTIED.put(s, Boolean.TRUE);
                        emptied++;
                    }
                }
            } catch (InterruptedIOException stop) {
                throw stop;
            } catch (BrotliBudget.Spent spent) {
                throw spent;
            } catch (IOException | RuntimeException broken) {
            }
        }
        if (emptied > 0) {
            Warnings.leftOut(LOG, emptied + " stream(s) inflate past " + (MAX_DECODED >> 20) + " MB and were left out");
        }
        return emptied;
    }

    public static boolean fits(COSStream s) {
        Boolean known = FITS.get(s);
        if (known != null) {
            if (!known) {
                Warnings.stillLeftOut(PICTURE_LEFT_OUT);
            }
            return known;
        }
        boolean fits;
        try {
            fits = !overflows(s);
        } catch (IOException e) {
            fits = false;
        }
        if (!fits) {
            Warnings.leftOut(LOG, PICTURE_LEFT_OUT);
        }
        FITS.put(s, fits);
        return fits;
    }

    static boolean inlineFits(Operator operator) throws InterruptedIOException {
        if (!"BI".equals(operator.getName()) || operator.getImageData() == null || operator.getImageParameters() == null) {
            return true;
        }
        COSDictionary params = operator.getImageParameters();
        byte[] data = operator.getImageData();
        List<COSName> filters = filters(params.getDictionaryObject(COSName.F, COSName.FILTER));
        try {
            if (overflows(filters, new ByteArrayInputStream(data), data.length, params)) {
                return false;
            }
            if (filters.size() == 1 && ("DCT".equals(filters.get(0).getName()) || COSName.DCT_DECODE.equals(filters.get(0)))) {
                Jpeg.Frame f = Jpeg.frame(data);
                return f != null && (long) f.width() * f.height() * Math.max(1, f.components()) <= MAX_DECODED;
            }
            if (filters.stream().anyMatch(StreamGuard::imageFilter)) {
                int w = params.getInt(COSName.WIDTH, params.getInt(COSName.getPDFName("W"), 0));
                int h = params.getInt(COSName.HEIGHT, params.getInt(COSName.getPDFName("H"), 0));
                return w <= 0 || h <= 0 || (long) w * h <= MAX_DECODED;
            }
            return true;
        } catch (InterruptedIOException stop) {
            throw stop;
        } catch (IOException e) {
            return true;
        }
    }

    static boolean overflows(COSStream s) throws IOException {
        List<COSName> filters = filters(s.getFilters());
        if (!COSName.IMAGE.equals(s.getDictionaryObject(COSName.SUBTYPE))
                && filters.stream().anyMatch(StreamGuard::imageFilter)) {
            return true;
        }
        if (potential(filters, s.getLength()) <= MAX_DECODED) {
            return false;
        }
        try (InputStream raw = s.createRawInputStream()) {
            return overflows(filters, raw, s.getLength(), s);
        }
    }

    static InputStream head(COSStream s, long limit) throws IOException {
        List<COSName> filters = filters(s.getFilters());
        for (COSName filter : filters) {
            if (ratio(filter) <= 0) {
                throw new IOException("Content stream filter " + filter.getName() + " is not scanned");
            }
        }
        InputStream data = s.createRawInputStream();
        for (int i = 0; i < filters.size(); i++) {
            boolean last = i == filters.size() - 1;
            Capped out = new Capped(true, Math.min(limit + 1, MAX_DECODED));
            try (InputStream in = data) {
                FilterFactory.INSTANCE.getFilter(filters.get(i)).decode(in, out, s, i);
            } catch (Full full) {
                if (!last) {
                    throw full;
                }
            }
            data = out.input();
        }
        return data;
    }

    private static double potential(List<COSName> filters, long length) {
        double most = Math.max(0, length);
        int stages = 0;
        while (stages < filters.size() && ratio(filters.get(stages)) > 0) {
            most *= ratio(filters.get(stages++));
        }
        return stages == 0 ? 0 : most;
    }

    private static boolean overflows(List<COSName> filters, InputStream raw, long length, COSDictionary params)
            throws IOException {
        if (potential(filters, length) <= MAX_DECODED) {
            return false;
        }
        int stages = 0;
        while (stages < filters.size() && ratio(filters.get(stages)) > 0) {
            stages++;
        }
        InputStream data = raw;
        try {
            for (int i = 0; i < stages; i++) {
                Filter filter = FilterFactory.INSTANCE.getFilter(filters.get(i));
                boolean last = i == stages - 1;
                Capped out = new Capped(!last);
                filter.decode(data, out, params, i);
                data = last ? InputStream.nullInputStream() : out.input();
            }
            return false;
        } catch (Full full) {
            return true;
        } catch (InterruptedIOException stop) {
            throw stop;
        } catch (IOException broken) {
            return false;
        }
    }

    private static boolean imageFilter(COSName filter) {
        return switch (filter.getName()) {
            case "JBIG2Decode", "JBIG2", "JPXDecode", "JPX", "DCTDecode", "DCT", "CCITTFaxDecode",
                    "CCF" -> true;
            default -> false;
        };
    }

    private static double ratio(COSName filter) {
        return switch (filter.getName()) {
            case "FlateDecode", "Fl" -> 1032;
            case "LZWDecode", "LZW" -> 4096;
            case "RunLengthDecode", "RL" -> 128;
            case "ASCIIHexDecode", "AHx", "ASCII85Decode", "A85" -> 1;
            default -> 0;
        };
    }

    private static List<COSName> filters(COSBase f) {
        List<COSName> out = new ArrayList<>();
        if (f instanceof COSName n) {
            out.add(n);
        } else if (f instanceof COSArray a) {
            for (COSBase b : a) {
                if (b instanceof COSName n) {
                    out.add(n);
                }
            }
        }
        return out;
    }

    private static void empty(COSStream s) throws IOException {
        s.removeItem(COSName.FILTER);
        s.removeItem(COSName.DECODE_PARMS);
        s.createRawOutputStream().close();
    }

    private static final class Capped extends OutputStream {

        private static final int FIRST_CHUNK = 8 << 10;

        private static final int LAST_CHUNK = 1 << 20;

        private final List<byte[]> kept;
        private final long cap;
        private long written;
        private int used;

        Capped(boolean keep) {
            this(keep, MAX_DECODED);
        }

        Capped(boolean keep, long cap) {
            this.kept = keep ? new ArrayList<>() : null;
            this.cap = cap;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            int room = (int) Math.min(len, cap - written);
            if (kept != null && room > 0) {
                keep(b, off, room);
            }
            written += len;
            if (written > cap) {
                throw new Full();
            }
        }

        private void keep(byte[] b, int off, int len) {
            while (len > 0) {
                if (kept.isEmpty() || used == kept.get(kept.size() - 1).length) {
                    long held = Math.min(written, LAST_CHUNK);
                    kept.add(new byte[(int) Math.max(FIRST_CHUNK, held)]);
                    used = 0;
                }
                byte[] chunk = kept.get(kept.size() - 1);
                int n = Math.min(len, chunk.length - used);
                System.arraycopy(b, off, chunk, used, n);
                used += n;
                off += n;
                len -= n;
            }
        }

        InputStream input() {
            List<InputStream> parts = new ArrayList<>();
            for (int i = 0; i < kept.size(); i++) {
                byte[] chunk = kept.get(i);
                parts.add(new ByteArrayInputStream(chunk, 0, i == kept.size() - 1 ? used : chunk.length));
            }
            return new SequenceInputStream(Collections.enumeration(parts));
        }
    }

    private static final class Full extends IOException {
        Full() {
            super("Stream inflates past the limit");
        }
    }
}
