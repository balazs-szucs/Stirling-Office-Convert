package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PdfaTabsTest {

    private static final COSName TABS = COSName.getPDFName("Tabs");

    @TempDir
    Path dir;

    private Path trioInput() throws Exception {
        Path in = dir.resolve("pdfa-tabs-input.pdf");
        try (InputStream stream = getClass().getResourceAsStream("/synth/pdfa-tabs/input.pdf")) {
            assertNotNull(stream, "synth trio input.pdf missing");
            Files.copy(stream, in);
        }
        return in;
    }

    private static String tabs(PDDocument d) {
        return d.getPage(0).getCOSObject().getNameAsString(TABS);
    }

    private static void assertRepaired(Path out) throws Exception {
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertEquals("S", tabs(d));
            assertEquals("en-GB", d.getDocumentCatalog().getLanguage());
            COSDictionary root = (COSDictionary) d.getDocumentCatalog().getCOSObject()
                    .getDictionaryObject(COSName.STRUCT_TREE_ROOT);
            COSDictionary doc = (COSDictionary) root.getDictionaryObject(COSName.K);
            COSArray kids = (COSArray) doc.getDictionaryObject(COSName.K);
            COSDictionary winner = (COSDictionary) kids.getObject(0);
            COSDictionary loser = (COSDictionary) kids.getObject(1);
            assertSame(doc, winner.getDictionaryObject(COSName.P));
            assertNull(loser.getDictionaryObject(COSName.K));
            COSDictionary pt = (COSDictionary) root.getDictionaryObject(COSName.PARENT_TREE);
            COSArray nums = (COSArray) pt.getDictionaryObject(COSName.NUMS);
            assertEquals(2, nums.size());
            assertEquals(0, nums.getInt(0));
            assertSame(winner, ((COSArray) nums.getObject(1)).getObject(0));
        }
    }

    @Test
    void everyLevelSetsStructureTabOrderOnATaggedDocument() throws Exception {
        Path in = trioInput();
        try (PDDocument d = Loader.loadPDF(in.toFile())) {
            assertEquals("A", tabs(d));
        }
        for (PdfALevel level : PdfALevel.values()) {
            Path out = dir.resolve("tabs-" + level + ".pdf");
            PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(level));
            try (PDDocument d = Loader.loadPDF(out.toFile())) {
                assertEquals("S", tabs(d), level.label());
            }
        }
    }

    @Test
    void trioInputIsRepairedAtPdfA4AndValidates() throws Exception {
        Path out = dir.resolve("trio-a4.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(trioInput(), out,
                PdfToPdfA.Options.defaults().level(PdfALevel.A4));
        assertEquals(PdfALevel.A4, r.achievedLevel());
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("duplicate marked-content")), r.warnings().toString());
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("Repaired the parent")), r.warnings().toString());
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("Rebuilt the structure parent tree")),
                r.warnings().toString());
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("/Tabs /S")), r.warnings().toString());
        assertRepaired(out);
        VeraPdf.assertCompliant(out, PdfALevel.A4);
    }

    @Test
    void trioInputIsRepairedAtLevelAAndValidates() throws Exception {
        Path out = dir.resolve("trio-a2a.pdf");
        PdfToPdfA.convert(trioInput(), out, PdfToPdfA.Options.defaults().level(PdfALevel.A2A));
        assertRepaired(out);
        VeraPdf.assertCompliant(out, PdfALevel.A2A);
    }

    @Test
    void pdfA4RepairsATaggedDocumentWithoutRefusingLooseContent() throws Exception {
        Path tagged = Samples.write(dir, "s21_tagged");
        Path loose = dir.resolve("loose-a4.pdf");
        try (PDDocument d = Loader.loadPDF(tagged.toFile())) {
            PDStream extra = new PDStream(d);
            try (OutputStream o = extra.createOutputStream()) {
                o.write("BT /F1 12 Tf 50 700 Td (loose) Tj ET".getBytes(StandardCharsets.ISO_8859_1));
            }
            COSDictionary page = d.getPage(0).getCOSObject();
            COSArray contents = (COSArray) page.getDictionaryObject(COSName.CONTENTS);
            contents.add(extra.getCOSObject());
            d.save(loose.toFile());
        }
        Path out = dir.resolve("loose-a4-out.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(loose, out, PdfToPdfA.Options.defaults().level(PdfALevel.A4));
        assertEquals(PdfALevel.A4, r.achievedLevel());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertEquals("S", tabs(d));
        }
    }

    @Test
    void anUntaggedDocumentGainsNoTabOrder() throws Exception {
        Path plain = Samples.write(dir, "s01_std14_unembedded");
        for (PdfALevel level : new PdfALevel[] {PdfALevel.A2B, PdfALevel.A4}) {
            Path out = dir.resolve("plain-" + level + ".pdf");
            PdfToPdfA.Result r = PdfToPdfA.convert(plain, out, PdfToPdfA.Options.defaults().level(level));
            try (PDDocument d = Loader.loadPDF(out.toFile())) {
                assertNull(tabs(d), level.label());
            }
            assertTrue(r.warnings().stream().noneMatch(w -> w.contains("/Tabs")), r.warnings().toString());
        }
    }
}
