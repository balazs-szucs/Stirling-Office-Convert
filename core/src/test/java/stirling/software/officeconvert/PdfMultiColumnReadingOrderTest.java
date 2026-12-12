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
 * Reading order for untagged multi-column PDF&rarr;TXT/DOCX/EPUB (fd73): a
 * three-column newspaper page, the same columns re-entering below a
 * full-width band, and a footnote area under one column. Paint order is
 * scrambled in every case; all three outputs must follow column order
 * (bands top to bottom, columns left to right, footnote area last), which
 * MuPDF stext order &mdash; plain y-then-x &mdash; does not.
 */
class PdfMultiColumnReadingOrderTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    private static final float H = PDRectangle.A4.getHeight();

    @TempDir Path dir;

    @Test
    void threeColumnsReadColumnByColumnInEveryOutput() throws IOException {
        Path pdf = dir.resolve("threecol.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                for (int i = 1; i <= 6; i++) {
                    float y = top(170 + (i - 1) * 30f);
                    text(cs, REGULAR, 10, 385, y, "C" + i + "XCC echo foxtrot news");
                    text(cs, REGULAR, 10, 215, y, "B" + i + "XBB charlie delta news");
                    text(cs, REGULAR, 10, 40, y, "A" + i + "XAA alpha bravo news");
                }
                text(cs, BOLD, 16, 40, top(80), "TITLE73H three column newspaper heading");
                text(cs, REGULAR, 10, 40, top(450), "CLOSE73H closing full width after columns");
            }
            doc.save(pdf.toFile());
        }
        List<String> expected = new ArrayList<>(List.of("TITLE73H"));
        for (int i = 1; i <= 6; i++) expected.add("A" + i + "XAA");
        for (int i = 1; i <= 6; i++) expected.add("B" + i + "XBB");
        for (int i = 1; i <= 6; i++) expected.add("C" + i + "XCC");
        expected.add("CLOSE73H");
        assertOrder(text(pdf), expected);
        assertOrder(docx(pdf), expected);
        assertOrder(epub(pdf), expected);
    }

    @Test
    void threeColumnBandsReenterBelowAFullWidthPullBand() throws IOException {
        Path pdf = dir.resolve("bands.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                paintBand(cs, 1, 3, 150);
                text(cs, BOLD, 13, 40, top(300), "PULLBAND5V full width pull quote band");
                paintBand(cs, 4, 6, 340);
            }
            doc.save(pdf.toFile());
        }
        List<String> expected = new ArrayList<>();
        for (char col : new char[] {'A', 'B', 'C'}) {
            for (int i = 1; i <= 3; i++) expected.add("" + col + i + "VB1");
        }
        expected.add("PULLBAND5V");
        for (char col : new char[] {'A', 'B', 'C'}) {
            for (int i = 4; i <= 6; i++) expected.add("" + col + i + "VB1");
        }
        assertOrder(text(pdf), expected);
        assertOrder(docx(pdf), expected);
        assertOrder(epub(pdf), expected);
    }

    @Test
    void footnoteAreaUnderOneColumnComesLastInEveryOutput() throws IOException {
        Path pdf = dir.resolve("footnote.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                for (int i = 1; i <= 4; i++) {
                    text(cs, REGULAR, 10, 50, top(150 + (i - 1) * 28f), "L" + i + "WAA left main sentence words");
                }
                for (int i = 1; i <= 12; i++) {
                    text(cs, REGULAR, 10, 315, top(150 + (i - 1) * 48f),
                            "R" + i + "WAA right main sentence words here");
                }
                cs.setLineWidth(0.8f);
                cs.moveTo(50, top(700));
                cs.lineTo(170, top(700));
                cs.stroke();
                text(cs, REGULAR, 8, 50, top(714), "FOOT1WAA left footnote small print one");
                text(cs, REGULAR, 8, 50, top(727), "FOOT2WAA left footnote small print two");
            }
            doc.save(pdf.toFile());
        }
        List<String> expected = new ArrayList<>();
        for (int i = 1; i <= 4; i++) expected.add("L" + i + "WAA");
        for (int i = 1; i <= 12; i++) expected.add("R" + i + "WAA");
        expected.add("FOOT1WAA");
        expected.add("FOOT2WAA");
        assertOrder(text(pdf), expected);
        assertOrder(docx(pdf), expected);
        assertOrder(epub(pdf), expected);
    }

    private void paintBand(PDPageContentStream cs, int from, int to, float yFromTop) throws IOException {
        for (int i = from; i <= to; i++) {
            float y = top(yFromTop + (i - from) * 28f);
            text(cs, REGULAR, 10, 385, y, "C" + i + "VB1 echo foxtrot news");
            text(cs, REGULAR, 10, 215, y, "B" + i + "VB1 charlie delta news");
            text(cs, REGULAR, 10, 40, y, "A" + i + "VB1 alpha bravo news");
        }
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

    private String text(Path pdf) throws IOException {
        Path out = pdf.resolveSibling(pdf.getFileName().toString().replace(".pdf", ".txt"));
        OfficeConvert.convert(pdf, out);
        return Files.readString(out, StandardCharsets.UTF_8);
    }

    private String docx(Path pdf) throws IOException {
        Path out = pdf.resolveSibling(pdf.getFileName().toString().replace(".pdf", ".docx"));
        OfficeConvert.convert(pdf, out);
        String xml = entry(out, "word/document.xml");
        StringBuilder sb = new StringBuilder();
        int at = 0;
        while (true) {
            int s = xml.indexOf("<w:t", at);
            if (s < 0) break;
            int gt = xml.indexOf('>', s);
            int end = xml.indexOf('<', gt);
            if (gt < 0 || end < 0) break;
            sb.append(xml, gt + 1, end).append(' ');
            at = end;
        }
        return sb.toString();
    }

    private String epub(Path pdf) throws IOException {
        Path out = pdf.resolveSibling(pdf.getFileName().toString().replace(".pdf", ".epub"));
        OfficeConvert.convert(pdf, out);
        List<String> chapters = new ArrayList<>();
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(out))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null;) {
                if (e.getName().startsWith("OEBPS/text/") && e.getName().endsWith(".xhtml")
                        && !e.getName().contains("toc") && !e.getName().contains("nav")) {
                    chapters.add(e.getName());
                }
            }
        }
        chapters.sort(null);
        StringBuilder sb = new StringBuilder();
        for (String name : chapters) {
            String xhtml = entry(out, name);
            int at = xhtml.indexOf("<body>");
            sb.append(at < 0 ? xhtml : xhtml.substring(at));
        }
        return sb.toString();
    }

    private static String entry(Path zip, String name) throws IOException {
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null;) {
                if (e.getName().equals(name)) {
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("no " + name + " in " + zip);
    }

    private static void assertOrder(String body, List<String> expected) {
        List<String> byPosition = new ArrayList<>();
        for (String marker : expected) {
            assertTrue(body.contains(marker), "missing " + marker + " in " + body);
            byPosition.add(marker);
        }
        byPosition.sort((a, b) -> Integer.compare(body.indexOf(a), body.indexOf(b)));
        assertEquals(expected, byPosition, () -> "reading order in " + body);
    }
}
