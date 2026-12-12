package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationSquare;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationText;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Measured fidelity of the lossless rewrite: text recall 1.0, identical rendering, and survival of links. */
class FidelityTest {

    @TempDir
    Path dir;

    private static final PdfOptimizer.Options REWRITE = PdfOptimizer.Options.defaults().alwaysRewrite(true);

    @Test
    void extGStateFontDictionaryStaysIndirect() throws Exception {
        Path in = extGStateFont("ref");
        Path out = dir.resolve("extgs-ref-out.pdf");
        PdfOptimizer.Result r = PdfOptimizer.optimize(in, out, REWRITE);
        assertTrue(r.rewritten());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSDictionary res = d.getPage(0).getResources().getCOSObject();
            COSDictionary gs = res.getCOSDictionary(COSName.EXT_G_STATE).getCOSDictionary(COSName.getPDFName("GS1"));
            COSArray font = gs.getCOSArray(COSName.FONT);
            assertNotNull(font);
            assertTrue(font.get(0) instanceof COSObject,
                    "the ExtGState font dictionary must stay indirect, was " + font.get(0));
            assertTrue(res.getCOSDictionary(COSName.FONT).containsKey("F2"),
                    "the font selected by the ExtGState must not be cleaned away");
            assertEquals("ExtStateFontText", new PDFTextStripper().getText(d).strip());
        }
        Pages.assertSameRendering(in, out);
    }

    @Test
    void extGStateFontByNameKeepsTheNamedFont() throws Exception {
        Path in = extGStateFont("name");
        Path out = dir.resolve("extgs-name-out.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSDictionary fonts = d.getPage(0).getResources().getCOSObject().getCOSDictionary(COSName.FONT);
            assertNotNull(fonts);
            assertTrue(fonts.containsKey("F2"), "the /F2 font named by the ExtGState was dropped: " + fonts);
        }
    }

    private Path extGStateFont(String form) throws Exception {
        RawPdf r = new RawPdf();
        r.add("<</Type/Catalog/Pages 2 0 R>>");
        r.add("<</Type/Pages/Kids[3 0 R]/Count 1>>");
        r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 200]/Resources 5 0 R/Contents 4 0 R>>");
        r.add(RawPdf.stream("", "/GS1 gs BT 20 100 Td (ExtStateFontText) Tj ET"));
        String fontEntry = form.equals("name") ? "/F2" : "7 0 R";
        r.add("<</Font<</F1<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>"
                + "/F2<</Type/Font/Subtype/Type1/BaseFont/Courier/Encoding/WinAnsiEncoding>>>>"
                + "/ExtGState<</GS1<</Type/ExtGState/Font[" + fontEntry + " 14]>>>>>>");
        r.add("<</Unused 1>>");
        r.add("<</Type/Font/Subtype/Type1/BaseFont/Courier/Encoding/WinAnsiEncoding>>");
        return r.write(dir, "extgs-" + form);
    }

    @Test
    void inlinePropertyDictKeepsItsOcEntry() throws Exception {
        RawPdf r = new RawPdf();
        r.add("<</Type/Catalog/Pages 2 0 R/OCProperties<</OCGs[5 0 R 6 0 R]/D<</Order[5 0 R 6 0 R]/OFF[6 0 R]>>>>>>");
        r.add("<</Type/Pages/Kids[3 0 R]/Count 1>>");
        r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 200]/Resources<</Font<</F1<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>>>"
                + "/Properties<</ocOn 5 0 R/ocOff 6 0 R>>>>/Contents 4 0 R>>");
        // /OC is not the last name before BDC: the property is carried by the inline dict
        r.add(RawPdf.stream("", "/Span<</OC/ocOff/Lang(en)>>BDC 1 0 0 rg 100 100 80 60 re f EMC"
                + " /OC/ocOn BDC 0 1 0 rg 200 100 60 60 re f EMC"
                + " BT /F1 12 Tf 20 170 Td (InlineOCBody) Tj ET"));
        r.add("<</Type/OCG/Name(VisibleLayer)>>");
        r.add("<</Type/OCG/Name(HiddenLayer)>>");
        Path in = r.write(dir, "inline-oc");
        Path out = dir.resolve("inline-oc-out.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSDictionary props = d.getPage(0).getResources().getCOSObject().getCOSDictionary(COSName.PROPERTIES);
            assertNotNull(props);
            assertTrue(props.containsKey("ocOff"), "the inline-dict OC property was dropped: " + props.keySet());
            assertTrue(props.containsKey("ocOn"));
        }
        Pages.assertSameRendering(in, out);
    }

    @Test
    void signedDocumentsAreLeftByteIdentical() throws Exception {
        for (String[] sig : new String[][] {
                {"sig", "<</Type/Sig/Filter/Adobe.PPKLite/SubFilter/adbe.pkcs7.detached"
                        + "/ByteRange[0 100 200 300]/Contents<00112233aabbccdd>/Name(Signer One)>>"},
                {"ts", "<</Type/DocTimeStamp/Filter/Adobe.PPKLite/SubFilter/ETSI.RFC3161"
                        + "/ByteRange[0 100 200 300]/Contents<deadbeef>>"}}) {
            RawPdf r = new RawPdf();
            r.add("<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[5 0 R]/SigFlags 3>>>>");
            r.add("<</Type/Pages/Kids[3 0 R]/Count 1>>");
            r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 200]/Resources<</Font<</F1<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>>>>>"
                    + "/Contents 4 0 R/Annots[5 0 R]>>");
            r.add(RawPdf.stream("", "BT /F1 12 Tf 20 100 Td (SignedBody) Tj ET"));
            r.add("<</Type/Annot/Subtype/Widget/FT/Sig/T(SigField)/V 6 0 R/Rect[20 120 220 145]>>");
            r.add(sig[1]);
            Path in = r.write(dir, sig[0]);
            Path out = dir.resolve(sig[0] + "-out.pdf");
            PdfOptimizer.Result result = PdfOptimizer.optimize(in, out, REWRITE);
            assertFalse(result.rewritten(), sig[0]);
            assertTrue(result.warnings().stream().anyMatch(w -> w.contains("signed")), result.warnings().toString());
            assertArrayEquals(Files.readAllBytes(in), Files.readAllBytes(out), sig[0] + " must be left unchanged");
        }
    }

    @Test
    void richDocumentKeepsTextLinksFormsOutlineAndMetadata() throws Exception {
        Path in = richInput();
        for (PdfOptimizer.Effort effort : PdfOptimizer.Effort.values()) {
            Path out = dir.resolve("rich-" + effort + ".pdf");
            PdfOptimizer.optimize(in, out, REWRITE.effort(effort));
            assertEquals(textOf(in), textOf(out), effort + " text recall");
            Pages.assertSameRendering(in, out);
            assertRichSurvival(out, effort.name());
        }
    }

    private void assertRichSurvival(Path pdf, String label) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            assertEquals(2, d.getNumberOfPages(), label);
            COSDictionary page1 = d.getPage(0).getCOSObject();
            COSArray annots = page1.getCOSArray(COSName.ANNOTS);
            assertEquals(6, annots.size(), label + " annots: " + annots);
            List<COSDictionary> links = new ArrayList<>();
            List<COSDictionary> resolved = new ArrayList<>();
            for (COSBase a : annots) {
                COSDictionary dict = (COSDictionary) (a instanceof COSObject o ? o.getObject() : a);
                resolved.add(dict);
                if (COSName.LINK.equals(dict.getCOSName(COSName.SUBTYPE))) {
                    links.add(dict);
                }
            }
            assertEquals(3, links.size(), label);
            COSDictionary uri = (COSDictionary) links.get(0).getDictionaryObject(COSName.A);
            assertEquals("https://example.org/fidelity?a=1&b=2", uri.getString(COSName.URI), label);
            COSDictionary goTo = (COSDictionary) links.get(1).getDictionaryObject(COSName.A);
            assertEquals("GoTo", goTo.getCOSName(COSName.S).getName(), label);
            assertEquals("chap2", goTo.getString(COSName.D), label);
            COSArray dest = links.get(2).getCOSArray(COSName.DEST);
            assertNotNull(dest, label);
            assertEquals(1, pageIndex(d, dest.get(0)), label + " explicit dest page");
            // text + square annots keep their contents
            assertEquals("A sticky note content", resolved.get(3).getString(COSName.CONTENTS));
            assertEquals("Square note", resolved.get(4).getString(COSName.CONTENTS));
            // form field + value + DA survive
            PDAcroForm form = d.getDocumentCatalog().getAcroForm();
            assertEquals("hello field value", form.getField("field1").getValueAsString(), label);
            assertEquals("/Helv 12 Tf 0 g", form.getField("field1").getCOSObject().getString(COSName.DA), label);
            // outline titles and destinations survive, in order, including the child
            List<String> titles = new ArrayList<>();
            collectOutline(d.getDocumentCatalog().getDocumentOutline().getFirstChild(), titles, d);
            assertEquals(List.of("Chapter One", "Chapter Two", "Section 2.1 deep"), titles, label);
            // named destination survives and still points at page 2
            COSDictionary dests = d.getDocumentCatalog().getCOSObject().getCOSDictionary(COSName.DESTS);
            assertNotNull(dests, label);
            assertEquals(1, pageIndex(d, ((COSArray) dests.getItem(COSName.getPDFName("chap2"))).get(0)), label);
            assertEquals(COSName.getPDFName("UseOutlines"),
                    d.getDocumentCatalog().getCOSObject().getCOSName(COSName.getPDFName("PageMode")), label);
            // Info dictionary and XMP survive
            var info = d.getDocumentInformation();
            assertEquals("Fidelity Title é", info.getTitle(), label);
            assertEquals("Jane Doe", info.getAuthor(), label);
            assertEquals("alpha beta", info.getKeywords(), label);
            COSStream md = (COSStream) d.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.METADATA);
            try (var stream = md.createInputStream()) {
                String xmp = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                assertTrue(xmp.contains("My XMP Title"), label + " XMP title");
                assertTrue(xmp.contains("Jane Doe"), label + " XMP creator");
            }
        }
    }

    private static void collectOutline(PDOutlineItem item, List<String> titles, PDDocument doc) throws Exception {
        while (item != null) {
            titles.add(item.getTitle());
            assertNotNull(item.getDestination(), item.getTitle());
            assertEquals(item.getTitle().contains("Two") || item.getTitle().contains("2.1") ? 1 : 0,
                    doc.getPages().indexOf(item.findDestinationPage(doc)), item.getTitle());
            collectOutline(item.getFirstChild(), titles, doc);
            item = item.getNextSibling();
        }
    }

    private static int pageIndex(PDDocument doc, COSBase pageRef) throws Exception {
        COSBase page = pageRef instanceof COSObject o ? o.getObject() : pageRef;
        for (int i = 0; i < doc.getNumberOfPages(); i++) {
            if (doc.getPage(i).getCOSObject() == page) {
                return i;
            }
        }
        return -1;
    }

    private static String textOf(Path pdf) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            return new PDFTextStripper().getText(d);
        }
    }

    private Path richInput() throws Exception {
        Path in = dir.resolve("rich.pdf");
        PDType1Font helv = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        PDType1Font cour = new PDType1Font(Standard14Fonts.FontName.COURIER);
        try (PDDocument d = new PDDocument()) {
            d.getDocumentInformation().setTitle("Fidelity Title é");
            d.getDocumentInformation().setAuthor("Jane Doe");
            d.getDocumentInformation().setKeywords("alpha beta");
            PDPage p1 = new PDPage(PDRectangle.A4);
            d.addPage(p1);
            PDPage p2 = new PDPage(PDRectangle.A4);
            d.addPage(p2);
            try (PDPageContentStream cs = new PDPageContentStream(d, p1)) {
                cs.beginText();
                cs.setFont(helv, 16);
                cs.newLineAtOffset(50, 750);
                cs.showText("Page one alpha text");
                cs.endText();
                cs.setNonStrokingColor(1, 0, 0);
                cs.addRect(50, 600, 100, 50);
                cs.fill();
            }
            try (PDPageContentStream cs = new PDPageContentStream(d, p2)) {
                cs.beginText();
                cs.setFont(cour, 14);
                cs.newLineAtOffset(50, 750);
                cs.showText("Page two beta text 12345");
                cs.endText();
            }
            PDAnnotationLink uri = new PDAnnotationLink();
            uri.setRectangle(new PDRectangle(50, 700, 150, 720));
            PDActionURI action = new PDActionURI();
            action.setURI("https://example.org/fidelity?a=1&b=2");
            uri.setAction(action);
            p1.getAnnotations().add(uri);
            PDAnnotationLink named = new PDAnnotationLink();
            named.setRectangle(new PDRectangle(50, 650, 150, 670));
            COSDictionary goTo = new COSDictionary();
            goTo.setItem(COSName.S, COSName.getPDFName("GoTo"));
            goTo.setItem(COSName.D, new COSString("chap2"));
            named.getCOSObject().setItem(COSName.A, goTo);
            p1.getAnnotations().add(named);
            PDAnnotationLink explicit = new PDAnnotationLink();
            explicit.setRectangle(new PDRectangle(50, 620, 150, 640));
            COSArray dest = new COSArray();
            dest.add(p2.getCOSObject());
            dest.add(COSName.getPDFName("Fit"));
            explicit.getCOSObject().setItem(COSName.DEST, dest);
            p1.getAnnotations().add(explicit);
            PDAnnotationText note = new PDAnnotationText();
            note.setRectangle(new PDRectangle(400, 700, 420, 720));
            note.setContents("A sticky note content");
            note.getCOSObject().setItem(COSName.T, new COSString("NoteTitle"));
            p1.getAnnotations().add(note);
            PDAnnotationSquare square = new PDAnnotationSquare();
            square.setRectangle(new PDRectangle(300, 600, 360, 650));
            square.setContents("Square note");
            p1.getAnnotations().add(square);
            PDAcroForm form = new PDAcroForm(d);
            d.getDocumentCatalog().setAcroForm(form);
            PDResources dr = new PDResources();
            dr.put(COSName.getPDFName("Helv"), helv);
            form.setDefaultResources(dr);
            PDTextField field = new PDTextField(form);
            field.setPartialName("field1");
            field.setDefaultAppearance("/Helv 12 Tf 0 g");
            field.setValue("hello field value");
            PDAnnotationWidget widget = field.getWidgets().get(0);
            widget.setRectangle(new PDRectangle(50, 500, 250, 525));
            p1.getAnnotations().add(widget);
            form.getFields().add(field);
            PDDocumentOutline outline = new PDDocumentOutline();
            d.getDocumentCatalog().setDocumentOutline(outline);
            PDOutlineItem ch1 = new PDOutlineItem();
            ch1.setTitle("Chapter One");
            ch1.setDestination(p1);
            outline.addLast(ch1);
            PDOutlineItem ch2 = new PDOutlineItem();
            ch2.setTitle("Chapter Two");
            ch2.setDestination(p2);
            outline.addLast(ch2);
            PDOutlineItem ch21 = new PDOutlineItem();
            ch21.setTitle("Section 2.1 deep");
            ch21.setDestination(p2);
            ch2.addLast(ch21);
            COSDictionary dests = new COSDictionary();
            COSArray namedDest = new COSArray();
            namedDest.add(p2.getCOSObject());
            namedDest.add(COSName.getPDFName("Fit"));
            dests.setItem(COSName.getPDFName("chap2"), namedDest);
            d.getDocumentCatalog().getCOSObject().setItem(COSName.DESTS, dests);
            d.getDocumentCatalog().getCOSObject().setItem(COSName.getPDFName("PageMode"),
                    COSName.getPDFName("UseOutlines"));
            String xmp = "<?xpacket begin='\\ufeff' id='W5M0MpCehiHzreSzNTczkc9d'?>"
                    + "<x:xmpmeta xmlns:x='adobe:ns:meta/'><rdf:RDF xmlns:rdf='http://www.w3.org/1999/02/22-rdf-syntax-ns#'>"
                    + "<rdf:Description rdf:about='' xmlns:dc='http://purl.org/dc/elements/1.1/'>"
                    + "<dc:title><rdf:Alt><rdf:li xml:lang='x-default'>My XMP Title</rdf:li></rdf:Alt></dc:title>"
                    + "<dc:creator><rdf:Seq><rdf:li>Jane Doe</rdf:li></rdf:Seq></dc:creator>"
                    + "</rdf:Description></rdf:RDF></x:xmpmeta><?xpacket end='w'?>";
            org.apache.pdfbox.pdmodel.common.PDMetadata md = new org.apache.pdfbox.pdmodel.common.PDMetadata(d);
            try (OutputStream os = md.createOutputStream()) {
                os.write(xmp.getBytes(StandardCharsets.UTF_8));
            }
            d.getDocumentCatalog().setMetadata(md);
            d.save(in.toFile());
        }
        return in;
    }
}
