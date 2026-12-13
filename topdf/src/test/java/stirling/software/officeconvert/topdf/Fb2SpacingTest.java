package stirling.software.officeconvert.topdf;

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

class Fb2SpacingTest {

    @TempDir
    Path dir;

    private static String book(String body, String stylesheet) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<FictionBook xmlns=\"http://www.gribuser.ru/xml/fictionbook/2.0\" "
                + "xmlns:l=\"http://www.w3.org/1999/xlink\">"
                + (stylesheet == null ? "" : "<stylesheet type=\"text/css\">" + stylesheet + "</stylesheet>")
                + "<description><title-info><author><first-name>Anna</first-name><last-name>Writer</last-name>"
                + "</author><book-title>Spacing Book</book-title></title-info></description>"
                + "<body><section><title><p>Chapter</p></title>" + body + "</section></body></FictionBook>";
    }

    private static String html(String body, String stylesheet) throws IOException {
        return Fb2Book.read(book(body, stylesheet).getBytes(StandardCharsets.UTF_8)).book().html();
    }

    @Test
    void styleAttributeLetterSpacingReachesParagraphsVersesAndCells() throws IOException {
        String html = html("<subtitle style=\"letter-spacing:1px\">SubAttr</subtitle>"
                + "<p style=\"letter-spacing:2pt\">PAttr spaced words here</p>"
                + "<p style=\"color:red; letter-spacing:0.5em\">PMixed spaced words</p>"
                + "<p style=\"letter-spacing:9px; letter-spacing:-1px\">PLast wins</p>"
                + "<poem><stanza><v style=\"letter-spacing:3px\">VerseLine</v></stanza></poem>"
                + "<table style=\"letter-spacing:4px\"><tr><td style=\"letter-spacing:2px\">CellAttr</td>"
                + "<th>Head</th></tr></table>", null);
        assertTrue(html.contains("letter-spacing:1px"), html);
        assertTrue(html.contains("letter-spacing:2pt"), html);
        assertTrue(html.contains("letter-spacing:0.5em"), html);
        // Only the spacing is carried over; the rest of the FB2 style attribute stays dropped
        assertFalse(html.contains("color:red"), html);
        assertFalse(html.contains("letter-spacing:9px"), html);
        assertTrue(html.contains("letter-spacing:-1px"), html);
        assertTrue(html.contains("letter-spacing:3px"), html);
        assertTrue(html.contains("letter-spacing:4px"), html);
        assertTrue(html.contains("letter-spacing:2px"), html);
        // The reader's own styles keep their place ahead of the book's spacing
        assertTrue(html.contains("font-weight:bold;margin:1em 0;letter-spacing:1px"), html);
        assertTrue(html.contains("padding:2px 4px;letter-spacing:2px"), html);
    }

    @Test
    void namedStylesTakeTheirStylesheetLetterSpacing() throws IOException {
        String html = html("<p>Named <style name=\"spaced\">NAttr</style> and "
                + "<style name=\"named\">NAttr2</style> end</p>",
                ".spaced { letter-spacing: 0.3em; color: blue } style[name=\"named\"] { letter-spacing: 4px }");
        assertTrue(html.contains("<span class=\"spaced\">NAttr</span>"), html);
        assertTrue(html.contains("<span class=\"named\">NAttr2</span>"), html);
        assertTrue(html.contains(".spaced{letter-spacing:0.3em}"), html);
        assertTrue(html.contains("span[class=\"named\"]{letter-spacing:4px}"), html);
        assertFalse(html.contains("color:blue"), html);
    }

    @Test
    void hostileSpacingValuesAreDroppedAndCannotBreakOut() throws IOException {
        String html = html("<p style=\"letter-spacing:url(http://example.org/x)\">Url</p>"
                + "<p style=\"letter-spacing:expression(alert(1))\">Expr</p>"
                + "<p style=\"letter-spacing:2pt&quot;&gt;&lt;script&gt;x&lt;/script&gt;\">Quote</p>"
                + "<p style=\"letter-spacing:calc(1px + 2px)\">Calc</p>", null);
        assertFalse(html.contains("url("), html);
        assertFalse(html.contains("expression"), html);
        assertFalse(html.contains("<script>"), html);
        assertFalse(html.contains("letter-spacing:calc"), html);
        assertFalse(html.contains("letter-spacing:2pt"), html);
        String sheet = ".x { letter-spacing: 1px } &lt;/style&gt;&lt;script&gt;alert(1)&lt;/script&gt; "
                + ".y { letter-spacing: 2px }";
        String fromSheet = html("<p>Plain</p>", sheet);
        assertFalse(fromSheet.contains("<script>"), fromSheet);
        assertFalse(fromSheet.contains("</style><script>"), fromSheet);
        assertTrue(fromSheet.contains("letter-spacing:1px"), fromSheet);
    }

    @Test
    void letterSpacingSurvivesConversionToPdf() throws IOException {
        String body = "<p style=\"letter-spacing:2pt\">PAttr spaced words here</p>"
                + "<p>Named <style name=\"spaced\">NAttr</style> end</p>";
        Path in = dir.resolve("spacing.fb2");
        Files.write(in, book(body, ".spaced { letter-spacing: 0.3em }").getBytes(StandardCharsets.UTF_8));
        Path out = dir.resolve("spacing.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        String text;
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            text = new PDFTextStripper().getText(doc);
        }
        // Wide letter-spacing comes back out of the PDF with a gap after every letter, so compare without spaces
        String tight = text.replaceAll("\\s+", "");
        assertTrue(tight.contains("PAttrspacedwordshere"), text);
        assertTrue(tight.contains("NamedNAttrend"), text);
        assertTrue(text.contains("Chapter"), text);
    }
}
