package stirling.software.officeconvert.odt;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToOdt;
import stirling.software.officeconvert.model.Block;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;
import stirling.software.officeconvert.model.Table;

class OdtStyleInternTest {

    @TempDir Path dir;

    private static RunStyle base() {
        return new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false);
    }

    private static RunStyle bold() {
        return new RunStyle("Arial", 11, true, false, false, false, 0, -1, 0, false);
    }

    private static RunStyle redItalic() {
        return new RunStyle("Arial", 11, false, true, false, false, 0xC00000, -1, 0, false);
    }

    private static RunStyle timesUnderline() {
        return new RunStyle("Times New Roman", 12, false, false, true, false, 0, -1, 0, false);
    }

    private static Section section() {
        Section s = new Section();
        s.pageWidth = 612;
        s.pageHeight = 792;
        s.marginTop = s.marginBottom = s.marginLeft = s.marginRight = 72;
        s.headerDistance = s.footerDistance = 36;
        return s;
    }

    private static Map<String, byte[]> entries(byte[] zip) throws IOException {
        Map<String, byte[]> parts = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                parts.put(e.getName(), in.readAllBytes());
            }
        }
        return parts;
    }

    private static String contentOf(List<Block> blocks, StyleSheet sheet, Numbering numbering) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OdtWriter w = new OdtWriter(out, false)) {
            w.begin(sheet, null);
            for (Block b : blocks) {
                w.block(b);
            }
            w.finish(section(), null, numbering, sheet, "Interned", "Tester");
        }
        return new String(entries(out.toByteArray()).get("content.xml"), StandardCharsets.UTF_8);
    }

    private static List<String> groups(String xml, String regex) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile(regex).matcher(xml);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    private static List<String> textDefs(String content) {
        return groups(content, "<style:style style:name=\"(T\\d+)\" style:family=\"text\">");
    }

    private static List<String> spanRefs(String content) {
        return groups(content, "<text:span text:style-name=\"(T\\d+)\"");
    }

    // Many paragraphs/spans sharing a handful of run styles (fresh, equal
    // RunStyle instances per span): one text def per shared style, named in
    // first-seen order, every span referencing it. Paragraph defs: the first
    // paragraph is "own" (first in its section, settle() may mutate it) and
    // stays distinct; the identical rest share one interned def.
    @Test
    void manySharedSpansInternOnceInFirstSeenOrder() throws Exception {
        List<Block> blocks = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            Paragraph p = new Paragraph();
            p.spaceAfter = 4;
            p.lineRule = Paragraph.LineRule.EXACT;
            p.lineHeight = 13.2f;
            p.inlines.add(new Inline.Text("plain ", base(), null, -1));
            p.inlines.add(new Inline.Text("bold ", bold(), null, -1));
            p.inlines.add(new Inline.Text("red ", redItalic(), null, -1));
            p.inlines.add(new Inline.Text("plain ", base(), null, -1));
            p.inlines.add(new Inline.Text("bold ", bold(), null, -1));
            p.inlines.add(new Inline.Text("times", timesUnderline(), null, -1));
            blocks.add(p);
        }
        String content = contentOf(blocks, new StyleSheet(base()), new Numbering());
        assertEquals(List.of("T1", "T2", "T3"), textDefs(content));
        List<String> refs = spanRefs(content);
        assertEquals(240, refs.size());
        assertEquals(List.of("T1", "T2", "T1", "T3"), refs.subList(0, 4));
        assertEquals(120, refs.stream().filter("T1"::equals).count());
        assertEquals(60, refs.stream().filter("T2"::equals).count());
        assertEquals(60, refs.stream().filter("T3"::equals).count());

        assertEquals(List.of("P1", "P2"), groups(content,
                "<style:style style:name=\"(P\\d+)\" style:family=\"paragraph\""));
        List<String> paraRefs = groups(content, "<text:p text:style-name=\"(P\\d+)\"");
        assertEquals(60, paraRefs.size());
        assertEquals("P1", paraRefs.getFirst());
        assertTrue(paraRefs.subList(1, 60).stream().allMatch("P2"::equals), paraRefs.toString());
    }

    // Control: genuinely distinct run styles must not be merged.
    @Test
    void distinctRunStylesGetDistinctDefsInOrder() throws Exception {
        Paragraph p = new Paragraph();
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            RunStyle s = new RunStyle("Arial", 11, false, false, false, false, 0x100000 + i * 0x010101, -1, 0, false);
            p.inlines.add(new Inline.Text("colour" + i + " ", s, null, -1));
            expected.add("T" + (i + 1));
        }
        String content = contentOf(List.of(p), new StyleSheet(base()), new Numbering());
        assertEquals(expected, textDefs(content));
        assertEquals(expected, spanRefs(content));
    }

    // Non-western text serialises language/font props from the text census,
    // so it must not reuse the western entry for the same (style, base).
    @Test
    void nonWesternSpansKeepTheirOwnLanguageProps() throws Exception {
        RunStyle red = new RunStyle("Arial", 11, false, false, false, false, 0xC00000, -1, 0, false);
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text("plain english words ", red, null, -1));
        p.inlines.add(new Inline.Text("\u05E9\u05DC\u05D5\u05DD \u05E2\u05D5\u05DC\u05DD \u05D8\u05D5\u05D1 ", red, null, -1));
        p.inlines.add(new Inline.Text("\u05EA\u05D5\u05D3\u05D4 \u05E8\u05D1\u05D4 \u05DC\u05DA ", red, null, -1));
        p.inlines.add(new Inline.Text("more english words ", red, null, -1));
        p.inlines.add(new Inline.Text("\u4E2D\u6587\u6587\u672C\u5185\u5BB9", red, null, -1));
        String content = contentOf(List.of(p), new StyleSheet(base()), new Numbering());
        assertEquals(List.of("T1", "T2", "T3"), textDefs(content));
        assertEquals(List.of("T1", "T2", "T2", "T1", "T3"), spanRefs(content));
        assertNotEquals(spanRefs(content).get(0), spanRefs(content).get(1));
        Matcher m = Pattern.compile("<style:style style:name=\"T2\"[^>]*>(.*?)</style:style>").matcher(content);
        assertTrue(m.find(), content);
        assertTrue(m.group(1).contains("style:language-complex=\"he\""), m.group(0));
        assertTrue(m.group(1).contains("style:country-complex=\"IL\""), m.group(0));
    }

    // List and table shapes: repeated list paragraphs share a paragraph def,
    // repeated identical tables share table/column/row/cell defs, and empty
    // cells share the single empty-paragraph def.
    @Test
    void listAndTableShapesIntern() throws Exception {
        StyleSheet sheet = new StyleSheet(base());
        sheet.use("ListParagraph", base());
        Numbering numbering = new Numbering();
        numbering.create();
        List<Block> blocks = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            Paragraph p = new Paragraph();
            p.style = "ListParagraph";
            p.list = new Paragraph.ListRef(1, 0);
            p.indentLeft = 36;
            p.indentFirst = -18;
            p.spaceAfter = 4;
            p.lineRule = Paragraph.LineRule.EXACT;
            p.lineHeight = 13.2f;
            p.inlines.add(new Inline.Text("item ", base(), null, -1));
            p.inlines.add(new Inline.Text("bold", bold(), null, -1));
            blocks.add(p);
        }
        for (int t = 0; t < 12; t++) {
            blocks.add(table());
        }
        String content = contentOf(blocks, sheet, numbering);

        assertEquals(List.of("T1"), textDefs(content));
        assertEquals(List.of("P1", "P2", "P3", "P4"),
                groups(content, "<style:style style:name=\"(P\\d+)\" style:family=\"paragraph\""));
        assertEquals(List.of("Tbl1"), groups(content,
                "<style:style style:name=\"(Tbl\\d+)\" style:family=\"table\">"));
        assertEquals(List.of("Col1", "Col2", "Col3"), groups(content,
                "<style:style style:name=\"(Col\\d+)\" style:family=\"table-column\">"));
        assertEquals(List.of("Row1"), groups(content,
                "<style:style style:name=\"(Row\\d+)\" style:family=\"table-row\">"));
        assertEquals(List.of("Cell1"), groups(content,
                "<style:style style:name=\"(Cell\\d+)\" style:family=\"table-cell\">"));
        assertEquals(12, groups(content, "<table:table [^>]*table:style-name=\"(Tbl1)\"").size());
        // 12 tables x 2 empty cells, all on the one empty-paragraph def (P4).
        assertEquals(24, groups(content, "<text:p text:style-name=\"(P4)\"/>").size());
        // Filled cells: 12 tables x 7 filled cells on the shared cell para def (P3).
        assertEquals(84, groups(content, "<text:p text:style-name=\"(P3)\">").size());
    }

    private static Table table() {
        Table t = new Table();
        t.columnWidths.addAll(List.of(100f, 120f, 140f));
        Table.Border line = new Table.Border(0.5f, 0);
        for (int r = 0; r < 3; r++) {
            Table.Row row = new Table.Row();
            row.height = 14;
            row.header = r == 0;
            for (int c = 0; c < 3; c++) {
                Table.Cell cell = new Table.Cell();
                cell.top = cell.bottom = cell.left = cell.right = line;
                if (!((r == 1 && c == 2) || (r == 2 && c == 0))) {
                    Paragraph p = new Paragraph();
                    p.inlines.add(new Inline.Text("cell text", base(), null, -1));
                    cell.paragraphs.add(p);
                }
                row.cells.add(cell);
            }
            t.rows.add(row);
        }
        return t;
    }

    // Committed synth trio: converting input.pdf reproduces output.odt's
    // content.xml and styles.xml byte for byte (meta.xml carries timestamps).
    @Test
    void synthPdfTrioMatchesCommittedOutput() throws Exception {
        byte[] pdf = resource("/synth/odt-styles/input.pdf");
        byte[] expected = resource("/synth/odt-styles/output.odt");
        assertNotNull(pdf);
        assertNotNull(expected);
        Path in = dir.resolve("input.pdf");
        Files.write(in, pdf);
        Path out = dir.resolve("output.odt");
        PdfToOdt.convert(in, out, PdfToDocx.Options.defaults());
        Map<String, byte[]> actual = entries(Files.readAllBytes(out));
        Map<String, byte[]> want = entries(expected);
        assertArrayEquals(want.get("content.xml"), actual.get("content.xml"));
        assertArrayEquals(want.get("styles.xml"), actual.get("styles.xml"));
        String content = new String(actual.get("content.xml"), StandardCharsets.UTF_8);
        List<String> spans = spanRefs(content);
        List<String> defs = textDefs(content);
        assertEquals(List.of("T1", "T2", "T3", "T4"), defs);
        assertEquals(29, spans.size());
        assertTrue(spans.size() > defs.size() * 4, spans.size() + " spans vs " + defs);
        // Both ruled grids share the one table style.
        assertEquals(2, groups(content, "<table:table [^>]*table:style-name=\"(Tbl1)\"").size());
    }

    private static byte[] resource(String name) throws IOException {
        try (var in = OdtStyleInternTest.class.getResourceAsStream(name)) {
            assertNotNull(in, name);
            return in.readAllBytes();
        }
    }
}
