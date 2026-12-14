package stirling.software.officeconvert.optimize;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;

final class Xmp {

    private Xmp() {}

    private static final class Frame {

        private final boolean preserve;

        private boolean childSeen;

        Frame(boolean preserve) {
            this.preserve = preserve;
        }
    }

    /**
     * Drops whitespace that exists only because of how the packet was serialised: whitespace-only
     * text between element tags (including the padding before the closing {@code xpacket}
     * processing instruction) and runs of whitespace inside a tag, collapsed to a single space
     * between attributes and dropped before {@code >} or {@code />}. Whitespace-only text that is
     * the sole content of a leaf element is never dropped: it may be the value itself. Text
     * content, attribute values, comments and CDATA sections are copied byte for byte, as is
     * whitespace inside an element that carries {@code xml:space="preserve"}, so no property
     * value changes. Returns the input array itself when nothing could be dropped or the packet
     * is not the simple UTF-8 form this scanner understands (UTF-16, a DOCTYPE, unbalanced
     * markup), leaving the stream untouched.
     */
    static byte[] compact(byte[] xmp) {
        if (xmp.length < 2 || utf16(xmp)) {
            return xmp;
        }
        byte[] out = new byte[xmp.length];
        int written = 0;
        boolean changed = false;
        Deque<Frame> stack = new ArrayDeque<>();
        int i = 0;
        while (i < xmp.length) {
            if (xmp[i] != '<') {
                int start = i;
                while (i < xmp.length && xmp[i] != '<') {
                    i++;
                }
                Frame top = stack.peek();
                if (whitespaceOnly(xmp, start, i) && start < i && (top == null || !top.preserve)
                        && betweenTags(xmp, i, top)) {
                    changed = true;
                } else {
                    System.arraycopy(xmp, start, out, written, i - start);
                    written += i - start;
                }
                continue;
            }
            if (startsWith(xmp, i, "<!--")) {
                int end = indexOf(xmp, i + 4, "-->");
                if (end < 0) {
                    return xmp;
                }
                written = copy(xmp, i, end + 3, out, written);
                i = end + 3;
                continue;
            }
            if (startsWith(xmp, i, "<![CDATA[")) {
                int end = indexOf(xmp, i + 9, "]]>");
                if (end < 0) {
                    return xmp;
                }
                written = copy(xmp, i, end + 3, out, written);
                i = end + 3;
                continue;
            }
            if (startsWith(xmp, i, "<!")) {
                return xmp;
            }
            boolean pi = i + 1 < xmp.length && xmp[i + 1] == '?';
            int close = -1;
            byte quote = 0;
            for (int j = i + 1; j < xmp.length; j++) {
                byte b = xmp[j];
                if (quote != 0) {
                    if (b == quote) {
                        quote = 0;
                    }
                } else if (b == '"' || b == '\'') {
                    quote = b;
                } else if (pi ? b == '?' && j + 1 < xmp.length && xmp[j + 1] == '>' : b == '>') {
                    close = j;
                    break;
                }
            }
            if (close < 0) {
                return xmp;
            }
            boolean endTag = !pi && i + 1 < close && xmp[i + 1] == '/';
            boolean empty = !pi && !endTag && lastNonWhitespace(xmp, i + 1, close) == '/';
            if (endTag) {
                if (stack.poll() == null) {
                    return xmp;
                }
            } else if (!pi) {
                Frame parent = stack.peek();
                if (parent != null) {
                    parent.childSeen = true;
                }
                if (!empty) {
                    Boolean own = xmlSpace(xmp, i + 1, close);
                    stack.push(new Frame(own != null ? own : parent != null && parent.preserve));
                }
            }
            out[written++] = '<';
            int k = i + 1;
            while (k < close) {
                byte b = xmp[k];
                if (whitespace(b)) {
                    int start = k;
                    while (k < close && whitespace(xmp[k])) {
                        k++;
                    }
                    boolean single = k - start == 1 && xmp[start] == ' ';
                    if (k == close) {
                        if (pi) {
                            out[written++] = ' ';
                            changed |= !single;
                        } else {
                            changed = true;
                        }
                    } else if (!pi && xmp[k] == '/' && k + 1 == close) {
                        changed = true;
                    } else {
                        out[written++] = ' ';
                        if (!single) {
                            changed = true;
                        }
                    }
                } else if (b == '"' || b == '\'') {
                    int start = k++;
                    while (k < close && xmp[k] != b) {
                        k++;
                    }
                    if (k >= close) {
                        return xmp;
                    }
                    k++;
                    written = copy(xmp, start, k, out, written);
                } else {
                    out[written++] = b;
                    k++;
                }
            }
            if (pi) {
                out[written++] = '?';
            }
            out[written++] = '>';
            i = close + (pi ? 2 : 1);
        }
        if (!stack.isEmpty()) {
            return xmp;
        }
        return changed ? Arrays.copyOf(out, written) : xmp;
    }

