package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GcReachabilityTest {

    @TempDir
    Path dir;

    private static final PdfOptimizer.Options REWRITE = PdfOptimizer.Options.defaults().alwaysRewrite(true);

    private Path optimize(RawPdf r, String name) throws Exception {
        Path in = r.write(dir, name);
        Path out = dir.resolve(name + "-out.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        return out;
    }

    private static List<byte[]> streamData(Path pdf) throws Exception {
        List<byte[]> data = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            for (COSObjectKeyHolder k : keys(d)) {
                COSBase b = d.getDocument().getObjectFromPool(k.key).getObject();
                if (b instanceof COSStream s) {
                    try (InputStream in = s.createInputStream()) {
                        data.add(in.readAllBytes());
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return data;
    }

    private record COSObjectKeyHolder(org.apache.pdfbox.cos.COSObjectKey key) {}

    private static List<COSObjectKeyHolder> keys(PDDocument d) {
        List<COSObjectKeyHolder> out = new ArrayList<>();
        for (var k : d.getDocument().getXrefTable().keySet()) {
            out.add(new COSObjectKeyHolder(k));
        }
        return out;
    }

    private static boolean anyStreamContains(Path pdf, String marker) throws Exception {
        byte[] needle = marker.getBytes(StandardCharsets.ISO_8859_1);
        for (byte[] data : streamData(pdf)) {
            String s = new String(data, StandardCharsets.ISO_8859_1);
            if (s.contains(marker)) {
                return true;
            }
            // also raw byte check for binary markers
            if (contains(data, needle)) {
                return true;
            }
        }
        return false;
    }

    private static boolean contains(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    @Test
    void propertiesReferencedOnlyThroughMpSurvive() throws Exception {
        // /oc1 is used only by an MP marked-content point; /oc2 by BDC (control).
        RawPdf r = RawPdf.page("/Properties<</oc1 5 0 R/oc2 6 0 R>>",
                "/Span /oc1 MP /OC /oc2 BDC 0 0 1 rg 10 10 50 50 re f EMC");
        r.set(1, "<</Type/Catalog/Pages 2 0 R/OCProperties<</OCGs[5 0 R 6 0 R]/D<</OFF[5 0 R]>>>>>>");
        r.add("<</Type/OCG/Name(One)>>"); // 5
        r.add("<</Type/OCG/Name(Two)>>"); // 6
        Path out = optimize(r, "mp");
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSDictionary props = d.getPage(0).getCOSObject().getCOSDictionary(COSName.RESOURCES)
                    .getCOSDictionary(COSName.PROPERTIES);
            assertNotNull(props, "Properties dict survived");
            assertTrue(props.containsKey("oc1"), "MP-referenced /oc1 kept: " + props.keySet());
            assertTrue(props.containsKey("oc2"), "BDC-referenced /oc2 kept");
        }
        Pages.assertSameRendering(dir.resolve("mp.pdf"), out);
    }

    @Test
    void structTreeWithParentCycleAndMcrStreamSurvive() throws Exception {
        RawPdf r = RawPdf.page("", "0 0 1 rg 10 10 50 50 re f");
        r.set(1, "<</Type/Catalog/Pages 2 0 R/StructTreeRoot 5 0 R/MarkInfo<</Marked true>>>>");
        r.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Contents 4 0 R/StructParents 0>>");
        r.add("<</Type/StructTreeRoot/K 6 0 R/ParentTree<</Nums[0[7 0 R]]>>>>"); // 5
        r.add("<</Type/StructElem/S/Div/Pg 3 0 R/Parent 5 0 R/K[<</Type/MCR/Pg 3 0 R/Stm 8 0 R/Ei 0>>]>>"); // 6
        r.add("<</Type/StructElem/S/Div/Pg 3 0 R/Parent 5 0 R>>"); // 7
        r.add(RawPdf.stream("", "MARKER-MCR-STREAM")); // 8
        Path out = optimize(r, "struct");
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSDictionary catalog = d.getDocumentCatalog().getCOSObject();
            assertTrue(catalog.containsKey(COSName.getPDFName("StructTreeRoot")), "StructTreeRoot kept");
            COSDictionary root = catalog.getCOSDictionary(COSName.getPDFName("StructTreeRoot"));
            assertNotNull(root);
            assertNotNull(root.getCOSDictionary(COSName.getPDFName("ParentTree")), "ParentTree kept");
            COSDictionary elem = root.getCOSDictionary(COSName.getPDFName("K"));
            assertNotNull(elem, "struct elem kept through K");
        }
        assertTrue(anyStreamContains(out, "MARKER-MCR-STREAM"), "MCR /Stm stream kept");
        Pages.assertSameRendering(dir.resolve("struct.pdf"), out);
    }

    @Test
    void acroFormXfaAndAppearanceSurvive() throws Exception {
        RawPdf r = RawPdf.page("", "0 0 1 rg 10 10 20 20 re f");
        r.set(1, "<</Type/Catalog/Pages 2 0 R/AcroForm 8 0 R>>");
        r.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Contents 4 0 R/Annots[5 0 R]>>");
        // widget field, parent cycle
        r.add("<</Type/Annot/Subtype/Widget/FT/Tx/T(field1)/Parent 9 0 R/P 3 0 R/Rect[10 10 60 30]/AP 6 0 R/V(hi)>>"); // 5
        r.add("<</N 7 0 R>>"); // 6 AP dict
        r.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 50 20]/Resources<</Font<</F1<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>>>>>",
                "BT /F1 12 Tf 2 5 Td (APPEARANCE-TEXT) Tj ET")); // 7
        r.add("<</Fields[9 0 R]/DR<</Font<</Helv<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>>>>>/DA(/Helv 10 Tf 0 g)"
                + "/XFA[(template)10 0 R(datasets)11 0 R]>>"); // 8 AcroForm
        r.add("<</FT/Tx/T(field1)/V(hi)/Kids[5 0 R]>>"); // 9 field parent
        r.add(RawPdf.stream("", "MARKER-XFA-TEMPLATE")); // 10
        r.add(RawPdf.stream("", "MARKER-XFA-DATA")); // 11
        Path out = optimize(r, "acroform");
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSDictionary annot = (COSDictionary) d.getPage(0).getCOSObject().getCOSArray(COSName.ANNOTS).getObject(0);
            assertNotNull(annot.getCOSDictionary(COSName.AP), "widget AP kept");
        }
        assertTrue(anyStreamContains(out, "APPEARANCE-TEXT"), "AP stream content kept");
        assertTrue(anyStreamContains(out, "MARKER-XFA-TEMPLATE"), "XFA template stream kept");
        assertTrue(anyStreamContains(out, "MARKER-XFA-DATA"), "XFA datasets stream kept");
        Pages.assertSameRendering(dir.resolve("acroform.pdf"), out);
    }

    @Test
    void embeddedFilesNameTreeStreamSurvives() throws Exception {
        RawPdf r = RawPdf.page("", "0 0 1 rg 10 10 20 20 re f");
        r.set(1, "<</Type/Catalog/Pages 2 0 R/Names<</EmbeddedFiles 5 0 R>>>>");
        r.add("<</Names[(payload.txt)6 0 R]>>"); // 5
        r.add("<</Type/Filespec/F(payload.txt)/EF<</F 7 0 R/UF 7 0 R>>>>"); // 6
        r.add(RawPdf.stream("/Type/EmbeddedFile/Subtype/text#2Fplain/Params<</Size 18>>", "MARKER-EMBEDDED")); // 7
        Path out = optimize(r, "embedded");
        assertTrue(anyStreamContains(out, "MARKER-EMBEDDED"), "embedded file stream kept");
        Pages.assertSameRendering(dir.resolve("embedded.pdf"), out);
    }

    @Test
    void linkThroughIndirectActionToDeadPageLosesTargetCleanly() throws Exception {
        RawPdf r = RawPdf.page("", "0 0 1 rg 10 10 20 20 re f");
        r.set(1, "<</Type/Catalog/Pages 2 0 R/OpenAction 14 0 R>>");
        r.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Contents 4 0 R/Annots[5 0 R 8 0 R 11 0 R]>>");
        r.add("<</Type/Annot/Subtype/Link/Rect[0 0 50 50]/P 3 0 R/A 6 0 R>>"); // 5 indirect /A
        r.add("<</S/GoTo/D[7 0 R/Fit]>>"); // 6
        r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]>>"); // 7 orphan page
        r.add("<</Type/Annot/Subtype/Link/Rect[0 0 50 50]/P 3 0 R/A<</S/GoTo/D[3 0 R/Fit]/Next 9 0 R>>>>"); // 8 /Next
        r.add("<</S/GoTo/D[10 0 R/Fit]>>"); // 9
        r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]>>"); // 10 orphan page
        r.add("<</Type/Annot/Subtype/Link/Rect[0 0 50 50]/P 3 0 R/AA<</O 12 0 R>>>>"); // 11 /AA trigger
        r.add("<</S/GoTo/D[13 0 R/Fit]>>"); // 12
        r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]>>"); // 13 orphan page
        r.add("<</S/GoTo/D[15 0 R/Fit]>>"); // 14 catalog OpenAction action
        r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]>>"); // 15 orphan page
        Path out = optimize(r, "deadindirect");
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertEquals(1, d.getNumberOfPages());
            var annots = d.getPage(0).getCOSObject().getCOSArray(COSName.ANNOTS);
            COSDictionary first = (COSDictionary) annots.getObject(0);
            COSDictionary action = first.getCOSDictionary(COSName.A);
            assertTrue(action == null || !action.containsKey(COSName.D),
                    "dead indirect GoTo stripped, not nulled: " + action);
            COSDictionary second = (COSDictionary) annots.getObject(1);
            COSDictionary live = second.getCOSDictionary(COSName.A);
            assertNotNull(live, "live GoTo kept");
            assertFalse(live.containsKey(COSName.getPDFName("Next")), "dead Next stripped: " + live);
            COSDictionary third = (COSDictionary) annots.getObject(2);
            COSDictionary aa = third.getCOSDictionary(COSName.getPDFName("AA"));
            assertTrue(aa == null || !aa.containsKey(COSName.getPDFName("O")),
                    "dead AA trigger stripped: " + aa);
            assertFalse(d.getDocumentCatalog().getCOSObject().containsKey(COSName.OPEN_ACTION),
                    "dead OpenAction action stripped");
        }
        Pages.assertSameRendering(dir.resolve("deadindirect.pdf"), out);
    }

    @Test
    void stringThatLooksLikeAReferenceDoesNotKeepDeadObjectAlive() throws Exception {
        RawPdf r = RawPdf.page("", "BT (see 7 0 R please) Tj ET");
        r.set(1, "<</Type/Catalog/Pages 2 0 R>>");
        r.trailerExtra = "/ID[<0123456789ABCDEF0123456789ABCDEF><0123456789ABCDEF0123456789ABCDEF>]";
        r.add("MARKER-DEAD-OBJECT"); // 5 scalar-ish? objects are parsed by PDFBox; use a stream below instead
        // replace object 5 with a stream carrying the marker, referenced only from a string
        r.set(5, RawPdf.stream("", "MARKER-DEAD-STREAM"));
        Path out = optimize(r, "stringref");
        assertFalse(anyStreamContains(out, "MARKER-DEAD-STREAM"),
                "object mentioned only inside a string is still garbage");
        Pages.assertSameRendering(dir.resolve("stringref.pdf"), out);
    }

    @Test
    void smaskAndIccStreamsSurviveThroughStreamDictAndArray() throws Exception {
        RawPdf r = new RawPdf();
        r.add("<</Type/Catalog/Pages 2 0 R>>"); // 1
        r.add("<</Type/Pages/Kids[3 0 R]/Count 1>>"); // 2
        r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Resources<</XObject<</Im 5 0 R>>"
                + "/ColorSpace<</CS1[/ICCBased 7 0 R]>>>>/Contents 4 0 R>>"); // 3
        r.add(RawPdf.stream("", "/CS1 cs 10 10 20 20 re f q 20 0 0 20 10 10 cm /Im Do Q")); // 4
        r.add(RawPdf.stream("/Type/XObject/Subtype/Image/Width 1/Height 1/ColorSpace/DeviceGray"
                + "/BitsPerComponent 8/SMask 6 0 R", "\u0000")); // 5
        r.add(RawPdf.stream("/Type/XObject/Subtype/Image/Width 1/Height 1/ColorSpace/DeviceGray"
                + "/BitsPerComponent 8", "MARKER-SMASK")); // 6
        r.add(RawPdf.stream("/N 1/Alternate/DeviceGray", "MARKER-ICC")); // 7
        Path out = optimize(r, "smaskicc");
        assertTrue(anyStreamContains(out, "MARKER-SMASK"), "SMask stream (stream-dict ref) kept");
        assertTrue(anyStreamContains(out, "MARKER-ICC"), "ICC stream (array ref) kept");
        Pages.assertSameRendering(dir.resolve("smaskicc.pdf"), out);
    }
}
