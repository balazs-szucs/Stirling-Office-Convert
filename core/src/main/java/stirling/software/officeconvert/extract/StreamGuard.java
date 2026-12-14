package stirling.software.officeconvert.extract;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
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
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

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

    private static final Map<COSStream, Boolean> PROBED = Collections.synchronizedMap(new WeakHashMap<>());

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

    // Damage is judged only for a stream the conversion is about to decode as content,
    // and only once for it: decoding every stream at open cost a second full pass over
    // the document and flagged streams the conversion never reads.
    static void probe(COSStream s) throws InterruptedIOException {
        if (PROBED.containsKey(s)) {
            return;
        }
        boolean damaged;
        try {
            damaged = isDamaged(s);
        } catch (InterruptedIOException stop) {
            throw stop;
        } catch (IOException | RuntimeException broken) {
            damaged = false;
        }
        PROBED.put(s, damaged);
        if (damaged) {
            Warnings.leftOut(LOG, "A content stream is damaged; only the content before the damage is kept");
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

    private static final long MAX_CHECKED_RAW = 64L << 20;

    // The stock filters return the decoded prefix of a damaged stream as if it were whole,
    // so a stream that breaks off would lose its tail without a word. Only a real decode
    // failure names the loss here: a deflate error or a break inside a block, an LZW code
    // the table cannot hold, a run past the bytes, an ASCII85 character the reader rejects.
    // A missing trailer is not a failure (no Adler-32 check, no LZW end code, no finished
    // deflate block required), and an unknown filter is skipped rather than called damaged:
    // the files that carry one are handled, or not, by the paths that meet it.
    // The prefix itself is still read and used, as before.
    private static boolean isDamaged(COSStream s) throws IOException {
        if (s.getDictionaryObject(COSName.getPDFName("F")) != null
                || s.getDictionaryObject(COSName.getPDFName("FFilter")) != null) {
            return true;
        }
        List<COSName> filters = filters(s.getFilters());
        if (filters.isEmpty() || COSName.IMAGE.equals(s.getDictionaryObject(COSName.SUBTYPE))) {
            return false;
        }
        for (COSName filter : filters) {
            if ("BrotliDecode".equals(filter.getName())) {
                return false;
            }
            try {
                FilterFactory.INSTANCE.getFilter(filter);
            } catch (IOException unknown) {
                return false;
            }
        }
        if (s.getLength() > MAX_CHECKED_RAW) {
            return false;
        }
        byte[] data;
        try (InputStream raw = s.createRawInputStream()) {
            data = raw.readAllBytes();
        } catch (InterruptedIOException stop) {
            throw stop;
        } catch (IOException | RuntimeException broken) {
            return true;
        }
        if (data.length == 0 || data.length > MAX_CHECKED_RAW) {
            return false;
        }
        for (int i = 0; i < filters.size(); i++) {
            COSName filter = filters.get(i);
            COSDictionary parms = decodeParms(s, i);
            switch (filter.getName()) {
                case "FlateDecode", "Fl" -> {
                    if (inflateBroken(data)) {
                        return true;
                    }
                }
                case "LZWDecode", "LZW" -> {
                    if (!lzwValid(data, parms == null || parms.getInt(COSName.EARLY_CHANGE, 1) != 0)) {
                        return true;
                    }
                }
                case "RunLengthDecode", "RL" -> {
                    if (!runLengthValid(data)) {
                        return true;
                    }
                }
                case "ASCII85Decode", "A85" -> {
                    if (!ascii85Valid(data)) {
                        return true;
                    }
                }
                case "ASCIIHexDecode", "AHx" -> {
                }
                default -> {
                    return false;
                }
            }
            if (i + 1 < filters.size()) {
                data = decodedStage(s, filter, data, parms, i);
                if (data == null) {
                    return true;
                }
            }
        }
        return false;
    }

    private static byte[] decodedStage(COSStream s, COSName filter, byte[] data, COSDictionary parms, int index)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            FilterFactory.INSTANCE.getFilter(filter).decode(new ByteArrayInputStream(data), out, s, index);
        } catch (InterruptedIOException stop) {
            throw stop;
        } catch (IOException | RuntimeException e) {
            return null;
        }
        if (out.size() > MAX_CHECKED_RAW) {
            return null;
        }
        return out.toByteArray();
    }

    private static COSDictionary decodeParms(COSStream s, int index) {
        COSBase parms = s.getDictionaryObject(COSName.getPDFName("DP"), COSName.DECODE_PARMS);
        if (parms instanceof COSDictionary d) {
            return index == 0 ? d : null;
        }
        if (parms instanceof COSArray a && index < a.size()
                && a.getObject(index) instanceof COSDictionary d) {
            return d;
        }
        return null;
    }

    // No trailer is consulted. A stream that runs out of input unfinished is only broken
    // when it also breaks inside a block: one that ended at a block boundary (the sync
    // flush many writers stop at, without a final block) is completed by an appended
    // empty final block, byte pair 03 00, without producing any further output.
    private static boolean inflateBroken(byte[] data) {
        Inflater inflater = new Inflater(true);
        int skip = Math.min(2, data.length);
        inflater.setInput(data, skip, data.length - skip);
        byte[] buffer = new byte[8192];
        try {
            while (!inflater.finished()) {
                if (inflater.needsInput()) {
                    inflater.setInput(new byte[] {3, 0});
                    while (!inflater.finished() && !inflater.needsInput()) {
                        int extra = inflater.inflate(buffer);
                        if (extra != 0 || (!inflater.finished() && !inflater.needsInput())) {
                            return true;
                        }
                    }
                    return !inflater.finished();
                }
                int got = inflater.inflate(buffer);
                if (got == 0 && !inflater.finished() && !inflater.needsInput()) {
                    return true;
                }
            }
            return false;
        } catch (DataFormatException e) {
            return true;
        } finally {
            inflater.end();
        }
    }

    private static boolean lzwValid(byte[] data, boolean earlyChange) {
        int bits = data.length * 8;
        int at = 0;
        int width = 9;
        int table = 258;
        boolean previous = false;
        while (true) {
            if (at + width > bits) {
                // No end code: the codes that are there decoded cleanly, and the
                // stock reader keeps exactly those, so the stream is not called damaged.
                return true;
            }
            int code = 0;
            for (int b = 0; b < width; b++) {
                int p = at + b;
                code = code << 1 | (data[p >> 3] >> (7 - (p & 7)) & 1);
            }
            at += width;
            if (code == 256) {
                table = 258;
                width = 9;
                previous = false;
                continue;
            }
            if (code == 257) {
                return true;
            }
            if (code > table || code == table && !previous) {
                return false;
            }
            if (previous) {
                table++;
            }
            previous = true;
            int grown = table + (earlyChange ? 1 : 0);
            width = grown >= 2048 ? 12 : grown >= 1024 ? 11 : grown >= 512 ? 10 : 9;
        }
    }

    // The stock ASCII85 reader rejects a character outside '!'..'u' (with 'z' shorthand),
    // but as the last stage of a chain nothing downstream notices the break. Mirroring its
    // alphabet names an invalid character mid-stream; whitespace, a missing '~>' and a
    // trailing partial group are tolerated exactly as the stock reader tolerates them.
    private static boolean ascii85Valid(byte[] data) {
        int i = 0;
        while (true) {
            i = skip85Space(data, i);
            if (i >= data.length || data[i] == '~') {
                return true;
            }
            if (data[i] == 'z') {
                i++;
                continue;
            }
            for (int k = 0; k < 5; k++) {
                i = skip85Space(data, i);
                if (i >= data.length || data[i] == '~') {
                    return true;
                }
                int c = data[i++] & 0xFF;
                if (c < '!' || (c > 'u' && c != 'z')) {
                    return false;
                }
            }
        }
    }

    private static int skip85Space(byte[] data, int i) {
        while (i < data.length && (data[i] == ' ' || data[i] == '\n' || data[i] == '\r')) {
            i++;
        }
        return i;
    }

    private static boolean runLengthValid(byte[] data) {
        int i = 0;
        while (i < data.length) {
            int header = data[i++] & 0xFF;
            if (header == 128) {
                return true;
            }
            if (header <= 127) {
                if (data.length - i < header + 1) {
                    return false;
                }
                i += header + 1;
            } else {
                if (i >= data.length) {
                    return false;
                }
                i++;
            }
        }
        return true;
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
