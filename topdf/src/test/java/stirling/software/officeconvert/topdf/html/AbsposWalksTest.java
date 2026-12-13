package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;
import stirling.software.officeconvert.topdf.OfficeToPdf;

/** Containing-block resolution: deep plain chains, no positioned ancestor, and a transformed ancestor. */
class AbsposWalksTest {

    @TempDir
    Path dir;

    record Word(String text, float x, float y) {}

    private List<Word> words(String name, String html) throws IOException {
        Path in = Files.writeString(dir.resolve(name), html);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<Word> words = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    int at = 0;
                    for (String word : text.split("[ \u00a0]")) {
                        String clean = word.strip();
                        if (!clean.isEmpty() && at < positions.size()) {
                            TextPosition p = positions.get(Math.min(at + word.indexOf(clean.charAt(0)),
                                    positions.size() - 1));
                            words.add(new Word(clean, p.getXDirAdj(), p.getYDirAdj()));
                        }
                        at += word.length() + 1;
                    }
                }
            };
            stripper.setSortByPosition(false);
            stripper.getText(doc);
        }
        return words;
    }

    private static Word first(List<Word> words, String text) {
        return words.stream().filter(w -> w.text().equals(text)).findFirst().orElse(null);
    }

    private static String deep(int levels, String inside) {
        return "<div>".repeat(levels) + inside + "</div>".repeat(levels);
    }

    @Test
    void deepPlainChainStillHangsFromTheRelativeAncestor() throws IOException {
        String head = "<html><head><style>@page{size:A4;margin:72pt}"
                + ".wrap{position:relative}.stamp{position:absolute;top:120pt;left:200pt}</style></head><body>";
        String stamp = "<div class=stamp>STAMPED</div>";
        List<Word> shallow = words("shallow.html", head
                + "<div class=wrap><p>Opening line</p>" + stamp + "</div></body></html>");
        List<Word> deep = words("deep.html", head
                + "<div class=wrap><p>Opening line</p>" + deep(120, stamp) + "<p>Closing line</p></div>"
                + "</body></html>");
        Word want = first(shallow, "STAMPED");
        Word got = first(deep, "STAMPED");
        assertNotNull(want, shallow.toString());
        assertNotNull(got, deep.toString());
        assertEquals(72 + 6 + 200, got.x(), 4);
        assertEquals(want.x(), got.x(), 2);
        assertEquals(want.y(), got.y(), 16);
        assertNotNull(first(deep, "Closing"));
    }

    @Test
    void deepPlainChainWithNoPositionedAncestorUsesThePageArea() throws IOException {
        String head = "<html><head><style>@page{size:A4;margin:50pt}"
                + ".tag{position:absolute;top:300pt;left:100pt}</style></head><body><p>Top</p>";
        List<Word> shallow = words("root-shallow.html", head + "<div class=tag>Pinned</div></body></html>");
        List<Word> deep = words("root-deep.html", head + deep(120, "<div class=tag>Pinned</div>")
                + "</body></html>");
        Word want = first(shallow, "Pinned");
        Word got = first(deep, "Pinned");
        assertNotNull(want, shallow.toString());
        assertNotNull(got, deep.toString());
        assertEquals(150, got.x(), 4);
        assertEquals(350, got.y(), 16);
        assertEquals(want.x(), got.x(), 2);
        assertEquals(want.y(), got.y(), 4);
    }

    @Test
    void transformedAncestorIsTheContainingBlockThroughPlainWrappers() throws IOException {
        String head = "<html><head><style>@page{size:A4;margin:50pt}body{margin:0}"
                + ".stamp{position:absolute;top:40pt;left:30pt}</style></head><body>";
        String stamp = "<div class=stamp>Stamped</div>";
        List<Word> plain = words("plain-twin.html", head + "<div>" + deep(12, stamp) + "</div>"
                + "<p>After</p></body></html>");
        List<Word> moved = words("moved-twin.html", head
                + "<div style=\"transform:translate(20pt,10pt)\">" + deep(12, stamp) + "</div>"
                + "<p>After</p></body></html>");
        Word a = first(plain, "Stamped");
        Word b = first(moved, "Stamped");
        assertNotNull(a, plain.toString());
        assertNotNull(b, moved.toString());
        // The transformed box is the containing block: its shift carries the stamp with it, as on the base code.
        assertEquals(20, b.x() - a.x(), 3);
        assertTrue(b.y() - a.y() > 6 && b.y() - a.y() < 18, "dy=" + (b.y() - a.y()));
    }

    private static HtmlContext context(Document doc) {
        return new HtmlContext(new Cascade(doc, 500),
                new StyleSheet(new RunStyle("Times New Roman", 12, false, false, false, false, 0, -1, 0, false)),
                new HtmlTablesTest.Blocks(), new ArrayList<>(), new Section(), new Linked(null));
    }

    private static Look bodyLook(HtmlContext ctx, Element body) {
        Look root = new Look();
        return root.child(ctx.declared(body, root), 500, false);
    }

    private static Look childLook(HtmlContext ctx, Element e, Look parent) {
        return parent.child(ctx.declared(e, parent), 500, false);
    }

    @Test
    void resolutionVisitsEachElementOnceAndRepeatsCostNothing() {
        String leaves = "<div class=a>leaf</div>".repeat(3);
        String html = "<html><head><style>.a{position:absolute;top:1pt;left:1pt}"
                + ".nv{position:absolute;left:1pt}.f{position:fixed;top:1pt;left:1pt}"
                + ".rel{position:relative}.trf{transform:translate(2pt,2pt)}</style></head><body>"
                + "<div class=rel>" + deep(40, leaves) + "</div>"
                + "<div class=trf>" + deep(5, "<div class=a>leaf</div><div class=a>leaf</div>") + "</div>"
                + "<div>" + deep(3, "<div class=a>leaf</div><div class=nv>static</div><div class=f>fixed</div>")
                + "</div></body></html>";
        Document doc = Jsoup.parse(html);
        HtmlContext ctx = context(doc);
        Element body = doc.body();
        Look look = bodyLook(ctx, body);
        Element rel = doc.selectFirst(".rel");
        Element trf = doc.selectFirst(".trf");
        Look relLook = childLook(ctx, rel, look);
        Look trfLook = childLook(ctx, trf, look);

        List<Positioned.Item> fixed = Positioned.fixed(ctx, body, look, 500);
        int afterResolve = ctx.positionedNodes();
        List<Positioned.Item> fromRel = Positioned.absolutes(ctx, rel, relLook, 500);
        List<Positioned.Item> fromTrf = Positioned.absolutes(ctx, trf, trfLook, 500);
        List<Positioned.Item> fromRoot = Positioned.absolutes(ctx, body, look, 500);
        // Every later resolution is a lookup, however often it is asked for.
        Positioned.absolutes(ctx, rel, relLook, 500);
        Positioned.absolutes(ctx, body, look, 500);
        Positioned.fixed(ctx, body, look, 500);

        assertEquals(body.getAllElements().size() - 1, afterResolve);
        assertEquals(afterResolve, ctx.positionedNodes());
        assertEquals(3, fromRel.size(), fromRel.toString());
        assertEquals(2, fromTrf.size(), fromTrf.toString());
        assertEquals(List.of("leaf"), fromRoot.stream().map(i -> i.element().text()).toList());
        assertEquals(1, fixed.size());
        assertEquals("fixed", fixed.get(0).element().text());
    }

    @Test
    void manyLeavesUnderOneDeepChainResolveInOnePass() {
        String html = "<html><head><style>.a{position:absolute;top:1pt;left:1pt}"
                + ".rel{position:relative}</style></head><body><div class=rel>"
                + deep(100, "<div class=a>leaf</div>".repeat(2000)) + "</div></body></html>";
        Document doc = Jsoup.parse(html);
        HtmlContext ctx = context(doc);
        Element body = doc.body();
        Look look = bodyLook(ctx, body);
        Element rel = doc.selectFirst(".rel");
        Positioned.absolutes(ctx, body, look, 500);
        List<Positioned.Item> items = Positioned.absolutes(ctx, rel, childLook(ctx, rel, look), 500);
        assertEquals(2000, items.size());
        assertEquals(body.getAllElements().size() - 1, ctx.positionedNodes());
    }

    @Test
    void widthRelativeTextIndentKeepsThePerBlockWalk() {
        String html = "<html><head><style>.rel{position:relative;text-indent:50%}"
                + ".a{position:absolute;top:1pt;left:1pt}</style></head><body>"
                + "<div class=rel><div><div class=a>leaf</div></div></div></body></html>";
        Document doc = Jsoup.parse(html);
        HtmlContext ctx = context(doc);
        Element body = doc.body();
        Look look = bodyLook(ctx, body);
        Element rel = doc.selectFirst(".rel");
        // Resolving the tree flags this block; asking for it walks it at the caller's own width, as before.
        Positioned.absolutes(ctx, body, look, 500);
        int before = ctx.positionedNodes();
        List<Positioned.Item> items = Positioned.absolutes(ctx, rel, childLook(ctx, rel, look), 500);
        assertEquals(1, items.size());
        assertTrue(ctx.positionedNodes() > before, "flagged block should fall back to the walk");
        assertTrue(ctx.flagged(rel));
    }
}
