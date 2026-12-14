package stirling.software.officeconvert.topdf.markdown;

import java.util.Collections;
import java.util.Map;
import java.util.Set;

import org.commonmark.Extension;
import org.commonmark.node.CustomNode;
import org.commonmark.node.Node;
import org.commonmark.node.Nodes;
import org.commonmark.node.SourceSpans;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;
import org.commonmark.parser.delimiter.DelimiterProcessor;
import org.commonmark.parser.delimiter.DelimiterRun;
import org.commonmark.renderer.NodeRenderer;
import org.commonmark.renderer.html.HtmlNodeRendererContext;
import org.commonmark.renderer.html.HtmlRenderer;
import org.commonmark.renderer.html.HtmlWriter;

/**
 * Pandoc-style highlight and superscript spans: {@code ==marked==} and {@code ^sup^} become
 * {@code <mark>} and {@code <sup>}, exactly like their raw-HTML equivalents. A single
 * {@code ~} is GFM strikethrough, not subscript, so there is no {@code ~sub~} form here;
 * superscript content may not contain spaces.
 */
final class InlineExtensions implements Parser.ParserExtension, HtmlRenderer.HtmlRendererExtension {

    private InlineExtensions() {}

    static Extension create() {
        return new InlineExtensions();
    }

    @Override
    public void extend(Parser.Builder parserBuilder) {
        for (Kind kind : Kind.values()) {
            parserBuilder.customDelimiterProcessor(new Delimiters(kind));
        }
    }

    @Override
    public void extend(HtmlRenderer.Builder rendererBuilder) {
        rendererBuilder.nodeRendererFactory(Spans::new);
    }

    enum Kind {
        HIGHLIGHT("mark", '=', 2),
        SUPERSCRIPT("sup", '^', 1);

        final String tag;
        final char delimiter;
        final int length;

        Kind(String tag, char delimiter, int length) {
            this.tag = tag;
            this.delimiter = delimiter;
            this.length = length;
        }
    }

    static final class Span extends CustomNode {

        private final Kind kind;

        Span(Kind kind) {
            this.kind = kind;
        }

        Kind kind() {
            return kind;
        }
    }

    private static final class Delimiters implements DelimiterProcessor {

        private final Kind kind;

        Delimiters(Kind kind) {
            this.kind = kind;
        }

        @Override
        public char getOpeningCharacter() {
            return kind.delimiter;
        }

        @Override
        public char getClosingCharacter() {
            return kind.delimiter;
        }

        @Override
        public int getMinLength() {
            return kind.length;
        }

        @Override
        public int process(DelimiterRun openingRun, DelimiterRun closingRun) {
            if (openingRun.length() != kind.length || closingRun.length() != kind.length) {
                return 0;
            }
            Text opener = openingRun.getOpener();
            if (opener.getNext() == null || opener.getNext() == closingRun.getCloser()) {
                return 0;
            }
            if (kind == Kind.SUPERSCRIPT && spaced(opener, closingRun.getCloser())) {
                return 0;
            }
            Span span = new Span(kind);
            SourceSpans sourceSpans = new SourceSpans();
            sourceSpans.addAllFrom(openingRun.getOpeners(kind.length));
            for (Node node : Nodes.between(opener, closingRun.getCloser())) {
                span.appendChild(node);
                sourceSpans.addAll(node.getSourceSpans());
            }
            sourceSpans.addAllFrom(closingRun.getClosers(kind.length));
            span.setSourceSpans(sourceSpans.getSourceSpans());
            opener.insertAfter(span);
            return kind.length;
        }
    }

    // Superscript content is a single unspaced run: ^a b^ stays literal text.
    private static boolean spaced(Text opener, Text closer) {
        for (Node node : Nodes.between(opener, closer)) {
            if (containsSpace(node)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsSpace(Node node) {
        if (node instanceof Text text && text.getLiteral().contains(" ")) {
            return true;
        }
        for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
            if (containsSpace(child)) {
                return true;
            }
        }
        return false;
    }

    private static final class Spans implements NodeRenderer {

        private final HtmlNodeRendererContext context;
        private final HtmlWriter html;

        Spans(HtmlNodeRendererContext context) {
            this.context = context;
            this.html = context.getWriter();
        }

        @Override
        public Set<Class<? extends Node>> getNodeTypes() {
            return Set.of(Span.class);
        }

        @Override
        public void render(Node node) {
            String tag = ((Span) node).kind().tag;
            Map<String, String> attributes = context.extendAttributes(node, tag, Collections.emptyMap());
            html.tag(tag, attributes);
            for (Node child = node.getFirstChild(); child != null; ) {
                Node next = child.getNext();
                context.render(child);
                child = next;
            }
            html.tag("/" + tag);
        }
    }
}
