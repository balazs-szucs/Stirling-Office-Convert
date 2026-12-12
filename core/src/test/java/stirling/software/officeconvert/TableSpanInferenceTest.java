package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Synthetic ruling-line PDFs scored against hand-written ground truth: a missing
 * interior ruling must become a span in DOCX (gridSpan/vMerge), HTML
 * (colspan/rowspan) and XLSX (merged ranges) alike.
 */
class TableSpanInferenceTest {

    private static final PDType1Font FONT = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final float[] X = {72, 182, 292, 402};
    private static final float[] Y = {700, 664, 628, 592};

    @TempDir Path dir;

    @Test
    void aMissingVerticalBecomesAColspanInEveryOutput() throws Exception {
        // No vertical ruling between columns 0-1 in row 0 only.
        Path pdf = ruled("colspan", (r, c) -> !(r == 0 && c == 1), (r, c) -> true, (r, c) -> r == 0 && c == 1);
        assertTrue(docx(pdf).contains("<w:gridSpan w:val=\"2\"/>"), "docx gridSpan");
        assertTrue(html(pdf).contains("colspan=\"2\""), "html colspan");
        assertEquals(java.util.List.of("A1:B1"), merges(pdf), "xlsx merge");
    }

    @Test
    void aMissingHorizontalBecomesARowspanInEveryOutput() throws Exception {
        // No horizontal ruling under column 0 between rows 0-1.
        Path pdf = ruled("rowspan", (r, c) -> true, (r, c) -> !(r == 1 && c == 0), (r, c) -> r == 1 && c == 0);
        String xml = docx(pdf);
        assertTrue(xml.contains("w:vMerge w:val=\"restart\""), "docx vMerge restart");
        assertTrue(xml.contains("<w:vMerge/>"), "docx vMerge continue");
        assertTrue(html(pdf).contains("rowspan=\"2\""), "html rowspan");
        assertEquals(java.util.List.of("A1:A2"), merges(pdf), "xlsx merge");
    }

    @Test
    void aMissingBlockBecomesOneSpannedCell() throws Exception {
        Path pdf = ruled("block", (r, c) -> !(c == 1 && r < 2), (r, c) -> !(r == 1 && c < 2),
                (r, c) -> r < 2 && c < 2 && !(r == 0 && c == 0));
        assertEquals(java.util.List.of("A1:B2"), merges(pdf), "xlsx merge");
        assertTrue(html(pdf).contains("colspan=\"2\"") && html(pdf).contains("rowspan=\"2\""), "html spans");
    }

    @Test
    void aFullWidthRowSpansEveryColumn() throws Exception {
        Path pdf = ruled("full", (r, c) -> !(r == 1 && (c == 1 || c == 2)), (r, c) -> true,
                (r, c) -> r == 1 && c > 0);
        assertTrue(docx(pdf).contains("<w:gridSpan w:val=\"3\"/>"), "docx gridSpan 3");
        assertEquals(java.util.List.of("A2:C2"), merges(pdf), "xlsx merge");
    }

    @Test
    void aBorderlessTableKeepsItsBodyAndSpanningHeaderText() throws Exception {
        Path pdf = borderless();
        String xml = docx(pdf);
        assertTrue(xml.contains("<w:tbl>"), "borderless grid is a table");
        assertTrue(xml.contains(">North<") && xml.contains(">West<"), "body cells kept");
        assertTrue(allText(xml).contains("Annual Report"), "header text not lost");
        assertTrue(html(pdf).contains(">North<"), "html body kept");
    }

    @Test
    void aNestedRuledTableKeepsTheOuterGridAndEveryText() throws Exception {
        Path pdf = nested();
        String xml = docx(pdf);
        assertEquals(1, xml.split("<w:tbl>", -1).length - 1, "one outer table");
        String text = allText(xml);
        for (String word : new String[] {"OuterA", "OuterB", "OuterC", "In1", "In2", "In3", "In4", "TailD"}) {
            assertTrue(text.contains(word), word);
        }
    }

    private interface Edge {
        boolean drawn(int r, int c);
    }

