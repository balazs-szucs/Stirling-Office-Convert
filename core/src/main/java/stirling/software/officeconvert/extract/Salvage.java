package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSDocument;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNull;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdfparser.PDFStreamParser;
import org.apache.pdfbox.pdfwriter.COSWriter;
import org.brotli.dec.BrotliInputStream;

public final class Salvage {

    public static final long MAX_BYTES = 256L << 20;

    static final int MAX_OBJECTS = 2_000_000;

    private static final Pattern PAGE = Pattern.compile("/Type\\s*/Page(?![A-Za-z0-9])");

    private static final Pattern CATALOG = Pattern.compile("/Type\\s*/Catalog(?![A-Za-z0-9])");

    private static final Pattern PAGES_REF = Pattern.compile("/Pages\\s+(\\d+)\\s+(\\d+)\\s+R");

    private static final Pattern OBJECT_STREAM = Pattern.compile("/Type\\s*/ObjStm(?![A-Za-z0-9])");

    private static final Pattern COUNT = Pattern.compile("/N\\s+(\\d+)");

    private static final Pattern FIRST = Pattern.compile("/First\\s+(\\d+)");

    private static final int MAX_UNPACKED = 64 << 20;

    public record Rebuilt(int pages, int unpacked) {}

    private Salvage() {}

    public static Rebuilt rebuild(Path in, Path out) throws IOException {
        return rebuild(in, out, false);
    }

    public static Rebuilt rebuildEmpty(Path in, Path out, long rootOffset) throws IOException {
        if (rootOffset < 0 || Files.size(in) > MAX_BYTES) {
            return null;
        }
        try (var file = Files.newByteChannel(in)) {
            if (rootOffset >= file.size()) {
                return null;
            }
            file.position(rootOffset);
            var bytes = java.nio.ByteBuffer.allocate((int) Math.min(1 << 16, file.size() - rootOffset));
            while (bytes.hasRemaining() && file.read(bytes) >= 0) {
                PdfFiles.stopIfInterrupted();
            }
            if (!declaresPages(new String(bytes.array(), 0, bytes.position(), StandardCharsets.ISO_8859_1))) {
                return null;
            }
        }
        return rebuild(in, out, true);
    }