    // Whitespace-only text ending at i (a '<' or the end of input) may be dropped only when it
    // sits between element tags: at document level, before a child element of the current
    // element, or after a child element of the current element. Whitespace that is the sole
    // content of a leaf element (before its end tag, with no child element seen) is kept.
    private static boolean betweenTags(byte[] xmp, int i, Frame top) {
        if (top == null) {
            return true;
        }
        if (i >= xmp.length) {
            return false;
        }
        boolean nextEnd = i + 1 < xmp.length && xmp[i + 1] == '/';
        if (nextEnd) {
            return top.childSeen;
        }
        if (startsWith(xmp, i, "<?") || startsWith(xmp, i, "<!--") || startsWith(xmp, i, "<![CDATA[")) {
            return top.childSeen;
        }
        return true;
    }

    private static byte lastNonWhitespace(byte[] xmp, int from, int to) {
        int k = to - 1;
        while (k >= from && whitespace(xmp[k])) {
            k--;
        }
        return k >= from ? xmp[k] : 0;
    }

    private static Boolean xmlSpace(byte[] xmp, int from, int to) {
        byte[] name = {'x', 'm', 'l', ':', 's', 'p', 'a', 'c', 'e'};
        byte quote = 0;
        for (int k = from; k + name.length <= to; k++) {
            if (quote != 0) {
                if (xmp[k] == quote) {
                    quote = 0;
                }
                continue;
            }
            if (xmp[k] == '"' || xmp[k] == '\'') {
                quote = xmp[k];
                continue;
            }
            boolean match = true;
            for (int n = 0; n < name.length; n++) {
                match &= xmp[k + n] == name[n];
            }
            if (!match) {
                continue;
            }
            int p = k + name.length;
            while (p < to && whitespace(xmp[p])) {
                p++;
            }
            if (p >= to || xmp[p] != '=') {
                return null;
            }
            p++;
            while (p < to && whitespace(xmp[p])) {
                p++;
            }
            if (p >= to || xmp[p] != '"' && xmp[p] != '\'') {
                return null;
            }
            byte q = xmp[p++];
            int start = p;
            while (p < to && xmp[p] != q) {
                p++;
            }
            String value = new String(xmp, start, p - start, java.nio.charset.StandardCharsets.US_ASCII);
            return "preserve".equals(value) ? Boolean.TRUE : "default".equals(value) ? Boolean.FALSE : null;
        }
        return null;
    }

    private static int copy(byte[] from, int start, int end, byte[] to, int written) {
        System.arraycopy(from, start, to, written, end - start);
        return written + end - start;
    }

    private static boolean startsWith(byte[] data, int at, String prefix) {
        if (at + prefix.length() > data.length) {
            return false;
        }
        for (int k = 0; k < prefix.length(); k++) {
            if (data[at + k] != (byte) prefix.charAt(k)) {
                return false;
            }
        }
        return true;
    }

    private static int indexOf(byte[] data, int from, String needle) {
        for (int i = from; i + needle.length() <= data.length; i++) {
            if (startsWith(data, i, needle)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean whitespaceOnly(byte[] data, int from, int to) {
        for (int i = from; i < to; i++) {
            if (!whitespace(data[i])) {
                return false;
            }
        }
        return true;
    }

    private static boolean whitespace(byte b) {
        return b == ' ' || b == '\n' || b == '\r' || b == '\t';
    }

    private static boolean utf16(byte[] xmp) {
        int first = xmp[0] & 0xFF;
        int second = xmp[1] & 0xFF;
        return first == 0xFE && second == 0xFF || first == 0xFF && second == 0xFE
                || first == '<' && second == 0 || first == 0 && second == '<';
    }
}
