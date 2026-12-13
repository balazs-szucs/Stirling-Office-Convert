package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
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

import stirling.software.officeconvert.topdf.OfficeToPdf;

class CssNestingTest {

    private static final float VIEWPORT = 602;

    @TempDir
    Path dir;

    private static Map<String, String> declared(String html, String selector) {
        Document doc = Jsoup.parse(html);
        Element e = doc.selectFirst(selector);
        assertNotNull(e, selector);
        return new Cascade(doc, VIEWPORT).declared(e);
    }

    private static List<String> selectors(List<Css.Rule> rules) {
        return rules.stream().map(Css.Rule::selector).toList();
    }

    @Test
    void nestedRulesFlattenAtParseWithParentSubstitution() {
        List<Css.Rule> rules = Css.rules(".card{color:red; & h2{color:blue} &.active{color:green}"
                + " > p{margin-top:1px} span{color:gray} & .deep{&.on{color:black}}}"
                + ".a,.b{& i{color:out} > b{color:in}}", new ArrayList<>(), VIEWPORT);
        assertEquals(List.of(".card", ".card h2", ".card.active", ".card > p", ".card span",
                ".card .deep.on", ".a i", ".b i", ".a > b", ".b > b"), selectors(rules), rules.toString());
        assertEquals("red", rules.get(0).declarations().get("color"));
        assertEquals("blue", rules.get(1).declarations().get("color"));
        assertEquals("black", rules.get(5).declarations().get("color"));
    }

    @Test
    void nestedLeadingCombinatorsAreRelativeSelectors() {
        // + comes after ~ so the adjacent sibling wins at equal specificity; the later p only matches ~
        String css = "<style>.wrap{> p{color:red} ~ p{color:green} + p{color:blue} em{color:orange}}</style>";
        String body = "<div class=wrap><p id=child>x</p><em id=inner>y</em></div>"
                + "<p id=next>n</p><span>m</span><p id=later>l</p>";
        assertEquals("red", declared(css + body, "#child").get("color"));
        assertEquals("orange", declared(css + body, "#inner").get("color"));
        assertEquals("blue", declared(css + body, "#next").get("color"));
        assertEquals("green", declared(css + body, "#later").get("color"));
    }

    @Test
    void nestedAmpersandCanSitInTheMiddleAndRepeat() {
        String css = "<style>.outer{.mid &{color:red} & &{color:blue}}</style>";
        String body = "<div class=mid><div class=outer id=first><div class=outer id=second></div></div></div>";
        assertEquals("red", declared(css + body, "#first").get("color"));
        assertEquals("blue", declared(css + body, "#second").get("color"),
                "the doubled & rule is later than .mid & at the same specificity");
    }

    @Test
    void mediaInsideARuleAndRulesInsideMediaNest() {
        String css = "<style>.card{color:red; @media print{color:blue; & h2{color:green}}"
                + " @media screen{color:yellow}} @media print{.box{& b{color:purple}}}</style>";
        String body = "<div class=card id=c><h2 id=h>x</h2></div><div class=box><b id=b>y</b></div>";
        assertEquals("blue", declared(css + body, "#c").get("color"));
        assertEquals("green", declared(css + body, "#h").get("color"));
        assertEquals("purple", declared(css + body, "#b").get("color"));
    }

    @Test
    void declarationsAfterANestedRuleKeepTheirOrder() {
        String after = "<style>.a{&{color:red} color:blue}</style><div class=a id=x></div>";
        String before = "<style>.a{color:blue; &{color:red}}</style><div class=a id=x></div>";
        assertEquals("blue", declared(after, "#x").get("color"));
        assertEquals("red", declared(before, "#x").get("color"));
    }

    @Test
    void deeplyNestedRulesStopAtTheLimit() {
        String sheet = ".a{" + "&{".repeat(2_000) + "color:red" + "}".repeat(2_001);
        assertTrue(Css.rules(sheet, new ArrayList<>(), VIEWPORT).isEmpty());
    }

