package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.pdf.PageSize;
import stirling.software.officeconvert.topdf.testing.Fixtures;

/** {@code --paper-size}/{@code --margin}: the page and margin a source that states none of its own is drawn on,
 * and the sizes and margins a document does state winning over them. */
class PaperSizeToPdfTest {

    @TempDir
    Path dir;

    record Conversion(Path pdf, float width, float height, String text) {}

    static OfficeToPdf.Options on(PageSize paper, float margin) {
        return OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)).paperSize(paper).marginPt(margin);
    }

    static OfficeToPdf.Options on(PageSize paper) {
        return OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)).paperSize(paper);
    }

    Conversion convert(String name, String content, OfficeToPdf.Options options) throws IOException {
        return convert(name, content.getBytes(StandardCharsets.UTF_8), options);
    }

    Conversion convert(String name, byte[] content, OfficeToPdf.Options options) throws IOException {
        Path in = Files.write(dir.resolve(name), content);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, options);
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            var box = doc.getPage(0).getMediaBox();
            return new Conversion(out, box.getWidth(), box.getHeight(), new PDFTextStripper().getText(doc));
        }
    }

    /** The position (x, y as the stripper reports it) of a word's first letter: how far from the corner it sits. */
    static float[] word(Path pdf, String word) throws IOException {
        List<TextPosition> all = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) throws IOException {
                    all.addAll(positions);
                    super.writeString(text, positions);
                }
            }.getText(doc);
        }
        for (int i = 0; i + word.length() <= all.size(); i++) {
            boolean match = true;
            for (int j = 0; j < word.length() && match; j++) {
                match = word.substring(j, j + 1).equals(all.get(i + j).getUnicode());
            }
            if (match) {
                return new float[] {all.get(i).getXDirAdj(), all.get(i).getYDirAdj()};
            }
        }
        throw new AssertionError(word + " not found in " + pdf);
    }

    static void assertBox(Conversion c, float width, float height) {
        assertEquals(width, c.width(), 1f, "page width of " + c.pdf());
        assertEquals(height, c.height(), 1f, "page height of " + c.pdf());
    }

    @Test
    void theOptionsCarryPaperAndMarginOrNothing() {
        OfficeToPdf.Options none = OfficeToPdf.Options.defaults();
        assertNull(none.paperSize());
        assertNull(none.marginPt());
        assertEquals(PageSize.A5, none.paperOr(PageSize.A5));
        assertEquals(27.75f, none.marginOr(27.75f));
        OfficeToPdf.Options some = none.paperSize(PageSize.A5).marginPt(36);
        assertEquals(PageSize.A5, some.paperOr(PageSize.LETTER));
        assertEquals(36f, some.marginOr(72f));
        assertEquals(36f, some.paperSize(null).marginOr(72f));
        assertEquals(PageSize.LETTER, some.paperSize(null).paperOr(PageSize.LETTER));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> none.paperSize(PageSize.A5).marginPt(300));
        assertTrue(e.getMessage().contains("leaves no room"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> none.marginPt(-1));
        assertThrows(IllegalArgumentException.class, () -> none.marginPt(OfficeToPdf.Options.MAX_MARGIN_PT + 1));
    }

    @Test
    void htmlWithoutAPageTakesEachPaperSize() throws IOException {
        String html = "<html><body><p>Paper test</p></body></html>";
        Conversion a4 = convert("a4.html", html, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertBox(a4, 595.3f, 841.9f);
        Conversion letter = convert("letter.html", html, on(PageSize.LETTER));
        assertBox(letter, 612, 792);
        Conversion a5 = convert("a5.html", html, on(PageSize.A5));
        assertBox(a5, 419.53f, 595.28f);
        Conversion custom = convert("custom.html", html, on(new PageSize(400, 600)));
        assertBox(custom, 400, 600);
        for (Conversion c : List.of(a4, letter, a5, custom)) {
            assertTrue(c.text().contains("Paper test"), c.text());
        }
    }

    @Test
    void htmlMarginMovesTheTextByTheMargin() throws IOException {
        String html = "<html><body><p>Paper test</p></body></html>";
        Conversion near = convert("near.html", html, on(PageSize.A4, 36));
        Conversion far = convert("far.html", html, on(PageSize.A4, 72));
        float[] a = word(near.pdf(), "Paper");
        float[] b = word(far.pdf(), "Paper");
        assertEquals(36, b[0] - a[0], 2f, "36pt more margin is 36pt further from the left edge");
        assertEquals(36, Math.abs(b[1] - a[1]), 3f, "and 36pt further from the top edge");
    }

    @Test
    void aDeclaredPageWinsOverTheRequestedPaperAndMargin() throws IOException {
        Conversion stated = convert("stated.html", "<style>@page{size:letter;margin:1in}</style><p>Paper test</p>",
                on(PageSize.A5, 10));
        assertBox(stated, 612, 792);
        // a stated size with no stated margin: the requested margin fills in, the size does not change
        String sized = "<style>@page{size:A5}</style><p>Paper test</p>";
        Conversion near = convert("sized-near.html", sized, on(PageSize.LETTER, 36));
        Conversion far = convert("sized-far.html", sized, on(PageSize.LETTER, 72));
        assertBox(near, 419.5f, 595.3f);
        assertBox(far, 419.5f, 595.3f);
        assertEquals(36, word(far.pdf(), "Paper")[0] - word(near.pdf(), "Paper")[0], 2f);
    }

    @Test
    void plainTextTakesPaperAndMargin() throws IOException {
        Conversion pdf = convert("notes.txt", "Paper text\nsecond line\n", on(PageSize.LETTER, 36));
        assertBox(pdf, 612, 792);
        assertTrue(pdf.text().contains("Paper text"), pdf.text());
        Conversion wide = convert("wide.txt", "Paper text\nsecond line\n", on(PageSize.LETTER, 72));
        assertEquals(36, word(wide.pdf(), "Paper")[0] - word(pdf.pdf(), "Paper")[0], 2f);
        Conversion plain = convert("plain.txt", "Paper text\n",
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertBox(plain, 595.28f, 841.89f);
    }

    @Test
    void csvTakesPaperAndMargin() throws IOException {
        String csv = "item,amount\nrent,12.5\n";
        Conversion letter = convert("letter.csv", csv, on(PageSize.LETTER, 36));
        assertBox(letter, 612, 792);
        assertTrue(letter.text().contains("item") && letter.text().contains("Page 1"), letter.text());
        Conversion a5 = convert("a5.csv", csv, on(PageSize.A5));
        assertBox(a5, 419.53f, 595.28f);
        Conversion far = convert("far.csv", csv, on(PageSize.LETTER, 72));
        assertEquals(36, word(far.pdf(), "item")[0] - word(letter.pdf(), "item")[0], 3f);
    }

    @Test
    void aWordSectionWinsOverTheRequestedPaperAndMargin() throws IOException {
        byte[] docx = Fixtures.docx("Body text");
        Conversion plain = convert("body.docx", docx,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        Conversion asked = convert("body-asked.docx", docx, on(PageSize.A5, 10));
        assertEquals(plain.width(), asked.width(), 0.5f);
        assertEquals(plain.height(), asked.height(), 0.5f);
        assertTrue(asked.text().contains("Body text"), asked.text());
    }

    @Test
    void jsonWithoutAPageTakesTheRequestedPaperAndAStatedPageWins() throws IOException {
        String noPage = "{\"format\":\"stirling-office-convert\","
                + "\"body\":[{\"content\":[{\"text\":\"Json body\"}]}]}";
        Conversion plain = convert("plain.json", noPage,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertBox(plain, 595.3f, 841.9f);
        Conversion letter = convert("letter.json", noPage, on(PageSize.LETTER, 36));
        assertBox(letter, 612, 792);
        assertTrue(letter.text().contains("Json body"), letter.text());
        String stated = "{\"format\":\"stirling-office-convert\","
                + "\"page\":{\"width\":612,\"height\":792,\"marginTop\":72,\"marginBottom\":72,"
                + "\"marginLeft\":72,\"marginRight\":72},"
                + "\"body\":[{\"content\":[{\"text\":\"Json body\"}]}]}";
        Conversion kept = convert("stated.json", stated, on(PageSize.A5, 10));
        assertBox(kept, 612, 792);
    }

    @Test
    void theSynthTrioIsWhatPaperSizeAndMarginDraw() throws IOException {
        byte[] input;
        byte[] expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/paper-size/input.html")) {
            assertNotNull(in, "synth/paper-size/input.html");
            input = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/paper-size/output.pdf")) {
            assertNotNull(in, "synth/paper-size/output.pdf");
            expected = in.readAllBytes();
        }
        assertNotNull(getClass().getResource("/synth/paper-size/README.txt"));
        Conversion drawn = convert("input.html", input, on(PageSize.A5, 36));
        assertBox(drawn, 419.53f, 595.28f);
        String drawnText;
        try (PDDocument doc = Loader.loadPDF(expected)) {
            var box = doc.getPage(0).getMediaBox();
            assertEquals(drawn.width(), box.getWidth(), 0.5f);
            assertEquals(drawn.height(), box.getHeight(), 0.5f);
            drawnText = new PDFTextStripper().getText(doc);
        }
        for (String phrase : new String[] {"Paper size specimen", "A5 with a 36pt margin"}) {
            assertTrue(drawn.text().contains(phrase) && drawnText.contains(phrase),
                    phrase + " in drawn <" + drawn.text() + "> and trio <" + drawnText + ">");
        }
    }
}
