package stirling.software.officeconvert.topdf.xlsx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class CfFormulaTest {

    private static final Map<String, CellText> CELLS = Map.of(
            "0:0", new CellText(CellText.Kind.NUMBER, List.of(new TextRun("1", null)), null, true, 1),
            "1:0", new CellText(CellText.Kind.NUMBER, List.of(new TextRun("0", null)), null, true, 0),
            "0:2", new CellText(CellText.Kind.TEXT, List.of(new TextRun("x", null)), null, true, 0),
            "0:3", new CellText(CellText.Kind.BOOLEAN, List.of(new TextRun("TRUE", null)), null, true, 0),
            "0:4", new CellText(CellText.Kind.TEXT, List.of(new TextRun("1".repeat(32_000) + "x", null)), null, true,
                    0));

    @Test
    void longNumericTextWithABadTailFailsFast() {
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertEquals(null, eval("E1+0>0")));
        assertEquals(true, eval("\"12.5e1\"+0=125"));
    }

    private static Boolean eval(String formula, int anchorRow, int anchorCol, int row, int col) {
        CfFormula.Node node = CfFormula.parse(formula);
        return node == null ? null
                : CfFormula.test(node, anchorRow, anchorCol, row, col, (r, c) -> CELLS.get(r + ":" + c));
    }

    private static Boolean eval(String formula) {
        return eval(formula, 0, 0, 0, 0);
    }

    @Test
    void textPastExcelsLongestValueIsAnError() {
        assertEquals(true, eval("LEN(C1&\"" + "y".repeat(100) + "\")=101"));
        StringBuilder f = new StringBuilder("LEN(E1");
        while (f.length() < 4_000) {
            f.append("&E1");
        }
        String formula = f.append(")>0").toString();
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertNull(eval(formula)));
    }

    @Test
    void sharedWorkRunsOutAndStaysSpent() {
        CfFormula.Node node = CfFormula.parse("LEN(E1)>0");
        CfFormula.Work work = new CfFormula.Work(100_000);
        int evaluated = 0;
        while (Boolean.TRUE.equals(CfFormula.test(node, 0, 0, 0, 0, (r, c) -> CELLS.get(r + ":" + c), work))) {
            evaluated++;
        }
        assertTrue(evaluated > 0 && evaluated < 4, String.valueOf(evaluated));
        assertTrue(work.spent());
        assertNull(CfFormula.test(CfFormula.parse("A1=1"), 0, 0, 0, 0, (r, c) -> CELLS.get(r + ":" + c), work));
    }

    @Test
    void comparingTextLiteralsIsCharged() {
        String text = "\"" + "a".repeat(2_000) + "\"";
        CfFormula.Node node = CfFormula.parse(text + "=" + text);
        CfFormula.Work work = new CfFormula.Work(10_000);
        assertEquals(true, CfFormula.test(node, 0, 0, 0, 0, (r, c) -> null, work));
        assertEquals(true, CfFormula.test(node, 0, 0, 0, 0, (r, c) -> null, work));
        assertNull(CfFormula.test(node, 0, 0, 0, 0, (r, c) -> null, work));
        assertTrue(work.spent());
    }

    @Test
    void bareReferencesResolveAgainstTheTestedCell() {
        assertEquals(true, eval("A1", 0, 0, 0, 0));
        assertEquals(false, eval("A1", 0, 0, 1, 0));
        assertEquals(true, eval("$A1", 0, 0, 0, 5));
    }

    @Test
    void signedExponentsAreNumbers() {
        assertEquals(true, eval("ABS(-0.0000001)<1E-6"));
        assertEquals(true, eval("1E+2=100"));
        assertEquals(true, eval("2e-1=0.2"));
    }

    @Test
    void logicalFunctionsCoerceDirectTextAndIgnoreReferencedText() {
        assertEquals(null, eval("AND(TRUE,\"invalid\")"));
        assertEquals(true, eval("AND(\"TRUE\")"));
        assertEquals(true, eval("AND(TRUE,C1)"));
        assertEquals(true, eval("OR(FALSE,\"true\")"));
    }

    @Test
    void logicalFunctionsEvaluateEveryArgument() {
        assertEquals(null, eval("OR(TRUE,1/0)"));
        assertEquals(null, eval("NOT(AND(FALSE,1/0))"));
        assertEquals(true, eval("IF(TRUE,1,1/0)"));
        assertEquals(false, eval("AND(TRUE,FALSE,TRUE)"));
        assertEquals(true, eval("OR(FALSE,FALSE,TRUE)"));
    }

    @Test
    void textLengthsAreChecked() {
        assertEquals(null, eval("LEFT(\"abc\",-1)=\"\""));
        assertEquals(null, eval("RIGHT(\"abc\",-1)=\"\""));
        assertEquals(true, eval("LEFT(\"abc\",0)=\"\""));
        assertEquals(true, eval("RIGHT(\"abc\",9)=\"abc\""));
        assertEquals(true, eval("MID(\"abc\",2,2147483647)=\"bc\""));
        assertEquals(true, eval("MID(\"abc\",2,1)=\"b\""));
    }

    @Test
    void sumCoercesDirectArgumentsOnly() {
        assertEquals(true, eval("SUM(TRUE,\"2\")=3"));
        assertEquals(true, eval("SUM(C1,D1,A1)=1"));
        assertEquals(null, eval("SUM(\"x\")=0"));
        assertEquals(null, eval("SUM(\"1d\")=1"));
        assertEquals(null, eval("SUM(\"0x1p0\")=1"));
        assertEquals(null, eval("\"Infinity\"+0>0"));
        assertEquals(true, eval("SUM(\" 2 \",\"1e1\",\"-.5\")=11.5"));
    }

    @Test
    void aggregatesReadNumbersFromRangesAndCoerceDirectArguments() {
        assertEquals(true, eval("MIN(A1:A2)=0"));
        assertEquals(true, eval("MAX(A1:A2)=1"));
        assertEquals(true, eval("MEDIAN(A1:A2)=0.5"));
        assertEquals(true, eval("PERCENTILE(A1:A2,0.5)=0.5"));
        assertEquals(true, eval("PERCENTILE.INC(A1:A2,0)=0"));
        assertEquals(true, eval("PERCENTILE.INC(A1:A2,1)=1"));
        assertEquals(true, eval("MIN(C1,D1,A1)=1"));
        assertEquals(true, eval("MAX(\"3\",A1)=3"));
        assertEquals(true, eval("MIN(B1:B2)=0"));
        assertEquals(null, eval("MEDIAN(C1)>0"));
        assertEquals(null, eval("PERCENTILE(A1:A2,2)>0"));
        assertEquals(null, eval("MIN(\"x\")>0"));
    }

    @Test
    void numericEntryReadsThresholdFormulas() {
        java.util.function.BiFunction<String, Integer, Double> num = (f, anchor) -> {
            CfFormula.Node n = CfFormula.parse(f);
            return n == null ? null
                    : CfFormula.number(n, anchor, 0, (r, c) -> CELLS.get(r + ":" + c));
        };
        assertEquals(1.0, num.apply("MAX(A1:A2)", 0));
        assertEquals(0.5, num.apply("$A$2+0.5", 0));
        assertEquals(2.0, num.apply("A1+1", 0));
        assertNull(num.apply("1/0", 0));
        assertNull(num.apply("C1", 0));
        assertNull(num.apply("A1:A2", 0));
    }

    @Test
    void nonFiniteNumbersAreErrors() {
        assertEquals(null, eval("(1E308*1E308)>0"));
        assertEquals(null, eval("1E400>0"));
    }

    @Test
    void numbersCompareLikeASpreadsheet() {
        assertEquals(true, eval("0.06-0.01=0.05"));
        assertEquals(false, eval("0.06=0.05"));
    }

    @Test
    void relativeReferencesWrapAroundTheSheetEdge() {
        assertEquals(false, eval("ISBLANK(A1048576)", 0, 1, 1, 1));
        assertEquals(true, eval("A1048576=1", 0, 1, 1, 1));
        assertEquals(true, eval("ROW(A1048576)=1", 0, 1, 1, 1));
        assertEquals(null, eval("ISBLANK(A1048577)"));
        assertEquals(null, eval("ISBLANK(XFE1)"));
    }
}
