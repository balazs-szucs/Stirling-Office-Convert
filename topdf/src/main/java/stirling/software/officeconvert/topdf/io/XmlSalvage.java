package stirling.software.officeconvert.topdf.io;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

public final class XmlSalvage {

    static final int MAX_BYTES = 16 << 20;

    private static final byte[] AMP = "&amp;".getBytes(StandardCharsets.UTF_8);

    private static final String DECL = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>";

    private XmlSalvage() {}

    // The part itself when it is whole; null when no element was complete before the damage or it has a DOCTYPE
    public static byte[] salvage(byte[] data) {
        if (data.length == 0 || data.length > MAX_BYTES) {
            return null;
        }
        byte[] kept = salvage0(data);
        if (kept == data && !lyingSingleByteDecl(data)) {
            return kept;
        }
        if (containsDoctype(data)) {
            return kept;
        }
        byte[] whole = null;
        byte[] clean = sanitize(data);
        if (clean != null) {
            byte[] k = salvage0(clean);
            if (k == clean) {
                return clean;
            }
            whole = k;
        }
        byte[] transcoded = transcode(data);
        if (transcoded != null) {
            byte[] t = sanitize(transcoded);
            byte[] cand = t == null ? transcoded : t;
            byte[] k = salvage0(cand);
            if (k == cand) {
                return cand;
            }
            if (k != null && (whole == null || k.length > whole.length)) {
                whole = k;
            }
        }
        return kept != null ? kept : whole;
    }

