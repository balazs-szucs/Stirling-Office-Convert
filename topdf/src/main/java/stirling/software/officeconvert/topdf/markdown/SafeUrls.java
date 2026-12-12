package stirling.software.officeconvert.topdf.markdown;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.commonmark.renderer.html.UrlSanitizer;

/**
 * Strict URL allowlist for every markdown link emission point (inline links, reference definitions,
 * autolinks, images, and, via {@code GitHubBlocks}, raw-HTML passthrough attributes).
 *
 * <p>Links may use http/https, mailto, tel, a scheme-less relative reference (including {@code #}
 * anchors and {@code ?} queries), and nothing else: javascript/vbscript/data/file/ftp and every other
 * scheme, protocol-relative {@code //host} references, and malformed scheme-like references are
 * rejected. Images may additionally use relative paths and inert {@code data:image/*} payloads;
 * remote http(s) images are rejected here as before because markdown sources never fetch or hotlink
 * remote pictures. A rejected destination is returned as {@code ""} by the CommonMark sanitizer
 * contract, and {@code LinkSanitizer} unwraps such nodes so they render as plain text instead.
 *
 * <p>Detection normalizes the way browsers read URLs: HTML entities are decoded, ASCII tab/newline
 * are removed anywhere, and leading/trailing C0 controls and spaces are stripped before the scheme
 * is classified. Content that becomes a scheme only after that normalization (entity-encoded,
 * tab-embedded, control-prefixed, mixed-case) is therefore rejected on the same terms.
 */
final class SafeUrls implements UrlSanitizer {

    private static final Set<String> RASTER = Set.of("png", "jpeg", "jpg", "gif", "webp", "bmp");

    private static final Pattern EVENT_ATTR = Pattern.compile("(?i)\\son[a-z]+\\s*=");

    private static final String[] SVG_TOKENS = {"<script", "<foreignobject", "<iframe", "<object", "<embed",
        "<form", "<base", "<link", "<meta", "<animate", "<set", "<animatetransform", "<animatemotion", "<handler",
        "<listener", "<annotation-xml", "javascript:", "vbscript:", "data:text/html", "expression(", "-moz-binding"};

    /** HTML numeric character reference remapping for 0x80-0x9F (Windows-1252), per HTML spec. */
    private static final int[] C1 = {0x20AC, 0x0081, 0x201A, 0x0192, 0x201E, 0x2026, 0x2020, 0x2021, 0x02C6,
        0x2030, 0x0160, 0x2039, 0x0152, 0x008D, 0x017D, 0x008F, 0x0090, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022,
        0x2013, 0x2014, 0x02DC, 0x2122, 0x0161, 0x203A, 0x0153, 0x009D, 0x017E, 0x0178};

    private static final Map<String, Integer> NAMED = namedEntities();

    private static Map<String, Integer> namedEntities() {
        Map<String, Integer> m = new java.util.HashMap<>();
        m.put("Tab", 0x09);
        m.put("NewLine", 0x0A);
        m.put("colon", 0x3A);
        m.put("sol", 0x2F);
        m.put("bsol", 0x5C);
        m.put("semi", 0x3B);
        m.put("comma", 0x2C);
        m.put("period", 0x2E);
        m.put("excl", 0x21);
        m.put("dollar", 0x24);
        m.put("percnt", 0x25);
        m.put("lpar", 0x28);
        m.put("rpar", 0x29);
        m.put("ast", 0x2A);
        m.put("plus", 0x2B);
        m.put("equals", 0x3D);
        m.put("quest", 0x3F);
        m.put("commat", 0x40);
        m.put("lsqb", 0x5B);
        m.put("rsqb", 0x5D);
        m.put("lbrack", 0x5B);
        m.put("rbrack", 0x5D);
        m.put("lbrace", 0x7B);
        m.put("lcub", 0x7B);
        m.put("rbrace", 0x7D);
        m.put("rcub", 0x7D);
        m.put("vert", 0x7C);
        m.put("verbar", 0x7C);
        m.put("lowbar", 0x5F);
        m.put("grave", 0x60);
        m.put("Hat", 0x5E);
        m.put("tilde", 0x7E);
        m.put("num", 0x23);
        m.put("nbsp", 0xA0);
        m.put("amp", 0x26);
        m.put("lt", 0x3C);
        m.put("gt", 0x3E);
        m.put("quot", 0x22);
        m.put("apos", 0x27);
        return Map.copyOf(m);
    }

