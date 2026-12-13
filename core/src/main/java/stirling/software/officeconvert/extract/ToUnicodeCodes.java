package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;

import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.font.PDFont;

/**
 * A length-aware reading of a font's {@code /ToUnicode} CMap.
 *
 * <p>PDFBox keeps ToUnicode mappings in maps keyed only by the integer code, split by byte
 * length, and {@code PDFont.toUnicode(int)} guesses the length from the code value (one byte
 * first). A font whose ToUnicode CMap mixes one-byte and two-byte codes therefore loses codes
 * that collide as integers (for example {@code <41>} and {@code <0041>}), and the code splitting
 * done from the {@code /Encoding} CMap cannot see a mixed ToUnicode codespace at all. This class
 * keeps the codespace ranges and the mappings keyed by (length, code), so extraction can split a
 * shown string by longest codespace match and look each code up at the length it was written
 * with. Overlapping {@code bfchar}/{@code bfrange} entries are resolved in favour of the later
 * entry, matching FontBox's map-put behaviour.
 */
final class ToUnicodeCodes {

    private static final int MAX_STREAM = 4 << 20;
    private static final int MAX_ENTRIES = 1 << 20;

    private static final Map<COSDictionary, Optional<ToUnicodeCodes>> CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    private record Range(int length, long lo, long hi) {}

    private record Name(String value) {}

    private final List<Range> ranges;
    private final Map<Long, String> unicode;
    private final int minLength;
    private final int maxLength;
    private final boolean mixedLengths;

    private ToUnicodeCodes(List<Range> ranges, Map<Long, String> unicode) {
        this.ranges = ranges;
        this.unicode = unicode;
        int min = Integer.MAX_VALUE;
        int max = 0;
        Set<Integer> lengths = new HashSet<>();
        for (Range range : ranges) {
            min = Math.min(min, range.length());
            max = Math.max(max, range.length());
        }
        for (long key : unicode.keySet()) {
            int length = (int) (key >>> 32);
            lengths.add(length);
            min = Math.min(min, length);
            max = Math.max(max, length);
        }
        this.minLength = min == Integer.MAX_VALUE ? 0 : min;
        this.maxLength = max;
        this.mixedLengths = lengths.size() > 1;
    }

    /**
     * Returns the parsed ToUnicode codespace, or {@code null} when the font has none worth using.
     */
    static ToUnicodeCodes of(PDFont font) {
        COSDictionary dict = font.getCOSObject();
        synchronized (CACHE) {
            Optional<ToUnicodeCodes> known = CACHE.get(dict);
            if (known != null) {
                return known.orElse(null);
            }
        }
        ToUnicodeCodes parsed = parseFont(dict);
        synchronized (CACHE) {
            CACHE.put(dict, Optional.ofNullable(parsed));
        }
        return parsed;
    }

    private static ToUnicodeCodes parseFont(COSDictionary dict) {
        COSBase base = dict.getDictionaryObject(COSName.TO_UNICODE);
        if (!(base instanceof COSStream stream)) {
            return null;
        }
        byte[] data;
        try (InputStream in = stream.createInputStream()) {
            data = in.readNBytes(MAX_STREAM);
        } catch (IOException | RuntimeException e) {
            return null;
        }
        ToUnicodeCodes codes = parse(data);
        return codes.unicode.isEmpty() ? null : codes;
    }

    static ToUnicodeCodes parse(byte[] data) {
        List<Range> ranges = new ArrayList<>();
        Map<Long, String> unicode = new HashMap<>();
        List<Object> operands = new ArrayList<>();
        String section = null;
        for (Object token : tokenize(data)) {
            if (token instanceof String word) {
                switch (word) {
                    case "begincodespacerange", "beginbfchar", "beginbfrange" -> {
                        flush(section, operands, ranges, unicode);
                        section = word;
                    }
                    case "endcodespacerange", "endbfchar", "endbfrange" -> {
                        flush(section, operands, ranges, unicode);
                        section = null;
                    }
                    default -> {
                        if (word.startsWith("begin") || word.startsWith("end")) {
                            flush(section, operands, ranges, unicode);
                            section = null;
                        }
                    }
                }
            } else if (section != null) {
                operands.add(token);
            }
        }
        flush(section, operands, ranges, unicode);
        return new ToUnicodeCodes(ranges, unicode);
    }

    private static void flush(String section, List<Object> operands, List<Range> ranges,
            Map<Long, String> unicode) {
        if (section == null) {
            operands.clear();
            return;
        }
        switch (section) {
            case "begincodespacerange" -> codespace(operands, ranges);
            case "beginbfchar" -> bfchar(operands, unicode);
            case "beginbfrange" -> bfrange(operands, unicode);
            default -> {}
        }
        operands.clear();
    }

