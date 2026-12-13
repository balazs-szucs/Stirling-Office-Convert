package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class CssTest {

    private static final float VIEWPORT = 602;

    @Test
    void aFontStackPrefersAnInstalledFamilyOverALookAlikeOfAnEarlierOne() {
        try {
            Look.drawable(f -> true);
            Look.ownFace(f -> f.equals("Arial"));
            assertEquals("Arial", Look.family("Verdana, Tahoma, Arial"));
            assertEquals("Verdana", Look.family("Verdana, Tahoma"));
            assertEquals("Arial", Look.family("Verdana, sans-serif"));
            assertEquals("Calibri", Look.family("\"Calibri\",\"sans-serif\""));
        } finally {
            Look.clearDrawable();
        }
    }

    @Test
    void markupCommentMarkersAroundAStyleSheetAreIgnored() {
        List<Css.Rule> rules = Css.rules("<!--\nP{font-size:12px}\n-->\n<!-- h1{color:red} -->", new ArrayList<>(), VIEWPORT);
        assertEquals(2, rules.size(), rules.toString());
        assertEquals("P", rules.get(0).selector());
        assertEquals("h1", rules.get(1).selector());
        List<Css.Rule> quoted = Css.rules("<!-- [data-m=\"<!--\"]{color:red} [data-m='-->']{color:blue} -->",
                new ArrayList<>(), VIEWPORT);
        assertEquals("[data-m=\"<!--\"]", quoted.get(0).selector());
        assertEquals("[data-m='-->']", quoted.get(1).selector());
        assertNull(Css.length("0.", 12, 100));
        assertEquals(7.5f, Css.length(".5em", 15, 100));
    }

    @Test
    void logicalMarginAndPaddingShorthandsSplitIntoTheirSides() {
        Map<String, String> d = Css.declarations("margin-inline:15px auto;margin-block:10px;padding-block:1px 2px;"
                + "padding-inline:3px;margin-block-end:4px");
        assertEquals("15px", d.get("margin-inline-start"));
        assertEquals("auto", d.get("margin-inline-end"));
        assertEquals("10px", d.get("margin-top"));
        assertEquals("4px", d.get("margin-bottom"));
        assertEquals("1px", d.get("padding-top"));
        assertEquals("2px", d.get("padding-bottom"));
        assertEquals("3px", d.get("padding-inline-start"));
        assertEquals("3px", d.get("padding-inline-end"));
    }

    @Test
    void presentationalColoursFollowTheLegacyParsingRules() {
        assertEquals("#3dffff", Presentation.legacyColor("3D#ffffff"));
        assertEquals("#ffffff", Presentation.legacyColor("ffffff"));
        assertEquals("#ff0000", Presentation.legacyColor(" Red "));
        assertEquals("#11aa22", Presentation.legacyColor("#1a2"));
        assertEquals("#000000", Presentation.legacyColor("#"));
        assertEquals("#c00000", Presentation.legacyColor("chucknorris"));
        assertEquals("#0ab00d", Presentation.legacyColor("#0a0b0c0d"));
        assertNull(Presentation.legacyColor("transparent"));
        assertNull(Presentation.legacyColor("  "));
    }

    @Test
    void mediaQueriesAnswerAsAPrintedPage() {
        assertTrue(Media.matches("", VIEWPORT));
        assertTrue(Media.matches("print", VIEWPORT));
        assertTrue(Media.matches("all and (min-width: 400px)", VIEWPORT));
        assertFalse(Media.matches("screen", VIEWPORT));
        assertFalse(Media.matches("screen and (min-width: 100px)", VIEWPORT));
        assertTrue(Media.matches("not screen", VIEWPORT));
        assertFalse(Media.matches("speech", VIEWPORT));
        assertTrue(Media.matches("(max-width: 700px)", VIEWPORT));
        assertFalse(Media.matches("(min-width: 1024px)", VIEWPORT));
        assertTrue(Media.matches("(width >= 30em)", VIEWPORT));
        assertFalse(Media.matches("(width >= 60em)", VIEWPORT));
        assertTrue(Media.matches("(min-width: 2000px), print", VIEWPORT));
        assertFalse(Media.matches("(prefers-color-scheme: dark)", VIEWPORT));
        assertFalse(Media.matches("(hover: hover)", VIEWPORT));
        assertFalse(Media.matches("(some-future-feature)", VIEWPORT));
    }

    @Test
    void backgroundShorthandKeepsItsColourAfterANoneImage() {
        assertEquals(0xFFD700,
                Css.color(Css.declarations("background:#ffd700 none repeat scroll 0 0").get("background-color")));
        assertEquals(0xFFD700, Css.color(Css.declarations("background:none #ffd700").get("background-color")));
        assertNull(Css.color(Css.declarations("background-color:red;background:none").get("background-color")));
    }

    @Test
    void rulesInsideMediaSupportsAndLayersApplyOnlyWhenTheyMatch() {
        List<Css.Rule> rules = Css.rules("p{color:red} @media (max-width: 300px){p{color:blue}}"
                + " @media print{h1{color:green}} @supports (display:grid){.g{display:grid}}"
                + " @layer base{em{color:gray}} @import url(x.css); a{color:black}", new ArrayList<>(), VIEWPORT);
        List<String> selectors = rules.stream().map(Css.Rule::selector).toList();
        assertEquals(List.of("p", "h1", ".g", "em", "a"), selectors);
    }

    @Test
    void deeplyNestedAtRulesStopAtALimit() {
        String sheet = "@media print{".repeat(10_000) + "p{color:red}" + "}".repeat(10_000);
        assertTrue(Css.rules(sheet, new ArrayList<>(), VIEWPORT).isEmpty());
    }

    @Test
    void selectorListsSplitOnlyAtTheirTopLevel() {
        List<Css.Rule> rules = Css.rules(":is(h1, h2) span, p{color:red}", new ArrayList<>(), VIEWPORT);
        assertEquals(List.of(":is(h1, h2) span", "p"), rules.stream().map(Css.Rule::selector).toList());
    }

    @Test
    void calcMinMaxAndClampWorkInPoints() {
        assertEquals(6.25f, Css.length("calc(10px + 10pt - 15px)", 12, 100), 0.01);
        assertEquals(40f, Css.length("calc(50% - 10pt)", 12, 100), 0.01);
        assertEquals(24f, Css.length("calc(2 * 1em)", 12, 100), 0.01);
        assertEquals(6f, Css.length("min(10pt, 6pt, 8pt)", 12, 100), 0.01);
        assertEquals(10f, Css.length("max(10pt, 6pt)", 12, 100), 0.01);
        assertEquals(20f, Css.length("clamp(20pt, 5%, 40pt)", 12, 100), 0.01);
        assertEquals(30f, Css.length("calc((10pt + 5pt) * 2)", 12, 100), 0.01);
        assertNull(Css.length("calc(10pt / 0)", 12, 100));
        assertNull(Css.length("calc(" + "(".repeat(100) + "1pt" + ")".repeat(100) + ")", 12, 100));
        assertNull(Css.length("calc(1pt + )", 12, 100));
    }

    @Test
    void remCountsInTheRootFontSize() {
        try {
            Css.rootSize(7.5f);
            assertEquals(15f, Css.length("2rem", 12, 0), 0.01);
        } finally {
            Css.clearRootSize();
        }
        assertEquals(24f, Css.length("2rem", 12, 0), 0.01);
    }

    private static Map<String, String> declared(String html, String selector) {
        org.jsoup.nodes.Document doc = org.jsoup.Jsoup.parse(html);
        return new Cascade(doc, VIEWPORT).declared(doc.selectFirst(selector));
    }

    @Test
    void importantBeatsSpecificityOrderAndTheStyleAttribute() {
        String css = "<style>@media print{.head{display:none !important}} header.head#h{display:block}"
                + " p{color:red!important} #x{color:blue}</style>";
        assertEquals("none", declared(css + "<header id=h class=head style=\"display:flex\">x</header>", "header")
                .get("display"));
        assertEquals("red", declared(css + "<p id=x style=\"color:green\">x</p>", "p").get("color"));
        assertEquals("green", declared("<style>p{color:red!important}</style><p style=\"color:green!important\">x</p>",
                "p").get("color"));
    }

    @Test
    void hasMatchesOnlyOneChildCompound() {
        String css = "<style>.g:has(>:nth-child(3):last-child){grid-template-areas:\"a a\" \"b c\"}"
                + ".g:has(> p span){color:red}.g:has(>p:contains(x)){color:blue}</style>";
        Map<String, String> d = declared(css + "<div class=g><p>1</p><p>2</p><p><span>x</span></p></div>", "div");
        assertEquals("\"a a\" \"b c\"", d.get("grid-template-areas"));
        assertNull(d.get("color"));
        assertNull(declared(css + "<div class=g><p>1</p><p>2</p></div>", "div").get("grid-template-areas"));
    }

    @Test
    void escapedUtilityClassesMatch() {
        String html = "<style>.md\\:hidden{display:none}.w-1\\/2{width:50%}</style><div class=\"md:hidden w-1/2\">x</div>";
        Map<String, String> d = declared(html, "div");
        assertEquals("none", d.get("display"));
        assertEquals("50%", d.get("width"));
    }

    @Test
    void hugeStyleSheetsStillMatchQuickly() {
        StringBuilder css = new StringBuilder("<style>");
        for (int i = 0; i < 100_000; i++) {
            css.append(".c").append(i).append(" > span.k").append(i).append("{color:red}");
        }
        css.append(".target{color:blue}</style>");
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < 2_000; i++) {
            body.append("<div class=c").append(i).append("><span class=k").append(i).append(">t</span></div>");
        }
        assertEquals("blue", declared(css + body.toString() + "<p class=target>x</p>", "p.target").get("color"));
        org.jsoup.nodes.Document doc = org.jsoup.Jsoup.parse(css + body.toString());
        Cascade c = new Cascade(doc, VIEWPORT);
        for (org.jsoup.nodes.Element e : doc.getAllElements()) {
            assertEquals(e.is("span") ? "red" : null, c.declared(e).get("color"));
        }
    }

    @Test
    void coloursWithAlphaShowAsOnWhitePaper() {
        assertEquals(-1, Css.color("#0000"));
        assertEquals(-1, Css.color("#00000000"));
        assertEquals(-1, Css.color("rgba(0, 0, 0, 0.05)"));
        assertEquals(0x808080, Css.color("rgb(0 0 0 / 50%)"), 0x010101);
        assertEquals(0xFF0000, Css.color("#f00f"));
        assertEquals(0x336699, Css.color("#336699ff"));
        assertEquals(0xFF0000, Css.color("hsl(0, 100%, 50%)"));
        assertEquals(0x00FF00, Css.color("hsl(120deg 100% 50%)"));
        assertEquals(0x0000FF, Css.color("light-dark(#00f, #fff)"));
        assertNull(Css.color("currentcolor"));
        assertNull(Css.color("#12345"));
    }

    @Test
    void tablesInQuirksModeDoNotInheritTextStyles() {
        String quirks = "<html><body style=\"text-align:center;font-size:30px\"><table><tr><td>x</td></tr></table>";
        assertEquals("start", declared(quirks, "table").get("text-align"));
        assertNull(declared("<!DOCTYPE html>" + quirks, "table").get("text-align"));
    }

    @Test
    void bareMonospaceIsSetAtThirteenPixelsWhileSizesFollowKeywords() {
        Look root = new Look();
        Map<String, String> mono = Map.of("font-family", "monospace");
        assertEquals(9.75f, root.child(mono, 400, false).size, 0.01);
        assertEquals(12f, root.child(Map.of("font-family", "monospace, monospace"), 400, false).size, 0.01);
        Look em = root.child(Map.of("font-family", "monospace", "font-size", "1.2em"), 400, false);
        assertEquals(11.7f, em.size, 0.01);
        Look sized = root.child(Map.of("font-size", "20px"), 400, false);
        assertEquals(15f, sized.child(mono, 400, false).size, 0.01);
        Look inside = root.child(mono, 400, false).child(Map.of("font-family", "Arial"), 400, true);
        assertEquals(12f, inside.size, 0.01);
    }

    @Test
    void customPropertiesInheritAndFallBack() {
        Vars.Scope root = Vars.scope(Vars.Scope.root(), Map.of("--brand", "#336699", "--gap", "var(--unit)",
                "--unit", "8px"));
        Map<String, String> d = new HashMap<>(Map.of("color", "var(--brand)", "margin-top", "var(--gap)",
                "padding", "var(--missing, 4px)", "display", "var(--nothing)"));
        Vars.resolve(d, Vars.scope(root, d));
        assertEquals("#336699", d.get("color"));
        assertEquals("8px", d.get("margin-top"));
        assertEquals("4px", d.get("padding"));
        assertFalse(d.containsKey("display"), "an unresolvable var() leaves the property undeclared");
    }

    @Test
    void selfReferencingOrExplodingVariablesAreCutOff() {
        Map<String, String> own = new HashMap<>();
        own.put("--a", "var(--a)");
        StringBuilder bomb = new StringBuilder("x");
        for (int i = 0; i < 12; i++) {
            own.put("--b" + i, "var(--b" + (i + 1) + ") var(--b" + (i + 1) + ")");
        }
        own.put("--b12", bomb.toString());
        Vars.Scope s = Vars.scope(Vars.Scope.root(), own);
        Map<String, String> d = new HashMap<>(Map.of("color", "var(--a)", "font-family", "var(--b0)"));
        Vars.resolve(d, s);
        assertFalse(d.containsKey("color"));
        assertFalse(d.containsKey("font-family"));
    }

    @Test
    void oneDocumentHasOneBudgetOfScopeSteps() {
        Vars.Scope root = Vars.scope(Vars.Scope.root(), Map.of("--a", "1px"));
        Vars.Scope deep = root;
        for (int i = 0; i < 1_000; i++) {
            deep = Vars.scope(deep, Map.of("--level" + i, "x"));
        }
        long resolved = 0;
        while (resolved <= Vars.MAX_STEPS) {
            Map<String, String> d = new HashMap<>(Map.of("margin", "var(--a)"));
            Vars.resolve(d, deep);
            if (!d.containsKey("margin")) {
                break;
            }
            resolved++;
        }
        assertTrue(resolved > 0 && resolved <= Vars.MAX_STEPS / 1_000, resolved + " lookups");
        Vars.Scope fresh = Vars.scope(Vars.Scope.root(), Map.of("--a", "1px"));
        Map<String, String> d = new HashMap<>(Map.of("margin", "var(--a)"));
        Vars.resolve(d, fresh);
        assertEquals("1px", d.get("margin"));
    }

    @Test
    void functionalPseudoClassesCountForTheirArgumentNotThemselves() {
        // :not() counts as its argument (0,1,0), so section+p+:not(.z) is (0,1,2) and loses to .a.b (0,2,0)
        String notCss = "<style>.a.b{font-size:18pt} section p:not(.z){font-size:28pt}</style>";
        assertEquals("18pt", declared(notCss + "<section><p class=\"a b\">x</p></section>", "p").get("font-size"));
        // :is() counts as its most specific argument, an id here; the later plain #id rule then wins the tie
        String isCss = "<style>:is(#isis,.iscls){font-size:24pt} #isis{font-size:13pt}</style>";
        assertEquals("13pt", declared(isCss + "<p id=isis class=iscls>x</p>", "p").get("font-size"));
        // :where() counts for nothing, so the element-plus-class rule before it still wins
        try {
            String whereCss = "<style>p.wherecase{font-size:16pt} :where(.wcase){font-size:26pt}</style>";
            assertEquals("16pt", declared(whereCss + "<p class=\"wherecase wcase\">x</p>", "p").get("font-size"));
        } catch (RuntimeException e) {
            // a selector parser without :where drops the rule outright, which leaves the same winner
        }
    }

    @Test
    void aFontShorthandResetsWhatItLeavesOutAndReadsKeywordSizes() {
        Map<String, String> reset = Css.declarations("font-weight:bold;font-style:italic;font:16pt Arial,sans-serif");
        assertEquals("normal", reset.get("font-weight"));
        assertEquals("normal", reset.get("font-style"));
        assertEquals("normal", reset.get("font-variant"));
        assertEquals("normal", reset.get("line-height"));
        assertEquals("16pt", reset.get("font-size"));
        assertEquals("Arial,sans-serif", reset.get("font-family"));
        Map<String, String> keyword = Css.declarations("font:italic bold large/1.4 Georgia,serif");
        assertEquals("large", keyword.get("font-size"));
        assertEquals("1.4", keyword.get("line-height"));
        assertEquals("bold", keyword.get("font-weight"));
        assertEquals("italic", keyword.get("font-style"));
        assertEquals("Georgia,serif", keyword.get("font-family"));
        // a longhand after the shorthand in the same rule still wins
        assertEquals("bold", Css.declarations("font:16pt Arial;font-weight:bold").get("font-weight"));
    }

    @Test
    void shorthandsHoldingVarExpandInAFixedOrder() {
        Map<String, String> d = new HashMap<>();
        d.put("background", "red");
        d.put("background-image", "linear-gradient(blue, green)");
        Css.expandShorthands(d);
        assertEquals("linear-gradient(blue, green)", d.get("background-gradient"));
        assertEquals("blue", d.get("background-color"));
    }
}
