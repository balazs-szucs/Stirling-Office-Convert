package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** PDF notes become structured DOCX footnotes/endnotes: parts, references and texts line up. */
class FootnoteEndnoteStructureTest {

    private static final PDType1Font FONT = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final float PAGE_H = 792f;

    @TempDir Path dir;

    @Test
    void wideGapFootnotesBecomeRealFootnotes() throws Exception {
        Path docx = convert("wide-footnotes", doc -> {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                bodyWithRefs(cs);
                cs.setLineWidth(0.7f);
                cs.moveTo(72, PAGE_H - 700);
                cs.lineTo(250, PAGE_H - 700);
                cs.stroke();
                text(cs, 72, 720, 9, "1. Survey of household spending, 2024 edition, table 4.");
                text(cs, 72, 738, 9, "2. Interview notes, March 2024.");
            }
        });
        Map<String, String> parts = parts(docx);
        String footnotes = parts.get("word/footnotes.xml");
        assertNotNull(footnotes, "docx has a footnotes part");
        assertEquals(2, count(footnotes, "<w:footnote w:id="), "two real footnote entries");
        assertTrue(footnotes.contains("w:type=\"separator\""), "separator convention present");
        assertTrue(footnotes.contains("w:type=\"continuationSeparator\""), "continuation separator convention present");
        assertTrue(footnotes.contains("Survey of household spending"), "first note text kept");
        assertTrue(footnotes.contains("Interview notes"), "second note text kept");
        String body = parts.get("word/document.xml");
        assertEquals(2, count(body, "<w:footnoteReference"), "both references in body");
        assertFalse(body.contains("Survey of household spending"), "note text not duplicated in body");
        assertEquals(refIds(body, "footnoteReference"), noteIds(footnotes, "footnote"),
                "every body reference resolves to a footnote entry");
        assertTrue(parts.get("word/settings.xml").contains("<w:footnotePr>"), "settings carry footnotePr");
        assertTrue(parts.get("word/_rels/document.xml.rels").contains("footnotes.xml"), "document rels link footnotes");
        assertTrue(parts.get("[Content_Types].xml").contains("wordprocessingml.footnotes+xml"),
                "content types declare footnotes");
    }

    @Test
    void endnotesBecomeRealEndnotes() throws Exception {
        Path docx = convert("endnotes", doc -> {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                bodyWithRefs(cs);
                text(cs, 72, 400, 14, "Endnotes");
                text(cs, 72, 430, 9, "1. Survey of household spending, 2024 edition, table 4.");
                text(cs, 72, 448, 9, "2. Interview notes, March 2024.");
            }
        });
        Map<String, String> parts = parts(docx);
        String endnotes = parts.get("word/endnotes.xml");
        assertNotNull(endnotes, "docx has an endnotes part");
        assertEquals(null, parts.get("word/footnotes.xml"), "no footnotes part when only endnotes were found");
        assertEquals(2, count(endnotes, "<w:endnote w:id="), "two real endnote entries");
        assertTrue(endnotes.contains("w:type=\"separator\""), "separator convention present");
        assertTrue(endnotes.contains("w:type=\"continuationSeparator\""), "continuation separator convention present");
        assertTrue(endnotes.contains("Survey of household spending"), "first endnote text kept");
        assertTrue(endnotes.contains("Interview notes"), "second endnote text kept");
        String body = parts.get("word/document.xml");
        assertEquals(2, count(body, "<w:endnoteReference"), "both references in body");
        assertEquals(0, count(body, "<w:footnoteReference"), "endnote references are not footnote references");
        assertFalse(body.contains("Survey of household spending"), "note text not duplicated in body");
        assertTrue(body.contains("Endnotes"), "the Endnotes heading stays in the body");
        assertEquals(refIds(body, "endnoteReference"), noteIds(endnotes, "endnote"),
                "every body reference resolves to an endnote entry");
        assertTrue(parts.get("word/settings.xml").contains("<w:endnotePr>"), "settings carry endnotePr");
        assertTrue(parts.get("word/_rels/document.xml.rels").contains("endnotes.xml"), "document rels link endnotes");
        assertTrue(parts.get("[Content_Types].xml").contains("wordprocessingml.endnotes+xml"),
                "content types declare endnotes");
    }

    @Test
    void footnotesAndEndnotesCoexist() throws Exception {
        Path docx = convert("mixed", doc -> {
            PDPage p1 = new PDPage(PDRectangle.LETTER);
            doc.addPage(p1);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p1)) {
                bodyWithRefs(cs);
                cs.setLineWidth(0.7f);
                cs.moveTo(72, PAGE_H - 700);
                cs.lineTo(250, PAGE_H - 700);
                cs.stroke();
                text(cs, 72, 720, 9, "1. Survey of household spending, 2024 edition, table 4.");
                text(cs, 72, 738, 9, "2. Interview notes, March 2024.");
            }
            PDPage p2 = new PDPage(PDRectangle.LETTER);
            doc.addPage(p2);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p2)) {
                bodyWithRefsSecondPage(cs);
                text(cs, 72, 400, 14, "Endnotes");
                text(cs, 72, 430, 9, "1. Census bulletin number 12, appendix B.");
                text(cs, 72, 448, 9, "2. Field diary, undated notebook.");
            }
        });
        Map<String, String> parts = parts(docx);
        String footnotes = parts.get("word/footnotes.xml");
        String endnotes = parts.get("word/endnotes.xml");
        assertNotNull(footnotes, "footnotes part present");
        assertNotNull(endnotes, "endnotes part present");
        String body = parts.get("word/document.xml");
        assertEquals(refIds(body, "footnoteReference"), noteIds(footnotes, "footnote"), "footnote refs resolve");
        assertEquals(refIds(body, "endnoteReference"), noteIds(endnotes, "endnote"), "endnote refs resolve");
        Set<String> footIds = noteIds(footnotes, "footnote");
        Set<String> endIds = noteIds(endnotes, "endnote");
        assertTrue(footIds.stream().noneMatch(endIds::contains), "footnote and endnote ids are disjoint");
        assertTrue(endnotes.contains("Census bulletin"), "endnote text placed in endnotes part");
        assertTrue(footnotes.contains("Survey of household spending"), "footnote text placed in footnotes part");
        assertFalse(body.contains("Census bulletin"), "endnote text not duplicated in body");
    }

    @Test
    void crossPageEndnotesStayPlainParagraphs() throws Exception {
        Path docx = convert("cross-page", doc -> {
            PDPage p1 = new PDPage(PDRectangle.LETTER);
            doc.addPage(p1);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p1)) {
                bodyWithRefs(cs);
            }
            PDPage p2 = new PDPage(PDRectangle.LETTER);
            doc.addPage(p2);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p2)) {
                text(cs, 72, 80, 14, "Endnotes");
                text(cs, 72, 110, 9, "1. Survey of household spending, 2024 edition, table 4.");
                text(cs, 72, 128, 9, "2. Interview notes, March 2024.");
            }
        });
        Map<String, String> parts = parts(docx);
        assertEquals(null, parts.get("word/endnotes.xml"),
                "references on an earlier page cannot be rewritten, so the notes stay plain");
        String body = parts.get("word/document.xml");
        assertEquals(0, count(body, "<w:endnoteReference"), "no dangling endnote references");
        assertTrue(body.contains("Survey of household spending"), "note text is kept, not lost");
    }

    @Test
    void plainDocumentHasNoNotesPartsAndIsStable() throws Exception {
        PdfMaker maker = doc -> {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, 72, 80, 11, "A plain paragraph with no notes at all in this short document here.");
                text(cs, 72, 97, 11, "Another ordinary line of prose follows it in the same small document.");
            }
        };
        Path first = convert("plain-a", maker);
        Path second = convert("plain-b", maker);
        assertEquals(entries(first), entries(second), "part list is stable across runs");
        assertEquals(parts(first).get("word/document.xml"), parts(second).get("word/document.xml"),
                "document.xml is identical across runs");
        assertFalse(entries(first).contains("word/footnotes.xml"), "no footnotes part without notes");
        assertFalse(entries(first).contains("word/endnotes.xml"), "no endnotes part without notes");
    }

    private interface PdfMaker {
        void make(PDDocument doc) throws IOException;
    }

    private Path convert(String name, PdfMaker maker) throws IOException {
        Path pdf = dir.resolve(name + ".pdf");
        Path docx = dir.resolve(name + ".docx");
        try (PDDocument doc = new PDDocument()) {
            maker.make(doc);
            doc.save(pdf.toFile());
        }
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        return docx;
    }

    private static void bodyWithRefs(PDPageContentStream cs) throws IOException {
        text(cs, 72, 80, 11,
                "The main text discusses revenue growth in detail and cites an external source for the");
        String line = "underlying survey data used in the analysis of household spending patterns here.";
        text(cs, 72, 97, 11, line);
        text(cs, 72 + width(line, 11) + 1, 93, 7, "1");
        text(cs, 72, 155, 11, "Later discussion continues with a second reference mentioned in passing and more");
        String line2 = "ordinary prose follows here today in the final sentence of this short section fully.";
        text(cs, 72, 172, 11, line2);
        text(cs, 72 + width("ordinary prose follows here today", 11), 168, 7, "2");
    }

    // Distinct wording from page one: identical lines on every page would be treated
    // as running header/footer furniture and removed from the body flow.
    private static void bodyWithRefsSecondPage(PDPageContentStream cs) throws IOException {
        text(cs, 72, 80, 11,
                "The closing section revisits earlier claims and adds two further references for the");
        String line = "record of price movements in regional markets during the last quarter shown.";
        text(cs, 72, 97, 11, line);
        text(cs, 72 + width(line, 11) + 1, 93, 7, "1");
        text(cs, 72, 155, 11, "A final remark points back to the opening survey and to the diary kept by the");
        String line2 = "clerk who recorded each interview session during that long winter fully.";
        text(cs, 72, 172, 11, line2);
        text(cs, 72 + width("clerk who recorded each", 11), 168, 7, "2");
    }

    private static void text(PDPageContentStream cs, float x, float topY, float size, String s) throws IOException {
        cs.beginText();
        cs.setFont(FONT, size);
        cs.newLineAtOffset(x, PAGE_H - topY);
        cs.showText(s);
        cs.endText();
    }

    private static float width(String s, float size) throws IOException {
        return FONT.getStringWidth(s) / 1000f * size;
    }

    private static Map<String, String> parts(Path docx) throws IOException {
        Map<String, String> out = new HashMap<>();
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                var e = entries.nextElement();
                if (e.getName().endsWith(".xml") || e.getName().endsWith(".rels")) {
                    out.put(e.getName(), new String(zip.getInputStream(e).readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        return out;
    }

    private static List<String> entries(Path docx) throws IOException {
        List<String> out = new ArrayList<>();
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                out.add(entries.nextElement().getName());
            }
        }
        return out;
    }

    private static Set<String> refIds(String body, String tag) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = Pattern.compile("<w:" + tag + "(?:[^>]*?)w:id=\"(-?\\d+)\"").matcher(body);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    private static Set<String> noteIds(String part, String tag) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = Pattern.compile("<w:" + tag + " w:id=\"(-?\\d+)\"").matcher(part);
        while (m.find()) {
            out.add(m.group(1));
        }
        out.remove("-1");
        out.remove("0");
        return out;
    }

    private static int count(String s, String needle) {
        int n = 0;
        for (int i = s.indexOf(needle); i >= 0; i = s.indexOf(needle, i + 1)) {
            n++;
        }
        return n;
    }
}
