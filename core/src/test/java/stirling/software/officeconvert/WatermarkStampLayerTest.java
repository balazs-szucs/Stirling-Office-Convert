package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationFreeText;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import org.junit.jupiter.api.Test;

class WatermarkStampLayerTest {

    private static final String BODY = "Body sentence stays";
    private static final String STAMP = "STAMPWORDXYZ";
    private static final String WATERMARK = "WATERWORDXYZ";
    private static final String NOTE = "NOTEWORDXYZ";

    @Test
    void stampAnnotationTextStaysOutOfTheBodyButItsDrawingStays() throws IOException {
        try (PDDocument d = document("Stamp", STAMP)) {
            String text = PdfToText.text(d, PdfToDocx.Options.defaults());
            assertTrue(text.contains(BODY), text);
            assertFalse(text.contains(STAMP), text);
            String xml = docx(d);
            assertTrue(xml.contains(BODY), xml);
            assertFalse(xml.contains(STAMP), xml);
            assertTrue(xml.contains("<w:drawing"), "the stamp lettering is drawn, not written: " + xml);
        }
    }

    @Test
    void watermarkAnnotationTextStaysOutOfTheBody() throws IOException {
        try (PDDocument d = document("Watermark", WATERMARK)) {
            String text = PdfToText.text(d, PdfToDocx.Options.defaults());
            assertTrue(text.contains(BODY), text);
            assertFalse(text.contains(WATERMARK), text);
            String xml = docx(d);
            assertTrue(xml.contains(BODY), xml);
            assertFalse(xml.contains(WATERMARK), xml);
            assertTrue(xml.contains("<w:drawing"), "the watermark lettering is drawn, not written: " + xml);
        }
    }

    @Test
    void freeTextAnnotationKeepsItsText() throws IOException {
        try (PDDocument d = document(null, NOTE)) {
            String text = PdfToText.text(d, PdfToDocx.Options.defaults());
            assertTrue(text.contains(NOTE), text);
            assertTrue(docx(d).contains(NOTE));
        }
    }

    private static String docx(PDDocument d) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfToDocx.convert(d, out, PdfToDocx.Options.defaults());
        try (ZipInputStream zip = new ZipInputStream(new java.io.ByteArrayInputStream(out.toByteArray()))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
            throw new AssertionError("no word/document.xml in DOCX");
        }
    }

    private static PDDocument document(String subtype, String word) throws IOException {
        PDDocument d = new PDDocument();
        PDPage page = new PDPage(PDRectangle.LETTER);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        page.setResources(resources);
        d.addPage(page);
        page.setContents(stream(d,
                "BT /F1 12 Tf 72 700 Td (" + BODY + " in the document body text here.) Tj ET"));
        String appearance = "1 0 0 rg 1 0 0 RG 2 w 5 5 290 70 re S"
                + " BT /F1 28 Tf 1 0 0 1 20 35 Tm (" + word + ") Tj ET";
        PDAppearanceStream look = new PDAppearanceStream(d);
        look.setBBox(new PDRectangle(0, 0, 300, 80));
        look.setResources(resources);
        try (OutputStream o = look.getCOSObject().createOutputStream()) {
            o.write(appearance.getBytes(StandardCharsets.ISO_8859_1));
        }
        PDAppearanceDictionary ap = new PDAppearanceDictionary();
        ap.setNormalAppearance(look);
        COSArray annots = new COSArray();
        if (subtype == null) {
            PDAnnotationFreeText note = new PDAnnotationFreeText();
            note.setRectangle(new PDRectangle(150, 300, 450, 380));
            note.setAppearance(ap);
            annots.add(note.getCOSObject());
        } else {
            COSDictionary annot = new COSDictionary();
            annot.setItem(COSName.SUBTYPE, COSName.getPDFName(subtype));
            annot.setItem(COSName.RECT, new COSArray(java.util.List.of(COSInteger.get(150), COSInteger.get(300),
                    COSInteger.get(450), COSInteger.get(380))));
            annot.setItem(COSName.AP, ap.getCOSObject());
            annots.add(annot);
        }
        page.getCOSObject().setItem(COSName.ANNOTS, annots);
        return d;
    }

    private static PDStream stream(PDDocument document, String content) throws IOException {
        PDStream stream = new PDStream(document);
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.ISO_8859_1));
        }
        return stream;
    }
}
