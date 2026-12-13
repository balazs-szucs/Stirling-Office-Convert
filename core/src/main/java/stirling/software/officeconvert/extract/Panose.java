package stirling.software.officeconvert.extract;

import java.util.Arrays;

import org.apache.fontbox.ttf.OS2WindowsMetricsTable;
import org.apache.pdfbox.pdmodel.font.PDFont;

/**
 * The PANOSE-1 digits embedded in a font's OS/2 table (bytes 32-41). Only the two digits that settle the
 * serif/mono guess are read: bSerifStyle (index 1) and bProportion (index 3). A font with no OS/2 table, or
 * one whose digits are all zero ("Any", as some real fonts ship), reads as no PANOSE at all.
 */
final class Panose {

    private Panose() {}

    static byte[] embedded(PDFont font) {
        try {
            var ttf = FontResolver.embeddedTrueType(font);
            if (ttf == null) {
                return null;
            }
            OS2WindowsMetricsTable os2 = ttf.getOS2Windows();
            return readable(os2 == null ? null : os2.getPanose());
        } catch (Exception e) {
            return null;
        }
    }

    static byte[] readable(byte[] panose) {
        if (panose == null || panose.length < 10) {
            return null;
        }
        for (int i = 0; i < 10; i++) {
            if (panose[i] != 0) {
                return Arrays.copyOf(panose, 10);
            }
        }
        return null;
    }

    /** True for a serif style (2-10, e.g. Times 2, Georgia 4, Courier's slab 7), false for sans (11). */
    static Boolean serif(byte[] panose) {
        if (panose == null) {
            return null;
        }
        int style = panose[1] & 0xFF;
        if (style >= 2 && style <= 10) {
            return Boolean.TRUE;
        }
        return style >= 11 ? Boolean.FALSE : null;
    }

    /** True when bProportion is 9 (monospaced, as in Courier New and Andale Mono). */
    static Boolean mono(byte[] panose) {
        if (panose == null) {
            return null;
        }
        int proportion = panose[3] & 0xFF;
        if (proportion == 9) {
            return Boolean.TRUE;
        }
        return proportion >= 2 && proportion <= 8 ? Boolean.FALSE : null;
    }
}
