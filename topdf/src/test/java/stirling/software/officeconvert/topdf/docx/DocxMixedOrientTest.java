package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.testing.Fixtures;

/**
 * Mixed portrait/landscape DOCX sections: each section carries its own page size and margins, and
 * every PDF page must use the size and margins of the section its content belongs to.
 *
 * <p>Word writes a landscape section with the long edge as {@code w:pgSz/@w} (plus
 * {@code w:orient="landscape"}); the {@code @w}/{@code @h} attributes are the displayed page size
 * and win over a contradictory {@code orient} (Word and LibreOffice both render portrait dims
 * with {@code orient="landscape"} as portrait).
 */
class DocxMixedOrientTest {

    @TempDir
    Path dir;

    // A4 portrait, margins top/right/bottom/left = 1440/1080/1440/1800 twips (72/54/72/90 pt)
    private static final String A4_PORTRAIT = "<w:pgSz w:w=\"11906\" w:h=\"16838\"/>"
            + "<w:pgMar w:top=\"1440\" w:right=\"1080\" w:bottom=\"1440\" w:left=\"1800\""
            + " w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/>";

    // A4 landscape (Word canonical: dims already swapped), margins 720/1440/720/720 twips (36/72 pt)
    private static final String A4_LANDSCAPE = "<w:pgSz w:w=\"16838\" w:h=\"11906\" w:orient=\"landscape\"/>"
            + "<w:pgMar w:top=\"720\" w:right=\"1440\" w:bottom=\"720\" w:left=\"720\""
            + " w:header=\"360\" w:footer=\"360\" w:gutter=\"0\"/>";

    // Letter portrait, margins 2160/1440/720/2880 twips (108/72/36/144 pt)
    private static final String LETTER = "<w:pgSz w:w=\"12240\" w:h=\"15840\"/>"
            + "<w:pgMar w:top=\"2160\" w:right=\"1440\" w:bottom=\"720\" w:left=\"2880\""
            + " w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/>";

    private static String sect(String pgSzAndMar, String type) {
        return "<w:sectPr>" + (type == null ? "" : "<w:type w:val=\"" + type + "\"/>") + pgSzAndMar
                + "</w:sectPr>";
    }

    private static String paraSect(String text, String sectPr) {
        return "<w:p><w:pPr>" + sectPr + "</w:pPr><w:r><w:t>" + text + "</w:t></w:r></w:p>";
    }

    private static void assertBox(DocxDoc.Rendered r, int page, float w, float h) throws IOException {
        try (PDDocument d = r.open()) {
            PDRectangle media = d.getPage(page - 1).getMediaBox();
            PDRectangle crop = d.getPage(page - 1).getCropBox();
            assertEquals(w, media.getWidth(), 0.6f, "page " + page + " media width");
            assertEquals(h, media.getHeight(), 0.6f, "page " + page + " media height");
            assertEquals(w, crop.getWidth(), 0.6f, "page " + page + " crop width");
            assertEquals(h, crop.getHeight(), 0.6f, "page " + page + " crop height");
            assertEquals(0, d.getPage(page - 1).getRotation(), "page " + page + " rotation");
        }
    }

    private static void assertMargins(DocxDoc.Rendered r, String token, int page, float left, float top)
            throws IOException {
        DocxDoc.Word word = r.word(token);
        assertEquals(page, word.page(), token + " page");
        assertEquals(left, word.x(), 0.6f, token + " left margin");
        assertTrue(word.y() >= top && word.y() < top + 16,
                token + " top at " + word.y() + " for margin " + top);
    }

    private static void assertThreeSections(DocxDoc.Rendered r) throws IOException {
        assertEquals(3, r.pages());
        assertBox(r, 1, 595.3f, 841.9f);
        assertBox(r, 2, 841.9f, 595.3f);
        assertBox(r, 3, 612f, 792f);
        assertMargins(r, "SecOneAlpha", 1, 90f, 72f);
        assertMargins(r, "SecTwoBeta", 2, 36f, 36f);
        assertMargins(r, "SecThreeGamma", 3, 144f, 108f);
    }

    @Test
    void eachSectionKeepsItsOwnPageBoxAndMargins() throws IOException {
        String body = paraSect("SecOneAlpha", sect(A4_PORTRAIT, "nextPage"))
                + paraSect("SecTwoBeta", sect(A4_LANDSCAPE, "nextPage")) + DocxDoc.p("SecThreeGamma");
        DocxDoc.Rendered r = DocxDoc.render(dir, "mixed-orient",
                new DocxDoc().body(body).section(sect(LETTER, "nextPage")).bytes());
        assertThreeSections(r);
    }

