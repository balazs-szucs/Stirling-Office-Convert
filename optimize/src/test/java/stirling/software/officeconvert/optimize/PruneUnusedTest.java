package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PruneUnusedTest {

    @TempDir
    Path dir;

    private static byte[] filler(int seed, int bytes) {
        byte[] data = new byte[bytes];
        new Random(seed).nextBytes(data);
        return data;
    }

    private static String font(String baseFont) {
        return "<</Type/Font/Subtype/Type1/BaseFont/" + baseFont + "/Encoding/WinAnsiEncoding>>";
    }

    private static String font(String baseFont, int descriptor) {
        return "<</Type/Font/Subtype/Type1/BaseFont/" + baseFont + "/Encoding/WinAnsiEncoding/FontDescriptor "
                + descriptor + " 0 R>>";
    }

    private static String descriptor(String baseFont, int file) {
        return "<</Type/FontDescriptor/FontName/" + baseFont + "/Flags 32/FontBBox[0 0 1000 1000]"
                + "/ItalicAngle 0/Ascent 800/Descent -200/CapHeight 700/StemV 80/FontFile " + file + " 0 R>>";
    }

    private Path optimized(Path in) throws Exception {
        Path out = dir.resolve("out-" + in.getFileName());
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().alwaysRewrite(true));
        return out;
    }

    private static Set<String> fontNames(PDDocument doc, int page) throws Exception {
        Set<String> names = new HashSet<>();
        doc.getPage(page).getResources().getFontNames().forEach(n -> names.add(n.getName()));
        return names;
    }

    @Test
    void unusedFontDeadFormAndOrphansAreDroppedWhileUsedOnesStay() throws Exception {
        RawPdf raw = new RawPdf();
        raw.add("<</Type/Catalog/Pages 2 0 R>>");
        raw.add("<</Type/Pages/Kids[3 0 R]/Count 1>>");
        raw.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 300]/Contents 4 0 R/Resources 5 0 R>>");
        raw.add(RawPdf.stream("", "BT /FUsed 24 Tf 20 100 Td (UsedText) Tj ET /FmUsed Do"));
        raw.add("<</Font<</FUsed 10 0 R/FUnused 11 0 R>>/XObject<</FmUsed 14 0 R/FmDead 15 0 R>>>>");
        raw.add("<</Filler true>>");
        raw.add("<</Filler true>>");
        raw.add("<</Filler true>>");
        raw.add("<</Filler true>>");
        raw.add(font("UsedFontAAAA"));
        raw.add(font("UnusedFontBBBB", 12));
        raw.add(descriptor("UnusedFontBBBB", 13));
        raw.add(RawPdf.stream("", filler(13, 120_000)));
        raw.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 100 100]"
                + "/Resources<</Font<</FForm 22 0 R>>>>", "BT /FForm 12 Tf 5 5 Td (FormText) Tj ET"));
        raw.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 100 100]",
                "0 0 10 10 re f ".repeat(8_000).getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        for (int i = 16; i <= 21; i++) {
            raw.add("<</Filler true>>");
        }
        raw.add(font("FormUsedFontDDDD"));
        raw.add(RawPdf.stream("", filler(23, 120_000)));
        raw.add(font("OrphanFontEEEE", 35));
        raw.add(RawPdf.stream("", filler(25, 120_000)));
        for (int i = 26; i <= 34; i++) {
            raw.add("<</Filler true>>");
        }
        raw.add(descriptor("OrphanFontEEEE", 25));
        Path in = raw.write(dir, "orphans");
        Path out = optimized(in);

        assertTrue(Files.size(out) * 3 < Files.size(in), Files.size(out) + " vs " + Files.size(in));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(Set.of("FUsed"), fontNames(doc, 0));
            Set<String> xobjects = new HashSet<>();
            doc.getPage(0).getResources().getXObjectNames().forEach(n -> xobjects.add(n.getName()));
            assertEquals(Set.of("FmUsed"), xobjects);
            assertTrue(new PDFTextStripper().getText(doc).contains("UsedText"));
        }
    }

    @Test
    void fontsOnPagesWithoutContentsAreDropped() throws Exception {
        RawPdf raw = new RawPdf();
        raw.add("<</Type/Catalog/Pages 2 0 R>>");
        raw.add("<</Type/Pages/Kids[3 0 R 6 0 R 11 0 R]/Count 3>>");
        raw.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 300]/Resources 5 0 R>>");
        raw.add(RawPdf.stream("", "BT /FUsed 24 Tf 20 100 Td (Page2Text) Tj ET"));
        raw.add("<</Font<</FBig 7 0 R>>>>");
        raw.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 300]/Resources<</Font<</FUsed 10 0 R>>>>"
                + "/Contents 4 0 R>>");
        raw.add(font("NoContentsFontGGGG", 9));
        raw.add(RawPdf.stream("", filler(8, 120_000)));
        raw.add(descriptor("NoContentsFontGGGG", 8));
        raw.add(font("Page2FontHHHH"));
        raw.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 300]/Contents[]/Resources 12 0 R>>");
        raw.add("<</Font<</FEmpty 14 0 R>>>>");
        raw.add("<</Filler true>>");
        raw.add(font("EmptyContentsFontJJJJ", 15));
        raw.add(descriptor("EmptyContentsFontJJJJ", 16));
        raw.add(RawPdf.stream("", filler(16, 120_000)));
        Path in = raw.write(dir, "contentless");
        Path out = optimized(in);

        assertTrue(Files.size(out) * 3 < Files.size(in), Files.size(out) + " vs " + Files.size(in));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(3, doc.getNumberOfPages());
            assertEquals(Set.of(), fontNames(doc, 0));
            assertEquals(Set.of("FUsed"), fontNames(doc, 1));
            assertEquals(Set.of(), fontNames(doc, 2));
        }
    }

    @Test
    void formWithoutResourcesKeepsCallerFontButUnusedFontGoes() throws Exception {
        RawPdf raw = new RawPdf();
        raw.add("<</Type/Catalog/Pages 2 0 R>>");
        raw.add("<</Type/Pages/Kids[3 0 R]/Count 1>>");
        raw.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 300]/Contents 4 0 R/Resources 5 0 R>>");
        raw.add(RawPdf.stream("", "/Fm1 Do"));
        raw.add("<</Font<</FUsed 10 0 R/FUnused 11 0 R>>/XObject<</Fm1 14 0 R>>>>");
        for (int i = 6; i <= 9; i++) {
            raw.add("<</Filler true>>");
        }
        raw.add(font("HUsedFontKKKK"));
        raw.add(font("HUnusedFontLLLL", 12));
        raw.add(descriptor("HUnusedFontLLLL", 13));
        raw.add(RawPdf.stream("", filler(13, 120_000)));
        raw.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 100 100]",
                "BT /FUsed 12 Tf 5 5 Td (HFormText) Tj ET"));
        Path in = raw.write(dir, "resourceless");
        Path out = optimized(in);

        assertTrue(Files.size(out) * 3 < Files.size(in), Files.size(out) + " vs " + Files.size(in));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(Set.of("FUsed"), fontNames(doc, 0));
            Set<String> xobjects = new HashSet<>();
            doc.getPage(0).getResources().getXObjectNames().forEach(n -> xobjects.add(n.getName()));
            assertEquals(Set.of("Fm1"), xobjects);
        }
    }

    @Test
    void annotationAppearanceAndAcroFormFontsStay() throws Exception {
        RawPdf raw = new RawPdf();
        raw.add("<</Type/Catalog/Pages 2 0 R/AcroForm 32 0 R>>");
        raw.add("<</Type/Pages/Kids[3 0 R]/Count 1>>");
        raw.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 300]/Contents 4 0 R/Resources 5 0 R"
                + "/Annots[26 0 R 31 0 R]>>");
        raw.add(RawPdf.stream("", "BT /FUsed 24 Tf 20 100 Td (UsedText) Tj ET"));
        raw.add("<</Font<</FUsed 10 0 R>>>>");
        for (int i = 6; i <= 9; i++) {
            raw.add("<</Filler true>>");
        }
        raw.add(font("UsedFontAAAA"));
        for (int i = 11; i <= 19; i++) {
            raw.add("<</Filler true>>");
        }
        raw.add(font("DRFontCCCC"));
        for (int i = 21; i <= 25; i++) {
            raw.add("<</Filler true>>");
        }
        raw.add("<</Type/Annot/Subtype/Stamp/Rect[10 10 60 60]/AP<</N 27 0 R>>>>");
        raw.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 50 50]"
                + "/Resources<</Font<</FAnn 28 0 R>>>>", "BT /FAnn 12 Tf 5 5 Td (AnnotText) Tj ET"));
        raw.add(font("AnnotFontFFFF"));
        raw.add("<</Filler true>>");
        raw.add("<</Filler true>>");
        raw.add("<</Type/Annot/Subtype/Widget/FT/Tx/T(field1)/DA(/Fdr 12 Tf 0 g)/Rect[10 70 110 90]/P 3 0 R>>");
        raw.add("<</Fields[31 0 R]/DA(/Fdr 12 Tf 0 g)/DR<</Font<</Fdr 20 0 R>>>>>>");
        Path in = raw.write(dir, "annot-acroform");
        Path out = optimized(in);

        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(Set.of("FUsed"), fontNames(doc, 0));
            COSArray annots = doc.getPage(0).getCOSObject().getCOSArray(COSName.ANNOTS);
            assertEquals(2, annots.size());
            COSDictionary annot = (COSDictionary) annots.getObject(0);
            COSDictionary ap = (COSDictionary) annot.getDictionaryObject(COSName.AP);
            COSBase appearance = ap.getItem(COSName.N);
            if (appearance instanceof COSObject ref) {
                appearance = ref.getObject();
            }
            COSDictionary res = (COSDictionary) ((COSStream) appearance).getDictionaryObject(COSName.RESOURCES);
            COSDictionary fonts = (COSDictionary) res.getDictionaryObject(COSName.FONT);
            assertNotNull(fonts, "annotation appearance resources");
            assertTrue(fonts.containsKey(COSName.getPDFName("FAnn")), fonts.keySet().toString());
            Set<String> dr = new HashSet<>();
            doc.getDocumentCatalog().getAcroForm().getDefaultResources().getFontNames()
                    .forEach(n -> dr.add(n.getName()));
            assertTrue(dr.contains("Fdr"), dr.toString());
        }
    }

    @Test
    void imageNamedColorSpaceStaysWhileUnusedOneIsDropped() throws Exception {
        RawPdf raw = new RawPdf();
        raw.add("<</Type/Catalog/Pages 2 0 R>>");
        raw.add("<</Type/Pages/Kids[3 0 R]/Count 1>>");
        raw.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 300]/Contents 4 0 R/Resources 5 0 R>>");
        raw.add(RawPdf.stream("", "/Im1 Do"));
        raw.add("<</XObject<</Im1 6 0 R>>/ColorSpace<</CSNamed[/ICCBased 7 0 R]/CSUnused[/ICCBased 8 0 R]>>>>");
        raw.add(RawPdf.stream("/Type/XObject/Subtype/Image/Width 2/Height 2/ColorSpace/CSNamed"
                + "/BitsPerComponent 8", filler(6, 60_000)));
        raw.add(RawPdf.stream("/N 3", filler(7, 80_000)));
        raw.add(RawPdf.stream("/N 3", filler(8, 80_000)));
        Path in = raw.write(dir, "named-colorspace");
        Path out = optimized(in);

        assertTrue(Files.size(out) < Files.size(in) * 3 / 4, Files.size(out) + " vs " + Files.size(in));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            Set<String> xobjects = new HashSet<>();
            doc.getPage(0).getResources().getXObjectNames().forEach(n -> xobjects.add(n.getName()));
            assertEquals(Set.of("Im1"), xobjects);
            COSDictionary res = doc.getPage(0).getResources().getCOSObject();
            COSDictionary spaces = (COSDictionary) res.getDictionaryObject(COSName.COLORSPACE);
            assertNotNull(spaces, "color space resources");
            assertTrue(spaces.containsKey(COSName.getPDFName("CSNamed")), spaces.keySet().toString());
            assertFalse(spaces.containsKey(COSName.getPDFName("CSUnused")), spaces.keySet().toString());
        }
    }

    @Test
    void encryptedPdfPrunesUnusedFontAndKeepsUsedFont() throws Exception {
        RawPdf raw = new RawPdf();
        raw.add("<</Type/Catalog/Pages 2 0 R>>");
        raw.add("<</Type/Pages/Kids[3 0 R]/Count 1>>");
        raw.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 300]/Contents 4 0 R/Resources 5 0 R>>");
        raw.add(RawPdf.stream("", "BT /FUsed 24 Tf 20 100 Td (UsedText) Tj ET"));
        raw.add("<</Font<</FUsed 10 0 R/FUnused 11 0 R>>>>");
        for (int i = 6; i <= 9; i++) {
            raw.add("<</Filler true>>");
        }
        raw.add(font("UsedFontAAAA"));
        raw.add(font("UnusedFontBBBB", 12));
        raw.add(descriptor("UnusedFontBBBB", 13));
        raw.add(RawPdf.stream("", filler(13, 120_000)));
        Path plain = raw.write(dir, "plain");
        Path in = dir.resolve("encrypted.pdf");
        try (PDDocument doc = Loader.loadPDF(plain.toFile())) {
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner", "user",
                    new AccessPermission());
            policy.setEncryptionKeyLength(128);
            doc.protect(policy);
            doc.save(in.toFile());
        }
        Path out = dir.resolve("encrypted-out.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().password("user").alwaysRewrite(true));

        assertTrue(Files.size(out) * 3 < Files.size(in), Files.size(out) + " vs " + Files.size(in));
        try (PDDocument doc = Loader.loadPDF(out.toFile(), "user")) {
            assertTrue(doc.isEncrypted());
            assertEquals(Set.of("FUsed"), fontNames(doc, 0));
            assertTrue(new PDFTextStripper().getText(doc).contains("UsedText"));
        }
    }

    @Test
    void synthFixturePrunesLikeStoredOutput() throws Exception {
        byte[] input;
        try (InputStream in = getClass().getResourceAsStream("/synth/prune-unused/input.pdf")) {
            assertNotNull(in, "synth input");
            input = in.readAllBytes();
        }
        Path in = dir.resolve("synth-input.pdf");
        Files.write(in, input);
        Path out = optimized(in);
        assertTrue(Files.size(out) * 2 < Files.size(in), Files.size(out) + " vs " + Files.size(in));
        assertPruned(out);
        try (InputStream stored = getClass().getResourceAsStream("/synth/prune-unused/output.pdf")) {
            assertNotNull(stored, "synth output");
            Path kept = dir.resolve("synth-stored.pdf");
            Files.copy(stored, kept);
            assertPruned(kept);
        }
    }

    private static void assertPruned(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            assertEquals(Set.of("FUsed"), fontNames(doc, 0));
            COSArray annots = doc.getPage(0).getCOSObject().getCOSArray(COSName.ANNOTS);
            assertEquals(2, annots.size());
            Set<String> dr = new HashSet<>();
            doc.getDocumentCatalog().getAcroForm().getDefaultResources().getFontNames()
                    .forEach(n -> dr.add(n.getName()));
            assertTrue(dr.contains("Fdr"), dr.toString());
        }
    }
}
