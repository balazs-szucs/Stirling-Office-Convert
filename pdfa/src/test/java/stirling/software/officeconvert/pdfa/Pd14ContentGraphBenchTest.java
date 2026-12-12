package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;

/**
 * pd14: Conversion builds one ContentGraph per conversion (rebuilt only when a pass
 * restructures content topology). Page contents must stay byte-identical to the
 * three-build baseline; hashes below were captured from that baseline.
 */
class Pd14ContentGraphBenchTest {

    @Test
    void pageContentsMatchThreeBuildBaseline() throws Exception {
        assertContents("simple", simple(), PdfALevel.A2B,
                "340e530ab9af18b5e9fdc3beb740d02f35a764e65a9e4cf3149a4fe1ce1ab9ae");
        // Oversized page: PageSize wraps content in a form and must trigger a rebuild.
        assertContents("scaled", scaled(), PdfALevel.A2B,
                "99808545c163ef7d9b945cc1113cd11d3fe76fd256bc6f6829a34202f3b9fa7f");
        // PDF/A-1 transparency flattening must trigger a rebuild.
        assertContents("transparency", transparency(), PdfALevel.A1B,
                "807e4049cbae952a0e0a99de24b8bb4c32b3460836ad476808627c8b98b2c636");
        // Deep q/Q nesting is flattened into a form by ContentFixer.
        assertContents("nesting", nesting(), PdfALevel.A2B,
                "892b7742ca55b497661ddb4ce75b0534bd4430cc2e52a9c85c5ff7fcd8dab93d");
        assertContents("annot", annot(), PdfALevel.A2B,
                "680f001ca3684b06945caae6671d42d2e4e2c01ad592cb73123e1aed1b6b96c1");
        assertContents("broken", broken(), PdfALevel.A2B,
                "de4db25754e4b3a58acfad27b73af21c4b9a3db61ecc25d11632d74a3f09529b");
    }

