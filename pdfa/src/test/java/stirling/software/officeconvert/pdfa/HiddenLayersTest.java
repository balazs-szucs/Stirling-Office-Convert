package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HiddenLayersTest {

    @TempDir
    Path dir;

    @Test
    void hiddenQuoteUsesItsNewWordAndCharacterSpacing() throws Exception {
        RawPdf pdf = RawPdf.page("/Font<</F<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>>>/Properties<</Hidden 5 0 R>>",
                "BT /F 24 Tf 72 700 Td /OC /Hidden BDC 10 3 (A B) \" EMC (Visible) Tj ET");
        pdf.add("<</Type/OCG/Name(Hidden)>>");
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/OCProperties<</OCGs[5 0 R]/D<</OFF[5 0 R]>>>>>>");
        Path output = dir.resolve("quote.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "quote", pdf), output,
                PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        VeraPdf.assertCompliant(output, PdfALevel.A1B);
        float width = new PDType1Font(Standard14Fonts.FontName.HELVETICA).getStringWidth("A B") / 1000 * 24;
        assertEquals(72 + width + 3 * 3 + 10, Converted.glyphs(output).getFirst()[0], 0.1f);
        assertEquals("Visible", Converted.text(output).replace(" ", "").strip());
    }

    @Test
    void aViewUsageOffSurvivesLayerRemoval() throws Exception {
        RawPdf pdf = RawPdf.page("/Font<</F<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>>>/Properties<</Hidden 5 0 R>>",
                "BT /F 24 Tf 72 700 Td /OC /Hidden BDC (SECRETLAYER) Tj EMC (Visible) Tj ET");
        pdf.add("<</Type/OCG/Name(Hidden)/Usage<</View<</ViewState/OFF>>>>>>");
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/OCProperties<</OCGs[5 0 R]"
                + "/D<</ON[5 0 R]/AS[<</Event/View/Category[/View]/OCGs[5 0 R]>>]>>>>>>");
        Path output = dir.resolve("as-off.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "asoff", pdf), output,
                PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        VeraPdf.assertCompliant(output, PdfALevel.A1B);
        String text = Converted.text(output);
        assertFalse(text.contains("SECRET"), text);
        assertTrue(text.contains("Visible"), text);
    }

    @Test
    void removingAHiddenLayerKeepsWhereTheVisibleContentIsDrawnAndInWhatColour() throws Exception {
        Path in = Hostile.write(dir, "hidden", Hostile.hiddenLayer());
        Path out = dir.resolve("hidden-1b.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        VeraPdf.assertCompliant(out, PdfALevel.A1B);
        String text = Converted.text(out);
        assertFalse(text.contains("HIDDEN"), text);
        assertTrue(text.contains("Visible"), text);
        float skipped = new PDType1Font(Standard14Fonts.FontName.HELVETICA).getStringWidth("HIDDEN WORDS ") / 1000 * 24;
        List<float[]> glyphs = Converted.glyphs(out);
        assertEquals(72 + skipped, glyphs.get(0)[0], 1.0f);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            BufferedImage img = new PDFRenderer(d).renderImage(0);
            assertEquals(0xFF0000FF, img.getRGB(322, 842 - 550));
            assertEquals(0xFFFFFFFF, img.getRGB(100, 842 - 550));
            assertEquals(0xFFFFFFFF, img.getRGB(235, 842 - 35));
        }
    }

    @Test
    void anAsOffLayerStaysOffInTheArchivalConfig() throws Exception {
        RawPdf pdf = RawPdf.page("/Font<</F<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>>>/Properties<</Hidden 5 0 R>>",
                "BT /F 24 Tf 72 700 Td /OC /Hidden BDC (SECRETLAYER) Tj EMC (Visible) Tj ET");
        pdf.add("<</Type/OCG/Name(Hidden)/Usage<</View<</ViewState/OFF>>>>>>");
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/OCProperties<</OCGs[5 0 R]"
                + "/D<</ON[5 0 R]/AS[<</Event/View/Category[/View]/OCGs[5 0 R]>>]>>>>>>");
        Path output = dir.resolve("as-fold-2b.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "asfold", pdf), output,
                PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(output, PdfALevel.A2B);
        try (PDDocument d = Loader.loadPDF(output.toFile())) {
            COSDictionary config = defaultConfig(d);
            assertFalse(config.containsKey(COSName.getPDFName("AS")), "AS dropped below PDF/A-4");
            assertTrue(groupNames(config.getDictionaryObject(COSName.getPDFName("OFF"))).contains("Hidden"),
                    "ViewState /OFF folded into /OFF");
            assertFalse(groupNames(config.getDictionaryObject(COSName.getPDFName("ON"))).contains("Hidden"),
                    "ViewState /OFF group leaves /ON");
        }
    }

    @Test
    void aBrokenVisibilityExpressionHidesItsContent() throws Exception {
        RawPdf pdf = RawPdf.page("/Font<</F<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>>>"
                        + "/Properties<</M<</Type/OCMD/VE[/Not null]>>>>",
                "BT /F 24 Tf 72 700 Td /OC /M BDC (SECRETLAYER) Tj EMC (Visible) Tj ET");
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/OCProperties<</OCGs[]/D<</ON[]>>>>>>");
        Path output = dir.resolve("broken-ve-1b.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "brokenve", pdf), output,
                PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        VeraPdf.assertCompliant(output, PdfALevel.A1B);
        String text = Converted.text(output);
        assertFalse(text.contains("SECRET"), text);
        assertTrue(text.contains("Visible"), text);
    }

    @Test
    void aCyclicOrderIsRebuiltFlat() throws Exception {
        RawPdf pdf = RawPdf.page("/Font<</F<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>>>/Properties<</Hidden 5 0 R>>",
                "BT /F 24 Tf 72 700 Td /OC /Hidden BDC (SECRETLAYER) Tj EMC (Visible) Tj ET");
        pdf.add("<</Type/OCG/Name(Hidden)>>");
        pdf.add("[5 0 R 6 0 R]");
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/OCProperties<</OCGs[5 0 R]/D<</ON[5 0 R]/Order 6 0 R>>>>>>");
        Path output = dir.resolve("cyclic-order-2b.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "cyclicorder", pdf), output,
                PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(output, PdfALevel.A2B);
        try (PDDocument d = Loader.loadPDF(output.toFile())) {
            String order = groupNames(defaultConfig(d).getDictionaryObject(COSName.getPDFName("Order")));
            assertTrue(order.contains("Hidden"), order);
        }
    }

    @Test
    void aGroupTheConfigNamesIsRegistered() throws Exception {
        RawPdf pdf = RawPdf.page("/Font<</F<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>>>/Properties<</Hidden 5 0 R>>",
                "BT /F 24 Tf 72 700 Td /OC /Hidden BDC (SECRETLAYER) Tj EMC (Visible) Tj ET");
        pdf.add("<</Type/OCG/Name(Hidden)>>");
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/OCProperties<</OCGs[]/D<</OFF[5 0 R]/Order[5 0 R]>>>>>>");
        Path output = dir.resolve("unregistered-2b.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "unregistered", pdf), output,
                PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(output, PdfALevel.A2B);
        try (PDDocument d = Loader.loadPDF(output.toFile())) {
            COSDictionary oc = dict(d.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.OCPROPERTIES));
            assertTrue(groupNames(oc.getDictionaryObject(COSName.OCGS)).contains("Hidden"), "group registered in /OCGs");
        }
    }

    private static COSDictionary defaultConfig(PDDocument doc) {
        return dict(dict(doc.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.OCPROPERTIES))
                .getDictionaryObject(COSName.D));
    }

    private static COSDictionary dict(COSBase base) {
        COSBase resolved = base instanceof COSObject o ? o.getObject() : base;
        return resolved instanceof COSDictionary d ? d : new COSDictionary();
    }

    private static String groupNames(COSBase value) {
        COSBase resolved = value instanceof COSObject o ? o.getObject() : value;
        if (!(resolved instanceof COSArray array)) {
            return "";
        }
        StringBuilder names = new StringBuilder();
        collectNames(array, names, java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()), 0);
        return names.toString();
    }

    private static void collectNames(COSArray array, StringBuilder names, java.util.Set<COSBase> path, int depth) {
        if (depth > 16 || !path.add(array)) {
            return;
        }
        for (int i = 0; i < array.size(); i++) {
            COSBase entry = array.getObject(i);
            if (entry instanceof COSArray sub) {
                collectNames(sub, names, path, depth + 1);
            } else if (entry instanceof COSDictionary group
                    && group.getDictionaryObject(COSName.NAME) instanceof COSString s) {
                names.append(s.getString()).append(' ');
            }
        }
        path.remove(array);
    }
}
