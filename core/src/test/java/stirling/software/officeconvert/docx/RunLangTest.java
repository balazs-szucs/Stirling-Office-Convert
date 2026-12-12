package stirling.software.officeconvert.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.StyleSheet;

class RunLangTest {

    private static final RunStyle BASE = new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false);

    private static String runXml(RunStyle style, String text) {
        StringBuilder sb = new StringBuilder();
        new RunXml(new PartContext()).textRun(sb, text, style, BASE);
        return sb.toString();
    }

    // The run's own language (from HTML lang/xml:lang) is written as w:lang even
    // when it is not English: the drawer reads it back per run and will not split
    // the run at English hyphen points. Script detection alone cannot do this.
    @Test
    void aRunsLanguageIsWrittenAsWLang() {
        assertTrue(runXml(BASE.withLang("fr"), "bonjour le monde").contains("<w:lang w:val=\"fr\"/>"));
        assertTrue(runXml(BASE.withLang("en-gb"), "hello world").contains("<w:lang w:val=\"en-GB\"/>"));
        assertTrue(runXml(BASE.withLang("de_DE"), "hallo welt").contains("<w:lang w:val=\"de-DE\"/>"));
    }

    @Test
    void aRunWithNoLanguageKeepsTheScriptDerivedOutcome() {
        assertFalse(runXml(BASE, "hello world").contains("<w:lang"));
        assertFalse(runXml(BASE.withLang("  "), "hello world").contains("<w:lang"));
        // a tag that is not a plain language tag is not written into the package
        assertFalse(runXml(BASE.withLang("en\"/><w:evil"), "hello world").contains("evil"));
    }

    @Test
    void langTagCanonicalCaseAndRejection() {
        assertEquals("en-GB", StylesPart.langTag("en_gb"));
        assertEquals("fr", StylesPart.langTag("FR"));
        assertEquals("zh-Hans-CN", StylesPart.langTag("zh-hans-cn"));
        assertEquals(null, StylesPart.langTag(null));
        assertEquals(null, StylesPart.langTag("  "));
        assertEquals(null, StylesPart.langTag("en-"));
        assertEquals(null, StylesPart.langTag("-en"));
        assertEquals(null, StylesPart.langTag("en--gb"));
        assertEquals(null, StylesPart.langTag("a b"));
        assertEquals(null, StylesPart.langTag("x".repeat(36)));
    }

    @Test
    void documentDefaultsTakeTheNormalStylesLanguage() {
        StyleSheet sheet = new StyleSheet(BASE.withLang("fr"));
        assertTrue(StylesPart.xml(sheet).contains("<w:lang w:val=\"fr\""));
    }
}
