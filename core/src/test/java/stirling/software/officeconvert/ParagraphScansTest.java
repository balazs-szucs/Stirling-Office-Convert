package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

// Synth shapes for the paragraph grouping/measuring and paragraph factory passes:
// many paragraphs, headings, numbered and bullet lists with wrapped continuations.
// Assertions lock the converted structure and text (no timing assertions).
class ParagraphScansTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    @TempDir Path dir;

    record Para(String style, String list, String text) {}

    private record Listed(String marker, String text) {}

    static byte[] synthPdf() throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                float y = 720;
                text(cs, BOLD, 20, 72, y, "Quarterly Findings Report");
                y -= 32;
                text(cs, BOLD, 14, 72, y, "Regional summary");
                y -= 24;
                y = body(cs, y, "Revenue grew in every region this quarter, led by strong demand for the new"
                        + " product line and steady renewals across our existing customer base. Costs stayed"
                        + " flat, so operating margin improved by three points over last year.", 468);
                y -= 10;
                for (Listed item : List.of(
                        new Listed("1.", "The northern team shipped the migration on schedule and the rollout"
                                + " reached every remaining warehouse without incident."),
                        new Listed("2.", "Customer support closed the backlog."),
                        new Listed("3.", "Finance confirmed the forecast and published the revised guidance"
                                + " for the coming quarter to all regional offices."))) {
                    y = item(cs, y, item);
                    y -= 8;
                }
                for (Listed item : List.of(
                        new Listed("\u2022", "Portal sign-in rates rose steadily."),
                        new Listed("\u2022", "Support tickets fell after the knowledge base relaunch reached"
                                + " every language edition this month."))) {
                    y = item(cs, y, item);
                    y -= 8;
                }
                text(cs, BOLD, 12.5f, 72, y, "Risks and outlook");
                y -= 22;
                y = body(cs, y, "Supply delays remain the main risk, although buffer stock now covers"
                        + " the widest expected disruption window.", 468);
            }
            PDPage second = new PDPage(PDRectangle.LETTER);
            doc.addPage(second);
            try (PDPageContentStream cs = new PDPageContentStream(doc, second)) {
                float y = 720;
                y = body(cs, y, "The audit committee reviewed the controls and recommended no changes"
                        + " beyond the documentation updates already approved by the board last week.", 468);
                y -= 10;
                y = item(cs, y, new Listed("1.", "Publish the minutes."));
                y -= 8;
                y = item(cs, y, new Listed("2.", "Archive the supporting evidence."));
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static float body(PDPageContentStream cs, float y, String text, float width) throws IOException {
        for (String line : wrap(text, width)) {
            text(cs, REGULAR, 11, 72, y, line);
            y -= 14;
        }
        return y;
    }

    private static float item(PDPageContentStream cs, float y, Listed item) throws IOException {
        List<String> lines = wrap(item.text(), 450);
        text(cs, REGULAR, 11, 72, y, item.marker());
        text(cs, REGULAR, 11, 90, y, lines.get(0));
        y -= 14;
        for (int i = 1; i < lines.size(); i++) {
            text(cs, REGULAR, 11, 90, y, lines.get(i));
            y -= 14;
        }
        return y;
    }

    private static List<String> wrap(String text, float width) throws IOException {
        List<String> lines = new ArrayList<>();
        String line = "";
        for (String w : text.split(" ")) {
            String longer = line.isEmpty() ? w : line + " " + w;
            if (!line.isEmpty() && REGULAR.getStringWidth(longer) / 1000f * 11 > width) {
                lines.add(line);
                line = w;
            } else {
                line = longer;
            }
        }
        if (!line.isEmpty()) {
            lines.add(line);
        }
        return lines;
    }

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    private List<Para> docxParas(Path pdf) throws Exception {
        Path docx = dir.resolve("out.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            var entry = zip.getEntry("word/document.xml");
            assertNotNull(entry);
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            Document parsed = factory.newDocumentBuilder().parse(new ByteArrayInputStream(
                    zip.getInputStream(entry).readAllBytes()));
            List<Para> out = new ArrayList<>();
            NodeList paras = parsed.getElementsByTagNameNS(W, "p");
            for (int i = 0; i < paras.getLength(); i++) {
                Element p = (Element) paras.item(i);
                String style = "";
                NodeList styles = p.getElementsByTagNameNS(W, "pStyle");
                if (styles.getLength() > 0) {
                    style = ((Element) styles.item(0)).getAttributeNS(W, "val");
                }
                String list = "";
                NodeList numPrs = p.getElementsByTagNameNS(W, "numPr");
                if (numPrs.getLength() > 0) {
                    Element numPr = (Element) numPrs.item(0);
                    String ilvl = "";
                    String numId = "";
                    NodeList parts = numPr.getChildNodes();
                    for (int k = 0; k < parts.getLength(); k++) {
                        if (parts.item(k) instanceof Element e) {
                            if (e.getLocalName().equals("ilvl")) {
                                ilvl = e.getAttributeNS(W, "val");
                            } else if (e.getLocalName().equals("numId")) {
                                numId = e.getAttributeNS(W, "val");
                            }
                        }
                    }
                    list = ilvl + ":" + numId;
                }
                StringBuilder text = new StringBuilder();
                NodeList runs = p.getElementsByTagNameNS(W, "t");
                for (int k = 0; k < runs.getLength(); k++) {
                    text.append(runs.item(k).getTextContent());
                }
                if (!text.isEmpty()) {
                    out.add(new Para(style, list, text.toString()));
                }
            }
            return out;
        }
    }

    private Path writePdf(String name) throws IOException {
        Path pdf = dir.resolve(name);
        java.nio.file.Files.write(pdf, synthPdf());
        return pdf;
    }

    @Test
    void manyParagraphsHeadingsAndListsKeepStructure() throws Exception {
        List<Para> paras = docxParas(writePdf("shapes.pdf"));
        assertEquals(13, paras.size(), () -> paras.toString());
        assertTrue(paras.get(0).style().matches("Title|Heading1"), paras.get(0).toString());
        assertEquals("Quarterly Findings Report", paras.get(0).text());
        assertTrue(paras.stream().anyMatch(p -> p.style().startsWith("Heading")
                && p.text().equals("Regional summary")), paras.toString());
        assertTrue(paras.stream().anyMatch(p -> p.style().startsWith("Heading")
                && p.text().equals("Risks and outlook")), paras.toString());
        assertTrue(paras.get(1).text().startsWith("Regional summary"), paras.toString());
        long lists = paras.stream().filter(p -> !p.list().isEmpty()).count();
        assertEquals(7, lists, paras.toString());
        assertTrue(paras.stream().noneMatch(p -> p.text().startsWith("\u2022")), paras.toString());
    }

    @Test
    void wrappedContinuationsStayInsideListItems() throws Exception {
        List<Para> paras = docxParas(writePdf("wrapped.pdf"));
        Para first = paras.stream()
                .filter(p -> p.text().startsWith("The northern team shipped"))
                .findFirst()
                .orElseThrow(() -> new AssertionError(paras.toString()));
        assertTrue(!first.list().isEmpty(), first.toString());
        assertTrue(first.text().contains("every remaining warehouse"), first.text());
        Para bullet = paras.stream()
                .filter(p -> p.text().startsWith("Support tickets fell"))
                .findFirst()
                .orElseThrow(() -> new AssertionError(paras.toString()));
        assertTrue(!bullet.list().isEmpty(), bullet.toString());
        assertTrue(bullet.text().contains("every language edition"), bullet.text());
        assertTrue(paras.stream().noneMatch(p -> p.list().isEmpty()
                && p.text().startsWith("reached every remaining warehouse")), paras.toString());
    }

    @Test
    void epubCarriesTheSameParagraphTexts() throws Exception {
        Path pdf = writePdf("book.pdf");
        Path epub = dir.resolve("book.epub");
        PdfToEpub.convert(pdf, epub, PdfToDocx.Options.defaults());
        String xhtml;
        try (ZipFile zip = new ZipFile(epub.toFile())) {
            StringBuilder sb = new StringBuilder();
            java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (entry.getName().endsWith(".xhtml")) {
                    sb.append(new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            xhtml = sb.toString();
            assertTrue(!xhtml.isEmpty(), "epub should carry xhtml chapters");
        }
        String plain = xhtml.replaceAll("<[^>]+>", " ");
        assertTrue(plain.contains("Quarterly Findings Report"), plain);
        assertTrue(plain.contains("The northern team shipped"), plain);
        assertTrue(plain.contains("every remaining warehouse"), plain);
        assertTrue(plain.contains("Risks and outlook"), plain);
    }

    @Test
    void trioFixtureMatchesTheBaseTextDump() throws Exception {
        byte[] pdfBytes;
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/paragraph-scans/input.pdf")) {
            assertNotNull(in, "trio input.pdf");
            pdfBytes = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/paragraph-scans/output.txt")) {
            assertNotNull(in, "trio output.txt");
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        }
        Path pdf = dir.resolve("trio.pdf");
        java.nio.file.Files.write(pdf, pdfBytes);
        List<String> lines = new ArrayList<>();
        for (Para p : docxParas(pdf)) {
            lines.add(p.style() + "|" + p.list() + "|" + p.text());
        }
        assertEquals(expected, String.join("\n", lines).strip());
    }
}
