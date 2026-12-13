package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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

/** Grid track sizing: per-item declarations, text measures, spans and template tokens are
 * contributed once per conversion and shared across the repeated sizing passes (the row
 * pre-pass and the real layout); the fr distribution and fixed track lengths stay exact and
 * room-dependent. No wall-clock assertions: the counters are the evidence. */
class GridTracksTest {

    @TempDir
    Path dir;

    private static HtmlContext context(Document doc) {
        return new HtmlContext(new Cascade(doc, 500),
                new StyleSheet(new RunStyle("Times New Roman", 12, false, false, false, false, 0, -1, 0, false)),
                new HtmlTablesTest.Blocks(), new ArrayList<>(), new Section(), new Linked(null));
    }

    private static Document doc(String body) {
        return Jsoup.parse("<html><head><style>body{margin:0}"
                + ".g{display:grid;grid-template-columns:1fr 2fr 1fr;gap:6pt}"
                + ".g2{display:grid;grid-template-columns:1fr 1fr;gap:6pt}"
                + ".mm{display:grid;grid-template-columns:minmax(80pt,1fr) minmax(50pt,2fr) auto;gap:6pt}"
                + ".fix{display:grid;grid-template-columns:60pt 1fr auto;gap:6pt}"
                + ".pct{display:grid;grid-template-columns:25% 1fr 1fr;gap:6pt}"
                + ".rep{display:grid;grid-template-columns:repeat(3,1fr);gap:6pt}"
                + ".areas{display:grid;grid-template-areas:\"a b\" \"c d\";gap:6pt}"
                + ".card{border:1pt solid #336699;padding:4pt;background:#eef4fa}"
                + "</style></head><body>" + body + "</body></html>");
    }

    private static String cards(int n, String label) {
        StringBuilder items = new StringBuilder();
        for (int i = 0; i < n; i++) {
            items.append("<div class=\"card\">").append(label).append(i)
                    .append(" LongwordAlphaBetaGamma some prose here to measure</div>");
        }
        return items.toString();
    }

    private static Layout.Plan plan(Document doc, HtmlContext ctx, String selector, float room) {
        Element container = doc.selectFirst(selector);
        Look look = new Look();
        var d = ctx.declared(container, look);
        return Layout.of(container, d, look, room, ctx);
    }

    @Test
    void repeatedGridPlansReuseItemMeasurements() {
        Document doc = doc("<div class=\"g\">" + cards(6, "Item") + "</div>");
        HtmlContext ctx = context(doc);
        Element container = doc.selectFirst(".g");
        Look look = new Look();
        var d = ctx.declared(container, look);
        Layout.Plan first = Layout.of(container, d, look, 400, ctx);
        assertNotNull(first, "expected a grid table plan");
        assertEquals(3, first.columns());
        long declared = ctx.declaredComputations();
        long texts = ctx.textComputations();
        long tracks = ctx.trackComputations();
        assertTrue(declared > 0 && texts > 0 && tracks > 0,
                declared + "/" + texts + "/" + tracks);
        Layout.Plan second = Layout.of(container, d, look, 400, ctx);
        assertNotNull(second);
        assertEquals(declared, ctx.declaredComputations(), "second plan resolved styles again");
        assertEquals(texts, ctx.textComputations(), "second plan measured item text again");
        assertEquals(tracks, ctx.trackComputations(), "second plan re-tokenised the template");
        assertEquals(first.columns(), second.columns());
        for (int i = 0; i < first.widths().length; i++) {
            assertEquals(first.widths()[i], second.widths()[i], 0f);
        }
    }

