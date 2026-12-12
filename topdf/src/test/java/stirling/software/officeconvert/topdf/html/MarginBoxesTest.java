package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.topdf.OfficeToPdf;

class MarginBoxesTest {

    @TempDir
    Path dir;

    private PDDocument convert(String html) throws IOException {
        Path in = Files.writeString(dir.resolve("page.html"), html, StandardCharsets.UTF_8);
        Path out = dir.resolve("page.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        return Loader.loadPDF(out.toFile());
    }

    private static String body(int paragraphs) {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= paragraphs; i++) {
            sb.append("<p>Body paragraph ").append(i).append(" with enough words to fill part of a line.</p>");
        }
        return sb.toString();
    }

    @Test
    void runningHeaderAndPageCounterOnEveryPage() throws IOException {
        String html = "<html><head><style>@page { margin: 72pt; "
                + "@top-left { content: \"Northwind\" } @top-right { content: \"Report 7\" } "
                + "@bottom-center { content: \"Page \" counter(page) \" of \" counter(pages); font-size: 8pt } }"
                + "</style></head><body>" + body(150) + "</body></html>";
        try (PDDocument doc = convert(html)) {
            int pages = doc.getNumberOfPages();
            assertTrue(pages >= 3, "pages " + pages);
            for (int i = 1; i <= pages; i++) {
                PDFTextStripper s = new PDFTextStripper();
                s.setStartPage(i);
                s.setEndPage(i);
                String text = s.getText(doc);
                assertTrue(text.contains("Northwind"), text);
                assertTrue(text.contains("Report 7"), text);
                assertTrue(text.contains("Page " + i + " of " + pages), text);
            }
            float[] footer = position(doc, "Page 1");
            assertTrue(footer[1] > doc.getPage(0).getMediaBox().getHeight() - 72, "footer y " + footer[1]);
            assertEquals(8f, footer[2], 0.5f);
            float[] header = position(doc, "Northwind");
            assertTrue(header[1] < 72, "header y " + header[1]);
        }
    }

    @Test
    void absoluteBoxContinuationKeepsRunningHeadersAndCorrectPageTotals() throws IOException {
        String html = "<style>@page { size:300pt 400pt; margin:30pt; "
                + "@top-center { content:'Running'; font-size:8pt } "
                + "@bottom-center { content:'Page ' counter(page) ' of ' counter(pages); font-size:8pt } }"
                + "p{margin:0;font-size:12pt}</style><div style='position:absolute;left:0;top:0;width:200pt'>"
                + "<p>AbsoluteLine</p>".repeat(80) + "</div>";
        try (PDDocument doc = convert(html)) {
            int pages = doc.getNumberOfPages();
            assertTrue(pages > 1);
            for (int i = 1; i <= pages; i++) {
                String text = page(doc, i);
                assertTrue(text.contains("Running"), text);
                assertTrue(text.contains("Page " + i + " of " + pages), text);
            }
            assertEquals(80, new PDFTextStripper().getText(doc).split("AbsoluteLine", -1).length - 1);
        }
    }

    @Test
    void namedPagesDoNotLeakBoxesAndFirstPageBoxesStayOnTheFirstPage() throws IOException {
        String html = "<html><head><style>@page :first { @top-center { content: \"First only\" } } "
                + "@page wide { @top-center { content: \"Wide only\" } }</style></head><body>" + body(150)
                + "</body></html>";
        try (PDDocument doc = convert(html)) {
            assertTrue(doc.getNumberOfPages() >= 2);
            assertTrue(page(doc, 1).contains("First only"), page(doc, 1));
            assertFalse(page(doc, 2).contains("First only"), page(doc, 2));
            assertFalse(new PDFTextStripper().getText(doc).contains("Wide only"));
        }
    }

