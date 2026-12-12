package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StaleWidgetAppearanceTest {

    @TempDir
    Path dir;

    private static String text(COSStream stream) throws Exception {
        return stream == null ? "" : new String(Decoded.bytes(stream, 8192, "probe"), StandardCharsets.ISO_8859_1);
    }

    private RawPdf txFixture(boolean needAppearances) {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add(RawPdf.stream(
                "/Type/XObject/Subtype/Form/BBox[0 0 160 30]/Resources<</Font<</Helv 6 0 R>>>>",
                "BT /Helv 12 Tf 0 g 2 20 Td (CHAR) Tj ET"));
        pdf.add("<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>");
        pdf.add("<</Type/Annot/Subtype/Widget/FT/Tx/T(name)/V(CHARLIE DELTA ECHO)"
                + "/DA(/Helv 12 Tf 0 g)/Rect[20 20 180 50]/F 4/AP<</N 5 0 R>>>>");
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/PageLabels<</Nums[0<</S/r>>]>>/AcroForm<</Fields[7 0 R]"
                + (needAppearances ? "/NeedAppearances true" : "")
                + "/DA(/Helv 12 Tf 0 g)/DR<</Font<</Helv 6 0 R>>>>>>>>");
        pdf.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Resources<<>>/Contents 4 0 R/Annots[7 0 R]>>");
        return pdf;
    }

    @Test
    void txStaleAppearanceRegeneratedWhenNeedAppearances() throws Exception {
        Path output = dir.resolve("tx-need.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "tx-need", txFixture(true)), output, PdfToPdfA.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            var widget = doc.getPage(0).getAnnotations().getFirst();
            String drawn = text(widget.getNormalAppearanceStream().getCOSObject());
            assertTrue(drawn.contains("CHARLIE"), "NeedAppearances=true: AP must draw /V, drawn=" + drawn);
            COSDictionary labels = (COSDictionary) doc.getDocumentCatalog().getCOSObject()
                    .getDictionaryObject(COSName.PAGE_LABELS);
            assertNotNull(labels, "PageLabels must survive PDF/A conversion");
            org.apache.pdfbox.cos.COSArray nums =
                    (org.apache.pdfbox.cos.COSArray) labels.getDictionaryObject(COSName.NUMS);
            assertEquals("r", ((COSDictionary) nums.getObject(1)).getCOSName(COSName.S).getName());
        }
    }

    @Test
    void txStoredAppearanceKeptWithoutNeedAppearances() throws Exception {
        Path output = dir.resolve("tx-stored.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "tx-stored", txFixture(false)), output, PdfToPdfA.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            var field = doc.getDocumentCatalog().getAcroForm().getField("name");
            assertEquals("CHARLIE DELTA ECHO", field.getValueAsString());
            var n = field.getWidgets().getFirst().getNormalAppearanceStream();
            assertTrue(text(n.getCOSObject()).contains("CHAR"), "stored AP kept");
        }
    }

    @Test
    void btnStaleAppearanceRegeneratedWhenNeedAppearances() throws Exception {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add(RawPdf.stream(
                "/Type/XObject/Subtype/Form/BBox[0 0 20 20]/Resources<</Font<</Helv 7 0 R>>>>",
                "BT /Helv 8 Tf 0 g 1 5 Td (STALEON) Tj ET"));
        pdf.add(RawPdf.stream(
                "/Type/XObject/Subtype/Form/BBox[0 0 20 20]/Resources<</Font<</Helv 7 0 R>>>>",
                "BT /Helv 8 Tf 0 g 1 5 Td (STALEOFF) Tj ET"));
        pdf.add("<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>");
        pdf.add("<</Type/Annot/Subtype/Widget/FT/Btn/T(agree)/V/Off/AS/Off/Rect[20 20 40 40]/F 4"
                + "/AP<</N<</Yes 5 0 R/Off 6 0 R>>>>>>");
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[8 0 R]/NeedAppearances true>>");
        pdf.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Resources<<>>/Contents 4 0 R/Annots[8 0 R]>>");
        Path output = dir.resolve("btn-need.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "btn-need", pdf), output, PdfToPdfA.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            COSDictionary widget = doc.getPage(0).getAnnotations().getFirst().getCOSObject();
            COSDictionary states = (COSDictionary) ((COSDictionary) widget.getDictionaryObject(COSName.AP))
                    .getDictionaryObject(COSName.N);
            String off = text((COSStream) states.getDictionaryObject(COSName.getPDFName("Off")));
            assertTrue(!off.contains("STALEOFF"),
                    "NeedAppearances=true: Off appearance must be regenerated from /V, got: " + off);
        }
    }

    @Test
    void replyThreadSurvivesConversion() throws Exception {
        RawPdf pdf = RawPdf.page(RawPdf.helvetica(), "BT /F1 12 Tf 72 720 Td (Body) Tj ET");
        pdf.add("<</Type/Annot/Subtype/Text/Contents(Parent note)/Rect[100 700 120 720]/F 4>>");
        pdf.add("<</Type/Annot/Subtype/Text/Contents(Reply text)/IRT 5 0 R/RT/R"
                + "/Rect[130 700 150 720]/F 4>>");
        pdf.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]"
                + "/Resources<</Font<</F1<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>>>>"
                + "/Contents 4 0 R/Annots[5 0 R 6 0 R]>>");
        Path output = dir.resolve("reply.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "reply", pdf), output, PdfToPdfA.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            var annots = doc.getPage(0).getAnnotations();
            assertEquals(2, annots.size(), "parent and reply both kept");
            COSDictionary reply = annots.get(1).getCOSObject();
            assertNotNull(reply.getDictionaryObject(COSName.IRT), "IRT preserved: " + reply);
            assertEquals("R", reply.getCOSName(COSName.getPDFName("RT")).getName());
            assertEquals("Reply text", reply.getString(COSName.CONTENTS));
        }
    }
}
