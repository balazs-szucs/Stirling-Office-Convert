package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * PDF/A-3/4 associated files: the catalog/page {@code AF} arrays and the {@code EF} embedded files they point at
 * (with {@code AFRelationship}) must survive conversion together, or the {@code AF} reference must go with the
 * file. See {@code src/test/resources/synth/pdfa4-af/} for the fixture trio.
 */
class AssociatedFilesAfTest {

    private static final COSName AF = COSName.getPDFName("AF");

    private static final COSName AF_RELATIONSHIP = COSName.getPDFName("AFRelationship");

    @TempDir
    Path dir;

    @Test
    void synthTrioKeepsAfAt3bAndPrunesDanglingAfAt4() throws Exception {
        URI inputUri = getClass().getResource("/synth/pdfa4-af/input.pdf").toURI();
        Path input = Path.of(inputUri);
        Path expected = Path.of(getClass().getResource("/synth/pdfa4-af/output.pdf").toURI());

        Path out3 = dir.resolve("trio-3b.pdf");
        PdfToPdfA.convert(input, out3, PdfToPdfA.Options.defaults().level(PdfALevel.A3B));
        VeraPdf.assertCompliant(out3, PdfALevel.A3B);
        byte[] payload = afPayload(out3, true);
        assertNotNull(payload);
        assertEquals(COSName.getPDFName("Source"), afRelationship(out3, true));
        assertEquals(1, afNames(out3, true).size());
        assertArrayEquals(afPayload(expected, true), payload);
        assertEquals(afRelationship(expected, true), afRelationship(out3, true));
        assertNotNull(afPayload(out3, false));

        // The trio input's payload is a PDF/A-3 file, which PDF/A-4 cannot carry: the embedded file is dropped
        // with a named warning, and no AF array may keep pointing at the emptied file specification.
        Path out4 = dir.resolve("trio-4.pdf");
        var result = PdfToPdfA.convert(input, out4, PdfToPdfA.Options.defaults().level(PdfALevel.A4));
        VeraPdf.assertCompliant(out4, PdfALevel.A4);
        assertNull(afPayload(out4, true));
        assertTrue(afNames(out4, true).isEmpty(), afNames(out4, true).toString());
        assertTrue(afNames(out4, false).isEmpty(), afNames(out4, false).toString());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("associated file reference (AF)")),
                result.warnings().toString());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("embedded file")),
                result.warnings().toString());
    }

    @Test
    void partFourKeepsCatalogAndPageAfWhenPayloadIsPdfA4() throws Exception {
        byte[] archive = archive(PdfALevel.A4);
        Path input = Samples.write(dir, "s21_tagged");
        try (PDDocument doc = Loader.loadPDF(Files.readAllBytes(input))) {
            PDComplexFileSpecification fs = spec(doc, "source.pdf", archive);
            fs.getCOSObject().setItem(AF_RELATIONSHIP, COSName.getPDFName("Source"));
            COSArray af = new COSArray();
            af.add(fs.getCOSObject());
            doc.getDocumentCatalog().getCOSObject().setItem(AF, af);
            doc.getPage(0).getCOSObject().setItem(AF, af);
            tree(doc, Map.of("source.pdf", fs));
            doc.save(input.toFile());
        }
        Path output = dir.resolve("kept-4.pdf");
        PdfToPdfA.convert(input, output, PdfToPdfA.Options.defaults().level(PdfALevel.A4));
        VeraPdf.assertCompliant(output, PdfALevel.A4);
        assertArrayEquals(archive, afPayload(output, true));
        assertEquals(COSName.getPDFName("Source"), afRelationship(output, true));
        assertArrayEquals(archive, afPayload(output, false));
        assertEquals(1, afNames(output, true).size());
    }

    @ParameterizedTest
    @EnumSource(value = PdfALevel.class, names = {"A3B", "A4"})
    void afEntriesForUnretainedSpecsArePrunedWhileRetainedOnesStay(PdfALevel level) throws Exception {
        byte[] payload = level.part() == 4 ? archive(level)
                : "FD491-GOOD".getBytes(StandardCharsets.UTF_8);
        Report report = new Report();
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            COSDictionary good = attachment(doc, "good.txt", payload);
            COSDictionary empty = new COSDictionary();
            empty.setString(COSName.F, "empty.txt");
            empty.setItem(COSName.EF, new COSDictionary());
            COSDictionary external = new COSDictionary();
            external.setString(COSName.F, "external.txt");
            COSArray af = new COSArray();
            af.add(empty);
            af.add(good);
            af.add(external);
            doc.getDocumentCatalog().getCOSObject().setItem(AF, af);
            COSArray pageAf = new COSArray();
            pageAf.add(empty);
            page.getCOSObject().setItem(AF, pageAf);
            COSStream form = doc.getDocument().createCOSStream();
            form.setItem(COSName.SUBTYPE, COSName.FORM);
            COSArray formAf = new COSArray();
            formAf.add(empty);
            formAf.add(good);
            form.setItem(AF, formAf);
            PDResources resources = new PDResources();
            COSDictionary objects = new COSDictionary();
            objects.setItem("Fm", form);
            resources.getCOSObject().setItem(COSName.XOBJECT, objects);
            page.setResources(resources);

            EmbeddedFiles.run(doc, level, report);

            assertTrue(good.containsKey(COSName.EF));
            assertEquals("Unspecified", good.getNameAsString(AF_RELATIONSHIP));
            COSArray catalog = ContentGraph.array(doc.getDocumentCatalog().getCOSObject().getDictionaryObject(AF));
            assertNotNull(catalog);
            assertEquals(1, catalog.size(), catalog.toString());
            assertEquals(good, catalog.getObject(0));
            assertFalse(page.getCOSObject().containsKey(AF));
            COSArray keptForm = ContentGraph.array(form.getDictionaryObject(AF));
            assertNotNull(keptForm);
            assertEquals(1, keptForm.size());
            assertEquals(good, keptForm.getObject(0));
            assertTrue(report.warnings().stream().anyMatch(w -> w.contains("associated file reference (AF)")),
                    report.warnings().toString());
        }
    }

    private byte[] archive(PdfALevel level) throws Exception {
        Path input = Samples.write(dir, "s21_tagged");
        Path output = dir.resolve("archive-" + level + ".pdf");
        PdfToPdfA.convert(input, output, PdfToPdfA.Options.defaults().level(level));
        return Files.readAllBytes(output);
    }

    private static PDComplexFileSpecification spec(PDDocument doc, String name, byte[] bytes) throws Exception {
        PDComplexFileSpecification fs = new PDComplexFileSpecification();
        fs.setFile(name);
        fs.setFileUnicode(name);
        PDEmbeddedFile file = new PDEmbeddedFile(doc, new ByteArrayInputStream(bytes));
        file.setSubtype("application/pdf");
        fs.setEmbeddedFile(file);
        fs.setEmbeddedFileUnicode(file);
        return fs;
    }

    private static COSDictionary attachment(PDDocument doc, String name, byte[] payload) throws Exception {
        COSStream file = doc.getDocument().createCOSStream();
        try (OutputStream out = file.createOutputStream()) {
            out.write(payload);
        }
        COSDictionary ef = new COSDictionary();
        ef.setItem(COSName.F, file);
        COSDictionary spec = new COSDictionary();
        spec.setString(COSName.F, name);
        spec.setItem(COSName.EF, ef);
        return spec;
    }

    private static void tree(PDDocument doc, Map<String, PDComplexFileSpecification> files) throws Exception {
        PDEmbeddedFilesNameTreeNode tree = new PDEmbeddedFilesNameTreeNode();
        tree.setNames(files);
        PDDocumentNameDictionary names = new PDDocumentNameDictionary(doc.getDocumentCatalog());
        names.setEmbeddedFiles(tree);
        doc.getDocumentCatalog().setNames(names);
    }

    private static java.util.List<String> afNames(Path pdf, boolean catalog) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            COSDictionary owner = catalog ? doc.getDocumentCatalog().getCOSObject()
                    : doc.getPage(0).getCOSObject();
            COSArray af = ContentGraph.array(owner.getDictionaryObject(AF));
            if (af == null) {
                return java.util.List.of();
            }
            java.util.List<String> names = new java.util.ArrayList<>();
            for (int i = 0; i < af.size(); i++) {
                COSDictionary fs = ContentGraph.dict(af.getObject(i));
                names.add(fs == null ? "?" : EmbeddedFiles.fileName(fs));
            }
            return names;
        }
    }

    private static byte[] afPayload(Path pdf, boolean catalog) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            COSDictionary owner = catalog ? doc.getDocumentCatalog().getCOSObject()
                    : doc.getPage(0).getCOSObject();
            COSArray af = ContentGraph.array(owner.getDictionaryObject(AF));
            if (af == null || af.size() == 0) {
                return null;
            }
            COSDictionary fs = ContentGraph.dict(af.getObject(0));
            COSDictionary ef = fs == null ? null : ContentGraph.dict(fs.getDictionaryObject(COSName.EF));
            if (ef == null) {
                return null;
            }
            for (COSName key : java.util.List.of(COSName.F, COSName.UF)) {
                if (ef.getDictionaryObject(key) instanceof COSStream stream) {
                    try (var in = stream.createInputStream()) {
                        return in.readAllBytes();
                    }
                }
            }
            return null;
        }
    }

    private static COSName afRelationship(Path pdf, boolean catalog) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            COSDictionary owner = catalog ? doc.getDocumentCatalog().getCOSObject()
                    : doc.getPage(0).getCOSObject();
            COSArray af = ContentGraph.array(owner.getDictionaryObject(AF));
            if (af == null || af.size() == 0) {
                return null;
            }
            COSDictionary fs = ContentGraph.dict(af.getObject(0));
            return fs == null ? null : fs.getCOSName(AF_RELATIONSHIP);
        }
    }
}
