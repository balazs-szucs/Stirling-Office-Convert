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
            "<(?=/?(?i:title|textarea|style|xmp|iframe|noembed|noframes|script|plaintext)(?:[ \\t\\n\\r\\f>]|/>))");

    private static final Pattern DETAILS = Pattern.compile("<(?i:details)(?=[ \\t\\n\\r\\f>/])");

    private static final Pattern NAMED = Pattern.compile(
            "<(?i:h[1-6]|p|div|span|li|dt|dd|section|article|td|th|b|strong|em|i|code)(?=[ \\t\\n\\r\\f])([^<>]*)>");

    private static final Pattern NAME = Pattern.compile(
            "[ \\t\\n\\r\\f](?i:name)[ \\t\\n\\r\\f]*=[ \\t\\n\\r\\f]*(\"[^\"]*\"|'[^']*'|[^ \\t\\n\\r\\f\"'>]+)");

    private static final Pattern IMG = Pattern.compile("<(?i:img)(?=[ \\t\\n\\r\\f/])([^<>]*)>");

    private static final Pattern SRC = Pattern.compile(
            "([ \\t\\n\\r\\f](?i:src)[ \\t\\n\\r\\f]*=[ \\t\\n\\r\\f]*)(\"[^\"]*\"|'[^']*'|[^ \\t\\n\\r\\f\"'>]+)");

    private static final SafeUrls SAFE = new SafeUrls();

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
        String out = pictures(DETAILS.matcher(filter(html)).replaceAll("<details open"));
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

    private static String pictures(String html) {
        Matcher m = IMG.matcher(html);
        StringBuilder b = null;
        int last = 0;
        while (m.find()) {
            Matcher src = SRC.matcher(m.group(1));
            if (!src.find()) {
                continue;
            }
            String value = src.group(2);
            if (value.startsWith("\"") || value.startsWith("'")) {
                value = value.substring(1, value.length() - 1);
            }
            if (!SAFE.sanitizeImageUrl(value).isEmpty()) {
                continue;
            }
            if (b == null) {
                b = new StringBuilder(html.length());
            }
            int at = m.start(1) + src.start(2);
            b.append(html, last, at).append("\"\"");
            last = m.start(1) + src.end(2);
        }
        return b == null ? html : b.append(html, last, html.length()).toString();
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
        String literal = marker.getLiteral();
        int start = 0;
        while (start < literal.length() && (literal.charAt(start) == ' ' || literal.charAt(start) == '\t')) {
            start++;
        }
        if (!literal.startsWith("[!", start)) {
            return;
        }
        int close = literal.indexOf(']', start + 2);
        if (close < 0) {
            return;
        }
        String kind = literal.substring(start + 2, close).toLowerCase(Locale.ROOT);
        if (!ALERTS.contains(kind)) {
            return;
        }
        // Material after the marker on its first line is a custom title; the
        // type name is the title only when the marker stands alone on the line.
        String rest = literal.substring(close + 1);
        List<Node> title = new ArrayList<>();
        Node next = marker.getNext();
        while (next != null && !(next instanceof SoftLineBreak) && !(next instanceof HardLineBreak)) {
            Node following = next.getNext();
            title.add(next);
            next = following;
        }
        String titleText = rest.strip();
        if (titleText.isEmpty() && title.isEmpty()) {
            title = null;
        } else if (!titleText.isEmpty()) {
            title.add(0, new Text(rest.stripLeading()));
        }
        if (next != null) {
            next.unlink();
        }
        marker.unlink();
        if (title != null) {
            while (!title.isEmpty() && title.getLast() instanceof Text last) {
                String stripped = last.getLiteral().stripTrailing();
                if (!stripped.isEmpty()) {
                    last.setLiteral(stripped);
                    break;
                }
                title.removeLast();
            }
        }
        Paragraph heading = null;
        if (title != null && !title.isEmpty()) {
            heading = new Paragraph();
            for (Node node : title) {
                node.unlink();
                heading.appendChild(node);
            }
        }
        if (first.getFirstChild() == null) {
            first.unlink();
        }
        Alert alert = new Alert(kind, heading);
        Node child = quote.getFirstChild();
        while (child != null) {
            Node following = child.getNext();
            alert.appendChild(child);
            child = following;
        }
        quote.insertAfter(alert);
        quote.unlink();
    }
}
