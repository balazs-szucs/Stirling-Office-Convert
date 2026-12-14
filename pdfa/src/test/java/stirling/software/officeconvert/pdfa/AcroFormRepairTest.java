package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Synth-only structural repair: orphan fields/widgets, broken /Kids, /Parent mismatches,
 *  missing /DA fonts, and duplicate field names (left alone: renaming would break lookups by name).
 *  Fixtures use the RawPdf builder:
 *  object 5 is the field, 6 its widget, 7 the widget appearance stream. */
class AcroFormRepairTest {

    @TempDir
    Path dir;

    private static final String AP_STREAM = "/Type/XObject/Subtype/Form/BBox[0 0 160 30]"
            + "/Resources<</Font<</Helv<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>>>>>";

    private RawPdf base(String fields, String acroExtra, String fieldBody, String widgetBody,
            boolean appearance) {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add(fieldBody);
        pdf.add(widgetBody);
        if (appearance) {
            pdf.add(RawPdf.stream(AP_STREAM, "BT /Helv 12 Tf 0 0 Td (VALUE1) Tj ET"));
        }
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[" + fields + "]" + acroExtra + ">>>>");
        pdf.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 100]/Resources<<>>/Contents 4 0 R"
                + "/Annots[6 0 R]>>");
        return pdf;
    }

    private static String field(String extra) {
        return "<</FT/Tx/T(name)/V(VALUE1)/DA(/Helv 12 Tf 0 g)/Kids[6 0 R]" + extra + ">>";
    }

    private static String widget(String parent, boolean appearance) {
        return "<</Type/Annot/Subtype/Widget" + parent + "/Rect[20 20 180 50]/F 4"
                + (appearance ? "/AP<</N 7 0 R>>" : "") + ">>";
    }

    private Path convert(String name, RawPdf pdf) throws Exception {
        Path output = dir.resolve(name + "-out.pdf");
        PdfToPdfA.convert(Hostile.write(dir, name, pdf), output, PdfToPdfA.Options.defaults());
        VeraPdf.assertCompliant(output, PdfALevel.A2B);
        return output;
    }

    @Test
    void orphanFieldIsAttachedToFieldsAndItsValueDrawn() throws Exception {
        RawPdf pdf = base("", "", field(""), widget("/Parent 5 0 R", false), false);
        Path output = convert("orphan", pdf);
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            PDField found = doc.getDocumentCatalog().getAcroForm().getField("name");
            assertNotNull(found, "orphan field must be reachable from /Fields after repair");
            assertEquals("VALUE1", found.getValueAsString());
            assertEquals(1, found.getWidgets().size());
            assertNotNull(found.getWidgets().getFirst().getNormalAppearanceStream());
        }
    }

    @Test
    void kidsCycleIsPrunedInsteadOfFailingConversion() throws Exception {
        RawPdf pdf = base("5 0 R", "/NeedAppearances true", field("").replace("/Kids[6 0 R]", "/Kids[6 0 R 5 0 R]"),
                widget("/Parent 5 0 R", false), false);
        Path output = convert("cycle", pdf);
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            PDField found = doc.getDocumentCatalog().getAcroForm().getField("name");
            assertNotNull(found);
            COSArray kids = (COSArray) found.getCOSObject().getDictionaryObject(COSName.KIDS);
            assertEquals(1, kids.size(), "the self-referencing /Kids entry must be pruned");
            assertNotNull(found.getWidgets().getFirst().getNormalAppearanceStream());
        }
    }

    @Test
    void danglingFieldsAndKidsEntriesArePruned() throws Exception {
        RawPdf pdf = base("98 0 R 5 0 R", "", field("").replace("/Kids[6 0 R]", "/Kids[99 0 R 6 0 R]"),
                widget("/Parent 5 0 R", true), true);
        Path output = convert("dangling", pdf);
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            var form = doc.getDocumentCatalog().getAcroForm();
            assertNotNull(form.getField("name"));
            COSDictionary formDict = form.getCOSObject();
            COSArray fields = (COSArray) formDict.getDictionaryObject(COSName.FIELDS);
            assertEquals(1, fields.size());
            COSArray kids = (COSArray) form.getField("name").getCOSObject().getDictionaryObject(COSName.KIDS);
            assertEquals(1, kids.size());
        }
    }

    @Test
    void widgetParentIsRestoredAndMissingDaFontAddedToResources() throws Exception {
        RawPdf pdf = base("5 0 R", "", field("").replace("/DA(/Helv", "/DA(/Missing"), widget("", true), true);
        Path output = convert("parent-da", pdf);
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            PDField found = doc.getDocumentCatalog().getAcroForm().getField("name");
            assertNotNull(found);
            COSDictionary widgetDict = found.getWidgets().getFirst().getCOSObject();
            assertEquals(found.getCOSObject(), widgetDict.getDictionaryObject(COSName.PARENT));
            assertEquals("/Missing 12 Tf 0 g", found.getCOSObject().getString(COSName.DA));
            COSDictionary dr = (COSDictionary) doc.getDocumentCatalog().getAcroForm().getCOSObject()
                    .getDictionaryObject(COSName.DR);
            assertNotNull(dr);
            COSDictionary fonts = (COSDictionary) dr.getDictionaryObject(COSName.getPDFName("Font"));
            assertNotNull(fonts);
            assertNotNull(fonts.getDictionaryObject(COSName.getPDFName("Missing")),
                    "the /DA font must be present in /DR");
        }
    }

    @Test
    void duplicateFieldNamesAreLeftAlone() throws Exception {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add(field(""));
        pdf.add(widget("/Parent 5 0 R", true));
        pdf.add(RawPdf.stream(AP_STREAM, "BT /Helv 12 Tf 0 0 Td (VALUE2) Tj ET"));
        pdf.add("<</FT/Tx/T(name)/V(VALUE2)/DA(/Helv 12 Tf 0 g)/Kids[9 0 R]>>");
        pdf.add("<</Type/Annot/Subtype/Widget/Parent 8 0 R/Rect[20 60 180 90]/F 4/AP<</N 7 0 R>>>>");
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[5 0 R 8 0 R]>>>>");
        pdf.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 100]/Resources<<>>/Contents 4 0 R"
                + "/Annots[6 0 R 9 0 R]>>");
        // Not through convert(): duplicate names are preserved on purpose, so no veraPDF claim is made here.
        Path output = dir.resolve("duplicate-names-out.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "duplicate-names", pdf), output, PdfToPdfA.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            List<PDField> tree = new java.util.ArrayList<>();
            doc.getDocumentCatalog().getAcroForm().getFieldTree().forEach(tree::add);
            assertEquals(List.of("name", "name"), tree.stream().map(PDField::getFullyQualifiedName).toList(),
                    "both fields keep their original name; renaming would break lookups by name");
            assertTrue(tree.stream().allMatch(f -> f.getWidgets().size() == 1));
        }
    }
}