    @Test
    void leftAndRightPagesGetTheirOwnBoxes() throws IOException {
        String html = "<html><head><style>@page { margin: 72pt; @bottom-center { content: counter(page) } } "
                + "@page :left { @top-left { content: \"Even side\" } } @page :right { @top-right { content: "
                + "\"Odd side\" } }</style></head><body>" + body(260) + "</body></html>";
        try (PDDocument doc = convert(html)) {
            assertTrue(doc.getNumberOfPages() >= 3);
            for (int i = 1; i <= 3; i++) {
                String text = page(doc, i);
                assertEquals(i % 2 == 1, text.contains("Odd side"), text);
                assertEquals(i % 2 == 0, text.contains("Even side"), text);
                String number = Integer.toString(i);
                assertTrue(text.lines().anyMatch(line -> line.strip().equals(number)), text);
            }
        }
    }

    @Test
    void aFirstPageThatClearsItsBoxesHasNoHeaderOrFooter() throws IOException {
        String html = "<html><head><style>@page { margin: 72pt; @top-center { content: \"Running head\" } "
                + "@bottom-right { content: \"Page \" counter(page) } } "
                + "@page :first { @top-center { content: none } @bottom-right { content: none } }</style></head><body>"
                + body(150) + "</body></html>";
        try (PDDocument doc = convert(html)) {
            assertTrue(doc.getNumberOfPages() >= 2);
            for (int i = 1; i <= 2; i++) {
                PDFTextStripper s = new PDFTextStripper();
                s.setStartPage(i);
                s.setEndPage(i);
                String text = s.getText(doc);
                assertEquals(i > 1, text.contains("Running head"), text);
                assertEquals(i > 1, text.contains("Page " + i), text);
            }
        }
    }

    @Test
    void cornerAndSideBoxesAppearOnEveryPageAtTheirEdges() throws IOException {
        String html = "<html><head><style>@page { size: 500pt 600pt; margin: 90pt; "
                + "@top-left-corner { content: \"CornerTL\"; font-size: 8pt } "
                + "@top-right-corner { content: \"CornerTR\"; font-size: 8pt } "
                + "@bottom-left-corner { content: \"CornerBL\"; font-size: 8pt } "
                + "@bottom-right-corner { content: \"CornerBR\"; font-size: 8pt } "
                + "@left-top { content: \"SideLT\"; font-size: 8pt } "
                + "@left-middle { content: \"SideLM\"; font-size: 8pt } "
                + "@left-bottom { content: \"SideLB\"; font-size: 8pt } "
                + "@right-top { content: \"SideRT\"; font-size: 8pt } "
                + "@right-middle { content: \"SideRM\"; font-size: 8pt } "
                + "@right-bottom { content: \"SideRB\"; font-size: 8pt } "
                + "@top-center { content: \"TopCentre\"; font-size: 8pt } }"
                + "p{margin:0}</style></head><body>" + body(80) + "</body></html>";
        try (PDDocument doc = convert(html)) {
            int pages = doc.getNumberOfPages();
            assertTrue(pages >= 2, "pages " + pages);
            String[] tokens = {"CornerTL", "CornerTR", "CornerBL", "CornerBR", "SideLT", "SideLM", "SideLB",
                    "SideRT", "SideRM", "SideRB", "TopCentre"};
            for (int i = 1; i <= pages; i++) {
                String text = page(doc, i);
                for (String token : tokens) {
                    assertTrue(text.contains(token), token + " on page " + i + ": " + text);
                }
            }
            float[] tl = position(doc, "CornerTL");
            assertTrue(tl[0] >= 0 && tl[0] < 90 && tl[1] < 90, "TL corner " + java.util.Arrays.toString(tl));
            float[] tr = position(doc, "CornerTR");
            assertTrue(tr[0] > 400 && tr[1] < 90, "TR corner " + java.util.Arrays.toString(tr));
            float[] bl = position(doc, "CornerBL");
            assertTrue(bl[0] >= 0 && bl[0] < 90 && bl[1] > 510, "BL corner " + java.util.Arrays.toString(bl));
            float[] br = position(doc, "CornerBR");
            assertTrue(br[0] > 400 && br[1] > 510, "BR corner " + java.util.Arrays.toString(br));
            float[] lt = position(doc, "SideLT");
            assertTrue(lt[0] >= 0 && lt[0] < 90 && lt[1] > 80 && lt[1] < 190,
                    "LT side " + java.util.Arrays.toString(lt));
            float[] lm = position(doc, "SideLM");
            assertTrue(lm[0] >= 0 && lm[0] < 90 && lm[1] > 240 && lm[1] < 360,
                    "LM side " + java.util.Arrays.toString(lm));
            float[] lb = position(doc, "SideLB");
            assertTrue(lb[0] >= 0 && lb[0] < 90 && lb[1] > 440, "LB side " + java.util.Arrays.toString(lb));
            float[] rt = position(doc, "SideRT");
            assertTrue(rt[0] > 400 && rt[1] > 80 && rt[1] < 190, "RT side " + java.util.Arrays.toString(rt));
            float[] rm = position(doc, "SideRM");
            assertTrue(rm[0] > 400 && rm[1] > 240 && rm[1] < 360, "RM side " + java.util.Arrays.toString(rm));
            float[] rb = position(doc, "SideRB");
            assertTrue(rb[0] > 400 && rb[1] > 440, "RB side " + java.util.Arrays.toString(rb));
        }
    }