    private static byte[] salvage0(byte[] data) {
        StringBuilder out = new StringBuilder(data.length + 256);
        out.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        List<String> open = new ArrayList<>();
        int cut = -1;
        StringBuilder sinceTag = new StringBuilder();
        int complete = 0;
        int text = 0;
        XMLStreamReader r = null;
        try {
            r = SecureXml.reader(new ByteArrayInputStream(data, 0, whole(data)));
            while (r.hasNext()) {
                int ev = r.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    String name = name(r.getPrefix(), r.getLocalName());
                    out.append('<').append(name);
                    for (int i = 0; i < r.getNamespaceCount(); i++) {
                        String p = r.getNamespacePrefix(i);
                        out.append(p == null || p.isEmpty() ? " xmlns" : " xmlns:" + p).append("=\"");
                        escape(out, r.getNamespaceURI(i) == null ? "" : r.getNamespaceURI(i), true).append('"');
                    }
                    for (int i = 0; i < r.getAttributeCount(); i++) {
                        out.append(' ').append(name(r.getAttributePrefix(i), r.getAttributeLocalName(i))).append("=\"");
                        escape(out, r.getAttributeValue(i), true).append('"');
                    }
                    out.append('>');
                    open.add(name);
                    cut = out.length();
                    sinceTag.setLength(0);
                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                    out.append("</").append(open.remove(open.size() - 1)).append('>');
                    cut = out.length();
                    sinceTag.setLength(0);
                    complete++;
                } else if (ev == XMLStreamConstants.CHARACTERS || ev == XMLStreamConstants.CDATA
                        || ev == XMLStreamConstants.SPACE) {
                    escape(out, r.getText(), false);
                    sinceTag.append(r.getText());
                    text += r.getText().length();
                    cut = out.length();
                }
            }
            return data;
        } catch (XMLStreamException | IOException | RuntimeException e) {
            if (SecureXml.refusedDoctype(e) || cut < 0) {
                return null;
            }
            String tail = tailText(data, e);
            if (complete == 0 && text == 0 && tail.isEmpty()) {
                return null;
            }
            out.setLength(cut);
            String delivered = sinceTag.toString();
            String rest = decodeEntities(tail);
            if (!delivered.isEmpty()) {
                rest = rest.startsWith(delivered) ? rest.substring(delivered.length()) : "";
            }
            escape(out, rest, false);
            for (int i = open.size() - 1; i >= 0; i--) {
                out.append("</").append(open.get(i)).append('>');
            }
            return out.toString().getBytes(StandardCharsets.UTF_8);
        } finally {
            close(r);
        }
    }

    private static byte[] sanitize(byte[] data) {
        if (isUtf16(data)) {
            return null;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
        boolean changed = false;
        for (int i = 0; i < data.length;) {
            int b = data[i] & 0xFF;
            if (b < 0x20 && b != '\t' && b != '\n' && b != '\r') {
                changed = true;
                i++;
            } else if (b == '&') {
                int end = entityEnd(data, i);
                if (end < 0) {
                    out.write(AMP, 0, AMP.length);
                    changed = true;
                    i++;
                } else if (entityOk(data, i, end)) {
                    out.write(data, i, end - i + 1);
                    i = end + 1;
                } else if (data[i + 1] == '#') {
                    changed = true;
                    i = end + 1;
                } else {
                    out.write(AMP, 0, AMP.length);
                    out.write(data, i + 1, end - i);
                    changed = true;
                    i = end + 1;
                }
            } else {
                out.write(b);
                i++;
            }
        }
        return changed ? out.toByteArray() : null;
    }

    private static int entityEnd(byte[] data, int at) {
        int limit = Math.min(data.length, at + 34);
        for (int i = at + 1; i < limit; i++) {
            int c = data[i] & 0xFF;
            if (c == ';') {
                return i > at + 1 ? i : -1;
            }
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '#')) {
                return -1;
            }
        }
        return -1;
    }

    private static boolean entityOk(byte[] data, int at, int end) {
        String ref = new String(data, at + 1, end - at - 1, StandardCharsets.US_ASCII);
        if (ref.startsWith("#x") || ref.startsWith("#X")) {
            return charRefOk(ref.substring(2), 16);
        }
        if (ref.startsWith("#")) {
            return charRefOk(ref.substring(1), 10);
        }
        return switch (ref) {
            case "amp", "lt", "gt", "quot", "apos" -> true;
            default -> false;
        };
    }

    private static boolean charRefOk(String digits, int radix) {
        if (digits.isEmpty()) {
            return false;
        }
        long v;
        try {
            v = Long.parseLong(digits, radix);
        } catch (NumberFormatException e) {
            return false;
        }
        return v == 0x9 || v == 0xA || v == 0xD || v >= 0x20 && v <= 0xD7FF || v >= 0xE000 && v <= 0xFFFD
                || v >= 0x10000 && v <= 0x10FFFF;
    }

    private static byte[] transcode(byte[] data) {
        String text = decodeWhole(data);
        if (text == null) {
            return null;
        }
        String stripped = text.replaceFirst("^\\uFEFF", "").replaceFirst("(?s)^\\s*<\\?xml[^>]*\\?>", "");
        return (DECL + stripped).getBytes(StandardCharsets.UTF_8);
    }

    private static String decodeWhole(byte[] data) {
        try {
            if (isUtf16(data)) {
                return new String(data, StandardCharsets.UTF_16);
            }
            String text = strictUtf8(data);
            return text != null ? text : new String(data, bomLength(data), data.length - bomLength(data),
                    windows1252());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String decodeForTail(byte[] data) {
        if (isUtf16(data)) {
            return decodeWhole(data);
        }
        byte[] trimmed = java.util.Arrays.copyOf(data, whole(data));
        String text = strictUtf8(trimmed);
        return text != null ? text : new String(trimmed, bomLength(trimmed), trimmed.length - bomLength(trimmed),
                windows1252());
    }

    private static int bomLength(byte[] data) {
        return data.length >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB
                && (data[2] & 0xFF) == 0xBF ? 3 : 0;
    }

    private static String strictUtf8(byte[] data) {
        try {
            int at = bomLength(data);
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data, at, data.length - at)).toString();
        } catch (CharacterCodingException | RuntimeException e) {
            return null;
        }
    }

    private static boolean lyingSingleByteDecl(byte[] data) {
        if (isUtf16(data)) {
            return false;
        }
        String head = new String(data, 0, Math.min(data.length, 256), StandardCharsets.ISO_8859_1);
        java.util.regex.Matcher m = DECL_ENCODING.matcher(head);
        if (!m.find()) {
            return false;
        }
        String enc = m.group(1).toLowerCase(Locale.ROOT).trim();
        if (enc.equals("utf-8") || enc.equals("utf8") || enc.startsWith("utf-16") || enc.startsWith("ucs")) {
            return false;
        }
        String text = strictUtf8(data);
        return text != null && text.chars().anyMatch(c -> c > 0x7F);
    }

    private static final java.util.regex.Pattern DECL_ENCODING =
            java.util.regex.Pattern.compile("(?i)encoding\\s*=\\s*[\"']([^\"']+)[\"']");

    private static String tailText(byte[] data, Throwable e) {
        String decoded = decodeForTail(data);
        if (decoded == null || decoded.isEmpty()) {
            return "";
        }
        int offset = charOffset(e);
        if (offset <= 0 || offset > decoded.length()) {
            offset = decoded.length();
        }
        int tagEnd = -1;
        int state = 0;
        char quote = 0;
        for (int i = 0; i < offset; i++) {
            char c = decoded.charAt(i);
            switch (state) {
                case 0 -> {
                    if (c == '<') {
                        if (decoded.startsWith("<!--", i)) {
                            state = 2;
                            i += 3;
                        } else if (decoded.startsWith("<![CDATA[", i)) {
                            state = 3;
                            i += 8;
                        } else if (decoded.startsWith("<?", i)) {
                            state = 4;
                            i += 1;
                        } else if (decoded.startsWith("<!", i)) {
                            state = 5;
                        } else {
                            state = 1;
                        }
                    }
                }
                case 1 -> {
                    if (c == '"' || c == '\'') {
                        state = 6;
                        quote = c;
                    } else if (c == '>') {
                        state = 0;
                        tagEnd = i;
                    }
                }
                case 2 -> {
                    if (decoded.startsWith("-->", i)) {
                        state = 0;
                        tagEnd = i + 2;
                        i += 2;
                    }
                }
                case 3 -> {
                    if (decoded.startsWith("]]>", i)) {
                        state = 0;
                        tagEnd = i + 2;
                        i += 2;
                    }
                }
                case 4 -> {
                    if (decoded.startsWith("?>", i)) {
                        state = 0;
                        tagEnd = i + 1;
                        i += 1;
                    }
                }
                case 5 -> {
                    if (c == '>') {
                        state = 0;
                        tagEnd = i;
                    }
                }
                case 6 -> {
                    if (c == quote) {
                        state = 1;
                    }
                }
                default -> {
                }
            }
        }
        if (tagEnd < 0 || state == 2 || state == 3 || state == 6) {
            return "";
        }
        String seg = decoded.substring(tagEnd + 1, offset);
        int lt = seg.indexOf('<');
        if (lt >= 0) {
            seg = seg.substring(0, lt);
        }
        int amp = seg.lastIndexOf('&');
        if (amp > seg.lastIndexOf(';')) {
            seg = seg.substring(0, amp);
        }
        return seg;
    }

    private static String decodeEntities(String s) {
        if (s.indexOf('&') < 0) {
            return s;
        }
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length();) {
            if (s.charAt(i) != '&') {
                out.append(s.charAt(i++));
                continue;
            }
            int end = s.indexOf(';', i);
            if (end < 0 || end - i > 12) {
                out.append(s.charAt(i++));
                continue;
            }
            String ref = s.substring(i + 1, end);
            String decoded = switch (ref) {
                case "amp" -> "&";
                case "lt" -> "<";
                case "gt" -> ">";
                case "quot" -> "\"";
                case "apos" -> "'";
                default -> null;
            };
            if (decodeCharRef(ref) != null) {
                decoded = decodeCharRef(ref);
            }
            if (decoded == null) {
                out.append(s.charAt(i++));
            } else {
                out.append(decoded);
                i = end + 1;
            }
        }
        return out.toString();
    }

    private static String decodeCharRef(String ref) {
        try {
            long v;
            if (ref.startsWith("#x") || ref.startsWith("#X")) {
                v = Long.parseLong(ref.substring(2), 16);
            } else if (ref.startsWith("#")) {
                v = Long.parseLong(ref.substring(1), 10);
            } else {
                return null;
            }
            return v >= 0 && v <= 0x10FFFF && charRefOk(Long.toString(v), 10)
                    ? new String(Character.toChars((int) v)) : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static int charOffset(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof XMLStreamException x && x.getLocation() != null) {
                return x.getLocation().getCharacterOffset();
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return -1;
    }

    private static java.nio.charset.Charset windows1252() {
        try {
            return java.nio.charset.Charset.forName("windows-1252");
        } catch (RuntimeException e) {
            return StandardCharsets.ISO_8859_1;
        }
    }

    private static boolean isUtf16(byte[] data) {
        if (data.length >= 2 && ((data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF
                || (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE)) {
            return true;
        }
        return data.length >= 4 && data[0] == '<' && data[1] == 0 && data[2] != 0
                || data.length >= 4 && data[0] == 0 && data[1] == '<' && data[3] != 0;
    }

    private static boolean containsDoctype(byte[] data) {
        String probe = new String(data, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
        if (probe.contains("<!doctype")) {
            return true;
        }
        return containsDoctypeUnits(data, true) || containsDoctypeUnits(data, false);
    }

    private static boolean containsDoctypeUnits(byte[] data, boolean little) {
        String needle = "<!doctype";
        int units = data.length / 2;
        outer:
        for (int i = 0; i + needle.length() <= units; i++) {
            for (int j = 0; j < needle.length(); j++) {
                int at = 2 * (i + j) + (little ? 0 : 1);
                int c = data[at + (little ? 1 : 0)] & 0xFF;
                if (Character.toLowerCase((char) c) != needle.charAt(j)) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    // A cut through a UTF-8 character ends the text before it, rather than in an encoding error
    private static int whole(byte[] d) {
        if (d.length >= 2 && ((d[0] & 0xFF) == 0xFE || (d[0] & 0xFF) == 0xFF)) {
            return d.length;
        }
        for (int i = d.length - 1; i >= Math.max(0, d.length - 4); i--) {
            int b = d[i] & 0xFF;
            if (b < 0x80) {
                return d.length;
            }
            if (b >= 0xC0) {
                int need = 2;
                if (b >= 0xF0) {
                    need = 4;
                } else if (b >= 0xE0) {
                    need = 3;
                }
                return d.length - i < need ? i : d.length;
            }
        }
        return d.length;
    }

    private static String name(String prefix, String local) {
        return prefix == null || prefix.isEmpty() ? local : prefix + ":" + local;
    }

    private static StringBuilder escape(StringBuilder out, String s, boolean attribute) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append(attribute ? "&quot;" : "\"");
                case '\t', '\n', '\r' -> out.append(attribute ? "&#" + (int) c + ";" : String.valueOf(c));
                default -> {
                    if (Character.isHighSurrogate(c)) {
                        if (i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                            out.append(c).append(s.charAt(++i));
                        }
                    } else if (!Character.isLowSurrogate(c) && c >= 0x20 && c != 0xFFFE && c != 0xFFFF) {
                        out.append(c);
                    }
                }
            }
        }
        return out;
    }

    private static void close(XMLStreamReader r) {
        if (r != null) {
            try {
                r.close();
            } catch (XMLStreamException ignored) {
                // nothing to release
            }
        }
    }
}
