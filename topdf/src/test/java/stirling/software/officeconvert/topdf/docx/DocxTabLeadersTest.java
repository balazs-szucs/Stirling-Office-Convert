package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/**
 * Tab stops and tab leaders in DOCX: alignment geometry (left/center/right/decimal/default stops),
 * leader glyphs (dot, hyphen, underscore, middleDot, none) as extracted characters and raster ink,
 * bar tab stops, literal tab characters in runs, style-defined stops and TOC-like PAGEREF lines.
 * Page is Letter with 72 pt margins, so the text column runs from 72 pt to 540 pt.
 */
class DocxTabLeadersTest {

    private static final String FONT = "Liberation Sans";

    private static final String DEFAULTS = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"" + FONT
            + "\" w:hAnsi=\"" + FONT + "\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>"
            + "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>";

    private static final String RIGHT_DOT = "<w:tabs><w:tab w:val=\"right\" w:leader=\"dot\" w:pos=\"9360\"/></w:tabs>";

    private static final String LEFT_DOT = "<w:tabs><w:tab w:val=\"left\" w:leader=\"dot\" w:pos=\"2880\"/></w:tabs>";

    private static final float MARGIN = 72;

    private static final float RIGHT_EDGE = 540;

    @TempDir
    Path dir;

    private DocxDoc.Rendered render(String name, String body) throws IOException {
        return DocxDoc.render(dir, name, new DocxDoc().styles(DEFAULTS).body(body).bytes());
    }

    private static String para(String pPr, String runs) {
        return "<w:p><w:pPr>" + pPr + "</w:pPr>" + runs + "</w:p>";
    }

    private static String run(String inner) {
        return "<w:r>" + inner + "</w:r>";
    }

    private static String text(String t) {
        return "<w:t xml:space=\"preserve\">" + t + "</w:t>";
    }

    private static String entry(String pPr, String label, String number) {
        return para(pPr, run(text(label)) + run("<w:tab/>" + text(number)));
    }

    record Ch(String u, float x, float y, float w) {}

    private static List<Ch> chars(PDDocument d) throws IOException {
        List<Ch> out = new ArrayList<>();
        PDFTextStripper s = new PDFTextStripper() {
            @Override
            protected void writeString(String text, List<TextPosition> positions) {
                for (TextPosition p : positions) {
                    out.add(new Ch(p.getUnicode(), p.getXDirAdj(), p.getYDirAdj(), p.getWidth()));
                }
            }
        };
        s.setSortByPosition(true);
        s.getText(d);
        return out;
    }

    private static List<Ch> chars(DocxDoc.Rendered r) throws IOException {
        try (PDDocument d = r.open()) {
            return chars(d);
        }
    }

    // Start and end x of the first run of consecutive characters spelling target on one line
    private static float[] runOf(List<Ch> chars, String target) {
        for (int i = 0; i + target.length() <= chars.size(); i++) {
            boolean match = true;
            for (int k = 0; k < target.length(); k++) {
                Ch c = chars.get(i + k);
                if (!c.u().equals(String.valueOf(target.charAt(k))) || Math.abs(c.y() - chars.get(i).y()) > 1) {
                    match = false;
                    break;
                }
            }
            if (match) {
                Ch first = chars.get(i);
                Ch last = chars.get(i + target.length() - 1);
                return new float[] {first.x(), last.x() + last.w(), first.y()};
            }
        }
        throw new AssertionError("no run " + target + " in " + chars.size() + " chars");
    }

    private static int countBetween(List<Ch> chars, String u, float x0, float x1, float y) {
        int n = 0;
        for (Ch c : chars) {
            if (c.u().equals(u) && Math.abs(c.y() - y) < 1 && c.x() > x0 && c.x() < x1) {
                n++;
            }
        }
        return n;
    }

    private static BufferedImage raster(DocxDoc.Rendered r) throws IOException {
        try (PDDocument d = r.open()) {
            return new PDFRenderer(d).renderImage(0, 2);
        }
    }

