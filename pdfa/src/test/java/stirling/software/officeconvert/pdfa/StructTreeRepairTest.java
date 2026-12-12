package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StructTreeRepairTest {

    @TempDir
    Path dir;

    private static COSDictionary element(String s, COSDictionary parent, COSDictionary pg, boolean withKid) {
        COSDictionary e = new COSDictionary();
        e.setItem(COSName.TYPE, COSName.STRUCT_ELEM);
        e.setName(COSName.S, s);
        if (parent != null) {
            e.setItem(COSName.P, parent);
        }
        if (pg != null) {
            e.setItem(COSName.PG, pg);
        }
        if (withKid) {
            e.setItem(COSName.K, COSInteger.ZERO);
        }
        return e;
    }

    private static COSArray nums(Object... items) {
        COSArray a = new COSArray();
        for (Object o : items) {
            a.add(o instanceof COSDictionary d ? d : o instanceof COSArray arr ? arr
                    : COSInteger.get(((Number) o).intValue()));
        }
        return a;
    }

    private static COSArray arr(COSDictionary... items) {
        COSArray a = new COSArray();
        for (COSDictionary d : items) {
            a.add(d);
        }
        return a;
    }

    private record Fixture(COSDictionary root, COSDictionary doc, COSDictionary page, List<COSDictionary> elems) {}

    private static Fixture fixture() {
        COSDictionary page = new COSDictionary();
        page.setItem(COSName.TYPE, COSName.PAGE);
        page.setInt(COSName.STRUCT_PARENTS, 0);
        COSDictionary root = new COSDictionary();
        root.setItem(COSName.TYPE, COSName.STRUCT_TREE_ROOT);
        COSDictionary doc = element("Document", root, null, false);
        List<COSDictionary> elems = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            elems.add(element("P", doc, page, true));
        }
        COSArray kids = new COSArray();
        elems.forEach(kids::add);
        doc.setItem(COSName.K, elems.size() == 2 ? arr(elems.get(0), elems.get(1)) : elems.get(0));
        root.setItem(COSName.K, doc);
        return new Fixture(root, doc, page, elems);
    }

    private static void parentTree(COSDictionary root, Object... items) {
        COSDictionary pt = new COSDictionary();
        pt.setItem(COSName.NUMS, nums(items));
        root.setItem(COSName.PARENT_TREE, pt);
    }

    @Test
    void staleKeyAndStaleEntryDoNotMatch() throws Exception {
        Fixture f = fixture();
        f.elems().get(1).removeItem(COSName.K);
        f.doc.setItem(COSName.K, f.elems().get(0));
        parentTree(f.root(), 0, arr(f.elems().get(0), f.elems().get(1)), 7, arr(f.elems().get(0)));
        StructTree tree = StructTree.read(f.root());
        assertFalse(tree.parentTreeMatches());
        tree.rebuildParentTree();
        assertTrue(StructTree.read(f.root()).parentTreeMatches());
        COSDictionary pt = (COSDictionary) f.root().getDictionaryObject(COSName.PARENT_TREE);
        COSArray n = (COSArray) pt.getDictionaryObject(COSName.NUMS);
        assertEquals(2, n.size());
        assertEquals(0, n.getInt(0));
    }

    @Test
    void duplicateAndUnsortedKeysDoNotMatch() throws Exception {
        Fixture f = fixture();
        parentTree(f.root(), 0, arr(f.elems().get(0)), 0, arr(f.elems().get(0)));
        assertFalse(StructTree.read(f.root()).parentTreeMatches());
        Fixture g = fixture();
        COSDictionary page2 = new COSDictionary();
        page2.setItem(COSName.TYPE, COSName.PAGE);
        page2.setInt(COSName.STRUCT_PARENTS, 1);
        g.elems().get(1).setItem(COSName.PG, page2);
        g.elems().get(0).removeItem(COSName.K);
        g.elems().get(1).setItem(COSName.K, COSInteger.ZERO);
        parentTree(g.root(), 1, arr(g.elems().get(1)), 0, arr(g.elems().get(0)));
        assertFalse(StructTree.read(g.root()).parentTreeMatches());
    }

    @Test
    void repairParentsFixesWrongAndMissingParents() throws Exception {
        Fixture f = fixture();
        f.elems().get(0).setItem(COSName.P, f.root());
        f.elems().get(1).removeItem(COSName.P);
        StructTree tree = StructTree.read(f.root());
        assertEquals(2, tree.repairParents());
        assertSame(f.doc(), f.elems().get(0).getDictionaryObject(COSName.P));
        assertSame(f.doc(), f.elems().get(1).getDictionaryObject(COSName.P));
    }

    @Test
    void duplicateMcidClaimIsUnlinkedFromTheLosingElement() throws Exception {
        Fixture f = fixture();
        StructTree tree = StructTree.read(f.root());
        assertEquals(1, tree.unlinkDuplicateMcids());
        assertNull(f.elems().get(1).getDictionaryObject(COSName.K));
        assertEquals(1, tree.mcrs.size());
        assertSame(f.elems().get(0), tree.mcrs.get(0).element());
        tree.rebuildParentTree();
        StructTree rebuilt = StructTree.read(f.root());
        assertTrue(rebuilt.parentTreeMatches());
    }

    @Test
    void trioInputIsRepairedAndValidates() throws Exception {
        Path in = dir.resolve("trio-input.pdf");
        try (InputStream stream = getClass().getResourceAsStream("/synth/fd38-structtree/input.pdf")) {
            assertTrue(stream != null, "synth trio input.pdf missing");
            Files.copy(stream, in);
        }
        Path out = dir.resolve("trio-output.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2A));
        VeraPdf.assertCompliant(out, PdfALevel.A2A);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSDictionary root = (COSDictionary) d.getDocumentCatalog().getCOSObject()
                    .getDictionaryObject(COSName.STRUCT_TREE_ROOT);
            COSDictionary doc = (COSDictionary) root.getDictionaryObject(COSName.K);
            COSArray kids = (COSArray) doc.getDictionaryObject(COSName.K);
            COSDictionary winner = (COSDictionary) kids.getObject(0);
            COSDictionary loser = (COSDictionary) kids.getObject(1);
            assertSame(doc, winner.getDictionaryObject(COSName.P));
            assertNull(loser.getDictionaryObject(COSName.K));
            COSDictionary pt = (COSDictionary) root.getDictionaryObject(COSName.PARENT_TREE);
            COSArray n = (COSArray) pt.getDictionaryObject(COSName.NUMS);
            assertEquals(2, n.size());
            assertEquals(0, n.getInt(0));
            assertSame(winner, ((COSArray) n.getObject(1)).getObject(0));
        }
    }
}
