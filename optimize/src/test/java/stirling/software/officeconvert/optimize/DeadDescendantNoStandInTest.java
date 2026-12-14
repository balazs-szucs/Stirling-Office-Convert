package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The extraction repair substitutes an in-memory stand-in descendant for a Type0 font whose
 * descendant was deleted. That stand-in must never reach optimize output: the optimizer opens
 * documents as stored (no repair), so the output keeps the missing descendant as written.
 */
class DeadDescendantNoStandInTest {

    @TempDir Path dir;

    private static final String TO_UNICODE = "/CIDInit /ProcSet findresource begin\n12 dict begin\n"
            + "begincmap\n/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n"
            + "/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n1 begincodespacerange\n"
            + "<0000> <FFFF>\nendcodespacerange\n1 beginbfchar\n<0001> <0041>\nendbfchar\n"
            + "endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n";

    private static Path deadDescendantPdf(Path dir) throws Exception {
        RawPdf r = RawPdf.page("/Font<</F0 5 0 R>>", "BT /F0 24 Tf 40 100 Td <0001> Tj ET");
        r.add("<</Type/Font/Subtype/Type0/BaseFont/MarkerType0/Encoding/Identity-H"
                + "/DescendantFonts[null]/ToUnicode 6 0 R>>");
        r.add(RawPdf.stream("", TO_UNICODE));
        return r.write(dir, "dead-descendant");
    }

    @Test
    void optimizeOutputContainsNoStandInDescendant() throws Exception {
        Path input = deadDescendantPdf(dir);
        Path output = dir.resolve("dead-descendant-optimized.pdf");
        PdfOptimizer.optimize(input, output, PdfOptimizer.Options.defaults().alwaysRewrite(true));
        boolean sawType0 = false;
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            for (var page : doc.getPages()) {
                COSDictionary fonts = page.getResources().getCOSObject()
                        .getDictionaryObject(COSName.FONT) instanceof COSDictionary f ? f : null;
                if (fonts == null) {
                    continue;
                }
                for (COSBase f : fonts.getValues()) {
                    COSBase resolved = f instanceof org.apache.pdfbox.cos.COSObject ref ? ref.getObject() : f;
                    if (!(resolved instanceof COSDictionary font)
                            || !COSName.TYPE0.equals(font.getCOSName(COSName.SUBTYPE))) {
                        continue;
                    }
                    sawType0 = true;
                    COSArray descendants = font.getCOSArray(COSName.DESCENDANT_FONTS);
                    assertTrue(descendants == null || descendants.size() == 0
                                    || !(descendants.getObject(0) instanceof COSDictionary),
                            "optimize wrote a descendant dictionary the input never had: " + descendants);
                }
            }
        }
        assertTrue(sawType0, "the Type0 font itself survives optimization");
        assertFalse(new String(Files.readAllBytes(output), java.nio.charset.StandardCharsets.ISO_8859_1)
                .contains("/Fallback"), "no stand-in fallback descendant was written");
    }
}
