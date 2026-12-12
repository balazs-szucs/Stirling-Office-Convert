package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * veraPDF 6.2.4.4-2: Separation arrays with the same colourant name shall have
 * the same tintTransform and alternateSpace, with no exception for the
 * registration colourants {@code /All} and {@code /None}.
 */
class AllNoneSeparationConsistencyTest {

    @TempDir
    Path dir;

    @Test
    void divergentAllAndNoneAreMadeConsistentAtA2bAndA3b() throws Exception {
        Path input = input(false);
        for (PdfALevel level : List.of(PdfALevel.A2B, PdfALevel.A3B)) {
            Path output = dir.resolve("out-" + level + ".pdf");
            PdfToPdfA.convert(input, output, PdfToPdfA.Options.defaults().level(level));
            Map<String, List<COSArray>> byName = separationsByName(output);
            assertTrue(byName.keySet().stream().anyMatch(k -> k.startsWith("All")),
                    level + ": no /All separation left: " + byName.keySet());
            assertConsistent(level, byName);
        }
    }

    @Test
    void identicalAllDefinitionsKeepTheirName() throws Exception {
        Path output = dir.resolve("identical-out.pdf");
        PdfToPdfA.convert(input(true), output, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        Map<String, List<COSArray>> byName = separationsByName(output);
        assertConsistent(PdfALevel.A2B, byName);
        assertEquals(2, byName.getOrDefault("All", List.of()).size(),
                "identical /All definitions should not be renamed: " + byName.keySet());
    }

    private void assertConsistent(PdfALevel level, Map<String, List<COSArray>> byName) {
        for (Map.Entry<String, List<COSArray>> e : byName.entrySet()) {
            COSArray first = e.getValue().get(0);
            for (COSArray a : e.getValue()) {
                assertTrue(CosEquality.same(a.get(2), first.get(2))
                                && CosEquality.same(a.get(3), first.get(3)),
                        level + ": Separation /" + e.getKey()
                                + " definitions differ (veraPDF 6.2.4.4-2)");
            }
        }
    }

    private Map<String, List<COSArray>> separationsByName(Path output) throws Exception {
        Map<String, List<COSArray>> byName = new LinkedHashMap<>();
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            for (COSArray a : Census.of(doc).separations) {
                if (a.size() >= 4 && a.getObject(1) instanceof COSName n) {
                    byName.computeIfAbsent(n.getName(), k -> new ArrayList<>()).add(a);
                }
            }
        }
        return byName;
    }

    private Path input(boolean identical) throws Exception {
        Path input = dir.resolve(identical ? "identical-all.pdf" : "divergent-all-none.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDResources res = new PDResources();
            res.put(COSName.getPDFName("F1"), Samples.std(Standard14Fonts.FontName.HELVETICA));
            COSDictionary cs = new COSDictionary();
            cs.setItem("S1", separation(doc, "All", COSName.DEVICEGRAY, new float[] {1}, new float[] {0}));
            cs.setItem("S2", identical
                    ? separation(doc, "All", COSName.DEVICEGRAY, new float[] {1}, new float[] {0})
                    : separation(doc, "All", COSName.DEVICERGB, new float[] {1, 1, 1}, new float[] {0, 0, 0}));
            if (!identical) {
                cs.setItem("S3", separation(doc, "None", COSName.DEVICEGRAY, new float[] {1}, new float[] {0}));
                cs.setItem("S4", separation(doc, "None", COSName.DEVICECMYK, new float[] {1, 1, 1, 1},
                        new float[] {0, 0, 0, 0}));
            }
            res.getCOSObject().setItem(COSName.COLORSPACE, cs);
            page.setResources(res);
            Samples.raw(page, doc, "BT /F1 14 Tf 50 780 Td (Registration separations) Tj ET "
                    + "/S1 cs 0.8 scn 50 650 200 80 re f /S2 cs 0.6 scn 50 550 200 80 re f"
                    + (identical ? ""
                            : " /S3 cs 0.5 scn 50 450 200 80 re f /S4 cs 0.4 scn 50 350 200 80 re f"));
            doc.save(input.toFile());
        }
        return input;
    }

    private static COSArray separation(PDDocument doc, String name, COSName alternate, float[] c0, float[] c1)
            throws Exception {
        COSDictionary f = new COSDictionary();
        f.setInt(COSName.FUNCTION_TYPE, 2);
        f.setItem(COSName.DOMAIN, ColourSamples.floats(0, 1));
        f.setItem(COSName.C0, ColourSamples.floats(c0));
        f.setItem(COSName.C1, ColourSamples.floats(c1));
        f.setInt(COSName.N, 1);
        COSArray a = new COSArray();
        a.add(COSName.SEPARATION);
        a.add(COSName.getPDFName(name));
        a.add(alternate);
        a.add(f);
        return a;
    }
}
