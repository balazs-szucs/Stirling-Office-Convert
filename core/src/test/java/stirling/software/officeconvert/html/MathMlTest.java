package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MathMlTest {

    private static String run(String text) {
        return "<m:r><m:t>" + text + "</m:t></m:r>";
    }

    @Test
    void fractionBecomesMfrac() {
        String math = MathMl.of("<m:f><m:num>" + run("a+b") + "</m:num><m:den>" + run("c+d") + "</m:den></m:f>", "a+b/c+d");
        assertNotNull(math);
        assertTrue(math.startsWith("<math xmlns=\"http://www.w3.org/1998/Math/MathML\" alttext=\"a+b/c+d\">"), math);
        assertTrue(math.contains("<mfrac><mrow><mi>a</mi><mo>+</mo><mi>b</mi></mrow><mrow><mi>c</mi><mo>+</mo><mi>d</mi></mrow></mfrac>"), math);
    }

    @Test
    void scriptsBecomeMsupMsubAndMsubsup() {
        String sup = MathMl.of("<m:sSup><m:e>" + run("x") + "</m:e><m:sup>" + run("2") + "</m:sup></m:sSup>", "x2");
        assertTrue(sup.contains("<msup><mrow><mi>x</mi></mrow><mrow><mn>2</mn></mrow></msup>"), sup);
        String sub = MathMl.of("<m:sSub><m:e>" + run("a") + "</m:e><m:sub>" + run("i") + "</m:sub></m:sSub>", "ai");
        assertTrue(sub.contains("<msub><mrow><mi>a</mi></mrow><mrow><mi>i</mi></mrow></msub>"), sub);
        String both = MathMl.of("<m:sSubSup><m:e>" + run("x") + "</m:e><m:sub>" + run("i") + "</m:sub><m:sup>" + run("2")
                + "</m:sup></m:sSubSup>", "xi2");
        assertTrue(both.contains("<msubsup><mrow><mi>x</mi></mrow><mrow><mi>i</mi></mrow><mrow><mn>2</mn></mrow></msubsup>"), both);
    }

    @Test
    void radicalWithoutDegreeIsMsqrtAndWithDegreeIsMroot() {
        String sqrt = MathMl.of("<m:rad><m:radPr><m:degHide m:val=\"1\"/></m:radPr><m:deg/><m:e>" + run("x+1")
                + "</m:e></m:rad>", "sqrt(x+1)");
        assertTrue(sqrt.contains("<msqrt><mrow><mi>x</mi><mo>+</mo><mn>1</mn></mrow></msqrt>"), sqrt);
        String root = MathMl.of("<m:rad><m:deg>" + run("3") + "</m:deg><m:e>" + run("y") + "</m:e></m:rad>", "cbrt(y)");
        assertTrue(root.contains("<mroot><mrow><mi>y</mi></mrow><mrow><mn>3</mn></mrow></mroot>"), root);
    }

    @Test
    void naryLimitsAndFencesKeepTheirPlace() {
        String nary = MathMl.of("<m:nary><m:naryPr><m:chr m:val=\"∑\"/></m:naryPr><m:sub>" + run("k=1")
                + "</m:sub><m:sup>" + run("∞") + "</m:sup><m:e>" + run("x") + "</m:e></m:nary>", "sum");
        assertTrue(nary.contains("<munderover><mo>∑</mo><mrow><mi>k</mi><mo>=</mo><mn>1</mn></mrow><mrow><mo>∞</mo></mrow></munderover>"), nary);
        String lim = MathMl.of("<m:limLow><m:e>" + run("lim") + "</m:e><m:lim>" + run("x→0") + "</m:lim></m:limLow>", "lim");
        assertTrue(lim.contains("<munder>"), lim);
        String fence = MathMl.of("<m:d><m:dPr><m:begChr m:val=\"(\"/><m:endChr m:val=\")\"/></m:dPr><m:e>" + run("x")
                + "</m:e></m:d>", "(x)");
        assertTrue(fence.contains("<mo>(</mo>") && fence.contains("<mo>)</mo>"), fence);
    }

    @Test
    void stackedRowsBecomeAMathTable() {
        String stack = MathMl.of("<m:eqArr><m:e>" + run("a") + "</m:e><m:e>" + run("b") + "</m:e></m:eqArr>", "a b");
        assertTrue(stack.contains("<mtable><mtr><mtd><mrow><mi>a</mi></mrow></mtd></mtr>"), stack);
    }

    @Test
    void boldRunsAndEscapingSurvive() {
        String math = MathMl.of("<m:r><m:rPr><m:sty m:val=\"b\"/></m:rPr><m:t>x&lt;y</m:t></m:r>", "x<y");
        assertTrue(math.contains("<mi mathvariant=\"bold\">x</mi><mo mathvariant=\"bold\">&lt;</mo><mi mathvariant=\"bold\">y</mi>"), math);
        assertTrue(math.contains("alttext=\"x&lt;y\""), math);
    }

    @Test
    void unreadableOmmlIsRejectedSoCallersKeepThePlainRuns() {
        assertNull(MathMl.of("<m:f><m:num>", "x"));
        assertNull(MathMl.of("<?xml version=\"1.0\"?><!DOCTYPE m:oMath [<!ENTITY xxe \"boom\">]>"
                + "<m:oMath xmlns:m=\"urn:x\">&xxe;</m:oMath>", "x"));
        assertNull(MathMl.of("", "x"));
        assertNull(MathMl.of(null, "x"));
        String nested = "<m:e>".repeat(5_000) + run("x") + "</m:e>".repeat(5_000);
        assertNull(MathMl.of(nested, "x"));
    }

    @Test
    void aWrappedOMathElementIsUnwrapped() {
        String math = MathMl.of("<m:oMath xmlns:m=\"http://schemas.openxmlformats.org/officeDocument/2006/math\">"
                + run("x") + "</m:oMath>", "x");
        assertNotNull(math);
        assertEquals(1, math.split("<mrow>", -1).length - 1, math);
        assertFalse(math.contains("oMath"), math);
    }
}
