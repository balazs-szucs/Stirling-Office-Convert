package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The extraction repair substitutes an in-memory stand-in descendant for a Type0 font whose
 * descendant was deleted. PDF/A conversion opens tolerantly, so the repair runs there, but the
 * conversion must not write the empty stand-in out: its font embedding replaces it with a real
 * embedded program (verified structurally here: the descendant carries a FontFile2).
 */
class DeadDescendantPdfATest {

    @TempDir Path dir;

    private static final String TO_UNICODE = "/CIDInit /ProcSet findresource begin\n12 dict begin\n"
            + "begincmap\n/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n"
            + "/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n1 begincodespacerange\n"
            + "<0000> <FFFF>\nendcodespacerange\n1 beginbfchar\n<0001> <0041>\nendbfchar\n"
            + "endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n";

    @Test
    void pdfaOutputDescendantIsEmbeddedNotTheEmptyStandIn() throws Exception {
        RawPdf r = RawPdf.page("/Font<</F0 5 0 R>>", "BT /F0 24 Tf 40 100 Td <0001> Tj ET");
        r.add("<</Type/Font/Subtype/Type0/BaseFont/MarkerType0/Encoding/Identity-H"
                + "/DescendantFonts[null]/ToUnicode 6 0 R>>");
        r.add(RawPdf.stream("", TO_UNICODE));
        Path input = dir.resolve("dead-descendant.pdf");
        Files.write(input, r.bytes());
        Path output = dir.resolve("dead-descendant-pdfa.pdf");
        PdfToPdfA.convert(input, output, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            COSDictionary fonts = doc.getPage(0).getResources().getCOSObject()
                    .getDictionaryObject(COSName.FONT) instanceof COSDictionary f ? f : null;
            assertNotNull(fonts);
            boolean sawEmbedded = false;
            for (COSBase f : fonts.getValues()) {
                COSBase resolved = f instanceof COSObject ref ? ref.getObject() : f;
                if (!(resolved instanceof COSDictionary font)
                        || !COSName.TYPE0.equals(font.getCOSName(COSName.SUBTYPE))) {
                    continue;
                }
                COSArray descendants = font.getCOSArray(COSName.DESCENDANT_FONTS);
                assertNotNull(descendants);
                assertTrue(descendants.size() > 0
                                && descendants.getObject(0) instanceof COSDictionary descendant
                                && descendant.getDictionaryObject(COSName.getPDFName("FontDescriptor"))
                                        instanceof COSDictionary descriptor
                                && (descriptor.getDictionaryObject(COSName.FONT_FILE2) != null
                                        || descriptor.getDictionaryObject(COSName.FONT_FILE3) != null),
                        "the descendant is an embedded font, not the empty stand-in: " + descendants);
                sawEmbedded = true;
            }
            assertTrue(sawEmbedded, "the Type0 font survives PDF/A conversion");
        }
    }
}
