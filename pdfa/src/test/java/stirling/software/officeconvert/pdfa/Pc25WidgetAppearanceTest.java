package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Generated button appearances must honour the widget's own look: the per-kid export value in
 * {@code /Opt} (radio buttons without appearances or {@code /AS} are not all selected), the
 * {@code /MK} border/background colours and caption mark with the {@code /DA} colour, and a push
 * button without an appearance must still be drawn (its background, border and caption).
 */
class Pc25WidgetAppearanceTest {

    @TempDir
    Path dir;

    private static final COSName H = COSName.getPDFName("H");

    private static String catalog(String fields) {
        return "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[" + fields + "]>>>>";
    }

    private static String page(String annots) {
        return "<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Resources<<>>/Contents 4 0 R/Annots[" + annots
                + "]>>";
    }

    private record Converted(List<COSDictionary> widgets, BufferedImage image) {}

    private Converted convert(RawPdf pdf, String name) throws Exception {
        Path output = dir.resolve(name + ".pdf");
        PdfToPdfA.convert(Hostile.write(dir, name, pdf), output, PdfToPdfA.Options.defaults());
        List<COSDictionary> widgets = new ArrayList<>();
        BufferedImage image;
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            for (var a : doc.getPage(0).getAnnotations()) {
                widgets.add(a.getCOSObject());
            }
            image = new PDFRenderer(doc).renderImage(0);
        }
        return new Converted(widgets, image);
    }

    private static COSDictionary normal(COSDictionary widget) {
        COSDictionary ap = ContentGraph.dict(widget.getDictionaryObject(COSName.AP));
        return ap == null ? null : ContentGraph.dict(ap.getDictionaryObject(COSName.N));
    }

    // channel: 0 red-ish, 1 blue-ish, 2 yellow-ish, 3 grey, 4 any ink; rect in PDF points (200pt page)
    private static int count(BufferedImage image, int x0, int y0, int x1, int y1, int channel) {
        int top = image.getHeight() - y1;
        int bottom = image.getHeight() - y0;
        int n = 0;
        for (int y = Math.max(0, top); y < Math.min(image.getHeight(), bottom); y++) {
            for (int x = Math.max(0, x0); x < Math.min(image.getWidth(), x1); x++) {
                int rgb = image.getRGB(x, y);
                int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
                boolean hit = switch (channel) {
                    case 0 -> r > 150 && g < 110 && b < 110;
                    case 1 -> b > 120 && r < 130 && g < 130;
                    case 2 -> r > 180 && g > 180 && b < 110;
                    case 3 -> Math.abs(r - g) < 25 && Math.abs(g - b) < 25 && r > 90 && r < 230;
                    default -> (rgb & 0xFFFFFF) != 0xFFFFFF;
                };
                if (hit) {
                    n++;
                }
            }
        }
        return n;
    }

    @Test
    void radioKidsWithoutAppearancesUseTheirOptExportValues() throws Exception {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add("<</FT/Btn/Ff 32768/T(choice)/V/B/Opt[(A)(B)]/Kids[6 0 R 7 0 R]>>");
        pdf.add("<</Type/Annot/Subtype/Widget/Parent 5 0 R/Rect[20 60 40 80]/F 4>>");
        pdf.add("<</Type/Annot/Subtype/Widget/Parent 5 0 R/Rect[60 60 80 80]/F 4>>");
        pdf.set(1, catalog("5 0 R"));
        pdf.set(3, page("6 0 R 7 0 R"));
        Converted converted = convert(pdf, "radio-opt");
        var kidA = converted.widgets().get(0);
        var kidB = converted.widgets().get(1);
        assertEquals("Off", kidA.getNameAsString(COSName.AS), "kid A is not the /V/B button");
        assertEquals("B", kidB.getNameAsString(COSName.AS), "kid B is the /V/B button");
        assertNotNull(normal(kidA).getDictionaryObject(COSName.getPDFName("A")), "kid A states name its export");
        assertNotNull(normal(kidB).getDictionaryObject(COSName.getPDFName("B")), "kid B states name its export");
        assertTrue(count(converted.image(), 60, 60, 80, 80, 4) > count(converted.image(), 20, 60, 40, 80, 4),
                "only kid B draws a filled centre");
    }

    @Test
    void generatedCheckboxHonoursMkColoursCaptionAndDaColour() throws Exception {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add("<</Type/Annot/Subtype/Widget/FT/Btn/T(c)/V/Yes/AS/Yes/Rect[20 20 60 60]/F 4"
                + "/DA(/ZaDb 24 Tf 0 0 1 rg)/MK<</BC[1 0 0]/BG[1 1 0]/CA(8)>>/BS<</W 3/S/S>>>>");
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[5 0 R]/DA(/ZaDb 24 Tf 0 0 1 rg)"
                + "/DR<</Font<</ZaDb<</Type/Font/Subtype/Type1/BaseFont/ZapfDingbats>>>>>>>>>>");
        pdf.set(3, page("5 0 R"));
        Converted converted = convert(pdf, "checkbox-mk");
        var image = converted.image();
        assertTrue(count(image, 20, 20, 60, 60, 0) > 50,
                "the /MK /BC border is red, red px=" + count(image, 20, 20, 60, 60, 0));
        assertTrue(count(image, 20, 20, 60, 60, 2) > 200,
                "the /MK /BG background is yellow, yellow px=" + count(image, 20, 20, 60, 60, 2));
        assertTrue(count(image, 20, 20, 60, 60, 1) > 20,
                "the cross mark uses the /DA colour blue, blue px=" + count(image, 20, 20, 60, 60, 1));
    }

    @Test
    void pushButtonWithoutAppearanceIsDrawnFromMkAndDa() throws Exception {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add("<</Type/Annot/Subtype/Widget/FT/Btn/T(p)/Ff 65536/Rect[20 20 140 50]/F 4"
                + "/DA(/Helv 12 Tf 0 g)/MK<</CA(Press me)/BG[0.8 0.8 0.8]/BC[0 0 0]>>/BS<</W 2/S/B>>>>");
        pdf.set(1, catalog("5 0 R"));
        pdf.set(3, page("5 0 R"));
        Converted converted = convert(pdf, "pushbutton");
        var image = converted.image();
        assertTrue(count(image, 20, 20, 140, 50, 3) > 300,
                "the /MK /BG face is grey, grey px=" + count(image, 20, 20, 140, 50, 3));
        assertTrue(count(image, 20, 20, 140, 50, 4) > 900,
                "border and caption are drawn, ink px=" + count(image, 20, 20, 140, 50, 4));
    }

    @Test
    void sharedOnStateAppearancesAreKeptAsStored() throws Exception {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 20 20]/Resources<<>>", "2 2 16 16 re f"));
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 20 20]/Resources<<>>", ""));
        pdf.add("<</FT/Btn/Ff 32768/T(choice)/V/Yes/Kids[8 0 R 9 0 R]>>");
        pdf.add("<</Type/Annot/Subtype/Widget/Parent 7 0 R/AS/Yes/Rect[20 60 40 80]/F 4"
                + "/AP<</N<</Yes 5 0 R/Off 6 0 R>>>>>>");
        pdf.add("<</Type/Annot/Subtype/Widget/Parent 7 0 R/AS/Off/Rect[60 60 80 80]/F 4"
                + "/AP<</N<</Yes 5 0 R/Off 6 0 R>>>>>>");
        pdf.set(1, catalog("7 0 R"));
        pdf.set(3, page("8 0 R 9 0 R"));
        Converted converted = convert(pdf, "shared-on");
        assertEquals("Yes", converted.widgets().get(0).getNameAsString(COSName.AS));
        assertEquals("Off", converted.widgets().get(1).getNameAsString(COSName.AS),
                "stored /AS distinguishes buttons sharing an on state");
    }

    private static String streamText(COSStream stream) throws Exception {
        return stream == null ? "" : new String(Decoded.bytes(stream, 16384, "probe"), StandardCharsets.ISO_8859_1);
    }

    @Test
    void txStaleAppearanceRegeneratedWhenNeedAppearances() throws Exception {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add(RawPdf.stream(
                "/Type/XObject/Subtype/Form/BBox[0 0 160 30]/Resources<</Font<</Helv 6 0 R>>>>",
                "BT /Helv 12 Tf 0 g 2 20 Td (CHAR) Tj ET"));
        pdf.add("<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>");
        pdf.add("<</Type/Annot/Subtype/Widget/FT/Tx/T(name)/V(CHARLIE DELTA ECHO)"
                + "/DA(/Helv 12 Tf 0 g)/Rect[20 20 180 50]/F 4/AP<</N 5 0 R>>>>");
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/PageLabels<</Nums[0<</S/r>>]>>/AcroForm<</Fields[7 0 R]"
                + "/NeedAppearances true"
                + "/DA(/Helv 12 Tf 0 g)/DR<</Font<</Helv 6 0 R>>>>>>>>");
        pdf.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Resources<<>>/Contents 4 0 R/Annots[7 0 R]>>");
        Path output = dir.resolve("tx-need.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "tx-need", pdf), output, PdfToPdfA.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            var widget = doc.getPage(0).getAnnotations().getFirst();
            String drawn = streamText(widget.getNormalAppearanceStream().getCOSObject());
            assertTrue(drawn.contains("CHARLIE"), "NeedAppearances=true: AP must draw /V, drawn=" + drawn);
            COSDictionary labels = (COSDictionary) doc.getDocumentCatalog().getCOSObject()
                    .getDictionaryObject(COSName.PAGE_LABELS);
            assertNotNull(labels, "PageLabels must survive PDF/A conversion");
        }
    }

    @Test
    void txStoredAppearanceKeptWithoutNeedAppearances() throws Exception {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add(RawPdf.stream(
                "/Type/XObject/Subtype/Form/BBox[0 0 160 30]/Resources<</Font<</Helv 6 0 R>>>>",
                "BT /Helv 12 Tf 0 g 2 20 Td (CHAR) Tj ET"));
        pdf.add("<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>");
        pdf.add("<</Type/Annot/Subtype/Widget/FT/Tx/T(name)/V(CHARLIE DELTA ECHO)"
                + "/DA(/Helv 12 Tf 0 g)/Rect[20 20 180 50]/F 4/AP<</N 5 0 R>>>>");
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[7 0 R]"
                + "/DA(/Helv 12 Tf 0 g)/DR<</Font<</Helv 6 0 R>>>>>>>>");
        pdf.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Resources<<>>/Contents 4 0 R/Annots[7 0 R]>>");
        Path output = dir.resolve("tx-stored.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "tx-stored", pdf), output, PdfToPdfA.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            var n = doc.getPage(0).getAnnotations().getFirst().getNormalAppearanceStream();
            assertTrue(streamText(n.getCOSObject()).contains("CHAR"), "stored AP kept");
        }
    }

    @Test
    void customCheckboxArtworkPreservedUnderNeedAppearances() throws Exception {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 20 20]/Resources<</Font<</Helv 7 0 R>>>>",
                "1 0 0 rg 2 2 16 16 re f BT /Helv 8 Tf 0 g 1 5 Td (CUSTOMART) Tj ET"));
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 20 20]/Resources<<>>", "0 0 20 20 re S"));
        pdf.add("<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>");
        pdf.add("<</Type/Annot/Subtype/Widget/FT/Btn/T(agree)/V/Yes/AS/Yes/Rect[20 20 40 40]/F 4"
                + "/DA(/Helv 12 Tf 0 g)/MK<</BC[0 0 1]/BG[1 1 0]/CA(8)>>"
                + "/AP<</N<</Yes 5 0 R/Off 6 0 R>>>>>>");
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[8 0 R]/NeedAppearances true"
                + "/DA(/Helv 12 Tf 0 g)/DR<</Font<</Helv 7 0 R>>>>>>>>>>");
        pdf.set(3, page("8 0 R"));
        Path output = dir.resolve("custom-art.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "custom-art", pdf), output, PdfToPdfA.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            COSDictionary widget = doc.getPage(0).getAnnotations().getFirst().getCOSObject();
            assertEquals("Yes", widget.getNameAsString(COSName.AS));
            COSDictionary states = normal(widget);
            assertNotNull(states, "state dict kept");
            String yes = streamText((COSStream) states.getDictionaryObject(COSName.getPDFName("Yes")));
            assertTrue(yes.contains("CUSTOMART"),
                    "valid custom /AP artwork must be preserved, got: " + yes);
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

    @Test
    void downAndRolloverAppearancesAreDroppedForPdfA() throws Exception {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 20 20]/Resources<<>>", "1 1 18 18 re S"));
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 20 20]/Resources<<>>", "1 1 18 18 re f"));
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 20 20]/Resources<<>>", "5 5 10 10 re f"));
        pdf.add("<</Type/Annot/Subtype/Widget/FT/Btn/T(p)/Ff 65536/H/P/Rect[20 20 40 40]/F 4"
                + "/AP<</N 5 0 R/D 6 0 R/R 7 0 R>>>>>>");
        pdf.set(1, catalog("8 0 R"));
        pdf.set(3, page("8 0 R"));
        Path output = dir.resolve("downroll.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "downroll", pdf), output, PdfToPdfA.Options.defaults());
        VeraPdf.assertCompliant(output, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            var widget = doc.getPage(0).getAnnotations().getFirst().getCOSObject();
            COSDictionary ap = ContentGraph.dict(widget.getDictionaryObject(COSName.AP));
            assertNotNull(ap);
            assertFalse(ap.containsKey(COSName.D), "down appearance is interactive-only");
            assertFalse(ap.containsKey(COSName.R), "rollover appearance is interactive-only");
            assertEquals("P", widget.getNameAsString(H), "the /H highlight mode is carried through");
        }
    }
}