    @Override
    public String sanitizeLinkUrl(String url) {
        String u = clean(url);
        return linkAllowed(u) ? u : "";
    }

    @Override
    public String sanitizeImageUrl(String url) {
        String u = clean(url);
        return imageAllowed(u) ? u : "";
    }

    /** Normalizes a URL the way a browser would before scheme dispatch. Returns "" for null. */
    static String clean(String url) {
        if (url == null) {
            return "";
        }
        String decoded = decodeEntities(url);
        StringBuilder sb = new StringBuilder(decoded.length());
        for (int i = 0; i < decoded.length(); i++) {
            char c = decoded.charAt(i);
            if (c != '\t' && c != '\n' && c != '\r') {
                sb.append(c);
            }
        }
        int start = 0;
        int end = sb.length();
        while (start < end && sb.charAt(start) <= ' ') {
            start++;
        }
        while (end > start && sb.charAt(end - 1) <= ' ') {
            end--;
        }
        return sb.substring(start, end);
    }

    /**
     * Decodes HTML character references (numeric, with or without a trailing semicolon, and the named
     * references that can smuggle URL structure). Unknown or malformed references stay literal,
     * mirroring browser attribute parsing closely enough for scheme detection.
     */
    static String decodeEntities(String s) {
        if (s == null || s.indexOf('&') < 0) {
            return s == null ? "" : s;
        }
        StringBuilder out = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c != '&' || i + 1 >= s.length()) {
                out.append(c);
                i++;
                continue;
            }
            if (s.charAt(i + 1) == '#') {
                int p = i + 2;
                boolean hex = p < s.length() && (s.charAt(p) == 'x' || s.charAt(p) == 'X');
                if (hex) {
                    p++;
                }
                int digitStart = p;
                long value = 0;
                while (p < s.length()) {
                    int d = hex ? Character.digit(s.charAt(p), 16) : Character.digit(s.charAt(p), 10);
                    if (d < 0) {
                        break;
                    }
                    value = Math.min(value * (hex ? 16 : 10) + d, 0x110000L);
                    p++;
                }
                if (p == digitStart) {
                    out.append('&');
                    i++;
                    continue;
                }
                if (p < s.length() && s.charAt(p) == ';') {
                    p++;
                }
                out.appendCodePoint(codePoint(value));
                i = p;
                continue;
            }
            int p = i + 1;
            if (!Character.isLetter(s.charAt(p))) {
                out.append('&');
                i++;
                continue;
            }
            while (p < s.length() && Character.isLetterOrDigit(s.charAt(p)) && p - i <= 32) {
                p++;
            }
            if (p < s.length() && s.charAt(p) == ';' && p > i + 1) {
                Integer cp = NAMED.get(s.substring(i + 1, p));
                if (cp != null) {
                    out.appendCodePoint(cp);
                    i = p + 1;
                    continue;
                }
            }
            out.append('&');
            i++;
        }
        return out.toString();
    }

    private static int codePoint(long value) {
        if (value <= 0 || value > 0x10FFFF || value >= 0xD800 && value <= 0xDFFF) {
            return 0xFFFD;
        }
        if (value >= 0x80 && value <= 0x9F) {
            return C1[(int) value - 0x80];
        }
        return (int) value;
    }

    /** Lower-case scheme of a cleaned URL, "" for a malformed scheme-like prefix, null when none. */
    private static String schemeOf(String u) {
        int colon = u.indexOf(':');
        if (colon <= 0) {
            return colon == 0 ? "" : null;
        }
        int delim = firstOf(u, '/', '?', '#');
        if (delim >= 0 && delim < colon) {
            return null;
        }
        String prefix = u.substring(0, colon);
        for (int i = 0; i < prefix.length(); i++) {
            char c = prefix.charAt(i);
            boolean ok = i == 0 ? Character.isLetter(c)
                    : Character.isLetterOrDigit(c) || c == '+' || c == '-' || c == '.';
            if (!ok) {
                return "";
            }
        }
        return prefix.toLowerCase(Locale.ROOT);
    }

    private static int firstOf(String s, char... chars) {
        int best = -1;
        for (char c : chars) {
            int at = s.indexOf(c);
            if (at >= 0 && (best < 0 || at < best)) {
                best = at;
            }
        }
        return best;
    }

    static boolean linkAllowed(String u) {
        if (u.isEmpty() || u.startsWith("//") || u.startsWith("/\\") || u.startsWith("\\")) {
            return false;
        }
        if (u.charAt(0) == '#' || u.charAt(0) == '?') {
            return true;
        }
        String scheme = schemeOf(u);
        if (scheme == null) {
            return true;
        }
        String rest = u.substring(u.indexOf(':') + 1);
        return switch (scheme) {
            case "http", "https" -> rest.startsWith("//") && rest.length() > 2
                    && "/\\?#".indexOf(rest.charAt(2)) < 0 && rest.charAt(2) > ' ';
            case "mailto" -> !rest.isEmpty();
            case "tel" -> !rest.isEmpty() && rest.chars().allMatch(c -> c > ' ' && "\"<>\\".indexOf(c) < 0);
            default -> false;
        };
    }

    static boolean imageAllowed(String u) {
        if (u.isEmpty()) {
            return false;
        }
        String lower = u.toLowerCase(Locale.ROOT);
        if (lower.startsWith("data:")) {
            return dataImageAllowed(u, lower);
        }
        if (u.charAt(0) == '#') {
            return true;
        }
        if (u.charAt(0) == '/' || u.charAt(0) == '\\') {
            return false;
        }
        return schemeOf(u) == null;
    }

    private static boolean dataImageAllowed(String u, String lower) {
        String prefix = "data:image/";
        if (!lower.startsWith(prefix)) {
            return false;
        }
        int end = lower.length();
        for (int i = prefix.length(); i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c == ';' || c == ',') {
                end = i;
                break;
            }
        }
        if (end == lower.length()) {
            return false;
        }
        String subtype = lower.substring(prefix.length(), end);
        if (RASTER.contains(subtype)) {
            return true;
        }
        return subtype.equals("svg+xml") && inertSvg(u);
    }

    /** An SVG image is kept only when its decoded payload carries no script-capable content. */
    private static boolean inertSvg(String u) {
        int comma = u.indexOf(',');
        if (comma < 0) {
            return false;
        }
        String head = u.substring(0, comma).toLowerCase(Locale.ROOT);
        String payload = u.substring(comma + 1);
        byte[] bytes;
        try {
            bytes = head.contains(";base64") ? Base64.getMimeDecoder().decode(payload) : percentDecoded(payload);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (bytes.length > (1 << 20)) {
            return false;
        }
        String[] probes = {
            new String(bytes, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT),
            decodeEntities(new String(bytes, StandardCharsets.UTF_8)).toLowerCase(Locale.ROOT),
            new String(bytes, StandardCharsets.UTF_16LE).toLowerCase(Locale.ROOT),
        };
        for (String probe : probes) {
            for (String token : SVG_TOKENS) {
                if (probe.contains(token)) {
                    return false;
                }
            }
            if (EVENT_ATTR.matcher(probe).find()) {
                return false;
            }
        }
        return true;
    }

    private static byte[] percentDecoded(String payload) {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream(payload.length());
        for (int i = 0; i < payload.length();) {
            char c = payload.charAt(i);
            if (c == '%' && i + 2 < payload.length()) {
                int hi = Character.digit(payload.charAt(i + 1), 16);
                int lo = Character.digit(payload.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    bytes.write(hi << 4 | lo);
                    i += 3;
                    continue;
                }
            }
            byte[] encoded = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
            bytes.write(encoded, 0, encoded.length);
            i++;
        }
        return bytes.toByteArray();
    }
}