    private static Rebuilt rebuild(Path in, Path out, boolean emptyOnly) throws IOException {
        PdfFiles.stopIfInterrupted();
        if (Files.size(in) > MAX_BYTES) {
            return null;
        }
        byte[] data = Files.readAllBytes(in);
        String text = new String(data, StandardCharsets.ISO_8859_1);
        if (text.contains("/Encrypt")) {
            return null;
        }
        Map<Integer, Integer> generations = new java.util.HashMap<>();
        TreeMap<Integer, Integer> offsets = objects(data, generations);
        if (offsets.isEmpty()) {
            return null;
        }
        Map<Integer, String> bodies = new java.util.HashMap<>();
        Map<Integer, Long> order = new java.util.HashMap<>();
        TreeMap<Integer, String> packed = new TreeMap<>();
        scan(data, text, offsets, bodies, order, packed);
        packed.keySet().removeAll(offsets.keySet());
        if (offsets.size() + packed.size() > MAX_OBJECTS) {
            return null;
        }
        bodies.putAll(packed);
        List<Integer> pages = new ArrayList<>();
        int catalog = leaves(bodies, order, pages);
        if (pages.isEmpty()) {
            return null;
        }
        pages.sort((a, b) -> Long.compare(order.get(a), order.get(b)));
        int highest = Math.max(offsets.lastKey(), packed.isEmpty() ? 0 : packed.lastKey());
        int next = highest + 1;
        int pagesNumber = next++;
        int catalogNumber = catalog;
        int catalogGeneration = packed.containsKey(catalog) ? 0 : generations.getOrDefault(catalog, 0);
        int pagesGeneration = 0;
        if (catalog >= 0) {
            Matcher m = PAGES_REF.matcher(packed.containsKey(catalog) ? packed.get(catalog)
                    : objectText(text, offsets, catalog));
            if (m.find()) {
                try {
                    int number = Integer.parseInt(m.group(1));
                    int generation = Integer.parseInt(m.group(2));
                    if (number > 0 && number < 8_000_000 && generation >= 0 && generation < 65535
                            && number != catalog && !pages.contains(number)) {
                        pagesNumber = number;
                        pagesGeneration = generation;
                    } else {
                        catalogNumber = -1;
                    }
                } catch (NumberFormatException e) {
                    catalogNumber = -1;
                }
            } else {
                catalogNumber = -1;
            }
        }
        String inheritedFrom = packed.containsKey(pagesNumber) && pagesGeneration == 0 ? packed.get(pagesNumber)
                : generations.getOrDefault(pagesNumber, -1) == pagesGeneration && offsets.containsKey(pagesNumber)
                        ? text.substring(offsets.get(pagesNumber), Math.min(text.length(),
                                offsets.get(pagesNumber) + (1 << 16)))
                        : null;
        if (emptyOnly && !declaresPages(inheritedFrom)) {
            return null;
        }
        StringBuilder added = new StringBuilder();
        TreeMap<Integer, Long> extra = new TreeMap<>();
        long position = appendPacked(packed, pagesNumber, added, extra, data.length + 1);
        StringBuilder kids = kids(pages, packed, generations);
        String pagesObject = pagesNumber + " " + pagesGeneration + " obj\n<</Type/Pages"
                + inherited(inheritedFrom) + "/Kids[" + kids + "]/Count " + pages.size() + ">>\nendobj\n";
        extra.put(pagesNumber, position);
        added.append(pagesObject);
        position += pagesObject.length();
        if (catalogNumber < 0) {
            catalogNumber = next++;
            catalogGeneration = 0;
            String catalogObject = catalogNumber + " 0 obj\n<</Type/Catalog/Pages " + pagesNumber + " 0 R>>\nendobj\n";
            extra.put(catalogNumber, position);
            added.append(catalogObject);
            position += catalogObject.length();
        }
        TreeMap<Integer, Long> all = new TreeMap<>();
        offsets.forEach((n, o) -> all.put(n, (long) o));
        all.putAll(extra);
        int size = Math.max(all.lastKey(), next - 1) + 1;
        long xref = position;
        StringBuilder table = xrefTable(size, all, extra, generations, pagesNumber, pagesGeneration);
        table.append("trailer\n<</Size ").append(size).append("/Root ").append(catalogNumber)
                .append(' ').append(catalogGeneration).append(" R>>\nstartxref\n").append(xref).append("\n%%EOF\n");
        try (OutputStream os = Files.newOutputStream(out)) {
            os.write(data);
            os.write('\n');
            os.write(added.toString().getBytes(StandardCharsets.ISO_8859_1));
            os.write(table.toString().getBytes(StandardCharsets.ISO_8859_1));
        }
        return new Rebuilt(pages.size(), packed.size());
    }

