package stirling.software.officeconvert.latex;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Table;

class LatexBlocksTest {

    private static final RunStyle PLAIN = new RunStyle("Arial", 10, false, false, false, false, 0, -1, 0, false);
    private static final RunStyle MONO = new RunStyle("Courier New", 10, false, false, false, false, 0, -1, 0, false);

    private static Paragraph paragraph(String text, RunStyle style) {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text(text, style, null, -1));
        return p;
    }

    private static String write(Paragraph... paragraphs) throws IOException {
        LatexBlocks blocks = new LatexBlocks(null, true);
        StringBuilder sb = new StringBuilder();
        for (Paragraph p : paragraphs) {
            blocks.paragraph(sb, p);
        }
        blocks.finishList(sb);
        return sb.toString();
    }

    @Test
    void textSpecialsAreEscaped() {
        assertEquals("50\\% \\& \\$7 rose\\_wide \\#tag \\{x\\} \\textasciitilde{}ok "
                + "\\textasciicircum{}up \\textbackslash{}end",
                LatexBlocks.escape("50% & $7 rose_wide #tag {x} ~ok ^up \\end", false));
    }

    @Test
    void pipesAnglesAndQuotesBecomeTextCommands() {
        assertEquals("a\\textbar{}b \\textless{}tag\\textgreater{} ''q''",
                LatexBlocks.escape("a|b <tag> \"q\"", false));
    }

    @Test
    void mathSymbolsInTextBecomeInlineMath() {
        String tex = LatexBlocks.escape("α ≤ ∑x √y ≠", false);
        assertEquals("$\\alpha{}$ $\\le{}$ $\\sum{}$x $\\sqrt{y}$ $\\ne{}$", tex);
    }

    @Test
    void mathSymbolsInMathStayBareCommands() {
        assertEquals("\\alpha{} \\le{} \\sqrt{x} \\in{}",
                LatexBlocks.escapeMath("α ≤ √x ∈"));
    }

    @Test
    void unicodePunctuationBecomesTexLigatures() {
        assertEquals("``q'' -- dash --- x\\ldots{}", LatexBlocks.escape("“q” – dash — x…", false));
    }

    @Test
    void fractionGlyphsBecomeFractions() {
        assertEquals("$\\frac{1}{2}$", LatexBlocks.escape("½", false));
        assertEquals("\\frac{1}{2}", LatexBlocks.escapeMath("½"));
    }

    @Test
    void boldItalicAndMonoRunsAreWrapped() throws IOException {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text("bold ", new RunStyle("Arial", 10, true, false, false, false, 0, -1, 0, false), null, -1));
        p.inlines.add(new Inline.Text("ital ", new RunStyle("Arial", 10, false, true, false, false, 0, -1, 0, false), null, -1));
        p.inlines.add(new Inline.Text("mono", MONO, null, -1));
        String tex = write(p);
        // mono is inline here because the paragraph also carries non-mono runs
        assertTrue(tex.contains("\\textbf{bold}"), tex);
        assertTrue(tex.contains("\\textit{ital}"), tex);
        assertTrue(tex.contains("\\texttt{mono}"), tex);
    }

    @Test
    void smallCapsRunsBecomeTextsc() throws IOException {
        RunStyle sc = new RunStyle("Trajan", 10, false, false, false, false, 0, -1, 0, false, 0f, 100, true);
        String tex = write(paragraph("Small Caps", sc));
        assertEquals("\\textsc{Small Caps}", tex);
    }

    @Test
    void superscriptRunsBecomeTextSuperscript() throws IOException {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text("x", PLAIN, null, -1));
        p.inlines.add(new Inline.Text("2", PLAIN.withVertAlign(1), null, -1));
        assertTrue(write(p).contains("x\\textsuperscript{2}"), write(p));
    }

    @Test
    void mathRunsGroupIntoInlineMathWithScripts() throws IOException {
        Paragraph p = new Paragraph();
        RunStyle math = PLAIN.withMath("M");
        p.inlines.add(new Inline.Text("x", math, null, -1));
        p.inlines.add(new Inline.Text("2", math.withVertAlign(1), null, -1));
        p.inlines.add(new Inline.Text("i", math.withVertAlign(-1), null, -1));
        p.inlines.add(new Inline.Text(" + y", math, null, -1));
        String tex = write(p);
        assertEquals("$x^{2}_{i} + y$", tex);
    }

    @Test
    void titleIsCollectedAndHeadingsBecomeSections() throws IOException {
        Paragraph title = paragraph("Quarterly Report", PLAIN);
        title.style = "Title";
        Paragraph h1 = paragraph("Dataset", PLAIN);
        h1.style = "Heading1";
        Paragraph h2 = paragraph("Methods", PLAIN);
        h2.style = "Heading2";
        Paragraph h3 = paragraph("Detail", PLAIN);
        h3.style = "Heading3";
        LatexBlocks blocks = new LatexBlocks(null, true);
        StringBuilder sb = new StringBuilder();
        for (Paragraph p : new Paragraph[] {title, h1, h2, h3}) {
            blocks.paragraph(sb, p);
        }
        assertEquals("Quarterly Report", blocks.title());
        String tex = sb.toString();
        assertTrue(tex.contains("\\section{Dataset}"), tex);
        assertTrue(tex.contains("\\subsection{Methods}"), tex);
        assertTrue(tex.contains("\\subsubsection{Detail}"), tex);
        assertFalse(tex.contains("\\title{Quarterly Report}"), tex);
    }

    @Test
    void externalLinksBecomeHrefAndInternalLinksBecomeHyperlink() throws IOException {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text("site", PLAIN, "https://example.com/a?x=1&y=2#frag", -1));
        p.inlines.add(new Inline.Text(" jump", PLAIN, "#sec-1.2", -1));
        String tex = write(p);
        assertTrue(tex.contains("\\href{https://example.com/a?x=1&y=2\\#frag}{site}"), tex);
        assertTrue(tex.contains("\\hyperlink{sec-1_2}{jump}"), tex);
    }

    @Test
    void tableCellsEscapeAndSpansBecomeMulticolumn() throws IOException {
        Table t = new Table();
        Table.Row head = new Table.Row();
        Table.Cell wide = new Table.Cell();
        wide.gridSpan = 2;
        wide.paragraphs.add(paragraph("Sales $ & tax", PLAIN));
        head.cells.add(wide);
        Table.Row body = new Table.Row();
        Table.Cell a = new Table.Cell();
        a.paragraphs.add(paragraph("North", PLAIN));
        Table.Cell b = new Table.Cell();
        b.paragraphs.add(paragraph("1,200", PLAIN));
        body.cells.add(a);
        body.cells.add(b);
        t.rows.add(head);
        t.rows.add(body);
        StringBuilder sb = new StringBuilder();
        new LatexBlocks(null, true).table(sb, t);
        String tex = sb.toString();
        assertTrue(tex.contains("\\begin{tabular}{|l|l|}"), tex);
        assertTrue(tex.contains("\\multicolumn{2}{|l|}{Sales \\$ \\& tax}"), tex);
        assertTrue(tex.contains("North & 1,200 \\\\\\hline"), tex);
        assertTrue(tex.endsWith("\\end{tabular}"), tex);
    }

    @Test
    void listParagraphsGroupIntoOneItemize() throws IOException {
        Paragraph first = paragraph("First item", PLAIN);
        first.list = new Paragraph.ListRef(1, 0);
        Paragraph second = paragraph("Second item", PLAIN);
        second.list = new Paragraph.ListRef(1, 0);
        String tex = write(first, second, paragraph("After", PLAIN));
        assertEquals("\\begin{itemize}\n\\item First item\n\\item Second item\n\\end{itemize}\n\nAfter", tex);
    }

    @Test
    void monoParagraphsBecomeVerbatimWithoutEscaping() throws IOException {
        String tex = write(paragraph("server: 0", MONO), paragraph("name: x_y %s", MONO),
                paragraph("Plain after.", PLAIN));
        assertTrue(tex.contains("\\begin{verbatim}\nserver: 0\nname: x_y %s\n\\end{verbatim}"), tex);
        assertTrue(tex.indexOf("\\end{verbatim}") < tex.indexOf("Plain after."), tex);
    }

    @Test
    void footnoteRefsMarkAndNotesCarryText() throws IOException {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text("Claim", PLAIN, null, -1));
        p.inlines.add(new Inline.FootnoteRef(7, "7", false, PLAIN));
        LatexBlocks blocks = new LatexBlocks(null, true);
        StringBuilder sb = new StringBuilder();
        blocks.paragraph(sb, p);
        assertTrue(sb.toString().contains("Claim\\textsuperscript{7}"), sb.toString());
        assertEquals(java.util.List.of(7), blocks.footnotes());
        StringBuilder notes = new StringBuilder();
        blocks.note(notes, 7, java.util.List.of(paragraph("The supporting detail.", PLAIN)));
        assertTrue(notes.toString().contains("\\textsuperscript{7} The supporting detail."), notes.toString());
    }

    @Test
    void anchorsAreSanitisedForHypertargets() throws IOException {
        assertEquals("a_b_c_d", LatexBlocks.anchor("a b.c/d"));
        Paragraph p = paragraph("Text", PLAIN);
        p.bookmark = "sec 1";
        assertTrue(write(p).contains("\\hypertarget{sec_1}{}"), write(p));
        Paragraph paged = paragraph("Text", PLAIN);
        paged.anchors.add("_Pg1");
        assertFalse(write(paged).contains("\\hypertarget"), write(paged));
    }
}
