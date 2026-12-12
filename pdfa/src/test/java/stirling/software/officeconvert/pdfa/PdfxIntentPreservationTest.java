package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class PdfxIntentPreservationTest {

    private static final COSName DEST = COSName.getPDFName("DestOutputProfile");

    private static final COSName OCI = COSName.getPDFName("OutputConditionIdentifier");

    private static final String CONDITION = "CGATS TR 001 (SWOP)";

    @TempDir
    Path dir;

    @ParameterizedTest
    @EnumSource(value = PdfALevel.class, names = {"A1B", "A2B", "A4"})
    void identifierOnlyPdfxIntentSurvivesBesideThePdfaIntent(PdfALevel level) throws Exception {
        Path out;
        try (PDDocument d = new PDDocument()) {
            FontSamples.page(d, "0 0 0 1 k 50 50 100 100 re f BT /A 14 Tf 50 780 Td (Print) Tj ET",
                    FontSamples.trueType(d));
            COSDictionary oi = new COSDictionary();
            oi.setItem(COSName.TYPE, COSName.getPDFName("OutputIntent"));
            oi.setItem(COSName.S, COSName.getPDFName("GTS_PDFX"));
            oi.setString(OCI, CONDITION);
            oi.setString(COSName.INFO, CONDITION);
            oi.setString(COSName.getPDFName("RegistryName"), "http://www.color.org");
            COSArray intents = new COSArray();
            intents.add(oi);
            d.getDocumentCatalog().getCOSObject().setItem(COSName.OUTPUT_INTENTS, intents);
            out = convert(d, "idonly-" + level, level);
        }
        VeraPdf.assertCompliant(out, level);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSArray intents = (COSArray) d.getDocumentCatalog().getCOSObject()
                    .getDictionaryObject(COSName.OUTPUT_INTENTS);
            assertEquals(2, intents.size(), "the printing condition was silently replaced by the new PDF/A intent");
            COSDictionary pdfa = (COSDictionary) intents.getObject(0);
            assertEquals("GTS_PDFA1", pdfa.getNameAsString(COSName.S));
            assertTrue(pdfa.getDictionaryObject(DEST) instanceof COSStream);
            COSDictionary pdfx = (COSDictionary) intents.getObject(1);
            assertEquals("GTS_PDFX", pdfx.getNameAsString(COSName.S));
            assertEquals(CONDITION, pdfx.getString(OCI));
            assertNull(pdfx.getDictionaryObject(DEST));
        }
    }

    @Test
    void unusablePdfxProfileIntentIsDroppedWithAWarningNamingTheCondition() throws Exception {
        Path out;
        PdfToPdfA.Result result;
        try (PDDocument d = new PDDocument()) {
            FontSamples.page(d, "0 0 0 1 k 50 50 100 100 re f", FontSamples.trueType(d));
            byte[] scanner = IccProfiles.cmyk().clone();
            System.arraycopy("scnr".getBytes(StandardCharsets.US_ASCII), 0, scanner, 12, 4);
            COSDictionary oi = intent(d, scanner, 4, "GTS_PDFX");
            COSArray intents = new COSArray();
            intents.add(oi);
            d.getDocumentCatalog().getCOSObject().setItem(COSName.OUTPUT_INTENTS, intents);
            Path in = dir.resolve("scnr.pdf");
            d.save(in.toFile());
            out = dir.resolve("scnr-a2b.pdf");
            result = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        }
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains(CONDITION) && w.contains("PDF/X")),
                result.warnings().toString());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSArray intents = (COSArray) d.getDocumentCatalog().getCOSObject()
                    .getDictionaryObject(COSName.OUTPUT_INTENTS);
            assertEquals(1, intents.size());
            assertEquals("GTS_PDFA1", ((COSDictionary) intents.getObject(0)).getNameAsString(COSName.S));
        }
    }

    @Test
    void printBoxesSpotColourAndTrappingSurvivePdfa() throws Exception {
        Path out;
        try (PDDocument d = new PDDocument()) {
            PDPage page = FontSamples.page(d,
                    "BT /A 14 Tf 72 720 Td (Print) Tj ET /S1 cs 0.85 scn 72 600 200 80 re f",
                    FontSamples.trueType(d));
            page.setMediaBox(box(0, 0, 612, 792));
            page.setCropBox(box(9, 9, 603, 783));
            page.setBleedBox(box(3, 3, 609, 789));
            page.setTrimBox(box(18, 18, 594, 774));
            page.setArtBox(box(36, 36, 576, 756));
            COSStream tint = d.getDocument().createCOSStream();
            tint.setInt(COSName.FUNCTION_TYPE, 0);
            tint.setItem(COSName.DOMAIN, floats(0, 1));
            tint.setItem(COSName.RANGE, floats(0, 1, 0, 1, 0, 1, 0, 1));
            COSArray size = new COSArray();
            size.add(org.apache.pdfbox.cos.COSInteger.get(2));
            tint.setItem(COSName.SIZE, size);
            tint.setInt(COSName.BITS_PER_SAMPLE, 8);
            try (OutputStream o = tint.createOutputStream(COSName.FLATE_DECODE)) {
                o.write(new byte[] {0, 0, 0, 0, (byte) 255, 0, 0, 0});
            }
            COSArray spot = new COSArray();
            spot.add(COSName.SEPARATION);
            spot.add(COSName.getPDFName("PANTONE_485_C"));
            spot.add(COSName.DEVICECMYK);
            spot.add(tint);
            COSDictionary spaces = new COSDictionary();
            spaces.setItem("S1", spot);
            page.getResources().getCOSObject().setItem(COSName.COLORSPACE, spaces);
            d.getDocumentInformation().setTrapped("True");
            COSArray intents = new COSArray();
            intents.add(intent(d, cmykPrinter(), 4, "GTS_PDFX"));
            d.getDocumentCatalog().getCOSObject().setItem(COSName.OUTPUT_INTENTS, intents);
            out = convert(d, "print", PdfALevel.A2B);
        }
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            PDPage page = d.getPage(0);
            assertBox(page.getMediaBox(), 0, 0, 612, 792);
            assertBox(page.getCropBox(), 9, 9, 603, 783);
            assertBox(page.getBleedBox(), 3, 3, 609, 789);
            assertBox(page.getTrimBox(), 18, 18, 594, 774);
            assertBox(page.getArtBox(), 36, 36, 576, 756);
            assertTrue(spotNames(page.getResources().getCOSObject()).contains("PANTONE_485_C"));
            assertEquals("True", d.getDocumentInformation().getTrapped());
            assertNotNull(d.getDocumentCatalog().getMetadata());
            String xmp = new String(d.getDocumentCatalog().getMetadata().createInputStream().readAllBytes(),
                    StandardCharsets.UTF_8);
            assertTrue(xmp.contains("<pdf:Trapped>True</pdf:Trapped>"), xmp);
            COSArray intents = (COSArray) d.getDocumentCatalog().getCOSObject()
                    .getDictionaryObject(COSName.OUTPUT_INTENTS);
            assertEquals(1, intents.size());
            COSDictionary oi = (COSDictionary) intents.getObject(0);
            assertEquals("GTS_PDFA1", oi.getNameAsString(COSName.S));
            assertEquals(CONDITION, oi.getString(OCI));
        }
    }

    private static PDRectangle box(float x0, float y0, float x1, float y1) {
        return new PDRectangle(x0, y0, x1 - x0, y1 - y0);
    }

    private static void assertBox(PDRectangle box, float x0, float y0, float x1, float y1) {
        assertEquals(x0, box.getLowerLeftX(), 0.01f);
        assertEquals(y0, box.getLowerLeftY(), 0.01f);
        assertEquals(x1, box.getUpperRightX(), 0.01f);
        assertEquals(y1, box.getUpperRightY(), 0.01f);
    }

    private Path convert(PDDocument d, String name, PdfALevel level) throws Exception {
        Path in = dir.resolve(name + ".pdf");
        d.save(in.toFile());
        Path out = dir.resolve(name + "-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(level));
        return out;
    }

    private static List<String> spotNames(COSBase base) {
        List<String> names = new ArrayList<>();
        collect(base, names, new java.util.IdentityHashMap<>());
        return names;
    }

    private static void collect(COSBase base, List<String> names, java.util.IdentityHashMap<COSBase, Boolean> seen) {
        if (base == null || seen.put(base, Boolean.TRUE) != null) {
            return;
        }
        COSBase resolved = base instanceof org.apache.pdfbox.cos.COSObject o ? o.getObject() : base;
        if (resolved instanceof COSArray a) {
            if (a.size() >= 2 && COSName.SEPARATION.equals(a.getObject(0))
                    && a.getObject(1) instanceof COSName n) {
                names.add(n.getName());
            }
            for (int i = 0; i < a.size(); i++) {
                collect(a.getObject(i), names, seen);
            }
        } else if (resolved instanceof COSDictionary dict) {
            for (COSName k : dict.keySet()) {
                collect(dict.getDictionaryObject(k), names, seen);
            }
        }
    }

    private static byte[] cmykPrinter() throws Exception {
        byte[] printer = IccProfiles.cmyk().clone();
        System.arraycopy("prtr".getBytes(StandardCharsets.US_ASCII), 0, printer, 12, 4);
        return printer;
    }

    private static COSDictionary intent(PDDocument d, byte[] profile, int n, String subtype) throws Exception {
        COSStream s = d.getDocument().createCOSStream();
        try (OutputStream o = s.createOutputStream(COSName.FLATE_DECODE)) {
            o.write(profile);
        }
        s.setInt(COSName.N, n);
        COSDictionary oi = new COSDictionary();
        oi.setItem(COSName.TYPE, COSName.getPDFName("OutputIntent"));
        oi.setItem(COSName.S, COSName.getPDFName(subtype));
        oi.setString(OCI, CONDITION);
        oi.setItem(DEST, s);
        return oi;
    }

    private static COSArray floats(float... values) {
        COSArray a = new COSArray();
        for (float v : values) {
            a.add(new org.apache.pdfbox.cos.COSFloat(v));
        }
        return a;
    }
}
