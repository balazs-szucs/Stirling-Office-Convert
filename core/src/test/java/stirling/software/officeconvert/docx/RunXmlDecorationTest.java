package stirling.software.officeconvert.docx;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.model.RunStyle;

class RunXmlDecorationTest {

    private static String runXml(String decoStyle) {
        RunStyle base = new RunStyle("Arial", 12, false, false, false, false, 0, -1, 0, false);
        RunStyle style = new RunStyle("Arial", 12, false, false, true, false, 0, -1, 0, false, 0f, 100, false,
                decoStyle, -1);
        StringBuilder sb = new StringBuilder();
        new RunXml(new PartContext()).textRun(sb, "Sample", style, base);
        return sb.toString();
    }

    @Test
    void dashedAndWavyUseTheOoxmlDashAndWaveValues() {
        String dashed = runXml("dashed");
        assertTrue(dashed.contains("<w:u w:val=\"dash\"/>"), dashed);
        assertFalse(dashed.contains("dashed"), dashed);

        String wavy = runXml("wavy");
        assertTrue(wavy.contains("<w:u w:val=\"wave\"/>"), wavy);
        assertFalse(wavy.contains("wavy"), wavy);
    }
}
