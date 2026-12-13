package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * The synth trio in {@code synth/pieceinfo-out}: a PDF whose pages (and catalog)
 * carry {@code /PieceInfo} application data. Named scalar entries must reach DOCX
 * as custom properties; the applications' {@code Private} data has no office
 * counterpart and must be reported, not dropped in silence. EPUB has no custom
 * properties, so there the honest outcome is the warning alone.
 */
class PieceInfoOutTest {

    @TempDir Path dir;

    @Test
    void docxCarriesNamedPieceInfoEntriesAsCustomProperties() throws Exception {
        Path pdf = synthPdf();
        Path docx = dir.resolve("out.docx");
        OfficeConvert.Result result = OfficeConvert.convertWithResult(pdf, docx);

        assertEquals(expectedProperties(), customProperties(docx));
        assertTrue(part(docx, "docProps/core.xml").contains("<dc:title>PieceInfo Probe</dc:title>"));
        assertTrue(part(docx, "[Content_Types].xml")
                .contains("application/vnd.openxmlformats-officedocument.custom-properties+xml"));
        assertTrue(part(docx, "_rels/.rels").contains("metadata/custom-properties"));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("PieceInfo")
                && w.contains("left out")), result::toString);
        assertTrue(result.partial(), result::toString);
    }

    @Test
    void epubLeavesPieceInfoOutButSaysSo() throws Exception {
        Path pdf = synthPdf();
        Path epub = dir.resolve("out.epub");
        OfficeConvert.Result result = OfficeConvert.convertWithResult(pdf, epub);

        StringBuilder all = new StringBuilder();
        try (ZipFile zip = new ZipFile(epub.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                try (InputStream in = zip.getInputStream(e)) {
                    all.append(new String(in.readAllBytes(), StandardCharsets.UTF_8)).append('\n');
                }
            }
        }
        assertTrue(all.toString().contains("PieceInfo probe page one"), "body text survives");
        assertFalse(all.toString().contains("Illustrator"), all.toString());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("PieceInfo")
                && w.contains("left out")), result::toString);
        assertTrue(result.partial(), result::toString);
    }

    @Test
    void withoutPieceInfoThereIsNoCustomPartAndNoWarning() throws Exception {
        Path pdf = dir.resolve("plain.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(72, 720);
                cs.showText("No application data here");
                cs.endText();
            }
            doc.save(pdf.toFile());
        }
        Path docx = dir.resolve("plain.docx");
        OfficeConvert.Result result = OfficeConvert.convertWithResult(pdf, docx);
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            assertNull(zip.getEntry("docProps/custom.xml"));
        }
        assertTrue(result.warnings().stream().noneMatch(w -> w.contains("PieceInfo")),
                result::toString);
    }

    private Path synthPdf() throws IOException {
        Path pdf = dir.resolve("input.pdf");
        try (InputStream in = PieceInfoOutTest.class.getResourceAsStream(
                "/synth/pieceinfo-out/input.pdf")) {
            assertNotNull(in, "synth trio input.pdf");
            Files.write(pdf, in.readAllBytes());
        }
        return pdf;
    }

    private Map<String, String> expectedProperties() throws IOException {
        Map<String, String> expected = new TreeMap<>();
        try (InputStream in = PieceInfoOutTest.class.getResourceAsStream(
                "/synth/pieceinfo-out/output.txt")) {
            assertNotNull(in, "synth trio output.txt");
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .filter(l -> !l.isBlank()).toList()) {
                int eq = line.indexOf('=');
                expected.put(line.substring(0, eq), line.substring(eq + 1));
            }
        }
        return expected;
    }

    private static Map<String, String> customProperties(Path docx) throws Exception {
        Map<String, String> properties = new LinkedHashMap<>();
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var doc = factory.newDocumentBuilder().parse(
                new ByteArrayInputStream(partBytes(docx, "docProps/custom.xml")));
        NodeList nodes = doc.getElementsByTagNameNS(
                "http://schemas.openxmlformats.org/officeDocument/2006/relationships/metadata/custom-properties",
                "property");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element property = (Element) nodes.item(i);
            Element value = (Element) property.getElementsByTagNameNS(
                    "http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes", "lpwstr")
                    .item(0);
            properties.put(property.getAttribute("name"), value.getTextContent());
        }
        return properties;
    }

    private static String part(Path zipPath, String name) throws IOException {
        return new String(partBytes(zipPath, name), StandardCharsets.UTF_8);
    }

    private static byte[] partBytes(Path zipPath, String name) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(zipPath),
                StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().equals(name)) {
                    return zip.readAllBytes();
                }
            }
        }
        throw new IOException("no part " + name + " in " + zipPath);
    }
}
