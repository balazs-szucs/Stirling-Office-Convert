package stirling.software.officeconvert.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.text.Normalizer;

import org.junit.jupiter.api.Test;

class HangulTextTest {

    private static String nfd(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD);
    }

    @Test
    void nfdSyllablesCompose() {
        assertEquals("\uC11C\uC6B8 \uD55C\uAD6D \uD55C\uAE00", HangulText.compose(nfd("\uC11C\uC6B8 \uD55C\uAD6D \uD55C\uAE00")));
        assertEquals("\uAC00\uB098\uB2E4", HangulText.compose(nfd("\uAC00\uB098\uB2E4")));
        assertEquals("\uD55C\uAE00\uC549\uC5C6\uB2E4", HangulText.compose(nfd("\uD55C\uAE00\uC549\uC5C6\uB2E4")));
    }

    @Test
    void mixedSyllableAndJamoCompose() {
        assertEquals("\uC11C\uC6B8", HangulText.compose("\uC11C" + nfd("\uC6B8")));
    }

    @Test
    void lvSyllableAndFinalJamoCompose() {
        assertEquals("\uAC01", HangulText.compose("\uAC00\u11A8"));
        assertEquals("\uAC01", HangulText.compose("\u1100\u1161\u11A8"));
    }

    @Test
    void incompleteJamoStay() {
        assertEquals("\u1100", HangulText.compose("\u1100"));
        assertEquals("\u1161\u11AB", HangulText.compose("\u1161\u11AB"));
        assertEquals("\uAC00\uAC00", HangulText.compose("\uAC00\u1100\u1161"));
    }

    @Test
    void extendedAndCompatibilityJamoStay() {
        // No syllable code point exists for these sequences; NFC leaves them untouched too
        assertEquals("\uA960\uD7B0\uD7FB", HangulText.compose("\uA960\uD7B0\uD7FB"));
        assertEquals("\u3131\u315F", HangulText.compose("\u3131\u315F"));
    }

    @Test
    void nonHangulTextIsUntouched() {
        String decomposed = nfd("caf\u00E9");
        assertSame(decomposed, HangulText.compose(decomposed));
        assertEquals("cafe\u0301\uAC00", HangulText.compose(nfd("caf\u00E9") + "\u1100\u1161"));
    }

    @Test
    void nullAndEmptyPassThrough() {
        org.junit.jupiter.api.Assertions.assertNull(HangulText.compose(null));
        assertEquals("", HangulText.compose(""));
    }
}
