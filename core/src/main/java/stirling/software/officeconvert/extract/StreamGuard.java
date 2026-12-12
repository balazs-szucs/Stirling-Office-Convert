package stirling.software.officeconvert.extract;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.util.ArrayList;
import java.util.Arrays;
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

    private static final Map<COSStream, Boolean> ASCII_DAMAGED = Collections.synchronizedMap(new WeakHashMap<>());

    private StreamGuard() {}

    public static int check(PDDocument doc) throws InterruptedIOException {
        COSDocument cos = doc.getDocument();
        int emptied = 0;
        int damaged = 0;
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
                    if (!EMPTIED.containsKey(s) && asciiDamaged(s)) {
                        damaged++;
                    }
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
        if (damaged > 0) {
            Warnings.leftOut(LOG, damaged + " stream(s) are damaged; only the data before the damage is kept");
        }
        return emptied;
    }

    private static final long MAX_ASCII_CHECKED = 64L << 20;

    // ASCII85/ASCIIHex are the filters the stock decoders mishandle silently: ASCII85 accepts
    // 'v'-'y' as digits, wraps overflow groups and throws on tab/form-feed/NUL whitespace (all
    // valid PDF whitespace), while ASCIIHex logs an invalid digit and keeps decoding misaligned.
    // A stream whose first stage is one of these is repaired in place where the stock decoder
    // would fail outright (hostile whitespace), and a non-image stream that breaks the encoding
    // (invalid character, overflow group, misplaced 'z', lone final character) is cut at the
    // damage and terminated, so the decoded prefix other readers keep is what gets read here.
    // The cut is reported through the damaged count from check(); image streams are already
    // gated by StrictFilters at their use sites and are only whitespace-repaired.
    private static boolean asciiDamaged(COSStream s) throws IOException {
        Boolean known = ASCII_DAMAGED.get(s);
        if (known != null) {
            return known;
        }
        boolean damaged = asciiDamagedUncached(s);
        ASCII_DAMAGED.put(s, damaged);
        return damaged;
    }

    private static boolean asciiDamagedUncached(COSStream s) throws IOException {
        List<COSName> filters = filters(s.getFilters());
        if (filters.isEmpty() || s.getLength() > MAX_ASCII_CHECKED) {
            return false;
        }
        byte[] data;
        try (InputStream raw = s.createRawInputStream()) {
            data = raw.readAllBytes();
        } catch (InterruptedIOException stop) {
            throw stop;
        } catch (IOException | RuntimeException broken) {
            return false;
        }
        if (data.length == 0 || data.length > MAX_ASCII_CHECKED) {
            return false;
        }
        boolean image = COSName.IMAGE.equals(s.getDictionaryObject(COSName.SUBTYPE));
        if (isAscii85(filters.get(0)) || isAsciiHex(filters.get(0))) {
            AsciiScan first = scanAscii(filters.get(0), data, true, !image);
            if (first.repaired != null) {
                try (OutputStream out = s.createRawOutputStream()) {
                    out.write(first.repaired);
                }
                data = first.repaired;
            }
            if (first.damaged) {
                return !image;
            }
            if (image) {
                return false;
            }
        } else if (image) {
            return false;
        }
        for (int i = 0; i + 1 < filters.size(); i++) {
            data = decodedStage(s, filters.get(i), data, i);
            if (data == null) {
                return true;
            }
            COSName next = filters.get(i + 1);
            if ((isAscii85(next) || isAsciiHex(next)) && scanAscii(next, data, false, false).damaged) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAscii85(COSName f) {
        return "ASCII85Decode".equals(f.getName()) || "A85".equals(f.getName());
    }

    private static boolean isAsciiHex(COSName f) {
        return "ASCIIHexDecode".equals(f.getName()) || "AHx".equals(f.getName());
    }

    private static final class AsciiScan {
        private boolean damaged;
        private byte[] repaired;
    }

    private static AsciiScan scanAscii(COSName filter, byte[] data, boolean repair, boolean truncate) {
        return isAscii85(filter) ? scanAscii85(data, repair, truncate) : scanAsciiHex(data, repair, truncate);
    }

    private static AsciiScan scanAscii85(byte[] data, boolean repair, boolean truncate) {
        AsciiScan scan = new AsciiScan();
        byte[] out = repair ? new byte[data.length + 2] : null;
        int written = 0;
        boolean changed = false;
        int at = 0;
        // Adobe framing is not PDF syntax, but other readers skip it and the stock decoder
        // chokes on '<' as a digit; dropping it repairs those streams without touching plain ones.
        if (data.length >= 2 && data[0] == '<' && data[1] == '~') {
            at = 2;
            changed = true;
        }
        int group = 0;
        int groupStart = 0;
        long value = 0;
        boolean terminated = false;
        while (at < data.length) {
            int c = data[at] & 0xFF;
            if (c == 9 || c == 12 || c == 0) {
                // PDF whitespace the stock ASCII85 decoder does not skip; a space decodes identically.
                changed = true;
                if (out != null) {
                    out[written++] = ' ';
                }
                at++;
                continue;
            }
            if (c == 10 || c == 13 || c == 32) {
                if (out != null) {
                    out[written++] = (byte) c;
                }
                at++;
                continue;
            }
            if (c == '~') {
                terminated = true;
                if (group == 1) {
                    scan.damaged = true;
                }
                break;
            }
            if (c == 'z') {
                if (group != 0) {
                    scan.damaged = true;
                    break;
                }
                if (out != null) {
                    out[written++] = 'z';
                }
                groupStart = written;
                at++;
                continue;
            }
            if (c < '!' || c > 'u') {
                scan.damaged = true;
                break;
            }
            if (group == 0) {
                groupStart = written;
            }
            value = value * 85 + (c - '!');
            group++;
            if (out != null) {
                out[written++] = (byte) c;
            }
            at++;
            if (group == 5) {
                if (value > 0xFFFFFFFFL) {
                    scan.damaged = true;
                    break;
                }
                group = 0;
                value = 0;
                groupStart = written;
            }
        }
        if (!terminated && !scan.damaged && group == 1) {
            // A lone final character carries no byte; readers flag the partial group.
            scan.damaged = true;
        }
        if (!repair) {
            return scan;
        }
        if (scan.damaged && !truncate) {
            return scan; // image streams keep their bytes for the StrictFilters gate
        }
        if (scan.damaged) {
            written = groupStart;
            out[written++] = '~';
            out[written++] = '>';
            changed = true;
        } else if (terminated) {
            int rest = Math.max(0, Math.min(data.length - at, out.length - written));
            System.arraycopy(data, at, out, written, rest);
            written += rest;
        }
        if (changed) {
            scan.repaired = Arrays.copyOf(out, written);
        }
        return scan;
    }

    private static AsciiScan scanAsciiHex(byte[] data, boolean repair, boolean truncate) {
        AsciiScan scan = new AsciiScan();
        byte[] out = repair ? new byte[data.length + 2] : null;
        int written = 0;
        boolean changed = false;
        int nibbles = 0;
        int at = 0;
        boolean terminated = false;
        while (at < data.length) {
            int c = data[at] & 0xFF;
            if (c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32) {
                // The stock decoder skips whitespace only before a byte's first digit, so
                // whitespace between the two digits of a byte misaligns everything after it.
                if ((nibbles & 1) == 1) {
                    changed = true;
                } else if (out != null) {
                    out[written++] = (byte) c;
                }
                at++;
                continue;
            }
            if (c == '>') {
                terminated = true;
                break;
            }
            if (Character.digit(c, 16) < 0) {
                scan.damaged = true;
                break;
            }
            nibbles++;
            if (out != null) {
                out[written++] = (byte) c;
            }
            at++;
        }
        if (!repair) {
            return scan;
        }
        if (scan.damaged && !truncate) {
            return scan; // image streams keep their bytes for the StrictFilters gate
        }
        if (scan.damaged) {
            if ((nibbles & 1) == 1) {
                written--; // the half byte before the damage carries no complete byte
            }
            out[written++] = '>';
            changed = true;
        } else if (terminated) {
            int rest = Math.max(0, Math.min(data.length - at, out.length - written));
            System.arraycopy(data, at, out, written, rest);
            written += rest;
        }
        if (changed) {
            scan.repaired = Arrays.copyOf(out, written);
        }
        return scan;
    }

    private static byte[] decodedStage(COSStream s, COSName filter, byte[] data, int index) throws IOException {
        Capped out = new Capped(true, MAX_ASCII_CHECKED);
        try {
            FilterFactory.INSTANCE.getFilter(filter).decode(new ByteArrayInputStream(data), out, s, index);
            try (InputStream decoded = out.input()) {
                return decoded.readAllBytes();
            }
        } catch (InterruptedIOException stop) {
            throw stop;
        } catch (IOException | RuntimeException e) {
            return null;
        }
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
            return true;
        } catch (InterruptedIOException stop) {
            throw stop;
        } catch (IOException e) {
            return true;
        }
    }

    static boolean overflows(COSStream s) throws IOException {
        List<COSName> filters = filters(s.getFilters());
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