    // Dark pixels in a pt rectangle (y measured from the top of the page) at scale 2
    private static int darkIn(BufferedImage img, float x0, float x1, float y0, float y1) {
        int n = 0;
        for (int py = (int) (y0 * 2); py < (int) (y1 * 2) && py < img.getHeight(); py++) {
            for (int px = (int) (x0 * 2); px < (int) (x1 * 2) && px < img.getWidth(); px++) {
                int rgb = img.getRGB(px, py);
                if ((rgb >> 16 & 255) < 128 && (rgb >> 8 & 255) < 128 && (rgb & 255) < 128) {
                    n++;
                }
            }
        }
        return n;
    }

    private static int darkIn(PDDocument d, float x0, float x1, float y0, float y1) throws IOException {
        return darkIn(new PDFRenderer(d).renderImage(0, 2), x0, x1, y0, y1);
    }

    @Test
    void aRightDottedLeaderFillsToTheRightStop() throws IOException {
        DocxDoc.Rendered r = render("rdot", entry(RIGHT_DOT, "Chapter One", "42"));
        List<Ch> chars = chars(r);
        float[] digits = runOf(chars, "42");
        assertEquals(RIGHT_EDGE, digits[1], 0.6, "the number ends at the right tab stop");
        float[] label = runOf(chars, "One");
        assertTrue(countBetween(chars, ".", label[1], digits[0], digits[2]) >= 100,
                "a long run of leader dots between the title and the number");
        BufferedImage img = raster(r);
        assertTrue(darkIn(img, label[1] + 2, digits[0] - 2, digits[2] - 2, digits[2] + 1) > 100,
                "dot ink is rasterised on the baseline");
    }

    @Test
    void hyphenUnderscoreAndMiddleDotLeadersRender() throws IOException {
        DocxDoc.Rendered hy = render("rhyph", entry(RIGHT_DOT.replace("dot", "hyphen"), "Chapter One", "42"));
        List<Ch> hc = chars(hy);
        float[] hd = runOf(hc, "42");
        assertEquals(RIGHT_EDGE, hd[1], 0.6);
        float[] hl = runOf(hc, "One");
        assertTrue(countBetween(hc, "-", hl[1], hd[0], hd[2]) >= 100, "hyphen leaders fill the tab");
        assertTrue(darkIn(raster(hy), hl[1] + 2, hd[0] - 2, hd[2] - 6, hd[2] - 2) > 100,
                "hyphen ink sits above the baseline");

        DocxDoc.Rendered un = render("runder", entry(RIGHT_DOT.replace("dot", "underscore"), "Chapter One", "42"));
        List<Ch> uc = chars(un);
        float[] ud = runOf(uc, "42");
        float[] ul = runOf(uc, "One");
        assertEquals(RIGHT_EDGE, ud[1], 0.6);
        assertTrue(darkIn(raster(un), ul[1] + 2, ud[0] - 2, ud[2], ud[2] + 2) > 400,
                "the underscore leader is a continuous rule under the tab space");

        DocxDoc.Rendered md = render("rmiddle", entry(RIGHT_DOT.replace("dot", "middleDot"), "Chapter One", "42"));
        List<Ch> mc = chars(md);
        float[] mdd = runOf(mc, "42");
        float[] ml = runOf(mc, "One");
        assertEquals(RIGHT_EDGE, mdd[1], 0.6);
        assertTrue(countBetween(mc, "\u00B7", ml[1], mdd[0], mdd[2]) >= 100, "middle-dot leaders fill the tab");
    }

