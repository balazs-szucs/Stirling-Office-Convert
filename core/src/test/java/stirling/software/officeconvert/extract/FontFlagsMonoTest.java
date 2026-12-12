package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFontFactory;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.junit.jupiter.api.Test;

/**
 * A FontDescriptor FixedPitch bit that contradicts the embedded program's measured
 * advances must not make the font mono (and vice versa); with no program to measure,
 * the bit stays the only signal and is kept.
 */
class FontFlagsMonoTest {

    private static final String FONT = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";

    @Test
    void fixedPitchBitOnProportionalProgramIsOverruled() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDTrueTypeFont font = load(doc);
            setFlags(font, true);
            assertFalse(new FontResolver().resolve(font).mono());
        }
    }

    @Test
    void equalAdvancesWithoutTheBitAreMono() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDTrueTypeFont font = load(doc);
            COSArray widths = font.getCOSObject().getCOSArray(COSName.WIDTHS);
            int first = font.getCOSObject().getInt(COSName.FIRST_CHAR);
            for (char c : new char[] {'i', 'l', 'm', 'w'}) {
                widths.set(c - first, COSInteger.get(600));
            }
            setFlags(font, false);
            assertTrue(new FontResolver().resolve(font).mono());
        }
    }

    @Test
    void proportionalProgramWithoutTheBitStaysProportional() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDTrueTypeFont font = load(doc);
            setFlags(font, false);
            assertFalse(new FontResolver().resolve(font).mono());
        }
    }

    @Test
    void unembeddedFontKeepsTheBitAsOnlySignal() throws IOException {
        // No FontFile and an unresolvable name: no program to measure, so the
        // verdict is null and the descriptor bit remains the only signal.
        COSDictionary fd = new COSDictionary();
        fd.setItem(COSName.TYPE, COSName.FONT_DESC);
        fd.setName(COSName.FONT_NAME, "AAAAAA+QqxxZz");
        fd.setInt(COSName.FLAGS, 33);
        COSDictionary dict = new COSDictionary();
        dict.setItem(COSName.TYPE, COSName.FONT);
        dict.setName(COSName.SUBTYPE, "TrueType");
        dict.setName(COSName.BASE_FONT, "AAAAAA+QqxxZz");
        dict.setName(COSName.ENCODING, "WinAnsiEncoding");
        dict.setInt(COSName.FIRST_CHAR, 32);
        dict.setInt(COSName.LAST_CHAR, 126);
        COSArray widths = new COSArray();
        for (int i = 0; i < 95; i++) {
            widths.add(COSInteger.get(600));
        }
        dict.setItem(COSName.WIDTHS, widths);
        dict.setItem(COSName.getPDFName("FontDescriptor"), fd);
        assertTrue(new FontResolver().resolve(PDFontFactory.createFont(dict)).mono());
    }

    private static PDTrueTypeFont load(PDDocument doc) throws IOException {
        try (InputStream in = PDDocument.class.getResourceAsStream(FONT)) {
            return PDTrueTypeFont.load(doc, in, WinAnsiEncoding.INSTANCE);
        }
    }

    private static void setFlags(PDTrueTypeFont font, boolean fixedPitch) {
        // PDFontDescriptor caches Flags on first read; use the setter, not a raw COS write.
        font.getFontDescriptor().setFixedPitch(fixedPitch);
    }
}
