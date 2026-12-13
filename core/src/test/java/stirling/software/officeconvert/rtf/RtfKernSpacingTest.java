package stirling.software.officeconvert.rtf;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;

class RtfKernSpacingTest {

    private static final RunStyle BODY = new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false);

    private static String convert(boolean kerning, float spacing) throws IOException {
        RunStyle tracked = new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false, spacing, 100, false);
        StyleSheet styles = new StyleSheet(BODY);
        styles.kerning = kerning;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (RtfWriter w = new RtfWriter(out)) {
            w.begin(styles, new DocSink.HeaderFooterSet(List.of(), List.of(), List.of(), List.of(), false));
            Paragraph p = new Paragraph();
            p.inlines.add(new Inline.Text("plain ", BODY, null, -1));
            p.inlines.add(new Inline.Text("TRACKED", tracked, null, -1));
            w.block(p);
            Section s = new Section();
            s.pageWidth = 612;
            s.pageHeight = 792;
            s.marginTop = s.marginBottom = s.marginLeft = s.marginRight = 72;
            s.headerDistance = s.footerDistance = 36;
            s.columns.add(new float[] {468, 0});
            w.finish(s, null, new Numbering(), styles, "title", "author");
        }
        return out.toString(StandardCharsets.US_ASCII);
    }

    @Test
    void trackedRunsCarryBothExpansionWordsInTwipsLastOrder() throws IOException {
        assertTrue(convert(true, 1f).contains("\\kerning1\\expnd4\\expndtw20"), "1pt expansion");
        assertTrue(convert(true, -0.5f).contains("\\kerning1\\expnd-2\\expndtw-10"), "condensed runs go negative");
        assertTrue(convert(true, 0.3f).contains("\\expnd1\\expndtw6"), "quarter-points round, twips stay exact");
    }

    @Test
    void kerningIsExplicitWhenTheSheetTurnsItOff() throws IOException {
        String off = convert(false, 1f);
        assertTrue(off.contains("\\kerning0\\expnd4\\expndtw20"), "kerning off is written, not left to the reader's default");
        assertFalse(off.contains("\\kerning1"), off);
        String plain = convert(false, 0f);
        assertTrue(plain.contains("\\kerning0"), "untracked runs still say kerning0");
        assertFalse(plain.contains("\\expnd"), "no expansion without tracking");
    }

    @Test
    void trioFixtureNamesTheSameTokensTheWriterEmits() throws IOException {
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/rtf-kern/expected.txt")) {
            assertNotNull(in, "synth/rtf-kern/expected.txt on the test classpath");
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String input;
        try (InputStream in = getClass().getResourceAsStream("/synth/rtf-kern/input.rtf")) {
            assertNotNull(in, "synth/rtf-kern/input.rtf on the test classpath");
            input = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        for (String token : new String[] {"\\kerning1\\expnd4\\expndtw20", "\\kerning1\\expnd-2\\expndtw-10"}) {
            assertTrue(expected.contains(token), "expected.txt documents " + token);
        }
        assertTrue(convert(true, 1f).contains("\\kerning1\\expnd4\\expndtw20"));
        assertTrue(convert(true, -0.5f).contains("\\kerning1\\expnd-2\\expndtw-10"));
        for (String label : new String[] {"Wide tracked", "Mac negative", "Huge"}) {
            assertTrue(input.contains(label), "input.rtf case: " + label);
        }
    }
}
