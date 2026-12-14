package stirling.software.officeconvert.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.OfficeConvert;
import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.json.Json;
import stirling.software.officeconvert.json.JsonModel;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.StyleSheet;
import stirling.software.officeconvert.sink.SampleDocument;

class SectionPagesTest {

    @TempDir Path dir;

    @Test
    void synthPdfKeepsSectionpagesAsAFieldWithItsCachedValue() throws Exception {
        Path pdf = dir.resolve("sectionpages.pdf");
        try (var in = getClass().getResourceAsStream("/synth/sectionpages/input.pdf")) {
            assertNotNull(in, "synth input.pdf is on the test classpath");
            Files.copy(in, pdf);
        }
        Path docx = dir.resolve("sectionpages.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        Map<String, String> parts = parts(Files.readAllBytes(docx));

        String document = parts.get("word/document.xml");
        assertNotNull(document);
        parseXml(document);

        String footer = runningParts(parts, "word/footer");
        parseXml(footer);
        assertField(footer, "PAGE");
        assertEquals("6", fieldShown(footer, "NUMPAGES"));
        assertEquals("2", fieldShown(footer, "SECTIONPAGES"));
        assertTrue(footer.contains("<w:instrText xml:space=\"preserve\"> SECTIONPAGES </w:instrText>"), footer);
        assertFalse(footer.contains("S 2</w:t>"), "section count left the plain text: " + footer);
    }

    @Test
    void trioOutputDocxCarriesTheSameFields() throws Exception {
        try (var in = getClass().getResourceAsStream("/synth/sectionpages/output.docx")) {
            assertNotNull(in, "synth output.docx is on the test classpath");
            Map<String, String> parts = parts(in.readAllBytes());
            String document = parts.get("word/document.xml");
            assertNotNull(document);
            parseXml(document);
            String footer = runningParts(parts, "word/footer");
            assertField(footer, "PAGE");
            assertEquals("6", fieldShown(footer, "NUMPAGES"));
            assertEquals("2", fieldShown(footer, "SECTIONPAGES"));
        }
        try (var in = getClass().getResourceAsStream("/synth/sectionpages/README.txt")) {
            assertNotNull(in, "synth README.txt is on the test classpath");
            assertTrue(new String(in.readAllBytes(), StandardCharsets.UTF_8).contains("SECTIONPAGES"));
        }
    }

    @Test
    void headerFooterAndBodyEmissionPreserveEachFieldKind() throws Exception {
        Paragraph header = SampleDocument.paragraph("Head ");
        header.inlines.add(new Inline.PageNumber(SampleDocument.BODY, false, true, "3"));
        Paragraph footer = SampleDocument.paragraph("Page ");
        footer.inlines.add(new Inline.PageNumber(SampleDocument.BODY, false, false, "2"));
        footer.inlines.add(new Inline.Text(" of ", SampleDocument.BODY, null, -1));
        footer.inlines.add(new Inline.PageNumber(SampleDocument.BODY, true, false, "9"));
        footer.inlines.add(new Inline.Text(" in ", SampleDocument.BODY, null, -1));
        footer.inlines.add(new Inline.PageNumber(SampleDocument.BODY, false, true, "3"));

        StyleSheet styles = new StyleSheet(SampleDocument.BODY);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DocxWriter writer = new DocxWriter(out)) {
            writer.begin(styles,
                    new DocSink.HeaderFooterSet(List.of(header), List.of(footer), List.of(), List.of(), false));
            Paragraph body = SampleDocument.paragraph("Body ");
            body.inlines.add(new Inline.PageNumber(SampleDocument.BODY, false, true, "3"));
            writer.block(body);
            writer.finish(SampleDocument.section(1), null, new Numbering(), styles, "Fields", "Tester");
        }
        Map<String, String> parts = parts(out.toByteArray());

        String document = parts.get("word/document.xml");
        assertTrue(document.contains("<w:instrText xml:space=\"preserve\"> SECTIONPAGES </w:instrText>"), document);
        assertEquals("3", fieldShown(document, "SECTIONPAGES"));

        String headerXml = runningParts(parts, "word/header");
        assertEquals("3", fieldShown(headerXml, "SECTIONPAGES"));
        String footerXml = runningParts(parts, "word/footer");
        assertEquals("2", fieldShown(footerXml, "PAGE"));
        assertEquals("9", fieldShown(footerXml, "NUMPAGES"));
        assertEquals("3", fieldShown(footerXml, "SECTIONPAGES"));
        assertFalse(footerXml.contains("SECTIONPAGES </w:instrText></w:r><w:r>"
                        + "<w:fldChar w:fldCharType=\"separate\"/></w:r><w:r><w:t>1</w:t>"),
                "cached section count must not reset to 1: " + footerXml);
    }

