package stirling.software.officeconvert.topdf.font;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.TestFonts;

class PanoseTest {

    @TempDir
    Path dir;

    private static final byte[] ARIAL = {2, 11, 6, 4, 2, 2, 2, 2, 2, 4};

    private static final byte[] SERIF = {2, 2, 6, 3, 5, 4, 5, 2, 3, 4};

    private static final byte[] VERDANA = {2, 11, 6, 4, 3, 5, 4, 4, 2, 4};

    private void writeFont(Path fonts, String file, String family, byte[] panose) throws IOException {
        Files.write(fonts.resolve(file), TestFonts.withPanose(TestFonts.renamed(family), panose));
    }

    private FontLibrary library(Path fonts, String panoseFamily, byte[] panose) {
        FontSet.Builder builder = FontSet.builder().directory(fonts).systemFonts(false);
        if (panose != null) {
            builder.panose(panoseFamily, panose);
        }
        return builder.build().library();
    }

    @Test
    void theScannerReadsPanoseFromTheOs2Table() throws IOException {
        Path fonts = Files.createDirectories(dir.resolve("scan"));
        writeFont(fonts, "Probe.ttf", "Probe Sans", SERIF);
        writeFont(fonts, "Blank.ttf", "Blank Sans", new byte[10]);
        FontLibrary lib = FontLibrary.of(List.of(fonts));
        byte[] probe = null;
        byte[] blank = new byte[10];
        boolean seenBlank = false;
        for (FontEntry e : lib.entries()) {
            if (e.family().equals("Probe Sans")) {
                probe = e.panose();
            }
            if (e.family().equals("Blank Sans")) {
                blank = e.panose();
                seenBlank = true;
            }
        }
        assertArrayEquals(SERIF, probe);
        assertTrue(seenBlank);
        assertNull(blank, "all-zero PANOSE reads as unreadable, not as a style");
    }

    @Test
    void panoseBreaksATieBetweenFacesOfOneFamily() throws IOException {
        Path fonts = Files.createDirectories(dir.resolve("tie"));
        writeFont(fonts, "A.ttf", "Probe Sans", SERIF);
        writeFont(fonts, "B.ttf", "Probe Sans", ARIAL);
        FontEntry undisputed = library(fonts, null, null).exact("Probe Sans", false, false).program().entry();
        byte[] other = java.util.Arrays.equals(undisputed.panose(), SERIF) ? ARIAL : SERIF;
        FontFace picked = library(fonts, "Probe Sans", other).exact("Probe Sans", false, false);
        assertArrayEquals(other, picked.program().entry().panose());
    }

    @Test
    void panoseChoosesBetweenMetricClonesOfAMissingFamily() throws IOException {
        Path fonts = Files.createDirectories(dir.resolve("clones"));
        writeFont(fonts, "Arimo.ttf", "Arimo", VERDANA);
        assertEquals("Liberation Sans", library(fonts, null, null).find("Arial", false, false).family());
        FontFace face = library(fonts, "Arial", VERDANA).find("Arial", false, false);
        assertEquals("Arimo", face.family());
        assertNull(face.note(), "both stand-ins are metric clones, so the choice stays silent");
    }

    @Test
    void distanceSkipsAnyDigitsAndLosesWhenUnreadable() {
        byte[] wanted = Panose.parse("020B0604020202020204");
        assertEquals(0, Panose.distance(wanted, ARIAL));
        byte[] anySerif = wanted.clone();
        anySerif[1] = 0;
        byte[] serifTwin = ARIAL.clone();
        serifTwin[1] = 2;
        assertEquals(0, Panose.distance(anySerif, serifTwin), "an Any serif style penalizes nothing");
        assertEquals(Panose.UNREADABLE, Panose.distance(wanted, null));
        assertEquals(Panose.UNREADABLE, Panose.distance(null, ARIAL));
        assertTrue(Panose.distance(wanted, SERIF) > Panose.distance(wanted, VERDANA));
        assertNull(Panose.readable(new byte[10]));
        assertNull(Panose.readable(null));
        assertThrows(IllegalArgumentException.class, () -> Panose.parse("020B"));
        assertThrows(IllegalArgumentException.class, () -> Panose.parse("zz0B0604020202020204"));
    }

    @Test
    void aFontSetCarriesDeclaredPanose() {
        FontSet set = FontSet.builder().panose("Calibri", "020B0604020202020204").build();
        assertEquals("020b0604020202020204", set.panoses().get("calibri"));
        assertEquals(set, FontSet.builder().panose("Calibri", ARIAL).build());
        assertThrows(IllegalArgumentException.class,
                () -> FontSet.builder().panose("Calibri", new byte[9]));
        FontLibrary lib = set.library();
        assertArrayEquals(ARIAL, lib.panose("Calibri"));
        assertNull(lib.panose("Nope"));
    }
}
