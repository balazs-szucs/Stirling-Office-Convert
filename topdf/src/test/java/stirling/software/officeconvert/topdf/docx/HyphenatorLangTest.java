package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HyphenatorLangTest {

    // Only English patterns are bundled: en-GB regions take the British set, other
    // English the US set, and every other language (or an empty tag) gets none, so
    // its words wrap whole rather than splitting at English points.
    @Test
    void onlyEnglishLanguagesGetPatterns() {
        assertNotNull(Hyphenator.forLanguage("en"));
        assertNotNull(Hyphenator.forLanguage("en-US"));
        assertNotNull(Hyphenator.forLanguage("en-GB"));
        assertNotNull(Hyphenator.forLanguage("en_GB"));
        assertEquals(null, Hyphenator.forLanguage("fr"));
        assertEquals(null, Hyphenator.forLanguage("fr-FR"));
        assertEquals(null, Hyphenator.forLanguage("de-DE"));
        assertEquals(null, Hyphenator.forLanguage(""));
        assertTrue(Hyphenator.forLanguage("en-US").points("responsibilities").length > 0);
        assertTrue(Hyphenator.forLanguage("en-GB").points("responsibilities").length > 0);
    }
}
