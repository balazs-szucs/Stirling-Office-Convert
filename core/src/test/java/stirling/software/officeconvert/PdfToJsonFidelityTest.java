package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.util.Matrix;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.docx.DocxWriter;
import stirling.software.officeconvert.json.Json;
import stirling.software.officeconvert.json.JsonModel;
import stirling.software.officeconvert.json.JsonWriter;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.StyleSheet;
import stirling.software.officeconvert.sink.SampleDocument;

class PdfToJsonFidelityTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

    @TempDir Path dir;

    private static void text(PDPageContentStream cs, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(REGULAR, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    private static float width(String s, float size) throws IOException {
        return REGULAR.getStringWidth(s) / 1000f * size;
    }

    private Path toJson(Path pdf, String name) throws IOException {
        Path out = dir.resolve(name);
        OfficeConvert.convert(pdf, out);
        return out;
    }

    private static List<Map<?, ?>> body(String json) throws IOException {
        Map<?, ?> root = (Map<?, ?>) Json.parse(json);
        List<?> body = (List<?>) root.get("body");
        List<Map<?, ?>> paragraphs = new ArrayList<>();
        for (Object b : body) {
            if (b instanceof Map<?, ?> m && "paragraph".equals(m.get("type"))) {
                paragraphs.add(m);
            }
        }
        return paragraphs;
    }

    private static List<Map<?, ?>> content(Map<?, ?> paragraph) {
        List<Map<?, ?>> out = new ArrayList<>();
        for (Object c : (List<?>) paragraph.get("content")) {
            if (c instanceof Map<?, ?> m) {
                out.add(m);
            }
        }
        return out;
    }

    private static String joined(List<Map<?, ?>> runs) {
        StringBuilder sb = new StringBuilder();
        for (Map<?, ?> r : runs) {
            if (r.get("text") instanceof String s) {
                sb.append(s);
            }
        }
        return sb.toString();
    }

    @Test
    void aLineCrossedBySlantedTextKeepsAllItsWords() throws IOException {
        Path pdf = dir.resolve("slanted-crossing.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                // Baseline 700 (92 from the top); the 45-degree text rises through this line.
                text(cs, 11, 72, 700, "Normal line one page rotation zero");
                cs.beginText();
                cs.setFont(REGULAR, 14);
                cs.setTextMatrix(Matrix.getRotateInstance(Math.toRadians(45), 100, 642));
                cs.showText("Rotated45 text");
                cs.endText();
            }
            doc.save(pdf.toFile());
        }
        String json = Files.readString(toJson(pdf, "slanted-crossing.json"), StandardCharsets.UTF_8);
        assertTrue(json.contains("Normal line one page rotation zero"), json);
        assertFalse(json.contains("\"description\":\"rmal"), json);
        assertFalse(json.contains("\"description\":\"mal"), json);
        assertTrue(body(json).stream().anyMatch(p -> joined(content(p)).equals(
                "Normal line one page rotation zero")), json);
    }

    @Test
    void aStronglyRaisedScriptStaysInItsLineAsSuperscript() throws IOException {
        Path pdf = dir.resolve("script.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, 11, 72, 552, "Superscript ");
                float x = 72 + width("Superscript ", 11);
                // Raised by 8pt at an 11pt host size, as a typeset superscript sits higher than a footnote-sized mark.
                text(cs, 8, x, 560, "2");
                text(cs, 11, x + width("2", 8), 552, " E=mc2 end");
            }
            doc.save(pdf.toFile());
        }
        String json = Files.readString(toJson(pdf, "script.json"), StandardCharsets.UTF_8);
        boolean scriptInLine = false;
        for (Map<?, ?> p : body(json)) {
            String text = joined(content(p));
            if (text.contains("Superscript") && text.contains("E=mc2")) {
                for (Map<?, ?> r : content(p)) {
                    if ("2 ".equals(r.get("text")) || "2".equals(r.get("text"))) {
                        Map<?, ?> style = (Map<?, ?>) r.get("style");
                        scriptInLine = "super".equals(style.get("vertAlign"));
                    }
                }
            }
            assertFalse(text.trim().equals("2"), "the raised 2 is its own paragraph: " + json);
        }
        assertTrue(scriptInLine, json);
    }

    @Test
    void tinyAndHugeTextKeepTheirFontSizes() throws IOException {
        Path tiny = dir.resolve("tiny.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, 0.5f, 72, 700, "TinyHalfPointText");
            }
            doc.save(tiny.toFile());
        }
        double tinySize = runSize(toJson(tiny, "tiny.json"), "TinyHalfPointText");
        assertTrue(tinySize >= 1 && tinySize <= 1.5, "0.5pt text read as " + tinySize + "pt");

        Path huge = dir.resolve("huge.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, 401, 72, 392, "H");
            }
            doc.save(huge.toFile());
        }
        double hugeSize = runSize(toJson(huge, "huge.json"), "H");
        assertEquals(401, hugeSize, 0.5, "401pt text size");
    }

    private double runSize(Path jsonFile, String text) throws IOException {
        String json = Files.readString(jsonFile, StandardCharsets.UTF_8);
        for (Map<?, ?> p : body(json)) {
            for (Map<?, ?> r : content(p)) {
                if (text.equals(r.get("text"))) {
                    return ((Number) ((Map<?, ?>) r.get("style")).get("size")).doubleValue();
                }
            }
        }
        throw new AssertionError("no run '" + text + "' in " + json);
    }

    private static String documentXml(byte[] zip) throws IOException {
        try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(
                new java.io.ByteArrayInputStream(zip))) {
            for (java.util.zip.ZipEntry e; (e = in.getNextEntry()) != null;) {
                if (e.getName().equals("word/document.xml")) {
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("document.xml missing");
    }

    private static final String MATH =
            "<m:sSub><m:e><m:r><m:rPr><m:sty m:val=\"p\"/></m:rPr><m:t xml:space=\"preserve\">x</m:t></m:r></m:e>"
                    + "<m:sub><m:r><m:t>i</m:t></m:r></m:sub></m:sSub>";

    @Test
    void runMathAndLineHeightSurviveJsonAndReplayToAnEquation() throws IOException {
        RunStyle math = SampleDocument.BODY.withMath(MATH);
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text("Mean ", SampleDocument.BODY.withLineHeight(15), null, -1));
        p.inlines.add(new Inline.Text("xi", math, null, -1));
        p.inlines.add(new Inline.Text(" here", SampleDocument.BODY, null, -1));

        ByteArrayOutputStream jsonBytes = new ByteArrayOutputStream();
        StyleSheet styles = new StyleSheet(SampleDocument.BODY);
        try (JsonWriter w = new JsonWriter(jsonBytes, Pictures.COMPACT)) {
            w.begin(styles, null);
            w.block(p);
            w.finish(JsonModel.defaultPage(), null, new Numbering(), styles, "Math", "Tester");
        }
        String json = jsonBytes.toString(StandardCharsets.UTF_8);
        assertTrue(json.contains("\"math\":\"<m:sSub>"), json);
        assertTrue(json.contains("\"lineHeight\":15"), json);

        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        try (DocxWriter w = new DocxWriter(docx)) {
            JsonModel.replay(Json.parse(json), w, new ArrayList<>());
        }
        String xml = documentXml(docx.toByteArray());
        assertTrue(xml.contains("<m:oMath "), xml);
        assertTrue(xml.contains("<m:sSub>"), xml);
        assertTrue(xml.contains("<so:lineHeight so:val=\"" + Math.round(15 * 20) + "\""), xml);
    }

    @Test
    void runMathFromHandWrittenJsonCannotBreakOutOfTheEquation() throws IOException {
        String evil = "{\"format\":\"" + JsonWriter.FORMAT + "\",\"body\":[{\"content\":[{\"text\":\"x\","
                + "\"style\":{\"math\":\"</m:oMath><w:injected/>\"}}]}]}";
        assertThrows(IOException.class, () -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (DocxWriter w = new DocxWriter(out)) {
                JsonModel.replay(Json.parse(evil), w, new ArrayList<>());
            }
        });
        String foreign = "{\"format\":\"" + JsonWriter.FORMAT + "\",\"body\":[{\"content\":[{\"text\":\"x\","
                + "\"style\":{\"math\":\"<w:p><w:r><w:t>hi</w:t></w:r></w:p>\"}}]}]}";
        assertThrows(IOException.class, () -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (DocxWriter w = new DocxWriter(out)) {
                JsonModel.replay(Json.parse(foreign), w, new ArrayList<>());
            }
        });
    }
}
