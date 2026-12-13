package stirling.software.officeconvert.topdf.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.PostScriptFonts;

/**
 * Simplified/Traditional variant choice in per-codepoint fallback. The trap built into these
 * synthetic faces: each variant's font cmap-covers the other variant's distinct codepoints, so
 * coverage alone would happily draw a traditional character with a simplified-variant glyph (and
 * vice versa). The fallback must prefer the character's own variant, then the primary font's.
 */
class SctcFallbackTest {

    // Traditional-distinct: in Big5, not in GB2312. Simplified-distinct: in GB2312, not in Big5.
    private static final int TI = 0x9AD4; // traditional ti
    private static final int GUO_T = 0x570B;
    private static final int XUE_T = 0x5B78;
    private static final int ZHE_S = 0x8FD9; // simplified zhe
    private static final int GUO_S = 0x56FD;
    private static final int SHAN = 0x5C71; // neutral: same codepoint and form in both

    private static final String TI_TEXT = "\u9AD4";
    private static final String ZHE_TEXT = "\u8FD9";

    @TempDir
    Path dir;

    private static int[] latin() {
        List<Integer> cps = new ArrayList<>();
        cps.add((int) ' ');
        for (char c = 'A'; c <= 'Z'; c++) {
            cps.add((int) c);
        }
        for (char c = 'a'; c <= 'z'; c++) {
            cps.add((int) c);
        }
        cps.add(0x4E00);
        return cps.stream().mapToInt(Integer::intValue).toArray();
    }

    private static int[] plus(int... extra) {
        int[] base = latin();
        int[] out = new int[base.length + extra.length];
        System.arraycopy(base, 0, out, 0, base.length);
        System.arraycopy(extra, 0, out, base.length, extra.length);
        return out;
    }

    private Path write(String sub, String file, byte[] font) throws Exception {
        Path d = Files.createDirectories(dir.resolve(sub));
        Files.write(d.resolve(file), font);
        return d;
    }

    /** JhengHei/YaHei primaries that lack every distinct Han codepoint; SC and TC traps cover all. */
    private FontLibrary bothVariants() throws Exception {
        Path d = Files.createDirectories(dir.resolve("both"));
        int[] all = plus(TI, GUO_T, XUE_T, ZHE_S, GUO_S, SHAN);
        Files.write(d.resolve("JhengHei.otf"), PostScriptFonts.font("Microsoft JhengHei", 400, false, latin()));
        Files.write(d.resolve("YaHei.otf"), PostScriptFonts.font("Microsoft YaHei", 400, false, latin()));
        Files.write(d.resolve("SimSun.otf"), PostScriptFonts.font("SimSun", 400, false, latin()));
        Files.write(d.resolve("PMingLiU.otf"), PostScriptFonts.font("PMingLiU", 400, false, latin()));
        Files.write(d.resolve("NotoSansSC.otf"), PostScriptFonts.font("Noto Sans SC", 400, false, all));
        Files.write(d.resolve("NotoSansTC.otf"), PostScriptFonts.font("Noto Sans TC", 400, false, all));
        Files.write(d.resolve("NotoSerifTC.otf"), PostScriptFonts.font("Noto Serif TC", 400, false, all));
        Files.write(d.resolve("Arial.otf"), PostScriptFonts.font("Arial", 400, false, latin()));
        return FontLibrary.of(List.of(d));
    }

    @Test
    void aTraditionalCharacterInATraditionalRunNeverFallsBackToSimplifiedFirst() throws Exception {
        FontLibrary lib = bothVariants();
        FontFace jhenghei = lib.exact("Microsoft JhengHei", false, false);
        assertNotNull(jhenghei);
        assertEquals("Noto Sans TC", lib.fallback(TI, jhenghei).family(), "U+9AD4 in a JhengHei run");
        assertEquals("Noto Serif TC", lib.fallback(TI, lib.exact("PMingLiU", false, false)).family(),
                "U+9AD4 in a PMingLiU (serif) run keeps the TC serif face");
        assertEquals("Noto Sans TC", lib.fallback(TI, false, false).family(),
                "U+9AD4 with no primary at all still prefers a TC face over the SC trap");
    }

    @Test
    void aSimplifiedCharacterInASimplifiedRunNeverFallsBackToTraditionalFirst() throws Exception {
        FontLibrary lib = bothVariants();
        FontFace yahei = lib.exact("Microsoft YaHei", false, false);
        assertEquals("Noto Sans SC", lib.fallback(ZHE_S, yahei).family(), "U+8FD9 in a YaHei run");
        assertEquals("Noto Sans SC", lib.fallback(ZHE_S, lib.exact("SimSun", false, false)).family(),
                "U+8FD9 in a SimSun run");
        assertEquals("Noto Sans SC", lib.fallback(ZHE_S, false, false).family(),
                "U+8FD9 with no primary prefers an SC face");
    }

    @Test
    void theCharactersOwnVariantWinsOverTheRunsVariant() throws Exception {
        FontLibrary lib = bothVariants();
        FontFace yahei = lib.exact("Microsoft YaHei", false, false);
        FontFace jhenghei = lib.exact("Microsoft JhengHei", false, false);
        assertEquals("Noto Sans TC", lib.fallback(TI, yahei).family(),
                "a traditional-only character quoted in an SC run draws from a TC face, not the SC trap");
        assertEquals("Noto Sans SC", lib.fallback(ZHE_S, jhenghei).family(),
                "a simplified-only character quoted in a TC run draws from an SC face, not the TC trap");
    }