    @Test
    void aRightTabWithoutALeaderDrawsNothingBetween() throws IOException {
        for (String tabs : new String[] {RIGHT_DOT.replace("dot", "none"),
                "<w:tabs><w:tab w:val=\"right\" w:pos=\"9360\"/></w:tabs>"}) {
            DocxDoc.Rendered r = render("rnone" + tabs.length(), entry(tabs, "Chapter One", "42"));
            List<Ch> chars = chars(r);
            float[] digits = runOf(chars, "42");
            float[] label = runOf(chars, "One");
            assertEquals(RIGHT_EDGE, digits[1], 0.6);
            assertEquals(0, countBetween(chars, ".", label[1], digits[0], digits[2]), "no leader characters");
            assertTrue(darkIn(raster(r), label[1] + 2, digits[0] - 2, digits[2] - 2, digits[2] + 1) < 20,
                    "no leader ink between the title and the number");
        }
    }

    @Test
    void leftCentreAndDecimalStopsAlignWithTheirLeaders() throws IOException {
        DocxDoc.Rendered left = render("ldot", entry(LEFT_DOT, "Alpha", "Beta"));
        List<Ch> lc = chars(left);
        float[] beta = runOf(lc, "Beta");
        assertEquals(MARGIN + 144, beta[0], 0.6, "a left stop starts the following text at the stop");
        float[] alpha = runOf(lc, "Alpha");
        assertTrue(countBetween(lc, ".", alpha[1], beta[0], beta[2]) >= 30, "left-stop dots");

        String centre = "<w:tabs><w:tab w:val=\"center\" w:leader=\"dot\" w:pos=\"4680\"/></w:tabs>";
        DocxDoc.Rendered cen = render("cdot", entry(centre, "Alpha", "Beta"));
        float[] cb = runOf(chars(cen), "Beta");
        assertEquals(MARGIN + 234, (cb[0] + cb[1]) / 2, 0.8, "a centre stop centres the following text");

        String decimal = "<w:tabs><w:tab w:val=\"decimal\" w:leader=\"dot\" w:pos=\"4680\"/></w:tabs>";
        DocxDoc.Rendered dec = render("decdot", entry(decimal, "Alpha", "12.5"));
        List<Ch> dc = chars(dec);
        float[] value = runOf(dc, "12.5");
        // The decimal point itself sits on the stop: "12" is 11.12 pt wide at 10 pt Liberation Sans
        assertEquals(MARGIN + 234, value[0] + 11.12f, 0.8, "a decimal stop aligns on the decimal point");
        float[] da = runOf(dc, "Alpha");
        assertTrue(countBetween(dc, ".", da[1], value[0], value[2]) >= 50, "decimal-stop dots");
    }

    @Test
    void defaultStopsAndADefaultTabStopAdvance() throws IOException {
        DocxDoc.Rendered r = render("deftab", entry("", "Alpha", "Beta"));
        assertEquals(MARGIN + 36, runOf(chars(r), "Beta")[0], 0.6, "the next default stop at 0.5 inch");

        DocxDoc d = new DocxDoc().styles(DEFAULTS)
                .body(entry("", "Alpha", "B") .replace("</w:p>", "") + run("<w:tab/>" + text("C")) + "</w:p>");
        d.part("settings.xml", "settings",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.settings+xml",
                "<w:settings " + DocxDoc.NS + "><w:defaultTabStop w:val=\"360\"/></w:settings>");
        DocxDoc.Rendered custom = DocxDoc.render(dir, "def18", d.bytes());
        List<Ch> chars = chars(custom);
        assertEquals(MARGIN + 36, runOf(chars, "B")[0], 0.6, "18 pt stops: after Alpha comes 36 pt");
        assertEquals(MARGIN + 54, runOf(chars, "C")[0], 0.6, "and the stop after that at 54 pt");
    }

    @Test
    void aTabPastTheLastCustomStopUsesANextDefaultStop() throws IOException {
        String one = "<w:tabs><w:tab w:val=\"left\" w:leader=\"dot\" w:pos=\"1440\"/></w:tabs>";
        DocxDoc.Rendered r = render("past", entry(one, "AlphaBetaGammaDeltaEpsilon", "Zulu"));
        assertEquals(MARGIN + 144, runOf(chars(r), "Zulu")[0], 0.6,
                "the passed custom stop and its leader are skipped for the next default stop");
    }