    @Test
    void odtWritesSectionCountsAsPlainNumbersNotCurrentPage() throws Exception {
        Paragraph footer = SampleDocument.paragraph("Page ");
        footer.inlines.add(new Inline.PageNumber(SampleDocument.BODY, false, false, "2"));
        footer.inlines.add(new Inline.Text(" in ", SampleDocument.BODY, null, -1));
        footer.inlines.add(new Inline.PageNumber(SampleDocument.BODY, false, true, "3"));
        footer.inlines.add(new Inline.Text(" of ", SampleDocument.BODY, null, -1));
        footer.inlines.add(new Inline.PageNumber(SampleDocument.BODY, true, false, "9"));

        StyleSheet styles = new StyleSheet(SampleDocument.BODY);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (stirling.software.officeconvert.odt.OdtWriter writer =
                new stirling.software.officeconvert.odt.OdtWriter(out, false)) {
            writer.begin(styles,
                    new DocSink.HeaderFooterSet(List.of(), List.of(footer), List.of(), List.of(), false));
            writer.block(SampleDocument.paragraph("Body"));
            writer.finish(SampleDocument.section(1), null, new Numbering(), styles, "Fields", "Tester");
        }
        Map<String, String> odt = parts(out.toByteArray());
        String content = odt.values().stream().collect(java.util.stream.Collectors.joining("\n"));
        assertNotNull(odt.get("content.xml"));
        parseXml(odt.get("content.xml"));
        parseXml(odt.get("styles.xml"));
        assertTrue(content.contains("<text:page-number text:select-page=\"current\">2</text:page-number>"), content);
        assertTrue(content.contains("<text:page-count>9</text:page-count>"), content);
        assertFalse(content.contains(">3</text:page-number>"),
                "section count written as a current-page field: " + content);
        assertTrue(content.contains(" in 3 of "), "section count missing as plain text: " + content);
    }

    @Test
    void jsonRoundTripPreservesSectionPages() throws Exception {
        Path pdf = dir.resolve("sectionpages.pdf");
        try (var in = getClass().getResourceAsStream("/synth/sectionpages/input.pdf")) {
            assertNotNull(in);
            Files.copy(in, pdf);
        }
        Path json = dir.resolve("sectionpages.json");
        OfficeConvert.convert(pdf, json);
        ByteArrayOutputStream rebuilt = new ByteArrayOutputStream();
        List<String> warnings = new ArrayList<>();
        try (DocxWriter writer = new DocxWriter(rebuilt)) {
            JsonModel.replay(Json.parse(Files.readString(json, StandardCharsets.UTF_8)), writer, warnings);
        }
        assertEquals(List.of(), warnings);
        String footer = runningParts(parts(rebuilt.toByteArray()), "word/footer");
        assertEquals("6", fieldShown(footer, "NUMPAGES"));
        assertEquals("2", fieldShown(footer, "SECTIONPAGES"));
    }

    private static String assertField(String xml, String field) {
        assertTrue(xml.contains("<w:instrText xml:space=\"preserve\"> " + field + " </w:instrText>"),
                field + " instrText in " + xml);
        return fieldShown(xml, field);
    }

    private static String fieldShown(String xml, String field) {
        Matcher m = Pattern.compile(Pattern.quote(field)
                + ".*?<w:fldChar w:fldCharType=\"separate\"/>.*?<w:t[^>]*>([^<]*)</w:t>", Pattern.DOTALL)
                .matcher(xml);
        assertTrue(m.find(), field + " field with a cached result in " + xml);
        return m.group(1);
    }

    private static String runningParts(Map<String, String> parts, String prefix) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : parts.entrySet()) {
            if (e.getKey().startsWith(prefix)) {
                sb.append(e.getValue());
            }
        }
        assertFalse(sb.isEmpty(), "no part starting with " + prefix);
        return sb.toString();
    }

    private static void parseXml(String xml) throws Exception {
        DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static Map<String, String> parts(byte[] zip) throws Exception {
        Map<String, String> out = new LinkedHashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null;) {
                out.put(e.getName(), new String(z.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return out;
    }
}
