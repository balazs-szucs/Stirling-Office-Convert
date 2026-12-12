package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

/**
 * Reading order for PDF&rarr;TXT on newspaper-shaped pages (fd88): narrow-gutter
 * columns, spanning headlines, a caption bound to a figure in the side column,
 * and columns whose baselines are offset by half a lead so no two rows overlap.
 * Content-stream paint order deliberately differs from logical order; the text
 * must follow column-by-column order between spanning bands, not paint order
 * and not the row-by-row interleave of {@code pdftotext -layout}.
 */
class NewspaperReadingOrderTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    private static final float H = PDRectangle.A4.getHeight();
    private static final float MARGIN = 50f;
    private static final float TEXT_W = PDRectangle.A4.getWidth() - 2 * MARGIN;

    @Test
    void narrowGutterColumnsReadColumnByColumn() throws IOException {
        float gutter = 6f;
        float colw = (TEXT_W - gutter) / 2f;
        float rx = MARGIN + colw + gutter;
        String text;
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                for (int i = 1; i <= 7; i++) {
                    float y = top(110 + (i - 1) * 28f);
                    text(cs, REGULAR, 10, MARGIN, y, "L" + i + "AAA left prose alpha bravo charlie");
                    text(cs, REGULAR, 10, rx, y, "R" + i + "AAA right prose foxtrot golf hotel");
                }
            }
            text = PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
        assertOrder(text, List.of("L1AAA", "L2AAA", "L3AAA", "L4AAA", "L5AAA", "L6AAA", "L7AAA",
                "R1AAA", "R2AAA", "R3AAA", "R4AAA", "R5AAA", "R6AAA", "R7AAA"));
    }

    @Test
    void spanningHeadlineAndCloseBracketTheColumns() throws IOException {
        float gutter = 16f;
        float colw = (TEXT_W - gutter) / 2f;
        float rx = MARGIN + colw + gutter;
        String text;
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                // Painted last/first on purpose: bands must order by position, not paint.
                text(cs, REGULAR, 10, MARGIN, top(760), "CLOSE88BBB full width closing line below the columns here");
                for (int i = 1; i <= 7; i++) {
                    float y = top(110 + (i - 1) * 28f);
                    text(cs, REGULAR, 10, rx, y, "R" + i + "BBB right prose foxtrot golf hotel");
                    text(cs, REGULAR, 10, MARGIN, y, "L" + i + "BBB left prose alpha bravo charlie");
                }
                text(cs, BOLD, 16, MARGIN, top(70), "HEAD88BBB spanning newspaper headline over both columns");
            }
            text = PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
        assertOrder(text, List.of("HEAD88BBB",
                "L1BBB", "L2BBB", "L3BBB", "L4BBB", "L5BBB", "L6BBB", "L7BBB",
                "R1BBB", "R2BBB", "R3BBB", "R4BBB", "R5BBB", "R6BBB", "R7BBB", "CLOSE88BBB"));
    }

    @Test
    void captionStaysWithItsFigureInTheSideColumn() throws IOException {
        float gutter = 16f;
        float colw = (TEXT_W - gutter) / 2f;
        float rx = MARGIN + colw + gutter;
        String text;
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                // Caption and right-column text painted before the left column.
                text(cs, REGULAR, 9, rx, top(235), "CAP188CCC caption describing the figure above");
                text(cs, REGULAR, 9, rx, top(251), "CAP288CCC second caption line for the picture");
                cs.setNonStrokingColor(0.8f, 0.8f, 0.8f);
                cs.addRect(rx, top(215), colw, 110);
                cs.fill();
                cs.setNonStrokingColor(0f, 0f, 0f);
                for (int i = 1; i <= 4; i++) {
                    text(cs, REGULAR, 10, rx, top(290 + (i - 1) * 28f), "R" + i + "CCC right prose foxtrot golf");
                }
                for (int i = 1; i <= 7; i++) {
                    text(cs, REGULAR, 10, MARGIN, top(110 + (i - 1) * 28f), "L" + i + "CCC left prose alpha bravo");
                }
            }
            text = PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
        assertOrder(text, List.of(
                "L1CCC", "L2CCC", "L3CCC", "L4CCC", "L5CCC", "L6CCC", "L7CCC",
                "CAP188CCC", "CAP288CCC", "R1CCC", "R2CCC", "R3CCC", "R4CCC"));
    }

    /**
     * The right column starts half a lead below the left, so no left row overlaps
     * any right row in y. Column seeding must still find the gutter (fd88).
     */
    @Test
    void offsetBaselineColumnsReadColumnByColumn() throws IOException {
        float gutter = 16f;
        float colw = (TEXT_W - gutter) / 2f;
        float rx = MARGIN + colw + gutter;
        String text;
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                for (int i = 1; i <= 7; i++) {
                    text(cs, REGULAR, 10, MARGIN, top(110 + (i - 1) * 28f), "L" + i + "DDD left prose alpha bravo");
                }
                for (int i = 1; i <= 4; i++) {
                    text(cs, REGULAR, 10, rx, top(180 + (i - 1) * 28f), "R" + i + "DDD right prose foxtrot golf");
                }
            }
            text = PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
        assertOrder(text, List.of(
                "L1DDD", "L2DDD", "L3DDD", "L4DDD", "L5DDD", "L6DDD", "L7DDD",
                "R1DDD", "R2DDD", "R3DDD", "R4DDD"));
    }

    private static float top(float yFromTop) {
        return H - yFromTop;
    }

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    private static void assertOrder(String text, List<String> expected) {
        List<String> found = new ArrayList<>();
        for (String marker : expected) {
            int at = text.indexOf(marker);
            assertTrue(at >= 0, "missing " + marker + " in " + text);
            found.add(marker);
        }
        List<String> byPosition = new ArrayList<>(found);
        byPosition.sort((a, b) -> Integer.compare(text.indexOf(a), text.indexOf(b)));
        assertEquals(expected, byPosition, () -> "reading order in " + text);
    }
}
