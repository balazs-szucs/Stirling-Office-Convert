package stirling.software.officeconvert.rtf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;
import stirling.software.officeconvert.sink.SampleDocument;

class RtfWriterTest {

    private static String convert() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (RtfWriter w = new RtfWriter(out)) {
            SampleDocument.write(w);
        }
        return out.toString(StandardCharsets.US_ASCII);
    }

    private static int count(String s, String regex) {
        Matcher m = Pattern.compile(regex).matcher(s);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    @Test
    void groupsBalanceAndTheTextIsAscii() throws IOException {
        String rtf = convert();
        assertTrue(rtf.startsWith("{\\rtf1\\ansi"));
        int depth = 0;
        for (int i = 0; i < rtf.length(); i++) {
            char c = rtf.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                assertTrue(depth >= 0, "closed a group never opened at " + i);
            }
            assertTrue(c < 0x80, "non-ASCII byte at " + i);
        }
        assertEquals(0, depth);
        assertTrue(rtf.contains("\\u1513?\\u1500?\\u1493?\\u1501?"), "Hebrew as Unicode control words");
        assertTrue(rtf.contains("\\rtlch"), "right-to-left text marked as such");
    }

    @Test
    void writesTablesListsNotesAndPictures() throws IOException {
        String rtf = convert();
        assertTrue(rtf.contains("{\\fonttbl{\\f0\\fswiss\\fcharset0\\fprq2 Arial;}"));
        assertEquals(6, count(rtf, "\\\\trowd"), "each row defined before its cells and again at its end");
        assertTrue(rtf.contains("\\clvmgf") && rtf.contains("\\clvmrg"), "vertical merge");
        assertTrue(rtf.contains("\\cellx4400"), "the header cell spans two columns: 100 + 120 points, in twips");
        assertTrue(rtf.contains("\\trhdr"));
        assertTrue(rtf.contains("{\\*\\listtable") && rtf.contains("\\levelstartat3"));
        assertTrue(rtf.contains("\\ls1\\ilvl1"));
        assertTrue(rtf.contains("\\chftn{\\footnote ") && rtf.contains("The note text."));
        assertTrue(rtf.contains("\\pngblip"));
        assertTrue(rtf.contains("{\\sp{\\sn shapeType}{\\sv 202}}"), "text box");
        assertTrue(rtf.contains("{\\sp{\\sn txflTextFlow}{\\sv 3}}"), "turned text flows top to bottom");
        assertTrue(rtf.contains("\\shpbypara") && rtf.contains("{\\sp{\\sn posrelv}{\\sv 2}}"), "riding shape");
        assertTrue(rtf.contains("HYPERLINK \"https://example.com/a?b=1&c=2\""));
        assertTrue(rtf.contains("\\tqr\\tldot\\tx4000"));
        assertTrue(rtf.contains("{\\*\\bkmkstart _Pg1}"));
    }

    @Test
    void backdropRectangleBecomesParagraphShading() throws IOException {
        RunStyle body = SampleDocument.BODY;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (RtfWriter w = new RtfWriter(out)) {
            StyleSheet styles = new StyleSheet(body);
            w.begin(styles, null);
            Paragraph highlighted = new Paragraph();
            highlighted.textWidth = 180;
            highlighted.lineRule = Paragraph.LineRule.EXACT;
            highlighted.lineHeight = 14;
            highlighted.inlines.addFirst(new Inline.Shape(72, 2, 300, 20, 0xFFFF00).riding(2));
            highlighted.inlines.add(new Inline.Text("Highlighted words", body, null, -1));
            w.block(highlighted);
            Paragraph panel = new Paragraph();
            panel.textWidth = 230;
            panel.lineRule = Paragraph.LineRule.EXACT;
            panel.lineHeight = 14;
            panel.inlines.addFirst(new Inline.Shape(66, 2, 474, 44, 0xDCE6F1).riding(2));
            panel.inlines.add(new Inline.Text("Panel text", body, null, -1));
            w.block(panel);
            Paragraph ruled = new Paragraph();
            ruled.textWidth = 180;
            ruled.lineRule = Paragraph.LineRule.EXACT;
            ruled.lineHeight = 14;
            ruled.inlines.addFirst(new Inline.Shape(72, 13, 300, 1.5f, 0x000000).riding(13));
            ruled.inlines.add(new Inline.Text("Text over a thin rule", body, null, -1));
            w.block(ruled);
            Section section = SampleDocument.section(1);
            Paragraph end = new Paragraph();
            end.endsSection = section;
            w.block(end);
            w.finish(section, null, new Numbering(), styles, "", "");
        }
        String rtf = out.toString(StandardCharsets.US_ASCII);
        assertTrue(rtf.contains("\\chcbpat"), "tight backdrop rectangle became run highlight: " + rtf);
        assertTrue(rtf.contains("\\cbpat"), "wide backdrop panel became paragraph shading: " + rtf);
        assertTrue(rtf.contains("Highlighted words"));
        assertEquals(1, count(rtf, "\\\\shpinst"), "only the thin rule remains a shape");
    }

    @Test
    void doubleBordersStayDouble() throws IOException {
        RunStyle body = SampleDocument.BODY;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (RtfWriter w = new RtfWriter(out)) {
            StyleSheet styles = new StyleSheet(body);
            w.begin(styles, null);
            Paragraph ruled = new Paragraph();
            ruled.borderBottom = 1.5f;
            ruled.borderBottomRgb = 0xC00000;
            ruled.borderBottomDouble = true;
            ruled.inlines.add(new Inline.Text("Double ruled heading", body, null, -1));
            w.block(ruled);
            stirling.software.officeconvert.model.Table table = new stirling.software.officeconvert.model.Table();
            table.columnWidths.addAll(java.util.List.of(200f));
            stirling.software.officeconvert.model.Table.Row row = new stirling.software.officeconvert.model.Table.Row();
            row.height = 20;
            stirling.software.officeconvert.model.Table.Cell cell = new stirling.software.officeconvert.model.Table.Cell();
            cell.top = cell.bottom = cell.left = cell.right =
                    new stirling.software.officeconvert.model.Table.Border(1.5f, 0x0000FF, true);
            Paragraph cellText = new Paragraph();
            cellText.inlines.add(new Inline.Text("Cell", body, null, -1));
            cell.paragraphs.add(cellText);
            row.cells.add(cell);
            table.rows.add(row);
            w.block(table);
            Section section = SampleDocument.section(1);
            Paragraph end = new Paragraph();
            end.endsSection = section;
            w.block(end);
            w.finish(section, null, new Numbering(), styles, "", "");
        }
        String rtf = out.toString(StandardCharsets.US_ASCII);
        assertTrue(count(rtf, "\\\\brdrdb") >= 5, "paragraph and cell double borders: " + rtf);
        assertTrue(rtf.contains("\\brdrw10"), "double borders use a third of the width, like DOCX");
    }

    @Test
    void runBorderBecomesCharacterBorder() throws IOException {
        RunStyle body = SampleDocument.BODY;
        RunStyle bordered = new RunStyle(body.font(), body.size(), true, false, false, false, 0xC00000, -1, 0,
                false, 0f, 100, false, 0xC00000, 0f, null);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (RtfWriter w = new RtfWriter(out)) {
            StyleSheet styles = new StyleSheet(body);
            w.begin(styles, null);
            Paragraph p = new Paragraph();
            p.inlines.add(new Inline.Text("boxed", bordered, null, -1));
            w.block(p);
            Section section = SampleDocument.section(1);
            Paragraph end = new Paragraph();
            end.endsSection = section;
            w.block(end);
            w.finish(section, null, new Numbering(), styles, "", "");
        }
        String rtf = out.toString(StandardCharsets.US_ASCII);
        assertEquals(4, count(rtf, "\\\\chbrdr[tlbr]"), "character border on all four sides");
        assertTrue(rtf.contains("\\chbrdrb\\brdrs\\brdrw10\\brsp20\\brdrcf"), "bottom character border: " + rtf);
    }

    @Test
    void sectionsOpenWithTheirPropertiesAndCloseWithSect() throws IOException {
        String rtf = convert();
        assertEquals(2, count(rtf, "\\\\sect\\n"), "two sections end before the last");
        assertEquals(3, count(rtf, "\\\\sectd"));
        assertTrue(rtf.contains("\\sbknone\\pgwsxn12240"), "continuous section");
        assertTrue(rtf.contains("\\cols2\\colsx360"));
        assertTrue(rtf.contains("{\\header ") && rtf.contains("{\\footer ") && rtf.contains(" NUMPAGES "));
        assertTrue(rtf.contains("\\column "));
        assertTrue(rtf.indexOf("{\\header ") < rtf.indexOf("Annual"), "the running header precedes the body");
    }
}
