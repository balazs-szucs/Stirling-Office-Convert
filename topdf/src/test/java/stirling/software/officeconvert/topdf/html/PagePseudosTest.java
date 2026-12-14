package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/** @page:first/:left/:right size and margin geometry (hf04). Chrome print oracle: probes in
 * subagents/hf04-pagepseudos (p1 first margin, p3 left/right margins, p4 left/right sizes). */
class PagePseudosTest {

    @TempDir
    Path dir;

    private static final String PAGES = "<style>body{margin:0}p{margin:0}</style><p>FirstPageMarker</p>"
            + "<p style=\"break-before:page\">SecondPageMarker</p>"
            + "<p style=\"break-before:page\">ThirdPageMarker</p>";

    private PDDocument convert(String name, String html) throws IOException {
        Path in = Files.writeString(dir.resolve(name), html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        return Loader.loadPDF(out.toFile());
    }

    private static String page(PDDocument doc, int i) throws IOException {
        PDFTextStripper s = new PDFTextStripper();
        s.setStartPage(i);
        s.setEndPage(i);
        return s.getText(doc);
    }

    // x (from left) and yDirAdj (from the top edge: larger is lower on the page) of the first hit on page p.
    // Margins are kept under 114pt here: HtmlDocument.page clamps a margin to half the smaller
    // page side minus 36pt. The document's first paragraph also sits a few points higher than
    // paragraphs starting a later page, hence the ±8 tolerances on first-page comparisons.
    private static float[] position(PDDocument doc, int page, String needle) throws IOException {
        float[] found = {-1, -1};
        PDFTextStripper s = new PDFTextStripper() {
            @Override
            protected void writeString(String text, List<TextPosition> positions) {
                if (found[0] < 0 && text.contains(needle)) {
                    TextPosition p = positions.get(0);
                    found[0] = p.getXDirAdj();
                    found[1] = p.getYDirAdj();
                }
            }
        };
        s.setStartPage(page);
        s.setEndPage(page);
        s.getText(doc);
        return found;
    }

    @Test
    void firstPageMarginDiffersFromTheRest() throws IOException {
        String html = "<style>@page{size:300pt 400pt;margin:36pt} @page :first{margin-top:100pt}</style>" + PAGES;
        try (PDDocument doc = convert("first-margin.html", html)) {
            assertEquals(3, doc.getNumberOfPages());
            float[] first = position(doc, 1, "FirstPageMarker");
            float[] second = position(doc, 2, "SecondPageMarker");
            float[] third = position(doc, 3, "ThirdPageMarker");
            assertTrue(first[0] > 0 && second[0] > 0 && third[0] > 0, first[0] + "," + second[0] + "," + third[0]);
            // a 100pt top margin puts page 1 text 64pt lower than pages 2-3 (larger yDirAdj)
            assertEquals(64f, first[1] - second[1], 8f);
            assertEquals(0f, third[1] - second[1], 4f);
            assertEquals(second[0], third[0], 2f);
        }
    }

    @Test
    void leftAndRightPagesAlternateMargins() throws IOException {
        String html = "<style>@page{size:300pt 400pt;margin:36pt} @page :right{margin-left:100pt}"
                + " @page :left{margin-left:30pt}</style>" + PAGES;
        try (PDDocument doc = convert("leftright-margin.html", html)) {
            assertEquals(3, doc.getNumberOfPages());
            float first = position(doc, 1, "FirstPageMarker")[0];
            float second = position(doc, 2, "SecondPageMarker")[0];
            float third = position(doc, 3, "ThirdPageMarker")[0];
            assertTrue(first > 0 && second > 0 && third > 0, first + "," + second + "," + third);
            assertEquals(70f, first - second, 4f);
            assertEquals(first, third, 3f);
        }
    }

    @Test
    void leftAndRightPagesAlternateSizes() throws IOException {
        String html = "<style>@page{size:300pt 400pt;margin:20pt} @page :right{size:400pt 500pt}"
                + " @page :left{size:200pt 300pt}</style>" + PAGES;
        try (PDDocument doc = convert("leftright-size.html", html)) {
            assertEquals(3, doc.getNumberOfPages());
            assertEquals(400f, doc.getPage(0).getMediaBox().getWidth(), 1.5f);
            assertEquals(500f, doc.getPage(0).getMediaBox().getHeight(), 1.5f);
            assertEquals(200f, doc.getPage(1).getMediaBox().getWidth(), 1.5f);
            assertEquals(300f, doc.getPage(1).getMediaBox().getHeight(), 1.5f);
            assertEquals(400f, doc.getPage(2).getMediaBox().getWidth(), 1.5f);
        }
    }

    @Test
    void firstPageSizeAppliesOnlyToTheFirstPage() throws IOException {
        String html = "<style>@page{size:A4;margin:36pt} @page :first{size:300pt 400pt}</style>" + PAGES;
        try (PDDocument doc = convert("first-size.html", html)) {
            assertEquals(3, doc.getNumberOfPages());
            assertEquals(300f, doc.getPage(0).getMediaBox().getWidth(), 1.5f);
            assertEquals(400f, doc.getPage(0).getMediaBox().getHeight(), 1.5f);
            assertEquals(595.3f, doc.getPage(1).getMediaBox().getWidth(), 1.5f);
            assertEquals(595.3f, doc.getPage(2).getMediaBox().getWidth(), 1.5f);
        }
    }

    @Test
    void firstBeatsRightAndAnImportantDefaultBeatsFirst() throws IOException {
        // :first (0,1,0) outranks :right (0,0,1) on page 1 whatever the order (Chrome probes p5/p8)
        String html = "<style>@page{size:300pt 400pt;margin:36pt} @page :first{margin-top:100pt}"
                + " @page :right{margin-top:50pt} @page :left{margin-top:80pt}</style>" + PAGES;
        try (PDDocument doc = convert("first-vs-right.html", html)) {
            assertEquals(3, doc.getNumberOfPages());
            float first = position(doc, 1, "FirstPageMarker")[1];
            float second = position(doc, 2, "SecondPageMarker")[1];
            float third = position(doc, 3, "ThirdPageMarker")[1];
            assertEquals(20f, first - second, 8f);
            assertEquals(30f, second - third, 4f);
        }
        // !important on the default @page outranks a plain :first (Chrome probe p9)
        String important = "<style>@page{size:300pt 400pt;margin:36pt !important}"
                + " @page :first{margin-top:100pt}</style>" + PAGES;
        try (PDDocument doc = convert("important-default.html", important)) {
            assertEquals(3, doc.getNumberOfPages());
            float first = position(doc, 1, "FirstPageMarker")[1];
            float second = position(doc, 2, "SecondPageMarker")[1];
            assertEquals(0f, Math.abs(first - second), 8f);
        }
    }

    @Test
    void namedFirstAppliesToTheDocumentsFirstPageOnly() throws IOException {
        String html = "<style>@page{size:300pt 400pt;margin:36pt} @page wide{margin:36pt}"
                + " @page wide:first{margin-top:100pt}.w{page:wide}</style>"
                + "<div class=w><p>WideFirstMarker</p>"
                + "<p style=\"break-before:page\">WideSecondMarker</p></div>";
        try (PDDocument doc = convert("named-first.html", html)) {
            assertEquals(2, doc.getNumberOfPages());
            float first = position(doc, 1, "WideFirstMarker")[1];
            float second = position(doc, 2, "WideSecondMarker")[1];
            assertEquals(64f, first - second, 8f);
        }
    }

    @Test
    void firstPageGeometryKeepsFirstPageMarginBoxes() throws IOException {
        String html = "<style>@page{size:300pt 400pt;margin:36pt;@top-center{content:'RunningHead'}}"
                + " @page :first{margin-top:100pt;@top-center{content:'FirstHead'}}</style>" + PAGES;
        try (PDDocument doc = convert("first-geometry-boxes.html", html)) {
            assertEquals(3, doc.getNumberOfPages());
            assertTrue(page(doc, 1).contains("FirstHead"), page(doc, 1));
            assertFalse(page(doc, 1).contains("RunningHead"), page(doc, 1));
            assertTrue(page(doc, 2).contains("RunningHead"), page(doc, 2));
            float first = position(doc, 1, "FirstPageMarker")[1];
            float second = position(doc, 2, "SecondPageMarker")[1];
            // 64pt of margin difference, less what page 2's running head pushes its text down
            assertTrue(first - second > 30f && first - second < 70f, "diff " + (first - second));
        }
    }

    private static String flowing(int count) {
        StringBuilder body = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            body.append("<p>Flow paragraph ").append(i).append(" marker").append(i).append("</p>");
        }
        return body.toString();
    }

