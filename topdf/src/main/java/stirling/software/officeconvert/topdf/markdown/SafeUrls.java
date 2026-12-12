package stirling.software.officeconvert.topdf.markdown;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.commonmark.renderer.html.UrlSanitizer;

/**
 * Scheme allowlist for Markdown destinations. A reference with no scheme is relative
 * (a fragment, a query, a root-relative path, or a plain path such as {@code pics/a.png}
 * or {@code ../a.png}) and passes unchanged: whether it may be read from disk, fetched
 * from the web, or linked to is decided later by the asset resolver and the PDF link
 * writer, never here. Any other scheme is dropped unless it is listed, so
 * {@code javascript:}, {@code data:text/html}, {@code file:} and friends never survive,
 * however they are cased or padded.
 */
final class SafeUrls implements UrlSanitizer {

    private static final Pattern PICTURE = Pattern.compile(
            "(?i)data:image/(?:png|jpeg|jpg|gif|webp|bmp|svg\\+xml)[;,].*", Pattern.DOTALL);

    private static final Pattern SCHEME = Pattern.compile("^([a-zA-Z][a-zA-Z0-9+.-]*):");

    private static final Set<String> LINK_SCHEMES = Set.of("http", "https", "mailto", "tel");

    private static final Set<String> IMAGE_SCHEMES = Set.of("http", "https");

    @Override
    public String sanitizeLinkUrl(String url) {
        String u = url.strip();
        if (u.isEmpty()) {
            return "";
        }
        String scheme = scheme(u);
        return scheme == null || LINK_SCHEMES.contains(scheme) ? u : "";
    }

    @Override
    public String sanitizeImageUrl(String url) {
        String u = url.strip();
        if (u.isEmpty()) {
            return "";
        }
        if (PICTURE.matcher(u).matches()) {
            return u;
        }
        String scheme = scheme(u);
        return scheme == null || IMAGE_SCHEMES.contains(scheme) ? u : "";
    }

    /**
     * The scheme of a reference, or {@code null} when it has none. Detection runs on a
     * copy with HTML entities decoded and every character up to a space removed, because
     * browsers ignore those inside a scheme ({@code jav&#x09;ascript:} reaches the raw-HTML
     * filter still encoded, and a tab typed into an {@code <…>} destination reaches here
     * literal); the original text is what passes when the scheme is allowed.
     */
    private static String scheme(String url) {
        String decoded = entities(url);
        StringBuilder compact = new StringBuilder(decoded.length());
        for (int i = 0; i < decoded.length(); i++) {
            char c = decoded.charAt(i);
            if (c > ' ') {
                compact.append(c);
            }
        }
        Matcher m = SCHEME.matcher(compact);
        return m.find() ? m.group(1).toLowerCase(Locale.ROOT) : null;
    }

    /** Decodes the numeric entities and the named ones that can hide a scheme or its colon. */
    private static String entities(String url) {
        if (url.indexOf('&') < 0) {
            return url;
        }
        StringBuilder out = new StringBuilder(url.length());
        for (int i = 0; i < url.length();) {
            char c = url.charAt(i);
            if (c != '&') {
                out.append(c);
                i++;
                continue;
            }
            int semi = url.indexOf(';', i + 1);
            int code = semi > i + 1 && semi - i <= 10 ? code(url, i + 1, semi) : -1;
            if (code < 0) {
                out.append(c);
                i++;
            } else {
                out.appendCodePoint(code);
                i = semi + 1;
            }
        }
        return out.toString();
    }

    private static int code(String url, int from, int to) {
        String body = url.substring(from, to);
        switch (body.toLowerCase(Locale.ROOT)) {
            case "colon":
                return ':';
            case "tab":
                return '\t';
            case "newline":
                return '\n';
            default:
        }
        if (!body.startsWith("#")) {
            return -1;
        }
        try {
            int code = body.startsWith("#x") || body.startsWith("#X")
                    ? Integer.parseInt(body.substring(2), 16)
                    : Integer.parseInt(body.substring(1));
            return code >= 0 && code <= 0x10FFFF ? code : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
