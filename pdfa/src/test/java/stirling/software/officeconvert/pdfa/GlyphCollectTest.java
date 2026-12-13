package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.apache.fontbox.ttf.CmapSubtable;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GlyphCollectTest {

    @TempDir
    Path dir;

    private static final String FONT = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";

    private static final String TEXT = "Shared glyphs on every page, ABC abc 12345";

    private PDFont load(PDDocument doc, boolean type0) throws Exception {
        try (InputStream in = PDDocument.class.getResourceAsStream(FONT)) {
            return type0 ? PDType0Font.load(doc, in, false) : PDTrueTypeFont.load(doc, in, WinAnsiEncoding.INSTANCE);
        }
    }

    /** One distinct font dictionary (and program) per page, all showing the same lines. */
    private Path perPageCopies(String name, int pages, boolean type0) throws Exception {
        Path in = dir.resolve(name + ".pdf");
        try (PDDocument doc = new PDDocument()) {
            for (int page = 0; page < pages; page++) {
                PDFont font = load(doc, type0);
                PDPage p = Samples.page(doc);
                try (PDPageContentStream cs = new PDPageContentStream(doc, p)) {
                    for (int line = 0; line < 5; line++) {
                        Samples.text(cs, font, 12, 50, 780 - line * 20, TEXT);
                    }
                }
            }
            doc.save(in.toFile());
        }
        return in;
    }

    /** One shared font dictionary for every page, showing the same lines as {@link #perPageCopies}. */
    private Path sharedFont(String name, int pages, boolean type0) throws Exception {
        Path in = dir.resolve(name + ".pdf");
        try (PDDocument doc = new PDDocument()) {
            PDFont font = load(doc, type0);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), font);
            for (int page = 0; page < pages; page++) {
                PDPage p = Samples.page(doc);
                p.setResources(resources);
                try (PDPageContentStream cs = new PDPageContentStream(doc, p)) {
                    for (int line = 0; line < 5; line++) {
                        Samples.text(cs, font, 12, 50, 780 - line * 20, TEXT);
                    }
                }
            }
            doc.save(in.toFile());
        }
        return in;
    }

    private static List<COSStream> programs(Path pdf) throws Exception {
        List<COSStream> out = new ArrayList<>();
        Set<COSStream> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            for (PDPage page : doc.getPages()) {
                for (COSName name : page.getResources().getFontNames()) {
                    PDFont font = page.getResources().getFont(name);
                    var fd = font instanceof PDType0Font t0 ? t0.getDescendantFont().getFontDescriptor()
                            : font.getFontDescriptor();
                    COSStream program = fd == null || fd.getFontFile2() == null ? null
                            : fd.getFontFile2().getCOSObject();
                    if (program != null && seen.add(program)) {
                        out.add(program);
                    }
                }
            }
        }
        return out;
    }

    private static boolean cmapHas(Path pdf, int codePoint) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            for (PDPage page : doc.getPages()) {
                for (COSName name : page.getResources().getFontNames()) {
                    PDFont font = page.getResources().getFont(name);
                    TrueTypeFont ttf = font instanceof PDTrueTypeFont tt ? tt.getTrueTypeFont()
                            : ((org.apache.pdfbox.pdmodel.font.PDCIDFontType2) ((PDType0Font) font)
                                    .getDescendantFont()).getTrueTypeFont();
                    if (ttf == null || ttf.getCmap() == null) {
                        continue;
                    }
                    for (CmapSubtable sub : ttf.getCmap().getCmaps()) {
                        if (sub.getGlyphId(codePoint) > 0) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    @Test
    void perPageFontCopiesAreCheckedAndCompactedOnce() throws Exception {
        for (boolean type0 : new boolean[] {false, true}) {
            Path in = perPageCopies("copies-" + type0, 12, type0);
            Path out = dir.resolve("copies-out-" + type0 + ".pdf");
            PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
            VeraPdf.assertCompliant(out, PdfALevel.A2B);
            assertEquals(Converted.text(in), Converted.text(out));
            List<COSStream> programs = programs(out);
            assertEquals(1, programs.size(), "one shared subset for the identical copies, type0=" + type0);
            assertTrue(programs.get(0).getLength() < 40_000,
                    "subset excludes glyphs nothing shows, was " + programs.get(0).getLength());
            assertTrue(cmapHas(out, 'A'));
            assertTrue(!cmapHas(out, 'Z'), "unused glyph Z must stay out of the subset");
        }
    }

    @Test
    void copiesSubsetIsByteIdenticalToTheSharedFontSubset() throws Exception {
        for (boolean type0 : new boolean[] {false, true}) {
            Path copies = perPageCopies("copies-" + type0, 12, type0);
            Path copiesOut = dir.resolve("copies-out-" + type0 + ".pdf");
            Path shared = sharedFont("shared-" + type0, 12, type0);
            Path sharedOut = dir.resolve("shared-out-" + type0 + ".pdf");
            PdfToPdfA.convert(copies, copiesOut, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
            PdfToPdfA.convert(shared, sharedOut, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
            List<COSStream> copyPrograms = programs(copiesOut);
            List<COSStream> sharedPrograms = programs(sharedOut);
            assertEquals(1, copyPrograms.size());
            assertEquals(1, sharedPrograms.size());
            assertArrayEquals(StreamFixer.read(sharedPrograms.get(0)), StreamFixer.read(copyPrograms.get(0)),
                    "type0=" + type0);
        }
    }

    @Test
    void sectionsWithDifferentFontsOrGlyphsKeepTheirOwnText() throws Exception {
        Path in = dir.resolve("sections.pdf");
        try (PDDocument doc = new PDDocument()) {
            for (int page = 0; page < 3; page++) {
                PDFont font = load(doc, false);
                PDPage p = Samples.page(doc);
                try (PDPageContentStream cs = new PDPageContentStream(doc, p)) {
                    Samples.text(cs, font, 12, 50, 780, "Alpha section AAAbbb");
                }
            }
            for (int page = 0; page < 3; page++) {
                PDFont font = load(doc, true);
                PDPage p = Samples.page(doc);
                try (PDPageContentStream cs = new PDPageContentStream(doc, p)) {
                    Samples.text(cs, font, 12, 50, 780, "Omega section ZZZqqq");
                }
            }
            doc.save(in.toFile());
        }
        Path out = dir.resolve("sections-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        assertEquals(Converted.text(in), Converted.text(out));
        assertEquals(2, programs(out).size(), "different fonts are never merged");
        assertTrue(cmapHas(out, 'A') && cmapHas(out, 'Z'));
    }

    @Test
    void disjointGlyphsInIdenticalCopiesAreUnionedNotLost() throws Exception {
        Path in = dir.resolve("disjoint.pdf");
        try (PDDocument doc = new PDDocument()) {
            String[] texts = {"AAAA bbbb", "ZZZZ qqqq", "AAAA ZZZZ"};
            for (String text : texts) {
                PDFont font = load(doc, false);
                PDPage p = Samples.page(doc);
                try (PDPageContentStream cs = new PDPageContentStream(doc, p)) {
                    Samples.text(cs, font, 12, 50, 780, text);
                }
            }
            doc.save(in.toFile());
        }
        Path out = dir.resolve("disjoint-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        assertEquals(Converted.text(in), Converted.text(out));
        assertTrue(cmapHas(out, 'A') && cmapHas(out, 'Z') && cmapHas(out, 'q'));
    }

    @Test
    void trioFixtureConvertsToTheSameSubset() throws Exception {
        Path in = dir.resolve("trio-input.pdf");
        Path expected = dir.resolve("trio-pdfa.pdf");
        try (InputStream stream = getClass().getResourceAsStream("/synth/glyph-collect/input.pdf")) {
            java.nio.file.Files.copy(stream, in);
        }
        try (InputStream stream = getClass().getResourceAsStream("/synth/glyph-collect/pdfa.pdf")) {
            java.nio.file.Files.copy(stream, expected);
        }
        VeraPdf.assertCompliant(expected, PdfALevel.A2B);
        Path out = dir.resolve("trio-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        assertEquals(Converted.text(in), Converted.text(out));
        List<COSStream> expectedPrograms = programs(expected);
        List<COSStream> programs = programs(out);
        assertEquals(1, expectedPrograms.size());
        assertEquals(1, programs.size());
        assertArrayEquals(StreamFixer.read(expectedPrograms.get(0)), StreamFixer.read(programs.get(0)));
    }

    @Test
    void sharedFontControlStillSubsetsToUsedGlyphsOnly() throws Exception {
        Path in = sharedFont("shared-control", 12, false);
        Path out = dir.resolve("shared-control-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        assertEquals(Converted.text(in), Converted.text(out));
        assertEquals(1, programs(out).size());
        assertTrue(cmapHas(out, 'A'));
        assertTrue(!cmapHas(out, 'Z'));
    }
}
