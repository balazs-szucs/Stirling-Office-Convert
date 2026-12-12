package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.junit.jupiter.api.Test;

class TrueTypeSanityTest {

    private static byte[] liberation() throws Exception {
        try (InputStream in = PDDocument.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            return in.readAllBytes();
        }
    }

    private static PDFontDescriptor descriptor(PDDocument doc, byte[] program) throws Exception {
        COSStream file = doc.getDocument().createCOSStream();
        try (OutputStream out = file.createOutputStream(COSName.FLATE_DECODE)) {
            out.write(program);
        }
        COSDictionary dict = new COSDictionary();
        dict.setItem(COSName.FONT_FILE2, file);
        return new PDFontDescriptor(dict);
    }

    // A program whose table directory runs past the bytes present cannot be
    // rebuilt from its own outlines; FontCheck verdicts SUBSTITUTE for it.
    @Test
    void aProgramWhoseDirectoryRunsPastItsBytesIsTruncated() throws Exception {
        byte[] full = liberation();
        try (PDDocument doc = new PDDocument()) {
            assertFalse(TrueTypeSanity.truncated(descriptor(doc, full)));
            assertTrue(TrueTypeSanity.truncated(descriptor(doc, Arrays.copyOf(full, 512))));
        }
    }
}
