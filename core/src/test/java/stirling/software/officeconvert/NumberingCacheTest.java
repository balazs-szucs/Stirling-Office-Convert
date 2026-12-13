package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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

class NumberingCacheTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final float SIZE = 11;

    @TempDir Path dir;

    record Item(int numId, int ilvl, String text) {}

    // Eight identical decimal lists separated by body paragraphs: one shared
    // abstractNum, but a fresh w:num per list so each restarts at 1 in Word.
    @Test
    void manyIdenticalListsShareOneAbstractButKeepDistinctRestartingNums() throws Exception {
        Path pdf = page("identical.pdf", cs -> {
            int y = 700;
            for (int block = 0; block < 8; block++) {
                text(cs, 72, y, "Interlude paragraph separates list block " + block + "."); y -= 17;
                item(cs, 72, 92, y, "1.", "BLOCK" + block + "ONE first item here"); y -= 17;
                item(cs, 72, 92, y, "2.", "BLOCK" + block + "TWO second item here"); y -= 17;
                item(cs, 72, 92, y, "3.", "BLOCK" + block + "THREE third item here"); y -= 17;
            }
        });
        Map<String, String> parts = docx(pdf);
        List<Item> items = itemsOf(parts.get("word/document.xml"));
        assertEquals(24, items.size(), items.toString());
        assertTrue(items.stream().allMatch(i -> i.ilvl() == 0), items.toString());
        for (int block = 0; block < 8; block++) {
            List<Item> run = items.subList(block * 3, block * 3 + 3);
            assertTrue(run.stream().allMatch(i -> i.numId() == run.getFirst().numId()),
                    "block " + block + " must be one list: " + run);
            assertEquals(block + 1, run.getFirst().numId(), "block " + block + ": " + items);
        }
        String numbering = parts.get("word/numbering.xml");
        assertEquals(1, count(numbering, "<w:abstractNum "), numbering);
        assertEquals(8, count(numbering, "<w:num "), numbering);
        assertEquals(List.of(1), levelStarts(numbering, 0), numbering);
        assertEquals(
                List.of("1=0", "2=0", "3=0", "4=0", "5=0", "6=0", "7=0", "8=0"),
                numTargets(numbering), numbering);
        // Every sharing num carries a level-0 startOverride of 1
        assertEquals(List.of(1, 1, 1, 1, 1, 1, 1, 1), level0Overrides(numbering), numbering);
    }

    // Restart-at-1 lists may share an abstract; restart-at-4 lists must not
    // share the start-1 abstract, and every run keeps its own w:num.
    @Test
    void restartListsKeepFreshNumsAndSeparateStarts() throws Exception {
        Path pdf = page("restarts.pdf", cs -> {
            int y = 700;
            text(cs, 72, y, "Interlude before the first run here."); y -= 17;
            item(cs, 72, 92, y, "1.", "RUNONEFIRST start one item"); y -= 17;
            item(cs, 72, 92, y, "2.", "RUNONESECOND start one item"); y -= 17;
            text(cs, 72, y, "Interlude before the second run here."); y -= 17;
            item(cs, 72, 92, y, "1.", "RUNTWOFIRST start one again"); y -= 17;
            item(cs, 72, 92, y, "2.", "RUNTWOSECOND start one again"); y -= 17;
            text(cs, 72, y, "Interlude before the offset run here."); y -= 17;
            item(cs, 72, 92, y, "4.", "RUNTHREEFIRST offset four item"); y -= 17;
            item(cs, 72, 92, y, "5.", "RUNTHREESECOND offset five item"); y -= 17;
            text(cs, 72, y, "Interlude before the offset repeat."); y -= 17;
            item(cs, 72, 92, y, "4.", "RUNFOURFIRST offset four again"); y -= 17;
            item(cs, 72, 92, y, "5.", "RUNFOURSECOND offset five again");
        });
        Map<String, String> parts = docx(pdf);
        List<Item> items = itemsOf(parts.get("word/document.xml"));
        assertEquals(8, items.size(), items.toString());
        List<Integer> runNums = List.of(
                items.get(0).numId(), items.get(2).numId(), items.get(4).numId(), items.get(6).numId());
        assertEquals(4, runNums.stream().distinct().count(), items.toString());
        String numbering = parts.get("word/numbering.xml");
        assertEquals(2, count(numbering, "<w:abstractNum "), numbering);
        assertEquals(4, count(numbering, "<w:num "), numbering);
        assertEquals(List.of(1, 4), levelStarts(numbering, 0), numbering);
        assertEquals(List.of("1=0", "2=0", "3=1", "4=1"), numTargets(numbering), numbering);
        assertEquals(List.of(1, 1, 4, 4), level0Overrides(numbering), numbering);
    }

    @Test
    void distinctFormatsGetDistinctAbstracts() throws Exception {
        Path pdf = page("distinct.pdf", cs -> {
            int y = 700;
            text(cs, 72, y, "Interlude before the decimal run here."); y -= 17;
            item(cs, 72, 92, y, "1.", "DECONEFIRST decimal item one"); y -= 17;
            item(cs, 72, 92, y, "2.", "DECONESECOND decimal item two"); y -= 17;
            text(cs, 72, y, "Interlude before the bullet run here."); y -= 17;
            item(cs, 72, 92, y, "•", "BULONEFIRST bullet item one"); y -= 17;
            item(cs, 72, 92, y, "•", "BULONESECOND bullet item two"); y -= 17;
            text(cs, 72, y, "Interlude before the letter run here."); y -= 17;
            item(cs, 72, 92, y, "a.", "LETONEFIRST letter item one"); y -= 17;
            item(cs, 72, 92, y, "b.", "LETONESECOND letter item two");
        });
        Map<String, String> parts = docx(pdf);
        List<Item> items = itemsOf(parts.get("word/document.xml"));
        assertEquals(6, items.size(), items.toString());
        assertEquals(3, items.stream().map(Item::numId).distinct().count(), items.toString());
        String numbering = parts.get("word/numbering.xml");
        assertEquals(3, count(numbering, "<w:abstractNum "), numbering);
        assertEquals(3, count(numbering, "<w:num "), numbering);
        assertEquals(List.of("decimal", "bullet", "lowerLetter"), levelFormats(numbering, 0), numbering);
        assertEquals(List.of("1=0", "2=1", "3=2"), numTargets(numbering), numbering);
        assertEquals(List.of(), level0Overrides(numbering), numbering);
    }

    // The same nested shape repeated after an interlude shares one abstract
    // (both levels) while keeping its levels and a fresh w:num.
    @Test
    void nestedListsShareAbstractAcrossRepeatsButKeepLevelsAndNums() throws Exception {
        Path pdf = page("nested.pdf", cs -> {
            int y = 700;
            y = nestedBlock(cs, y, "NESTA");
            text(cs, 72, y, "Interlude between the nested lists here."); y -= 17;
            nestedBlock(cs, y, "NESTB");
        });
        Map<String, String> parts = docx(pdf);
        List<Item> items = itemsOf(parts.get("word/document.xml"));
        assertEquals(List.of(0, 1, 1, 0, 1, 0, 1, 1, 0, 1),
                items.stream().map(Item::ilvl).toList(), items.toString());
        assertTrue(items.subList(0, 5).stream().allMatch(i -> i.numId() == items.getFirst().numId()),
                items.toString());
        assertTrue(items.subList(5, 10).stream().allMatch(i -> i.numId() == items.get(5).numId()),
                items.toString());
        assertTrue(items.get(5).numId() != items.getFirst().numId(), items.toString());
        String numbering = parts.get("word/numbering.xml");
        assertEquals(1, count(numbering, "<w:abstractNum "), numbering);
        assertEquals(2, count(numbering, "<w:num "), numbering);
        assertEquals(List.of("1=0", "2=0"), numTargets(numbering), numbering);
        assertEquals(List.of("decimal"), levelFormats(numbering, 0), numbering);
        assertEquals(List.of("lowerLetter"), levelFormats(numbering, 1), numbering);
    }

    private static int nestedBlock(PDPageContentStream cs, int y, String token) throws IOException {
        item(cs, 72, 92, y, "1.", token + "ONE parent item one"); y -= 17;
        item(cs, 108, 128, y, "a.", token + "TWO child item a"); y -= 17;
        item(cs, 108, 128, y, "b.", token + "THREE child item b"); y -= 17;
        item(cs, 72, 92, y, "2.", token + "FOUR parent item two"); y -= 17;
        item(cs, 108, 128, y, "a.", token + "FIVE child item again"); y -= 17;
        return y;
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
                body.run(cs);
            }
            doc.getDocumentInformation().setTitle("Numbering Cache Probe");
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static void text(PDPageContentStream cs, float x, float y, String s) throws IOException {
        cs.beginText();
        cs.setFont(REGULAR, SIZE);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    private static void item(PDPageContentStream cs, float markerX, float textX, float y, String marker, String s)
            throws IOException {
        text(cs, markerX, y, marker);
        text(cs, textX, y, s);
    }

    private Map<String, String> docx(Path pdf) throws Exception {
        Path out = dir.resolve(pdf.getFileName().toString().replace(".pdf", ".docx"));
        PdfToDocx.convert(pdf, out, PdfToDocx.Options.defaults());
        Map<String, String> parts = new HashMap<>();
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
        return parts;
    }

    private static List<Item> itemsOf(String documentXml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document doc = factory.newDocumentBuilder()
                .parse(new ByteArrayInputStream(documentXml.getBytes(StandardCharsets.UTF_8)));
        List<Item> items = new ArrayList<>();
        NodeList ps = doc.getElementsByTagNameNS("*", "p");
        for (int i = 0; i < ps.getLength(); i++) {
            Element p = (Element) ps.item(i);
            NodeList nums = p.getElementsByTagNameNS("*", "numPr");
            if (nums.getLength() == 0) {
                continue;
            }
            Element numPr = (Element) nums.item(0);
            int ilvl = Integer.parseInt(numPr.getElementsByTagNameNS("*", "ilvl").item(0).getAttributes()
                    .getNamedItemNS("http://schemas.openxmlformats.org/wordprocessingml/2006/main", "val")
                    .getNodeValue());
            int numId = Integer.parseInt(numPr.getElementsByTagNameNS("*", "numId").item(0).getAttributes()
                    .getNamedItemNS("http://schemas.openxmlformats.org/wordprocessingml/2006/main", "val")
                    .getNodeValue());
            StringBuilder sb = new StringBuilder();
            NodeList ts = p.getElementsByTagNameNS("*", "t");
            for (int t = 0; t < ts.getLength(); t++) {
                sb.append(ts.item(t).getTextContent());
            }
            items.add(new Item(numId, ilvl, sb.toString()));
        }
        return items;
    }

    private static int count(String xml, String needle) {
        int count = 0;
        for (int at = xml.indexOf(needle); at >= 0; at = xml.indexOf(needle, at + needle.length())) {
            count++;
        }
        return count;
    }

    private static List<String> numTargets(String xml) {
        List<String> targets = new ArrayList<>();
        Matcher m = Pattern.compile("<w:num w:numId=\"(\\d+)\"><w:abstractNumId w:val=\"(\\d+)\"/>")
                .matcher(xml);
        while (m.find()) {
            targets.add(m.group(1) + "=" + m.group(2));
        }
        return targets;
    }

    private static List<Integer> level0Overrides(String xml) {
        List<Integer> overrides = new ArrayList<>();
        Matcher m = Pattern.compile("<w:lvlOverride w:ilvl=\"0\"><w:startOverride w:val=\"(\\d+)\"")
                .matcher(xml);
        while (m.find()) {
            overrides.add(Integer.parseInt(m.group(1)));
        }
        return overrides;
    }

    private static List<Integer> levelStarts(String xml, int level) {
        List<Integer> starts = new ArrayList<>();
        Matcher m = Pattern.compile("<w:lvl w:ilvl=\"" + level + "\">.*?<w:start w:val=\"(\\d+)\"")
                .matcher(xml);
        while (m.find()) {
            starts.add(Integer.parseInt(m.group(1)));
        }
        return starts;
    }

    private static List<String> levelFormats(String xml, int level) {
        List<String> formats = new ArrayList<>();
        Matcher m = Pattern.compile("<w:lvl w:ilvl=\"" + level + "\">.*?<w:numFmt w:val=\"([^\"]+)\"")
                .matcher(xml);
        while (m.find()) {
            formats.add(m.group(1));
        }
        return formats;
    }
}
