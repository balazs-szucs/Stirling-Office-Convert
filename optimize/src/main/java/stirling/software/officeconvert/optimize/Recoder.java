package stirling.software.officeconvert.optimize;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;

import stirling.software.officeconvert.extract.BrotliBudget;
import stirling.software.officeconvert.extract.PdfFiles;

final class Recoder {

    static final long MAX_DECODED_BYTES = Math.max(16L << 20,
            Math.min(256L << 20, Runtime.getRuntime().maxMemory() / 16));

    static final long MAX_RAW_BYTES = MAX_DECODED_BYTES;

    private static final COSName DL = COSName.getPDFName("DL");

    private static final COSName LENGTH1 = COSName.getPDFName("Length1");

    private static final COSName DCT_ABBREVIATION = COSName.getPDFName("DCT");

    enum Kind {
        CONTENT, PAGE_CONTENT, IMAGE, KEEP, TRUETYPE, OTHER
    }

    record Plan(byte[] data, Map<COSName, COSBase> replace, boolean recoded) {}

    private record Candidate(byte[] data, List<COSName> filters, List<COSBase> parms, long cost) {}

    private Recoder() {}

    static COSBase resolve(COSBase b) {
        return b instanceof org.apache.pdfbox.cos.COSObject o ? o.getObject() : b;
    }

    record Job(byte[] raw, Kind kind, List<COSName> filters, List<COSBase> parms, boolean chained,
            Predictors.Layout image, int rows, BrotliBudget budget) {}

    static Job prepare(COSStream s, Kind kind, Predictors.Layout image, BrotliBudget budget) throws IOException {
        if (s.getLength() > MAX_RAW_BYTES) {
            return null;
        }
        byte[] raw;
        try (InputStream in = s.createRawInputStream()) {
            raw = upTo(in, (int) MAX_RAW_BYTES + 1, s.getLength());
        }
        if (raw.length > MAX_RAW_BYTES) {
            return null;
        }
        List<COSName> filters = new ArrayList<>();
        List<COSBase> parms = new ArrayList<>();
        boolean chained = !s.containsKey(COSName.F) && chain(s, filters, parms);
        for (COSBase p : parms) {
            if (resolve(p) instanceof COSDictionary d) {
                for (COSBase v : d.getValues()) {
                    resolve(v);
                }
            }
        }
        return new Job(raw, kind, filters, parms, chained, image, imageRows(s), budget);
    }

    static Plan plan(Job job, PdfOptimizer.Effort effort) throws IOException {
        return plan(job, effort, MAX_DECODED_BYTES);
    }

