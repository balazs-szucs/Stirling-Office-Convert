package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
 * Tight paragraphs (uniform line pitch, no blank line in the source) keep a visible
 * break in EPUB output: by their source gap or first-line indent when they have one,
 * otherwise by a blank-line cue. Flush-tight paragraphs whose only source cue was a
 * short last line would otherwise run together invisibly once lines reflow.
 */
class EpubTightParagraphTest {

    private static final PDType1Font BODY = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font HEADING = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
    private static final float X = 72;
    private static final float PITCH = 14;

    @TempDir Path dir;

    private record Line(String text, float x) {}

    private static List<Line> para(String marker, float firstX) {
        return List.of(
                new Line(marker + "START begins here and continues across a full physical line of the tight "
                        + "paragraph body here", firstX),
                new Line("middle line of " + marker + " continues the same paragraph across another full "
                        + "physical line of body here", X),
                new Line(marker + "END tail line of paragraph " + marker + " ends here now.", X));
    }

    private Path pdf(String name, List<List<Line>> paras, float between) throws IOException {
        Path file = dir.resolve(name + ".pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                float y = 700;
                for (List<Line> para : paras) {
                    for (Line line : para) {
                        text(cs, BODY, 11, line.x(), y, line.text());
                        y -= PITCH;
                    }
                    y -= between;
                }
            }
            doc.save(file.toFile());
        }
        return file;
    }

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    /** Paragraph start tags (style attributes) of the first chapter, in order. */
    private List<String> chapterParagraphs(Path pdf) throws IOException {
        Path epub = pdf.resolveSibling(pdf.getFileName().toString().replace(".pdf", ".epub"));
        OfficeConvert.convert(pdf, epub);
        Map<String, byte[]> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(epub)))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                parts.put(e.getName(), zip.readAllBytes());
            }
        }
        String chapter = new String(parts.get("OEBPS/text/ch1.xhtml"), StandardCharsets.UTF_8);
        List<String> tags = new ArrayList<>();
        Matcher m = Pattern.compile("<p\\b[^>]*>").matcher(chapter);
        while (m.find()) {
            tags.add(m.group());
        }
        return tags;
    }

    private static float marginTop(String tag) {
        Matcher m = Pattern.compile("margin-top:([0-9.]+)pt").matcher(tag);
        return m.find() ? Float.parseFloat(m.group(1)) : 0;
    }

    private List<List<Line>> threeParas(float firstX) {
        return List.of(para("FLU1", firstX), para("FLU2", firstX), para("FLU3", firstX));
    }

    @Test
    void tightFlushParagraphsGetABlankLineCue() throws IOException {
        List<String> tags = chapterParagraphs(pdf("flush", threeParas(X), 0));
        assertEquals(3, tags.size(), tags.toString());
        assertEquals(0, marginTop(tags.get(0)), tags.toString());
        assertTrue(marginTop(tags.get(1)) >= 5f, tags.toString());
        assertTrue(marginTop(tags.get(2)) >= 5f, tags.toString());
    }

    @Test
    void gappedParagraphsKeepTheirSourceGapOnly() throws IOException {
        List<String> tags = chapterParagraphs(pdf("gap", threeParas(X), PITCH));
        assertEquals(3, tags.size(), tags.toString());
        assertEquals(0, marginTop(tags.get(0)), tags.toString());
        assertTrue(marginTop(tags.get(1)) >= 13f && marginTop(tags.get(1)) <= 15f, tags.toString());
        assertTrue(marginTop(tags.get(2)) >= 13f && marginTop(tags.get(2)) <= 15f, tags.toString());
    }

    @Test
    void indentedParagraphsKeepTheirIndentAndGainNoMargin() throws IOException {
        List<String> tags = chapterParagraphs(pdf("indent", threeParas(X + 18), 0));
        assertEquals(3, tags.size(), tags.toString());
        for (String tag : tags) {
            assertTrue(tag.contains("text-indent:18pt"), tag);
            assertEquals(0, marginTop(tag), tag);
        }
    }

    @Test
    void singleLineTightParagraphsGetABlankLineCue() throws IOException {
        // A full-width paragraph first establishes the column edge, so the short
        // single-line paragraphs after it are recognised as their own paragraphs.
        List<List<Line>> paras = List.of(
                para("ONE1", X),
                List.of(new Line("ONE2 short single line paragraph bravo ends here.", X)),
                List.of(new Line("ONE3 short single line paragraph charlie ends here.", X)));
        List<String> tags = chapterParagraphs(pdf("single", paras, 0));
        assertEquals(3, tags.size(), tags.toString());
        assertEquals(0, marginTop(tags.get(0)), tags.toString());
        assertTrue(marginTop(tags.get(1)) >= 5f, tags.toString());
        assertTrue(marginTop(tags.get(2)) >= 5f, tags.toString());
    }

    @Test
    void firstParagraphAfterAHeadingGetsNoCue() throws IOException {
        Path file = dir.resolve("heading.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, HEADING, 18, X, 700, "Tight Heading");
                float y = 682;
                for (List<Line> para : List.of(para("HDR1", X), para("HDR2", X))) {
                    for (Line line : para) {
                        text(cs, BODY, 11, line.x(), y, line.text());
                        y -= PITCH;
                    }
                }
            }
            doc.save(file.toFile());
        }
        List<String> tags = chapterParagraphs(file);
        assertEquals(2, tags.size(), tags.toString());
        // Only the small source gap under the heading; no synthetic cue is added there.
        assertTrue(marginTop(tags.get(0)) < 5f, tags.toString());
        assertTrue(marginTop(tags.get(1)) >= 5f, tags.toString());
    }

    @Test
    void tightTextStaysInSeparateParagraphs() throws IOException {
        Path epub = dir.resolve("flush-text.epub");
        OfficeConvert.convert(pdf("flush-text", threeParas(X), 0), epub);
        String chapter;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(epub)))) {
            Map<String, byte[]> parts = new LinkedHashMap<>();
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                parts.put(e.getName(), zip.readAllBytes());
            }
            chapter = new String(parts.get("OEBPS/text/ch1.xhtml"), StandardCharsets.UTF_8);
        }
        assertFalse(chapter.contains("now. FLU2START"), chapter);
        assertFalse(chapter.contains("now. FLU3START"), chapter);
    }
}
