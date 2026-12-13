package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HyphenatorTest {

    @Test
    void germanPointsComeFromTheGermanPatterns() {
        Hyphenator de = Hyphenator.forLanguage("de-DE");
        assertNotNull(de);
        assertArrayEquals(new int[] {3, 6, 8, 10}, de.points("Bundesrepublik"));
        assertArrayEquals(new int[] {3, 6, 9}, de.points("Kindergarten"));
        assertArrayEquals(new int[] {4, 6}, de.points("überraschen"));
        assertSame(de, Hyphenator.forLanguage("de"));
        assertSame(de, Hyphenator.forLanguage("de-AT"));
    }

    @Test
    void spanishPointsComeFromTheSpanishPatterns() {
        Hyphenator es = Hyphenator.forLanguage("es-ES");
        assertNotNull(es);
        assertArrayEquals(new int[] {2, 5, 7, 10}, es.points("internacional"));
        assertArrayEquals(new int[] {2, 4, 7, 9}, es.points("documentación"));
        assertSame(es, Hyphenator.forLanguage("es-MX"));
    }

    @Test
    void frenchPointsComeFromTheFrenchPatterns() {
        Hyphenator fr = Hyphenator.forLanguage("fr-FR");
        assertNotNull(fr);
        assertArrayEquals(new int[] {3, 7}, fr.points("dictionnaire"));
        assertArrayEquals(new int[] {2, 4, 7, 9}, fr.points("documentation"));
        assertSame(fr, Hyphenator.forLanguage("fr-CA"));
        assertArrayEquals(fr.points("l'administration"), fr.points("l’administration"));
    }

    @Test
    void englishIsUnchangedAndUnsupportedLanguagesHaveNoPatterns() {
        Hyphenator en = Hyphenator.forLanguage("en-US");
        assertNotNull(en);
        assertTrue(en.points("laboratory").length > 0);
        assertSame(en, Hyphenator.forLanguage(null));
        assertNull(Hyphenator.forLanguage("it-IT"));
        assertNull(Hyphenator.forLanguage("ja-JP"));
        assertNull(Hyphenator.forLanguage(""));
        assertTrue(Hyphenator.forLanguage("en-GB").points("laboratory").length > 0);
    }
}