    private static void codespace(List<Object> operands, List<Range> ranges) {
        for (int i = 0; i + 1 < operands.size(); i += 2) {
            if (operands.get(i) instanceof byte[] lo && operands.get(i + 1) instanceof byte[] hi
                    && lo.length == hi.length && lo.length >= 1 && lo.length <= 4) {
                ranges.add(new Range(lo.length, value(lo), value(hi)));
            }
        }
    }

    private static void bfchar(List<Object> operands, Map<Long, String> unicode) {
        for (int i = 0; i + 1 < operands.size(); i += 2) {
            if (operands.get(i) instanceof byte[] src && src.length >= 1 && src.length <= 4) {
                String dst = destination(operands.get(i + 1));
                if (dst != null && !dst.isEmpty() && unicode.size() < MAX_ENTRIES) {
                    unicode.put(key(src.length, value(src)), dst);
                }
            }
        }
    }

    private static void bfrange(List<Object> operands, Map<Long, String> unicode) {
        for (int i = 0; i + 2 < operands.size(); i += 3) {
            if (!(operands.get(i) instanceof byte[] lo)
                    || !(operands.get(i + 1) instanceof byte[] hi)
                    || lo.length != hi.length
                    || lo.length < 1
                    || lo.length > 4) {
                continue;
            }
            long start = value(lo);
            long count = value(hi) - start + 1;
            if (count <= 0) {
                continue;
            }
            Object dst = operands.get(i + 2);
            if (dst instanceof List<?> list) {
                long n = Math.min(count, list.size());
                for (long offset = 0; offset < n && unicode.size() < MAX_ENTRIES; offset++) {
                    String text = destination(list.get((int) offset));
                    if (text != null && !text.isEmpty()) {
                        unicode.put(key(lo.length, start + offset), text);
                    }
                }
            } else if (dst instanceof byte[] first && first.length > 0) {
                byte[] current = first.clone();
                for (long offset = 0; offset < count && unicode.size() < MAX_ENTRIES; offset++) {
                    String text = destination(current);
                    if (text != null && !text.isEmpty()) {
                        unicode.put(key(lo.length, start + offset), text);
                    }
                    if (!increment(current)) {
                        break;
                    }
                }
            }
        }
    }

    private static String destination(Object token) {
        if (token instanceof byte[] bytes) {
            if (bytes.length == 0) {
                return null;
            }
            if (bytes.length == 1) {
                return String.valueOf((char) (bytes[0] & 0xFF));
            }
            return new String(bytes, StandardCharsets.UTF_16BE);
        }
        if (token instanceof Name name) {
            return name.value();
        }
        return null;
    }

    private static boolean increment(byte[] bytes) {
        for (int i = bytes.length - 1; i >= 0; i--) {
            if (++bytes[i] != 0) {
                return true;
            }
        }
        return false;
    }

    private static long key(int length, long code) {
        return ((long) length << 32) | (code & 0xFFFF_FFFFL);
    }

    private static long value(byte[] bytes) {
        long value = 0;
        for (byte b : bytes) {
            value = (value << 8) | (b & 0xFFL);
        }
        return value;
    }

    boolean mixedLengths() {
        return mixedLengths;
    }

    int fallbackLength() {
        return minLength > 0 ? minLength : 1;
    }

    String unicode(int code, int length) {
        return unicode.get(key(length, code & 0xFFFF_FFFFL));
    }

    /**
     * Length of the longest codespace range matching at {@code offset}, or {@code -1} when no
     * declared range matches (including when no codespace was declared, in which case callers
     * fall back to the font's own code reader).
     */
    int longestMatch(byte[] bytes, int offset) {
        if (ranges.isEmpty()) {
            return -1;
        }
        int remaining = bytes.length - offset;
        for (int length = maxLength; length >= minLength; length--) {
            if (length > remaining || length < 1) {
                continue;
            }
            long value = 0;
            for (int i = 0; i < length; i++) {
                value = (value << 8) | (bytes[offset + i] & 0xFFL);
            }
            for (Range range : ranges) {
                if (range.length() == length && value >= range.lo() && value <= range.hi()) {
                    return length;
                }
            }
        }
        return -1;
    }

    // ---- minimal CMap tokenizer: hex/literal strings, arrays, names, words, numbers ----

