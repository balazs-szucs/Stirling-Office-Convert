package stirling.software.officeconvert.jpx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.color.ColorSpace;
import java.awt.color.ICC_ColorSpace;
import java.awt.color.ICC_Profile;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

class IccCacheTest {

    private static byte[] cmyk() throws Exception {
        try (InputStream in = PDDocument.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/icc/CGATS001Compat-v2-micro.icc")) {
            return in.readAllBytes();
        }
    }

    @Test
    void copiesOfOneProfileAreParsedSeparatelyWithNoCrossDocumentCache() throws Exception {
        byte[] profile = cmyk();
        ColorSpace first = Profiles.icc(profile);
        ColorSpace second = Profiles.icc(profile.clone());
        assertNotSame(first, second, "no static cache may share a parsed space between calls/documents");
        // Identical conversion to a fresh parse of the same bytes.
        ColorSpace fresh = new ICC_ColorSpace(ICC_Profile.getInstance(profile.clone()));
        assertArrayEquals(fresh.toRGB(new float[] {0.2f, 0.4f, 0.6f, 0.1f}),
                first.toRGB(new float[] {0.2f, 0.4f, 0.6f, 0.1f}), 1e-6f);
    }

    @Test
    void differentProfilesDoNotShare() throws Exception {
        ColorSpace srgb = Profiles.icc(ICC_Profile.getInstance(ColorSpace.CS_sRGB).getData());
        assertNotSame(srgb, Profiles.icc(cmyk()));
        assertEquals(ColorSpace.TYPE_RGB, srgb.getType());
    }

    @Test
    void corruptProfilesStayRejected() throws Exception {
        byte[] junk = "not a profile at all, just some bytes".repeat(10).getBytes(StandardCharsets.US_ASCII);
        assertNull(Profiles.icc(junk.clone()));
        assertNull(Profiles.icc(junk.clone()));
        assertNull(Profiles.icc(new byte[64]));
    }
}
