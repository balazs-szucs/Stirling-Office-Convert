package stirling.software.officeconvert.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.Picture;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Table;

class MarkdownBlocksTest {

    private static final RunStyle MONO = new RunStyle("Courier New", 10, false, false, false, false, 0, -1, 0, false);

    private static final RunStyle PLAIN = new RunStyle("Arial", 10, false, false, false, false, 0, -1, 0, false);

    private static Paragraph paragraph(String text, RunStyle style) {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text(text, style, null, -1));
        return p;
    }

    private static String write(Paragraph... paragraphs) throws IOException {
        MarkdownBlocks blocks = new MarkdownBlocks(null);
        StringBuilder sb = new StringBuilder();
        for (Paragraph p : paragraphs) {
            blocks.paragraph(sb, p);
        }
        blocks.flush(sb);
        return sb.toString();
    }

    @Test
    void monospaceRunsBecomeOneIndentedCodeBlock() throws IOException {
        MarkdownBlocks blocks = new MarkdownBlocks(null);
        StringBuilder sb = new StringBuilder();
        String[][] lines = {{"server:", "0"}, {"port: 8080", "12"}, {"name: `x`", "12"}};
        for (String[] l : lines) {
            Paragraph p = new Paragraph();
            p.indentLeft = Float.parseFloat(l[1]);
            p.inlines.add(new Inline.Text(l[0], MONO, null, -1));
            blocks.paragraph(sb, p);
        }
        Paragraph after = new Paragraph();
        after.inlines.add(new Inline.Text("Plain *text*", new RunStyle("Arial", 10, false, false, false, false, 0, -1, 0, false), null, -1));
        blocks.paragraph(sb, after);
        assertEquals("```\nserver:\n  port: 8080\n  name: `x`\n```\n\nPlain \\*text\\*", sb.toString());
    }

    @Test
    void monospaceDocumentsStayParagraphs() throws IOException {
        MarkdownBlocks blocks = new MarkdownBlocks(null);
        blocks.bodyFont("Courier New");
        StringBuilder sb = new StringBuilder();
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text("INT. OFFICE - NIGHT", MONO, null, -1));
        blocks.paragraph(sb, p);
        assertEquals("`INT. OFFICE - NIGHT`", sb.toString());
    }

    @Test
    void textStaysLiteral() {
        assertEquals("&amp;copy; \\*x\\* a\\|b &lt;i>", MarkdownBlocks.escape("&copy; *x* a|b <i>"));
    }

    @Test
    void codeSpansOutlastTheirBackticksAndPipes() throws IOException {
        Table t = new Table();
        Table.Row row = new Table.Row();
        for (String text : new String[] {"c", "p|q ``x`` y"}) {
            Table.Cell cell = new Table.Cell();
            Paragraph p = new Paragraph();
            p.inlines.add(new Inline.Text(text, MONO, null, -1));
            cell.paragraphs.add(p);
            row.cells.add(cell);
        }
        t.rows.add(row);
        StringBuilder sb = new StringBuilder();
        new MarkdownBlocks(null).table(sb, t);
        // No header-flagged row: an empty header is synthesized (see
        // tableWithoutHeaderRowSynthesizesEmptyHeader) and this row is body.
        assertEquals("|  |  |\n| --- | --- |\n| `c` | ```p\\|q ``x`` y``` |", sb.toString());
    }

    @Test
    void boldRunsThatDifferOnlyInColourStayOneStrongSpan() throws IOException {
        RunStyle bold = new RunStyle("Arial", 10, true, false, false, false, 0, -1, 0, false);
        RunStyle red = new RunStyle("Arial", 10, true, false, false, false, 0xFF0000, -1, 0, false);
        Paragraph p = paragraph("Total", bold);
        p.inlines.add(new Inline.Text("due", red, null, -1));
        assertEquals("**Totaldue**", write(p));
    }

    @Test
    void codeInATextBoxStaysBeforeTheParagraphItFloatsAbove() throws IOException {
        Paragraph box = paragraph("x = 1", MONO);
        Paragraph p = paragraph("After the box", PLAIN);
        p.sourceBottom = 100;
        p.inlines.add(0, new Inline.TextBox(0, 10, 100, 20, -1, 0, 0, 0, java.util.List.of(box), -1, 0, false, false));
        assertEquals("```\nx = 1\n```\n\nAfter the box", write(p));
    }

    @Test
    void pipesOutsideTablesCannotStartATable() throws IOException {
        Paragraph p = paragraph("a | b", PLAIN);
        p.inlines.add(new Inline.Break());
        p.inlines.add(new Inline.Text(":-- | --:", PLAIN, null, -1));
        assertEquals("a \\| b  \n:-- \\| --:", write(p));
    }

    @Test
    void trailingHashStaysInTheHeading() throws IOException {
        Paragraph p = paragraph("Fix for issue #", PLAIN);
        p.style = "Heading2";
        assertEquals("## Fix for issue \\#", write(p));
    }

    @Test
    void listItemTextIsNotReadAsBlockSyntax() throws IOException {
        Paragraph p = paragraph("# of items", PLAIN);
        p.list = new Paragraph.ListRef(1, 0);
        assertEquals(MarkdownBlocks.MARK + "L1:0" + MarkdownBlocks.MARK + " \\# of items", write(p));
    }

    private static Paragraph listItem(String text, int level) {
        Paragraph p = paragraph(text, PLAIN);
        p.list = new Paragraph.ListRef(1, level);
        return p;
    }

    private static String writeTable(Table t) throws IOException {
        StringBuilder sb = new StringBuilder();
        new MarkdownBlocks(null).table(sb, t);
        return sb.toString();
    }

    private static Table.Cell cell(String text) {
        Table.Cell c = new Table.Cell();
        c.paragraphs.add(paragraph(text, PLAIN));
        return c;
    }

    private static Table.Row row(Table.Cell... cells) {
        Table.Row r = new Table.Row();
        r.cells.addAll(java.util.List.of(cells));
        return r;
    }

    @Test
    void nestedListItemsIndentFourSpacesPerLevel() throws IOException {
        Paragraph broken = listItem("line1", 1);
        broken.inlines.add(new Inline.Break());
        broken.inlines.add(new Inline.Text("line2", PLAIN, null, -1));
        String m = MarkdownBlocks.MARK + "L1:";
        assertEquals(m + "0" + MarkdownBlocks.MARK + " level0\n"
                + "    " + m + "1" + MarkdownBlocks.MARK + " level1\n"
                + "        " + m + "2" + MarkdownBlocks.MARK + " level2\n"
                + "    " + m + "1" + MarkdownBlocks.MARK + " line1  \n"
                + "      line2", write(listItem("level0", 0), listItem("level1", 1), listItem("level2", 2), broken));
    }

    @Test
    void underlinedRunsStayUnderlinedAndDoNotMergeWithPlainRuns() throws IOException {
        RunStyle boldUnderline = new RunStyle("Arial", 10, true, false, true, false, -1, -1, 0, false);
        RunStyle underline = new RunStyle("Arial", 10, false, false, true, false, -1, -1, 0, false);
        Paragraph p = paragraph("bu ", boldUnderline);
        p.inlines.add(new Inline.Text("plain", PLAIN, null, -1));
        p.inlines.add(new Inline.Text(" u2", underline, null, -1));
        assertEquals("<u>**bu**</u> plain <u>u2</u>", write(p));
    }

    @Test
    void supSubStrikeAndUnderlineCompose() throws IOException {
        Paragraph p = paragraph("sup ", new RunStyle("Arial", 10, false, false, false, false, -1, -1, 1, false));
        p.inlines.add(new Inline.Text("sub ", new RunStyle("Arial", 10, false, false, false, false, -1, -1, -1, false), null, -1));
        p.inlines.add(new Inline.Text("del ", new RunStyle("Arial", 10, false, false, false, true, -1, -1, 0, false), null, -1));
        p.inlines.add(new Inline.Text("ins", new RunStyle("Arial", 10, false, false, true, false, -1, -1, 0, false), null, -1));
        assertEquals("<sup>sup</sup> <sub>sub</sub> ~~del~~ <u>ins</u>", write(p));
    }

    @Test
    void fragmentAndPageLinksStayLinks() throws IOException {
        Paragraph p = paragraph("a b", PLAIN);
        p.inlines.set(0, new Inline.Text("a b", PLAIN, "https://ex.com/a b(c)", -1));
        p.inlines.add(new Inline.Text(" frag", PLAIN, "#sec-1", -1));
        p.inlines.add(new Inline.Text(" pg", PLAIN, null, 2));
        assertEquals("[a b](https://ex.com/a%20b%28c%29) [frag](#sec-1) [pg](#_Pg3)", write(p));
    }

    @Test
    void pictureAltSurvivesWhenThePictureCannotBePlaced() throws IOException {
        Picture pic = new Picture(new Picture.MediaRef("p.png", "image/png", 1, 1), 10, 10);
        pic.description = "alt [x]";
        pic.fromParagraph = true;
        Paragraph p = paragraph("before ", PLAIN);
        p.inlines.add(new Inline.Image(pic));
        p.inlines.add(new Inline.Text(" after", PLAIN, null, -1));
        assertEquals("before alt \\[x\\] after", write(p));
    }

    @Test
    void quoteStyleParagraphsBecomeBlockquotes() throws IOException {
        Paragraph p = paragraph("line1", PLAIN);
        p.style = "Quote";
        p.inlines.add(new Inline.Break());
        p.inlines.add(new Inline.Text("line2", PLAIN, null, -1));
        assertEquals("> line1  \n> line2", write(p));
    }

    @Test
    void tableWithoutHeaderRowSynthesizesEmptyHeader() throws IOException {
        Table t = new Table();
        t.rows.add(row(cell("h1"), cell("h2")));
        t.rows.add(row(cell("a"), cell("b")));
        assertEquals("|  |  |\n| --- | --- |\n| h1 | h2 |\n| a | b |", writeTable(t));
    }

    @Test
    void extraHeaderRowsFlattenToBodyAndColspanFlattens() throws IOException {
        Table t = new Table();
        Table.Row head = row(cell("Head"), cell("H2"));
        head.header = true;
        Table.Row sub = row(cell("SubH1"), cell("SubH2"));
        sub.header = true;
        Table.Cell span = cell("spans2");
        span.gridSpan = 2;
        t.rows.add(head);
        t.rows.add(sub);
        t.rows.add(row(span));
        t.rows.add(row(cell("x"), cell("y")));
        assertEquals("| Head | H2 |\n| --- | --- |\n| SubH1 | SubH2 |\n| spans2 |   |\n| x | y |", writeTable(t));
    }

    @Test
    void tableNestedInCellFlattensIntoCellText() throws IOException {
        Table inner = new Table();
        inner.rows.add(row(cell("in1"), cell("in2")));
        Table.Cell outer = cell("outer");
        outer.tables.add(new Table.Nested(1, inner));
        Table t = new Table();
        t.rows.add(row(outer));
        assertEquals("|  |\n| --- |\n| outer<br>in1<br>in2 |", writeTable(t));
    }

    @Test
    void longCodeListingsAreWrittenAsTheyGo() throws IOException {
        MarkdownBlocks blocks = new MarkdownBlocks(null);
        StringBuilder sb = new StringBuilder();
        String line = "x".repeat(99);
        for (int i = 0; i < 20_000 && sb.isEmpty(); i++) {
            blocks.paragraph(sb, paragraph(line, MONO));
        }
        assertTrue(sb.toString().startsWith("```\n" + line + "\n"), sb.length() + " chars written");
    }
}
