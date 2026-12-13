package stirling.software.officeconvert.topdf.xlsx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** Per-function tests for the functions added to {@link CfFormula}. True means supported and correct;
 * null means the formula is (correctly or by design) not evaluated. */
class CfFormulaFunctionsTest {

    private static CellText num(double v) {
        String s = v == Math.rint(v) ? Long.toString((long) v) : Double.toString(v);
        return new CellText(CellText.Kind.NUMBER, List.of(new TextRun(s, null)), null, true, v);
    }

    private static CellText txt(String s) {
        return new CellText(CellText.Kind.TEXT, List.of(new TextRun(s, null)), null, true, 0);
    }

    private static CellText bool(boolean b) {
        return new CellText(CellText.Kind.BOOLEAN, List.of(new TextRun(b ? "TRUE" : "FALSE", null)), null, true, 0);
    }

    private static final Map<String, CellText> CELLS = new LinkedHashMap<>();

    static {
        put(0, 0, num(10)); put(0, 1, num(20)); put(0, 2, txt("apple")); put(0, 3, bool(true));
        put(1, 0, num(30)); put(1, 1, num(5));  put(1, 2, txt("Banana")); put(1, 3, bool(false));
        put(2, 0, txt("x"));  put(2, 1, num(40)); put(2, 2, txt("cherry"));
        put(4, 0, txt("a")); put(4, 1, num(100)); put(4, 5, num(10)); put(4, 6, num(100)); put(4, 7, num(30));
        put(5, 0, txt("b")); put(5, 1, num(200)); put(5, 5, num(20)); put(5, 6, num(200)); put(5, 7, num(20));
        put(6, 0, txt("c")); put(6, 1, num(300)); put(6, 5, num(30)); put(6, 6, num(300)); put(6, 7, num(10));
        put(8, 0, txt("a")); put(8, 1, txt("b")); put(8, 2, txt("c"));
        put(9, 0, num(100)); put(9, 1, num(200)); put(9, 2, num(300));
    }

    private static void put(int r, int c, CellText t) {
        CELLS.put(r + ":" + c, t);
    }

    private static Boolean eval(String formula) {
        CfFormula.Node node = CfFormula.parse(formula);
        return node == null ? null
                : CfFormula.test(node, 0, 0, 0, 0, (r, c) -> CELLS.get(r + ":" + c));
    }

    private static void isTrue(String formula) {
        assertEquals(true, eval(formula), formula);
    }

    @Test
    void errorHandlingFunctions() {
        isTrue("IFERROR(1/0,7)=7");
        isTrue("IFERROR($A$1/$B$2,0)>0");
        isTrue("IFERROR(SQRT(-1),3)=3");
        isTrue("IFERROR($B$2/0,\"fallback\")=\"fallback\"");
        isTrue("IFNA(NA(),9)=9");
        isTrue("IFNA($A$1,9)=10");
        assertNull(eval("IFNA(1/0,9)=9"));
        isTrue("ISERROR(1/0)");
        isTrue("ISERROR($A$1)=FALSE");
        isTrue("ISNA(NA())");
        isTrue("ISNA(1/0)=FALSE");
        isTrue("ISERR(1/0)");
        isTrue("ISERR(NA())=FALSE");
        isTrue("IFS(FALSE,1,TRUE,2)=2");
        isTrue("IFS($A$1>100,1,$A$1>5,2)=2");
        assertNull(eval("IFS(FALSE,1,FALSE,2)=2"));
        // Unsupported is not an Excel error: IFERROR must not invent a fallback for it.
        assertNull(eval("IFERROR($A$1:$B$2,7)=7"));
        assertNull(eval("IFERROR(1/0,$A$5:$B$7)=7"));
    }

    @Test
    void cachedErrorCellsAreCatchable() {
        Map<String, CellText> cells = Map.of("0:0",
                new CellText(CellText.Kind.ERROR, List.of(new TextRun("#N/A", null)), null, true, 0));
        CfFormula.Cells provider = (r, c) -> cells.get(r + ":" + c);
        CfFormula.Node probe = CfFormula.parse("ISNA($A$1)");
        assertEquals(true, CfFormula.test(probe, 0, 0, 0, 0, provider));
        CfFormula.Node fallback = CfFormula.parse("IFERROR($A$1,5)=5");
        assertEquals(true, CfFormula.test(fallback, 0, 0, 0, 0, provider));
    }

    @Test
    void powerPercentAndRoots() {
        isTrue("POWER(2,10)=1024");
        isTrue("2^10=1024");
        isTrue("-2^2=4");
        isTrue("2^-2=0.25");
        isTrue("2^3^2=64");
        isTrue("50%=0.5");
        isTrue("$A$1%=0.1");
        isTrue("200*10%=20");
        isTrue("SQRT(144)=12");
        assertNull(eval("SQRT(-1)>0"));
        isTrue("EXP(0)=1");
        isTrue("LN(EXP(1))>0.999");
        isTrue("LOG10(1000)=3");
        isTrue("LOG(8,2)=3");
        assertNull(eval("LN(0)>0"));
        assertNull(eval("POWER(0,-1)>0"));
    }