    @Test
    void literalTabCharactersInRunsActAsTabStops() throws IOException {
        DocxDoc.Rendered raw = render("litraw", para(RIGHT_DOT, run(text("Chapter One\t42"))));
        List<Ch> rc = chars(raw);
        float[] rd = runOf(rc, "42");
        assertEquals(RIGHT_EDGE, rd[1], 0.6, "a literal tab reaches the right stop");
        float[] rl = runOf(rc, "One");
        assertTrue(countBetween(rc, ".", rl[1], rd[0], rd[2]) >= 100, "and draws the stop's leader");

        DocxDoc.Rendered ent = render("litent", para(RIGHT_DOT,
                run("<w:t xml:space=\"preserve\">Chapter One&#x9;42</w:t>")));
        List<Ch> ec = chars(ent);
        float[] ed = runOf(ec, "42");
        assertEquals(RIGHT_EDGE, ed[1], 0.6, "a &#x9; reference reaches the right stop");
        float[] el = runOf(ec, "One");
        assertTrue(countBetween(ec, ".", el[1], ed[0], ed[2]) >= 100, "and draws the stop's leader");
    }

    @Test
    void aBarTabStopDrawsABarButTabsSkipIt() throws IOException {
        String bar = "<w:tabs><w:tab w:val=\"bar\" w:pos=\"2880\"/></w:tabs>";
        DocxDoc.Rendered r = render("bartab", entry(bar, "Alpha", "Beta"));
        List<Ch> chars = chars(r);
        float[] beta = runOf(chars, "Beta");
        // Word draws the bar at its stop but a tab character never stops there:
        // it goes to the next regular (here default) stop instead
        assertEquals(MARGIN + 36, beta[0], 0.6, "text after a tab skips the bar stop for the next regular stop");
        BufferedImage img = raster(r);
        // The bar spans the line height: ink above the cap height of the following text, at the stop
        assertTrue(darkIn(img, MARGIN + 142, MARGIN + 146, beta[2] - 10, beta[2] - 7) >= 3,
                "a vertical bar is drawn at the stop");

        // The bar is drawn on every line of the paragraph, even with no tab character at all
        DocxDoc.Rendered noTab = render("bartabnotab",
                para(bar, run(text("AlphaNoTab"))) + para(bar, run(text("SecondLine"))));
        List<Ch> nc = chars(noTab);
        BufferedImage nimg = raster(noTab);
        float[] first = runOf(nc, "AlphaNoTab");
        float[] second = runOf(nc, "SecondLine");
        assertTrue(darkIn(nimg, MARGIN + 142, MARGIN + 146, first[2] - 10, first[2] - 7) >= 3,
                "the bar is drawn on a line with no tab character");
        assertTrue(darkIn(nimg, MARGIN + 142, MARGIN + 146, second[2] - 10, second[2] - 7) >= 3,
                "the bar is drawn on the next line too");
    }

