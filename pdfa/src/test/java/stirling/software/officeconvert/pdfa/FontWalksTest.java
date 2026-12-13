package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// The conversion passes share one Snapshot of the page dictionaries and one of the resource font entries, taken
// after the page tree repair and, for fonts, from the content graph the font repair passes use. The counters
// count every page enumeration in this module: the budget pre-pass in PdfToPdfA builds its own graph, and the
// conversion itself must add exactly one snapshot build and one font build.
class FontWalksTest {

    @TempDir
    Path dir;

    private static final Standard14Fonts.FontName[] EIGHT = { Standard14Fonts.FontName.HELVETICA,
            Standard14Fonts.FontName.TIMES_ROMAN, Standard14Fonts.FontName.COURIER,
            Standard14Fonts.FontName.HELVETICA_BOLD, Standard14Fonts.FontName.TIMES_BOLD,
            Standard14Fonts.FontName.COURIER_BOLD, Standard14Fonts.FontName.HELVETICA_OBLIQUE,
            Standard14Fonts.FontName.TIMES_ITALIC };

    static Path manyPages(Path dir, String name, int pages) throws Exception {
        Path in = dir.resolve(name);
        List<PDFont> fonts = new ArrayList<>();
        for (Standard14Fonts.FontName n : EIGHT) {
            fonts.add(new PDType1Font(n));
        }
        try (PDDocument d = new PDDocument()) {
            for (int i = 0; i < pages; i++) {
                PDPage p = Samples.page(d);
                PDResources r = new PDResources();
                for (int f = 0; f < fonts.size(); f++) {
                    r.put(COSName.getPDFName("F" + (f + 1)), fonts.get(f));
                }
                p.setResources(r);
                Samples.raw(p, d, "BT /F1 12 Tf 50 780 Td (Page " + i + " fd153) Tj ET "
                        + "BT /F5 12 Tf 50 740 Td (Second font line) Tj ET");
            }
            d.getDocumentInformation().setCreationDate(new GregorianCalendar(2026, 0, 2, 3, 4, 5));
            d.getDocumentInformation().setModificationDate(new GregorianCalendar(2026, 0, 2, 3, 4, 5));
            COSArray id = new COSArray();
            id.add(new COSString("fd153-fontwalks-input"));
            id.add(new COSString("fd153-fontwalks-input"));
            d.getDocument().setDocumentID(id);
            d.save(in.toFile());
        }
        return in;
    }

    @Test
    void snapshotEnumeratesPagesAndFontsOnce() throws Exception {
        Path in = manyPages(dir, "many.pdf", 36);
        try (PDDocument d = Loader.loadPDF(in.toFile())) {
            Snapshot snapshot = Snapshot.of(d);
            assertEquals(36, snapshot.pages().size());
            ContentGraph graph = ContentGraph.of(d, snapshot.pages());
            List<Snapshot.FontEntry> fonts = snapshot.fonts(graph);
            // One entry per page resource name; the eight font dictionaries are shared between pages.
            assertEquals(36 * EIGHT.length, fonts.size());
            assertSame(fonts, snapshot.fonts(graph));
        }
    }

