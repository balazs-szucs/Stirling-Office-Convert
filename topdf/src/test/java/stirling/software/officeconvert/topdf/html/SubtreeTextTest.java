package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/** Subtree text prefixes are memoised per element for one conversion: layout asks a container and then
 * every descendant inside it, and the memoised walk must answer exactly what the uncached walk answered. */
class SubtreeTextTest {

    @TempDir
    Path dir;

    /** The uncached walk this replaces, counting the nodes it pops. */
    private static String reference(Element e, int cap, long[] visits) {
        StringBuilder sb = new StringBuilder();
        ArrayDeque<Node> stack = new ArrayDeque<>();
        stack.push(e);
        while (!stack.isEmpty() && sb.length() < cap) {
            Node n = stack.pop();
            visits[0]++;
            if (n instanceof TextNode t) {
                sb.append(t.text());
            } else {
                for (int i = n.childNodeSize() - 1; i >= 0; i--) {
                    stack.push(n.childNode(i));
                }
            }
        }
        return sb.length() > cap ? sb.substring(0, cap) : sb.toString();
    }

    private static String nestedPanels(int depth, int leaves) {
        return "<div class=\"panel\">".repeat(depth) + "<p>Leaf word</p>".repeat(leaves)
                + "</div>".repeat(depth);
    }

    @Test
    void deepPanelsAreWalkedOnceNotOncePerLevel() {
        Document doc = Jsoup.parse(nestedPanels(100, 300));
        List<Element> panels = doc.select(".panel");
        assertEquals(100, panels.size());
        long[] referenceVisits = {0};
        SubtreeText texts = new SubtreeText();
        for (Element panel : panels) {
            assertEquals(reference(panel, 4_000, referenceVisits), texts.text(panel, 4_000));
        }
        // Every child node of the outermost panel exactly once, against the uncached
        // walk visiting the whole remaining subtree again at every one of the 100 levels.
        assertEquals(699, texts.visits());
        assertTrue(referenceVisits[0] > 60_000, "reference visits: " + referenceVisits[0]);
        long warmed = texts.visits();
        for (int cap : new int[] {49, 64, 81, 200, 2_000, 4_000}) {
            for (Element panel : panels) {
                assertEquals(reference(panel, cap, new long[] {0}), texts.text(panel, cap));
            }
        }
        assertEquals(warmed, texts.visits(), "warm asks walked the subtree again");

        SubtreeText fromLeaves = new SubtreeText();
        for (int i = panels.size() - 1; i >= 0; i--) {
            assertEquals(reference(panels.get(i), 4_000, new long[] {0}), fromLeaves.text(panels.get(i), 4_000));
        }
        assertEquals(699, fromLeaves.visits());
    }

    @Test
    void aWideTruncatedPanelRowIsWalkedOnce() {
        Document doc = Jsoup.parse(nestedPanels(100, 9_900));
        List<Element> panels = doc.select(".panel");
        long[] referenceVisits = {0};
        SubtreeText texts = new SubtreeText();
        for (Element panel : panels) {
            assertEquals(reference(panel, 4_000, referenceVisits), texts.text(panel, 4_000));
        }
        assertTrue(texts.visits() * 10 < referenceVisits[0],
                "memoised " + texts.visits() + " against uncached " + referenceVisits[0]);
        long warmed = texts.visits();
        for (Element panel : panels) {
            assertEquals(reference(panel, 4_000, new long[] {0}), texts.text(panel, 4_000));
        }
        assertEquals(warmed, texts.visits());
    }