    private static void scan(byte[] data, String text, TreeMap<Integer, Integer> offsets, Map<Integer, String> bodies,
            Map<Integer, Long> order, TreeMap<Integer, String> packed) throws IOException {
        List<Map.Entry<Integer, Integer>> byOffset = new ArrayList<>(offsets.entrySet());
        byOffset.sort(Map.Entry.comparingByValue());
        BrotliBudget budget = BrotliBudget.create();
        long[] left = {MAX_UNPACKED};
        for (int k = 0; k < byOffset.size(); k++) {
            if ((k & 1023) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            int number = byOffset.get(k).getKey();
            int start = byOffset.get(k).getValue();
            int end = k + 1 < byOffset.size() ? byOffset.get(k + 1).getValue() : data.length;
            String body = text.substring(start, Math.min(end, start + (1 << 16)));
            int stream = body.indexOf("stream");
            String head = stream >= 0 ? body.substring(0, stream) : body;
            bodies.put(number, head);
            order.put(number, (long) start << 20);
            if (stream >= 0 && left[0] > 0 && OBJECT_STREAM.matcher(head).find()) {
                unpack(data, start, Math.min(end, data.length), head, packed, order, budget, left);
            }
        }
    }

    private static int leaves(Map<Integer, String> bodies, Map<Integer, Long> order, List<Integer> pages) {
        int catalog = -1;
        for (Map.Entry<Integer, String> e : bodies.entrySet()) {
            String head = e.getValue();
            if (PAGE.matcher(head).find() && !head.contains("/Kids")) {
                pages.add(e.getKey());
            } else if (CATALOG.matcher(head).find()
                    && (catalog < 0 || order.get(e.getKey()) > order.get(catalog))) {
                catalog = e.getKey();
            }
        }
        return catalog;
    }

    private static long appendPacked(TreeMap<Integer, String> packed, int pagesNumber, StringBuilder added,
            TreeMap<Integer, Long> extra, long position) {
        for (Map.Entry<Integer, String> e : packed.entrySet()) {
            if (e.getKey() == pagesNumber) {
                continue;
            }
            String object = e.getKey() + " 0 obj\n" + e.getValue() + "\nendobj\n";
            extra.put(e.getKey(), position);
            added.append(object);
            position += object.length();
        }
        return position;
    }

    private static StringBuilder kids(List<Integer> pages, TreeMap<Integer, String> packed,
            Map<Integer, Integer> generations) {
        StringBuilder kids = new StringBuilder();
        for (int p : pages) {
            kids.append(p).append(' ').append(packed.containsKey(p) ? 0 : generations.getOrDefault(p, 0))
                    .append(" R ");
        }
        return kids;
    }

    private static StringBuilder xrefTable(int size, TreeMap<Integer, Long> all, TreeMap<Integer, Long> extra,
            Map<Integer, Integer> generations, int pagesNumber, int pagesGeneration) throws IOException {
        StringBuilder table = new StringBuilder("xref\n0 " + size + "\n0000000000 65535 f\r\n");
        for (int n = 1; n < size; n++) {
            if ((n & 1023) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            Long o = all.get(n);
            int gen = o == null ? 0 : extra.containsKey(n) ? n == pagesNumber ? pagesGeneration : 0
                    : generations.getOrDefault(n, 0);
            if (o == null) {
                table.append("0000000000 65535 f\r\n");
            } else {
                padded(table, o, 10);
                table.append(' ');
                padded(table, gen, 5);
                table.append(" n\r\n");
            }
        }
        return table;
    }

    private static boolean only(String filter, String name) {
        return filter.startsWith("/Filter/" + name) || filter.startsWith("/Filter /" + name)
                || filter.matches("(?s)/Filter\\s*\\[\\s*/" + name + "\\s*\\].*");
    }

    private static void unpack(byte[] data, int start, int end, String head, Map<Integer, String> packed,
            Map<Integer, Long> order, BrotliBudget budget, long[] left) throws IOException {
        int cap = (int) Math.min(MAX_UNPACKED, left[0]);
        Matcher n = COUNT.matcher(head);
        Matcher first = FIRST.matcher(head);
        if (!n.find() || !first.find() || head.contains("/DecodeParms") || head.contains("/DP")) {
            return;
        }
        String filter = head.contains("/Filter") ? head.substring(head.indexOf("/Filter")) : "";
        boolean flate = only(filter, "FlateDecode");
        boolean brotli = only(filter, "BrotliDecode");
        if (!filter.isEmpty() && !flate && !brotli) {
            return;
        }
        int keyword = indexOf(data, "stream", start + head.length(), end);
        if (keyword < 0) {
            return;
        }
        int from = keyword + 6;
        if (from < end && data[from] == '\r') {
            from++;
        }
        if (from < end && data[from] == '\n') {
            from++;
        }
        int stop = indexOf(data, "endstream", from, end);
        byte[] raw = java.util.Arrays.copyOfRange(data, from, stop < 0 ? end : stop);
        byte[] decoded;
        boolean complete;
        if (flate) {
            java.util.zip.Inflater inflater = new java.util.zip.Inflater();
            java.io.ByteArrayOutputStream plain = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[256];
            inflater.setInput(raw);
            try {
                while (!inflater.finished() && !inflater.needsInput() && plain.size() < cap) {
                    int got = inflater.inflate(buffer);
                    if (got == 0 && (inflater.needsDictionary() || inflater.needsInput())) {
                        break;
                    }
                    plain.write(buffer, 0, got);
                }
                complete = inflater.finished();
            } catch (java.util.zip.DataFormatException e) {
                complete = false;
            } finally {
                inflater.end();
            }
            decoded = plain.toByteArray();
        } else if (brotli) {
            decoded = brotli(raw, cap, budget);
            if (decoded == null) {
                return;
            }
            complete = true;
        } else {
            decoded = raw;
            complete = true;
        }
        left[0] -= decoded.length;
        int count;
        int offset;
        // /N and /First are read independently: either may be the damaged entry, and a
        // bad /N must not defeat recovery when the header itself is scannable.
        try {
            count = Integer.parseInt(n.group(1));
        } catch (NumberFormatException e) {
            count = -1;
        }
        try {
            offset = Integer.parseInt(first.group(1));
        } catch (NumberFormatException e) {
            offset = -1;
        }
        String content = new String(decoded, StandardCharsets.ISO_8859_1);
        List<int[]> members = null;
        if (count > 0 && count <= MAX_OBJECTS) {
            members = header(content, count, offset);
            if (members == null) {
                // /First lies (a zeroed value is common): the header holds count
                // number/offset pairs, so the first body starts right after its last token.
                int recomputed = headerEnd(content, count);
                if (recomputed > 0) {
                    members = header(content, count, recomputed);
                }
            }
        }
        if (members == null) {
            // /N lies or is unparsable: accept the pairs ending at the declared
            // /First whatever their count, then fall back to inferring both the
            // count and the first body from the monotonic pair scan.
            members = declaredHeader(content, offset, count);
        }
        if (members == null) {
            members = scannedHeader(content);
        }
        if (members == null) {
            if (count <= 0 || count > MAX_OBJECTS || offset <= 0 || offset > content.length()) {
                return;
            }
            members = new ArrayList<>();
            String[] index = content.substring(0, offset).trim().split("\\s+");
            for (int i = 0; i + 1 < index.length && members.size() < count; i += 2) {
                try {
                    int number = Integer.parseInt(index[i]);
                    int at = Integer.parseInt(index[i + 1]);
                    if (number <= 0 || number >= 8_000_000 || at < 0 || offset + (long) at > content.length()) {
                        break;
                    }
                    members.add(new int[] {number, offset + at});
                } catch (NumberFormatException e) {
                    break;
                }
            }
            if (members.isEmpty()) {
                return;
            }
        }
        for (int i = 0; i < members.size(); i++) {
            int at = members.get(i)[1];
            boolean last = i + 1 == members.size();
            if (last && !complete) {
                break;
            }
            int to = last ? content.length() : members.get(i + 1)[1];
            if (to <= at) {
                continue;
            }
            String body = content.substring(at, to).strip();
            if (!body.isEmpty() && packed.putIfAbsent(members.get(i)[0], body) == null) {
                order.put(members.get(i)[0], ((long) start << 20) + 1 + i);
            }
        }
    }

    /** The members named by the header ending at {@code offset}, or null when it does not hold exactly count sane pairs. */
    private static List<int[]> header(String content, int count, int offset) {
        if (offset <= 0 || offset > content.length()) {
            return null;
        }
        String[] index = content.substring(0, offset).trim().split("\\s+");
        if (index.length != 2 * count) {
            return null;
        }
        List<int[]> members = new ArrayList<>();
        long previous = -1;
        for (int i = 0; i < index.length; i += 2) {
            int number;
            int at;
            try {
                number = Integer.parseInt(index[i]);
                at = Integer.parseInt(index[i + 1]);
            } catch (NumberFormatException e) {
                return null;
            }
            if (number <= 0 || number >= 8_000_000 || at < previous || offset + (long) at > content.length()) {
                return null;
            }
            previous = at;
            members.add(new int[] {number, offset + at});
        }
        return members;
    }

    /** The offset just past the whitespace following the count header pairs, or -1 when the header does not scan as pairs. */
    private static int headerEnd(String content, int count) {
        int p = 0;
        long previous = -1;
        for (int token = 0; token < 2 * count; token++) {
            while (p < content.length() && whitespace(content.charAt(p))) {
                p++;
            }
            int start = p;
            while (p < content.length() && content.charAt(p) >= '0' && content.charAt(p) <= '9') {
                p++;
            }
            if (p == start || p < content.length() && !whitespace(content.charAt(p))) {
                return -1;
            }
            long value;
            try {
                value = Long.parseLong(content.substring(start, p));
            } catch (NumberFormatException e) {
                return -1;
            }
            if (token % 2 == 0) {
                if (value <= 0 || value >= 8_000_000) {
                    return -1;
                }
            } else {
                if (value < previous || value > content.length()) {
                    return -1;
                }
                previous = value;
            }
        }
        while (p < content.length() && whitespace(content.charAt(p))) {
            p++;
        }
        return p > 0 && p < content.length() ? p : -1;
    }

    /** Pairs ending exactly at {@code offset}; the count check applies only when /N reads sanely. */
    private static List<int[]> declaredHeader(String content, int offset, int count) {
        if (offset <= 0 || offset > content.length()) {
            return null;
        }
        List<int[]> pairs = new ArrayList<>();
        int at = 0;
        int lastEnd = -1;
        int previous = -1;
        while (true) {
            at = skipWhitespace(content, at);
            if (at >= offset) {
                break;
            }
            int[] number = scanUnsigned(content, at);
            if (number == null || number[1] > offset) {
                return null;
            }
            at = skipWhitespace(content, number[1]);
            if (at >= offset) {
                return null;
            }
            int[] where = scanUnsigned(content, at);
            if (where == null || where[1] > offset) {
                return null;
            }
            at = where[1];
            lastEnd = at;
            if (number[0] <= 0 || number[0] >= 8_000_000 || where[0] < previous
                    || offset + (long) where[0] > content.length()) {
                return null;
            }
            previous = where[0];
            pairs.add(new int[] {number[0], where[0]});
        }
        if (pairs.isEmpty() || lastEnd < 0 || skipWhitespace(content, lastEnd) != offset) {
            return null;
        }
        if (count > 0 && count <= MAX_OBJECTS && pairs.size() != count) {
            return null;
        }
        List<int[]> members = new ArrayList<>(pairs.size());
        for (int[] pair : pairs) {
            members.add(new int[] {pair[0], offset + pair[1]});
        }
        return members;
    }

    /** Count and first body inferred from the pair scan alone: offsets are monotonic from 0. */
    private static List<int[]> scannedHeader(String content) {
        List<int[]> pairs = new ArrayList<>();
        int base = -1;
        int at = 0;
        int previous = -1;
        while (pairs.size() < MAX_OBJECTS) {
            int start = skipWhitespace(content, at);
            int[] number = scanUnsigned(content, start);
            if (number == null) {
                break;
            }
            int[] where = scanUnsigned(content, skipWhitespace(content, number[1]));
            if (where == null) {
                break;
            }
            int end = skipWhitespace(content, where[1]);
            if (number[0] <= 0 || number[0] >= 8_000_000 || where[0] < previous
                    || (pairs.isEmpty() && where[0] != 0) || end + (long) where[0] >= content.length()) {
                break;
            }
            previous = where[0];
            pairs.add(new int[] {number[0], where[0]});
            base = end;
            at = where[1];
        }
        if (base < 0 || pairs.isEmpty()) {
            return null;
        }
        List<int[]> members = new ArrayList<>(pairs.size());
        for (int[] pair : pairs) {
            members.add(new int[] {pair[0], base + pair[1]});
        }
        return members;
    }

    private static int[] scanUnsigned(String content, int from) {
        if (from < 0 || from >= content.length()) {
            return null;
        }
        long value = 0;
        int at = from;
        while (at < content.length()) {
            char c = content.charAt(at);
            if (c < '0' || c > '9') {
                break;
            }
            value = value * 10 + (c - '0');
            if (value > Integer.MAX_VALUE) {
                return null;
            }
            at++;
        }
        return at == from ? null : new int[] {(int) value, at};
    }

    private static int skipWhitespace(String content, int from) {
        int at = from;
        while (at < content.length() && whitespace(content.charAt(at))) {
            at++;
        }
        return at;
    }

    private static int indexOf(byte[] data, String word, int from, int end) {
        byte[] w = word.getBytes(StandardCharsets.ISO_8859_1);
        outer:
        for (int i = Math.max(0, from); i + w.length <= end; i++) {
            for (int k = 0; k < w.length; k++) {
                if (data[i + k] != w[k]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static String objectText(String text, TreeMap<Integer, Integer> offsets, int number) {
        int start = offsets.get(number);
        int end = text.indexOf("endobj", start);
        return text.substring(start, end < 0 ? Math.min(text.length(), start + 4096) : end);
    }

    private static void padded(StringBuilder out, long value, int width) {
        String digits = Long.toString(value);
        for (int i = digits.length(); i < width; i++) {
            out.append('0');
        }
        out.append(digits);
    }

    private static boolean declaresPages(String text) {
        if (text == null) {
            return false;
        }
        int end = Math.min(text.length(), 1 << 16);
        int start = text.indexOf("<<");
        if (start < 0 || start >= end) {
            return false;
        }
        byte[] data = text.substring(start, end).getBytes(StandardCharsets.ISO_8859_1);
        try (DictionaryParser parser = new DictionaryParser(data)) {
            return parser.read().getInt(COSName.COUNT, 0) > 0;
        } catch (IOException | RuntimeException invalid) {
            return false;
        }
    }

    private static String inherited(String text) {
        if (text == null) {
            return "";
        }
        int end = Math.min(text.length(), 1 << 16);
        int start = text.indexOf("<<");
        if (start < 0 || start >= end) {
            return "";
        }
        byte[] data = text.substring(start, end).getBytes(StandardCharsets.ISO_8859_1);
        try (DictionaryParser parser = new DictionaryParser(data)) {
            COSDictionary source = parser.read();
            COSDictionary values = new COSDictionary();
            for (COSName name : new COSName[] {COSName.RESOURCES, COSName.MEDIA_BOX, COSName.CROP_BOX, COSName.ROTATE}) {
                values.setItem(name, source.getItem(name));
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            write(values, out, 0);
            String dictionary = out.toString(StandardCharsets.ISO_8859_1).strip();
            return dictionary.substring(2, dictionary.length() - 2);
        } catch (IOException | RuntimeException invalid) {
            return "";
        }
    }

    public static final class DictionaryParser extends PDFStreamParser implements AutoCloseable {

        public DictionaryParser(byte[] data) {
            super(data);
            document = new COSDocument();
        }

        public COSDictionary read() throws IOException {
            return parseCOSDictionary(false);
        }

        public long position() throws IOException {
            return source.getPosition();
        }

        @Override
        public void close() throws IOException {
            try {
                document.close();
            } finally {
                super.close();
            }
        }
    }

    private static TreeMap<Integer, Integer> objects(byte[] d, Map<Integer, Integer> generations) throws IOException {
        TreeMap<Integer, Integer> found = new TreeMap<>();
        for (int i = 0; i + 3 <= d.length; i++) {
            if ((i & 4095) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            if (d[i] != 'o' || d[i + 1] != 'b' || d[i + 2] != 'j') {
                continue;
            }
            if (i + 3 < d.length && regular(d[i + 3] & 0xFF)) {
                continue;
            }
            int p = i - 1;
            if (p < 0 || !whitespace(d[p] & 0xFF)) {
                continue;
            }
            while (p >= 0 && whitespace(d[p] & 0xFF)) {
                p--;
            }
            int genEnd = p;
            while (p >= 0 && d[p] >= '0' && d[p] <= '9') {
                p--;
            }
            if (p == genEnd || p < 0 || !whitespace(d[p] & 0xFF) || genEnd - p > 5) {
                continue;
            }
            int genStart = p + 1;
            while (p >= 0 && whitespace(d[p] & 0xFF)) {
                p--;
            }
            int numEnd = p;
            while (p >= 0 && d[p] >= '0' && d[p] <= '9') {
                p--;
            }
            if (p == numEnd || numEnd - p > 9 || p >= 0 && regular(d[p] & 0xFF)) {
                continue;
            }
            int number = Integer.parseInt(new String(d, p + 1, numEnd - p, StandardCharsets.ISO_8859_1));
            int gen = Integer.parseInt(new String(d, genStart, genEnd - genStart + 1, StandardCharsets.ISO_8859_1));
            if (number > 0 && number < 8_000_000 && gen < 65535) {
                found.put(number, p + 1);
                generations.put(number, gen);
                if (found.size() > MAX_OBJECTS) {
                    return new TreeMap<>();
                }
            }
        }
        return found;
    }

    static byte[] brotli(byte[] raw, int cap, BrotliBudget budget) throws IOException {
        java.io.ByteArrayOutputStream plain = new java.io.ByteArrayOutputStream();
        try (BrotliInputStream z = new BrotliInputStream(new java.io.ByteArrayInputStream(raw))) {
            byte[] buffer = new byte[1 << 16];
            int n;
            while ((n = z.read(buffer, 0, buffer.length)) > 0) {
                PdfFiles.stopIfInterrupted();
                if (plain.size() + (long) n > cap || !budget.take(n)) {
                    return null;
                }
                plain.write(buffer, 0, n);
            }
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            return null;
        }
        return plain.toByteArray();
    }

    private static void write(COSBase value, OutputStream out, int depth) throws IOException {
        if (depth > 64) {
            throw new IOException("nested too deeply");
        }
        if (value instanceof COSObject ref) {
            out.write((ref.getKey().getNumber() + " " + ref.getKey().getGeneration() + " R ")
                    .getBytes(StandardCharsets.ISO_8859_1));
        } else if (value instanceof COSDictionary d) {
            out.write("<<".getBytes(StandardCharsets.ISO_8859_1));
            for (Map.Entry<COSName, COSBase> e : d.entrySet()) {
                if (e.getValue() != null) {
                    e.getKey().writePDF(out);
                    out.write(' ');
                    write(e.getValue(), out, depth + 1);
                }
            }
            out.write(">>".getBytes(StandardCharsets.ISO_8859_1));
        } else if (value instanceof COSArray a) {
            out.write('[');
            for (COSBase item : a) {
                write(item, out, depth + 1);
            }
            out.write(']');
        } else if (value instanceof COSName name) {
            name.writePDF(out);
        } else if (value instanceof COSString text) {
            COSWriter.writeString(text, out);
        } else if (value instanceof COSInteger n) {
            n.writePDF(out);
        } else if (value instanceof COSFloat n) {
            n.writePDF(out);
        } else if (value instanceof COSBoolean b) {
            b.writePDF(out);
        } else {
            COSNull.NULL.writePDF(out);
        }
        out.write(' ');
    }

    private static boolean whitespace(int c) {
        return c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32;
    }

    private static boolean regular(int c) {
        return !whitespace(c) && c != '(' && c != ')' && c != '<' && c != '>' && c != '[' && c != ']' && c != '{'
                && c != '}' && c != '/' && c != '%';
    }
}
