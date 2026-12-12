package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A filler that writes {@code /V} without {@code /AS} (or writes both as strings, as some
 * libraries do) stores a checked value drawn unchecked. PDF/A normalisation must align the
 * appearance state with the stored value when the widget's own state dictionary says which
 * appearance that value selects.
 */
class GhFeatButtonStateTest {

    @TempDir
    Path dir;

    private static String form(String annots, String acroFields) {
        return "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[" + acroFields + "]>>>>";
    }

    @Test
    void checkboxValueIsDrawnCheckedWhenAppearanceStateLaggedTheValue() throws Exception {
        RawPdf pdf = RawPdf.page("", "");
        // 5: merged checkbox widget, /V=/Yes but /AS=/Off (the pypdf-style divergence)
        pdf.add("<</Type/Annot/Subtype/Widget/FT/Btn/T(agree)/V/Yes/AS/Off"
                + "/Rect[20 20 40 40]/F 4/AP<</N<</Yes 6 0 R/Off 7 0 R>>>>>>");
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 20 20]/Resources<<>>",
                "1 1 m 19 10 l 5 4 l 1 6 l S"));
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 20 20]/Resources<<>>", ""));
        pdf.set(1, form("5 0 R", "5 0 R"));
        pdf.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 100 100]/Resources<<>>/Contents 4 0 R/Annots[5 0 R]>>");
        Path output = dir.resolve("checkbox.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "checkbox", pdf), output, PdfToPdfA.Options.defaults());
        VeraPdf.assertCompliant(output, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            COSDictionary widget = doc.getPage(0).getAnnotations().getFirst().getCOSObject();
            assertEquals("Yes", widget.getNameAsString(COSName.V), "stored value stays a name");
            assertEquals("Yes", widget.getNameAsString(COSName.AS), "appearance state follows the value");
            int ink = inkIn(doc, 20, 20, 40, 40);
            assertTrue(ink > 5, "the check must be drawn: ink=" + ink);
        }
    }

    @Test
    void stringTypedCheckboxValueBecomesANameAndSelectsItsState() throws Exception {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add("<</Type/Annot/Subtype/Widget/FT/Btn/T(agree)/V(Yes)/AS(Off)"
                + "/Rect[20 20 40 40]/F 4/AP<</N<</Yes 6 0 R/Off 7 0 R>>>>>>");
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 20 20]/Resources<<>>",
                "1 1 m 19 10 l 5 4 l 1 6 l S"));
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 20 20]/Resources<<>>", ""));
        pdf.set(1, form("5 0 R", "5 0 R"));
        pdf.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 100 100]/Resources<<>>/Contents 4 0 R/Annots[5 0 R]>>");
        Path output = dir.resolve("checkbox-string.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "checkbox-string", pdf), output, PdfToPdfA.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            COSDictionary widget = doc.getPage(0).getAnnotations().getFirst().getCOSObject();
            assertEquals("Yes", widget.getNameAsString(COSName.V), "string /V becomes the name /Yes");
            assertEquals("Yes", widget.getNameAsString(COSName.AS));
        }
    }

    @Test
    void radioKidStatesFollowTheGroupValue() throws Exception {
        RawPdf pdf = RawPdf.page("", "");
        // 5: radio group field, /V=/B ; 6,7: kids A (stale AS=/A) and B (stale AS=/Off)
        pdf.add("<</FT/Btn/Ff 32768/T(choice)/V/B/Kids[6 0 R 7 0 R]>>");
        pdf.add("<</Type/Annot/Subtype/Widget/Parent 5 0 R/AS/A/Rect[20 60 40 80]/F 4"
                + "/AP<</N<</A 8 0 R/Off 9 0 R>>>>>>");
        pdf.add("<</Type/Annot/Subtype/Widget/Parent 5 0 R/AS/Off/Rect[20 20 40 40]/F 4"
                + "/AP<</N<</B 8 0 R/Off 9 0 R>>>>>>");
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 20 20]/Resources<<>>", "2 2 16 16 re f"));
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 20 20]/Resources<<>>", ""));
        pdf.set(1, form("6 0 R 7 0 R", "5 0 R"));
        pdf.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 100 100]/Resources<<>>/Contents 4 0 R/Annots[6 0 R 7 0 R]>>");
        Path output = dir.resolve("radio.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "radio", pdf), output, PdfToPdfA.Options.defaults());
        VeraPdf.assertCompliant(output, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            var annots = doc.getPage(0).getAnnotations();
            assertEquals("Off", annots.get(0).getCOSObject().getNameAsString(COSName.AS),
                    "kid A is not the selected value");
            assertEquals("B", annots.get(1).getCOSObject().getNameAsString(COSName.AS),
                    "kid B is the selected value");
            assertTrue(inkIn(doc, 20, 60, 40, 80) < inkIn(doc, 20, 20, 40, 40),
                    "only the selected kid is filled");
        }
    }

    private static int inkIn(PDDocument doc, int x0, int y0, int x1, int y1) throws Exception {
        var image = new PDFRenderer(doc).renderImage(0);
        int ink = 0;
        // PDFBox renders with origin top-left at 72dpi on a 100pt page: flip y.
        int top = image.getHeight() - y1;
        int bottom = image.getHeight() - y0;
        for (int y = Math.max(0, top); y < Math.min(image.getHeight(), bottom); y++) {
            for (int x = x0; x < x1; x++) {
                if ((image.getRGB(x, y) & 0xFFFFFF) != 0xFFFFFF) {
                    ink++;
                }
            }
        }
        return ink;
    }
}