    private static final String NTH_BODY = "<div id=t><span id=s0>s0</span>"
            + "<p class=cls id=a>A</p><span>s1</span><p class=cls id=b>B</p>"
            + "<p class=cls id=c>C</p><p class=other id=d>D</p></div>";

    @Test
    void nthChildOfCountsOnlySiblingsMatchingTheSelector() {
        String css = "<style>"
                + "#t p:nth-child(2 of .cls){color:red}"
                + "#t p:nth-child(odd of .cls){margin-top:1px}"
                + "#t p:nth-child(even of .cls){margin-bottom:2px}"
                + "#t p:nth-child(-n+2 of .cls){padding-top:3px}"
                + "#t p:nth-last-child(1 of .cls){font-weight:700}"
                + "#t .other:nth-child(1 of .cls){color:purple}"
                + "#t :nth-child(1 of .cls){letter-spacing:9px}"
                + "#t p:nth-child(2 of .cls, .other){line-height:2}"
                + "</style>";
        Map<String, String> a = declared(css + NTH_BODY, "#a");
        Map<String, String> b = declared(css + NTH_BODY, "#b");
        Map<String, String> c = declared(css + NTH_BODY, "#c");
        Map<String, String> d = declared(css + NTH_BODY, "#d");
        Map<String, String> s0 = declared(css + NTH_BODY, "#s0");

        assertNull(a.get("color"), "A is the 1st .cls sibling, not the 2nd");
        assertEquals("1px", a.get("margin-top"), "A is odd of .cls");
        assertEquals("3px", a.get("padding-top"), "A is within -n+2 of .cls");
        assertEquals("9px", a.get("letter-spacing"), "A is the 1st .cls sibling");
        assertNull(a.get("font-weight"));

        assertEquals("red", b.get("color"), "B is the 2nd .cls sibling although the 4th child");
        assertEquals("2px", b.get("margin-bottom"), "B is even of .cls");
        assertEquals("3px", b.get("padding-top"));
        assertEquals("2", b.get("line-height"), "B is 2nd of .cls, .other");
        assertEquals("1em", b.get("margin-top"), "B is not odd of .cls, so only the p default remains");

        assertEquals("1px", c.get("margin-top"), "C is odd of .cls");
        assertNull(c.get("padding-top"), "C is past -n+2 of .cls");
        assertEquals("700", c.get("font-weight"), "C is the last .cls sibling");

        assertNull(d.get("color"), "D does not match .cls, so :nth-child(1 of .cls) cannot match it");
        assertNull(d.get("font-weight"), "the last .cls sibling is C, not D");
        assertNull(s0.get("letter-spacing"), "s0 is the 1st child but not a .cls sibling");
    }

    @Test
    void nthChildOfAnPlusBFormsParse() {
        String body = "<div id=t><i class=x id=a>1</i><i id=z>z</i><i class=x id=b>2</i>"
                + "<i class=x id=c>3</i><i class=x id=d>4</i></div>";
        String css = "<style>#t .x:nth-child(3n-1 of .x){color:red}"
                + "#t .x:nth-child(n of .x){margin-top:5px}"
                + "#t .x:nth-child(0n+4 of .x){margin-bottom:6px}"
                + "#t .x:nth-child(+2N + 1 of .x){padding-top:7px}</style>";
        // .x siblings: a=1 odd, b=2, c=3 odd, d=4; 3n-1 gives 2,5,... so only b
        assertEquals("red", declared(css + body, "#b").get("color"));
        assertNull(declared(css + body, "#a").get("color"));
        assertEquals("5px", declared(css + body, "#d").get("margin-top"), "n matches every .x sibling");
        assertEquals("6px", declared(css + body, "#d").get("margin-bottom"), "0n+4 is the 4th .x sibling");
        assertEquals("7px", declared(css + body, "#c").get("padding-top"), "c is the 3rd .x sibling");
        assertNull(declared(css + body, "#b").get("padding-top"));
    }