    @Test
    void conversionEnumeratesPagesTwiceInTotalAndFontsOnce() throws Exception {
        Path in = manyPages(dir, "many.pdf", 36);
        Snapshot.PAGE_BUILDS.set(0);
        Snapshot.FONT_BUILDS.set(0);
        Path out = dir.resolve("many-a2b.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        // One build for the budget pre-pass graph in PdfToPdfA, one snapshot for the whole conversion.
        assertEquals(2, Snapshot.PAGE_BUILDS.get());
        assertEquals(1, Snapshot.FONT_BUILDS.get());
        assertEquals(36, r.pages());
        assertTrue(Converted.text(out).contains("Page 35 fd153"), Converted.text(out));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
    }

    @Test
    void partOneConversionAlsoSharesTheSnapshot() throws Exception {
        Path in = manyPages(dir, "many.pdf", 12);
        Snapshot.PAGE_BUILDS.set(0);
        Snapshot.FONT_BUILDS.set(0);
        Path out = dir.resolve("many-a1b.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        assertEquals(2, Snapshot.PAGE_BUILDS.get());
        assertEquals(1, Snapshot.FONT_BUILDS.get());
        assertEquals(12, r.pages());
        VeraPdf.assertCompliant(out, PdfALevel.A1B);
    }

    @Test
    void fontSubstitutionStillRunsOnTheSharedFontEntries() throws Exception {
        Path in = dir.resolve("standin.pdf");
        try (PDDocument d = new PDDocument()) {
            PDFont font = FontSamples.trueType(d);
            COSDictionary fd = (COSDictionary) font.getCOSObject().getDictionaryObject(COSName.FONT_DESC);
            COSStream bad = d.getDocument().createCOSStream();
            try (OutputStream o = bad.createRawOutputStream()) {
                o.write("abc\u0001\u0002{}xyz~>".getBytes(StandardCharsets.ISO_8859_1));
            }
            bad.setItem(COSName.FILTER, COSName.ASCII85_DECODE);
            fd.setItem(COSName.FONT_FILE2, bad);
            FontSamples.page(d, "BT /A 12 Tf 72 700 Td (Readable) Tj ET", font);
            d.save(in.toFile());
        }
        Snapshot.PAGE_BUILDS.set(0);
        Snapshot.FONT_BUILDS.set(0);
        Path out = dir.resolve("standin-a2b.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertEquals(2, Snapshot.PAGE_BUILDS.get());
        assertEquals(1, Snapshot.FONT_BUILDS.get());
        assertTrue(!r.substitutedFonts().isEmpty(), r.toString());
        assertEquals("Readable", Converted.text(out).strip());
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
    }

    @Test
    void taggingPassesShareTheSnapshot() throws Exception {
        Path tagged = Samples.write(dir, "s21_tagged");
        Snapshot.PAGE_BUILDS.set(0);
        Snapshot.FONT_BUILDS.set(0);
        Path out = dir.resolve("tagged-a1a.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(tagged, out, PdfToPdfA.Options.defaults().level(PdfALevel.A1A));
        assertEquals(2, Snapshot.PAGE_BUILDS.get());
        assertEquals(1, Snapshot.FONT_BUILDS.get());
        assertEquals(PdfALevel.A1A, r.achievedLevel());
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("Paragraph")), r.warnings().toString());
        VeraPdf.assertCompliant(out, PdfALevel.A1A);
    }

    @Test
    void trioInputConvertsToTheTrioOutputShape() throws Exception {
        Path in = dir.resolve("trio-input.pdf");
        try (InputStream src = FontWalksTest.class.getResourceAsStream("/synth/fontwalks/input.pdf")) {
            java.nio.file.Files.copy(src, in);
        }
        Path expected;
        try (InputStream src = FontWalksTest.class.getResourceAsStream("/synth/fontwalks/pdfa.pdf")) {
            expected = dir.resolve("trio-expected.pdf");
            java.nio.file.Files.copy(src, expected);
        }
        Path out = dir.resolve("trio-out.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertEquals(12, r.pages());
        assertEquals(Converted.text(expected), Converted.text(out));
        assertEquals(baseFontNames(expected), baseFontNames(out));
        VeraPdf.assertCompliant(expected, PdfALevel.A2B);
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
    }

    private static Set<String> baseFontNames(Path pdf) throws Exception {
        Set<String> names = new TreeSet<>();
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            for (ContentGraph.Node n : ContentGraph.of(d).nodes()) {
                COSDictionary res = n.resources();
                COSDictionary fonts = res == null ? null : ContentGraph.dict(res.getDictionaryObject(COSName.FONT));
                if (fonts == null) {
                    continue;
                }
                for (COSName name : fonts.keySet()) {
                    COSDictionary font = ContentGraph.dict(fonts.getDictionaryObject(name));
                    String base = font == null ? null : font.getNameAsString(COSName.BASE_FONT);
                    if (base != null) {
                        names.add(base);
                    }
                }
            }
        }
        return names;
    }
}
