package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentCatalog;
import org.apache.pdfbox.pdmodel.PDDocumentNameDestinationDictionary;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.common.PDNameTreeNode;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;

final class NamedDestinations {

    static String mangle(String raw) {
        if (raw == null) {
            return "d_dest";
        }
        StringBuilder sb = new StringBuilder("d_");
        for (int i = 0; i < raw.length() && sb.length() < 40; i++) {
            char c = raw.charAt(i);
            sb.append(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_' ? c : '_');
        }
        return sb.length() > 2 ? sb.toString() : "d_dest";
    }

    static final long MAX_STEPS = 20_000_000;

    private final PDDocumentCatalog catalog;
    private final Map<String, PDPageDestination> found = new HashMap<>();
    private final Map<COSDictionary, Node> nodes = new IdentityHashMap<>();
    private long steps;

    NamedDestinations(PDDocument document) {
        catalog = document.getDocumentCatalog();
    }

    java.util.List<String> names() {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        try {
            org.apache.pdfbox.cos.COSBase destsBase = catalog.getCOSObject()
                    .getItem(org.apache.pdfbox.cos.COSName.DESTS);
            while (destsBase instanceof org.apache.pdfbox.cos.COSObject indirect) {
                destsBase = indirect.getObject();
            }
            org.apache.pdfbox.cos.COSDictionary dests = destsBase instanceof org.apache.pdfbox.cos.COSDictionary d
                    ? d : null;
            if (dests != null) {
                for (org.apache.pdfbox.cos.COSName key : dests.keySet()) {
                    out.add(key.getName());
                }
            }
            org.apache.pdfbox.pdmodel.PDDocumentNameDictionary names = catalog.getNames();
            var tree = names == null ? null : names.getDests();
            java.util.Set<org.apache.pdfbox.cos.COSDictionary> seen = java.util.Collections
                    .newSetFromMap(new java.util.IdentityHashMap<>());
            java.util.Deque<org.apache.pdfbox.pdmodel.common.PDNameTreeNode<PDPageDestination>> queue = new java.util.ArrayDeque<>();
            if (tree != null) {
                queue.add(tree);
            }
            while (!queue.isEmpty() && out.size() < MAX_STEPS / 1000) {
                var node = queue.poll();
                if (!seen.add(node.getCOSObject())) {
                    continue;
                }
                Map<String, PDPageDestination> leaf = null;
                try {
                    leaf = node.getNames();
                } catch (IOException | RuntimeException e) {
                    leaf = null;
                }
                if (leaf != null) {
                    out.addAll(leaf.keySet());
                } else {
                    try {
                        if (node.getKids() != null) {
                            queue.addAll(node.getKids());
                        }
                    } catch (RuntimeException e) {
                    }
                }
            }
        } catch (RuntimeException e) {
        }
        return java.util.List.copyOf(out);
    }

    PDPageDestination find(String name) throws IOException {
        if (found.containsKey(name)) {
            return found.get(name);
        }
        PDPageDestination dest = fromTree(name);
        if (dest == null) {
            PDDocumentNameDestinationDictionary dests = catalog.getDests();
            if (dests != null) {
                dest = (PDPageDestination) dests.getDestination(name);
            }
        }
        found.put(name, dest);
        return dest;
    }

    private PDPageDestination fromTree(String name) throws IOException {
        PDDocumentNameDictionary names = catalog.getNames();
        PDNameTreeNode<PDPageDestination> at = names == null ? null : names.getDests();
        Set<COSDictionary> path = Collections.newSetFromMap(new IdentityHashMap<>());
        while (at != null) {
            if (!path.add(at.getCOSObject())) {
                throw new IOException("The named destination tree loops");
            }
            Node node = node(at);
            if (node.names != null) {
                return node.names.get(name);
            }
            at = node.next(name, this);
        }
        return null;
    }

    private Node node(PDNameTreeNode<PDPageDestination> tree) throws IOException {
        Node node = nodes.get(tree.getCOSObject());
        if (node == null) {
            node = new Node(tree);
            nodes.put(tree.getCOSObject(), node);
        }
        node.rethrow();
        return node;
    }

    private void step() throws IOException {
        if (++steps > MAX_STEPS) {
            throw new IOException("The named destination tree is too large to search");
        }
    }

    private static final class Node {

        private Map<String, PDPageDestination> names;
        private List<Kid> kids;
        private IOException ioFailure;
        private RuntimeException failure;

        Node(PDNameTreeNode<PDPageDestination> tree) {
            try {
                names = tree.getNames();
                if (names == null) {
                    List<PDNameTreeNode<PDPageDestination>> children = tree.getKids();
                    if (children != null) {
                        kids = new ArrayList<>(children.size());
                        for (PDNameTreeNode<PDPageDestination> child : children) {
                            kids.add(new Kid(child, child.getLowerLimit(), child.getUpperLimit()));
                        }
                    }
                }
            } catch (IOException e) {
                ioFailure = e;
            } catch (RuntimeException e) {
                failure = e;
            }
        }

        void rethrow() throws IOException {
            if (ioFailure != null) {
                throw ioFailure;
            }
            if (failure != null) {
                throw failure;
            }
        }

        PDNameTreeNode<PDPageDestination> next(String name, NamedDestinations owner) throws IOException {
            if (kids == null) {
                return null;
            }
            for (Kid kid : kids) {
                owner.step();
                if (kid.holds(name)) {
                    return kid.node;
                }
            }
            return null;
        }
    }

    private record Kid(PDNameTreeNode<PDPageDestination> node, String lower, String upper) {

        boolean holds(String name) {
            return upper == null || lower == null || upper.compareTo(lower) < 0
                    || (lower.compareTo(name) <= 0 && upper.compareTo(name) >= 0);
        }
    }
}
