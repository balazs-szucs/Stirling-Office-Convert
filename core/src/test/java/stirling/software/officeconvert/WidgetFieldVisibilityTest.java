package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationFreeText;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import org.junit.jupiter.api.Test;

// MuPDF pdf_is_annot_visible: a Widget is shown only when both /FT and /T resolve,
// directly or through the /Parent field chain.
class WidgetFieldVisibilityTest {

    @Test
    void widgetWithoutFieldTypeAndNameStaysOutButCompleteFieldsStayIn() throws IOException {
        try (PDDocument document = document()) {
            String text = PdfToText.text(document, PdfToDocx.Options.defaults());
            assertTrue(text.contains("BEFORE"), text);
            assertTrue(text.contains("ANNOTONE"), text);
            assertTrue(text.contains("OPTIONFIELD"), text);
            assertTrue(text.contains("PARENTFIELD"), text);
            assertFalse(text.contains("WIDGETTXT"), text);
            assertFalse(text.contains("FTONLYTXT"), text);
            assertFalse(text.contains("TONLYTXT"), text);
        }
    }

    private static PDDocument document() throws IOException {
        PDDocument document = new PDDocument();
        PDPage page = new PDPage(PDRectangle.LETTER);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        page.setResources(resources);
        document.addPage(page);
        page.setContents(stream(document, "BT /F1 24 Tf 72 700 Td (BEFORE) Tj ET"));
        COSArray annots = new COSArray();
        // Plain text annotation: no field keys needed.
        annots.add(note(document, resources, "ANNOTONE", 640));
        // Widget with neither /FT nor /T anywhere: hidden, its appearance must not leak.
        annots.add(widget(document, resources, "WIDGETTXT", 600, null, null, null));
        // Widget carrying both keys itself.
        annots.add(widget(document, resources, "OPTIONFIELD", 560, COSName.TX, "option", null));
        // Widget whose parent field carries both keys.
        annots.add(widget(document, resources, "PARENTFIELD", 520, null, null, "parentfield"));
        // Only one of the two keys is not enough.
        annots.add(widget(document, resources, "FTONLYTXT", 480, COSName.TX, null, null));
        annots.add(widget(document, resources, "TONLYTXT", 440, null, "onlyname", null));
        page.getCOSObject().setItem(COSName.ANNOTS, annots);
        return document;
    }

    private static PDAnnotationFreeText note(PDDocument document, PDResources resources, String text, float y)
            throws IOException {
        PDAnnotationFreeText note = new PDAnnotationFreeText();
        note.setRectangle(new PDRectangle(72, y, 300, 30));
        PDAppearanceStream appearance = new PDAppearanceStream(stream(document,
                "BT /F1 12 Tf 0 g 4 10 Td (" + text + ") Tj ET").getCOSObject());
        appearance.setBBox(new PDRectangle(300, 30));
        appearance.setResources(resources);
        PDAppearanceDictionary ap = new PDAppearanceDictionary();
        ap.setNormalAppearance(appearance);
        note.setAppearance(ap);
        return note;
    }

    private static PDAnnotationWidget widget(PDDocument document, PDResources resources, String text, float y,
            COSName type, String name, String parentName) throws IOException {
        PDAnnotationWidget widget = new PDAnnotationWidget();
        if (type != null) {
            widget.getCOSObject().setItem(COSName.FT, type);
        }
        if (name != null) {
            widget.getCOSObject().setString(COSName.T, name);
        }
        if (parentName != null) {
            COSDictionary parent = new COSDictionary();
            parent.setItem(COSName.FT, COSName.TX);
            parent.setString(COSName.T, parentName);
            COSArray kids = new COSArray();
            kids.add(widget);
            parent.setItem(COSName.KIDS, kids);
            widget.getCOSObject().setItem(COSName.PARENT, parent);
        }
        widget.setRectangle(new PDRectangle(72, y, 300, 30));
        PDAppearanceStream appearance = new PDAppearanceStream(stream(document,
                "BT /F1 12 Tf 0 g 4 10 Td (" + text + ") Tj ET").getCOSObject());
        appearance.setBBox(new PDRectangle(300, 30));
        appearance.setResources(resources);
        PDAppearanceDictionary ap = new PDAppearanceDictionary();
        ap.setNormalAppearance(appearance);
        widget.setAppearance(ap);
        return widget;
    }

    private static PDStream stream(PDDocument document, String content) throws IOException {
        PDStream stream = new PDStream(document);
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        return stream;
    }
}
