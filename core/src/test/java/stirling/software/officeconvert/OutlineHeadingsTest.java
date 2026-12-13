package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipFile;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Headings that are striking in no visual way (body size, regular face) are invisible to the
 * font-size heuristics, but the PDF outline names them. Those entries must seed the EPUB
 * navigation and the DOCX heading styles; styled headings without an outline entry and
 * outline entries without a matching line must keep behaving as before (fallback, no phantom).
 */
class OutlineHeadingsTest {

    private static final PDType1Font BODY = new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN);
    private static final PDType1Font RUNNING = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font DISPLAY = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    private static final String[] CHAPTERS = {"Alpha Chapter One", "Beta Chapter Two", "Gamma Chapter Three"};
    private static final String[] SECTIONS = {"Alpha Setup Notes", "Beta Daily Use"};

    @TempDir Path dir;

    private Path outlinePdf() throws IOException {
        Path pdf = dir.resolve("outline-headings.pdf");
        writeOutlinePdf(pdf);
        return pdf;
    }

    static void writeOutlinePdf(Path pdf) throws IOException {
        if (pdf.getParent() != null) {
            Files.createDirectories(pdf.getParent());
        }
        try (PDDocument doc = new PDDocument()) {
            for (int c = 0; c < CHAPTERS.length; c++) {
                PDPage page = new PDPage(PDRectangle.LETTER);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    text(cs, RUNNING, 9, 72, 750, "Field Manual");
                    text(cs, BODY, 12, 72, 712, CHAPTERS[c]);
                    body(cs, c, 660);
                    if (c < SECTIONS.length) {
                        text(cs, BODY, 12, 72, 500, SECTIONS[c]);
                        body(cs, c + 10, 460);
                    }
                }
            }
            PDDocumentOutline outline = new PDDocumentOutline();
            doc.getDocumentCatalog().setDocumentOutline(outline);
            PDOutlineItem alpha = item(outline, CHAPTERS[0], doc.getPage(0));
            PDOutlineItem beta = item(outline, CHAPTERS[1], doc.getPage(1));
            item(outline, CHAPTERS[2], doc.getPage(2));
            item(alpha, SECTIONS[0], doc.getPage(0));
            item(beta, SECTIONS[1], doc.getPage(1));
            // An entry with no matching line on its page must not invent a heading.
            item(beta, "Missing Section", doc.getPage(2));
            outline.openNode();
            doc.getDocumentInformation().setTitle("Outline Headings Probe");
            doc.save(pdf.toFile());
        }
    }

    private static PDOutlineItem item(Object parent, String title, PDPage page) {
        PDOutlineItem item = new PDOutlineItem();
        item.setTitle(title);
        item.setDestination(page);
        if (parent instanceof PDDocumentOutline outline) {
            outline.addLast(item);
        } else {
            ((PDOutlineItem) parent).addLast(item);
        }
        return item;
    }

    private static void body(PDPageContentStream cs, int seed, float top) throws IOException {
        float y = top;
        for (int line = 0; line < 6; line++, y -= 16) {
            text(cs, BODY, 12, 72, y,
                    "Body paragraph " + seed + " line " + (line + 1) + " explains the steps in order.");
        }
    }

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    private static Map<String, String> zip(Path file) throws IOException {
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(file)))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                parts.put(e.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parts;
    }

    private static int count(String haystack, String needle) {
        int n = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + needle.length())) {
            n++;
        }
        return n;
    }

    @Test
    void epubNavigationFollowsThePdfOutline() throws IOException {
        Path epub = dir.resolve("outline-headings.epub");
        OfficeConvert.convert(outlinePdf(), epub);
        Map<String, String> parts = zip(epub);
        String nav = parts.get("OEBPS/nav.xhtml");
        String ncx = parts.get("OEBPS/toc.ncx");
        for (String heading : CHAPTERS) {
            assertTrue(nav.contains(heading), () -> "nav.xhtml lacks outline chapter " + heading + ":\n" + nav);
            assertTrue(ncx.contains(heading), () -> "toc.ncx lacks outline chapter " + heading);
        }
        for (String heading : SECTIONS) {
            assertTrue(nav.contains(heading), () -> "nav.xhtml lacks outline section " + heading + ":\n" + nav);
        }
        assertFalse(nav.contains("Missing Section"), () -> "nav.xhtml invented an unmatched outline entry:\n" + nav);
        int alpha = nav.indexOf(CHAPTERS[0]);
        int alphaSection = nav.indexOf(SECTIONS[0]);
        int beta = nav.indexOf(CHAPTERS[1]);
        assertTrue(alpha >= 0 && alpha < alphaSection && alphaSection < beta, nav);
        String opf = parts.get("OEBPS/content.opf");
        assertEquals(3, count(opf, "<itemref"), opf);
        for (int c = 0; c < CHAPTERS.length; c++) {
            String chapter = parts.get("OEBPS/text/ch" + (c + 1) + ".xhtml");
            assertTrue(chapter != null && chapter.contains("<h1"), c + 1 + " is no chapter:\n" + chapter);
            assertTrue(chapter.contains(CHAPTERS[c]), chapter);
            assertTrue(Pattern.compile("<h1[^>]*>" + CHAPTERS[c]).matcher(chapter).find(), chapter);
        }
        assertTrue(parts.get("OEBPS/text/ch1.xhtml").contains("<h2")
                && parts.get("OEBPS/text/ch1.xhtml").contains(SECTIONS[0]),
                parts.get("OEBPS/text/ch1.xhtml"));
        assertTrue(parts.get("OEBPS/text/ch2.xhtml").contains("<h2")
                && parts.get("OEBPS/text/ch2.xhtml").contains(SECTIONS[1]),
                parts.get("OEBPS/text/ch2.xhtml"));
    }

    @Test
    void docxHeadingStylesFollowThePdfOutline() throws IOException {
        Path docx = dir.resolve("outline-headings.docx");
        PdfToDocx.convert(outlinePdf(), docx, PdfToDocx.Options.defaults());
        String document;
        String styles;
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            document = new String(zip.getInputStream(zip.getEntry("word/document.xml")).readAllBytes(),
                    StandardCharsets.UTF_8);
            styles = new String(zip.getInputStream(zip.getEntry("word/styles.xml")).readAllBytes(),
                    StandardCharsets.UTF_8);
        }
        assertEquals(3, count(document, "<w:pStyle w:val=\"Heading1\"/>"), document);
        assertEquals(2, count(document, "<w:pStyle w:val=\"Heading2\"/>"), document);
        assertTrue(styles.contains("w:outlineLvl"), styles);
        for (String heading : CHAPTERS) {
            assertTrue(Pattern.compile("<w:pStyle w:val=\"Heading1\"/>.*?" + heading, Pattern.DOTALL)
                    .matcher(document).find(), heading);
        }
        for (String heading : SECTIONS) {
            assertTrue(Pattern.compile("<w:pStyle w:val=\"Heading2\"/>.*?" + heading, Pattern.DOTALL)
                    .matcher(document).find(), heading);
        }
        assertFalse(document.contains("Missing Section"), document);
    }

    @Test
    void styledHeadingsWithoutAnOutlineStillBecomeHeadings() throws IOException {
        Path pdf = dir.resolve("styled.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, DISPLAY, 24, 72, 700, "Styled Heading Without Outline");
                text(cs, BODY, 12, 72, 660, "Body text under the styled heading.");
            }
            doc.save(pdf.toFile());
        }
        Path epub = dir.resolve("styled.epub");
        OfficeConvert.convert(pdf, epub);
        String nav = zip(epub).get("OEBPS/nav.xhtml");
        assertTrue(nav.contains("Styled Heading Without Outline"), nav);
    }

    @Test
    void synthTrioMatchesTheOutline() throws IOException {
        String base = "/synth/outline-headings/";
        byte[] input;
        byte[] output;
        String readme;
        try (var in = getClass().getResourceAsStream(base + "input.pdf")) {
            assertTrue(in != null, "synth input.pdf is missing");
            input = in.readAllBytes();
        }
        try (var in = getClass().getResourceAsStream(base + "output.epub")) {
            assertTrue(in != null, "synth output.epub is missing");
            output = in.readAllBytes();
        }
        try (var in = getClass().getResourceAsStream(base + "README.txt")) {
            assertTrue(in != null, "synth README.txt is missing");
            readme = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        for (String heading : CHAPTERS) {
            assertTrue(readme.contains(heading), readme);
        }
        String committedNav = zipBytes(output).get("OEBPS/nav.xhtml");
        for (String heading : CHAPTERS) {
            assertTrue(committedNav.contains(heading), committedNav);
        }
        assertFalse(committedNav.contains("Missing Section"), committedNav);

        Path pdf = dir.resolve("trio-input.pdf");
        Files.write(pdf, input);
        Path epub = dir.resolve("trio-output.epub");
        OfficeConvert.convert(pdf, epub);
        String nav = zip(epub).get("OEBPS/nav.xhtml");
        for (String heading : CHAPTERS) {
            assertTrue(nav.contains(heading), nav);
        }
        for (String heading : SECTIONS) {
            assertTrue(nav.contains(heading), nav);
        }
    }

    private static Map<String, String> zipBytes(byte[] bytes) throws IOException {
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                parts.put(e.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parts;
    }
}
