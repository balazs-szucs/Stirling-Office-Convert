package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationFileAttachment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** PDF/A-4e and 4f keep arbitrary embedded files; plain PDF/A-4 and 2b do not. */
class PdfA4eFTest {

    private static final byte[] BINARY = {0, 1, 2, 10, 13, 40, 41, 92, 127, (byte) 128, (byte) 255};

    private static final byte[] TEXT = "fd89 payload\n".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path dir;

    @Test
    void levelsParseAndLabel() {
        assertEquals(PdfALevel.A4, PdfALevel.parse("4"));
        assertEquals(PdfALevel.A4E, PdfALevel.parse("4e"));
        assertEquals(PdfALevel.A4F, PdfALevel.parse("PDF/A-4f"));
        assertEquals("E", PdfALevel.A4E.conformance());
        assertEquals("F", PdfALevel.A4F.conformance());
        assertEquals("PDF/A-4e", PdfALevel.A4E.label());
        assertEquals("PDF/A-4f", PdfALevel.A4F.label());
        assertEquals(2.0f, PdfALevel.A4E.pdfVersion());
    }

    @Test
    void arbitraryAttachmentsSurviveOnlyAtFourEAndFourF() throws Exception {
        Path input = inputWithTextAndBinary();
        for (PdfALevel level : java.util.List.of(PdfALevel.A2B, PdfALevel.A4)) {
            Path out = dir.resolve("dropped-" + level + ".pdf");
            PdfToPdfA.convert(input, out, PdfToPdfA.Options.defaults().level(level));
            VeraPdf.assertCompliant(out, level);
            assertTrue(files(out).isEmpty(), level.label() + " must not keep arbitrary files");
            if (level == PdfALevel.A4) {
                assertFalse(xmp(out).contains("<pdfaid:conformance>"), xmp(out));
            } else {
                assertTrue(xmp(out).contains("<pdfaid:conformance>B</pdfaid:conformance>"), xmp(out));
            }
            assertEquals(0, catalogAf(out), level.label() + " must not keep a dangling AF association");
        }
        for (PdfALevel level : java.util.List.of(PdfALevel.A4E, PdfALevel.A4F)) {
            Path out = dir.resolve("kept-" + level + ".pdf");
            PdfToPdfA.convert(input, out, PdfToPdfA.Options.defaults().level(level));
            VeraPdf.assertCompliant(out, level);
            Map<String, byte[]> kept = files(out);
            assertArrayEquals(TEXT, kept.get("data.txt"), level.label());
            assertArrayEquals(BINARY, kept.get("payload.bin"), level.label());
            assertTrue(xmp(out).contains("<pdfaid:conformance>" + level.conformance()
                    + "</pdfaid:conformance>"), xmp(out));
            assertTrue(xmp(out).contains("<pdfaid:rev>2020</pdfaid:rev>"), xmp(out));
            assertEquals(1, catalogAf(out), level.label() + " keeps the association of a retained file");
        }
    }

    @Test
    void fourFWithoutAttachmentsStillCarriesAnEmbeddedFilesTree() throws Exception {
        Path input = Samples.write(dir, "s21_tagged");
        Path outF = dir.resolve("bare-4f.pdf");
        PdfToPdfA.convert(input, outF, PdfToPdfA.Options.defaults().level(PdfALevel.A4F));
        VeraPdf.assertCompliant(outF, PdfALevel.A4F);
        try (PDDocument doc = Loader.loadPDF(outF.toFile())) {
            assertNotNull(doc.getDocumentCatalog().getNames(), "4f needs a name dictionary");
            assertNotNull(doc.getDocumentCatalog().getNames().getEmbeddedFiles(),
                    "veraPDF 6.9-5: a 4f file shall contain EmbeddedFiles in the name dictionary");
        }
        Path out4 = dir.resolve("bare-4.pdf");
        PdfToPdfA.convert(input, out4, PdfToPdfA.Options.defaults().level(PdfALevel.A4));
        VeraPdf.assertCompliant(out4, PdfALevel.A4);
        // Honest labelling: the plain-4 output must not pass as 4f.
        Map<String, Integer> asF = VeraPdf.failures(out4, PdfALevel.A4F);
        assertTrue(asF.containsKey("6.7.3-3"), asF.toString());
        assertTrue(asF.containsKey("6.9-5"), asF.toString());
    }

