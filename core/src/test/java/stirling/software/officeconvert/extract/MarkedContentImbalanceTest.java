package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

/**
 * Marked-content imbalance resilience probes (synthesized raw streams).
 * MuPDF 1.28.5 oracle: every imbalance below salvages the full page; an
 * {@code /ActualText} span left unclosed at end of stream is still applied
 * to everything it covers.
 */
class MarkedContentImbalanceTest {

    @Test
    void unclosedActualTextSpanAppliesAtEndOfStream() throws IOException {
        String text = text("BT /F1 18 Tf 72 720 Td (Before) Tj ET "
                + "/Span <</ActualText (Replaced)>> BDC "
                + "BT /F1 18 Tf 72 640 Td (Garbled) Tj ET "
                + "BT /F1 18 Tf 72 520 Td (After) Tj ET");
        assertTrue(text.contains("Replaced"), text);
        assertFalse(text.contains("Garbled"), text);
        // No EMC ever closes the span, so "After" is inside it too (MuPDF parity).
        assertFalse(text.contains("After"), text);
    }

    @Test
    void aShortUnclosedActualTextDoesNotSwallowTheFollowingText() throws IOException {
        String text = text("BT /F1 18 Tf 72 720 Td (Before) Tj ET "
                + "/Span <</ActualText (X)>> BDC "
                + "BT /F1 18 Tf 72 640 Td (Garbled) Tj ET "
                + "BT /F1 18 Tf 72 520 Td (AfterFollowingTextStaysHere) Tj ET");
        assertTrue(text.contains("Before"), text);
        assertTrue(text.contains("Garbled"), text);
        assertTrue(text.contains("AfterFollowingTextStaysHere"), text);
    }

    @Test
    void nestedSpanClosedOnlyOnceStillAppliesOuterActualText() throws IOException {
        String text = text("BT /F1 18 Tf 72 720 Td (Before) Tj ET "
                + "/Span <</ActualText (Replaced)>> BDC "
                + "BT /F1 18 Tf 72 640 Td (Garbled) Tj ET "
                + "/P BMC BT /F1 18 Tf 72 600 Td (More) Tj ET EMC "
                + "BT /F1 18 Tf 72 520 Td (After) Tj ET");
        assertTrue(text.contains("Replaced"), text);
        assertFalse(text.contains("Garbled"), text);
        assertFalse(text.contains("More"), text);
    }

    @Test
    void strayEndMarkedContentKeepsFollowingText() throws IOException {
        String text = text("BT /F1 18 Tf 72 720 Td (Before) Tj ET EMC "
                + "BT /F1 18 Tf 72 640 Td (Corrupt) Tj ET EMC EMC "
                + "BT /F1 18 Tf 72 520 Td (After) Tj ET");
        assertEquals("BeforeCorruptAfter", text);
    }

    @Test
    void beginMarkedContentWithoutPropertyListKeepsFollowingText() throws IOException {
        String text = text("BT /F1 18 Tf 72 720 Td (Before) Tj ET /P BDC "
                + "BT /F1 18 Tf 72 640 Td (Corrupt) Tj ET EMC "
                + "BT /F1 18 Tf 72 520 Td (After) Tj ET");
        assertEquals("BeforeCorruptAfter", text);
    }

    @Test
    void markedContentPointWithoutPropertyListKeepsFollowingText() throws IOException {
        String text = text("BT /F1 18 Tf 72 720 Td (Before) Tj ET /Span DP "
                + "BT /F1 18 Tf 72 640 Td (Corrupt) Tj ET "
                + "BT /F1 18 Tf 72 520 Td (After) Tj ET");
        assertEquals("BeforeCorruptAfter", text);
    }

    private static String text(String content) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            document.addPage(page);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            page.setResources(resources);
            PDStream stream = new PDStream(document);
            try (OutputStream out = stream.createOutputStream()) {
                out.write(content.getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            List<PageData> pages = new ArrayList<>();
            new PageReader(document).read(0, 0, false, pages::add);
            StringBuilder sb = new StringBuilder();
            for (Glyph g : pages.getFirst().glyphs()) {
                sb.append(g.text);
            }
            return sb.toString().strip();
        }
    }
}