    static Plan plan(Job job, PdfOptimizer.Effort effort, long limit) throws IOException {
        byte[] raw = job.raw;
        Kind kind = job.kind;
        Predictors.Layout image = job.image;
        List<COSName> filters = job.filters;
        List<COSBase> parms = job.parms;
        if (kind == Kind.KEEP && job.filters.isEmpty() && job.chained) {
            byte[] trimmed = Xmp.withoutPadding(raw);
            if (trimmed != raw) {
                Map<COSName, COSBase> replace = new LinkedHashMap<>();
                replace.put(DL, null);
                replace.put(COSName.LENGTH, COSInteger.get(trimmed.length));
                return new Plan(trimmed, replace, true);
            }
        }
        if (!job.chained || kind == Kind.KEEP && !filters.contains(Filters.BROTLI_DECODE)) {
            return job.chained ? keptOriginal(raw, filters, parms, job) : original(raw);
        }
        byte[] data = raw;
        int peeled = 0;
        try {
            while (peeled < filters.size() && Filters.generalized(filters.get(peeled))) {
                COSBase p = resolve(parms.get(peeled));
                data = Filters.decode(filters.get(peeled), p instanceof COSDictionary d ? d : null, data,
                        Math.min(limit, MAX_DECODED_BYTES), job.budget);
                peeled++;
            }
        } catch (Filters.TooLarge e) {
            // A misspelled filter must not fall through to the streamed spill, which would
            // write it back verbatim; keptOriginal either canonicalizes it or refuses.
            if (aliasPresent(filters)) {
                return keptOriginal(raw, filters, parms, job);
            }
            return new Plan(null, null, false);
        } catch (Filters.Undecodable e) {
            return keptOriginal(raw, filters, parms, job);
        }
        List<COSName> rest = filters.subList(peeled, filters.size());
        List<COSBase> restParms = parms.subList(peeled, parms.size());
        boolean tidied = false;
        if (kind == Kind.TRUETYPE && rest.isEmpty()) {
            byte[] tidy = Sfnt.tidy(data);
            if (tidy != null) {
                data = tidy;
                tidied = true;
            }
        }
        if ((kind == Kind.CONTENT || kind == Kind.PAGE_CONTENT) && rest.isEmpty()) {
            byte[] rewritten = ContentRewrite.rewrite(data, kind == Kind.PAGE_CONTENT);
            if (rewritten != null) {
                data = rewritten;
            }
            byte[] minified = Content.minify(data);
            if (minified != null && minified.length <= data.length) {
                data = minified;
            }
        }
        Candidate best = filters.subList(0, peeled).contains(Filters.BROTLI_DECODE)
                && !rest.contains(Filters.BROTLI_DECODE) ? null
                : new Candidate(raw, filters, parms, raw.length + overhead(filters, parms));
        best = better(best, candidate(data, rest, restParms));
        if (effort != PdfOptimizer.Effort.FAST && rest.size() == 1 && (COSName.DCT_DECODE.equals(rest.get(0))
                || DCT_ABBREVIATION.equals(rest.get(0)))) {
            byte[] jpeg = Jpeg.optimize(data);
            if (jpeg != null) {
                best = better(best, candidate(jpeg, rest, restParms));
            }
        }
        byte[] flateInput = data;
        List<COSName> flateFilters = with(COSName.FLATE_DECODE, rest);
        List<COSBase> flateParms = with(null, restParms);
        byte[] quick = Deflate.baseline(data, effort);
        long quickCost = quick.length + overhead(flateFilters, flateParms);
        if (rest.isEmpty() && image != null && (long) image.rowBytes() * job.rows == data.length
                && data.length > 0 && image.rowBytes() > 0) {
            int[] trials = switch (effort) {
                case FAST -> new int[] {Predictors.ADAPTIVE};
                case DEFAULT -> new int[] {Predictors.ADAPTIVE, Predictors.UP};
                case MAX -> new int[] {Predictors.ADAPTIVE, Predictors.SUB, Predictors.UP, Predictors.AVERAGE,
                        Predictors.PAETH};
            };
            List<COSBase> predictor = List.of(predictorParms(image));
            List<COSName> flate = List.of(COSName.FLATE_DECODE);
            int winner = 0;
            boolean predicts = false;
            for (int f : trials) {
                byte[] z = effort == PdfOptimizer.Effort.FAST
                        ? Deflate.baseline(Predictors.encodePng(data, image, f), effort)
                        : Predictors.deflatePng(data, image, f, Deflate.BASELINE_LEVEL);
                long cost = z.length + overhead(flate, predictor);
                if (cost < quickCost) {
                    quickCost = cost;
                    quick = z;
                    winner = f;
                    predicts = true;
                    flateFilters = flate;
                    flateParms = predictor;
                }
            }
            if (predicts) {
                flateInput = Predictors.encodePng(data, image, winner);
            }
        }
        int decodedLength = data.length;
        if (flateInput != data) {
            data = null;
        }
        byte[] flated = rest.isEmpty() ? Deflate.best(flateInput, quick, effort) : quick;
        best = better(best, candidate(flated, flateFilters, flateParms));
        if (best.data == raw) {
            return keptOriginal(raw, filters, parms, job);
        }
        Map<COSName, COSBase> replace = new LinkedHashMap<>();
        replace.put(COSName.FILTER, filterValue(canonicalFilters(best.filters, raw, filters, parms, job)));
        replace.put(COSName.DECODE_PARMS, parmsValue(best.parms));
        replace.put(DL, null);
        if (tidied) {
            replace.put(LENGTH1, COSInteger.get(decodedLength));
        }
        replace.put(COSName.LENGTH, COSInteger.get(best.data.length));
        return new Plan(best.data, replace, true);
    }

    // Same bytes as readNBytes(limit), but one buffer sized from the declared length instead of 16 KB chunks
    static byte[] upTo(InputStream in, int limit, long expected) throws IOException {
        int size = (int) Math.min(Math.min(limit, in.available()), Math.max(0, expected));
        byte[] head = new byte[size];
        int n = in.readNBytes(head, 0, size);
        if (n < size) {
            return Arrays.copyOf(head, n);
        }
        if (size == limit) {
            return head;
        }
        int next = in.read();
        if (next < 0) {
            return head;
        }
        byte[] tail = in.readNBytes(limit - size - 1);
        byte[] all = Arrays.copyOf(head, size + 1 + tail.length);
        all[size] = (byte) next;
        System.arraycopy(tail, 0, all, size + 1, tail.length);
        return all;
    }