    @Test
    void cornerCounterAndFirstPageSideBoxesFollowThePage() throws IOException {
        String html = "<html><head><style>@page { size: 500pt 600pt; margin: 90pt; "
                + "@top-left-corner { content: \"Pg \" counter(page); font-size: 8pt } "
                + "@bottom-right-corner { content: \"EveryCorner\"; font-size: 8pt } "
                + "@left-middle { content: \"EverySide\"; font-size: 8pt } } "
                + "@page :first { @bottom-right-corner { content: \"FirstCorner\"; font-size: 8pt } "
                + "@left-middle { content: \"FirstSide\"; font-size: 8pt } } "
                + "p{margin:0}</style></head><body>" + body(80) + "</body></html>";
        try (PDDocument doc = convert(html)) {
            assertTrue(doc.getNumberOfPages() >= 2);
            String first = page(doc, 1);
            assertTrue(first.contains("Pg 1"), first);
            assertTrue(first.contains("FirstCorner"), first);
            assertTrue(first.contains("FirstSide"), first);
            assertFalse(first.contains("EveryCorner"), first);
            assertFalse(first.contains("EverySide"), first);
            String second = page(doc, 2);
            assertTrue(second.contains("Pg 2"), second);
            assertTrue(second.contains("EveryCorner"), second);
            assertTrue(second.contains("EverySide"), second);
            assertFalse(second.contains("FirstCorner"), second);
            assertFalse(second.contains("FirstSide"), second);
        }
    }

    private static String page(PDDocument doc, int i) throws IOException {
        PDFTextStripper s = new PDFTextStripper();
        s.setStartPage(i);
        s.setEndPage(i);
        return s.getText(doc);
    }

    @Test
    void runningStringsFollowTheChapterOnEachPage() throws IOException {
        String html = "<html><head><style>@page { margin: 72pt; @top-left { content: \"Head: \" string(chapter) } "
                + "@top-right { content: \"Last: \" string(chapter, last) } } h2 { string-set: chapter content(); "
                + "page-break-before: always } .short { string-set: chapter \"Gamma \" attr(data-n) }</style></head>"
                + "<body><p>Intro</p><h2>Alpha</h2>" + body(3) + "<h2>Beta</h2>" + body(120)
                + "<h2 class=short data-n=3>ignored text</h2>" + body(2) + "</body></html>";
        try (PDDocument doc = convert(html)) {
            int pages = doc.getNumberOfPages();
            assertTrue(pages >= 5, "pages " + pages);
            assertFalse(page(doc, 1).contains("Alpha"), page(doc, 1));
            assertTrue(page(doc, 2).contains("Head: Alpha"), page(doc, 2));
            assertTrue(page(doc, 3).contains("Head: Beta"), page(doc, 3));
            assertTrue(page(doc, 4).contains("Head: Beta"), page(doc, 4));
            assertTrue(page(doc, pages).contains("Head: Gamma 3"), page(doc, pages));
            assertTrue(page(doc, pages).contains("Last: Gamma 3"), page(doc, pages));
        }
    }