    @Test
    void flowingContentAppliesFirstAndNaturalPageGeometry() throws IOException {
        // No explicit breaks: natural overflow must still advance the page index, so page 1
        // alone carries the :first top margin and page 2 falls back to the default margin.
        String html = "<style>body{margin:0}p{margin:0}</style>"
                + "<style>@page{size:300pt 400pt;margin:36pt} @page :first{margin-top:100pt}</style>"
                + flowing(60);
        try (PDDocument doc = convert("first-flow.html", html)) {
            assertTrue(doc.getNumberOfPages() >= 2, doc.getNumberOfPages() + "");
            float first = position(doc, 1, "Flow")[1];
            float second = position(doc, 2, "Flow")[1];
            assertTrue(first > 0 && second > 0, first + "," + second);
            assertEquals(64f, first - second, 8f);
        }
    }

    @Test
    void flowingContentAlternatesLeftAndRightByNaturalPage() throws IOException {
        // Parity in flowing content: page 1 is :right, page 2 :left, page 3 :right again.
        String html = "<style>body{margin:0}p{margin:0}</style>"
                + "<style>@page{size:300pt 400pt;margin:36pt} @page :right{margin-left:100pt}"
                + " @page :left{margin-left:30pt}</style>" + flowing(70);
        try (PDDocument doc = convert("leftright-flow.html", html)) {
            assertTrue(doc.getNumberOfPages() >= 3, doc.getNumberOfPages() + "");
            float first = position(doc, 1, "Flow")[0];
            float second = position(doc, 2, "Flow")[0];
            float third = position(doc, 3, "Flow")[0];
            assertTrue(first > 0 && second > 0 && third > 0, first + "," + second + "," + third);
            assertEquals(70f, first - second, 6f);
            assertEquals(first, third, 6f);
        }
    }
}
