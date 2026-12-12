package stirling.software.officeconvert.topdf.markdown;

import java.util.ArrayList;
import java.util.List;

import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.Node;
import org.commonmark.node.Text;
import org.commonmark.parser.PostProcessor;

/**
 * Enforces the {@link SafeUrls} allowlist on the parsed tree: links and images whose destination is
 * not allowed are unwrapped so their text (link label or image alt text) renders as plain text,
 * while allowed destinations are replaced by their normalized form. Runs after {@link Autolinks}
 * so bare and angle autolinks are covered by the same policy as inline and reference links. The
 * renderer's own {@link SafeUrls} sanitizer stays in place as a second line of defence.
 */
final class LinkSanitizer implements PostProcessor {

    private static final SafeUrls SAFE = new SafeUrls();

    @Override
    public Node process(Node document) {
        List<Link> links = new ArrayList<>();
        List<Image> images = new ArrayList<>();
        document.accept(new AbstractVisitor() {
            @Override
            public void visit(Link link) {
                links.add(link);
                visitChildren(link);
            }

            @Override
            public void visit(Image image) {
                images.add(image);
                visitChildren(image);
            }
        });
        for (Image image : images) {
            String clean = SAFE.sanitizeImageUrl(image.getDestination());
            if (clean.isEmpty()) {
                unwrapImage(image);
            } else {
                image.setDestination(clean);
            }
        }
        for (Link link : links) {
            String clean = SAFE.sanitizeLinkUrl(link.getDestination());
            if (clean.isEmpty()) {
                unwrap(link);
            } else {
                link.setDestination(clean);
            }
        }
        return document;
    }

    /*
     * A neutralized image becomes its alt text in brackets, the same missing-picture label the HTML
     * pipeline renders for a picture it cannot load. An image with no alt text inside a (safe) link
     * leaves a non-breaking-space placeholder instead, so the link keeps its clickable area and alt
     * width downstream instead of collapsing to an empty anchor.
     */
    private static void unwrapImage(Image image) {
        if (image.getParent() == null) {
            return;
        }
        if (image.getFirstChild() == null) {
            if (image.getParent() instanceof Link) {
                image.insertBefore(new Text("\u00A0"));
            }
            image.unlink();
            return;
        }
        image.insertBefore(new Text("["));
        Node child;
        while ((child = image.getFirstChild()) != null) {
            child.unlink();
            image.insertBefore(child);
        }
        image.insertBefore(new Text("]"));
        image.unlink();
    }

    private static void unwrap(Node node) {
        if (node.getParent() == null) {
            return;
        }
        Node child;
        while ((child = node.getFirstChild()) != null) {
            child.unlink();
            node.insertBefore(child);
        }
        node.unlink();
    }
}
