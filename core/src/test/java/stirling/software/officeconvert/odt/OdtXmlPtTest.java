package stirling.software.officeconvert.odt;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.junit.jupiter.api.Test;

class OdtXmlPtTest {

    private static String reference(float v) {
        if (!Float.isFinite(v)) {
            v = 0;
        }
        BigDecimal d = BigDecimal.valueOf(v).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros();
        if (d.signum() == 0) {
            return "0pt";
        }
        return d.toPlainString() + "pt";
    }

    @Test
    void ptMatchesBigDecimalReference() {
        float[] values = {0f, -0.0f, 1f, -1f, 4f, 6f, 72f, 1638f, -12f, 1000000f,
                0.5f, 1.25f, 2.675f, 13.2f, 0.001f, 0.0004f, -3.75f, 1584.125f,
                Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 123456.789f};
        for (float v : values) {
            assertEquals(reference(v), OdtXml.pt(v), "pt(" + v + ")");
        }
    }

    @Test
    void escMatchesSlowPath() {
        String[] values = {"plain", "with <tag> & \"quotes\"", "tab\there", "ctrlx",
                "emoji \uD83D\uDE00 pair", "lone \uD800 high", "lone \uDC00 low",
                "mark ￾", "mark ￿", ""};
        for (String s : values) {
            StringBuilder sb = new StringBuilder();
            OdtXml.esc(sb, s);
            assertEquals(sb.toString(), OdtXml.esc(s), "esc");
        }
    }
}
