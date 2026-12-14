package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/** The oracle gate scores recall over Unicode word tokens ([^\W_]+ in the script's Python, mirrored
 * here in Java). Non-Latin scripts must count: an ASCII-only token regex would score Arabic or CJK
 * text as empty and pass a conversion that lost it all. */
class OracleTokenRegexTest {

    // Java's \w is ASCII-only unless UNICODE_CHARACTER_CLASS is set; Python's is Unicode by default.
    private static final Pattern TOKENS = Pattern.compile("[^\\W_]+", Pattern.UNICODE_CHARACTER_CLASS);

    private static List<String> tokens(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = TOKENS.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    @Test
    void everyScriptCounts() {
        assertEquals(List.of("مرحبا", "بالعالم"), tokens("مرحبا بالعالم"));
        assertEquals(List.of("你好世界"), tokens("你好世界"));
        assertEquals(List.of("café", "naïve", "123"), tokens("café naïve 123"));
        assertEquals(List.of("latin", "words"), tokens("Latin WORDS"));
    }

    @Test
    void underscoreSplitsAndPunctuationSeparates() {
        assertEquals(List.of("a", "b", "c", "d"), tokens("a_b-c.d"));
        assertEquals(List.of(), tokens(" - … "));
    }

    @Test
    void theGateScriptCarriesTheSameRegex() throws IOException {
        String script;
        try (InputStream in = getClass().getResourceAsStream("/oracle/oracle-gate.sh")) {
            assertNotNull(in, "oracle gate script must stay with the tests");
            script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(script.contains("[^\\W_]+"), "script token regex drifted from this test");
    }
}
