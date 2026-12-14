package stirling.software.officeconvert.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.extract.PageGraphics.ImageDraw;

/**
 * Output-identical regression cover for the flat, reused scan-grid buffers: the same solid blocks must be found on white, light-gray, gradient and
 * saturated-ink scans (at letter and large-page scale), word masking must still clear ink, and a workspace reused across pages must not leak one
 * page's ink into the next.
 */
class ScanRegionsAllocTest {

    private static final FontInfo FONT = new FontInfo("Arial", false, false, false, false, false, "ArialMT", false);
    private static final float PAGE_W = 612;
    private static final float PAGE_H = 792;

    @TempDir Path dir;

    @Test
    void aSolidBlockOnWhitePaperIsFound() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            ImageDraw scan = scan(doc, canvas(1224, 1584, Color.WHITE, null, Color.BLACK, 100, 80, 400, 200));
            List<Box> boxes = ScanRegions.find(scan, List.of(), PAGE_W, PAGE_H, new ScanRegions.Workspace());
            assertBlock(boxes, 100, 80, 400, 200);
        }
    }

    @Test
    void lightPapersAndColouredInkGiveTheSameBlock() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            assertBlock(ScanRegions.find(scan(doc, canvas(1224, 1584, new Color(200, 200, 200), null, Color.BLACK, 100, 80, 400, 200)),
                    List.of(), PAGE_W, PAGE_H, new ScanRegions.Workspace()), 100, 80, 400, 200);
            assertBlock(ScanRegions.find(scan(doc, canvas(1224, 1584, null, new int[] {200, 255}, Color.BLACK, 100, 80, 400, 200)),
                    List.of(), PAGE_W, PAGE_H, new ScanRegions.Workspace()), 100, 80, 400, 200);
            assertBlock(ScanRegions.find(scan(doc, canvas(1224, 1584, Color.WHITE, null, new Color(180, 30, 30), 100, 80, 400, 200)),
                    List.of(), PAGE_W, PAGE_H, new ScanRegions.Workspace()), 100, 80, 400, 200);
            assertBlock(ScanRegions.find(
                    scan(doc, canvas(1224, 1584, Color.WHITE, null, new Color(255, 230, 120), 100, 80, 400, 200)), List.of(), PAGE_W,
                    PAGE_H, new ScanRegions.Workspace()), 100, 80, 400, 200);
        }
    }

    @Test
    void aBigPageScanIsFoundAtPageScale() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            ImageDraw scan = scan(doc, canvas(2550, 3300, Color.WHITE, null, Color.BLACK, 100, 80, 400, 200));
            List<Box> boxes = ScanRegions.find(scan, List.of(), PAGE_W, PAGE_H, new ScanRegions.Workspace());
            assertBlock(boxes, 100, 80, 400, 200);
        }
    }

    @Test
    void wordsOverInkAreMaskedOut() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            ImageDraw scan = scan(doc, canvas(1224, 1584, Color.WHITE, null, Color.BLACK, 100, 80, 400, 200));
            List<Line> lines = new ArrayList<>();
            for (float baseline = 92; baseline <= 200; baseline += 12) {
                Word word = new Word(List.of(new Glyph("x", 100, 300, baseline, 11, 8.25f, 2.75f, FONT, 0, 0, 3, false, false)));
                lines.add(new Line(List.of(word), new byte[1]));
            }
            List<Box> boxes = ScanRegions.find(scan, lines, PAGE_W, PAGE_H, new ScanRegions.Workspace());
            assertTrue(boxes.isEmpty(), boxes.toString());
        }
    }

    @Test
    void aReusedWorkspaceDoesNotLeakInkAcrossPages() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            ScanRegions.Workspace ws = new ScanRegions.Workspace();
            ImageDraw first = scan(doc, canvas(1224, 1584, Color.WHITE, null, Color.BLACK, 100, 80, 400, 200));
            assertBlock(ScanRegions.find(first, List.of(), PAGE_W, PAGE_H, ws), 100, 80, 400, 200);
            ImageDraw blank = scan(doc, canvas(1224, 1584, Color.WHITE, null, null, 0, 0, 0, 0));
            assertTrue(ScanRegions.find(blank, List.of(), PAGE_W, PAGE_H, ws).isEmpty());
            ImageDraw elsewhere = scan(doc, canvas(1584, 1224, Color.WHITE, null, Color.BLACK, 450, 300, 700, 450));
            List<Box> boxes = ScanRegions.find(elsewhere, List.of(), 792, 612, ws);
            assertBlock(boxes, 450, 300, 700, 450);
            assertFalse(boxes.toString().contains("x=100"), boxes.toString());
        }
    }

    @Test
    void trioFixtureKeepsItsHiddenText() throws Exception {
        String expected;
        Path pdf;
        try (InputStream in = getClass().getResourceAsStream("/synth/scanregions-alloc/output.txt")) {
            assertTrue(in != null, "missing trio output.txt");
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/scanregions-alloc/input.pdf")) {
            assertTrue(in != null, "missing trio input.pdf");
            pdf = dir.resolve("trio.pdf");
            java.nio.file.Files.copy(in, pdf);
        }
        Path docx = dir.resolve("trio.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        String text;
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            String xml = new String(zip.getInputStream(zip.getEntry("word/document.xml")).readAllBytes(), StandardCharsets.UTF_8);
            StringBuilder sb = new StringBuilder();
            java.util.regex.Matcher wt = java.util.regex.Pattern.compile("<w:t[^>]*>([^<]*)</w:t>").matcher(xml);
            while (wt.find()) {
                sb.append(wt.group(1));
            }
            text = sb.toString();
        }
        assertEquals(expected, text.strip());
    }

    private static void assertBlock(List<Box> boxes, float x, float top, float right, float bottom) {
        assertFalse(boxes.isEmpty(), "no box found");
        Box b = boxes.getFirst();
        assertTrue(Math.abs(b.x() - x) <= 12 && Math.abs(b.top() - top) <= 12 && Math.abs(b.right() - right) <= 12
                && Math.abs(b.bottom() - bottom) <= 12, "box=" + b + ", boxes=" + boxes);
    }

    private static ImageDraw scan(PDDocument doc, BufferedImage img) throws Exception {
        PDImageXObject image = LosslessFactory.createFromImage(doc, img);
        float w = img.getWidth() >= img.getHeight() ? 792 : PAGE_W;
        float h = img.getWidth() >= img.getHeight() ? 612 : PAGE_H;
        if (img.getWidth() == 2550) {
            w = PAGE_W;
            h = PAGE_H;
        }
        return new ImageDraw(0, 0, w, h, 0, 0, w, h, image, null, 0, false, false, false, -1, 1f);
    }

    private static BufferedImage canvas(int pxW, int pxH, Color paper, int[] gradient, Color ink, float x, float top, float right,
            float bottom) {
        BufferedImage img = new BufferedImage(pxW, pxH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        if (gradient != null) {
            for (int px = 0; px < pxW; px++) {
                int lum = gradient[0] + (gradient[1] - gradient[0]) * px / pxW;
                g.setColor(new Color(lum, lum, lum));
                g.fillRect(px, 0, 1, pxH);
            }
        } else {
            g.setColor(paper);
            g.fillRect(0, 0, pxW, pxH);
        }
        if (ink != null) {
            float pageW = pxW >= pxH ? 792 : PAGE_W;
            float pageH = pxW >= pxH ? 612 : PAGE_H;
            g.setColor(ink);
            g.fillRect(Math.round(x * pxW / pageW), Math.round(top * pxH / pageH), Math.round((right - x) * pxW / pageW),
                    Math.round((bottom - top) * pxH / pageH));
        }
        g.dispose();
        return img;
    }
}
