package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentCatalog;
import org.apache.pdfbox.pdmodel.PDDocumentNameDestinationDictionary;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.common.PDNameTreeNode;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;

final class NamedDestinations {

    static final long MAX_STEPS = 20_000_000;

    private final PDDocumentCatalog catalog;
    private final Map<String, PDPageDestination> found = new HashMap<>();
    private final Map<COSDictionary, Node> nodes = new IdentityHashMap<>();
    private Map<String, PDPageDestination> flat;
    private Map<String, PDPageDestination> byVariant;
    private long steps;

    NamedDestinations(PDDocument document) {
        catalog = document.getDocumentCatalog();
    }

    PDPageDestination find(String name) throws IOException {
        if (name == null) {
            return null;
        }
        if (found.containsKey(name)) {
            return found.get(name);
        }
        // The Limits-guided search is exact for well-formed trees; only when it
        // misses do we fall back to repaired interpretations (flattened tree,
        // encoding variants, then the /Dests dictionary), so a destination that
        // is present under a damaged tree is not lost to a routing lie.
        PDPageDestination dest = fromTree(name);
        if (dest == null) {
            dest = fromFlat(name);
        }
        if (dest == null) {
            dest = fromFlatByVariant(name);
        }
        if (dest == null) {
            PDDocumentNameDestinationDictionary dests = catalog.getDests();
            if (dests != null) {
                dest = (PDPageDestination) dests.getDestination(name);
            }
        }
        if (dest == null) {
            dest = fromDestsByVariant(name);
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

    private PDPageDestination fromFlat(String name) throws IOException {
        return flat().get(name);
    }

    private Map<String, PDPageDestination> flat() throws IOException {
        if (flat != null) {
            return flat;
        }
        Map<String, PDPageDestination> built = new LinkedHashMap<>();
        PDDocumentNameDictionary names = catalog.getNames();
        PDNameTreeNode<PDPageDestination> root = names == null ? null : names.getDests();
        if (root != null) {
            collect(root, built);
        }
        flat = built;
        return built;
    }

    // Document-order flattening: at each node its Names entries first, then its
    // Kids in order, ignoring Limits entirely. The first entry for a name wins
    // across nodes; duplicates inside one leaf keep PDFBox's map (last) entry.
    // Iterative so a deep, unbalanced tree cannot overflow the stack. Branches
    // that loop back to an ancestor, or whose Names PDFBox cannot parse, are
    // skipped here: the directed search above still reports those failures
    // when they lie on its path, and skipping keeps a bad off-path branch from
    // hiding a good destination elsewhere (or in /Dests).
    private void collect(PDNameTreeNode<PDPageDestination> root, Map<String, PDPageDestination> out)
            throws IOException {
        Set<COSDictionary> onPath = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<Frame> stack = new ArrayDeque<>();
        enter(root, out, onPath, seen, stack);
        while (!stack.isEmpty()) {
            Frame frame = stack.peek();
            if (frame.node.kids == null || frame.index >= frame.node.kids.size()) {
                stack.pop();
                onPath.remove(frame.cos);
                continue;
            }
            Kid kid = frame.node.kids.get(frame.index++);
            step();
            enter(kid.node, out, onPath, seen, stack);
        }
    }

    private void enter(
            PDNameTreeNode<PDPageDestination> tree,
            Map<String, PDPageDestination> out,
            Set<COSDictionary> onPath,
            Set<COSDictionary> seen,
            Deque<Frame> stack)
            throws IOException {
        step();
        COSDictionary cos = tree.getCOSObject();
        if (onPath.contains(cos)) {
            return;
        }
        if (!seen.add(cos)) {
            return;
        }
        onPath.add(cos);
        Node node = nodeQuiet(tree);
        if (node.names != null) {
            for (Map.Entry<String, PDPageDestination> e : node.names.entrySet()) {
                step();
                if (!out.containsKey(e.getKey())) {
                    out.put(e.getKey(), e.getValue());
                }
            }
        }
        stack.push(new Frame(node, cos));
    }

    private PDPageDestination fromFlatByVariant(String name) throws IOException {
        if (byVariant == null) {
            Map<String, PDPageDestination> built = new LinkedHashMap<>();
            for (Map.Entry<String, PDPageDestination> e : flat().entrySet()) {
                step();
                for (String variant : variants(e.getKey())) {
                    if (!built.containsKey(variant)) {
                        built.put(variant, e.getValue());
                    }
                }
            }
            byVariant = built;
        }
        for (String variant : variants(name)) {
            if (byVariant.containsKey(variant)) {
                return byVariant.get(variant);
            }
        }
        return null;
    }

    private PDPageDestination fromDestsByVariant(String name) throws IOException {
        PDDocumentNameDestinationDictionary dests = catalog.getDests();
        if (dests == null) {
            return null;
        }
        Set<String> wanted = variants(name);
        COSDictionary dict = dests.getCOSObject();
        for (COSBase key : dict.keySet()) {
            if (!(key instanceof COSName cosName)) {
                continue;
            }
            step();
            boolean hit = false;
            for (String variant : variantsFromBytes(cosName.getBytes())) {
                if (wanted.contains(variant)) {
                    hit = true;
                    break;
                }
            }
            if (!hit) {
                continue;
            }
            COSBase item = dict.getDictionaryObject(cosName);
            PDDestination created = null;
            if (item instanceof COSArray) {
                created = PDDestination.create(item);
            } else if (item instanceof COSDictionary inner && inner.containsKey(COSName.D)) {
                created = PDDestination.create(inner.getDictionaryObject(COSName.D));
            }
            if (created instanceof PDPageDestination page) {
                return page;
            }
        }
        return null;
    }

    // A name read under a different string encoding than its counterpart:
    // PDFBox decodes text strings as PDFDocEncoding (or UTF-16BE with a BOM)
    // and name objects as UTF-8, so bytes written as UTF-8 in a string, as a
    // single PDFDocEncoding byte in a name, or as BOM-less UTF-16BE arrive as
    // different Java strings for what the producer meant as one name. Offer
    // those readings as variants; exact matches have already been tried.
    static Set<String> variants(String s) {
        Set<String> out = new LinkedHashSet<>();
        out.add(s);
        for (byte[] bytes : byteForms(s)) {
            out.addAll(variantsFromBytesShape(bytes));
            out.add(new COSString(bytes).getString());
        }
        return out;
    }

    private static List<byte[]> byteForms(String s) {
        List<byte[]> forms = new ArrayList<>(2);
        // COSString encodes as PDFDocEncoding when every character is in it,
        // and switches to UTF-16BE with a BOM otherwise.
        byte[] pdfDoc = new COSString(s).getBytes();
        if (pdfDoc.length < 2 || (pdfDoc[0] & 0xff) != 0xfe || (pdfDoc[1] & 0xff) != 0xff) {
            forms.add(pdfDoc);
        }
        boolean latin1 = true;
        byte[] bytes = new byte[s.length()];
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c > 0xff) {
                latin1 = false;
                break;
            }
            bytes[i] = (byte) c;
        }
        if (latin1 && (forms.isEmpty() || !Arrays.equals(forms.get(0), bytes))) {
            forms.add(bytes);
        }
        return forms;
    }