    @Test
    void frFixedAndMinmaxTracksKeepExactWidths() {
        // fr: 1fr 2fr 1fr over 400pt distributes 100/200/100 exactly
        Document frDoc = doc("<div class=\"g\">" + cards(6, "Fr") + "</div>");
        Layout.Plan fr = plan(frDoc, context(frDoc), ".g", 400);
        assertNotNull(fr);
        assertEquals(100f, fr.widths()[0], 0.01f);
        assertEquals(200f, fr.widths()[1], 0.01f);
        assertEquals(100f, fr.widths()[2], 0.01f);

        // minmax/auto control: no fixed length and no fr weight is read from them, so the
        // three tracks share the room equally, as before
        Document mmDoc = doc("<div class=\"mm\">" + cards(6, "Mm") + "</div>");
        Layout.Plan mm = plan(mmDoc, context(mmDoc), ".mm", 399);
        assertNotNull(mm);
        assertEquals(mm.widths()[0], mm.widths()[1], 0.01f);
        assertEquals(mm.widths()[1], mm.widths()[2], 0.01f);
        assertEquals(399f, mm.widths()[0] + mm.widths()[1] + mm.widths()[2], 0.1f);

        // fixed control: 60pt stays 60pt, the fr and auto tracks split the rest equally
        Document fixDoc = doc("<div class=\"fix\">"
                + "<div class=\"card\">FixA short prose</div>".repeat(6) + "</div>");
        Layout.Plan fix = plan(fixDoc, context(fixDoc), ".fix", 400);
        assertNotNull(fix);
        assertEquals(60f, fix.widths()[0], 0.01f);
        assertEquals(170f, fix.widths()[1], 0.01f);
        assertEquals(170f, fix.widths()[2], 0.01f);

        // repeat control: the expanded count sizes three equal tracks
        Document repDoc = doc("<div class=\"rep\">" + cards(6, "Rp") + "</div>");
        Layout.Plan rep = plan(repDoc, context(repDoc), ".rep", 399);
        assertNotNull(rep);
        assertEquals(3, rep.columns());
        assertEquals(rep.widths()[0], rep.widths()[1], 0.01f);
        assertEquals(rep.widths()[1], rep.widths()[2], 0.01f);
    }

    @Test
    void percentageTracksStillFollowTheRoomWhileTokensStayCached() {
        Document doc = doc("<div class=\"pct\">"
                + "<div class=\"card\">PctA short text</div><div class=\"card\">PctB short text</div>"
                + "<div class=\"card\">PctC short text</div></div>");
        HtmlContext ctx = context(doc);
        Element container = doc.selectFirst(".pct");
        Look look = new Look();
        var d = ctx.declared(container, look);
        Layout.Plan wide = Layout.of(container, d, look, 400, ctx);
        assertNotNull(wide);
        assertEquals(100f, wide.widths()[0], 0.01f);
        assertEquals(150f, wide.widths()[1], 0.01f);
        long tracks = ctx.trackComputations();
        Layout.Plan narrow = Layout.of(container, d, look, 200, ctx);
        assertNotNull(narrow);
        // 25% of the new room, not the cached tokenisation serving the old length
        assertEquals(50f, narrow.widths()[0], 0.01f);
        assertEquals(75f, narrow.widths()[1], 0.01f);
        assertEquals(tracks, ctx.trackComputations(), "template was re-tokenised for the new room");
    }

    @Test
    void spanningAndAreasItemsAreMeasuredOnce() {
        // Partial span control: one item spans two of three tracks, the grid still plans
        Document doc = doc("<div class=\"g\">"
                + "<div class=\"card\" style=\"grid-column:span 2\">SpanA LongwordAlphaBetaGamma prose</div>"
                + cards(3, "Span") + "</div>");
        HtmlContext ctx = context(doc);
        Element container = doc.selectFirst(".g");
        Look look = new Look();
        var d = ctx.declared(container, look);
        Layout.Plan first = Layout.of(container, d, look, 400, ctx);
        assertNotNull(first);
        long declared = ctx.declaredComputations();
        long texts = ctx.textComputations();
        Layout.Plan second = Layout.of(container, d, look, 400, ctx);
        assertNotNull(second);
        assertEquals(declared, ctx.declaredComputations(), "span check resolved styles again");
        assertEquals(texts, ctx.textComputations(), "second plan measured item text again");

        // All-span control: every item spans every column, so the plan stacks (null) both times
        Document allDoc = doc("<div class=\"g2\">"
                + "<div class=\"card\" style=\"grid-column:1/3\">AllA LongwordAlphaBetaGamma prose</div>"
                + "<div class=\"card\" style=\"grid-column:1/-1\">AllB LongwordAlphaBetaGamma prose</div></div>");
        HtmlContext allCtx = context(allDoc);
        Element all = allDoc.selectFirst(".g2");
        Look allLook = new Look();
        var allD = allCtx.declared(all, allLook);
        assertNull(Layout.of(all, allD, allLook, 400, allCtx));
        long allDeclared = allCtx.declaredComputations();
        long allTracks = allCtx.trackComputations();
        assertNull(Layout.of(all, allD, allLook, 400, allCtx));
        assertEquals(allDeclared, allCtx.declaredComputations());
        assertEquals(allTracks, allCtx.trackComputations());

        // Named areas control: no template columns, widths are the equal area split
        Document areaDoc = doc("<div class=\"areas\">"
                + "<div class=\"card\" style=\"grid-area:a\">AreaA LongwordAlphaBetaGamma prose</div>"
                + "<div class=\"card\" style=\"grid-area:b\">AreaB LongwordAlphaBetaGamma prose</div>"
                + "<div class=\"card\" style=\"grid-area:c\">AreaC LongwordAlphaBetaGamma prose</div>"
                + "<div class=\"card\" style=\"grid-area:d\">AreaD LongwordAlphaBetaGamma prose</div></div>");
        HtmlContext areaCtx = context(areaDoc);
        Element areas = areaDoc.selectFirst(".areas");
        Look areaLook = new Look();
        var areaD = areaCtx.declared(areas, areaLook);
        Layout.Plan areaFirst = Layout.of(areas, areaD, areaLook, 400, areaCtx);
        assertNotNull(areaFirst);
        assertEquals(2, areaFirst.columns());
        assertEquals(200f, areaFirst.widths()[0], 0.01f);
        long areaDeclared = areaCtx.declaredComputations();
        long areaTexts = areaCtx.textComputations();
        Layout.Plan areaSecond = Layout.of(areas, areaD, areaLook, 400, areaCtx);
        assertNotNull(areaSecond);
        assertEquals(areaDeclared, areaCtx.declaredComputations(), "areas owners resolved styles again");
        assertEquals(areaTexts, areaCtx.textComputations(), "areas measured item text again");
    }

