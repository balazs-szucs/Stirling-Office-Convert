package stirling.software.officeconvert.topdf.markdown;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Node;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.Text;
import org.commonmark.parser.PostProcessor;

final class GitHubBlocks implements PostProcessor {

    private static final Set<String> ALERTS = Set.of("note", "tip", "important", "warning", "caution");

    private static final Pattern FILTERED = Pattern.compile(
            "<(?=/?(?i:title|textarea|style|xmp|iframe|noembed|noframes|script|plaintext|object|embed|form|applet"
                    + "|frame|frameset|base|link|meta|portal|foreignobject|annotation-xml)"
                    + "(?:[ \\t\\n\\r\\f>]|/>))");

    private static final Pattern DETAILS = Pattern.compile("<(?i:details)(?=[ \\t\\n\\r\\f>/])");

    private static final Pattern NAMED = Pattern.compile(
            "<(?i:h[1-6]|p|div|span|li|dt|dd|section|article|td|th|b|strong|em|i|code)(?=[ \\t\\n\\r\\f])([^<>]*)>");

    private static final Pattern NAME = Pattern.compile(
            "[ \\t\\n\\r\\f](?i:name)[ \\t\\n\\r\\f]*=[ \\t\\n\\r\\f]*(\"[^\"]*\"|'[^']*'|[^ \\t\\n\\r\\f\"'>]+)");

    private static final SafeUrls SAFE = new SafeUrls();

    /** Attributes whose value is a navigation target and must pass the link allowlist. */
    private static final Set<String> LINK_ATTRS = Set.of("href", "xlink:href", "action", "poster", "formaction",
            "background", "cite", "longdesc", "dynsrc", "lowsrc", "data", "code", "codebase", "manifest", "icon",
            "profile", "usemap");

    private static final Pattern ID = Pattern.compile("[ \\t\\n\\r\\f](?i:id)[ \\t\\n\\r\\f]*=");

    private static final Pattern HEADING_ID = Pattern.compile("\\{#([A-Za-z0-9_:.\\-]+)(?:[ \\t]+[^}]*)?}");

    @Override
    public Node process(Node document) {
        List<Node> found = new ArrayList<>();
        List<Heading> headings = new ArrayList<>();
        document.accept(new AbstractVisitor() {
            @Override
            public void visit(FencedCodeBlock code) {
                found.add(code);
            }

            @Override
            public void visit(HtmlInline html) {
                html.setLiteral(raw(html.getLiteral()));
            }

            @Override
            public void visit(HtmlBlock html) {
                html.setLiteral(raw(html.getLiteral()));
            }

            @Override
            public void visit(Heading heading) {
                found.add(heading);
                visitChildren(heading);
            }

            @Override
            public void visit(BlockQuote quote) {
                found.add(quote);
                visitChildren(quote);
            }
        });
        for (Node n : found) {
            switch (n) {
                case FencedCodeBlock code when "math".equals(info(code)) -> {
                    code.insertAfter(new MathBlock(code.getLiteral().strip(), true));
                    code.unlink();
                }
                case Heading heading -> {
                    headingId(heading);
                    headings.add(heading);
                }
                case BlockQuote quote -> alert(quote);
                default -> { }
            }
        }
        ids(headings);
        return document;
    }

    private static void ids(List<Heading> headings) {
        Set<String> used = new HashSet<>();
        for (Heading h : headings) {
            if (h.getLastChild() instanceof HeadingId id) {
                used.add(id.id());
            }
        }
        Map<String, Integer> next = new HashMap<>();
        for (Heading h : headings) {
            if (h.getLastChild() instanceof HeadingId) {
                continue;
            }
            String base = MarkdownPage.slug(MarkdownPage.text(h));
            int n = next.getOrDefault(base, 0);
            String id = n == 0 ? base : base + "-" + n;
            boolean reserved = base.startsWith("fn-") || base.startsWith("fnref-");
            while (id.isEmpty() || used.contains(id) || reserved && id.equals(base)) {
                id = base + "-" + ++n;
            }
            next.put(base, n + 1);
            used.add(id);
            h.appendChild(new HeadingId(id));
        }
    }

