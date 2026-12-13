package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocxLineSpacingTest {

    private static final String FONT = "Liberation Sans";

    private static final String STYLES = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"" + FONT
            + "\" w:hAnsi=\"" + FONT + "\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>"
            + "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>";

    private static final float SINGLE = 11.5f;

    @TempDir
    Path dir;

    private static String para(String pPr, String text) {
        return "<w:p><w:pPr>" + pPr + "</w:pPr><w:r><w:t xml:space=\"preserve\">" + text + "</w:t></w:r></w:p>";
    }

    private static String paraRun(String pPr, String runPr, String text) {
        return "<w:p><w:pPr>" + pPr + "</w:pPr><w:r>" + runPr + "<w:t xml:space=\"preserve\">" + text
                + "</w:t></w:r></w:p>";
    }

    private DocxDoc.Rendered plain(String name, String body) throws IOException {
        return DocxDoc.render(dir, name, new DocxDoc().styles(STYLES).body(body).bytes());
    }

    private float pitch(String name, String pPr) throws IOException {
        DocxDoc.Rendered r = plain(name, para(pPr, "Alpha") + para(pPr, "Beta"));
        return r.word("Beta").y() - r.word("Alpha").y();
    }

    @Test
    void autoMultiplesScaleTheSingleLineHeight() throws IOException {
        assertEquals(SINGLE, pitch("a240", "<w:spacing w:line=\"240\" w:lineRule=\"auto\"/>"), 0.1f);
        assertEquals(SINGLE * 1.5f, pitch("a360", "<w:spacing w:line=\"360\" w:lineRule=\"auto\"/>"), 0.1f);
        assertEquals(SINGLE * 2, pitch("a480", "<w:spacing w:line=\"480\" w:lineRule=\"auto\"/>"), 0.1f);
        assertEquals(SINGLE * 1.15f, pitch("a276", "<w:spacing w:line=\"276\" w:lineRule=\"auto\"/>"), 0.1f);
        assertEquals(SINGLE * 2, pitch("a480norule", "<w:spacing w:line=\"480\"/>"), 0.1f,
                "a missing lineRule defaults to auto");
        assertEquals(SINGLE * 20, pitch("a4800", "<w:spacing w:line=\"4800\" w:lineRule=\"auto\"/>"), 0.5f);
        float emptyHalf = plain("a120empty", para("", "Alpha")
                + para("<w:spacing w:line=\"120\" w:lineRule=\"auto\"/>", "") + para("", "Beta"))
                .word("Beta").y();
        // the empty half-spaced line adds only half a single height to the first line's own height
        DocxDoc.Rendered base = plain("a120base", para("", "Alpha") + para("", "Beta"));
        assertEquals(base.word("Beta").y() - base.word("Alpha").y() + SINGLE * 0.5f, emptyHalf
                - base.word("Alpha").y(), 0.2f);
    }

    @Test
    void aZeroOrNegativeAutoMultipleMeansSingleSpacing() throws IOException {
        assertEquals(SINGLE, pitch("a0", "<w:spacing w:line=\"0\" w:lineRule=\"auto\"/>"), 0.1f);
        assertEquals(SINGLE, pitch("aneg", "<w:spacing w:line=\"-240\" w:lineRule=\"auto\"/>"), 0.1f);
        assertEquals(SINGLE, pitch("a0norule", "<w:spacing w:line=\"0\"/>"), 0.1f);
    }

    @Test
    void exactLinesKeepTheirOwnHeightWhateverTheText() throws IOException {
        assertEquals(10, pitch("e200", "<w:spacing w:line=\"200\" w:lineRule=\"exact\"/>"), 0.1f);
        assertEquals(12, pitch("e240", "<w:spacing w:line=\"240\" w:lineRule=\"exact\"/>"), 0.1f);
        assertEquals(20, pitch("e400", "<w:spacing w:line=\"400\" w:lineRule=\"exact\"/>"), 0.1f);
        String big = "<w:rPr><w:sz w:val=\"48\"/></w:rPr>";
        String exact20 = "<w:spacing w:line=\"400\" w:lineRule=\"exact\"/>";
        DocxDoc.Rendered r = plain("ebig", paraRun(exact20, big, "Alpha") + paraRun(exact20, big, "Beta"));
        assertEquals(20, r.word("Beta").y() - r.word("Alpha").y(), 0.1f,
                "an exact line keeps its height even under bigger text");
        String exact40 = "<w:spacing w:line=\"800\" w:lineRule=\"exact\"/>";
        DocxDoc.Rendered r2 = plain("ebig2", paraRun(exact40, big, "Alpha") + paraRun(exact40, big, "Beta"));
        assertEquals(40, r2.word("Beta").y() - r2.word("Alpha").y(), 0.1f);
    }

    @Test
    void atLeastLinesGrowToTheTextOrTheValueWhicheverIsTaller() throws IOException {
        assertEquals(SINGLE, pitch("l200", "<w:spacing w:line=\"200\" w:lineRule=\"atLeast\"/>"), 0.1f);
        assertEquals(12, pitch("l240", "<w:spacing w:line=\"240\" w:lineRule=\"atLeast\"/>"), 0.1f);
        assertEquals(20, pitch("l400", "<w:spacing w:line=\"400\" w:lineRule=\"atLeast\"/>"), 0.1f);
        assertEquals(SINGLE, pitch("l0", "<w:spacing w:line=\"0\" w:lineRule=\"atLeast\"/>"), 0.1f);
        String big = "<w:rPr><w:sz w:val=\"48\"/></w:rPr>";
        String least20 = "<w:spacing w:line=\"400\" w:lineRule=\"atLeast\"/>";
        DocxDoc.Rendered r = plain("lbig", paraRun(least20, big, "Alpha") + paraRun(least20, big, "Beta"));
        assertEquals(SINGLE * 2.4f, r.word("Beta").y() - r.word("Alpha").y(), 0.2f,
                "a 24 pt line is taller than the 20 pt minimum");
        DocxDoc.Rendered tall = plain("lbig2",
                paraRun("<w:spacing w:line=\"600\" w:lineRule=\"atLeast\"/>", big, "Alpha")
                        + paraRun("<w:spacing w:line=\"600\" w:lineRule=\"atLeast\"/>", big, "Beta"));
        assertEquals(30, tall.word("Beta").y() - tall.word("Alpha").y(), 0.2f);
    }

    @Test
    void lineValuesMayCarryUnitsLikeOtherMeasurements() throws IOException {
        assertEquals(20, pitch("u1", "<w:spacing w:line=\"20pt\" w:lineRule=\"exact\"/>"), 0.1f);
        assertEquals(20, pitch("u2", "<w:spacing w:line=\"20pt\" w:lineRule=\"atLeast\"/>"), 0.1f);
        assertEquals(SINGLE * 1.5f, pitch("u3", "<w:spacing w:line=\"18pt\" w:lineRule=\"auto\"/>"), 0.1f);
    }

    @Test
    void wrappedLinesTakeTheParagraphsOwnPitch() throws IOException {
        String longText = "Alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi "
                + "omicron pi rho sigma tau upsilon phi chi psi omega";
        assertEquals(SINGLE * 2, linePitch("wauto", "<w:spacing w:line=\"480\" w:lineRule=\"auto\"/>", longText),
                0.1f);
        assertEquals(20, linePitch("wexact", "<w:spacing w:line=\"400\" w:lineRule=\"exact\"/>", longText), 0.1f);
        assertEquals(20, linePitch("wleast", "<w:spacing w:line=\"400\" w:lineRule=\"atLeast\"/>", longText), 0.1f);
    }

    private float linePitch(String name, String pPr, String text) throws IOException {
        DocxDoc.Rendered r = plain(name, para(pPr, text));
        List<Float> ys = new ArrayList<>();
        for (DocxDoc.Word w : r.words()) {
            if (ys.stream().noneMatch(y -> Math.abs(y - w.y()) < 0.5f)) {
                ys.add(w.y());
            }
        }
        ys.sort(Float::compare);
        assertTrue(ys.size() >= 2, "the text wraps: " + ys);
        return ys.get(1) - ys.get(0);
    }

    private float pairExtra(String name, String upper, String lower) throws IOException {
        DocxDoc.Rendered r = plain(name, para(upper, "Alpha") + para(lower, "Beta") + para("", "Gamma"));
        float gap = r.word("Beta").y() - r.word("Alpha").y();
        float pitch = r.word("Gamma").y() - r.word("Beta").y();
        return gap - pitch;
    }

    @Test
    void spaceBeforeAndAfterMergeToTheLargerNotTheSum() throws IOException {
        assertEquals(24, pairExtra("m1", "<w:spacing w:after=\"480\"/>", "<w:spacing w:before=\"240\"/>"), 0.2f);
        assertEquals(24, pairExtra("m2", "<w:spacing w:after=\"240\"/>", "<w:spacing w:before=\"480\"/>"), 0.2f);
        assertEquals(12, pairExtra("m3", "<w:spacing w:after=\"240\"/>", "<w:spacing w:before=\"240\"/>"), 0.2f);
        assertEquals(12, pairExtra("m4", "<w:spacing w:after=\"240\"/>", ""), 0.2f);
        assertEquals(12, pairExtra("m5", "", "<w:spacing w:before=\"240\"/>"), 0.2f);
    }

    @Test
    void contextualSpacingOnTheLowerParagraphSubtractsItsSpaceBeforeFromTheGap() throws IOException {
        String lowerCtx = "<w:spacing w:before=\"240\"/><w:contextualSpacing/>";
        String lowerCtxBig = "<w:spacing w:before=\"480\"/><w:contextualSpacing/>";
        assertEquals(0, pairExtra("c1", "<w:spacing w:after=\"240\"/>", lowerCtx), 0.2f,
                "12 pt before subtracted from the 12 pt net gap");
        assertEquals(0, pairExtra("c2", "<w:spacing w:after=\"240\"/>", lowerCtxBig), 0.2f,
                "24 pt before subtracted from the 24 pt net gap");
        assertEquals(12, pairExtra("c3", "<w:spacing w:after=\"480\"/>", lowerCtx), 0.2f,
                "24 pt after less the 12 pt before it collapses against");
    }

    @Test
    void contextualSpacingOnTheUpperParagraphSubtractsItsSpaceAfterFromTheGap() throws IOException {
        assertEquals(2, pairExtra("cu1", "<w:spacing w:after=\"200\"/><w:contextualSpacing/>",
                "<w:spacing w:before=\"240\"/>"), 0.2f, "the spec example: 12 pt net less 10 pt after");
        assertEquals(0, pairExtra("cu2", "<w:spacing w:after=\"240\"/><w:contextualSpacing/>",
                "<w:spacing w:before=\"240\"/>"), 0.2f);
    }

    @Test
    void lineUnitsWinOverTwipsWhenBothAreGiven() throws IOException {
        assertEquals(12, pairExtra("bl1", "", "<w:spacing w:beforeLines=\"100\"/>"), 0.2f);
        assertEquals(24, pairExtra("bl2", "<w:spacing w:afterLines=\"200\"/>", ""), 0.2f);
        assertEquals(12, pairExtra("bl3", "", "<w:spacing w:before=\"480\" w:beforeLines=\"100\"/>"), 0.2f,
                "the before attribute is ignored when beforeLines is specified");
        assertEquals(12, pairExtra("bl4", "", "<w:spacing w:beforeLines=\"100\" w:before=\"480\"/>"), 0.2f);
    }

    @Test
    void aStyleLineSpacingAppliesUntilDirectFormattingOverridesIt() throws IOException {
        String styles = STYLES + "<w:style w:type=\"paragraph\" w:styleId=\"Ex\"><w:name w:val=\"Ex\"/>"
                + "<w:pPr><w:spacing w:line=\"400\" w:lineRule=\"exact\" w:after=\"0\"/></w:pPr></w:style>";
        String use = "<w:pStyle w:val=\"Ex\"/>";
        DocxDoc.Rendered styled = DocxDoc.render(dir, "st1",
                new DocxDoc().styles(styles).body(para(use, "Alpha") + para(use, "Beta")).bytes());
        assertEquals(20, styled.word("Beta").y() - styled.word("Alpha").y(), 0.1f);
        String direct = use + "<w:spacing w:line=\"240\" w:lineRule=\"auto\"/>";
        DocxDoc.Rendered overridden = DocxDoc.render(dir, "st2",
                new DocxDoc().styles(styles).body(para(direct, "Alpha") + para(direct, "Beta")).bytes());
        assertEquals(SINGLE, overridden.word("Beta").y() - overridden.word("Alpha").y(), 0.1f);
        String afterOnly = use + "<w:spacing w:after=\"240\"/>";
        DocxDoc.Rendered kept = DocxDoc.render(dir, "st3",
                new DocxDoc().styles(styles).body(para(afterOnly, "Alpha") + para(afterOnly, "Beta")).bytes());
        assertEquals(20 + 12, kept.word("Beta").y() - kept.word("Alpha").y(), 0.1f,
                "spacing without a line value keeps the style's line spacing");
    }

    @Test
    void theSynthFixtureKeepsEveryModesPitch() throws IOException {
        byte[] docx;
        try (InputStream in = getClass().getResourceAsStream("/synth/line-spacing/input.docx")) {
            assertTrue(in != null, "synth fixture present");
            docx = in.readAllBytes();
        }
        DocxDoc.Rendered r = DocxDoc.render(dir, "synthls", docx);
        assertEquals(SINGLE, r.word("Atwo").y() - r.word("Aone").y(), 0.3f, "auto 240");
        assertEquals(SINGLE * 2, r.word("Btwo").y() - r.word("Bone").y(), 0.3f, "auto 480");
        assertEquals(20, r.word("Ctwo").y() - r.word("Cone").y(), 0.3f, "exact 400");
        assertEquals(10, r.word("Dtwo").y() - r.word("Done").y(), 0.3f, "exact 200");
        assertEquals(20, r.word("Etwo").y() - r.word("Eone").y(), 0.3f, "atLeast 400");
        assertEquals(SINGLE, r.word("Ftwo").y() - r.word("Fone").y(), 0.3f, "atLeast 200");
        assertEquals(SINGLE + 24, r.word("Gtwo").y() - r.word("Gone").y(), 0.3f, "after/before merge to max");
        assertEquals(SINGLE, r.word("Htwo").y() - r.word("Hone").y(), 0.3f, "contextual lower subtracts before");
        assertEquals(SINGLE + 12, r.word("Itwo").y() - r.word("Ione").y(), 0.3f, "beforeLines 100");
        assertEquals(SINGLE, r.word("Jtwo").y() - r.word("Jone").y(), 0.3f, "auto 0 is single");
        assertEquals(20, r.word("Ktwo").y() - r.word("Kone").y(), 0.3f, "exact 20pt");
        assertEquals(SINGLE, r.word("Ltwo").y() - r.word("Lone").y(), 0.3f, "direct auto beats style exact");
    }
}
