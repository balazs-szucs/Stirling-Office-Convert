package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Detects incremental files whose newest xref entries resolve an object to an
 * earlier revision than the last one physically present. A metadata editor
 * that appends an update and records entry offsets before an XMP packet grows
 * (or reuses the base offsets) leaves entries that still land on a valid
 * object header, so the parser follows them literally and silently reads the
 * old revision: stale document info and XMP in the converted output. When
 * that pattern is found, {@link #correctedIfStale(Path)} returns the file
 * bytes plus an appended corrective xref section naming the last revision of
 * each stale object; the original objects are untouched. Files whose newest
 * startxref does not land on a classic xref table are left alone: the
 * parser's own scan recovery already handles a wrong startxref.
 */
final class StaleXref {

    /** Correction materialises the file on the heap; refuse absurd inputs. */
    static final long MAX_BYTES = 256L << 20;

    private static final Pattern OBJECT_HEADER = Pattern.compile("(\\d+) (\\d+) obj\\b");
    private static final Pattern PREV_REF = Pattern.compile("/Prev\\s+(\\d+)");
    private static final int WINDOW_BYTES = 65536;

    private StaleXref() {}

    private record ObjRef(int number, int generation, int offset) {}

    /**
     * Returns corrected bytes when the file at {@code pdf} carries an
     * incremental update whose xref chain resolves some object away from its
     * last revision on disk, or {@code null} when there is nothing to correct
     * (single revision, xref stream, oversized input, or healthy entries).
     */
    static byte[] correctedIfStale(Path pdf) throws IOException {
        long size;
        try {
            size = Files.size(pdf);
        } catch (IOException e) {
            return null;
        }
        if (size < 16 || size > MAX_BYTES || !hasIncrementalChain(pdf, size)) {
            return null;
        }
        byte[] data = Files.readAllBytes(pdf);
        return correctedIfStale(data);
    }

    /**
     * Cheap gate: the newest classic xref section is followed by a trailer with
     * {@code /Prev}, i.e. the file carries incremental updates. Reads at most
     * two small windows; never scans the whole input.
     */
    static boolean hasIncrementalChain(Path pdf, long size) throws IOException {
        try (FileChannel channel = FileChannel.open(pdf, StandardOpenOption.READ)) {
            int tailLen = (int) Math.min(size, WINDOW_BYTES);
            String tailText = new String(readWindow(channel, size - tailLen, tailLen),
                    StandardCharsets.ISO_8859_1);
            int at = tailText.lastIndexOf("startxref");
            if (at < 0) {
                return false;
            }
            long offset = parseLongAt(tailText, at + "startxref".length());
            if (offset < 0 || offset >= size) {
                return false;
            }
            int len = (int) Math.min(WINDOW_BYTES, size - offset);
            String window = new String(readWindow(channel, offset, len), StandardCharsets.ISO_8859_1);
            return trailerHasPrev(window);
        }
    }

    private static byte[] readWindow(FileChannel channel, long position, int length) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(length);
        channel.position(position);
        while (buffer.hasRemaining()) {
            PdfFiles.stopIfInterrupted();
            if (channel.read(buffer) < 0) {
                break;
            }
        }
        byte[] bytes = new byte[buffer.position()];
        buffer.flip();
        buffer.get(bytes);
        return bytes;
    }

    private static boolean trailerHasPrev(String xrefWindow) {
        if (!xrefWindow.startsWith("xref")) {
            return false;
        }
        int at = xrefWindow.indexOf("trailer");
        if (at < 0) {
            return false;
        }
        String snippet = xrefWindow.substring(at, Math.min(xrefWindow.length(), at + 8192));
        return PREV_REF.matcher(snippet).find();
    }

    /** Resolved offsets from following the classic xref chain newest-first, plus the newest trailer dict. */
    private record Chain(Map<Integer, long[]> resolved, String newestDictPrefix, long newestXrefOffset, int length) {}

    private static Chain parseChain(String text) throws InterruptedIOException {
        long startxref = parseLongAt(text, lastStartxrefAt(text));
        if (startxref < 0) {
            return null;
        }
        Map<Integer, long[]> resolved = new LinkedHashMap<>();
        Set<Long> visited = new HashSet<>();
        String newestDictPrefix = null;
        long offset = startxref;
        int length = 0;
        while (offset >= 0) {
            PdfFiles.stopIfInterrupted();
            if (offset >= text.length() || !visited.add(offset)) {
                return null;
            }
            if (!text.startsWith("xref", (int) offset)) {
                return null;
            }
            length++;
            if (length > 10000) {
                return null;
            }
            int trailerAt = text.indexOf("trailer", (int) offset);
            if (trailerAt < 0) {
                return null;
            }
            String section = text.substring((int) offset + 4, trailerAt);
            String[] tokens = section.strip().isEmpty() ? new String[0] : section.strip().split("\\s+");
            int t = 0;
            try {
                while (t < tokens.length) {
                    long start = Long.parseLong(tokens[t++]);
                    long count = Long.parseLong(tokens[t++]);
                    if (start < 0 || start > Integer.MAX_VALUE || count < 0 || count > 10_000_000) {
                        return null;
                    }
                    for (long i = 0; i < count; i++) {
                        long entryOffset = Long.parseLong(tokens[t++]);
                        long generation = Long.parseLong(tokens[t++]);
                        String type = tokens[t++];
                        if (type.charAt(0) == 'n') {
                            resolved.putIfAbsent((int) (start + i), new long[] {entryOffset, generation});
                        } else if (type.charAt(0) != 'f') {
                            return null;
                        }
                    }
                }
            } catch (RuntimeException malformed) {
                return null;
            }
            int dictStart = text.indexOf("<<", trailerAt);
            int dictClose = dictStart < 0 ? -1 : text.indexOf(">>", dictStart);
            if (dictStart < 0 || dictClose < 0) {
                return null;
            }
            String dictPrefix = text.substring(dictStart, dictClose);
            if (newestDictPrefix == null) {
                newestDictPrefix = dictPrefix;
            }
            Matcher prev = PREV_REF.matcher(dictPrefix);
            offset = prev.find() ? parseLongOrMinusOne(prev.group(1)) : -1;
            if (offset == -2) {
                return null;
            }
        }
        return new Chain(resolved, newestDictPrefix, startxref, length);
    }

    static byte[] correctedIfStale(byte[] data) throws InterruptedIOException {
        if (data == null || data.length < 8 || data.length > MAX_BYTES) {
            return null;
        }
        String text = new String(data, StandardCharsets.ISO_8859_1);
        Chain chain = parseChain(text);
        if (chain == null || chain.length() < 2) {
            return null;
        }
        Map<Integer, ObjRef> stale = new TreeMap<>();
        Map<Integer, List<ObjRef>> occurrences = scanOccurrences(text);
        for (Map.Entry<Integer, long[]> entry : chain.resolved().entrySet()) {
            List<ObjRef> seen = occurrences.get(entry.getKey());
            if (seen == null || seen.isEmpty()) {
                continue;
            }
            ObjRef last = seen.get(seen.size() - 1);
            if (last.offset() != entry.getValue()[0]) {
                stale.put(entry.getKey(), last);
            }
        }
        if (stale.isEmpty()) {
            return null;
        }
        StringBuilder correction = new StringBuilder("xref\n");
        List<Integer> numbers = new ArrayList<>(stale.keySet());
        int i = 0;
        while (i < numbers.size()) {
            int start = numbers.get(i);
            int end = i;
            while (end + 1 < numbers.size() && numbers.get(end + 1) == numbers.get(end) + 1) {
                end++;
            }
            correction.append(start).append(' ').append(end - i + 1).append('\n');
            for (int k = i; k <= end; k++) {
                ObjRef ref = stale.get(numbers.get(k));
                correction.append(String.format("%010d %05d n \n", ref.offset(), ref.generation()));
            }
            i = end + 1;
        }
        String dict = chain.newestDictPrefix();
        Matcher prev = PREV_REF.matcher(dict);
        String trailerDict = prev.find()
                ? dict.substring(0, prev.start()) + "/Prev " + chain.newestXrefOffset() + " "
                        + dict.substring(prev.end())
                : dict + " /Prev " + chain.newestXrefOffset() + " ";
        correction.append("trailer\n").append(trailerDict).append(">>\n");
        byte[] correctionBytes = correction.toString().getBytes(StandardCharsets.ISO_8859_1);
        int gap = data.length > 0 && data[data.length - 1] == '\n' ? 0 : 1;
        long newXrefOffset = (long) data.length + gap;
        byte[] tail = ("startxref\n" + newXrefOffset + "\n%%EOF\n").getBytes(StandardCharsets.ISO_8859_1);
        byte[] result = new byte[data.length + gap + correctionBytes.length + tail.length];
        System.arraycopy(data, 0, result, 0, data.length);
        int at = data.length;
        if (gap == 1) {
            result[at++] = '\n';
        }
        System.arraycopy(correctionBytes, 0, result, at, correctionBytes.length);
        at += correctionBytes.length;
        System.arraycopy(tail, 0, result, at, tail.length);
        return result;
    }

    /** Every {@code N G obj} header outside stream data, in file order. */
    private static Map<Integer, List<ObjRef>> scanOccurrences(String text) throws InterruptedIOException {
        Map<Integer, List<ObjRef>> all = new LinkedHashMap<>();
        Matcher matcher = OBJECT_HEADER.matcher(text);
        int skipUntil = -1;
        int pos = 0;
        int seen = 0;
        while (matcher.find(pos)) {
            pos = matcher.end();
            if ((++seen & 1023) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            if (matcher.start() < skipUntil) {
                continue;
            }
            int number;
            int generation;
            try {
                number = Integer.parseInt(matcher.group(1));
                generation = Integer.parseInt(matcher.group(2));
            } catch (NumberFormatException ignored) {
                continue;
            }
            if (number <= 0) {
                continue;
            }
            int bodyStart = matcher.end();
            int endobj = text.indexOf("endobj", bodyStart);
            int bodyEnd = endobj == -1 ? text.length() : endobj;
            int streamKw = streamKeyword(text, bodyStart, bodyEnd);
            ObjRef ref = new ObjRef(number, generation, matcher.start());
            all.computeIfAbsent(number, n -> new ArrayList<>()).add(ref);
            if (streamKw != -1) {
                int endstream = text.indexOf("endstream", streamKw);
                skipUntil = endstream == -1 ? bodyEnd : endstream + "endstream".length();
            }
        }
        return all;
    }

    private static int streamKeyword(String text, int from, int bodyEnd) {
        int at = text.indexOf("\nstream", from);
        if (at == -1 || at >= bodyEnd) {
            at = text.indexOf("\rstream", from);
        }
        if (at == -1 || at >= bodyEnd) {
            at = indexOfWord(text, "stream", from, bodyEnd);
        }
        return at == -1 || at >= bodyEnd ? -1 : at;
    }

    private static int indexOfWord(String text, String word, int from, int limit) {
        int at = text.indexOf(word, from);
        while (at != -1 && at < limit) {
            int after = at + word.length();
            char next = after < text.length() ? text.charAt(after) : '\0';
            if (next == '\n' || next == '\r') {
                return at;
            }
            at = text.indexOf(word, at + 1);
        }
        return -1;
    }

    private static int lastStartxrefAt(String text) {
        int at = text.lastIndexOf("startxref");
        return at < 0 ? 0 : at + "startxref".length();
    }

    private static long parseLongOrMinusOne(String digits) {
        try {
            return Long.parseLong(digits);
        } catch (RuntimeException ignored) {
            return -2;
        }
    }

    private static long parseLongAt(String text, int from) {
        if (from < 0 || from >= text.length()) {
            return -1;
        }
        int i = from;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
            i++;
        }
        int start = i;
        while (i < text.length() && Character.isDigit(text.charAt(i))) {
            i++;
        }
        if (start == i) {
            return -1;
        }
        try {
            return Long.parseLong(text.substring(start, i));
        } catch (RuntimeException ignored) {
            return -1;
        }
    }
}