    private Path ruled(String name, Edge vertical, Edge horizontal, Edge covered) throws IOException {
        Path pdf = dir.resolve(name + ".pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.setLineWidth(0.8f);
                for (int r = 0; r <= 3; r++) {
                    for (int c = 0; c < 3; c++) {
                        if (r == 0 || r == 3 || horizontal.drawn(r, c)) {
                            cs.moveTo(X[c], Y[r]);
                            cs.lineTo(X[c + 1], Y[r]);
                        }
                    }
                }
                for (int c = 0; c <= 3; c++) {
                    for (int r = 0; r < 3; r++) {
                        if (c == 0 || c == 3 || vertical.drawn(r, c)) {
                            cs.moveTo(X[c], Y[r]);
                            cs.lineTo(X[c], Y[r + 1]);
                        }
                    }
                }
                cs.stroke();
                for (int r = 0; r < 3; r++) {
                    for (int c = 0; c < 3; c++) {
                        if (covered.drawn(r, c)) {
                            continue;
                        }
                        if (name.equals("colspan") && r == 0 && c == 0) {
                            continue;
                        }
                        float tx = X[c] + 6;
                        if (name.equals("block") && r == 0 && c == 0) {
                            tx = 130;
                        }
                        if (name.equals("full") && r == 1 && c == 0) {
                            text(cs, X[0] + 6, Y[r + 1] + 12, "Note");
                            continue;
                        }
                        text(cs, tx, Y[r + 1] + 12, name.charAt(0) + "" + r + c);
                    }
                }
                if (name.equals("colspan")) {
                    text(cs, 150, Y[1] + 12, "HeadAB");
                }
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private Path borderless() throws IOException {
        Path pdf = dir.resolve("borderless.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, 72, 760, "The table below summarises annual figures for every region in turn.");
                text(cs, 165, 722, "Annual Report");
                String[][] rows = {
                    {"North", "120", "12.5"},
                    {"South", "98", "9.8"},
                    {"East", "143", "20.1"},
                    {"West", "87", "3.0"},
                };
                for (int r = 0; r < rows.length; r++) {
                    for (int c = 0; c < 3; c++) {
                        text(cs, X[c], 696 - r * 26, rows[r][c]);
                    }
                }
                text(cs, 72, 560, "Figures are final and include every region without exception below.");
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private Path nested() throws IOException {
        Path pdf = dir.resolve("nested.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.setLineWidth(0.8f);
                float[] ox = {72, 282, 492};
                float[] oy = {700, 640, 520};
                for (float y : oy) {
                    cs.moveTo(ox[0], y);
                    cs.lineTo(ox[2], y);
                }
                for (float x : ox) {
                    cs.moveTo(x, oy[0]);
                    cs.lineTo(x, oy[2]);
                }
                float[] ix = {292, 382, 472};
                float[] iy = {630, 590, 550};
                for (float y : iy) {
                    cs.moveTo(ix[0], y);
                    cs.lineTo(ix[2], y);
                }
                for (float x : ix) {
                    cs.moveTo(x, iy[0]);
                    cs.lineTo(x, iy[2]);
                }
                cs.stroke();
                text(cs, 80, 665, "OuterA");
                text(cs, 290, 665, "OuterB");
                text(cs, 80, 575, "OuterC");
                text(cs, 300, 612, "In1");
                text(cs, 390, 612, "In2");
                text(cs, 300, 572, "In3");
                text(cs, 390, 572, "In4");
                text(cs, 290, 532, "TailD");
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private String docx(Path pdf) throws IOException {
        Path out = Files.createTempFile(dir, "out", ".docx");
        PdfToDocx.convert(pdf, out, PdfToDocx.Options.defaults());
        return part(out, "word/document.xml");
    }

    private String html(Path pdf) throws IOException {
        Path out = Files.createTempFile(dir, "out", ".html");
        PdfToHtml.convert(pdf, out, PdfToDocx.Options.defaults());
        return Files.readString(out, StandardCharsets.UTF_8);
    }

    private java.util.List<String> merges(Path pdf) throws IOException {
        Path out = Files.createTempFile(dir, "out", ".xlsx");
        PdfToXlsx.convert(pdf, out, PdfToXlsx.Options.defaults());
        String sheet = part(out, "xl/worksheets/sheet1.xml");
        java.util.List<String> refs = new java.util.ArrayList<>();
        var m = Pattern.compile("mergeCell ref=\"([^\"]+)\"").matcher(sheet);
        while (m.find()) {
            refs.add(m.group(1));
        }
        return refs;
    }

    private static String part(Path zip, String entry) throws IOException {
        try (ZipFile z = new ZipFile(zip.toFile())) {
            return new String(z.getInputStream(z.getEntry(entry)).readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String allText(String xml) {
        StringBuilder sb = new StringBuilder();
        var m = Pattern.compile("<w:t[^>]*>([^<]*)</w:t>").matcher(xml);
        while (m.find()) {
            sb.append(m.group(1)).append(' ');
        }
        return sb.toString();
    }

    private static void text(PDPageContentStream cs, float x, float y, String s) throws IOException {
        cs.beginText();
        cs.setFont(FONT, 10f);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }
}
