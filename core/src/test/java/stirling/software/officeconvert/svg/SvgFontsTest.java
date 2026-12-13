package stirling.software.officeconvert.svg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SvgFontsTest {

    @Test
    void codePointsABrowserWouldJoinToTheirNeighbourAreDrawnAsOutlines() {
        assertTrue(SvgFonts.shaped(0x1033));
        assertTrue(SvgFonts.shaped(0x0301));
        assertTrue(SvgFonts.shaped(0x200D));
        assertFalse(SvgFonts.shaped('A'));
        assertFalse(SvgFonts.shaped(0x0627));
        assertFalse(SvgFonts.shaped(0x4E2D));
    }

    @Test
    void eastAsianSerifFontNamesAskForASerifGeneric() {
        assertTrue(SvgFonts.cjkSerif("STSong-Light"));
        assertTrue(SvgFonts.cjkSerif("SimSun"));
        assertTrue(SvgFonts.cjkSerif("MS-Mincho"));
        assertTrue(SvgFonts.cjkSerif("Batang"));
        assertTrue(SvgFonts.cjkSerif("NotoSerifCJKsc-Regular"));
        assertFalse(SvgFonts.cjkSerif("HiraginoSansGB-W3"));
        assertFalse(SvgFonts.cjkSerif("MicrosoftYaHei"));
        assertFalse(SvgFonts.cjkSerif("MalgunGothic"));
    }

    @Test
    void eastAsianScriptsAreRecognisedPerCodePoint() {
        assertEquals(SvgFonts.HAN, SvgFonts.cjkScript(0x4E2D));
        assertEquals(SvgFonts.HAN, SvgFonts.cjkScript(0xFF0C));
        assertEquals(SvgFonts.HAN, SvgFonts.cjkScript(0x3002));
        assertEquals(SvgFonts.HAN, SvgFonts.cjkScript(0x20000));
        assertEquals(SvgFonts.KANA, SvgFonts.cjkScript(0x3053));
        assertEquals(SvgFonts.KANA, SvgFonts.cjkScript(0x30A2));
        assertEquals(SvgFonts.KANA, SvgFonts.cjkScript(0xFF71));
        assertEquals(SvgFonts.HANGUL, SvgFonts.cjkScript(0xC548));
        assertEquals(SvgFonts.HANGUL, SvgFonts.cjkScript(0x1100));
        assertEquals(0, SvgFonts.cjkScript('A'));
        assertEquals(0, SvgFonts.cjkScript(0x20AC));
    }

    @Test
    void eastAsianFallbackFamiliesFollowTheRunScriptAndStyle() {
        String serifHan = SvgFonts.cjkFallback("serif", SvgFonts.HAN);
        assertTrue(serifHan.contains("'SimSun'"), serifHan);
        assertFalse(serifHan.contains("YaHei"), serifHan);
        String sansKanaHan = SvgFonts.cjkFallback("sans-serif", SvgFonts.KANA | SvgFonts.HAN);
        assertTrue(sansKanaHan.indexOf("Yu Gothic") >= 0
                && sansKanaHan.indexOf("Yu Gothic") < sansKanaHan.indexOf("Microsoft YaHei"), sansKanaHan);
        String sansHangul = SvgFonts.cjkFallback("sans-serif", SvgFonts.HANGUL);
        assertTrue(sansHangul.contains("'Malgun Gothic'"), sansHangul);
        assertEquals("", SvgFonts.cjkFallback("sans-serif", 0));
        assertEquals("", SvgFonts.cjkFallback("monospace", SvgFonts.HAN));
    }
}
