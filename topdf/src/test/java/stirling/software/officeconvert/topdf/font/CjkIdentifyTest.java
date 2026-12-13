package stirling.software.officeconvert.topdf.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.TestFonts;

// SC, TC, JP and KR faces all cover the same Han glyphs, so a request is told apart by its name alone:
// Noto Sans SC is not Noto Sans TC, Source Han Sans CN is the SC face and Source Han Sans TW the TC one,
// a face installed under its local name ("宋体", "游ゴシック", "맑은 고딕") is the English family it stands for,
// and "YuMincho" / "MalgunGothic" without spaces are Yu Mincho / Malgun Gothic. Every library below holds
// wrong-script distractors first, so file order cannot be what makes a request land on its own script;
// see synth/cjk-identify/README.txt for the same requests drawn through a document.
class CjkIdentifyTest {

    @TempDir
    Path dir;

    private FontLibrary library(String label, String... families) throws Exception {
        Path fonts = Files.createDirectories(dir.resolve(label));
        int i = 0;
        for (String family : families) {
            Files.write(fonts.resolve(String.format("%02d.ttf", i++)), TestFonts.renamed(family));
        }
        return FontLibrary.of(List.of(fonts));
    }

    private static void assertFamily(FontLibrary lib, String request, String expected) {
        FontFace face = lib.find(request, false, false);
        assertEquals(expected, face.family(), request + " -> " + face.family());
        assertTrue(face.eastAsian(), request + " is an East Asian request");
    }

    @Test
    void exactCjkNamesWinOverDistractorsOfOtherScripts() throws Exception {
        FontLibrary lib = library("all",
                "Noto Sans KR", "Noto Serif JP", "Source Han Sans TW", "Source Han Serif KR",
                "Noto Sans SC", "Noto Sans TC", "Noto Sans JP",
                "Noto Serif SC", "Noto Serif TC", "Noto Serif KR",
                "Source Han Sans CN", "Source Han Sans JP", "Source Han Sans KR",
                "Source Han Serif CN", "Source Han Serif TW", "Source Han Serif JP");
        for (String family : List.of("Noto Sans SC", "Noto Sans TC", "Noto Sans JP", "Noto Sans KR",
                "Noto Serif SC", "Noto Serif TC", "Noto Serif JP", "Noto Serif KR",
                "Source Han Sans CN", "Source Han Sans TW", "Source Han Sans JP", "Source Han Sans KR",
                "Source Han Serif CN", "Source Han Serif TW", "Source Han Serif JP", "Source Han Serif KR")) {
            FontFace face = lib.find(family, false, false);
            assertEquals(family, face.family(), family);
            assertFalse(face.substituted(), family);
            assertTrue(face.eastAsian(), family);
        }
    }

    @Test
    void cnIsScAndTwIsTcAcrossTheNotoAndSourceHanNames() throws Exception {
        FontLibrary sc = library("sc", "Noto Sans JP", "Noto Sans KR", "Noto Serif JP", "Source Han Sans CN");
        assertFamily(sc, "Source Han Sans SC", "Source Han Sans CN");
        assertFamily(sc, "Noto Sans SC", "Source Han Sans CN");
        assertFamily(sc, "Noto Sans CJK SC", "Source Han Sans CN");

        FontLibrary scSerif = library("scserif", "Noto Sans JP", "Source Han Serif CN", "Noto Serif KR");
        assertFamily(scSerif, "Source Han Serif SC", "Source Han Serif CN");
        assertFamily(scSerif, "Noto Serif SC", "Source Han Serif CN");

        FontLibrary tc = library("tc", "Noto Sans JP", "Noto Sans SC", "Source Han Sans TW");
        assertFamily(tc, "Noto Sans TC", "Source Han Sans TW");
        assertFamily(tc, "Source Han Sans TC", "Source Han Sans TW");
        assertFamily(tc, "Noto Sans CJK TC", "Source Han Sans TW");

        FontLibrary tcSerif = library("tcserif", "Noto Serif JP", "Source Han Serif TW", "Noto Sans SC");
        assertFamily(tcSerif, "Noto Serif TC", "Source Han Serif TW");
        assertFamily(tcSerif, "Source Han Sans TW", "Source Han Serif TW");
    }

    @Test
    void officeRequestsFindTheSourceHanFaceOfTheirScript() throws Exception {
        FontLibrary lib = library("office",
                "Source Han Sans JP", "Source Han Serif JP", "Source Han Sans KR",
                "Source Han Sans CN", "Source Han Serif CN", "Source Han Sans TW", "Source Han Serif TW");
        assertFamily(lib, "Microsoft YaHei", "Source Han Sans CN");
        assertFamily(lib, "SimSun", "Source Han Serif CN");
        assertFamily(lib, "MS Gothic", "Source Han Sans JP");
        assertFamily(lib, "MS Mincho", "Source Han Serif JP");
        assertFamily(lib, "Microsoft JhengHei", "Source Han Sans TW");
        assertFamily(lib, "PMingLiU", "Source Han Serif TW");
        assertFamily(lib, "Malgun Gothic", "Source Han Sans KR");
        assertFamily(lib, "Batang", "Source Han Sans KR");
    }