    private static String info(FencedCodeBlock code) {
        String info = code.getInfo() == null ? "" : code.getInfo().strip();
        int space = info.indexOf(' ');
        return (space < 0 ? info : info.substring(0, space)).toLowerCase(Locale.ROOT);
    }

    static String raw(String html) {
        if (html == null || html.indexOf('<') < 0) {
            return html;
        }
        String out = DETAILS.matcher(filter(scrub(html))).replaceAll("<details open");
        Matcher m = NAMED.matcher(out);
        StringBuilder b = null;
        int last = 0;
        while (m.find()) {
            String attributes = m.group(1);
            Matcher name = NAME.matcher(attributes);
            if (!name.find() || ID.matcher(attributes).find()) {
                continue;
            }
            if (b == null) {
                b = new StringBuilder(out.length() + 32);
            }
            b.append(out, last, m.end(1)).append(" id=").append(name.group(1));
            last = m.end(1);
        }
        return b == null ? out : b.append(out, last, out.length()).toString();
    }

    /*
     * Raw-HTML attribute scrub, applied before dangerous tags are escaped as text. Every opening tag
     * loses event-handler (on*) and ping attributes, style attributes that smuggle script or unsafe
     * url() targets, and URL attributes (href/src/action/data/poster/formaction/...) whose decoded,
     * control-normalized value fails the SafeUrls allowlist, so entity-encoded, tab-embedded, and
     * control-prefixed javascript:/vbscript:/data:/file: targets are caught here too. An <img> whose
     * src fails the image allowlist is replaced by its alt text (plain text), matching how
     * LinkSanitizer unwraps markdown images. Dangerous elements (script/object/form/...) are then
     * escaped by filter(), so nothing raw from markdown can execute or navigate when the generated
     * page is opened, whatever the downstream target (html, epub, pdf, docx).
     *
     * The scanner is a single linear pass: a tag ends at the first unquoted '>', an unquoted '<'
     * aborts the tag (hostile repeats of '<tag ' therefore stay linear), and an unterminated tag
     * swallows the rest of the literal exactly as a browser's tag scanner would.
     */
    static String scrub(String html) {
        if (html == null || html.indexOf('<') < 0) {
            return html;
        }
        StringBuilder out = null;
        int last = 0;
        int i = 0;
        int n = html.length();
        while (i < n) {
            int lt = html.indexOf('<', i);
            if (lt < 0) {
                break;
            }
            int p = lt + 1;
            boolean closing = p < n && html.charAt(p) == '/';
            if (closing) {
                p++;
            }
            if (p >= n || !Character.isLetter(html.charAt(p))) {
                i = lt + 1;
                continue;
            }
            int nameStart = p;
            while (p < n && (Character.isLetterOrDigit(html.charAt(p)) || html.charAt(p) == '-' || html.charAt(p) == ':')) {
                p++;
            }
            int q = p;
            char quote = 0;
            boolean malformed = false;
            while (q < n) {
                char c = html.charAt(q);
                if (quote != 0) {
                    if (c == quote) {
                        quote = 0;
                    }
                } else if (c == '"' || c == '\'') {
                    quote = c;
                } else if (c == '>') {
                    break;
                } else if (c == '<') {
                    malformed = true;
                    break;
                }
                q++;
            }
            if (q >= n) {
                break;
            }
            if (malformed) {
                i = lt + 1;
                continue;
            }
            String replacement = closing ? null
                    : processTag(html, lt, q, html.substring(nameStart, p), p);
            if (replacement != null) {
                if (out == null) {
                    out = new StringBuilder(n + 32);
                }
                out.append(html, last, lt).append(replacement);
                last = q + 1;
            }
            i = q + 1;
        }
        if (out == null) {
            return html;
        }
        return out.append(html, last, n).toString();
    }

    private record Attr(String name, String lower, String value, int start, int end) {}