    private static List<Object> tokenize(byte[] data) {
        List<Object> tokens = new ArrayList<>();
        int i = 0;
        while (i < data.length) {
            int c = data[i] & 0xFF;
            if (c <= ' ' || c == 0) {
                i++;
            } else if (c == '%') {
                while (i < data.length && data[i] != '\n' && data[i] != '\r') {
                    i++;
                }
            } else if (c == '<') {
                if (i + 1 < data.length && data[i + 1] == '<') {
                    tokens.add("<<");
                    i += 2;
                } else {
                    int end = i + 1;
                    while (end < data.length && data[end] != '>') {
                        end++;
                    }
                    tokens.add(hex(data, i + 1, end));
                    i = end < data.length ? end + 1 : end;
                }
            } else if (c == '>') {
                tokens.add(">>");
                i += i + 1 < data.length && data[i + 1] == '>' ? 2 : 1;
            } else if (c == '(') {
                int[] next = new int[1];
                tokens.add(literal(data, i, next));
                i = next[0];
            } else if (c == '[') {
                List<Object> array = new ArrayList<>();
                i++;
                i = arrayTokens(data, i, array);
                tokens.add(array);
            } else if (c == ']') {
                tokens.add("]");
                i++;
            } else if (c == '/') {
                int end = i + 1;
                while (end < data.length && !delimiter(data[end])) {
                    end++;
                }
                tokens.add(
                        new Name(new String(data, i + 1, end - i - 1, StandardCharsets.ISO_8859_1)));
                i = end;
            } else {
                int end = i;
                while (end < data.length && !delimiter(data[end])) {
                    end++;
                }
                String word = new String(data, i, end - i, StandardCharsets.ISO_8859_1);
                tokens.add(word);
                i = end;
            }
        }
        return tokens;
    }

    private static int arrayTokens(byte[] data, int i, List<Object> array) {
        while (i < data.length) {
            int c = data[i] & 0xFF;
            if (c <= ' ' || c == 0) {
                i++;
            } else if (c == '%') {
                while (i < data.length && data[i] != '\n' && data[i] != '\r') {
                    i++;
                }
            } else if (c == ']') {
                return i + 1;
            } else if (c == '<' && i + 1 < data.length && data[i + 1] != '<') {
                int end = i + 1;
                while (end < data.length && data[end] != '>') {
                    end++;
                }
                array.add(hex(data, i + 1, end));
                i = end < data.length ? end + 1 : end;
            } else if (c == '(') {
                int[] next = new int[1];
                array.add(literal(data, i, next));
                i = next[0];
            } else if (c == '[') {
                List<Object> nested = new ArrayList<>();
                i = arrayTokens(data, i + 1, nested);
                array.add(nested);
            } else {
                int end = i;
                while (end < data.length && !delimiter(data[end])) {
                    end++;
                }
                if (end == i) {
                    i++;
                } else {
                    array.add(new String(data, i, end - i, StandardCharsets.ISO_8859_1));
                    i = end;
                }
            }
        }
        return i;
    }

    private static boolean delimiter(byte b) {
        return b <= ' ' || b == '(' || b == ')' || b == '<' || b == '>' || b == '[' || b == ']'
                || b == '{' || b == '}' || b == '/' || b == '%';
    }

    private static byte[] hex(byte[] data, int from, int to) {
        int nibbles = 0;
        for (int i = from; i < to; i++) {
            if (Character.digit((char) data[i], 16) >= 0) {
                nibbles++;
            }
        }
        byte[] out = new byte[(nibbles + 1) / 2];
        int digit = 0;
        int value = 0;
        for (int i = from; i < to; i++) {
            int d = Character.digit((char) data[i], 16);
            if (d < 0) {
                continue;
            }
            value = (value << 4) | d;
            if (++digit % 2 == 0) {
                out[digit / 2 - 1] = (byte) value;
                value = 0;
            }
        }
        if (digit % 2 == 1) {
            out[out.length - 1] = (byte) (value << 4);
        }
        return out;
    }

    private static byte[] literal(byte[] data, int from, int[] next) {
        List<Byte> out = new ArrayList<>();
        int depth = 1;
        int i = from + 1;
        while (i < data.length && depth > 0) {
            int c = data[i++];
            if (c == '\\' && i < data.length) {
                int e = data[i++];
                switch (e) {
                    case 'n' -> out.add((byte) '\n');
                    case 'r' -> out.add((byte) '\r');
                    case 't' -> out.add((byte) '\t');
                    case 'b' -> out.add((byte) '\b');
                    case 'f' -> out.add((byte) '\f');
                    case '(', ')', '\\' -> out.add((byte) e);
                    case '\n' -> {}
                    case '\r' -> {
                        if (i < data.length && data[i] == '\n') {
                            i++;
                        }
                    }
                    default -> {
                        if (e >= '0' && e <= '7') {
                            int value = e - '0';
                            int used = 1;
                            while (used < 3
                                    && i < data.length
                                    && data[i] >= '0'
                                    && data[i] <= '7') {
                                value = (value << 3) | (data[i++] - '0');
                                used++;
                            }
                            out.add((byte) value);
                        } else {
                            out.add((byte) e);
                        }
                    }
                }
            } else if (c == '(') {
                depth++;
                out.add((byte) c);
            } else if (c == ')') {
                if (--depth > 0) {
                    out.add((byte) c);
                }
            } else {
                out.add((byte) c);
            }
        }
        next[0] = i;
        byte[] bytes = new byte[out.size()];
        for (int j = 0; j < out.size(); j++) {
            bytes[j] = out.get(j);
        }
        return bytes;
    }
}
