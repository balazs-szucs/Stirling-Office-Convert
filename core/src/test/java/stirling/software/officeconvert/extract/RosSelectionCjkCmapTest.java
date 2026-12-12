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
 * Predefined-CMap collection selection when the descendant CIDSystemInfo ROS and the Encoding
 * CMap ROS disagree, or the ROS is absent: a collection-explicit Encoding name
 * ({@code UniGB/UniJIS-UCS2-H}, {@code Adobe-GB1-5}) presupposes its own collection for the
 * code-to-CID mapping, so it outranks a lying descendant ROS. Fonts carry no ToUnicode stream
 * (the load-generated one is removed to simulate a producer file); CIDs/codes are beyond the
 * synth font's glyph range so its embedded cmap cannot answer them.
 */
class RosSelectionCjkCmapTest {

    // Adobe-GB1 CIDs: U+4E2D -> 4559 (0x11CF), U+6587 -> 3795 (0x0ED3); as UniGB codes: 4E2D 6587
    // Adobe-Japan1 CIDs: U+65E5 -> 3284 (0x0CD4), U+672C -> 3722 (0x0E8A); as UniJIS codes: 65E5 672C

    @Test
    void descendantJapan1LyingOverUniGbEncodingReadsChinese() throws IOException {
        assertEquals("中文", extract("Adobe", "Japan1", 6, "UniGB-UCS2-H", "4E2D6587"));
    }

    @Test
    void descendantGb1LyingOverUniJisEncodingReadsJapanese() throws IOException {
        assertEquals("日本", extract("Adobe", "GB1", 6, "UniJIS-UCS2-H", "65E5672C"));
    }

    @Test
    void descendantJapan1LyingOverAdobeGb1EncodingReadsChinese() throws IOException {
        assertEquals("中文", extract("Adobe", "Japan1", 6, "Adobe-GB1-5", "11CF0ED3"));
    }

    @Test
    void descendantGb1Supplement6WithUniGbEncodingReadsChinese() throws IOException {
        assertEquals("中文", extract("Adobe", "GB1", 6, "UniGB-UCS2-H", "4E2D6587"));
    }

    @Test
    void nonAdobeRegistryWithIdentityEncodingStaysUnread() throws IOException {
        assertEquals("", extract("Custom", "GB1", 6, "Identity-H", "11CF0ED3"));
    }

    private static String extract(String registry, String ordering, int supplement, String encoding, String hex)
            throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            document.addPage(page);
            PDType0Font font;
            try (InputStream in = PDDocument.class.getResourceAsStream(
                    "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
                font = PDType0Font.load(document, in, false);
            }
            COSDictionary info = new COSDictionary();
            info.setString(COSName.REGISTRY, registry);
            info.setString(COSName.ORDERING, ordering);
            info.setInt(COSName.SUPPLEMENT, supplement);
            font.getDescendantFont().getCOSObject().setItem(COSName.CIDSYSTEMINFO, info);
            font.getCOSObject().setItem(COSName.ENCODING, COSName.getPDFName(encoding));
            font.getCOSObject().removeItem(COSName.TO_UNICODE);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), new PDType0Font(font.getCOSObject()));
            page.setResources(resources);
            PDStream stream = new PDStream(document);
            try (OutputStream out = stream.createOutputStream()) {
                out.write(("BT /F1 20 Tf 72 600 Td <" + hex + "> Tj ET").getBytes(StandardCharsets.US_ASCII));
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