    @Test
    void roundingFunctions() {
        isTrue("ROUND(2.567,2)=2.57");
        isTrue("ROUND(2.5,0)=3");
        isTrue("ROUND(-2.5,0)=-3");
        isTrue("ROUND(1234,-2)=1200");
        isTrue("ROUND(1234.567,-2)=1200");
        isTrue("ROUNDDOWN(2.99,0)=2");
        isTrue("ROUNDDOWN(-2.99,0)=-2");
        isTrue("ROUNDUP(2.01,0)=3");
        isTrue("ROUNDUP(-2.01,0)=-3");
        isTrue("ROUNDUP(2.5,0)=3");
    }

    @Test
    void aggregateFunctions() {
        isTrue("MIN($A$1:$B$2)=5");
        isTrue("MAX($A$1:$B$2)=30");
        isTrue("MIN($C$1:$C$3)=0");
        isTrue("MAX($C$1:$C$3)=0");
        isTrue("AVERAGE($A$1:$B$2)=16.25");
        isTrue("AVERAGE(10,20)=15");
        assertNull(eval("AVERAGE($C$1:$C$3)>0"));
        isTrue("COUNT($A$1:$C$3)=5");
        isTrue("COUNT(\"2\",TRUE,$C$1)=2");
        isTrue("COUNTA($A$1:$C$3)=9");
        isTrue("COUNTA($A$1:$E$1)=4");
        isTrue("COUNTBLANK($A$1:$F$3)=7");
        isTrue("COUNTBLANK($A$1:$E$1)=1");
    }

    @Test
    void criteriaFunctions() {
        isTrue("COUNTIF($C$1:$C$3,\"a*\")=1");
        isTrue("COUNTIF($C$1:$C$3,\"*a*\")=2");
        isTrue("COUNTIF($C$1:$C$3,\"APPLE\")=1");
        isTrue("COUNTIF($A$1:$B$2,\">15\")=2");
        isTrue("COUNTIF($A$1:$B$2,\"<>10\")=3");
        isTrue("COUNTIF($A$1:$B$2,\">=30\")=1");
        isTrue("COUNTIF($A$1:$F$3,\"=\")=7");
        isTrue("SUMIF($A$5:$A$7,\"b\",$B$5:$B$7)=200");
        isTrue("SUMIF($B$5:$B$7,\">100\")=500");
        isTrue("SUMIF($A$5:$A$7,\"z\",$B$5:$B$7)=0");
    }

    @Test
    void matchAndIndex() {
        isTrue("MATCH(\"b\",$A$5:$A$7,0)=2");
        isTrue("MATCH(\"B*\",$A$5:$A$7,0)=2");
        isTrue("MATCH(20,$F$5:$F$7,0)=2");
        isTrue("MATCH(25,$F$5:$F$7,1)=2");
        isTrue("MATCH(25,$H$5:$H$7,-1)=1");
        assertNull(eval("MATCH(5,$F$5:$F$7,1)>0"));
        assertNull(eval("MATCH(\"z\",$A$5:$A$7,0)>0"));
        isTrue("INDEX($B$5:$B$7,2)=200");
        isTrue("INDEX($A$5:$B$7,3,2)=300");
        isTrue("INDEX($A$9:$C$9,2)=\"b\"");
        isTrue("INDEX($B$5:$B$7,MATCH(\"c\",$A$5:$A$7,0))=300");
        assertNull(eval("INDEX($B$5:$B$7,9)>0"));
        assertNull(eval("INDEX($A$5:$B$7,1,9)>0"));
    }

    @Test
    void lookupFunctions() {
        isTrue("VLOOKUP(\"b\",$A$5:$B$7,2,FALSE)=200");
        isTrue("VLOOKUP(25,$F$5:$G$7,2,TRUE)=200");
        isTrue("VLOOKUP(25,$F$5:$G$7,2)=200");
        assertNull(eval("VLOOKUP(\"z\",$A$5:$B$7,2,FALSE)>0"));
        assertNull(eval("VLOOKUP(\"b\",$A$5:$B$7,3,FALSE)>0"));
        assertNull(eval("VLOOKUP(\"b\",$A$5:$B$7,0,FALSE)>0"));
        isTrue("HLOOKUP(\"c\",$A$9:$C$10,2,FALSE)=300");
        isTrue("LOOKUP(25,$F$5:$F$7,$G$5:$G$7)=200");
        isTrue("LOOKUP(\"b\",$A$5:$A$7,$B$5:$B$7)=200");
        isTrue("LOOKUP(\"b\",$A$5:$B$7)=200");
        isTrue("LOOKUP(25,$F$5:$G$7)=200");
        assertNull(eval("LOOKUP(5,$F$5:$F$7,$G$5:$G$7)>0"));
        isTrue("XLOOKUP(\"b\",$A$5:$A$7,$B$5:$B$7)=200");
        isTrue("XLOOKUP(\"z\",$A$5:$A$7,$B$5:$B$7,-1)=-1");
        assertNull(eval("XLOOKUP(\"z\",$A$5:$A$7,$B$5:$B$7)>0"));
        isTrue("XLOOKUP(25,$F$5:$F$7,$G$5:$G$7,0,-1,1)=200");
        isTrue("XLOOKUP(25,$F$5:$F$7,$G$5:$G$7,0,1,1)=300");
    }

