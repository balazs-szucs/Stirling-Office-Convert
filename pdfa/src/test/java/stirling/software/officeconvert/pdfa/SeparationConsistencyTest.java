package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertTrue;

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

import java.nio.file.Path;

/**
 * veraPDF rule 6.2.4.4-2 (ISO 19005-2): all Separation arrays sharing a colourant name must have the
 * same alternate space and tint transform. This also covers the registration colourants /All and
 * /None, which SpotColours used to exempt, leaving divergent /All definitions in the output of
 * real-world print PDFs (62 failed checks on one 6.9 MB file in the pdfavalidate sweep).
 * The assertion below is structural (group Separation arrays by colourant name and compare COS
 * equality of alternate space and tint transform) so the test does not need veraPDF at runtime;
 * the same output was verified compliant by the veraPDF 1.30 CLI (-f 2b) during the sweep.
 */
class SeparationConsistencyTest {

    @TempDir
    Path dir;

    @Test
    void divergentAllAndNoneSeparationsAreMadeConsistent() throws Exception {
        Path input = dir.resolve("all-none.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDResources res = new PDResources();
            res.put(COSName.getPDFName("F1"), Samples.std(Standard14Fonts.FontName.HELVETICA));
            COSDictionary cs = new COSDictionary();
            cs.setItem("S1", separation(doc, "All", COSName.DEVICEGRAY, new float[] {1}, new float[] {0}));
            cs.setItem("S2", separation(doc, "All", COSName.DEVICERGB, new float[] {1, 1, 1}, new float[] {0, 0, 0}));
            cs.setItem("S3", separation(doc, "None", COSName.DEVICEGRAY, new float[] {1}, new float[] {0}));
            cs.setItem("S4", separation(doc, "None", COSName.DEVICECMYK, new float[] {1, 1, 1, 1},
                    new float[] {0, 0, 0, 0}));
            res.getCOSObject().setItem(COSName.COLORSPACE, cs);
            page.setResources(res);
            Samples.raw(page, doc, "BT /F1 14 Tf 50 780 Td (Registration separations) Tj ET "
                    + "/S1 cs 0.8 scn 50 650 200 80 re f /S2 cs 0.6 scn 50 550 200 80 re f "
                    + "/S3 cs 0.5 scn 50 450 200 80 re f /S4 cs 0.4 scn 50 350 200 80 re f");
            doc.save(input.toFile());
        }
        Path output = dir.resolve("all-none-out.pdf");
        PdfToPdfA.convert(input, output, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));

        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            Map<String, List<COSArray>> byName = new LinkedHashMap<>();
            for (COSArray a : Census.of(doc).separations) {
                if (a.size() >= 4 && a.getObject(1) instanceof COSName n) {
                    byName.computeIfAbsent(n.getName(), k -> new ArrayList<>()).add(a);
                }
            }
            assertTrue(byName.containsKey("All") || byName.keySet().stream().anyMatch(k -> k.startsWith("All")),
                    "no /All separation left in output: " + byName.keySet());
            for (Map.Entry<String, List<COSArray>> e : byName.entrySet()) {
                COSArray first = e.getValue().get(0);
                for (COSArray a : e.getValue()) {
                    assertTrue(CosEquality.same(a.get(2), first.get(2))
                            && CosEquality.same(a.get(3), first.get(3)),
                            "Separation /" + e.getKey() + " definitions differ (veraPDF 6.2.4.4-2)");
                }
            }
        }
        // No render comparison here: the converter also replaces the device alternate spaces with
        // ICC profiles, which shifts these saturated device-colour rectangles in PDFBox regardless
        // of the rename this test covers.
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