    @Test
    void aNeutralCharacterFollowsThePrimariesVariant() throws Exception {
        FontLibrary lib = bothVariants();
        assertEquals("Noto Sans TC", lib.fallback(SHAN, lib.exact("Microsoft JhengHei", false, false)).family());
        assertEquals("Noto Sans SC", lib.fallback(SHAN, lib.exact("Microsoft YaHei", false, false)).family());
        assertEquals("Noto Sans SC", lib.fallback(SHAN, lib.exact("Arial", false, false)).family(),
                "a western primary keeps the historic SC-first default for neutral Han");
    }

    @Test
    void theOtherVariantIsUsedWhenNoSameVariantFaceCovers() throws Exception {
        Path scOnly = Files.createDirectories(dir.resolve("sconly"));
        int[] all = plus(TI, ZHE_S);
        Files.write(scOnly.resolve("JhengHei.otf"), PostScriptFonts.font("Microsoft JhengHei", 400, false, latin()));
        Files.write(scOnly.resolve("NotoSansSC.otf"), PostScriptFonts.font("Noto Sans SC", 400, false, all));
        FontLibrary lib = FontLibrary.of(List.of(scOnly));
        assertEquals("Noto Sans SC", lib.fallback(TI, lib.exact("Microsoft JhengHei", false, false)).family(),
                "no installed TC face covers U+9AD4: the SC face beats a missing-glyph box");

        Path tcOnly = Files.createDirectories(dir.resolve("tconly"));
        Files.write(tcOnly.resolve("YaHei.otf"), PostScriptFonts.font("Microsoft YaHei", 400, false, latin()));
        Files.write(tcOnly.resolve("NotoSansTC.otf"), PostScriptFonts.font("Noto Sans TC", 400, false, all));
        FontLibrary lib2 = FontLibrary.of(List.of(tcOnly));
        assertEquals("Noto Sans TC", lib2.fallback(ZHE_S, lib2.exact("Microsoft YaHei", false, false)).family(),
                "no installed SC face covers U+8FD9: the TC face beats a missing-glyph box");
    }

    @Test
    void runsKeepTheOriginalCodePointsAndSwitchVariantPerCharacter() throws Exception {
        FontLibrary lib = bothVariants();
        FontFace jhenghei = lib.exact("Microsoft JhengHei", false, false);
        String text = "A" + TI_TEXT + ZHE_TEXT + "B";
        List<FontRun> runs = lib.runs(text, jhenghei);
        StringBuilder joined = new StringBuilder();
        List<String> families = new ArrayList<>();
        for (FontRun r : runs) {
            joined.append(r.text());
            families.add(r.face().family());
        }
        assertEquals(text, joined.toString(), "no simplified/traditional conversion of the text itself");
        assertEquals(List.of("Microsoft JhengHei", "Noto Sans TC", "Noto Sans SC", "Microsoft JhengHei"), families,
                "A stays JhengHei, the TC-only char takes TC, the SC-only char takes SC, B returns to JhengHei: "
                        + families);
    }

    @Test
    void anUnlistedFaceOfTheRightVariantBeatsAnUnlistedFaceOfTheWrongVariant() throws Exception {
        Path d = Files.createDirectories(dir.resolve("customtc"));
        int[] all = plus(TI);
        Files.write(d.resolve("AaaCustomSC.otf"), PostScriptFonts.font("Custom SC", 400, false, all));
        Files.write(d.resolve("BbbCustomTC.otf"), PostScriptFonts.font("Custom TC", 400, false, all));
        Files.write(d.resolve("JhengHei.otf"), PostScriptFonts.font("Microsoft JhengHei", 400, false, latin()));
        FontLibrary lib = FontLibrary.of(List.of(d));
        assertEquals("Custom TC", lib.fallback(TI, lib.exact("Microsoft JhengHei", false, false)).family());

        Path d2 = Files.createDirectories(dir.resolve("customsc"));
        int[] all2 = plus(ZHE_S);
        Files.write(d2.resolve("AaaCustomTC.otf"), PostScriptFonts.font("Custom TC", 400, false, all2));
        Files.write(d2.resolve("BbbCustomSC.otf"), PostScriptFonts.font("Custom SC", 400, false, all2));
        Files.write(d2.resolve("YaHei.otf"), PostScriptFonts.font("Microsoft YaHei", 400, false, latin()));
        FontLibrary lib2 = FontLibrary.of(List.of(d2));
        assertEquals("Custom SC", lib2.fallback(ZHE_S, lib2.exact("Microsoft YaHei", false, false)).family());
    }

    @Test
    void variantClassificationMatchesTheLegacyRepertoires() {
        assertTrue(Substitutes.preference(TI) > 0, "U+9AD4 is Big5-only");
        assertTrue(Substitutes.preference(GUO_T) > 0, "U+570B is Big5-only");
        assertTrue(Substitutes.preference(ZHE_S) < 0, "U+8FD9 is GB2312-only");
        assertTrue(Substitutes.preference(GUO_S) < 0, "U+56FD is GB2312-only");
        assertEquals(-1, Substitutes.preference(SHAN), "U+5C71 is in both repertoires: neutral");
        assertEquals(1, Substitutes.preference(SHAN, "Microsoft JhengHei"), "neutral Han follows a TC primary");
        assertEquals(-1, Substitutes.preference(SHAN, "Microsoft YaHei"), "neutral Han follows an SC primary");
        assertEquals(-1, Substitutes.preference(SHAN, "Arial"), "neutral Han with a western primary stays SC-first");
        assertTrue(Substitutes.traditional("Microsoft JhengHei") && Substitutes.traditional("PMingLiU")
                && Substitutes.traditional("Noto Serif TC") && Substitutes.traditional("\u5FAE\u8EDF\u6B63\u9ED1\u9AD4"));
        assertTrue(!Substitutes.traditional("Microsoft YaHei") && !Substitutes.traditional("SimSun")
                && !Substitutes.traditional("Arial"));
    }
}
