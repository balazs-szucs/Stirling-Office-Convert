package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;

/**
 * Type0/CID fonts without ToUnicode whose descendant declares an Adobe CJK collection at a
 * supplement PDFBox does not bundle (GB1-6, Japan1-99 here): text must come from PDFBox's
 * predefined {@code Adobe-<Ordering>-UCS2} CMap instead of being dropped. CIDs chosen are
 * beyond the synth font's glyph range so its embedded cmap cannot answer them.
 */
class PredefinedCjkCmapTest {

    // Adobe-GB1 CIDs: U+4E2D -> 4559 (0x11CF), U+6587 -> 3795 (0x0ED3)
    @Test
    void gb1CidFontWithoutToUnicodeReadsThroughPredefinedUcs2CMap() throws IOException {
        assertEquals("中文", extract("GB1", 6, "11CF0ED3"));
    }

    // Adobe-Japan1 CIDs: U+65E5 -> 3284 (0x0CD4), U+672C -> 3722 (0x0E8A)
    @Test
    void japan1CidFontWithoutToUnicodeReadsThroughPredefinedUcs2CMap() throws IOException {
        assertEquals("日本", extract("Japan1", 99, "0CD40E8A"));
    }

    private static String extract(String ordering, int supplement, String hexCodes) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            document.addPage(page);
            PDType0Font font;
            try (InputStream in = PDDocument.class.getResourceAsStream(
                    "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
                font = PDType0Font.load(document, in, false);
            }
            COSDictionary info = new COSDictionary();
            info.setString(COSName.REGISTRY, "Adobe");
            info.setString(COSName.ORDERING, ordering);
            info.setInt(COSName.SUPPLEMENT, supplement);
            font.getDescendantFont().getCOSObject().setItem(COSName.CIDSYSTEMINFO, info);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), new PDType0Font(font.getCOSObject()));
            page.setResources(resources);
            PDStream stream = new PDStream(document);
            try (OutputStream out = stream.createOutputStream()) {
                out.write(("BT /F1 20 Tf 72 600 Td <" + hexCodes + "> Tj ET")
                        .getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            List<PageData> pages = new ArrayList<>();
            new PageReader(document).read(0, 0, false, pages::add);
            StringBuilder sb = new StringBuilder();
            for (Glyph g : pages.getFirst().glyphs()) {
                sb.append(g.text);
            }
            return sb.toString();
        }
    }
}
