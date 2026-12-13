package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.optionalcontent.PDOptionalContentGroup;
import org.apache.pdfbox.pdmodel.graphics.optionalcontent.PDOptionalContentProperties;
import org.junit.jupiter.api.Test;

/**
 * OCG usage categories beyond the view state: a group marked off for print
 * ({@code /Usage/Print/PrintState}) or for export ({@code /Usage/Export/ExportState})
 * stays out of converted output, while {@code /Usage/Editable} (an editing hint, not
 * a visibility state) and {@code /Usage/Zoom} ranges (magnification conditions, which
 * text extraction and vector output do not have) do not hide content there.
 */
class OcgUsageTest {

    static final String[] KEYS = {"L0", "L1", "L2", "L3", "L4", "L5", "L6"};
    static final String[] MARKS = {"ALWAYSMARK", "PRINTMARK", "EXPORTMARK", "ZOOMMINMARK",
            "ZOOMMAXMARK", "VIEWOFFMARK", "EDITOFFMARK"};

    @Test
    void trioExtractsExactlyTheExpectedText() throws IOException {
        Path pdf = resource("/synth/ocg-usage/input.pdf");
        String expected = Files.readString(resource("/synth/ocg-usage/output.txt"), StandardCharsets.UTF_8);
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            assertEquals(normalise(expected), normalise(text(doc)));
            String docx = words(docx(doc));
            assertTrue(docx.contains("ALWAYSMARK"), docx);
            assertTrue(docx.contains("EDITOFFMARK"), docx);
            assertFalse(docx.contains("PRINTMARK"), docx);
            assertFalse(docx.contains("EXPORTMARK"), docx);
            assertFalse(docx.contains("VIEWOFFMARK"), docx);
        }
    }

    @Test
    void printAndExportOffGroupsStayOutOfTextAndSvg() throws IOException {
        try (PDDocument doc = usageDoc(true)) {
            String text = text(doc);
            assertTrue(text.contains("ALWAYSMARK"), text);
            assertTrue(text.contains("EDITOFFMARK"), "editable-off is not hidden: " + text);
            assertTrue(text.contains("ZOOMMINMARK"), "extraction has no magnification: " + text);
            assertTrue(text.contains("ZOOMMAXMARK"), "extraction has no magnification: " + text);
            assertFalse(text.contains("PRINTMARK"), text);
            assertFalse(text.contains("EXPORTMARK"), text);
            assertFalse(text.contains("VIEWOFFMARK"), text);

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
            String svg = out.toString(StandardCharsets.UTF_8);
            assertTrue(svg.contains("ALWAYSMARK"), svg);
            assertFalse(svg.contains("PRINTMARK"), svg);
            assertFalse(svg.contains("EXPORTMARK"), svg);
            assertFalse(svg.contains("VIEWOFFMARK"), svg);
        }
    }

    @Test
    void printAndExportOffApplyWithoutAutoStateEntries() throws IOException {
        // The usage states themselves decide; a configuration without /AS Print or
        // /AS Export entries still honours them. The view state keeps the rule
        // (it needs a /AS View entry), so VIEWOFFMARK is read here.
        try (PDDocument doc = usageDoc(false)) {
            String text = text(doc);
            assertTrue(text.contains("ALWAYSMARK"), text);
            assertFalse(text.contains("PRINTMARK"), text);
            assertFalse(text.contains("EXPORTMARK"), text);
            assertTrue(text.contains("VIEWOFFMARK"), text);
        }
    }

    @Test
    void aVisibilityExpressionOverAPrintOffGroupDecides() throws IOException {
        try (PDDocument doc = usageDoc(false)) {
            COSArray not = new COSArray();
            not.add(COSName.getPDFName("Not"));
            not.add(group(doc, "L1"));
            COSDictionary ocmd = new COSDictionary();
            ocmd.setItem(COSName.TYPE, COSName.getPDFName("OCMD"));
            ocmd.setItem(COSName.getPDFName("VE"), not);
            properties(doc).setItem(COSName.getPDFName("M1"), ocmd);
            doc.getPage(0).setContents(stream(doc,
                    "/OC /M1 BDC BT /F1 12 Tf 72 650 Td (VEKEPTMARK) Tj ET EMC"));
            String text = text(doc);
            assertTrue(text.contains("VEKEPTMARK"), "Not of a print-off group is kept: " + text);
            assertFalse(text.contains("PRINTMARK"), text);
        }
    }

    static PDDocument usageDoc(boolean withAs) throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(PDRectangle.LETTER);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        page.setResources(resources);
        doc.addPage(page);
        PDOptionalContentProperties layers = new PDOptionalContentProperties();
        COSDictionary named = new COSDictionary();
        resources.getCOSObject().setItem(COSName.PROPERTIES, named);
        // view, print, export states per group, plus zoom/editable extras
        String[][] states = {
            {"ON", "ON", "ON", null},
            {"ON", "OFF", "ON", null},
            {"ON", "ON", "OFF", null},
            {"ON", "ON", "ON", "min2"},
            {"ON", "ON", "ON", "max05"},
            {"OFF", "ON", "ON", null},
            {"ON", "ON", "ON", "edit"},
        };
        PDOptionalContentGroup[] groups = new PDOptionalContentGroup[KEYS.length];
        for (int i = 0; i < KEYS.length; i++) {
            PDOptionalContentGroup group = new PDOptionalContentGroup("G" + i);
            groups[i] = group;
            layers.addGroup(group);
            layers.setGroupEnabled(group, true);
            named.setItem(COSName.getPDFName(KEYS[i]), group);
            COSDictionary usage = new COSDictionary();
            usage.setItem(COSName.getPDFName("View"), state("ViewState", states[i][0]));
            usage.setItem(COSName.getPDFName("Print"), state("PrintState", states[i][1]));
            usage.setItem(COSName.getPDFName("Export"), state("ExportState", states[i][2]));
            if ("min2".equals(states[i][3])) {
                COSDictionary zoom = new COSDictionary();
                zoom.setItem(COSName.getPDFName("min"), new COSFloat(2.0f));
                usage.setItem(COSName.getPDFName("Zoom"), zoom);
            } else if ("max05".equals(states[i][3])) {
                COSDictionary zoom = new COSDictionary();
                zoom.setItem(COSName.getPDFName("max"), new COSFloat(0.5f));
                usage.setItem(COSName.getPDFName("Zoom"), zoom);
            } else if ("edit".equals(states[i][3])) {
                COSDictionary editable = new COSDictionary();
                editable.setItem(COSName.getPDFName("EditableState"), COSBoolean.FALSE);
                usage.setItem(COSName.getPDFName("Editable"), editable);
            }
            group.getCOSObject().setItem(COSName.getPDFName("Usage"), usage);
        }
        doc.getDocumentCatalog().setOCProperties(layers);
        if (withAs) {
            COSArray all = new COSArray();
            for (PDOptionalContentGroup group : groups) {
                all.add(group);
            }
            COSArray as = new COSArray();
            for (String[] event : new String[][]{{"View", "View"}, {"Print", "Print"},
                    {"Export", "Export"}, {"View", "Zoom"}}) {
                COSDictionary auto = new COSDictionary();
                auto.setName(COSName.getPDFName("Event"), event[0]);
                COSArray category = new COSArray();
                category.add(COSName.getPDFName(event[1]));
                auto.setItem(COSName.getPDFName("Category"), category);
                auto.setItem(COSName.OCGS, all);
                as.add(auto);
            }
            layers.getCOSObject().getCOSDictionary(COSName.D).setItem(COSName.getPDFName("AS"), as);
        }
        StringBuilder content = new StringBuilder();
        for (int i = 0; i < KEYS.length; i++) {
            content.append("/OC /").append(KEYS[i]).append(" BDC BT /F1 12 Tf 72 ").append(700 - i * 50)
                    .append(" Td (").append(MARKS[i]).append(") Tj ET EMC ");
        }
        page.setContents(stream(doc, content.toString()));
        return doc;
    }

    private static COSDictionary state(String key, String value) {
        COSDictionary dict = new COSDictionary();
        dict.setName(COSName.getPDFName(key), value);
        return dict;
    }

    private static COSDictionary properties(PDDocument doc) {
        return doc.getPage(0).getResources().getCOSObject().getCOSDictionary(COSName.PROPERTIES);
    }

    private static COSDictionary group(PDDocument doc, String key) {
        return (COSDictionary) properties(doc).getDictionaryObject(COSName.getPDFName(key));
    }

    private static PDStream stream(PDDocument document, String content) throws IOException {
        PDStream stream = new PDStream(document);
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        return stream;
    }

    private static String text(PDDocument doc) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfToText.convert(doc, out, PdfToDocx.Options.defaults());
        return out.toString(StandardCharsets.UTF_8);
    }

    private static String docx(PDDocument doc) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfToDocx.convert(doc, out, PdfToDocx.Options.defaults());
        StringBuilder all = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (entry.getName().equals("word/document.xml")) {
                    all.append(new String(zip.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        return all.toString();
    }

    private static String words(String xml) {
        return xml.replaceAll("<[^>]+>", "");
    }

    private static String normalise(String text) {
        return String.join(" ", text.split("\\s+")).strip();
    }

    private static Path resource(String path) throws IOException {
        try (InputStream in = OcgUsageTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path + " not found in test resources");
            Path tmp = Files.createTempFile("ocg-usage-", ".bin");
            Files.write(tmp, in.readAllBytes());
            return tmp;
        }
    }
}
