package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDNameTreeNode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.junit.jupiter.api.Test;

class NamedDestinationsTest {

    @Test
    void manyLinksToNamedDestinationsResolveQuickly() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (PDDocument d = new PDDocument()) {
            PDPage first = new PDPage(PDRectangle.LETTER);
            PDPage second = new PDPage(PDRectangle.LETTER);
            d.addPage(first);
            d.addPage(second);
            COSArray names = new COSArray();
            COSArray annots = new COSArray();
            for (int i = 0; i < 20_000; i++) {
                String name = String.format("d%07d", i);
                names.add(new COSString(name));
                names.add(fit(second.getCOSObject()));
                COSDictionary a = new COSDictionary();
                a.setItem(COSName.TYPE, COSName.ANNOT);
                a.setItem(COSName.SUBTYPE, COSName.LINK);
                a.setItem(COSName.RECT, new PDRectangle(i % 600, 10, 1, 1).getCOSArray());
                a.setItem(COSName.DEST, new COSString(name));
                annots.add(a);
            }
            first.getCOSObject().setItem(COSName.ANNOTS, annots);
            COSDictionary tree = new COSDictionary();
            tree.setItem(COSName.NAMES, names);
            COSDictionary namesDict = new COSDictionary();
            namesDict.setItem(COSName.DESTS, tree);
            d.getDocumentCatalog().getCOSObject().setItem(COSName.NAMES, namesDict);
            d.save(bytes);
        }
        List<PageData.Link> links = new ArrayList<>();
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            try (PDDocument d = Loader.loadPDF(bytes.toByteArray())) {
                new PageReader(d).read(0, 0, true, p -> links.addAll(p.links()));
            }
        });
        assertEquals(PageReader.MAX_LINKS, links.size());
        assertTrue(links.stream().allMatch(l -> l.targetPage() == 1));
    }

    @Test
    void damagedLimitsStillResolve() throws Exception {
        try (Fixture f = new Fixture()) {
            // Limits narrower than the leaf's real names.
            f.useTree(
                    f.internal(
                            null,
                            null,
                            f.internal(
                                    f.names("a", fit(f.p2), "b", fit(f.p3)),
                                    f.limits("a", "a")),
                            f.internal(f.names("c", fit(f.p2)), f.limits("c", "c"))));
            f.assertFinds("a", f.p2);
            f.assertFinds("b", f.p3);
            f.assertFinds("c", f.p2);
            assertNull(f.find("missing"));

            // No Limits on the first kid at all.
            f.useTree(
                    f.internal(
                            null,
                            null,
                            f.internal(f.names("a", fit(f.p2)), null),
                            f.internal(f.names("b", fit(f.p3)), f.limits("b", "b"))));
            f.assertFinds("b", f.p3);

            // Reversed Limits on the first kid.
            f.useTree(
                    f.internal(
                            null,
                            null,
                            f.internal(f.names("a", fit(f.p2)), f.limits("z", "a")),
                            f.internal(f.names("b", fit(f.p3)), f.limits("b", "b"))));
            f.assertFinds("b", f.p3);

            // Single-element Limits on the first kid.
            f.useTree(
                    f.internal(
                            null,
                            null,
                            f.internal(f.names("a", fit(f.p2)), f.limits("a")),
                            f.internal(f.names("b", fit(f.p3)), f.limits("b", "b"))));
            f.assertFinds("b", f.p3);

            // Non-string Limits on the first kid.
            COSArray intLimits = new COSArray();
            intLimits.add(COSInteger.get(1));
            intLimits.add(COSInteger.get(2));
            f.useTree(
                    f.internal(
                            null,
                            null,
                            f.internal(f.names("a", fit(f.p2)), intLimits),
                            f.internal(f.names("b", fit(f.p3)), f.limits("b", "b"))));
            f.assertFinds("b", f.p3);

            // Lying Limits one level up, correct ones at the leaf.
            f.useTree(
                    f.internal(
                            null,
                            null,
                            f.internal(
                                    null,
                                    f.limits("a", "a"),
                                    f.internal(f.names("a", fit(f.p2), "b", fit(f.p3)), f.limits("a", "b"))),
                            f.internal(
                                    null,
                                    f.limits("c", "c"),
                                    f.internal(f.names("c", fit(f.p2)), f.limits("c", "c")))));
            f.assertFinds("b", f.p3);
            f.assertFinds("c", f.p2);
        }
    }

    @Test
    void namesAndKidsTogetherAndBadKidsStillResolve() throws Exception {
        try (Fixture f = new Fixture()) {
            // One node carrying both /Names and /Kids.
            f.useTree(
                    f.internal(
                            f.names("a", fit(f.p2)),
                            null,
                            f.internal(f.names("b", fit(f.p3)), f.limits("b", "b"))));
            f.assertFinds("a", f.p2);
            f.assertFinds("b", f.p3);

            // A non-dictionary kid ahead of the real kids.
            f.useTree(
                    f.internal(
                            null,
                            null,
                            COSInteger.get(42),
                            f.internal(f.names("b", fit(f.p3)), f.limits("b", "b")),
                            f.internal(f.names("a", fit(f.p2)), f.limits("a", "a"))));
            f.assertFinds("b", f.p3);
            f.assertFinds("a", f.p2);

            // An empty kid (neither /Names nor /Kids, no /Limits) first.
            f.useTree(
                    f.internal(
                            null,
                            null,
                            f.internal(null, null),
                            f.internal(f.names("b", fit(f.p3)), f.limits("b", "b"))));
            f.assertFinds("b", f.p3);
        }
    }

    @Test
    void duplicateAndUnsortedNamesKeepTheirWinners() throws Exception {
        try (Fixture f = new Fixture()) {
            // Duplicate across kids with overlapping Limits: the first kid wins.
            f.useTree(
                    f.internal(
                            null,
                            null,
                            f.internal(f.names("a", fit(f.p2), "b", fit(f.p2)), f.limits("a", "b")),
                            f.internal(f.names("b", fit(f.p3), "c", fit(f.p3)), f.limits("b", "c"))));
            f.assertFinds("b", f.p2);
            f.assertFinds("c", f.p3);

            // Duplicate inside one leaf: PDFBox's map keeps the last entry.
            f.useTree(f.internal(f.names("a", fit(f.p2), "a", fit(f.p3)), null));
            f.assertFinds("a", f.p3);

            // Unsorted leaf whose Limits span the real names.
            f.useTree(f.internal(f.names("c", fit(f.p3), "a", fit(f.p2)), f.limits("a", "c")));
            f.assertFinds("a", f.p2);
            f.assertFinds("c", f.p3);
            assertNull(f.find("b"));
        }
    }

    @Test
    void encodingMismatchedNamesStillResolve() throws Exception {
        String cafe = "caf\u00e9";
        String garbled = "caf\u00c3\u00a9";
        String noBom = "\0c\0a\0f\0\u00e9";
        byte[] utf8 = cafe.getBytes(StandardCharsets.UTF_8);
        byte[] utf16NoBom = cafe.getBytes(StandardCharsets.UTF_16BE);
        try (Fixture f = new Fixture()) {
            // Tree key written as UTF-8 bytes in a string; link name in PDFDocEncoding.
            f.useTree(f.internal(f.names(new COSString(utf8), fit(f.p3)), null));
            f.assertFinds(cafe, f.p3);

            // Tree key in PDFDocEncoding; link name arrived as UTF-8 bytes in a
            // string, which PDFBox read as PDFDocEncoding ("cafÃ©").
            f.useTree(f.internal(f.names(cafe, fit(f.p3)), null));
            f.assertFinds(garbled, f.p3);

            // Tree key as BOM-less UTF-16BE.
            f.useTree(f.internal(f.names(new COSString(utf16NoBom), fit(f.p3)), null));
            f.assertFinds(cafe, f.p3);

            // Link name as BOM-less UTF-16BE, tree key in PDFDocEncoding.
            f.useTree(f.internal(f.names(cafe, fit(f.p3)), null));
            f.assertFinds(noBom, f.p3);

            // /Dests dictionary key as a single PDFDocEncoding byte in a name.
            COSDictionary dests = new COSDictionary();
            dests.setItem(
                    COSName.getPDFName(new byte[] {'c', 'a', 'f', (byte) 0xe9}), fit(f.p3));
            f.doc.getDocumentCatalog().getCOSObject().setItem(COSName.DESTS, dests);
            f.assertFinds(cafe, f.p3);
            f.doc.getDocumentCatalog().getCOSObject().removeItem(COSName.DESTS);

            // /Dests dictionary key as UTF-8 bytes in a name (exact path control).
            COSDictionary destsUtf8 = new COSDictionary();
            destsUtf8.setItem(COSName.getPDFName(utf8), fit(f.p3));
            f.doc.getDocumentCatalog().getCOSObject().setItem(COSName.DESTS, destsUtf8);
            f.assertFinds(cafe, f.p3);
            f.doc.getDocumentCatalog().getCOSObject().removeItem(COSName.DESTS);

            // No false hit against an ASCII-only tree.
            f.useTree(f.internal(f.names("a", fit(f.p2)), null));
            assertNull(f.find(cafe));
        }
    }

    @Test
    void resolvesDirectedThenExhaustiveDestinations() throws Exception {
        Random random = new Random(11);
        for (int round = 0; round < 100; round++) {
            try (PDDocument d = new PDDocument()) {
                PDPage page = new PDPage();
                d.addPage(page);
                COSDictionary catalog = d.getDocumentCatalog().getCOSObject();
                List<COSDictionary> made = new ArrayList<>();
                if (random.nextInt(5) > 0) {
                    COSDictionary namesDict = new COSDictionary();
                    namesDict.setItem(COSName.DESTS, node(random, page, 0, made));
                    catalog.setItem(COSName.NAMES, namesDict);
                }
                if (random.nextBoolean()) {
                    COSDictionary dests = new COSDictionary();
                    for (int i = 0; i < 4; i++) {
                        dests.setItem(COSName.getPDFName(name(random)), value(random, page));
                    }
                    catalog.setItem(COSName.DESTS, dests);
                }
                if (!made.isEmpty() && random.nextInt(10) == 0) {
                    COSArray kids = new COSArray();
                    kids.add(made.getFirst());
                    made.get(random.nextInt(made.size())).setItem(COSName.KIDS, kids);
                    made.get(random.nextInt(made.size())).removeItem(COSName.NAMES);
                }
                NamedDestinations fast = new NamedDestinations(d);
                for (int q = 0; q < 30; q++) {
                    PDNamedDestination named = new PDNamedDestination(name(random));
                    // Directed PDFBox search first; only its misses fall through
                    // to the exhaustive flattened-tree oracle (then /Dests).
                    Object expected = outcome(() -> {
                        PDPageDestination directed =
                                d.getDocumentCatalog().findNamedDestinationPage(named);
                        return directed != null ? directed : exhaustive(d, named.getNamedDestination());
                    });
                    Object actual = outcome(() -> fast.find(named.getNamedDestination()));
                    if (expected instanceof PDPageDestination e) {
                        assertTrue(actual instanceof PDPageDestination, "round " + round + " " + actual);
                        // Repaired lookup may reach the same page through the
                        // tree entry instead of the /Dests entry PDFBox used.
                        assertEquals(
                                targetPage(e),
                                targetPage((PDPageDestination) actual),
                                "round " + round + " " + named.getNamedDestination());
                    } else {
                        assertEquals(expected, actual, "round " + round + " " + named.getNamedDestination());
                    }
                }
            }
        }
    }

    private static PDPageDestination exhaustive(PDDocument d, String name) throws IOException {
        var names = d.getDocumentCatalog().getNames();
        PDNameTreeNode<PDPageDestination> root = names == null ? null : names.getDests();
        if (root != null) {
            Map<String, PDPageDestination> flat = new LinkedHashMap<>();
            collectExhaustive(
                    root,
                    flat,
                    Collections.newSetFromMap(new IdentityHashMap<>()),
                    Collections.newSetFromMap(new IdentityHashMap<>()));
            if (flat.get(name) != null) {
                return flat.get(name);
            }
        }
        var dests = d.getDocumentCatalog().getDests();
        return dests == null ? null : (PDPageDestination) dests.getDestination(name);
    }

    private static void collectExhaustive(
            PDNameTreeNode<PDPageDestination> tree,
            Map<String, PDPageDestination> out,
            Set<COSDictionary> onPath,
            Set<COSDictionary> seen)
            throws IOException {
        COSDictionary cos = tree.getCOSObject();
        if (!onPath.add(cos)) {
            return;
        }
        try {
            if (!seen.add(cos)) {
                return;
            }
            Map<String, PDPageDestination> names;
            try {
                names = tree.getNames();
            } catch (IOException e) {
                names = null;
            }
            if (names != null) {
                for (Map.Entry<String, PDPageDestination> e : names.entrySet()) {
                    if (!out.containsKey(e.getKey())) {
                        out.put(e.getKey(), e.getValue());
                    }
                }
            }
            List<PDNameTreeNode<PDPageDestination>> kids = tree.getKids();
            if (kids != null) {
                for (PDNameTreeNode<PDPageDestination> kid : kids) {
                    collectExhaustive(kid, out, onPath, seen);
                }
            }
        } finally {
            onPath.remove(cos);
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final PDDocument doc = new PDDocument();
        private final PDPage p1 = new PDPage();
        private final PDPage p2 = new PDPage();
        private final PDPage p3 = new PDPage();

        Fixture() {
            doc.addPage(p1);
            doc.addPage(p2);
            doc.addPage(p3);
        }

        COSArray names(Object... keyValues) {
            COSArray array = new COSArray();
            for (int i = 0; i < keyValues.length; i += 2) {
                Object key = keyValues[i];
                array.add(key instanceof String s ? new COSString(s) : (COSBase) key);
                array.add((COSBase) keyValues[i + 1]);
            }
            return array;
        }

        COSArray limits(String... values) {
            COSArray array = new COSArray();
            for (String value : values) {
                array.add(new COSString(value));
            }
            return array;
        }

        COSDictionary internal(COSArray names, COSArray limits, COSBase... kids) {
            COSDictionary node = new COSDictionary();
            if (names != null) {
                node.setItem(COSName.NAMES, names);
            }
            if (limits != null) {
                node.setItem(COSName.LIMITS, limits);
            }
            COSArray kidArray = new COSArray();
            if (kids != null) {
                for (COSBase kid : kids) {
                    if (kid != null) {
                        kidArray.add(kid);
                    }
                }
            }
            if (kidArray.size() > 0) {
                node.setItem(COSName.KIDS, kidArray);
            }
            return node;
        }

        void useTree(COSDictionary root) {
            COSDictionary namesDict = new COSDictionary();
            namesDict.setItem(COSName.DESTS, root);
            doc.getDocumentCatalog().getCOSObject().setItem(COSName.NAMES, namesDict);
        }

        PDPageDestination find(String name) throws IOException {
            return new NamedDestinations(doc).find(name);
        }

        void assertFinds(String name, PDPage expected) throws IOException {
            PDPageDestination dest = find(name);
            assertTrue(dest != null, "no destination for " + name);
            PDPage found = dest.getPage();
            assertTrue(found != null, "destination without a page for " + name);
            assertSame(expected.getCOSObject(), found.getCOSObject(), name);
        }

        @Override
        public void close() throws IOException {
            doc.close();
        }
    }

    private static Object targetPage(PDPageDestination dest) {
        PDPage page = dest.getPage();
        return page == null ? dest.getPageNumber() : page.getCOSObject();
    }

    private interface Lookup {
        PDPageDestination get() throws Exception;
    }

    private static Object outcome(Lookup lookup) {
        try {
            PDPageDestination d = lookup.get();
            return d == null ? "none" : d;
        } catch (Exception | StackOverflowError e) {
            return "failed";
        }
    }

    private static COSDictionary node(Random random, PDPage page, int depth, List<COSDictionary> made) {
        COSDictionary node = new COSDictionary();
        made.add(node);
        if (depth < 3 && random.nextInt(3) > 0) {
            COSArray kids = new COSArray();
            for (int i = random.nextInt(4); i > 0; i--) {
                kids.add(random.nextInt(12) == 0 ? COSInteger.get(1) : node(random, page, depth + 1, made));
            }
            node.setItem(COSName.KIDS, kids);
        }
        if (depth == 3 || random.nextInt(3) == 0) {
            COSArray names = new COSArray();
            for (int i = random.nextInt(6); i > 0; i--) {
                names.add(random.nextInt(25) == 0 ? COSInteger.get(2) : new COSString(name(random)));
                names.add(value(random, page));
            }
            node.setItem(COSName.NAMES, names);
        }
        if (depth > 0 && random.nextInt(4) > 0) {
            COSArray limits = new COSArray();
            limits.add(new COSString(name(random)));
            if (random.nextInt(6) > 0) {
                limits.add(new COSString(name(random)));
            }
            node.setItem(COSName.LIMITS, limits);
        }
        return node;
    }

    private static COSBase value(Random random, PDPage page) {
        return switch (random.nextInt(5)) {
            case 0 -> new COSString("x");
            case 1 -> {
                COSDictionary d = new COSDictionary();
                d.setItem(COSName.D, fit(page.getCOSObject()));
                yield d;
            }
            default -> fit(page.getCOSObject());
        };
    }

    private static String name(Random random) {
        return String.valueOf((char) ('a' + random.nextInt(8)));
    }

    private static COSArray fit(COSDictionary page) {
        COSArray dest = new COSArray();
        dest.add(page);
        dest.add(COSName.getPDFName("Fit"));
        return dest;
    }

    private static COSArray fit(PDPage page) {
        return fit(page.getCOSObject());
    }
}