    @Test
    @Timeout(120)
    void manyRunningStringNamesAcrossManyPagesStayBounded() throws IOException {
        StringBuilder sb = new StringBuilder("<html><head><style>@page { size: 200pt 200pt; margin: 40pt; "
                + "@top-left { content: string(n0) } @top-right { content: string(n1, last) } }</style></head><body>");
        for (int i = 0; i < 3000; i++) {
            sb.append("<p style=\"string-set:n").append(i).append(" 'v").append(i)
                    .append("';break-before:page\">x</p>");
        }
        sb.append("</body></html>");
        try (PDDocument doc = convert(sb.toString())) {
            int pages = doc.getNumberOfPages();
            assertTrue(pages >= 3000, "pages " + pages);
            assertTrue(page(doc, 1).contains("v0"), page(doc, 1));
            assertTrue(page(doc, pages).contains("v0"), page(doc, pages));
            assertTrue(page(doc, pages).contains("v1"), page(doc, pages));
            assertFalse(page(doc, 1).contains("v1"), page(doc, 1));
        }
    }

    @Test
    void laterRulesAndImportantCascadeIntoTheSameBox() throws IOException {
        String html = "<html><head><style>@page { margin: 72pt; @top-left { content: \"Left head\" } "
                + "@top-right { content: \"Kept\" !important } } "
                + "@page { @top-left { font-size: 8pt } @top-right { content: \"Lost\" } }"
                + "</style></head><body>" + body(2) + "</body></html>";
        try (PDDocument doc = convert(html)) {
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("Left head"), text);
            assertTrue(text.contains("Kept"), text);
            assertFalse(text.contains("Lost"), text);
            assertEquals(8f, position(doc, "Left head")[2], 0.5f);
        }
    }

    @Test
    void semicolonInsideContentStringStaysInTheHeader() throws IOException {
        String html = "<html><head><style>@page { @top-center { content: \"Draft; internal\"; color: gray } }"
                + "</style></head><body>" + body(2) + "</body></html>";
        try (PDDocument doc = convert(html)) {
            assertTrue(new PDFTextStripper().getText(doc).contains("Draft; internal"));
        }
    }

    @Test
    void pageWithoutBoxesHasNoHeaderOrFooter() throws IOException {
        try (PDDocument doc = convert("<html><body>" + body(2) + "</body></html>")) {
            String text = new PDFTextStripper().getText(doc).strip();
            assertTrue(text.startsWith("Body paragraph 1"), text);
            assertTrue(text.endsWith("part of a line."), text);
        }
    }

    @Test
    void contentReadsStringsAndCounters() {
        List<Inline> in = MarginBoxes.content("\"Page \\\"\" counter(page) ' of ' counter(pages, decimal) attr(x)", null);
        assertEquals(4, in.size());
        assertEquals("Page \"", ((Inline.Text) in.get(0)).text());
        assertFalse(assertInstanceOf(Inline.PageNumber.class, in.get(1)).total());
        assertEquals(" of ", ((Inline.Text) in.get(2)).text());
        assertTrue(assertInstanceOf(Inline.PageNumber.class, in.get(3)).total());
        assertTrue(MarginBoxes.content("none", null).isEmpty());
        assertEquals("Report \u2014 Draft", ((Inline.Text) MarginBoxes.content("\"Report \\2014  Draft\"", null).get(0)).text());
        assertEquals("a b\u00a0c", ((Inline.Text) MarginBoxes.content("'a\\A b\\a0 c'", null).get(0)).text());
    }

    private static float[] position(PDDocument doc, String needle) throws IOException {
        float[] found = {-1, -1, -1};
        PDFTextStripper s = new PDFTextStripper() {
            @Override
            protected void writeString(String text, List<TextPosition> positions) {
                int at = text.indexOf(needle);
                if (found[0] < 0 && at >= 0 && at < positions.size()) {
                    TextPosition p = positions.get(at);
                    found[0] = p.getXDirAdj();
                    found[1] = p.getYDirAdj();
                    found[2] = p.getFontSizeInPt();
                }
            }
        };
        s.setStartPage(1);
        s.setEndPage(1);
        s.getText(doc);
        return found;
    }
}