    @Test
    void aLandscapeSectionFlowingOverTwoPagesStaysLandscape() throws IOException {
        StringBuilder land = new StringBuilder();
        for (int i = 0; i < 60; i++) {
            land.append(DocxDoc.p("LandLine" + i
                    + " aaaaaaaaaaaaaaaaaaaaaaaa bbbbbbbbbbbbbbbbbbbbbbbb cccccccccccccccccccccccc"
                    + " dddddddddddddddddddd"));
        }
        String body = paraSect("SecOneAlpha", sect(A4_PORTRAIT, "nextPage")) + DocxDoc.p("SecTwoBeta") + land
                + paraSect("LandTail", sect(A4_LANDSCAPE, "nextPage")) + DocxDoc.p("SecThreeGamma");
        DocxDoc.Rendered r = DocxDoc.render(dir, "mixed-orient-flow",
                new DocxDoc().body(body).section(sect(LETTER, "nextPage")).bytes());
        assertEquals(4, r.pages());
        assertBox(r, 1, 595.3f, 841.9f);
        assertBox(r, 2, 841.9f, 595.3f);
        assertBox(r, 3, 841.9f, 595.3f);
        assertBox(r, 4, 612f, 792f);
        assertMargins(r, "SecTwoBeta", 2, 36f, 36f);
        for (String token : new String[] {"LandLine59", "LandTail"}) {
            DocxDoc.Word word = r.word(token);
            assertEquals(3, word.page(), token + " page");
            assertEquals(36f, word.x(), 0.6f, token + " left margin");
            assertTrue(word.y() >= 36f, token + " below the top margin at " + word.y());
        }
        assertMargins(r, "SecThreeGamma", 4, 144f, 108f);
    }

    @Test
    void aContinuousBreakIntoAnotherPageSizeStillStartsANewPage() throws IOException {
        String body = paraSect("SecOneAlpha", sect(A4_PORTRAIT, "nextPage"))
                + paraSect("SecTwoBeta", sect(A4_LANDSCAPE, "continuous")) + DocxDoc.p("SecThreeGamma");
        DocxDoc.Rendered r = DocxDoc.render(dir, "mixed-orient-continuous",
                new DocxDoc().body(body).section(sect(LETTER, "nextPage")).bytes());
        assertThreeSections(r);
    }

    @Test
    void theSizeAttributesWinOverAContradictoryOrient() throws IOException {
        String unswapped = "<w:pgSz w:w=\"11906\" w:h=\"16838\" w:orient=\"landscape\"/>"
                + "<w:pgMar w:top=\"720\" w:right=\"1440\" w:bottom=\"720\" w:left=\"720\""
                + " w:header=\"360\" w:footer=\"360\" w:gutter=\"0\"/>";
        String wrongOrient = "<w:pgSz w:w=\"16838\" w:h=\"11906\" w:orient=\"portrait\"/>"
                + "<w:pgMar w:top=\"720\" w:right=\"1440\" w:bottom=\"720\" w:left=\"720\""
                + " w:header=\"360\" w:footer=\"360\" w:gutter=\"0\"/>";
        for (int i = 0; i < 2; i++) {
            String land = i == 0 ? unswapped : wrongOrient;
            String body = paraSect("SecOneAlpha", sect(A4_PORTRAIT, "nextPage"))
                    + paraSect("SecTwoBeta", sect(land, "nextPage")) + DocxDoc.p("SecThreeGamma");
            DocxDoc.Rendered r = DocxDoc.render(dir, "orient" + i,
                    new DocxDoc().body(body).section(sect(LETTER, "nextPage")).bytes());
            assertEquals(3, r.pages());
            assertBox(r, 2, i == 0 ? 595.3f : 841.9f, i == 0 ? 841.9f : 595.3f);
        }
    }

    @Test
    void theSynthTrioConvertsWithTheSameBoxesAndMargins() throws IOException {
        byte[] input;
        try (InputStream in = getClass().getResourceAsStream("/synth/mixed-orient/input.docx")) {
            assertNotNull(in, "synth input.docx on the test classpath");
            input = in.readAllBytes();
        }
        Path in = Fixtures.write(dir, "mixed-orient-input.docx", input);
        Path out = dir.resolve("mixed-orient-output.pdf");
        OfficeToPdf.Result result = OfficeToPdf.convert(in, out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertThreeSections(new DocxDoc.Rendered(out, result));

        byte[] expected;
        try (InputStream goldenIn = getClass().getResourceAsStream("/synth/mixed-orient/output.pdf")) {
            assertNotNull(goldenIn, "synth output.pdf on the test classpath");
            expected = goldenIn.readAllBytes();
        }
        Path golden = Fixtures.write(dir, "mixed-orient-golden.pdf", expected);
        assertThreeSections(new DocxDoc.Rendered(golden, result));
        assertTrue(Files.size(golden) > 0);
    }
}
