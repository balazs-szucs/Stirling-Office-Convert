package stirling.software.officeconvert.topdf.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.text.Normalizer;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToText;
import stirling.software.officeconvert.topdf.pdf.PageSize;
import stirling.software.officeconvert.topdf.pdf.PdfCanvas;
import stirling.software.officeconvert.topdf.pdf.PdfOutput;
import stirling.software.officeconvert.topdf.pdf.TextStyle;

class I18nRoundtripTest {

    @Test
    void shapedDevanagariAndArabicExtractWithoutStandIns() throws Exception {
        FontFace hindi = FontLibrary.system().fallback(0x0915, false, false);
        FontFace arabic = FontLibrary.system().fallback(0x0644, false, false);
        assumeTrue(hindi != null && hindi.shapeable(), "no shapeable Devanagari font");
        assumeTrue(arabic != null && arabic.shapeable(), "no shapeable Arabic font");
        String devanagari = "हिन्दी कर्म राष्ट्र क्षत्रिय";
        String arabicText = "بسم الله الرحمن الرحيم";
        byte[] pdf;
        try (PdfOutput out = new PdfOutput(FontLibrary.system())) {
            try (PdfCanvas page = out.newPage(PageSize.A4)) {
                page.drawGlyphs(hindi.shape(devanagari, false), 72, 100, TextStyle.of(hindi, 18));
                page.drawGlyphs(arabic.shape(arabicText, true), 72, 160, TextStyle.of(arabic, 18));
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            out.save(bytes);
            pdf = bytes.toByteArray();
        }
        String got;
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            got = PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
        String want = Normalizer.normalize(devanagari, Normalizer.Form.NFC) + "\n\n"
                + Normalizer.normalize(arabicText, Normalizer.Form.NFC);
        assertEquals(want, got.strip());
    }
}
