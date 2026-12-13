package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.Warnings;

/**
 * Dynamic XFA is not rendered: the static widget appearances in the PDF convert as usual, the values that live
 * only in the XFA datasets packet do not, and the conversion says so by name instead of leaving a blank widget
 * unexplained. Full XFA rendering is out of scope (see {@code extract.XfaForms}).
 */
class XfaFormTest {

    @TempDir Path dir;

    @Test
    void synthXfaPdfWarnsByFieldNameKeepsStaticAppearanceAndDropsDynamicData() throws IOException {
        Path pdf = copy("input.pdf");
        String raw = Files.readString(pdf, StandardCharsets.ISO_8859_1);
        assertTrue(raw.contains("(template)"), "fixture carries a template packet");
        assertTrue(raw.contains("DynamicAdaLovelace"), "fixture carries datasets values");

        Path txt = dir.resolve("out.txt");
        OfficeConvert.Result result = OfficeConvert.convertWithResult(pdf, txt);
        assertTrue(result.partial(), result::toString);
        String warning = xfaWarning(result);
        assertTrue(warning.contains("form1.applicantName"), warning);
        assertTrue(warning.contains("form1.city"), warning);
        assertTrue(warning.contains("form1.items.description"), warning);

        String text = Files.readString(txt);
        assertTrue(text.contains("XFA Order Form"), text);
        assertTrue(text.contains("StaticPlaceholder"), text);
        assertFalse(text.contains("DynamicAdaLovelace"), text);
        assertFalse(text.contains("DynamicParis"), text);
        assertFalse(text.contains("DynamicWidgetDescription"), text);

        String snapshot;
        try (InputStream in = resource("output.txt")) {
            snapshot = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertEquals(snapshot.trim(), text.trim());
    }

    @Test
    void synthXfaPdfDocxKeepsTheStaticAppearanceToo() throws IOException {
        Path pdf = copy("input.pdf");
        Path docx = dir.resolve("out.docx");
        OfficeConvert.Result result = OfficeConvert.convertWithResult(pdf, docx);
        assertTrue(result.partial(), result::toString);
        assertTrue(xfaWarning(result).contains("form1.city"), result::toString);

        String xml;
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(docx))) {
            String found = null;
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (entry.getName().equals("word/document.xml")) {
                    found = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
            xml = found;
        }
        assertNotNull(xml);
        assertTrue(xml.contains(">StaticPlaceholder<"), xml);
        assertFalse(xml.contains("DynamicAdaLovelace"), xml);
        assertFalse(xml.contains("DynamicParis"), xml);
    }

    @Test
    void xdpStreamFormWarnsWithItsTemplateFields() throws IOException {
        String xdp = """
                <?xml version="1.0" encoding="UTF-8"?>
                <xdp xmlns="http://ns.adobe.com/xdp/">
                  <template xmlns="http://www.xfa.org/schema/xfa-template/3.3/">
                    <subform name="passport">
                      <field name="passportNumber"><ui><textEdit/></ui><value/></field>
                    </subform>
                  </template>
                  <datasets xmlns="http://www.xfa.org/schema/xfa-datasets/3.3/">
                    <passport><passportNumber>P12345Dynamic</passportNumber></passport>
                  </datasets>
                </xdp>
                """;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OfficeConvert.Result result;
        try (PDDocument doc = document(xdp, false)) {
            result = OfficeConvert.convertWithResult(doc, out, OfficeConvert.Format.TXT,
                    OfficeConvert.Settings.defaults());
        }
        assertTrue(result.partial(), result::toString);
        assertTrue(xfaWarning(result).contains("passport.passportNumber"), result::toString);
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("Hello XFA"), text);
        assertFalse(text.contains("P12345Dynamic"), text);
    }

    @Test
    void unparseableTemplateStillWarnsInsteadOfFailingOrStayingSilent() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OfficeConvert.Result result;
        try (PDDocument doc = document("not xml <<<", true)) {
            result = OfficeConvert.convertWithResult(doc, out, OfficeConvert.Format.TXT,
                    OfficeConvert.Settings.defaults());
        }
        assertTrue(result.partial(), result::toString);
        assertTrue(xfaWarning(result).contains("full XFA rendering is not supported"), result::toString);
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("Hello XFA"));
    }

    @Test
    void svgLaneAlsoWarnsBesideItsStaticAppearance() throws IOException {
        Path pdf = copy("input.pdf");
        Path svg = dir.resolve("out.svg");
        try (Warnings.Sink sink = Warnings.open()) {
            PdfToSvg.convert(pdf, svg, PdfToSvg.Options.defaults());
            assertTrue(sink.partial(), sink.messages()::toString);
            assertTrue(sink.messages().stream()
                    .anyMatch(w -> w.contains("XFA form content is not rendered; static appearance kept")
                            && w.contains("form1.city")), sink.messages()::toString);
        }
        String drawn = Files.readString(svg);
        assertTrue(drawn.contains("StaticPlaceholder"), drawn);
        assertFalse(drawn.contains("DynamicAdaLovelace"), drawn);
    }

    @Test
    void plainAcroFormWithoutXfaStaysSilent() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OfficeConvert.Result result;
        try (PDDocument doc = document(null, false)) {
            result = OfficeConvert.convertWithResult(doc, out, OfficeConvert.Format.TXT,
                    OfficeConvert.Settings.defaults());
        }
        assertFalse(result.warnings().stream().anyMatch(w -> w.contains("XFA")), result::toString);
        assertFalse(result.partial(), result::toString);
    }

    private static String xfaWarning(OfficeConvert.Result result) {
        return result.warnings().stream()
                .filter(w -> w.contains("XFA form content is not rendered; static appearance kept"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no named XFA warning in " + result.warnings()));
    }

    private Path copy(String name) throws IOException {
        Path pdf = dir.resolve(name);
        try (InputStream in = resource(name)) {
            Files.copy(in, pdf);
        }
        return pdf;
    }

    private static InputStream resource(String name) {
        InputStream in = XfaFormTest.class.getResourceAsStream("/synth/xfa/" + name);
        assertNotNull(in, () -> "missing test resource synth/xfa/" + name);
        return in;
    }

    /** One text page ("Hello XFA"), optionally with an AcroForm whose XFA packet is a single XDP stream
     * ({@code asArray} false) or a one-packet template array (true). */
    private static PDDocument document(String xfaPacket, boolean asArray) throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage();
        doc.addPage(page);
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            cs.beginText();
            cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
            cs.newLineAtOffset(72, 700);
            cs.showText("Hello XFA");
            cs.endText();
        }
        if (xfaPacket != null) {
            PDStream packet = new PDStream(doc);
            try (OutputStream out = packet.createOutputStream()) {
                out.write(xfaPacket.getBytes(StandardCharsets.UTF_8));
            }
            COSDictionary acroForm = new COSDictionary();
            if (asArray) {
                COSArray packets = new COSArray();
                packets.add(new COSString("template"));
                packets.add(packet.getCOSObject());
                acroForm.setItem(COSName.XFA, packets);
            } else {
                acroForm.setItem(COSName.XFA, packet.getCOSObject());
            }
            doc.getDocumentCatalog().getCOSObject().setItem(COSName.ACRO_FORM, acroForm);
        }
        return doc;
    }
}