    @Test
    void nthChildOfInsideNotStillNegates() {
        String css = "<style>#t p:not(:nth-child(1 of .cls)){color:gray}</style>";
        assertNull(declared(css + NTH_BODY, "#a").get("color"));
        assertEquals("gray", declared(css + NTH_BODY, "#b").get("color"));
        assertEquals("gray", declared(css + NTH_BODY, "#d").get("color"),
                "D is not the 1st .cls sibling, so the negation holds for it");
    }

    @Test
    void nthChildOfCountsItsSelectorTowardsSpecificity() {
        String css = "<style>p:nth-child(1 of .cls){color:red} p.cls{color:blue}</style>";
        assertEquals("red", declared(css + NTH_BODY, "#a").get("color"),
                "the earlier nth-of rule wins because its S counts towards specificity");
        assertEquals("blue", declared(css + NTH_BODY, "#b").get("color"));
    }

    @Test
    void anInvalidNthOfDropsOnlyItsRule() {
        String css = "<style>p:nth-child(2 of ){color:red} p:nth-child(foo of .cls){color:blue}"
                + " p{color:green}</style>";
        assertEquals("green", declared(css + NTH_BODY, "#a").get("color"));
        assertEquals("green", declared(css + NTH_BODY, "#b").get("color"));
    }

    record Word(String text, float y) {}

    private List<Word> words(Path pdf) throws IOException {
        List<Word> out = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    int at = 0;
                    for (String word : text.split("[ \\u00a0]")) {
                        String clean = word.strip();
                        if (!clean.isEmpty() && at < positions.size()) {
                            TextPosition p = positions.get(Math.min(at + word.indexOf(clean.charAt(0)),
                                    positions.size() - 1));
                            out.add(new Word(clean, p.getYDirAdj()));
                        }
                        at += word.length() + 1;
                    }
                }
            };
            stripper.setSortByPosition(false);
            stripper.getText(doc);
        }
        return out;
    }

    private float y(List<Word> words, String text) {
        return words.stream().filter(w -> w.text().equals(text)).findFirst()
                .orElseThrow(() -> new AssertionError("no word " + text + " in " + words)).y();
    }

    @Test
    void synthInputPrintsWithNestedAndNthOfGeometry() throws IOException {
        byte[] input;
        try (InputStream in = getClass().getResourceAsStream("/synth/css-nesting/input.html")) {
            assertNotNull(in, "synth/css-nesting/input.html is on the test classpath");
            input = in.readAllBytes();
        }
        Path src = Files.write(dir.resolve("css-nesting.html"), input);
        Path pdf = dir.resolve("css-nesting.pdf");
        OfficeToPdf.convert(src, pdf, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<Word> words = words(pdf);
        float nestedGap = y(words, "NestedRow") - y(words, "NestedHead");
        assertTrue(nestedGap > 35, "the nested &.push > .row margin pushes NestedRow down: " + words);
        float pushed = y(words, "AlphaTwo") - y(words, "NoteA");
        assertTrue(pushed > 40, "the 2nd .item of .item is pushed down by :nth-child(2 of .item): " + words);
        float plain = y(words, "NoteA") - y(words, "AlphaOne");
        assertTrue(plain < 35, "no such push before NoteA: " + words);
        assertTrue(y(words, "AlphaThree") > y(words, "NoteB"), words.toString());
    }

    @Test
    void synthOutputPdfIsReadable() throws IOException {
        byte[] pdfBytes;
        try (InputStream in = getClass().getResourceAsStream("/synth/css-nesting/output.pdf")) {
            assertNotNull(in, "synth/css-nesting/output.pdf is on the test classpath");
            pdfBytes = in.readAllBytes();
        }
        assertTrue(pdfBytes.length > 4 && new String(pdfBytes, 0, 4, StandardCharsets.US_ASCII).startsWith("%PDF"));
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("AlphaOne") && text.contains("NestedRow"), text);
        }
    }
}