    static byte[] decoded(COSStream s, BrotliBudget budget) throws IOException {
        if (s.getLength() > MAX_RAW_BYTES || s.containsKey(COSName.F)) {
            return null;
        }
        List<COSName> filters = new ArrayList<>();
        List<COSBase> parms = new ArrayList<>();
        if (!chain(s, filters, parms)) {
            return null;
        }
        byte[] data;
        try (InputStream in = s.createRawInputStream()) {
            data = upTo(in, (int) MAX_RAW_BYTES + 1, s.getLength());
        }
        if (data.length > MAX_RAW_BYTES) {
            return null;
        }
        try {
            for (int i = 0; i < filters.size(); i++) {
                if (!Filters.generalized(filters.get(i))) {
                    return null;
                }
                COSBase p = resolve(parms.get(i));
                data = Filters.decode(filters.get(i), p instanceof COSDictionary d ? d : null, data, MAX_DECODED_BYTES,
                        budget);
            }
        } catch (Filters.Undecodable e) {
            return null;
        }
        return data;
    }

    private static Plan original(byte[] raw) {
        Map<COSName, COSBase> replace = new LinkedHashMap<>();
        replace.put(COSName.LENGTH, COSInteger.get(raw.length));
        return new Plan(raw, replace, false);
    }

    private record Aliases(List<COSName> canonical, String alias, String canonicalAlias, boolean unknown) {}

    private static Aliases aliases(List<COSName> filters) {
        List<COSName> canonical = new ArrayList<>(filters.size());
        String alias = null;
        String canonicalAlias = null;
        boolean unknown = false;
        for (COSName f : filters) {
            COSName a = Filters.alias(f);
            COSName c = a == null ? f : a;
            canonical.add(c);
            if (a != null && alias == null) {
                alias = f.getName();
                canonicalAlias = a.getName();
            }
            unknown |= !Filters.known(c);
        }
        return new Aliases(canonical, alias, canonicalAlias, unknown);
    }

    private static boolean aliasPresent(List<COSName> filters) {
        return aliases(filters).alias() != null;
    }

    // The single kept-original write point: the stored bytes are written back as they are, so a
    // misspelled filter name would be too. When a name is only a case variant of a known filter,
    // the data must decode under the canonical chain before the name is corrected; when it does
    // not, the optimize is refused instead of emitting a PDF strict readers cannot open. Streams
    // with no misspelling, and streams naming a filter nobody knows, keep the stored bytes and
    // their names exactly as before. Validation decodes up to the full limit rather than the
    // caller's windowed one, so a refusal is never an artefact of the smaller window.
    private static Plan keptOriginal(byte[] raw, List<COSName> filters, List<COSBase> parms, Job job)
            throws IOException {
        Aliases aliases = aliases(filters);
        if (aliases.alias() == null || aliases.unknown()) {
            return original(raw);
        }
        verify(raw, aliases, parms, job);
        Map<COSName, COSBase> replace = new LinkedHashMap<>();
        replace.put(COSName.FILTER, filterValue(aliases.canonical()));
        replace.put(COSName.LENGTH, COSInteger.get(raw.length));
        return new Plan(raw, replace, false);
    }

    // The filter names a recoded stream is written with, corrected the same way when the
    // original chain held a misspelling; unchanged otherwise.
    private static List<COSName> canonicalFilters(List<COSName> written, byte[] raw, List<COSName> filters,
            List<COSBase> parms, Job job) throws IOException {
        Aliases aliases = aliases(filters);
        if (aliases.alias() == null || aliases.unknown()) {
            return written;
        }
        verify(raw, aliases, parms, job);
        List<COSName> canonical = new ArrayList<>(written.size());
        for (COSName f : written) {
            COSName a = Filters.alias(f);
            canonical.add(a == null ? f : a);
        }
        return canonical;
    }

    private static void verify(byte[] raw, Aliases aliases, List<COSBase> parms, Job job) throws IOException {
        List<COSName> canonical = aliases.canonical();
        byte[] data = raw;
        COSDictionary surrogate = null;
        for (int i = 0; i < canonical.size(); i++) {
            PdfFiles.stopIfInterrupted();
            COSName f = canonical.get(i);
            COSBase p = i < parms.size() ? resolve(parms.get(i)) : null;
            COSDictionary pd = p instanceof COSDictionary d ? d : null;
            try {
                if (Filters.generalized(f)) {
                    data = Filters.decode(f, pd, data, MAX_DECODED_BYTES, job.budget);
                } else if (COSName.DCT_DECODE.equals(f) || COSName.DCT_DECODE_ABBREVIATION.equals(f)) {
                    if (!Filters.jpegStream(data)) {
                        throw new Filters.Undecodable("the DCTDecode data is not a complete JPEG stream");
                    }
                    break;
                } else if (COSName.JPX_DECODE.equals(f)) {
                    if (!Filters.jpxStream(data)) {
                        throw new Filters.Undecodable("the JPXDecode data is not a JPEG 2000 codestream");
                    }
                    break;
                } else if (COSName.CCITTFAX_DECODE.equals(f)
                        || COSName.CCITTFAX_DECODE_ABBREVIATION.equals(f)) {
                    if (surrogate == null) {
                        surrogate = new COSDictionary();
                        surrogate.setItem(COSName.FILTER, filterValue(canonical));
                        COSBase pv = parmsValue(parms);
                        if (pv != null) {
                            surrogate.setItem(COSName.DECODE_PARMS, pv);
                        }
                        if (job.rows > 0) {
                            surrogate.setInt(COSName.HEIGHT, job.rows);
                        }
                    }
                    data = Filters.ccitt(data, surrogate, i, MAX_DECODED_BYTES);
                } else if (COSName.JBIG2_DECODE.equals(f)) {
                    if (!Filters.jbig2Stream(data)) {
                        throw new Filters.Undecodable("the JBIG2Decode data is not a JBIG2 stream");
                    }
                    break;
                } else {
                    break;
                }
            } catch (Filters.Undecodable e) {
                throw new PdfOptimizer.InvalidFilter(aliases.alias(), aliases.canonicalAlias(), e.getMessage());
            }
        }
    }

