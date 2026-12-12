package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.junit.jupiter.api.Test;

class StaleAppearanceExtractionTest {

    private static byte[] fixture(boolean needAppearances, boolean withAppearance, boolean password)
            throws IOException {
        try (PDDocument pdf = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(400, 300));
            pdf.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(pdf, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(50, 250);
                content.showText("Body");
                content.endText();
            }
            PDAcroForm form = new PDAcroForm(pdf);
            pdf.getDocumentCatalog().setAcroForm(form);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("Helv"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            form.setDefaultResources(resources);
            form.setDefaultAppearance("/Helv 12 Tf 0 g");
            form.setNeedAppearances(needAppearances);

            PDTextField field = new PDTextField(form);
            field.setPartialName(password ? "secret" : "name");
            field.setDefaultAppearance("/Helv 12 Tf 0 g");
            if (password) {
                field.setPassword(true);
            }
            PDAnnotationWidget widget = new PDAnnotationWidget();
            widget.setRectangle(new PDRectangle(50, 100, 250, 130));
            widget.setPage(page);
            page.getAnnotations().add(widget);
            field.setWidgets(List.of(widget));
            form.getFields().add(field);
            field.setValue(password ? "hunter2" : "CHARLIE DELTA ECHO");

            if (withAppearance) {
                PDAppearanceDictionary appearance = new PDAppearanceDictionary();
                PDAppearanceStream stream = new PDAppearanceStream(pdf);
                stream.setBBox(new PDRectangle(0, 0, 200, 30));
                stream.setResources(resources);
                String drawn = password ? "BULLETS" : "CHAR";
                try (var output = stream.getContentStream().createOutputStream()) {
                    output.write(("BT /Helv 12 Tf 0 g 2 10 Td (" + drawn + ") Tj ET")
                            .getBytes(StandardCharsets.US_ASCII));
                }
                appearance.setNormalAppearance(stream);
                widget.setAppearance(appearance);
            }

            ByteArrayOutputStream output = new ByteArrayOutputStream();
            pdf.save(output);
            return output.toByteArray();
        }
    }

    private static String extracted(byte[] pdfBytes) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            List<PageData> pages = new ArrayList<>();
            new PageReader(document).read(0, 0, false, pages::add);
            PageData page = pages.getFirst();
            return Stream.concat(page.glyphs().stream(), page.hidden().stream())
                    .sorted((a, b) -> Float.compare(a.baseline, b.baseline))
                    .map(g -> g.text)
                    .collect(Collectors.joining());
        }
    }

    @Test
    void staleAppearanceIsRegeneratedForExtractionWhenNeedAppearances() throws IOException {
        String text = extracted(fixture(true, true, false));
        assertTrue(text.contains("CHARLIE"), text);
        assertTrue(text.contains("DELTA"), text);
    }

    @Test
    void storedAppearanceIsKeptForExtractionWithoutNeedAppearances() throws IOException {
        String text = extracted(fixture(false, true, false));
        assertTrue(text.contains("CHAR"), text);
        assertFalse(text.contains("DELTA"), text);
    }

    @Test
    void missingAppearanceIsGeneratedForExtractionWhenNeedAppearances() throws IOException {
        String text = extracted(fixture(true, false, false));
        assertTrue(text.contains("CHARLIE"), text);
        assertTrue(text.contains("DELTA"), text);
    }

    @Test
    void passwordValueIsNeverRegeneratedIntoExtraction() throws IOException {
        String text = extracted(fixture(true, true, true));
        assertFalse(text.contains("hunter2"), text);
    }
}
