package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.GuardedRenderer;

/**
 * Type3 fonts whose glyphs are CJK characters. The fixtures under
 * {@code synth/type3-cjk} were generated locally with a raw PDF writer; see
 * the README there for how each variant is built.
 */
class Type3CjkTest {

    private static final String GLUED = "漢字あアＡ日";

    private static final String REVERSED = "日Ａアあ字漢";

    @Test
    void synthTrioKeepsCjkGlyphsGluedAcrossTjGaps() throws Exception {
        assertEquals(List.of(GLUED), lines(text(resource("input.pdf"))));
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/type3-cjk/output.txt")) {
            assertNotNull(in, "synth output.txt on the test classpath");
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertEquals(List.of(GLUED), lines(expected));
    }

    @Test
    void glyphNamesResolveWithoutAToUnicodeMap() throws Exception {
        assertEquals(List.of(GLUED, REVERSED), lines(text(resource("v1-uni.pdf"))));
        assertEquals(List.of(GLUED, REVERSED), lines(text(resource("v2-u.pdf"))));
    }

    @Test
    void toUnicodeMapResolvesArbitraryGlyphNames() throws Exception {
        assertEquals(List.of(GLUED, REVERSED), lines(text(resource("v3-tounicode.pdf"))));
    }

    @Test
    void charProcWidthsCarryTheAdvanceWhenWidthsAreAbsent() throws Exception {
        assertEquals(List.of(GLUED), lines(text(resource("v10-nowidths.pdf"))));
    }

    @Test
    void widthsArrayGovernsOverCharProcWidths() throws Exception {
        assertEquals(List.of(GLUED), lines(text(resource("v11-width500.pdf"))));
        assertEquals(924, darkPixels(resource("v11-width500.pdf")));
    }

    @Test
    void supplementaryPlaneGlyphsExtract() throws Exception {
        String expected = "\uD840\uDC00\uD840\uDC01\uD869\uDEDF漢字あ";
        assertEquals(List.of(expected), lines(text(resource("v14-supp.pdf"))));
    }

    @Test
    void verticalType3TextExtractsInReadingOrder() throws Exception {
        assertEquals(List.of(GLUED), lines(text(resource("v15-vertical.pdf"))));
    }

    @Test
    void ideographicSpaceStillSeparatesCjkWords() throws Exception {
        assertEquals(List.of("漢字あ ア"), lines(text(resource("v16-ideospace.pdf"))));
    }

    @Test
    void absolutelyPositionedCjkGlyphsStayGlued() throws Exception {
        assertEquals(List.of(GLUED), lines(text(resource("v18-absgap.pdf"))));
    }

    @Test
    void type3CjkGlyphsRender() throws Exception {
        // Same dark pixel count MuPDF produces for this file at 72 dpi.
        assertEquals(2688, darkPixels(resource("v1-uni.pdf")));
    }

    private static List<String> lines(String text) {
        return text.lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
    }

    private static String text(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
    }

    private static int darkPixels(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            BufferedImage image = new GuardedRenderer(doc, "type3-cjk").draw(0, 1f, ImageType.RGB);
            int dark = 0;
            for (int y = 0; y < image.getHeight(); y++) {
                for (int x = 0; x < image.getWidth(); x++) {
                    int rgb = image.getRGB(x, y) & 0xFFFFFF;
                    if ((rgb >> 16 & 0xFF) < 128 && (rgb >> 8 & 0xFF) < 128 && (rgb & 0xFF) < 128) {
                        dark++;
                    }
                }
            }
            return dark;
        }
    }

    private static byte[] resource(String name) throws Exception {
        try (InputStream in = Type3CjkTest.class.getResourceAsStream("/synth/type3-cjk/" + name)) {
            assertNotNull(in, "synth fixture " + name + " on the test classpath");
            assertTrue(in.available() > 0);
            return in.readAllBytes();
        }
    }
}