    @Test
    void aMissingFacePrefersItsOwnScriptToADistractorScript() throws Exception {
        FontLibrary sc = library("missing-sc", "Noto Sans JP", "Noto Sans KR", "Noto Sans TC");
        assertFamily(sc, "Noto Sans SC", "Noto Sans TC");
        FontLibrary tc = library("missing-tc", "Noto Sans JP", "Noto Sans SC");
        assertFamily(tc, "Noto Sans TC", "Noto Sans SC");
        FontLibrary jp = library("missing-jp", "Noto Sans KR", "Noto Sans SC");
        assertFamily(jp, "Noto Sans JP", "Noto Sans SC");
        // A serif request with no serif face of its script takes the sans face of that script,
        // not a serif face of another: PMingLiU must not land on a Japanese face while a TW face is installed
        FontLibrary tcSerif = library("missing-tcserif", "Source Han Sans JP", "Source Han Sans TW");
        assertFamily(tcSerif, "PMingLiU", "Source Han Sans TW");
        FontLibrary jpSans = library("missing-jpsans", "Noto Sans SC", "Noto Serif JP");
        assertFamily(jpSans, "Source Han Sans JP", "Noto Serif JP");
    }

    @Test
    void aMissingKoreanFaceIsEastAsianEvenWhenItFallsBackToALatinFace() throws Exception {
        FontLibrary lib = library("missing-kr", "Noto Sans JP", "Noto Sans SC");
        FontFace kr = lib.find("Noto Sans KR", false, false);
        assertEquals("Liberation Sans", kr.family());
        assertTrue(kr.eastAsian());
        assertEquals(kr.unitsPerEm(), kr.advance(0xAC00));
        assertEquals(kr.unitsPerEm(), kr.advance(0x4E00));
    }

    @Test
    void facesInstalledUnderLocalNamesAreFoundByTheirEnglishNames() throws Exception {
        FontLibrary lib = library("local",
                "MS Gothic", "MS Mincho", "Noto Serif SC", "Noto Sans TC", "Gulim", "Gungsuh",
                "游ゴシック", "游明朝", "宋体", "微软雅黑", "맑은 고딕", "바탕");
        assertFamily(lib, "Yu Gothic", "游ゴシック");
        assertFamily(lib, "Yu Mincho", "游明朝");
        assertFamily(lib, "SimSun", "宋体");
        assertFamily(lib, "Microsoft YaHei", "微软雅黑");
        assertFamily(lib, "Malgun Gothic", "맑은 고딕");
        assertFamily(lib, "Batang", "바탕");
        // and the local requests still find their own faces
        assertFamily(lib, "游ゴシック", "游ゴシック");
        assertFamily(lib, "맑은 고딕", "맑은 고딕");
    }

    @Test
    void spacelessNamesMatchSpacedOnes() throws Exception {
        FontLibrary mincho = library("mincho", "MS Mincho", "YuMincho");
        assertFamily(mincho, "Yu Mincho", "YuMincho");
        assertFamily(mincho, "YuMincho", "YuMincho");
        FontLibrary spaced = library("spaced", "MS Mincho", "Yu Mincho");
        assertFamily(spaced, "YuMincho", "Yu Mincho");
        FontLibrary malgun = library("malgun", "Gulim", "MalgunGothic");
        assertFamily(malgun, "Malgun Gothic", "MalgunGothic");
        FontLibrary malgunSpaced = library("malgunspaced", "Malgun Gothic");
        assertFamily(malgunSpaced, "MalgunGothic", "Malgun Gothic");
        FontLibrary noto = library("noto", "Noto Sans CJK JP", "Noto Sans CJK SC");
        assertFamily(noto, "NotoSansCJKSC", "Noto Sans CJK SC");
    }

    @Test
    void scriptSuffixesNameTheScriptAndStyleInTheFallbackChain() {
        for (String family : List.of("Noto Sans SC", "Noto Sans TC", "Noto Sans JP", "Noto Sans KR",
                "Noto Serif SC", "Noto Serif TC", "Noto Serif JP", "Noto Serif KR",
                "Source Han Sans CN", "Source Han Sans TW", "Source Han Sans JP", "Source Han Sans KR",
                "Source Han Serif CN", "Source Han Serif TW", "Source Han Serif JP", "Source Han Serif KR",
                "Noto Sans CJK SC", "Noto Serif CJK KR", "YuMincho", "MalgunGothic", "NanumGothic")) {
            assertTrue(Substitutes.eastAsian(family), family);
        }
        for (String family : List.of("Noto Sans", "Source Sans 3", "Century Gothic", "Arial")) {
            assertFalse(Substitutes.eastAsian(family), family);
        }
        List<String> sc = Substitutes.generic("Noto Sans SC");
        assertTrue(sc.indexOf("Source Han Sans CN") < sc.indexOf("Noto Sans JP"), sc.toString());
        assertTrue(sc.indexOf("Source Han Sans CN") < sc.indexOf("Liberation Sans"), sc.toString());
        List<String> tcSerif = Substitutes.generic("Noto Serif TC");
        assertTrue(tcSerif.indexOf("Noto Serif TC") < tcSerif.indexOf("Noto Sans TC"), tcSerif.toString());
        assertTrue(tcSerif.indexOf("Source Han Serif TW") < tcSerif.indexOf("Noto Sans SC"), tcSerif.toString());
        List<String> kr = Substitutes.generic("Noto Sans KR");
        assertTrue(kr.indexOf("Source Han Sans KR") < kr.indexOf("Liberation Sans"), kr.toString());
        assertFalse(kr.contains("Noto Sans JP"), kr.toString());
        List<String> jpSerif = Substitutes.generic("Source Han Serif JP");
        assertTrue(jpSerif.indexOf("Source Han Serif JP") < jpSerif.indexOf("Source Han Sans JP"),
                jpSerif.toString());
        List<String> jpSans = Substitutes.generic("Source Han Sans JP");
        assertTrue(jpSans.indexOf("Source Han Sans JP") < jpSans.indexOf("Source Han Serif JP"),
                jpSans.toString());
    }
}
