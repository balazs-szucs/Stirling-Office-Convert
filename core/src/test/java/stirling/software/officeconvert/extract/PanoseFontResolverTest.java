package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.junit.jupiter.api.Test;

class PanoseFontResolverTest {

    private static final byte[] SERIF = {2, 2, 6, 3, 5, 4, 5, 2, 3, 4};

    private static final byte[] SANS = {2, 11, 6, 4, 2, 2, 2, 2, 2, 4};

    private static final byte[] MONO = {2, 11, 6, 9, 2, 2, 2, 2, 2, 4};

    @Test
    void theSynthPageIsReadAsTimesWhenOnlyItsPanoseSaysSerif() throws IOException {
        byte[] pdf;
        try (InputStream in = getClass().getResourceAsStream("/synth/panose/input.pdf")) {
            pdf = in.readAllBytes();
        }
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            List<PageData> pages = new ArrayList<>();
            new PageReader(doc).read(0, 0, false, pages::add);
            StringBuilder text = new StringBuilder();
            for (Glyph glyph : pages.getFirst().glyphs()) {
                text.append(glyph.text);
            }
            String expected;
            try (InputStream txt = getClass().getResourceAsStream("/synth/panose/output.txt")) {
                expected = new String(txt.readAllBytes(), StandardCharsets.UTF_8).strip();
            }
            assertEquals(expected, text.toString());
            FontInfo font = pages.getFirst().glyphs().getFirst().font;
            assertEquals("Times New Roman", font.family());
            assertTrue(font.serif());
        }
    }

    @Test
    void panoseDecidesOnlyWhenTheGlyphShapesCannot() throws IOException {
        FontInfo serif = resolve(SERIF, true);
        assertEquals("Times New Roman", serif.family());
        assertTrue(serif.serif());

        FontInfo sans = resolve(SANS, true);
        assertEquals("Arial", sans.family());
        assertFalse(sans.serif());

        FontInfo mono = resolve(MONO, true);
        assertEquals("Courier New", mono.family());
        assertTrue(mono.mono());
    }

    @Test
    void withoutReadablePanoseTheOldGuessStands() throws IOException {
        FontInfo none = resolve(new byte[10], true);
        assertEquals("Arial", none.family());
        assertFalse(none.serif() || none.mono());
    }

    @Test
    void conclusiveGlyphShapesOutrankPanose() throws IOException {
        // The same serif PANOSE on intact Liberation Sans outlines: the shapes say sans, and they win
        FontInfo shaped = resolve(SERIF, false);
        assertEquals("Arial", shaped.family());
        assertFalse(shaped.serif());
    }

    private static FontInfo resolve(byte[] panose, boolean damage) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDFont font;
            try (InputStream in = PDDocument.class.getResourceAsStream(
                    "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
                byte[] ttf = probe(in.readAllBytes(), panose, damage);
                font = PDTrueTypeFont.load(doc, new ByteArrayInputStream(ttf), WinAnsiEncoding.INSTANCE);
            }
            return new FontResolver().resolve(font);
        }
    }

    // Liberation Sans under a name nobody knows, carrying the given PANOSE; optionally its
    // l/I/i/L outlines emptied so GlyphShapes.serifs can reach no verdict
    private static byte[] probe(byte[] orig, byte[] panose, boolean damage) throws IOException {
        byte[] ttf = orig.clone();
        ByteBuffer b = ByteBuffer.wrap(ttf);
        int tables = b.getShort(4) & 0xFFFF;
        long os2 = -1;
        long loca = -1;
        for (int i = 0; i < tables; i++) {
            int at = 12 + 16 * i;
            String tag = new String(ttf, at, 4, StandardCharsets.ISO_8859_1);
            if (tag.equals("OS/2")) {
                os2 = b.getInt(at + 8);
            }
            if (tag.equals("loca")) {
                loca = b.getInt(at + 8);
            }
        }
        b.put((int) os2 + 32, panose);
        rename(ttf, "Liberation Sans", "PanoseProbeZZZZ");
        rename(ttf, "LiberationSans", "PanoseProbeZZZ");
        if (damage) {
            try (TrueTypeFont font = new TTFParser().parse(new RandomAccessReadBuffer(ttf))) {
                for (char c : new char[] {'l', 'I', 'i', 'L'}) {
                    int glyph = font.getUnicodeCmapLookup().getGlyphId(c);
                    if (font.getHeader().getIndexToLocFormat() == 0) {
                        b.putShort((int) loca + 2 * glyph, (short) 0);
                        b.putShort((int) loca + 2 * (glyph + 1), (short) 0);
                    } else {
                        b.putInt((int) loca + 4 * glyph, 0);
                        b.putInt((int) loca + 4 * (glyph + 1), 0);
                    }
                }
            }
        }
        return ttf;
    }

    private static void rename(byte[] data, String from, String to) {
        replace(data, from.getBytes(StandardCharsets.UTF_16BE), to.getBytes(StandardCharsets.UTF_16BE));
        replace(data, from.getBytes(StandardCharsets.US_ASCII), to.getBytes(StandardCharsets.US_ASCII));
    }

    private static void replace(byte[] data, byte[] from, byte[] to) {
        if (from.length != to.length) {
            return;
        }
        outer: for (int i = 0; i + from.length <= data.length; i++) {
            for (int j = 0; j < from.length; j++) {
                if (data[i + j] != from[j]) {
                    continue outer;
                }
            }
            System.arraycopy(to, 0, data, i, to.length);
            i += from.length - 1;
        }
    }
}
