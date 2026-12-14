package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

class PairedCjkEncodingTest {

    @Test
    void xiaobiaosongReadsChineseNotWinAnsiMojibake() throws IOException {
        String text = text("xiaobiaosong-gb2312.pdf");
        assertTrue(text.contains("目录"), text);
        assertTrue(text.contains("红军作战"), text);
        assertFalse(text.contains("£"), text);
    }

    @Test
    void simfangVariantReadsChineseNotWinAnsiMojibake() throws IOException {
        String text = text("simfang-variant.pdf");
        assertTrue(text.contains("全世界无产者"), text);
        assertFalse(text.contains("È"), text);
    }

    @Test
    void aHeldLeadByteIsWrittenAtTheEndOfATextObject() throws IOException {
        // One lead byte alone in a text object, then a full pair in the next:
        // the lead byte stays a WinAnsi character and the pair still decodes.
        String text = customText("BT /TT1 12 Tf 1 0 0 1 72 600 Tm (\\304) Tj ET "
                + "BT /TT1 12 Tf 1 0 0 1 72 600 Tm (\\304\\277) Tj ET", false);
        assertTrue(text.contains("Ä目"), text);
        assertFalse(text.contains("哪"), text);
    }

    @Test
    void aHeldLeadByteIsWrittenAtAFontChange() throws IOException {
        String text = customText("BT /TT1 12 Tf 1 0 0 1 72 600 Tm (\\304) Tj "
                + "/F2 12 Tf 1 0 0 1 120 600 Tm (A) Tj "
                + "/TT1 12 Tf 1 0 0 1 150 600 Tm (\\304\\277) Tj ET", true);
        assertTrue(text.contains("ÄA目"), text);
        assertFalse(text.contains("哪"), text);
    }

    private static String customText(String content, boolean latinFont) throws IOException {
        byte[] bytes;
        try (InputStream in = PairedCjkEncodingTest.class.getResourceAsStream("/extract/xiaobiaosong-gb2312.pdf")) {
            bytes = in.readAllBytes();
        }
        try (PDDocument document = Loader.loadPDF(bytes)) {
            PDPage page = document.getPage(0);
            if (latinFont) {
                page.getResources().put(COSName.getPDFName("F2"),
                        new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            }
            PDStream stream = new PDStream(document);
            try (OutputStream out = stream.createOutputStream()) {
                out.write(content.getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            List<PageData> pages = new ArrayList<>();
            new PageReader(document).read(0, 0, false, pages::add);
            PageData data = pages.getFirst();
            return Stream.concat(data.glyphs().stream(), data.hidden().stream())
                    .sorted((a, b) -> Float.compare(a.baseline, b.baseline))
                    .map(g -> g.text)
                    .collect(Collectors.joining()).replace(" ", "").replace("\u3000", "");
        }
    }

    private static String text(String fixture) throws IOException {
        byte[] bytes;
        try (InputStream in = PairedCjkEncodingTest.class.getResourceAsStream("/extract/" + fixture)) {
            bytes = in.readAllBytes();
        }
        try (PDDocument document = Loader.loadPDF(bytes)) {
            List<PageData> pages = new ArrayList<>();
            new PageReader(document).read(0, 0, false, pages::add);
            PageData page = pages.getFirst();
            return Stream.concat(page.glyphs().stream(), page.hidden().stream())
                    .sorted((a, b) -> Float.compare(a.baseline, b.baseline))
                    .map(g -> g.text)
                    .collect(Collectors.joining()).replace(" ", "").replace("\u3000", "");
        }
    }
}