    private static int imageRows(COSStream s) {
        return s.getInt(COSName.HEIGHT, s.getInt(COSName.H, -1));
    }

    private static Candidate better(Candidate a, Candidate b) {
        return a == null || b.cost < a.cost ? b : a;
    }

    private static Candidate candidate(byte[] data, List<COSName> filters, List<COSBase> parms) {
        return new Candidate(data, filters, parms, data.length + overhead(filters, parms));
    }

    private static <T> List<T> with(T first, List<T> rest) {
        List<T> l = new ArrayList<>(rest.size() + 1);
        l.add(first);
        l.addAll(rest);
        return l;
    }

    private static long overhead(List<COSName> filters, List<COSBase> parms) {
        if (filters.isEmpty()) {
            return 0;
        }
        long n = 7 + (filters.size() > 1 ? 2 : 0);
        for (COSName f : filters) {
            n += f.getName().length() + 1;
        }
        for (COSBase p : parms) {
            if (p instanceof COSDictionary d && d.containsKey(COSName.PREDICTOR)) {
                n += 12 + 24 + d.size() * 10L;
            } else if (p != null) {
                n += 24;
            }
        }
        return n;
    }

    static boolean chain(COSStream s, List<COSName> filters, List<COSBase> parms) {
        COSBase f = resolve(s.getItem(COSName.FILTER));
        COSBase p = resolve(s.getItem(COSName.DECODE_PARMS));
        if (f == null) {
            return p == null;
        }
        if (f instanceof COSName n) {
            if (p != null && !(p instanceof COSDictionary)) {
                return false;
            }
            filters.add(n);
            parms.add(p == null ? null : s.getItem(COSName.DECODE_PARMS));
            return true;
        }
        if (!(f instanceof COSArray a) || p != null && !(p instanceof COSArray)) {
            return false;
        }
        COSArray pa = (COSArray) p;
        for (int i = 0; i < a.size(); i++) {
            if (!(resolve(a.get(i)) instanceof COSName n)) {
                return false;
            }
            filters.add(n);
            COSBase item = pa != null && i < pa.size() ? pa.get(i) : null;
            COSBase resolved = resolve(item);
            if (resolved != null && !(resolved instanceof COSDictionary)
                    && !(resolved instanceof org.apache.pdfbox.cos.COSNull)) {
                return false;
            }
            parms.add(resolved instanceof COSDictionary ? item : null);
        }
        return true;
    }

    private static COSBase filterValue(List<COSName> filters) {
        if (filters.isEmpty()) {
            return null;
        }
        if (filters.size() == 1) {
            return filters.get(0);
        }
        COSArray a = new COSArray();
        filters.forEach(a::add);
        return a;
    }

    private static COSBase parmsValue(List<COSBase> parms) {
        boolean any = false;
        for (COSBase p : parms) {
            any |= p != null && !Syntax.absent(p);
        }
        if (!any) {
            return null;
        }
        if (parms.size() == 1) {
            return parms.get(0);
        }
        COSArray a = new COSArray();
        for (COSBase p : parms) {
            a.add(p == null ? org.apache.pdfbox.cos.COSNull.NULL : p);
        }
        return a;
    }

    static COSDictionary predictorParms(Predictors.Layout layout) {
        COSDictionary d = new COSDictionary();
        d.setInt(COSName.PREDICTOR, 15);
        if (layout.colors() != 1) {
            d.setInt(COSName.COLORS, layout.colors());
        }
        if (layout.bitsPerComponent() != 8) {
            d.setInt(COSName.BITS_PER_COMPONENT, layout.bitsPerComponent());
        }
        if (layout.columns() != 1) {
            d.setInt(COSName.COLUMNS, layout.columns());
        }
        d.setDirect(true);
        return d;
    }
}