    @Test
    void benchGraphBuildsAndConversion() throws Exception {
        byte[] input = big();
        long graphBest = Long.MAX_VALUE;
        try (PDDocument doc = Loader.loadPDF(input)) {
            ContentGraph.of(doc); // warm: object loading + JIT
            for (int i = 0; i < 20; i++) {
                long t0 = System.nanoTime();
                ContentGraph.of(doc);
                ContentGraph.of(doc);
                ContentGraph.of(doc);
                graphBest = Math.min(graphBest, System.nanoTime() - t0);
            }
        }
        List<Long> convertTimes = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            try (PDDocument doc = Loader.loadPDF(input)) {
                long t0 = System.nanoTime();
                PdfToPdfA.convert(doc, new ByteArrayOutputStream(), PdfToPdfA.Options.defaults());
                convertTimes.add(System.nanoTime() - t0);
            }
        }
        Collections.sort(convertTimes);
        System.out.printf("PD14 graphOfx3BestMs=%.3f convertMedianMs=%.3f%n",
                graphBest / 1e6, convertTimes.get(convertTimes.size() / 2) / 1e6);
    }

    private static void assertContents(String name, byte[] input, PdfALevel level, String expectedSha256)
            throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument doc = Loader.loadPDF(input)) {
            PdfToPdfA.convert(doc, out, PdfToPdfA.Options.defaults().level(level));
        }
        try (PDDocument doc = Loader.loadPDF(out.toByteArray())) {
            assertEquals(1, doc.getNumberOfPages(), name);
            PDPage page = doc.getPage(0);
            List<COSStream> streams = ContentGraph.contents(page.getCOSObject());
            assertEquals(1, streams.size(), name + " page contents streams");
            assertEquals(expectedSha256, sha256(streams.get(0)), name + " page contents");
            if (name.equals("annot")) {
                assertEquals("e4a46e15d44ddb22373ae45e20899be74bbc04fd08b2ecdb07805b7f01fdb804",
                        sha256(apStream(page)), "annot appearance");
            }
        }
    }

    private static COSStream apStream(PDPage page) {
        var annots = ContentGraph.array(page.getCOSObject().getDictionaryObject(COSName.ANNOTS));
        var annot = ContentGraph.dict(annots.getObject(0));
        var ap = ContentGraph.dict(annot.getDictionaryObject(COSName.AP));
        return (COSStream) ap.getDictionaryObject(COSName.N);
    }

    private static String sha256(COSStream stream) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(stream.createInputStream().readAllBytes()));
    }

    private static byte[] simple() {
        return RawPdf.page(RawPdf.helvetica(), "BT /F1 12 Tf 20 500 Td (Hello) Tj ET").bytes();
    }

    private static byte[] scaled() {
        RawPdf pdf = RawPdf.page("/Pattern<</P<</Type/Pattern/PatternType 2/Matrix[1 0 0 1 0 0]"
                + "/Shading<</ShadingType 2/ColorSpace/DeviceRGB/Coords[0 0 20000 0]/Extend[true true]"
                + "/Function<</FunctionType 2/Domain[0 1]/C0[1 0 0]/C1[0 0 1]/N 1>>>>>>>>",
                "/Pattern cs /P scn 0 0 20000 1000 re f");
        pdf.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 20000 1000]/Resources<<"
                + pdf.objects.get(2).split("/Resources<<", 2)[1]);
        return pdf.bytes();
    }

    private static byte[] transparency() {
        return RawPdf.page("/ExtGState<</GS1<</Type/ExtGState/ca 0.5/CA 0.5>>>>",
                "/GS1 gs 10 10 100 100 re f").bytes();
    }

    private static byte[] nesting() {
        StringBuilder content = new StringBuilder();
        for (int i = 0; i < 300; i++) {
            content.append("q ");
        }
        content.append("0 0 100 100 re f ");
        for (int i = 0; i < 300; i++) {
            content.append("Q ");
        }
        return RawPdf.page(RawPdf.helvetica(), content.toString()).bytes();
    }

    private static byte[] annot() {
        RawPdf pdf = RawPdf.page(RawPdf.helvetica(), "BT /F1 12 Tf 20 500 Td (Note) Tj ET");
        pdf.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Resources<<"
                + RawPdf.helvetica() + ">>/Contents 4 0 R/Annots[5 0 R]>>");
        pdf.add("<</Type/Annot/Subtype/Text/Rect[100 100 120 120]/Contents(Note)"
                + "/AP<</N 6 0 R>>>>");
        pdf.add(RawPdf.stream("<</Type/XObject/Subtype/Form/BBox[0 0 20 20]", "0 0 20 20 re f"));
        return pdf.bytes();
    }

    private static byte[] broken() {
        return RawPdf.page(RawPdf.helvetica(), "Q BT /F1 12 Tf 20 500 Td (Ok) Tj ET garbage@@").bytes();
    }

    private static byte[] big() {
        RawPdf pdf = new RawPdf();
        pdf.add("<</Type/Catalog/Pages 2 0 R>>");
        StringBuilder kids = new StringBuilder();
        int pages = 40;
        for (int i = 0; i < pages; i++) {
            kids.append(3 + i * 3).append(" 0 R ");
        }
        pdf.add("<</Type/Pages/Kids[" + kids + "]/Count " + pages + ">>");
        for (int i = 0; i < pages; i++) {
            int pageObj = 3 + i * 3;
            int contentObj = pageObj + 1;
            int formObj = pageObj + 2;
            pdf.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Resources<<"
                    + "/Font<</F1<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>>>"
                    + "/XObject<</Fm1 " + formObj + " 0 R>>>>/Contents " + contentObj + " 0 R>>");
            pdf.add(RawPdf.stream("", "BT /F1 12 Tf 20 500 Td (Page " + i + ") Tj ET /Fm1 Do"));
            pdf.add(RawPdf.stream("<</Type/XObject/Subtype/Form/BBox[0 0 100 100]"
                    + "/Resources<</Font<</F1<</Type/Font/Subtype/Type1/BaseFont/Courier>>>>>>",
                    "BT /F1 10 Tf 5 50 Td (form) Tj ET 0 0 50 50 re f"));
        }
        return pdf.bytes();
    }
}