    @Test
    void textFunctions() {
        isTrue("FIND(\"b\",\"abc\")=2");
        isTrue("FIND(\"b\",\"abc\",2)=2");
        assertNull(eval("FIND(\"B\",\"abc\")>0"));
        assertNull(eval("FIND(\"z\",\"abc\")>0"));
        isTrue("SEARCH(\"PP\",\"apple\")=2");
        isTrue("SEARCH(\"a*e\",\"apple\")=1");
        isTrue("EXACT(\"a\",\"a\")");
        isTrue("EXACT(\"a\",\"A\")=FALSE");
        isTrue("SUBSTITUTE(\"banana\",\"a\",\"o\")=\"bonono\"");
        isTrue("SUBSTITUTE(\"banana\",\"a\",\"o\",2)=\"banona\"");
        isTrue("SUBSTITUTE(\"banana\",\"z\",\"o\",2)=\"banana\"");
        isTrue("REPLACE(\"abcdef\",2,3,\"X\")=\"aXef\"");
        isTrue("CONCAT($C$1,\"-\",$A$1)=\"apple-10\"");
        isTrue("CONCAT($C$1:$C$2)=\"appleBanana\"");
        isTrue("CONCATENATE(\"x\",$A$1)=\"x10\"");
        assertNull(eval("CONCATENATE($C$1:$C$2)=\"\""));
        isTrue("TEXTJOIN(\", \",TRUE,$C$1:$C$3)=\"apple, Banana, cherry\"");
        isTrue("TEXTJOIN(\"-\",TRUE,$A$1:$E$1)=\"10-20-apple-TRUE\"");
        isTrue("TEXTJOIN(\"-\",FALSE,$A$1:$E$1)=\"10-20-apple-TRUE-\"");
        isTrue("VALUE(\"12.5\")=12.5");
        isTrue("VALUE(\"50%\")=0.5");
        assertNull(eval("VALUE(\"x\")>0"));
    }

    @Test
    void textFormattingFunction() {
        isTrue("TEXT(1234.567,\"#,##0.00\")=\"1,234.57\"");
        isTrue("TEXT(0.5,\"0%\")=\"50%\"");
        isTrue("TEXT(42,\"0\")=\"42\"");
        isTrue("TEXT(1.5,\"0.00\")=\"1.50\"");
        isTrue("TEXT(-5,\"0\")=\"-5\"");
        isTrue("TEXT(-5,\"0;-0\")=\"-5\"");
        isTrue("TEXT(5,\"0;-0\")=\"5\"");
        isTrue("TEXT(0,\"0;-0;\"\"zero\"\"\")=\"zero\"");
        isTrue("TEXT(12345,\"0.00E+00\")=\"1.23E+04\"");
        isTrue("TEXT(44927,\"yyyy-mm-dd\")=\"2023-01-01\"");
        isTrue("TEXT(44927,\"mmmm yyyy\")=\"January 2023\"");
        isTrue("TEXT(44927.75,\"yyyy-mm-dd hh:mm\")=\"2023-01-01 18:00\"");
        isTrue("TEXT(0.5,\"hh:mm\")=\"12:00\"");
        assertNull(eval("TEXT(5,\"[Red]0\")=\"5\""));
    }

    @Test
    void dateFunctions() {
        isTrue("DATE(2023,1,1)=44927");
        isTrue("DATE(2023,13,1)=45292");
        isTrue("YEAR(DATE(99,6,15))=1999");
        isTrue("YEAR(44927)=2023");
        isTrue("MONTH(44927)=1");
        isTrue("DAY(44927)=1");
        isTrue("WEEKDAY(44927,1)=1");
        isTrue("WEEKDAY(44927,2)=7");
        isTrue("WEEKDAY(44927,3)=6");
        isTrue("HOUR(44927.75)=18");
        isTrue("MINUTE(TIME(12,11,0))=11");
        isTrue("SECOND(TIME(0,0,30))=30");
        isTrue("HOUR(TIME(18,30,0))=18");
        isTrue("MINUTE(TIME(18,30,0))=30");
        assertNull(eval("YEAR(0)>0"));
    }

    @Test
    void volatileAndOutOfModelConstructsStayUnsupported() {
        assertNull(eval("TODAY()>0"));
        assertNull(eval("NOW()>0"));
        assertNull(eval("RAND()>=0"));
        assertNull(eval("OFFSET($A$1,1,0)=30"));
        assertNull(eval("INDIRECT(\"A1\")=10"));
        assertNull(eval("Sheet2!$A$1=10"));
        assertNull(eval("Sheet1:Sheet3!$A$1=10"));
        assertNull(eval("SUM({1,2,3})=6"));
        assertNull(eval("SUM(FILTER($B$5:$B$7,$B$5:$B$7>100))=500"));
        assertTrue(eval("SUM($A$1:$B$2)=65"));
    }
}
