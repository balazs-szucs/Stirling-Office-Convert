package stirling.software.officeconvert.topdf.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

class Mdf01LeafBlocksTest {

    @TempDir
    Path dir;

    private static String body(String markdown) {
        String html = MarkdownPage.html(markdown);
        return html.substring(html.indexOf("<body"));
    }

    @Test
    void frontMatterBlockScalarLinesAreNotClosingFences() {
        String html = body("---\na: |\n  ---\n  text\n---\nAfter\n");
        assertTrue(html.contains("<p>After</p>"), html);
        assertFalse(html.contains("text"), html);
        assertFalse(html.contains("<hr />"), html);
        String dotted = body("---\na: |\n  ...\n  text\n---\nAfter\n");
        assertTrue(dotted.contains("<p>After</p>"), dotted);
        assertFalse(dotted.contains("text"), dotted);
    }

    @Test
    void indentedClosingFenceDoesNotEndFrontMatter() {
        String html = body("---\na: 1\n   ---\nAfter\n");
        assertTrue(html.contains("<hr />"), html);
        assertTrue(html.contains("<h2 id=\"a-1\">a: 1</h2>"), html);
        assertTrue(html.contains("<p>After</p>"), html);
    }

    @Test
    void displayMathOpensWithContentOnTheFirstLine() {
        String html = body("$$ x\ny\n$$\n");
        assertTrue(html.contains("<div class=\"math display\">"), html);
        assertTrue(html.contains("<i>x</i>"), html);
        assertTrue(html.contains("y"), html);
        assertFalse(html.contains("<p>$$"), html);
        assertTrue(body("$$ x\n$$\n").contains("<div class=\"math display\"><i>x</i></div>"));
    }

    @Test
    void trailingTextKeepsADollarLineAParagraph() {
        String html = body("$$x$$ y\n");
        assertTrue(html.contains("<p><span class=\"math display\"><i>x</i></span> y</p>"), html);
        assertTrue(body("$$$\nx\n$$$\n").contains("$$$"));
        assertFalse(body("$$$\nx\n$$$\n").contains("math display"), html);
    }

    @Test
    void indentedClosingFenceDoesNotEndDisplayMath() {
        String html = body("$$\nx\n    $$\ny\n$$\n");
        assertTrue(html.contains("<div class=\"math display\">"), html);
        assertFalse(html.contains("<p>y</p>"), html);
        assertFalse(html.contains("<p>$$</p>"), html);
    }

    @Test
    void fencedMathInfoMayBeSeparatedByATab() {
        String html = body("```math\tfoo\nx^2\n```\n");
        assertTrue(html.contains("<div class=\"math display\"><i>x</i><sup>2</sup></div>"), html);
        assertFalse(html.contains("language-math"), html);
    }

    @Test
    void specLeafPrecedenceStillHolds() {
        assertTrue(body("Foo\n---\nbar\n").contains("<h2 id=\"foo\">Foo</h2>"), "ex59 setext beats thematic break");
        assertTrue(body("Foo\n***\nbar\n").contains("<hr />"), "ex58 thematic break interrupts paragraph");
        assertTrue(body("# foo#\n").contains(">foo#</h1>"), "ex75 closing hashes need a preceding space");
        assertTrue(body("Foo\n    ---\n").contains("<p>Foo\n---</p>"), "ex87 setext underline indented four spaces");
        assertTrue(body("Foo\n    bar\n").contains("<p>Foo\nbar</p>"), "ex113 indented code cannot interrupt paragraph");
        assertTrue(body("    foo\nbar\n").contains("<p>bar</p>"), "ex114 paragraph may follow indented code at once");
        assertTrue(body("   aaa\nbbb\n").contains("<p>aaa\nbbb</p>"), "ex224 paragraph first line indented three spaces");
        assertTrue(body("    aaa\nbbb\n").contains("<pre><code>aaa\n</code></pre>"), "ex225 four spaces is indented code");
    }

    @Test
    void synthFixtureRendersToTheExpectedHtmlAndPdf() throws Exception {
        Path input = Path.of(getClass().getResource("/synth/mdf01-leaf/input.md").toURI());
        String expected = Files.readString(
                Path.of(getClass().getResource("/synth/mdf01-leaf/output.html").toURI()), StandardCharsets.UTF_8);
        String body = body(Files.readString(input, StandardCharsets.UTF_8));
        assertEquals(expected.strip(), body.strip());
        Path pdf = dir.resolve("leaf.pdf");
        OfficeToPdf.convert(input, pdf, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("Heading"), text);
            assertTrue(text.contains("After"), text);
            assertFalse(text.contains("not a fence"), text);
            assertFalse(text.contains("$$"), text);
        }
    }
}