    @Test
    void fileAttachmentAnnotationSurvivesOnlyAtFourF() throws Exception {
        for (PdfALevel level : java.util.List.of(PdfALevel.A4, PdfALevel.A4E, PdfALevel.A4F)) {
            Path input = dir.resolve("annot-" + level + ".pdf");
            Files.copy(Samples.write(dir, "s21_tagged"), input);
            try (PDDocument doc = Loader.loadPDF(Files.readAllBytes(input))) {
                PDAnnotationFileAttachment annotation = new PDAnnotationFileAttachment();
                annotation.setFile(spec(doc, "data.txt", TEXT));
                annotation.setRectangle(new PDRectangle(20, 20, 20, 20));
                annotation.setPrinted(true);
                doc.getPage(0).getAnnotations().add(annotation);
                doc.save(input.toFile());
            }
            Path out = dir.resolve("annot-out-" + level + ".pdf");
            PdfToPdfA.convert(input, out, PdfToPdfA.Options.defaults().level(level));
            VeraPdf.assertCompliant(out, level);
            if (level == PdfALevel.A4) {
                assertFalse(files(out).containsKey("data.txt"), level.label());
            } else {
                assertArrayEquals(TEXT, files(out).get("data.txt"), level.label());
            }
            boolean kept;
            try (PDDocument doc = Loader.loadPDF(out.toFile())) {
                kept = doc.getPage(0).getAnnotations().stream()
                        .anyMatch(a -> a instanceof PDAnnotationFileAttachment);
            }
            assertEquals(level == PdfALevel.A4F, kept, level.label());
        }
    }

    private Path inputWithTextAndBinary() throws Exception {
        Path input = Samples.write(dir, "s21_tagged");
        try (PDDocument doc = Loader.loadPDF(Files.readAllBytes(input))) {
            Map<String, PDComplexFileSpecification> specs = new java.util.TreeMap<>();
            PDComplexFileSpecification text = spec(doc, "data.txt", TEXT);
            // A wrong CheckSum must not change retention: neither PDF/A-4e/4f nor
            // PDF/A-2b gives the embedded-file checksum a conformance rule.
            COSDictionary params = new COSDictionary();
            params.setItem(COSName.CHECK_SUM, new COSString(new byte[16]));
            text.getEmbeddedFile().getCOSObject().setItem(COSName.PARAMS, params);
            specs.put("data.txt", text);
            specs.put("payload.bin", spec(doc, "payload.bin", BINARY));
            COSArray af = new COSArray();
            af.add(text.getCOSObject());
            doc.getDocumentCatalog().getCOSObject().setItem(COSName.getPDFName("AF"), af);
            PDEmbeddedFilesNameTreeNode tree = new PDEmbeddedFilesNameTreeNode();
            tree.setNames(specs);
            PDDocumentNameDictionary names = new PDDocumentNameDictionary(doc.getDocumentCatalog());
            names.setEmbeddedFiles(tree);
            doc.getDocumentCatalog().setNames(names);
            doc.save(input.toFile());
        }
        return input;
    }

    private static PDComplexFileSpecification spec(PDDocument doc, String name, byte[] bytes) throws Exception {
        PDComplexFileSpecification fs = new PDComplexFileSpecification();
        fs.setFile(name);
        fs.setFileUnicode(name);
        PDEmbeddedFile file = new PDEmbeddedFile(doc, new ByteArrayInputStream(bytes));
        file.setSubtype("application/octet-stream");
        fs.setEmbeddedFile(file);
        fs.setEmbeddedFileUnicode(file);
        return fs;
    }

    private static Map<String, byte[]> files(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            var names = doc.getDocumentCatalog().getNames();
            if (names == null || names.getEmbeddedFiles() == null
                    || names.getEmbeddedFiles().getNames() == null) {
                return Map.of();
            }
            Map<String, byte[]> out = new java.util.TreeMap<>();
            for (var entry : names.getEmbeddedFiles().getNames().entrySet()) {
                var file = entry.getValue().getEmbeddedFileUnicode();
                if (file == null) {
                    file = entry.getValue().getEmbeddedFile();
                }
                assertNotNull(file);
                out.put(entry.getKey(), file.toByteArray());
            }
            return out;
        }
    }

    private static int catalogAf(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            COSArray af = (COSArray) doc.getDocumentCatalog().getCOSObject()
                    .getDictionaryObject(COSName.getPDFName("AF"));
            return af == null ? 0 : af.size();
        }
    }

    private static String xmp(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return new String(doc.getDocumentCatalog().getMetadata().toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
