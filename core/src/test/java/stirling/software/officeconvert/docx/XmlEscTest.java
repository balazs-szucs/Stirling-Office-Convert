package stirling.software.officeconvert.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import stirling.software.officeconvert.sink.XmlText;

class XmlEscTest {

    @Test
    void escMatchesSlowPath() {
        String[] values = {"plain", "with <tag> & \"quotes\"", "tab\there", "ctrlx",
                "emoji \uD83D\uDE00 pair", "lone \uD800 high", "lone \uDC00 low",
                "mark ￾", "mark ￿", ""};
        for (String s : values) {
            StringBuilder sb = new StringBuilder();
            XmlText.escapeKeepingTabs(sb, s);
            assertEquals(sb.toString(), Xml.esc(s), "esc");
        }
    }
}
