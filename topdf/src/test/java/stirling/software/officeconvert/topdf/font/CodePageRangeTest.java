package stirling.software.officeconvert.topdf.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.TestFonts;

class CodePageRangeTest {

    // OS/2 ulCodePageRange1 bits: 936 Simplified Chinese and 950 Traditional Chinese
    private static final long SIMPLIFIED = 1L << 18;

    private static final long TRADITIONAL = 1L << 20;

    private static final int HAN = 0x4E00;

    @TempDir
    Path dir;

    private void writeFont(Path fonts, String file, String family, long codePageRange1, boolean han)
            throws IOException {
        byte[] ttf = han ? TestFonts.withGlyphs(family, 'A', HAN) : TestFonts.renamed(family);
        Files.write(fonts.resolve(file), TestFonts.withCodePageRange(ttf, codePageRange1));
    }

    private FontLibrary library(Path fonts) {
        return FontLibrary.of(List.of(fonts));
    }

    @Test
    void theScannerReadsCodePageRangeFromTheOs2Table() throws IOException {
        Path fonts = Files.createDirectories(dir.resolve("scan"));
        writeFont(fonts, "Sc.ttf", "Probe SC", SIMPLIFIED | 1, false);
        writeFont(fonts, "Tc.ttf", "Probe TC", TRADITIONAL, false);
        FontLibrary lib = library(fonts);
        long sc = -1;
        long tc = -1;
        for (FontEntry e : lib.entries()) {
            if (e.family().equals("Probe SC")) {
                sc = e.codePageRange1();
            }
            if (e.family().equals("Probe TC")) {
                tc = e.codePageRange1();
            }
        }
        assertEquals(SIMPLIFIED | 1, sc);
        assertEquals(TRADITIONAL, tc);
    }

    @Test
    void aTraditionalPrimaryFallsBackToATraditionalFaceAheadOfTheChain() throws IOException {
        Path fonts = Files.createDirectories(dir.resolve("traditional"));
        writeFont(fonts, "YaHei.ttf", "Microsoft YaHei", SIMPLIFIED, true);
        writeFont(fonts, "JhengHei.ttf", "Microsoft JhengHei", TRADITIONAL, true);
        writeFont(fonts, "PMingLiU.ttf", "PMingLiU", TRADITIONAL, false);
        FontLibrary lib = library(fonts);
        FontFace primary = lib.exact("PMingLiU", false, false);
        assertNotNull(primary);
        assertFalse(primary.covers(HAN));
        // Without a primary to take a locale from, the chain's own order stands (Simplified first)
        assertEquals("Microsoft YaHei", lib.fallback(HAN, false, false).family());
        assertEquals("Microsoft JhengHei", lib.fallback(HAN, primary).family());
    }

    @Test
    void aSimplifiedPrimaryKeepsTheSimplifiedFaceTheChainNamesFirst() throws IOException {
        Path fonts = Files.createDirectories(dir.resolve("simplified"));
        writeFont(fonts, "YaHei.ttf", "Microsoft YaHei", SIMPLIFIED, true);
        writeFont(fonts, "JhengHei.ttf", "Microsoft JhengHei", TRADITIONAL, true);
        writeFont(fonts, "SimSun.ttf", "SimSun", SIMPLIFIED, false);
        FontLibrary lib = library(fonts);
        FontFace primary = lib.exact("SimSun", false, false);
        assertNotNull(primary);
        assertFalse(primary.covers(HAN));
        assertEquals("Microsoft YaHei", lib.fallback(HAN, primary).family());
    }

    @Test
    void aPrimaryClaimingBothPagesOrNeitherKeepsTheChainOrder() throws IOException {
        Path both = Files.createDirectories(dir.resolve("both"));
        writeFont(both, "YaHei.ttf", "Microsoft YaHei", SIMPLIFIED, true);
        writeFont(both, "JhengHei.ttf", "Microsoft JhengHei", TRADITIONAL, true);
        writeFont(both, "Droid.ttf", "Droid Sans Fallback", SIMPLIFIED | TRADITIONAL, false);
        FontLibrary bothLib = library(both);
        FontFace droid = bothLib.exact("Droid Sans Fallback", false, false);
        assertNotNull(droid);
        assertFalse(droid.covers(HAN));
        assertEquals("Microsoft YaHei", bothLib.fallback(HAN, droid).family());

        Path neither = Files.createDirectories(dir.resolve("neither"));
        writeFont(neither, "YaHei.ttf", "Microsoft YaHei", SIMPLIFIED, true);
        writeFont(neither, "JhengHei.ttf", "Microsoft JhengHei", TRADITIONAL, true);
        writeFont(neither, "Body.ttf", "Body Face", 0, false);
        FontLibrary neitherLib = library(neither);
        FontFace body = neitherLib.exact("Body Face", false, false);
        assertNotNull(body);
        assertEquals("Microsoft YaHei", neitherLib.fallback(HAN, body).family());
    }

    @Test
    void aFaceNoChainNamesIsStillPreferredWhenItClaimsThePrimaryPagesCodePage() throws IOException {
        Path fonts = Files.createDirectories(dir.resolve("unnamed"));
        writeFont(fonts, "A.ttf", "Probe SC", SIMPLIFIED, true);
        writeFont(fonts, "B.ttf", "Body Face", 0, false);
        writeFont(fonts, "M.ttf", "PMingLiU", TRADITIONAL, false);
        writeFont(fonts, "Z.ttf", "Probe TC", TRADITIONAL, true);
        FontLibrary lib = library(fonts);
        FontFace primary = lib.exact("PMingLiU", false, false);
        assertNotNull(primary);
        assertEquals("Probe TC", lib.fallback(HAN, primary).family());
        // With no locale claimed, the scan's own first covering face stands
        FontFace body = lib.exact("Body Face", false, false);
        assertEquals("Probe SC", lib.fallback(HAN, body).family());
    }
}
