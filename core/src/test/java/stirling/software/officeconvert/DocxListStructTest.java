package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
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

class DocxListStructTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
    private static final float SIZE = 11;
    private static final String W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    @TempDir Path dir;

    record Item(int numId, int ilvl, String text) {}

    record LevelInfo(String format, String text, int start, int restart) {}

    // Three-level mixed list (decimal / bullet / lower-letter); a sibling
    // sublist restarting at 5 and a later bullet sublist at the same indent
    // must stay nested instead of flattening to ilvl 0.
    @Test
    void nestedMixedListKeepsDepthAndSiblingRestarts() throws Exception {
        Path pdf = page("nested.pdf", cs -> {
            int y = 640;
            y = item(cs, 72, 92, y, "1.", "PAONE parent one");
            y = item(cs, 108, 128, y, "\u2022", "PBONE bullet one");
            y = item(cs, 144, 164, y, "a.", "PCONE deep one");
            y = item(cs, 144, 164, y, "b.", "PCTWO deep two");
            y = item(cs, 108, 128, y, "\u2022", "PBTWO bullet two");
            y = item(cs, 144, 164, y, "a.", "PCTHREE deep restart one");
            y = item(cs, 144, 164, y, "b.", "PCFOUR deep restart two");
            y = item(cs, 72, 92, y, "2.", "PATWO parent two");
            y = item(cs, 108, 128, y, "\u2022", "PBTHREE bullet three");
            y = item(cs, 144, 164, y, "a.", "PCFIVE deep three");
            y = item(cs, 72, 92, y, "3.", "PATHREE parent three");
            y = item(cs, 108, 128, y, "5.", "PSFIVE sibling five");
            y = item(cs, 108, 128, y, "6.", "PSIX sibling six");
            y = item(cs, 72, 92, y, "4.", "PAFOUR parent four");
            y = item(cs, 108, 128, y, "\u2022", "PSBULLETONE bullet sibling one");
            item(cs, 108, 128, y, "\u2022", "PSBULLETTWO bullet sibling two");
        });
        Map<String, String> parts = docx(pdf);
        List<Item> items = itemsOf(parts.get("word/document.xml"));
        assertEquals(List.of(0, 1, 2, 2, 1, 2, 2, 0, 1, 2, 0, 1, 1, 0, 1, 1),
                items.stream().map(Item::ilvl).toList(), items.toString());
        assertEquals(List.of(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 2, 2, 2, 3, 3),
                items.stream().map(Item::numId).toList(), items.toString());

        List<List<LevelInfo>> levels = levelsOf(parts.get("word/numbering.xml"));
        assertEquals(3, levels.size(), parts.get("word/numbering.xml"));
        assertEquals(new LevelInfo("decimal", "%1.", 1, 0), levels.get(0).get(0));
        assertEquals(new LevelInfo("bullet", "\u2022", 1, 1), levels.get(0).get(1));
        assertEquals(new LevelInfo("lowerLetter", "%3.", 1, 2), levels.get(0).get(2));
        // Second instance: parent continuation starts at 4, sibling sublist at 5.
        assertEquals(new LevelInfo("decimal", "%1.", 4, 0), levels.get(1).get(0));
        assertEquals(new LevelInfo("decimal", "%2.", 5, 1), levels.get(1).get(1));
        // Third instance: parent continuation starts at 5, format back to bullet.
        assertEquals(new LevelInfo("decimal", "%1.", 5, 0), levels.get(2).get(0));
        assertEquals(new LevelInfo("bullet", "\u2022", 1, 1), levels.get(2).get(1));

        String html = html(pdf);
        assertTrue(html.contains("class=\"marker\">5. </span>PSFIVE"), html);
        assertTrue(html.contains("marker\">a. </span>PCTHREE"), html);
    }

    // The committed synth trio reconverts to the same structure.
    @Test
    void synthTrioMatchesNestedStructure() throws Exception {
        Path pdf = dir.resolve("trio-input.pdf");
        try (var in = getClass().getResourceAsStream("/synth/docx-liststruct/input.pdf")) {
            assertNotNull(in, "synth trio input.pdf missing from test resources");
            Files.copy(in, pdf);
        }
        Map<String, String> parts = docx(pdf);
        List<Item> items = itemsOf(parts.get("word/document.xml"));
        assertEquals(List.of(0, 1, 2, 2, 1, 2, 2, 0, 1, 2, 0, 1, 1, 0, 1, 1),
                items.stream().map(Item::ilvl).toList(), items.toString());
        assertEquals(List.of(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 2, 2, 2, 3, 3),
                items.stream().map(Item::numId).toList(), items.toString());
        List<List<LevelInfo>> levels = levelsOf(parts.get("word/numbering.xml"));
        assertEquals(3, levels.size(), parts.get("word/numbering.xml"));
        assertEquals(5, levels.get(1).get(1).start());
        assertEquals("bullet", levels.get(2).get(1).format());
    }

    // Right-aligned numbers: marker x shifts by digit width while the text
    // column is fixed, so 8..11 must stay one run with letter sublists.
    @Test
    void rightAlignedNumbersStayOneRun() throws Exception {
        Path pdf = page("rightaligned.pdf", cs -> {
            int y = 640;
            y = rightItem(cs, 8, y, "REIGHT top eight");
            y = rightItem(cs, 9, y, "RNINE top nine");
            y = item(cs, 108, 128, y, "a.", "RNINEDIPA deep a");
            y = item(cs, 108, 128, y, "b.", "RNINEDIPB deep b");
            y = rightItem(cs, 10, y, "RTEN top ten");
            y = item(cs, 108, 128, y, "a.", "RTENDIPA deep a");
            y = item(cs, 108, 128, y, "b.", "RTENDIPB deep b");
            rightItem(cs, 11, y, "RELEVEN top eleven");
        });
        Map<String, String> parts = docx(pdf);
        List<Item> items = itemsOf(parts.get("word/document.xml"));
        assertEquals(List.of(0, 0, 1, 1, 0, 1, 1, 0),
                items.stream().map(Item::ilvl).toList(), items.toString());
        assertTrue(items.stream().allMatch(i -> i.numId() == items.getFirst().numId()), items.toString());
        List<List<LevelInfo>> levels = levelsOf(parts.get("word/numbering.xml"));
        assertEquals(1, levels.size(), parts.get("word/numbering.xml"));
        assertEquals(8, levels.getFirst().get(0).start());
        assertEquals("lowerLetter", levels.getFirst().get(1).format());
    }

    // A short item whose continuation aligns under its text stays one
    // paragraph, and tight single-space decimal items are still list items.
    @Test
    void wrappedContinuationAndSingleSpaceDecimalStayLists() throws Exception {
        Path pdf = page("wrapped.pdf", cs -> {
            int y = 640;
            y = item(cs, 72, 92, y, "\u2022", "WAONE short bullet opener");
            text(cs, REGULAR, SIZE, 92, y, "WAONECONT continuation under text");
            y -= 34;
            y = item(cs, 72, 92, y, "\u2022", "WATWO second bullet item");
            text(cs, REGULAR, SIZE, 72, y, "1. NAONE single space item one");
            y -= 17;
            text(cs, REGULAR, SIZE, 72, y, "2. NATWO single space item two");
            y -= 17;
            text(cs, REGULAR, SIZE, 72, y, "3. NATHREE single space item three");
        });
        List<Item> items = docxItems(pdf);
        assertEquals(List.of(0, 0, 0, 0, 0), items.stream().map(Item::ilvl).toList(), items.toString());
        assertTrue(items.get(0).text().contains("WAONE") && items.get(0).text().contains("WAONECONT"),
                items.toString());
        assertTrue(items.stream().allMatch(i -> i.text().contains("single space")
                        || i.text().contains("WAONE") || i.text().contains("WATWO")), items.toString());
    }

    private interface Body {
        void run(PDPageContentStream cs) throws IOException;
    }

    private Path page(String name, Body body) throws IOException {
        Path pdf = dir.resolve(name);
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, BOLD, 18, 72, 700, "Nested List Probe");
                text(cs, REGULAR, SIZE, 72, 672, "Intro paragraph before the list starts here today.");
                body.run(cs);
                text(cs, REGULAR, SIZE, 72, 200, "Closing paragraph after the list.");
            }
            doc.getDocumentInformation().setTitle("Nested List Probe");
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    private static int item(PDPageContentStream cs, float markerX, float textX, int y, String marker, String s)
            throws IOException {
        text(cs, REGULAR, SIZE, markerX, y, marker);
        text(cs, REGULAR, SIZE, textX, y, s);
        return y - 17;
    }

    private static int rightItem(PDPageContentStream cs, int n, int y, String s) throws IOException {
        String marker = n + ".";
        float w = REGULAR.getStringWidth(marker) / 1000f * SIZE;
        text(cs, REGULAR, SIZE, 92 - w, y, marker);
        text(cs, REGULAR, SIZE, 96, y, s);
        return y - 17;
    }

    private Map<String, String> docx(Path pdf) throws Exception {
        Path out = dir.resolve(pdf.getFileName().toString().replace(".pdf", ".docx"));
        OfficeConvert.convert(pdf, out);
        Map<String, String> parts = new TreeMap<>();
        try (ZipFile zip = new ZipFile(out.toFile())) {
            for (ZipEntry e : java.util.Collections.list(zip.entries())) {
                parts.put(e.getName(), new String(zip.getInputStream(e).readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        for (String xml : parts.values()) {
            if (xml.startsWith("<?xml")) {
                DocumentBuilderFactory.newInstance().newDocumentBuilder()
                        .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            }
        }
        assertNotNull(parts.get("word/numbering.xml"));
        assertNotNull(parts.get("word/document.xml"));
        return parts;
    }

    private List<Item> docxItems(Path pdf) throws Exception {
        return itemsOf(docx(pdf).get("word/document.xml"));
    }

    private static List<Item> itemsOf(String documentXml) throws Exception {
        Document doc = parse(documentXml);
        List<Item> items = new ArrayList<>();
        NodeList ps = doc.getElementsByTagNameNS("*", "p");
        for (int i = 0; i < ps.getLength(); i++) {
            Element p = (Element) ps.item(i);
            NodeList nums = p.getElementsByTagNameNS("*", "numPr");
            if (nums.getLength() == 0) {
                continue;
            }
            Element numPr = (Element) nums.item(0);
            int ilvl = Integer.parseInt(attr(numPr, "ilvl"));
            int numId = Integer.parseInt(attr(numPr, "numId"));
            StringBuilder sb = new StringBuilder();
            NodeList ts = p.getElementsByTagNameNS("*", "t");
            for (int t = 0; t < ts.getLength(); t++) {
                sb.append(ts.item(t).getTextContent());
            }
            items.add(new Item(numId, ilvl, sb.toString()));
        }
        return items;
    }

    private static List<List<LevelInfo>> levelsOf(String numberingXml) throws Exception {
        Document doc = parse(numberingXml);
        List<List<LevelInfo>> out = new ArrayList<>();
        NodeList abstracts = doc.getElementsByTagNameNS("*", "abstractNum");
        for (int a = 0; a < abstracts.getLength(); a++) {
            List<LevelInfo> levels = new ArrayList<>();
            NodeList lvls = ((Element) abstracts.item(a)).getElementsByTagNameNS("*", "lvl");
            for (int l = 0; l < lvls.getLength(); l++) {
                Element lvl = (Element) lvls.item(l);
                int ilvl = Integer.parseInt(lvl.getAttributeNS(W_NS, "ilvl"));
                while (levels.size() <= ilvl) {
                    levels.add(null);
                }
                levels.set(ilvl, new LevelInfo(
                        childText(lvl, "numFmt"),
                        childText(lvl, "lvlText"),
                        Integer.parseInt(childAttr(lvl, "start")),
                        childAttr(lvl, "lvlRestart") == null ? -1 : Integer.parseInt(childAttr(lvl, "lvlRestart"))));
            }
            out.add(levels);
        }
        return out;
    }

    private static Document parse(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static String attr(Element parent, String local) {
        return parent.getElementsByTagNameNS("*", local).item(0).getAttributes()
                .getNamedItemNS(W_NS, "val").getNodeValue();
    }

    private static String childAttr(Element lvl, String local) {
        NodeList nodes = lvl.getElementsByTagNameNS("*", local);
        if (nodes.getLength() == 0) {
            return null;
        }
        return nodes.item(0).getAttributes().getNamedItemNS(W_NS, "val").getNodeValue();
    }

    private static String childText(Element lvl, String local) {
        NodeList nodes = lvl.getElementsByTagNameNS("*", local);
        return nodes.getLength() == 0 ? "" : nodes.item(0).getAttributes().getNamedItemNS(W_NS, "val").getNodeValue();
    }

    private String html(Path pdf) throws Exception {
        Path out = dir.resolve(pdf.getFileName().toString().replace(".pdf", ".html"));
        OfficeConvert.convert(pdf, out);
        return Files.readString(out);
    }
}
