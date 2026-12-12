package stirling.software.officeconvert.topdf.markdown;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MathFidelityTest {

    private static String body(String markdown) {
        String html = MarkdownPage.html(markdown);
        return html.substring(html.indexOf("<body")).replaceAll("\\s+", " ");
    }

    @Test
    void currencyDoesNotSwallowLaterMath() {
        String html = body("Costs $5 and $10 and $x$ end\n");
        assertTrue(html.contains("Costs $5 and $10 and <span class=\"math\"><i>x</i></span> end"), html);
        assertFalse(html.contains("5<i>a</i>"), html);
    }

    @Test
    void anInvalidClosingDollarDoesNotSwallowLaterMath() {
        String html = body("$x$y and $z$ done\n\n$a $ and $b$ done\n\nSum $x$2 and $y$ done\n");
        assertTrue(html.contains("<p>$x$y and <span class=\"math\"><i>z</i></span> done</p>"), html);
        assertTrue(html.contains("<p>$a $ and <span class=\"math\"><i>b</i></span> done</p>"), html);
        assertTrue(html.contains("<p>Sum $x$2 and <span class=\"math\"><i>y</i></span> done</p>"), html);
    }

    @Test
    void escapedDollarsStayLiteral() {
        String html = body("Price \\$5 and \\$10, math $x$ end\n");
        assertTrue(html.contains("Price $5 and $10, math <span class=\"math\"><i>x</i></span> end"), html);
    }

    @Test
    void spaceAfterOpeningOrBeforeClosingKeepsInlineMathLiteral() {
        String html = body("A $ x$ B $y $ C $z$\n");
        assertTrue(html.contains("A $ x$ B $y $ C <span class=\"math\"><i>z</i></span>"), html);
    }

    @Test
    void tripleDollarsStayLiteralWithoutSwallowing() {
        String html = body("Costs $$$x$$$ end $y$\n");
        assertTrue(html.contains("Costs $$$x$$$ end <span class=\"math\"><i>y</i></span>"), html);
    }

    @Test
    void aDisplayBlockMayStartWithContentOnItsOpeningLine() {
        String html = body("$$ x^2 +\n y\n$$\n\nAfter\n");
        assertTrue(html.contains("<div class=\"math display\"><i>x</i><sup>2</sup> + <i>y</i></div>"), html);
        assertTrue(html.contains("<p>After</p>"), html);
        String interrupted = body("Before\n$$ x^2\n$$\nAfter\n");
        assertTrue(interrupted.contains("<p>Before</p> <div class=\"math display\">"), interrupted);
        assertTrue(interrupted.contains("<p>After</p>"), interrupted);
    }

    @Test
    void textAfterAClosingDelimiterStaysAParagraph() {
        String html = body("$$\nx^2\n$$ trailing $y$\n\nAfter\n");
        assertTrue(html.contains("<div class=\"math display\"><i>x</i><sup>2</sup></div>"), html);
        assertTrue(html.contains("<p>trailing <span class=\"math\"><i>y</i></span></p>"), html);
        assertTrue(html.contains("<p>After</p>"), html);
        String middle = body("$$\nx^2 $$ trailing\n\nAfter\n");
        assertTrue(middle.contains("<div class=\"math display\"><i>x</i><sup>2</sup></div> <p>trailing</p>"), middle);
    }

    @Test
    void unclosedMathStaysLiteralAndKeepsEveryWord() {
        String inline = body("Before $x and y\n\nAfter para\n");
        assertTrue(inline.contains("<p>Before $x and y</p>"), inline);
        assertTrue(inline.contains("<p>After para</p>"), inline);
        String block = body("$$\nx + y\n\n# Heading\n");
        assertTrue(block.contains("<p>$$<br>x + y</p>"), block);
        assertTrue(block.contains(">Heading</h1>"), block);
        String eof = body("$$x^2");
        assertTrue(eof.contains("$$"), eof);
        assertTrue(eof.contains("x^2"), eof);
        assertFalse(eof.contains("class=\"math\""), eof);
    }

    @Test
    void mathWorksInListsAndTableCells() {
        String list = body("- $$\n  x^2\n  $$ tail\n- two $y$\n");
        assertTrue(list.contains("<div class=\"math display\"><i>x</i><sup>2</sup></div> <p>tail</p>"), list);
        assertTrue(list.contains("two <span class=\"math\"><i>y</i></span>"), list);
        String table = body("| A | B |\n|---|---|\n| $a\\|b$ | $\\frac{1}{2}$ |\n");
        assertTrue(table.contains("<td><span class=\"math\"><i>a</i>|<i>b</i></span></td>"), table);
        assertTrue(table.contains("<td><span class=\"math\">1/2</span></td>"), table);
    }

    @Test
    void commonTexConstructsRenderStructurally() {
        String html = body("$\\sum_{i=1}^n i$ $\\int_0^1 f$ $\\alpha+\\Gamma$ $x_i^2$ $a\\equiv b\\pmod{n}$ "
                + "$\\imath\\jmath$ $\\sqrt[n+1]{y}$ $\\sqrt[\\alpha]{y}$\n");
        assertTrue(html.contains("<sub><i>i</i> = 1</sub><sup><i>n</i></sup>"), html);
        assertTrue(html.contains("∫<sub>0</sub><sup>1</sup>"), html);
        assertTrue(html.contains("α + Γ"), html);
        assertTrue(html.contains("<sub><i>i</i></sub><sup>2</sup>"), html);
        assertTrue(html.contains("(mod <i>n</i>)"), html);
        assertFalse(html.contains("\\pmod"), html);
        assertTrue(html.contains("ıȷ"), html);
        assertTrue(html.contains("<sup><i>n</i> + 1</sup>√<i>y</i>"), html);
        assertTrue(html.contains("<sup>α</sup>√<i>y</i>"), html);
    }

    @Test
    void aFracWithAMissingArgumentDoesNotInventASlash() {
        String html = body("$\\frac{1}{}$ $\\frac{}{2}$ $\\frac{1}{2}$\n");
        assertTrue(html.contains("<span class=\"math\">1</span>"), html);
        assertTrue(html.contains("<span class=\"math\">2</span>"), html);
        assertTrue(html.contains("<span class=\"math\">1/2</span>"), html);
        assertFalse(html.contains(">1/</span>"), html);
        assertFalse(html.contains(">/2</span>"), html);
    }

    @Test
    void headingMathContributesToTheSlugAndTitle() {
        String html = MarkdownPage.html("# $x^2$ Title\n\nBody\n");
        assertTrue(html.contains("<title>x^2 Title</title>"), html);
        assertTrue(html.contains("<h1 id=\"x2-title\">"), html);
    }
}