    @Test
    void styleDefinedStopsAndTocFieldLinesKeepTheirLeaders() throws IOException {
        String styled = "<w:style w:type=\"paragraph\" w:styleId=\"TOC1\"><w:name w:val=\"toc 1\"/><w:pPr>"
                + RIGHT_DOT + "</w:pPr></w:style>";
        String body = "<w:p><w:pPr><w:pStyle w:val=\"TOC1\"/></w:pPr>" + run(text("Styled Chapter"))
                + run("<w:tab/>" + text("7")) + "</w:p>";
        DocxDoc.Rendered rs = DocxDoc.render(dir, "styletab", new DocxDoc().styles(DEFAULTS + styled)
                .body(body).bytes());
        List<Ch> sc = chars(rs);
        float[] sd = runOf(sc, "7");
        assertEquals(RIGHT_EDGE, sd[1], 0.6, "the style's right stop aligns the number");
        float[] sl = runOf(sc, "Chapter");
        assertTrue(countBetween(sc, ".", sl[1], sd[0], sd[2]) >= 100, "the style's dot leader is drawn");

        String field = run("<w:fldChar w:fldCharType=\"begin\"/>")
                + run("<w:instrText xml:space=\"preserve\"> PAGEREF _Toc1 \\h </w:instrText>")
                + run("<w:fldChar w:fldCharType=\"separate\"/>") + run(text("42"))
                + run("<w:fldChar w:fldCharType=\"end\"/>");
        DocxDoc.Rendered rf = render("pageref", para(RIGHT_DOT, run(text("Field Chapter")) + run("<w:tab/>") + field));
        List<Ch> fc = chars(rf);
        float[] fd = runOf(fc, "42");
        assertEquals(RIGHT_EDGE, fd[1], 0.6, "a PAGEREF result after a tab aligns at the stop");
        float[] fl = runOf(fc, "Chapter");
        assertTrue(countBetween(fc, ".", fl[1], fd[0], fd[2]) >= 100, "the TOC line keeps its dot leader");

        String simple = "<w:fldSimple w:instr=\" PAGEREF _Toc2 \\\\h \">" + run(text("43")) + "</w:fldSimple>";
        DocxDoc.Rendered rfs = render("pagerefs", para(RIGHT_DOT,
                run(text("Simple Chapter")) + run("<w:tab/>") + simple));
        assertEquals(RIGHT_EDGE, runOf(chars(rfs), "43")[1], 0.6, "a fldSimple PAGEREF aligns too");
    }

    @Test
    void theSynthTabLeadersTrioConvertsWithTheSameGeometry() throws IOException {
        byte[] input = resource("/synth/tab-leaders/input.docx");
        byte[] expected = resource("/synth/tab-leaders/output.pdf");
        assertTrue(new String(resource("/synth/tab-leaders/README.txt"), StandardCharsets.UTF_8)
                .contains("tab"), "the trio readme describes the fixture");

        Path in = Files.write(dir.resolve("trio.docx"), input);
        Path out = dir.resolve("trio.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument d = Loader.loadPDF(Files.readAllBytes(out))) {
            assertTrioGeometry(chars(d), d);
        }
        try (PDDocument d = Loader.loadPDF(expected)) {
            assertTrioGeometry(chars(d), d);
        }
    }

    private static void assertTrioGeometry(List<Ch> chars, PDDocument d) throws IOException {
        float[] n42 = runOf(chars, "42");
        assertEquals(RIGHT_EDGE, n42[1], 0.6, "input line 1 ends at the right stop");
        assertTrue(countBetween(chars, ".", runOf(chars, "One")[1], n42[0], n42[2]) >= 100, "line 1 dots");
        assertEquals(MARGIN + 144, runOf(chars, "Beta")[0], 0.6, "the left-stop line starts Beta at 144 pt");
        assertEquals(MARGIN + 36, runOf(chars, "Gamma")[0], 0.6, "the default-stop line starts Gamma at 36 pt");
        float[] n99 = runOf(chars, "99");
        assertEquals(RIGHT_EDGE, n99[1], 0.6, "the literal-tab line ends at the right stop");
        assertTrue(darkIn(d, 200, 400, n42[2] - 2, n42[2] + 1) > 100, "line 1 dot ink is rasterised");
        float[] after = runOf(chars, "AfterBar");
        assertEquals(MARGIN + 36, after[0], 0.6,
                "the bar-stop line starts AfterBar at the next regular stop, not at the bar");
        assertTrue(darkIn(d, MARGIN + 142, MARGIN + 146, after[2] - 10, after[2] - 7) >= 3,
                "the bar-stop line draws its bar");
    }

    private static byte[] resource(String path) throws IOException {
        try (InputStream in = DocxTabLeadersTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "missing test resource " + path);
            return in.readAllBytes();
        }
    }
}