    @Test
    void everyElementAndCapMatchesTheUncachedWalk() {
        Document doc = Jsoup.parse("<html><body>"
                + "<div id=\"root\"> lead <p>First para with <b>bold <i>italic</i></b> tail</p>"
                + "<span>  spaced\n\t text &amp; entity </span><div><div>deep <span>mixed</span> block</div></div>"
                + "<ul><li>one</li><li>two<br>three</li></ul>"
                + "<table><tr><td>cell one</td><td>cell&nbsp;two</td></tr></table>"
                + "<div id=\"scripty\"><script>var marker = 'script words';</script>"
                + "<style>.x{color:red}</style>visible words<!-- a comment --></div>"
                + "<div id=\"empty\"></div><p> </p>"
                + "</div></body></html>");
        int[] caps = {0, 1, 5, 49, 64, 81, 200, 2_000, 4_000, 100_000};
        SubtreeText texts = new SubtreeText();
        for (Element e : doc.getAllElements()) {
            for (int cap : caps) {
                assertEquals(reference(e, cap, new long[] {0}), texts.text(e, cap),
                        e.tagName() + "#" + e.id() + " cap " + cap);
            }
        }
        // The 100_000 ask memoised the whole document complete, so asking again walks nothing.
        long warmed = texts.visits();
        for (Element e : doc.getAllElements()) {
            for (int cap : caps) {
                assertEquals(reference(e, cap, new long[] {0}), texts.text(e, cap));
            }
        }
        assertEquals(warmed, texts.visits());
        // Script and style bodies are data nodes, not text nodes, so neither walk counts them:
        // the exclusion layout decisions relied on is preserved, not reinvented.
        Element scripty = doc.getElementById("scripty");
        assertNotNull(scripty);
        assertFalse(texts.text(scripty, 2_000).contains("script words"));
        assertTrue(texts.text(scripty, 2_000).contains("visible words"));
    }

    @Test
    void aChainFarDeeperThanLayoutDepthStaysIterative() {
        int depth = 2_000;
        Document doc = Jsoup.parse("<div>".repeat(depth) + "bottom text" + "</div>".repeat(depth));
        Element root = doc.selectFirst("body");
        SubtreeText texts = new SubtreeText();
        assertEquals(reference(root, 4_000, new long[] {0}), texts.text(root, 4_000));
        assertEquals(reference(root, 1_000, new long[] {0}), texts.text(root, 1_000));
    }

    @Test
    void theSynthFixtureConvertsToTheCommittedOutput() throws IOException {
        byte[] html;
        byte[] expectedPdf;
        try (InputStream in = getClass().getResourceAsStream("/synth/html-walks/input.html")) {
            assertNotNull(in, "synth input missing");
            html = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/html-walks/output.pdf")) {
            assertNotNull(in, "synth output missing");
            expectedPdf = in.readAllBytes();
        }
        Path in = Files.write(dir.resolve("walks.html"), html);
        Path out = dir.resolve("walks.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        String text = pdfText(out);
        assertEquals(normalised(pdfText(expectedPdf)), normalised(text));
        for (String marker : new String[] {"DeepPanelStart", "FlexCardOne", "PanelButton", "FilledCell",
                "TailMarker"}) {
            assertTrue(text.contains(marker), marker + " missing from:\n" + text);
        }
        assertFalse(text.contains("hiddenScriptMarker"), text);
        assertFalse(text.contains("should not render"), text);
    }

    @Test
    void deeplyNestedPanelsConvertAndKeepTheTail() throws IOException {
        String html = "<div class=\"panel\">".repeat(100) + "<p>Leaf word</p>".repeat(300)
                + "</div>".repeat(100) + "<p>TailMarker</p>";
        Path in = Files.writeString(dir.resolve("deep.html"),
                "<html><head><style>body{margin:0}"
                        + ".panel{background:#eef4fa;border:1pt solid #336699;padding:2pt}</style></head><body>"
                        + html + "</body></html>", StandardCharsets.UTF_8);
        Path out = dir.resolve("deep.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        String text = pdfText(out);
        String flat = text.replaceAll("\\s+", "");
        assertTrue(flat.contains("Leafword"), text);
        assertTrue(flat.contains("TailMarker"), text);
    }

    private static String pdfText(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return new PDFTextStripper().getText(doc);
        }
    }

    private static String pdfText(byte[] pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(doc);
        }
    }

    private static String normalised(String text) {
        return text.replaceAll("\\s+", " ").strip();
    }
}