    /** Returns the replacement tag (or alt text for a rejected img), or null when the tag is kept verbatim. */
    private static String processTag(String html, int lt, int gt, String tagName, int attrsStart) {
        String tag = tagName.toLowerCase(Locale.ROOT);
        List<Attr> attrs = new ArrayList<>();
        boolean selfClose = false;
        int p = attrsStart;
        while (p < gt) {
            while (p < gt && Character.isWhitespace(html.charAt(p))) {
                p++;
            }
            if (p < gt && html.charAt(p) == '/') {
                p++;
                int after = p;
                while (after < gt && Character.isWhitespace(html.charAt(after))) {
                    after++;
                }
                if (after >= gt) {
                    selfClose = true;
                    break;
                }
                continue;
            }
            if (p >= gt) {
                break;
            }
            int start = p;
            while (p < gt && !Character.isWhitespace(html.charAt(p)) && html.charAt(p) != '=' && html.charAt(p) != '/') {
                p++;
            }
            if (p == start) {
                p++;
                continue;
            }
            String attrName = html.substring(start, p);
            int valueEnd = p;
            String value = null;
            int r = p;
            while (r < gt && Character.isWhitespace(html.charAt(r))) {
                r++;
            }
            if (r < gt && html.charAt(r) == '=') {
                r++;
                while (r < gt && Character.isWhitespace(html.charAt(r))) {
                    r++;
                }
                if (r < gt && (html.charAt(r) == '"' || html.charAt(r) == '\'')) {
                    char quote = html.charAt(r++);
                    int valueStart = r;
                    while (r < gt && html.charAt(r) != quote) {
                        r++;
                    }
                    value = html.substring(valueStart, r);
                    if (r < gt) {
                        r++;
                    }
                } else {
                    int valueStart = r;
                    while (r < gt && !Character.isWhitespace(html.charAt(r))) {
                        r++;
                    }
                    value = html.substring(valueStart, r);
                }
                valueEnd = r;
                p = r;
            }
            attrs.add(new Attr(attrName, attrName.toLowerCase(Locale.ROOT), value, start, valueEnd));
        }
        boolean smilUrl = smilTargetsUrl(tag, attrs);
        Set<Integer> remove = new HashSet<>();
        String alt = null;
        boolean badImgSrc = false;
        for (int idx = 0; idx < attrs.size(); idx++) {
            Attr a = attrs.get(idx);
            String v = a.value() == null ? "" : a.value();
            if (a.lower().equals("alt") && alt == null) {
                alt = v;
            }
            if (a.lower().equals("ping") || a.lower().startsWith("on")) {
                remove.add(idx);
            } else if (a.lower().equals("src")) {
                if (SAFE.sanitizeImageUrl(v).isEmpty()) {
                    if (tag.equals("img")) {
                        badImgSrc = true;
                    } else {
                        remove.add(idx);
                    }
                }
            } else if (a.lower().equals("srcset") || a.lower().equals("imagesrcset")) {
                if (!srcsetSafe(v)) {
                    remove.add(idx);
                }
            } else if (LINK_ATTRS.contains(a.lower())) {
                if (SAFE.sanitizeLinkUrl(v).isEmpty()) {
                    remove.add(idx);
                }
            } else if (a.lower().equals("style")) {
                if (!styleSafe(v)) {
                    remove.add(idx);
                }
            } else if (smilUrl && (a.lower().equals("values") || a.lower().equals("to") || a.lower().equals("from")
                    || a.lower().equals("by"))) {
                for (String part : v.split(";")) {
                    if (SAFE.sanitizeLinkUrl(part.strip()).isEmpty()) {
                        remove.add(idx);
                        break;
                    }
                }
            }
        }
        if (badImgSrc) {
            String decoded = alt == null ? "" : SafeUrls.decodeEntities(alt);
            // bracketed alt label, as for a missing picture downstream; a blank alt leaves the
            // non-breaking-space placeholder a missing picture would occupy (keeps a wrapping
            // safe link clickable and keeps its width)
            return decoded.isBlank() ? "\u00A0" : "[" + escapeText(decoded) + "]";
        }
        if (remove.isEmpty()) {
            return null;
        }
        StringBuilder b = new StringBuilder(gt - lt + 1);
        b.append('<').append(tagName);
        for (int idx = 0; idx < attrs.size(); idx++) {
            if (!remove.contains(idx)) {
                Attr a = attrs.get(idx);
                b.append(' ').append(html, a.start(), a.end());
            }
        }
        if (selfClose) {
            b.append('/');
        }
        return b.append('>').toString();
    }

