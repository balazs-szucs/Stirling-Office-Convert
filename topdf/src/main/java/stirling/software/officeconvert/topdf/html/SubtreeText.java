package stirling.software.officeconvert.topdf.html;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Map;

import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

/** Capped subtree text for one conversion, memoised per element.
 *
 * <p>Layout asks for an element's text prefix at every level of a deep page (a panel is measured, then the
 * panel inside it is measured again), so the old walk repeated {@code O(depth * size)} node visits. Here the
 * first ask for an element computes that prefix once, in a single iterative post-order pass over the part of
 * the subtree the cap reaches, and every element completed on the way is memoised at that same cap: a later
 * ask for the element itself, an ancestor that contains it, or a descendant it contains is then served from
 * the memo without walking the subtree again. The walk, order and per-text-node normalisation are exactly
 * those of the uncached walk this replaces, so every answer is the same string.
 *
 * <p>One cache belongs to one {@link HtmlContext}, created after generated content has been inserted and
 * while the DOM is not mutated again, and it is used from the single layout thread, so no synchronisation
 * or invalidation is needed. The memo is a speed optimisation with a budget: entries longer than any caller
 * asks for, and entries past the budget, are simply not kept, and the walk then runs uncached for that ask.
 */
final class SubtreeText {

    /** The largest prefix any caller asks for is the fixed-layer budget; longer answers are not worth keeping. */
    private static final int MAX_STORED = 8_192;

    private static final int MAX_ENTRIES = 200_000;

    private static final int MAX_CHARS = 8_000_000;

    private record Entry(String text, boolean complete) {}

    private static final class Frame {
        private final Element element;
        private final int budget;
        private final StringBuilder text = new StringBuilder();
        private final Deque<Node> pending = new ArrayDeque<>();

        Frame(Element element, int budget) {
            this.element = element;
            this.budget = budget;
            for (int i = element.childNodeSize() - 1; i >= 0; i--) {
                pending.push(element.childNode(i));
            }
        }
    }

    private final Map<Element, Entry> memo = new IdentityHashMap<>();

    private long visits;

    private int chars;

    /** Child nodes examined by uncached walks; a memo hit examines none of the subtree below the hit. */
    long visits() {
        return visits;
    }

    /** At most {@code cap} characters of {@code e}'s text, in document order. */
    String text(Element e, int cap) {
        if (cap <= 0) {
            return "";
        }
        Entry hit = usable(e, cap);
        if (hit != null) {
            return hit.text().length() <= cap ? hit.text() : hit.text().substring(0, cap);
        }
        int storeCap = cap;
        Deque<Frame> stack = new ArrayDeque<>();
        stack.push(new Frame(e, cap));
        String root = "";
        while (!stack.isEmpty()) {
            Frame frame = stack.peek();
            if (frame.text.length() >= storeCap || frame.pending.isEmpty()) {
                boolean complete = frame.pending.isEmpty() && frame.text.length() < storeCap;
                String own = frame.text.toString();
                store(frame.element, new Entry(own, complete));
                stack.pop();
                Frame parent = stack.peek();
                if (parent == null) {
                    root = own;
                } else {
                    int take = Math.min(frame.budget, own.length());
                    if (take > 0) {
                        parent.text.append(own, 0, take);
                    }
                }
                continue;
            }
            Node node = frame.pending.pop();
            visits++;
            if (node instanceof TextNode t) {
                String s = t.text();
                int room = storeCap - frame.text.length();
                frame.text.append(s, 0, Math.min(room, s.length()));
            } else if (node instanceof Element child) {
                int room = storeCap - frame.text.length();
                Entry childHit = usable(child, room);
                if (childHit != null) {
                    frame.text.append(childHit.text(), 0, Math.min(room, childHit.text().length()));
                } else {
                    stack.push(new Frame(child, room));
                }
            } else {
                // Anything else (comments, and the data nodes holding script and style bodies)
                // carries no text of its own, exactly as in the uncached walk.
                for (int i = node.childNodeSize() - 1; i >= 0; i--) {
                    frame.pending.push(node.childNode(i));
                }
            }
        }
        return root.length() <= cap ? root : root.substring(0, cap);
    }

    private Entry usable(Element e, int cap) {
        Entry entry = memo.get(e);
        return entry != null && (entry.complete() || entry.text().length() >= cap) ? entry : null;
    }

    private void store(Element e, Entry entry) {
        int length = entry.text().length();
        if (length > MAX_STORED) {
            return;
        }
        Entry previous = memo.get(e);
        int held = previous == null ? 0 : previous.text().length();
        int entries = memo.size() + (previous == null ? 1 : 0);
        if (entries > MAX_ENTRIES || chars - held + length > MAX_CHARS) {
            return;
        }
        memo.put(e, entry);
        chars += length - held;
    }
}