    private static Set<String> variantsFromBytes(byte[] bytes) {
        Set<String> out = new LinkedHashSet<>(variantsFromBytesShape(bytes));
        out.add(new COSString(bytes).getString());
        out.add(new String(bytes, StandardCharsets.ISO_8859_1));
        return out;
    }

    private static Set<String> variantsFromBytesShape(byte[] bytes) {
        Set<String> out = new LinkedHashSet<>();
        String utf8 = strictUtf8(bytes);
        if (utf8 != null) {
            out.add(utf8);
        }
        String utf16 = noBomUtf16(bytes);
        if (utf16 != null) {
            out.add(utf16);
        }
        return out;
    }

    private static String strictUtf8(byte[] bytes) {
        CharsetDecoder decoder =
                StandardCharsets.UTF_8
                        .newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            String decoded = decoder.decode(ByteBuffer.wrap(bytes)).toString();
            return decoded.indexOf('\0') < 0 ? decoded : null;
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    private static String noBomUtf16(byte[] bytes) {
        if (bytes.length < 2 || (bytes.length & 1) != 0) {
            return null;
        }
        for (int i = 0; i < bytes.length; i += 2) {
            if (bytes[i] != 0 || bytes[i + 1] == 0) {
                return null;
            }
        }
        String decoded = new String(bytes, StandardCharsets.UTF_16BE);
        return decoded.indexOf('\0') < 0 ? decoded : null;
    }

    private Node node(PDNameTreeNode<PDPageDestination> tree) throws IOException {
        Node node = nodeQuiet(tree);
        node.rethrow();
        return node;
    }

    private Node nodeQuiet(PDNameTreeNode<PDPageDestination> tree) {
        Node node = nodes.get(tree.getCOSObject());
        if (node == null) {
            node = new Node(tree);
            nodes.put(tree.getCOSObject(), node);
        }
        return node;
    }

    private void step() throws IOException {
        if (++steps > MAX_STEPS) {
            throw new IOException("The named destination tree is too large to search");
        }
    }

    private static final class Frame {
        private final Node node;
        private final COSDictionary cos;
        private int index;

        Frame(Node node, COSDictionary cos) {
            this.node = node;
            this.cos = cos;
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
            } catch (IOException e) {
                ioFailure = e;
            } catch (RuntimeException e) {
                failure = e;
            }
            try {
                List<PDNameTreeNode<PDPageDestination>> children = tree.getKids();
                if (children != null) {
                    kids = new ArrayList<>(children.size());
                    for (PDNameTreeNode<PDPageDestination> child : children) {
                        kids.add(new Kid(child, child.getLowerLimit(), child.getUpperLimit()));
                    }
                }
            } catch (RuntimeException e) {
                if (names == null && ioFailure == null && failure == null) {
                    failure = e;
                }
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
