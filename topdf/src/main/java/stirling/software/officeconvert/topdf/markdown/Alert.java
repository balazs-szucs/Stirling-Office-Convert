package stirling.software.officeconvert.topdf.markdown;

import org.commonmark.node.CustomBlock;
import org.commonmark.node.Node;

final class Alert extends CustomBlock {

    private final String kind;

    private final Node title;

    Alert(String kind) {
        this(kind, null);
    }

    Alert(String kind, Node title) {
        this.kind = kind;
        this.title = title;
    }

    String kind() {
        return kind;
    }

    /** Inline title nodes held by a paragraph, or null when the type name is the title. */
    Node title() {
        return title;
    }
}
