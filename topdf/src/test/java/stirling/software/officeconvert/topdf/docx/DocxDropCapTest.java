package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.testing.Fixtures;

class DocxDropCapTest {

    @TempDir
    Path dir;

    private static String longText(int words) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words; i++) {
            sb.append(i % 7 == 0 ? "alpha " : "word").append(i).append(' ');
        }
        return sb.toString().trim();
    }

    static String dropBody(int lines, String dropCap, String runPr, String letter) {
        return dropBody(lines, dropCap, runPr, letter, 60);
    }

    private static String dropBody(int lines, String dropCap, String runPr, String letter, int words) {
        return "<w:p><w:pPr><w:framePr w:dropCap=\"" + dropCap + "\" w:lines=\"" + lines + "\" w:hSpace=\"180\""
                + " w:wrap=\"around\" w:vAnchor=\"text\" w:hAnchor=\"text\"/></w:pPr><w:r>"
                + (runPr == null ? "" : "<w:rPr>" + runPr + "</w:rPr>") + "<w:t>" + letter + "</w:t></w:r></w:p>"
                + DocxDoc.p("rop cap paragraph " + longText(words));
    }

    private static List<TextPosition> positions(byte[] pdf) throws IOException {
        List<TextPosition> out = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(pdf)) {
            PDFTextStripper s = new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition text) {
                    out.add(text);
                    super.processTextPosition(text);
                }
            };
            s.setSortByPosition(true);
            s.getText(d);
        }
        return out;
    }

    private static List<TextPosition> positions(Path pdf) throws IOException {
        return positions(Files.readAllBytes(pdf));
    }

    private static TextPosition dropLetter(List<TextPosition> pos) {
        for (TextPosition p : pos) {
            if (p.getUnicode().equals("D") && p.getFontSizeInPt() > 15) {
                return p;
            }
        }
        throw new AssertionError("no enlarged D in " + pos.size() + " glyphs");
    }

    // First body glyph x per baseline, in reading order; body text is the small size
    private static List<float[]> lineStarts(List<TextPosition> pos) {
        TreeMap<Integer, Float> byBaseline = new TreeMap<>();
        for (TextPosition p : pos) {
            if (p.getFontSizeInPt() > 15 || p.getUnicode().isBlank()) {
                continue;
            }
            int key = Math.round(p.getYDirAdj() * 2);
            byBaseline.merge(key, p.getXDirAdj(), Math::min);
        }
        List<float[]> out = new ArrayList<>();
        byBaseline.forEach((y, x) -> out.add(new float[] {y / 2f, x}));
        return out;
    }

    private void assertDrop(DocxDoc.Rendered r, int lines) throws IOException {
        List<TextPosition> pos = positions(r.pdf());
        TextPosition d = dropLetter(pos);
        List<float[]> starts = lineStarts(pos);
        assertTrue(starts.size() > lines + 1, "lines: " + starts.size());
        assertTrue(d.getFontSizeInPt() >= lines * 10f - 4,
                "drop letter not enlarged for lines=" + lines + ": " + d.getFontSizeInPt());
        float indent = d.getXDirAdj() + d.getWidthDirAdj() + 4;
        for (int i = 0; i < lines; i++) {
            assertTrue(starts.get(i)[1] >= indent,
                    "line " + (i + 1) + " not indented past drop cap: x=" + starts.get(i)[1] + " indent=" + indent);
        }
        float margin = starts.get(lines)[1];
        assertTrue(Math.abs(margin - d.getXDirAdj()) < 2,
                "line " + (lines + 1) + " should run full width: x=" + margin + " dropX=" + d.getXDirAdj());
        float spannedBaseline = starts.get(lines - 1)[0];
        assertTrue(Math.abs(d.getYDirAdj() - spannedBaseline) < 6,
                "drop baseline " + d.getYDirAdj() + " vs spanned line baseline " + spannedBaseline);
        assertTrue(r.text().contains("rop cap paragraph"), r.text());
        assertEquals(1, r.pages());
    }

    @Test
    void normalSizeDropCapSpansItsLines() throws IOException {
        DocxDoc.Rendered r = DocxDoc.render(dir, "dropcap3", new DocxDoc().body(dropBody(3, "drop", null, "D")).bytes());
        assertDrop(r, 3);
    }

    @Test
    void dropCapSpanFollowsLinesAttribute() throws IOException {
        DocxDoc.Rendered r = DocxDoc.render(dir, "dropcap2", new DocxDoc().body(dropBody(2, "drop", null, "D")).bytes());
        assertDrop(r, 2);
        DocxDoc.Rendered five = DocxDoc.render(dir, "dropcap5",
                new DocxDoc().body(dropBody(5, "drop", null, "D", 140)).bytes());
        assertDrop(five, 5);
    }

    @Test
    void marginDropCapSitsInMarginEnlarged() throws IOException {
        DocxDoc.Rendered r = DocxDoc.render(dir, "dropcapmargin",
                new DocxDoc().body(dropBody(3, "margin", null, "D")).bytes());
        List<float[]> starts = lineStarts(positions(r.pdf()));
        TextPosition d = dropLetter(positions(r.pdf()));
        assertTrue(d.getFontSizeInPt() >= 24, "margin cap not enlarged: " + d.getFontSizeInPt());
        assertTrue(d.getXDirAdj() + d.getWidthDirAdj() < starts.get(0)[1] - 4,
                "margin cap should end before the body starts: cap right="
                        + (d.getXDirAdj() + d.getWidthDirAdj()) + " body x=" + starts.get(0)[1]);
        assertTrue(Math.abs(d.getYDirAdj() - starts.get(2)[0]) < 6,
                "margin cap baseline " + d.getYDirAdj() + " vs line 3 " + starts.get(2)[0]);
    }

    @Test
    void singleParagraphDropCapIsSplitAtFirstLetter() throws IOException {
        String body = "<w:p><w:pPr><w:framePr w:dropCap=\"drop\" w:lines=\"3\" w:hSpace=\"180\""
                + " w:wrap=\"around\" w:vAnchor=\"text\" w:hAnchor=\"text\"/></w:pPr>"
                + "<w:r><w:t>D</w:t></w:r><w:r><w:t>rop cap paragraph " + longText(60) + "</w:t></w:r></w:p>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "dropcapsingle", new DocxDoc().body(body).bytes());
        assertDrop(r, 3);
    }

    @Test
    void presizedDropCapKeepsItsSize() throws IOException {
        String body = "<w:p><w:pPr><w:spacing w:line=\"720\" w:lineRule=\"exact\"/>"
                + "<w:framePr w:dropCap=\"drop\" w:lines=\"3\" w:hSpace=\"180\" w:wrap=\"around\""
                + " w:vAnchor=\"text\" w:hAnchor=\"text\"/></w:pPr>"
                + "<w:r><w:rPr><w:sz w:val=\"96\"/></w:rPr><w:t>D</w:t></w:r></w:p>"
                + DocxDoc.p("rop cap paragraph " + longText(60));
        DocxDoc.Rendered r = DocxDoc.render(dir, "dropcapbig", new DocxDoc().body(body).bytes());
        List<TextPosition> pos = positions(r.pdf());
        TextPosition d = dropLetter(pos);
        assertEquals(48, d.getFontSizeInPt(), 0.6);
        List<float[]> starts = lineStarts(pos);
        assertTrue(starts.get(0)[1] >= d.getXDirAdj() + d.getWidthDirAdj() + 4,
                "first line not indented past presized cap: x=" + starts.get(0)[1]);
        assertTrue(r.text().contains("rop cap paragraph"), r.text());
    }

    @Test
    void synthTrioInputConvertsWithDropCapGeometry() throws IOException {
        byte[] input;
        try (InputStream in = getClass().getResourceAsStream("/synth/dropcaps/input.docx")) {
            if (in == null) {
                throw new AssertionError("missing synth/dropcaps/input.docx");
            }
            input = in.readAllBytes();
        }
        Path inPath = Fixtures.write(dir, "trio-in.docx", input);
        Path outPath = dir.resolve("trio-out.pdf");
        OfficeToPdf.convert(inPath, outPath, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertDrop(new DocxDoc.Rendered(outPath, null), 3);
    }

    @Test
    void synthTrioOutputPdfShowsDropCap() throws IOException {
        byte[] pdf;
        try (InputStream in = getClass().getResourceAsStream("/synth/dropcaps/output.pdf")) {
            if (in == null) {
                throw new AssertionError("missing synth/dropcaps/output.pdf");
            }
            pdf = in.readAllBytes();
        }
        List<TextPosition> pos = positions(pdf);
        TextPosition d = dropLetter(pos);
        assertTrue(d.getFontSizeInPt() >= 24, "trio output drop not enlarged: " + d.getFontSizeInPt());
        List<float[]> starts = lineStarts(pos);
        assertTrue(starts.size() > 4, "trio output lines: " + starts.size());
        assertTrue(starts.get(2)[1] >= d.getXDirAdj() + d.getWidthDirAdj() + 4,
                "trio line 3 not indented: x=" + starts.get(2)[1]);
        assertTrue(Math.abs(starts.get(3)[1] - d.getXDirAdj()) < 2,
                "trio line 4 should run full width: x=" + starts.get(3)[1]);
    }
}
