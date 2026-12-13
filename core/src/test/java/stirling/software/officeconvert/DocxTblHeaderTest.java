package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipFile;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocxTblHeaderTest {

    @TempDir Path dir;

    @Test
    void smallBoldHeaderTableStillRepeatsItsHeaderRow() throws Exception {
        String body = convert(ruledTable(2, true, false));
        assertEquals(1, count(body, "<w:tblHeader/>"), "header plus two body rows");
        assertTrue(body.contains("w:firstRow=\"1\""), "first row is the header row: " + look(body));
        assertTrue(body.contains("w:val=\"0620\""), "tblLook bitmask marks firstRow: " + look(body));
        assertTrue(body.indexOf("<w:tblHeader/>") < body.indexOf(">Name<"), "tblHeader belongs to the Name row");
    }

    @Test
    void majorityBoldHeaderRowIsDetected() throws Exception {
        String body = convert(mixedHead());
        assertEquals(1, count(body, "<w:tblHeader/>"), "two of three header cells bold");
        assertTrue(body.contains("w:firstRow=\"1\""), look(body));
    }

    @Test
    void filledHeaderRowIsDetectedAndEmphasisedByTheTableStyle() throws Exception {
        Path docx = dir.resolve("fill.docx");
        PdfToDocx.convert(ruledTable(4, false, true), docx, PdfToDocx.Options.defaults());
        String body = entry(docx, "word/document.xml");
        assertEquals(1, count(body, "<w:tblHeader/>"), "uniformly shaded header row");
        assertTrue(body.contains("w:firstRow=\"1\""), look(body));
        String styles = entry(docx, "word/styles.xml");
        assertTrue(
                styles.contains("<w:tblStylePr w:type=\"firstRow\"><w:rPr><w:b/><w:bCs/></w:rPr></w:tblStylePr>"),
                "TableNormal emphasises the first row when tblLook firstRow is set");
    }

    @Test
    void plainTableHasNoHeaderRow() throws Exception {
        String body = convert(ruledTable(4, false, false));
        assertEquals(0, count(body, "<w:tblHeader/>"));
        assertTrue(body.contains("w:firstRow=\"0\""), look(body));
    }

    @Test
    void spannedTitleWideCellAndRowspanKeepTheirStructure() throws Exception {
        String body = convert(spanned());
        assertEquals(1, count(body, "<w:tblHeader/>"), "the column header row after the title repeats");
        assertTrue(body.indexOf(">Inventory<") < body.indexOf("<w:tblHeader/>"), "title row is not the header row");
        assertTrue(body.indexOf("<w:tblHeader/>") < body.indexOf(">Name<"), "header row carries Name");
        assertEquals(1, count(body, "<w:gridSpan w:val=\"3\"/>"), "full-width title");
        assertEquals(1, count(body, "<w:gridSpan w:val=\"2\"/>"), "wide body cell");
        assertEquals(1, count(body, "<w:vMerge w:val=\"restart\"/>"), "rowspan origin");
        assertEquals(1, count(body, "<w:vMerge/>"), "rowspan continuation");
        assertTrue(body.contains("w:firstRow=\"0\""), "tblLook firstRow stays off when a title precedes the header: " + look(body));
    }

    @Test
    void synthTrioMatchesAFreshConversion() throws Exception {
        Path input;
        try (InputStream in = getClass().getResourceAsStream("/synth/docx-tblheader/input.pdf")) {
            assertTrue(in != null, "synth input.pdf on the classpath");
            input = dir.resolve("trio-input.pdf");
            Files.copy(in, input);
        }
        Path fresh = dir.resolve("trio-fresh.docx");
        PdfToDocx.convert(input, fresh, PdfToDocx.Options.defaults());
        String freshBody = entry(fresh, "word/document.xml");
        Path expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/docx-tblheader/output.docx")) {
            assertTrue(in != null, "synth output.docx on the classpath");
            expected = dir.resolve("trio-expected.docx");
            Files.copy(in, expected);
        }
        String expectedBody = entry(expected, "word/document.xml");
        assertEquals(expectedBody, freshBody, "trio output.docx document.xml");
        assertEquals(1, count(expectedBody, "<w:tblHeader/>"));
        assertEquals(1, count(expectedBody, "<w:gridSpan w:val=\"3\"/>"));
        assertEquals(1, count(expectedBody, "<w:gridSpan w:val=\"2\"/>"));
        assertEquals(1, count(expectedBody, "<w:vMerge w:val=\"restart\"/>"));
        assertEquals(1, count(expectedBody, "<w:vMerge/>"));
    }

    private String convert(Path pdf) throws Exception {
        Path docx = dir.resolve(pdf.getFileName().toString().replace(".pdf", ".docx"));
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        return entry(docx, "word/document.xml");
    }

    private static String look(String body) {
        int at = body.indexOf("<w:tblLook");
        return at < 0 ? "<none>" : body.substring(at, body.indexOf("/>", at));
    }

    static Path ruledTable(Path dir, int bodyRows, boolean boldHead, boolean fillHead) throws Exception {
        Path pdf = dir.resolve("ruled-" + bodyRows + "-" + boldHead + "-" + fillHead + ".pdf");
        int rows = bodyRows + 1;
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            page.setResources(new PDResources());
            COSName fr = page.getResources().add(new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            COSName fb = page.getResources().add(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD));
            StringBuilder cs = new StringBuilder();
            float top = 700;
            if (fillHead) {
                cs.append("0.8 g 72 ").append(top - 20).append(" 468 20 re f 0 g\n");
            }
            cs.append("0.5 w\n");
            for (int r = 0; r <= rows; r++) {
                cs.append("72 ").append(top - r * 20).append(" m 540 ").append(top - r * 20).append(" l S\n");
            }
            for (int x : new int[] {72, 200, 360, 540}) {
                cs.append(x).append(' ').append(top).append(" m ").append(x).append(' ').append(top - rows * 20).append(" l S\n");
            }
            String[] heads = {"Name", "Description", "Qty"};
            cs.append("BT /").append(boldHead ? fb.getName() : fr.getName()).append(" 10 Tf\n");
            for (int c = 0; c < 3; c++) {
                int x = new int[] {76, 204, 364}[c];
                cs.append("1 0 0 1 ").append(x).append(' ').append(top - 15).append(" Tm (").append(heads[c]).append(") Tj\n");
            }
            cs.append("ET\nBT /").append(fr.getName()).append(" 10 Tf\n");
            for (int r = 1; r < rows; r++) {
                float y = top - r * 20 - 15;
                cs.append("1 0 0 1 76 ").append(y).append(" Tm (Item").append(r).append(") Tj\n");
                cs.append("1 0 0 1 204 ").append(y).append(" Tm (Desc").append(r).append(") Tj\n");
                cs.append("1 0 0 1 364 ").append(y).append(" Tm (").append(r).append(") Tj\n");
            }
            cs.append("ET\n");
            write(doc, page, cs);
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private Path ruledTable(int bodyRows, boolean boldHead, boolean fillHead) throws Exception {
        return ruledTable(dir, bodyRows, boldHead, fillHead);
    }

    static Path mixedHead(Path dir) throws Exception {
        Path pdf = dir.resolve("mixedhead.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            page.setResources(new PDResources());
            COSName fr = page.getResources().add(new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            COSName fb = page.getResources().add(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD));
            StringBuilder cs = new StringBuilder("0.5 w\n");
            float top = 700;
            int rows = 5;
            for (int r = 0; r <= rows; r++) {
                cs.append("72 ").append(top - r * 20).append(" m 540 ").append(top - r * 20).append(" l S\n");
            }
            for (int x : new int[] {72, 200, 360, 540}) {
                cs.append(x).append(' ').append(top).append(" m ").append(x).append(' ').append(top - rows * 20).append(" l S\n");
            }
            cs.append("BT /").append(fb.getName()).append(" 10 Tf\n");
            cs.append("1 0 0 1 76 ").append(top - 15).append(" Tm (Name) Tj\n");
            cs.append("1 0 0 1 364 ").append(top - 15).append(" Tm (Qty) Tj\nET\n");
            cs.append("BT /").append(fr.getName()).append(" 10 Tf\n");
            cs.append("1 0 0 1 204 ").append(top - 15).append(" Tm (Description) Tj\nET\n");
            cs.append("BT /").append(fr.getName()).append(" 10 Tf\n");
            for (int r = 1; r < rows; r++) {
                float y = top - r * 20 - 15;
                cs.append("1 0 0 1 76 ").append(y).append(" Tm (Item").append(r).append(") Tj\n");
                cs.append("1 0 0 1 204 ").append(y).append(" Tm (Desc").append(r).append(") Tj\n");
                cs.append("1 0 0 1 364 ").append(y).append(" Tm (").append(r).append(") Tj\n");
            }
            cs.append("ET\n");
            write(doc, page, cs);
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private Path mixedHead() throws Exception {
        return mixedHead(dir);
    }

    static Path spanned(Path dir) throws Exception {
        Path pdf = dir.resolve("spanned.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            page.setResources(new PDResources());
            COSName fr = page.getResources().add(new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            COSName fb = page.getResources().add(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD));
            StringBuilder cs = new StringBuilder("0.5 w\n");
            float[] ys = {700, 680, 660, 640, 600, 580};
            for (float y : ys) {
                cs.append("72 ").append(y).append(" m 540 ").append(y).append(" l S\n");
            }
            cs.append("200 620 m 540 620 l S\n");
            int[][] v200 = {{700, 680, 0}, {680, 660, 1}, {660, 640, 0}, {640, 620, 1}, {620, 600, 1}, {600, 580, 1}};
            for (int[] s : v200) {
                if (s[2] == 1) {
                    cs.append("200 ").append(s[0]).append(" m 200 ").append(s[1]).append(" l S\n");
                }
            }
            int[][] v360 = {{700, 680, 0}, {680, 660, 1}, {660, 640, 1}, {640, 620, 1}, {620, 600, 1}, {600, 580, 1}};
            for (int[] s : v360) {
                if (s[2] == 1) {
                    cs.append("360 ").append(s[0]).append(" m 360 ").append(s[1]).append(" l S\n");
                }
            }
            cs.append("72 700 m 72 580 l S\n540 700 m 540 580 l S\n");
            cs.append("BT /").append(fb.getName()).append(" 10 Tf\n");
            cs.append("1 0 0 1 76 685 Tm (Inventory) Tj\nET\n");
            cs.append("BT /").append(fb.getName()).append(" 10 Tf\n");
            cs.append("1 0 0 1 76 665 Tm (Name) Tj\n1 0 0 1 204 665 Tm (Desc) Tj\n1 0 0 1 364 665 Tm (Qty) Tj\nET\n");
            cs.append("BT /").append(fr.getName()).append(" 10 Tf\n");
            cs.append("1 0 0 1 76 645 Tm (WideNote) Tj\n1 0 0 1 364 645 Tm (9) Tj\n");
            cs.append("1 0 0 1 76 625 Tm (ItemA) Tj\n1 0 0 1 204 625 Tm (DescA) Tj\n1 0 0 1 364 625 Tm (1) Tj\n");
            cs.append("1 0 0 1 204 605 Tm (DescB) Tj\n1 0 0 1 364 605 Tm (2) Tj\n");
            cs.append("1 0 0 1 76 585 Tm (ItemC) Tj\n1 0 0 1 204 585 Tm (DescC) Tj\n1 0 0 1 364 585 Tm (3) Tj\n");
            cs.append("ET\n");
            write(doc, page, cs);
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private Path spanned() throws Exception {
        return spanned(dir);
    }

    private static void write(PDDocument doc, PDPage page, StringBuilder cs) throws Exception {
        PDStream s = new PDStream(doc);
        try (OutputStream os = s.createOutputStream(COSName.FLATE_DECODE)) {
            os.write(cs.toString().getBytes(StandardCharsets.ISO_8859_1));
        }
        page.setContents(s);
    }

    private static int count(String s, String part) {
        int n = 0;
        for (int i = s.indexOf(part); i >= 0; i = s.indexOf(part, i + part.length())) {
            n++;
        }
        return n;
    }

    private static String entry(Path zip, String name) throws IOException {
        try (ZipFile z = new ZipFile(zip.toFile())) {
            return new String(z.getInputStream(z.getEntry(name)).readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
