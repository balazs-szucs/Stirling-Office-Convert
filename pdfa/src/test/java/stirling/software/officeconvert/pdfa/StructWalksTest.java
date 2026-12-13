package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.documentinterchange.markedcontent.PDPropertyList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StructWalksTest {

    @TempDir
    Path dir;

    // One page whose tagged paragraphs are structure elements of the given type, each holding one
    // marked-content item. roleMap is written to the structure root as-is (Tagging may prune it).
    private Path tagged(String name, int paragraphs, String type, Map<String, String> roleMap, boolean alt,
            boolean missingType) throws Exception {
        Path in = dir.resolve(name);
        try (PDDocument d = new PDDocument()) {
            PDPage p = Samples.page(d);
            COSDictionary root = new COSDictionary();
            root.setItem(COSName.TYPE, COSName.STRUCT_TREE_ROOT);
            COSDictionary docElem = new COSDictionary();
            docElem.setItem(COSName.TYPE, COSName.getPDFName("StructElem"));
            docElem.setItem(COSName.S, COSName.getPDFName("Document"));
            docElem.setItem(COSName.P, root);
            docElem.setString(COSName.LANG, "en-GB");
            COSArray kids = new COSArray();
            for (int i = 0; i < paragraphs; i++) {
                COSDictionary para = new COSDictionary();
                para.setItem(COSName.TYPE, COSName.getPDFName("StructElem"));
                if (!missingType) {
                    para.setItem(COSName.S, COSName.getPDFName(type));
                }
                para.setItem(COSName.P, docElem);
                para.setItem(COSName.PG, p.getCOSObject());
                para.setInt(COSName.K, i);
                if (alt) {
                    para.setString(COSName.getPDFName("Alt"), "A paragraph drawn as a picture");
                }
                kids.add(para);
            }
            docElem.setItem(COSName.K, kids);
            root.setItem(COSName.K, docElem);
            COSDictionary roles = new COSDictionary();
            roleMap.forEach(roles::setName);
            root.setItem(COSName.getPDFName("RoleMap"), roles);
            COSDictionary cat = d.getDocumentCatalog().getCOSObject();
            cat.setItem(COSName.STRUCT_TREE_ROOT, root);
            cat.setString(COSName.LANG, "en-GB");
            COSDictionary mark = new COSDictionary();
            mark.setBoolean(COSName.getPDFName("Marked"), true);
            cat.setItem(COSName.MARK_INFO, mark);
            p.getCOSObject().setInt(COSName.STRUCT_PARENTS, 0);
            org.apache.pdfbox.pdmodel.font.PDFont font = Samples.std(Standard14Fonts.FontName.HELVETICA);
            try (PDPageContentStream cs = new PDPageContentStream(d, p)) {
                for (int i = 0; i < paragraphs; i++) {
                    COSDictionary mcid = new COSDictionary();
                    mcid.setInt(COSName.MCID, i);
                    cs.beginMarkedContent(COSName.getPDFName(missingType ? "P" : type),
                            PDPropertyList.create(mcid));
                    Samples.text(cs, font, 10, 50, 700 - (i % 600), "x");
                    cs.endMarkedContent();
                }
            }
            d.save(in.toFile());
        }
        return in;
    }

    private Path untagged(String name) throws Exception {
        Path in = dir.resolve(name);
        try (PDDocument d = new PDDocument()) {
            PDPage p = Samples.page(d);
            try (PDPageContentStream cs = new PDPageContentStream(d, p)) {
                Samples.text(cs, Samples.std(Standard14Fonts.FontName.HELVETICA), 12, 50, 700, "loose");
            }
            d.save(in.toFile());
        }
        return in;
    }

    private PdfToPdfA.Result convert(Path in, Path out, PdfALevel level) throws Exception {
        return PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(level));
    }

    private static StructTree outputTree(Path pdf) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            COSDictionary root = ContentGraph.dict(d.getDocumentCatalog().getCOSObject()
                    .getDictionaryObject(COSName.STRUCT_TREE_ROOT));
            return StructTree.read(root);
        }
    }

    @Test
    void aLargeTreeIsIndexedOnceForTaggingCheckingGroupingAndSlimming() throws Exception {
        int paragraphs = 2500;
        Path in = tagged("large.pdf", paragraphs, "Para", Map.of("Para", "P"), false, false);
        Path out = dir.resolve("large-a2a.pdf");
        long before = StructTree.indexBuilds();
        PdfToPdfA.Result result = convert(in, out, PdfALevel.A2A);
        assertEquals(1, StructTree.indexBuilds() - before,
                "tagging, structure check, wide grouping and slimming share one index build");
        assertEquals(PdfALevel.A2A, result.achievedLevel());
        assertTrue(result.warnings().stream().noneMatch(w -> w.contains("Mapped the structure type Para")),
                result.warnings().toString());
        VeraPdf.assertCompliant(out, PdfALevel.A2A);
        StructTree tree = outputTree(out);
        assertEquals(paragraphs + 1, tree.elements.size());
        assertEquals(paragraphs, tree.byType.getOrDefault("Para", java.util.List.of()).size());
        assertEquals(paragraphs, tree.byResolvedType.getOrDefault("P", java.util.List.of()).size());
        COSDictionary para = tree.byType.get("Para").get(0);
        assertEquals(tree.byType.get("Document").get(0), tree.parents.get(para));
    }

    @Test
    void aTypeWithNoStandardMeaningIsRemappedFromTheIndex() throws Exception {
        Path in = tagged("widget.pdf", 3, "Widget", Map.of(), false, false);
        Path out = dir.resolve("widget-a2a.pdf");
        long before = StructTree.indexBuilds();
        PdfToPdfA.Result result = convert(in, out, PdfALevel.A2A);
        assertEquals(1, StructTree.indexBuilds() - before);
        assertTrue(result.warnings().stream()
                .anyMatch(w -> w.contains("Mapped the structure type Widget")), result.warnings().toString());
        VeraPdf.assertCompliant(out, PdfALevel.A2A);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSDictionary roles = (COSDictionary) d.getDocumentCatalog().getStructureTreeRoot().getCOSObject()
                    .getDictionaryObject(COSName.getPDFName("RoleMap"));
            assertEquals("NonStruct", roles.getNameAsString("Widget"));
        }
    }

    @Test
    void anElementWithNoTypeIsGivenNonStructFromTheIndex() throws Exception {
        Path in = tagged("missing.pdf", 2, "P", Map.of(), false, true);
        Path out = dir.resolve("missing-a2a.pdf");
        long before = StructTree.indexBuilds();
        PdfToPdfA.Result result = convert(in, out, PdfALevel.A2A);
        assertEquals(1, StructTree.indexBuilds() - before);
        assertTrue(result.warnings().stream()
                .anyMatch(w -> w.contains("without a valid type the NonStruct type")),
                result.warnings().toString());
        VeraPdf.assertCompliant(out, PdfALevel.A2A);
        StructTree tree = outputTree(out);
        assertEquals(2, tree.byType.getOrDefault("NonStruct", java.util.List.of()).size());
    }

    @Test
    void aFigureHiddenByARoleMapEntryPrunedByTaggingIsStillRefused() throws Exception {
        // The role map claims Figure means Span. Tagging removes that entry because Figure is a
        // standard type, so the refreshed index resolves the element to Figure again and the
        // missing alternative text must be refused exactly as a fresh walk would refuse it.
        Path in = tagged("figure.pdf", 1, "Figure", Map.of("Figure", "Span"), false, false);
        IOException e = assertThrows(IOException.class,
                () -> convert(in, dir.resolve("figure-a2a.pdf"), PdfALevel.A2A));
        assertTrue(e.getMessage().contains("1 figure without alternative text"), e.getMessage());
        Path fixed = tagged("figure-alt.pdf", 1, "Figure", Map.of("Figure", "Span"), true, false);
        Path out = dir.resolve("figure-alt-a2a.pdf");
        convert(fixed, out, PdfALevel.A2A);
        VeraPdf.assertCompliant(out, PdfALevel.A2A);
    }

    @Test
    void theSynthFixtureConvertsWithOneBuildToTheCommittedOutput() throws Exception {
        Path in = dir.resolve("fixture-input.pdf");
        try (java.io.InputStream stream = getClass().getResourceAsStream("/synth/struct-walks/input.pdf")) {
            java.nio.file.Files.copy(stream, in);
        }
        Path out = dir.resolve("fixture-a2a.pdf");
        long before = StructTree.indexBuilds();
        convert(in, out, PdfALevel.A2A);
        assertEquals(1, StructTree.indexBuilds() - before);
        VeraPdf.assertCompliant(out, PdfALevel.A2A);
        Path committed = dir.resolve("fixture-committed.pdf");
        try (java.io.InputStream stream = getClass().getResourceAsStream("/synth/struct-walks/pdfa.pdf")) {
            java.nio.file.Files.copy(stream, committed);
        }
        assertEquals(outputTree(committed).elements.size(), outputTree(out).elements.size());
        assertEquals(outputTree(committed).byResolvedType.keySet(),
                outputTree(out).byResolvedType.keySet());
    }

    @Test
    void anUntaggedDocumentBuildsNoIndexAndATaggedOneBuildsOneAtLevelB() throws Exception {
        Path loose = untagged("loose.pdf");
        long before = StructTree.indexBuilds();
        convert(loose, dir.resolve("loose-a2b.pdf"), PdfALevel.A2B);
        assertEquals(0, StructTree.indexBuilds() - before);
        Path taggedB = tagged("tagged-b.pdf", 4, "Para", Map.of("Para", "P"), false, false);
        before = StructTree.indexBuilds();
        Path out = dir.resolve("tagged-a2b.pdf");
        convert(taggedB, out, PdfALevel.A2B);
        assertEquals(1, StructTree.indexBuilds() - before,
                "wide grouping builds the index once and slimming reuses it at level b");
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
    }
}
