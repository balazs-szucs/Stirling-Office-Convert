package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Reading order for PDF&rarr;EPUB on synthesised tricky layouts (eb12):
 * two columns, sidebar + footnote, and a ruled table. Content-stream paint
 * order deliberately differs from logical order in every case; the EPUB
 * chapter must follow logical order (column-by-column, row-major cells),
 * not paint order and not MuPDF {@code blocks(sort=True)} order, which
 * interleaves columns row-by-row.
 */
class PdfToEpubReadingOrderTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    private static final float H = PDRectangle.A4.getHeight();

    @TempDir Path dir;

    @Test
    void twoColumnsReadColumnByColumnBetweenFullWidthBands() throws IOException {
        Path pdf = dir.resolve("twocol.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                // Painted interleaved row-by-row; title and closing line painted late.
                for (int i = 1; i <= 7; i++) {
                    float y = top(150 + (i - 1) * 28f);
                    text(cs, REGULAR, 11, 50, y, "L" + i + "AAA left prose alpha bravo charlie");
                    text(cs, REGULAR, 11, 315, y, "R" + i + "AAA right prose foxtrot golf hotel");
                }
                text(cs, BOLD, 16, 50, top(80), "TITLEAAA full width heading line for columns");
                text(cs, REGULAR, 11, 50, top(730), "CLOSEAAA closing full width paragraph after columns");
            }
            doc.save(pdf.toFile());
        }
        assertOrder(body(convert(pdf)), List.of("TITLEAAA",
                "L1AAA", "L2AAA", "L3AAA", "L4AAA", "L5AAA", "L6AAA", "L7AAA",
                "R1AAA", "R2AAA", "R3AAA", "R4AAA", "R5AAA", "R6AAA", "R7AAA", "CLOSEAAA"));
    }

    @Test
    void sidebarFollowsMainTextAndFootnoteComesLast() throws IOException {
        Path pdf = dir.resolve("sidebar.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.setLineWidth(1);
                cs.addRect(415, top(230), 130, 110);
                cs.stroke();
                for (int i = 1; i <= 3; i++) {
                    text(cs, REGULAR, 9, 425, top(150 + (i - 1) * 28f), "SIDE" + i + "BBB boxed aside note");
                }
                for (int i = 1; i <= 6; i++) {
                    text(cs, REGULAR, 11, 50, top(150 + (i - 1) * 28f),
                            "MAIN" + i + "BBB main body sentence with words");
                }
                cs.setLineWidth(0.8f);
                cs.moveTo(50, top(765));
                cs.lineTo(200, top(765));
                cs.stroke();
                text(cs, REGULAR, 8, 50, top(778), "FOOT1BBB footnote small print at bottom");
            }
            doc.save(pdf.toFile());
        }
        assertOrder(body(convert(pdf)), List.of(
                "MAIN1BBB", "MAIN2BBB", "MAIN3BBB", "MAIN4BBB", "MAIN5BBB", "MAIN6BBB",
                "SIDE1BBB", "SIDE2BBB", "SIDE3BBB", "FOOT1BBB"));
    }

    @Test
    void ruledTableReadsRowMajorDespiteColumnMajorPaint() throws IOException {
        Path pdf = dir.resolve("table.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, REGULAR, 11, 50, top(80), "INTROCCC paragraph before the data table starts here");
                float[] cols = {50, 215, 380, 545};
                float[] rows = {120, 150, 180, 210, 240};
                cs.setLineWidth(0.8f);
                for (float x : cols) {
                    cs.moveTo(x, top(240));
                    cs.lineTo(x, top(120));
                    cs.stroke();
                }
                for (float y : rows) {
                    cs.moveTo(50, top(y));
                    cs.lineTo(545, top(y));
                    cs.stroke();
                }
                String[][] cells = {{"HDRC1CC", "HDRC2CC", "HDRC3CC"},
                        {"CELLA1CC", "CELLB1CC", "CELLC1CC"},
                        {"CELLA2CC", "CELLB2CC", "CELLC2CC"},
                        {"CELLA3CC", "CELLB3CC", "CELLC3CC"}};
                for (int c = 0; c < 3; c++) {
                    for (int r = 0; r < 4; r++) {
                        text(cs, REGULAR, 10, cols[c] + 8, top(rows[r] + 20), cells[r][c]);
                    }
                }
                text(cs, REGULAR, 11, 50, top(300), "OUTROCCC paragraph after the data table finishes here");
            }
            doc.save(pdf.toFile());
        }
        assertOrder(body(convert(pdf)), List.of("INTROCCC",
                "HDRC1CC", "HDRC2CC", "HDRC3CC",
                "CELLA1CC", "CELLB1CC", "CELLC1CC",
                "CELLA2CC", "CELLB2CC", "CELLC2CC",
                "CELLA3CC", "CELLB3CC", "CELLC3CC", "OUTROCCC"));
    }

    /**
     * Interplay with tagged structure (deep39 slice 1 writes such PDFs):
     * the structure tree orders the lower block (MCID 0) before the upper
     * block (MCID 1), i.e. logical order reverses geometry. PDF&rarr;EPUB
     * currently lays out geometrically and ignores the tag tree, so it
     * emits upper-then-lower. This pins the current behaviour; when tagged
     * reading order is honoured, flip the expected sequence.
     */
    @Test
    void taggedLogicalOrderIsNotYetHonoured() throws IOException {
        Path pdf = dir.resolve("tagged.pdf");
        Files.write(pdf, taggedReversePdf());
        assertOrder(body(convert(pdf)), List.of("TAGTOPDD", "TAGBOTDD"));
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

    private String convert(Path pdf) throws IOException {
        Path epub = pdf.resolveSibling(pdf.getFileName().toString().replace(".pdf", ".epub"));
        OfficeConvert.convert(pdf, epub);
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(epub))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) {
                if (e.getName().equals("OEBPS/text/ch1.xhtml")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("no chapter part in " + epub);
    }

    private static String body(String xhtml) {
        int at = xhtml.indexOf("<body>");
        return at < 0 ? xhtml : xhtml.substring(at);
    }

    private static void assertOrder(String body, List<String> expected) {
        List<String> found = new ArrayList<>();
        for (String marker : expected) {
            int at = body.indexOf(marker);
            assertTrue(at >= 0, "missing " + marker + " in " + body);
            found.add(marker);
        }
        List<String> byPosition = new ArrayList<>(found);
        byPosition.sort((a, b) -> Integer.compare(body.indexOf(a), body.indexOf(b)));
        assertEquals(expected, byPosition, () -> "reading order in " + body);
    }

    // Minimal tagged PDF: MCID 0 (logical first) is the lower block, MCID 1 the upper.
    private static byte[] taggedReversePdf() {
        String content = "/P <</MCID 0>> BDC\n"
                + "BT /F1 14 Tf 50 700 Td (TAGBOTDD logical first painted second) Tj ET\nEMC\n"
                + "/P <</MCID 1>> BDC\n"
                + "BT /F1 14 Tf 50 750 Td (TAGTOPDD logical second painted first) Tj ET\nEMC\n";
        List<String> objs = new ArrayList<>(List.of(
                "<< /Type /Catalog /Pages 2 0 R /MarkInfo << /Marked true >> /StructTreeRoot 5 0 R /Lang (en) >>",
                "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R "
                        + "/Resources << /Font << /F1 6 0 R >> >> /StructParents 0 >>",
                "<< /Length " + content.length() + " >>\nstream\n" + content + "endstream",
                "<< /Type /StructTreeRoot /K [7 0 R 8 0 R] /ParentTree << /Nums [0 [7 0 R 8 0 R]] >> >>",
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
                "<< /Type /StructElem /S /P /P 5 0 R /Pg 3 0 R /K << /Type /MCR /Pg 3 0 R /MCID 0 >> >>",
                "<< /Type /StructElem /S /P /P 5 0 R /Pg 3 0 R /K << /Type /MCR /Pg 3 0 R /MCID 1 >> >>"));
        StringBuilder out = new StringBuilder("%PDF-1.5\n");
        List<Integer> offsets = new ArrayList<>();
        for (int i = 0; i < objs.size(); i++) {
            offsets.add(out.length());
            out.append(i + 1).append(" 0 obj\n").append(objs.get(i)).append("\nendobj\n");
        }
        int xref = out.length();
        out.append("xref\n0 ").append(objs.size() + 1).append("\n0000000000 65535 f \n");
        for (int offset : offsets) {
            out.append(String.format("%010d 00000 n \n", offset));
        }
        out.append("trailer\n<< /Size ").append(objs.size() + 1)
                .append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        return out.toString().getBytes(StandardCharsets.ISO_8859_1);
    }
}