    private static boolean smilTargetsUrl(String tag, List<Attr> attrs) {
        if (!Set.of("animate", "set", "animatetransform", "animatemotion").contains(tag)) {
            return false;
        }
        for (Attr a : attrs) {
            if (a.lower().equals("attributename") && a.value() != null) {
                String target = SafeUrls.clean(a.value()).toLowerCase(Locale.ROOT);
                return target.equals("href") || target.equals("xlink:href") || target.equals("src");
            }
        }
        return false;
    }

    private static boolean srcsetSafe(String value) {
        for (String part : SafeUrls.decodeEntities(value).split(",")) {
            String candidate = part.strip();
            if (candidate.isEmpty()) {
                continue;
            }
            int end = 0;
            while (end < candidate.length() && !Character.isWhitespace(candidate.charAt(end))) {
                end++;
            }
            // sanitizeImageUrl decodes entities again; decoding above only keeps comma splitting stable
            if (SAFE.sanitizeImageUrl(candidate.substring(0, end)).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static boolean styleSafe(String value) {
        String probe = SafeUrls.clean(value).toLowerCase(Locale.ROOT);
        if (probe.contains("javascript:") || probe.contains("vbscript:") || probe.contains("expression(")
                || probe.contains("-moz-binding") || probe.contains("behavior:")) {
            return false;
        }
        int at = 0;
        while ((at = probe.indexOf("url(", at)) >= 0) {
            int end = probe.indexOf(')', at + 4);
            if (end < 0) {
                return false;
            }
            String target = probe.substring(at + 4, end).strip();
            if (target.startsWith("\"") && target.endsWith("\"") || target.startsWith("'") && target.endsWith("'")) {
                target = target.substring(1, target.length() - 1);
            }
            if (SAFE.sanitizeLinkUrl(target).isEmpty() && SAFE.sanitizeImageUrl(target).isEmpty()) {
                return false;
            }
            at = end + 1;
        }
        return true;
    }

    private static String escapeText(String text) {
        StringBuilder b = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                default -> b.append(c);
            }
        }
        return b.toString();
    }

    static String filter(String html) {
        return html == null || html.indexOf('<') < 0 ? html : FILTERED.matcher(html).replaceAll("&lt;");
    }

    private static void headingId(Heading heading) {
        if (!(heading.getLastChild() instanceof Text last)) {
            return;
        }
        String literal = last.getLiteral().stripTrailing();
        int open = literal.lastIndexOf("{#");
        if (!literal.endsWith("}") || open < 0) {
            return;
        }
        Matcher m = HEADING_ID.matcher(literal.substring(open));
        if (!m.matches()) {
            return;
        }
        String rest = literal.substring(0, open).stripTrailing();
        if (rest.isEmpty() && last.getPrevious() == null) {
            return;
        }
        if (rest.isEmpty()) {
            last.unlink();
        } else {
            last.setLiteral(rest);
        }
        heading.appendChild(new HeadingId(m.group(1)));
    }

    private static void alert(BlockQuote quote) {
        if (!(quote.getFirstChild() instanceof Paragraph first) || !(first.getFirstChild() instanceof Text marker)) {
            return;
        }
        String literal = marker.getLiteral().strip();
        if (!literal.startsWith("[!") || !literal.endsWith("]")) {
            return;
        }
        String kind = literal.substring(2, literal.length() - 1).toLowerCase(Locale.ROOT);
        Node after = marker.getNext();
        if (!ALERTS.contains(kind) || after != null && !(after instanceof SoftLineBreak)
                && !(after instanceof HardLineBreak)) {
            return;
        }
        marker.unlink();
        if (after != null) {
            after.unlink();
        }
        if (first.getFirstChild() == null) {
            first.unlink();
        }
        Alert alert = new Alert(kind);
        Node child = quote.getFirstChild();
        while (child != null) {
            Node next = child.getNext();
            alert.appendChild(child);
            child = next;
        }
        quote.insertAfter(alert);
        quote.unlink();
    }
}