    @Test
    void changedCustomPropertyRecomputesGridSpans() {
        Document doc = doc("<div class=\"g2\">"
                + "<div class=\"card\" style=\"grid-column:var(--sp)\">VarA LongwordAlphaBetaGamma prose</div>"
                + "<div class=\"card\" style=\"grid-column:var(--sp)\">VarB LongwordAlphaBetaGamma prose</div></div>");
        HtmlContext ctx = context(doc);
        Element container = doc.selectFirst(".g2");
        var d = ctx.declared(container, new Look());
        Look spanning = new Look();
        spanning.vars = Vars.scope(Vars.Scope.root(), Map.of("--sp", "1/3"));
        assertNull(Layout.of(container, d, spanning, 400, ctx), "both items span both columns");
        long declared = ctx.declaredComputations();
        Look plain = new Look();
        plain.vars = Vars.scope(Vars.Scope.root(), Map.of("--sp", "auto"));
        Layout.Plan plan = Layout.of(container, d, plain, 400, ctx);
        assertNotNull(plan, "auto placement must not be served the cached spanning declarations");
        assertTrue(ctx.declaredComputations() > declared, "new look was served from the old cache");
    }

    record Word(String text, int page, float left, float top) {}

    private List<Word> lay(String html) throws IOException {
        Path in = Files.writeString(dir.resolve("page.html"), html);
        Path out = dir.resolve("page.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<Word> words = new ArrayList<>();
        try (PDDocument pdf = Loader.loadPDF(out.toFile())) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) throws IOException {
                    List<TextPosition> run = new ArrayList<>();
                    for (TextPosition p : positions) {
                        boolean apart = !run.isEmpty() && Math.abs(run.getLast().getXDirAdj()
                                + run.getLast().getWidthDirAdj() - p.getXDirAdj()) > 2;
                        if (p.getUnicode().isBlank() || apart) {
                            add(run);
                            run.clear();
                        }
                        if (!p.getUnicode().isBlank()) {
                            run.add(p);
                        }
                    }
                    add(run);
                    super.writeString(text, positions);
                }

                private void add(List<TextPosition> run) {
                    if (run.isEmpty()) {
                        return;
                    }
                    StringBuilder sb = new StringBuilder();
                    run.forEach(p -> sb.append(p.getUnicode()));
                    words.add(new Word(sb.toString(), getCurrentPageNo(),
                            run.getFirst().getXDirAdj(), run.getFirst().getYDirAdj()));
                }
            }.getText(pdf);
        }
        return words;
    }

    private static Word find(List<Word> words, String prefix) {
        return words.stream().filter(w -> w.text().startsWith(prefix)).findFirst()
                .orElseThrow(() -> new AssertionError(prefix + " not in " + words));
    }

    @Test
    void frMinmaxSpanAndAreasGridsKeepTheirShapes() throws IOException {
        List<Word> words = lay("""
                <html><head><style>
                @page{size:480pt 2000pt;margin:36pt}
                body{margin:0}
                .card{border:1pt solid #336699;padding:4pt;background:#eef4fa}
                .fr{display:grid;grid-template-columns:1fr 2fr 1fr;gap:6pt}
                .mm{display:grid;grid-template-columns:minmax(80pt,1fr) minmax(50pt,2fr) auto;gap:6pt}
                .areas{display:grid;grid-template-areas:"a b" "c d";gap:6pt}
                .all{display:grid;grid-template-columns:1fr 1fr;gap:6pt}
                </style></head><body>
                <div class="fr">
                <div class="card">FrAlpha LongwordAlphaBetaGamma prose here</div>
                <div class="card">FrBeta LongwordAlphaBetaGamma prose here</div>
                <div class="card">FrGamma LongwordAlphaBetaGamma prose here</div>
                <div class="card">FrDelta LongwordAlphaBetaGamma prose here</div>
                </div>
                <div class="mm">
                <div class="card">MmAlpha LongwordAlphaBetaGamma prose here</div>
                <div class="card">MmBeta LongwordAlphaBetaGamma prose here</div>
                <div class="card">MmGamma LongwordAlphaBetaGamma prose here</div>
                </div>
                <div class="all">
                <div class="card" style="grid-column:1/3">AllAlpha LongwordAlphaBetaGamma prose here</div>
                <div class="card" style="grid-column:1/-1">AllBeta LongwordAlphaBetaGamma prose here</div>
                </div>
                <div class="areas">
                <div class="card" style="grid-area:a">AreaAlpha LongwordAlphaBetaGamma prose here</div>
                <div class="card" style="grid-area:b">AreaBeta LongwordAlphaBetaGamma prose here</div>
                <div class="card" style="grid-area:c">AreaGamma LongwordAlphaBetaGamma prose here</div>
                <div class="card" style="grid-area:d">AreaDelta LongwordAlphaBetaGamma prose here</div>
                </div>
                </body></html>""");
        Word frA = find(words, "FrAlpha");
        Word frB = find(words, "FrBeta");
        Word frD = find(words, "FrDelta");
        assertEquals(frA.top(), frB.top(), 1f, "first fr row shares a line");
        assertTrue(frB.left() > frA.left() + 20, "fr tracks advance across the row");
        assertTrue(frD.top() > frA.top() + 5, "fourth fr item wraps to the second row");
        Word mmA = find(words, "MmAlpha");
        Word mmB = find(words, "MmBeta");
        assertEquals(mmA.top(), mmB.top(), 1f, "minmax row shares a line");
        assertTrue(mmB.left() > mmA.left() + 20, "minmax tracks advance across the row");
        Word allA = find(words, "AllAlpha");
        Word allB = find(words, "AllBeta");
        assertEquals(allA.left(), allB.left(), 1f, "all-span items stack at the left edge");
        assertTrue(allB.top() > allA.top() + 5, "all-span items stack vertically");
        Word areaA = find(words, "AreaAlpha");
        Word areaB = find(words, "AreaBeta");
        Word areaC = find(words, "AreaGamma");
        assertEquals(areaA.top(), areaB.top(), 1f);
        assertTrue(areaB.left() > areaA.left() + 20);
        assertTrue(areaC.top() > areaA.top() + 5 && Math.abs(areaC.left() - areaA.left()) < 2);
    }

    @Test
    void syntheticFixturePdfMatchesCommittedOutputPositions() throws IOException {
        byte[] input;
        byte[] expectedPdf;
        try (InputStream in = getClass().getResourceAsStream("/synth/grid-tracks/input.html")) {
            assertNotNull(in, "synth/grid-tracks/input.html missing from test resources");
            input = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/grid-tracks/output.pdf")) {
            assertNotNull(in, "synth/grid-tracks/output.pdf missing from test resources");
            expectedPdf = in.readAllBytes();
        }
        Path in = Files.write(dir.resolve("input.html"), input);
        Path out = dir.resolve("output.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<String> expected = positions(expectedPdf);
        List<String> actual = positions(Files.readAllBytes(out));
        assertEquals(expected.size(), actual.size(), "extracted character counts differ");
        for (int i = 0; i < expected.size(); i++) {
            assertEquals(expected.get(i), actual.get(i), "extracted character " + i);
        }
        StringBuilder text = new StringBuilder();
        for (String entry : actual.subList(1, actual.size())) {
            text.append(entry.split("\\|")[1]);
        }
        assertTrue(text.toString().contains("FrAlpha"), text.toString());
        assertTrue(text.toString().contains("MmBeta"), text.toString());
        assertTrue(text.toString().contains("AreaDelta"), text.toString());
    }

    private static List<String> positions(byte[] pdf) throws IOException {
        List<String> out = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            int pages = doc.getNumberOfPages();
            out.add("pages=" + pages);
            for (int page = 1; page <= pages; page++) {
                int pageNo = page;
                PDFTextStripper stripper = new PDFTextStripper() {
                    @Override
                    protected void processTextPosition(TextPosition t) {
                        out.add(pageNo + "|" + t.getUnicode() + "|"
                                + Math.round(t.getXDirAdj() * 100) + "|" + Math.round(t.getYDirAdj() * 100));
                    }
                };
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                stripper.getText(doc);
            }
        }
        return out;
    }
}
