package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipFile;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Numbered items drawn as one text run ("1. Item" with an ordinary word space after the marker)
 *  were not recognised as a list: the marker gap test required more than a word space, so Markdown
 *  escaped the numbers ("1\\. Item") as separate paragraphs and HTML emitted no list at all. */
class NumberedListSpaceTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    @TempDir Path dir;

    private record L(String s, float size, boolean bold) {}

    private Path pdf() throws IOException {
        Path pdf = dir.resolve("numbered-list.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, 72, 700, "1. Numbered alpha item");
                text(cs, 72, 684, "2. Numbered beta item");
                text(cs, 72, 668, "3. Numbered gamma item");
                text(cs, 72, 640, "2021. A year in review of events.");
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private Path pdf(String name, List<L> lines) throws IOException {
        Path pdf = dir.resolve(name + ".pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                float y = 720;
                for (L l : lines) {
                    text(cs, 72, y, l.size(), l.bold() ? BOLD : REGULAR, l.s());
                    y -= Math.max(16f, l.size() * 1.5f);
                }
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static float width(String s, float size) throws IOException {
        return REGULAR.getStringWidth(s) / 1000f * size;
    }

    private static String fill(String base, String tail, float size, float target) throws IOException {
        StringBuilder sb = new StringBuilder(base);
        String[] words = tail.split(" ");
        int i = 0;
        while (width(sb.toString(), size) < target) {
            sb.append(' ').append(words[i++ % words.length]);
        }
        return sb.toString();
    }

    private static void text(PDPageContentStream cs, float x, float y, String s) throws IOException {
        text(cs, x, y, 11, REGULAR, s);
    }

    private static void text(PDPageContentStream cs, float x, float y, float size, PDFont f, String s) throws IOException {
        cs.beginText();
        cs.setFont(f, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    private static String docxXml(Path docx) throws IOException {
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            var e = zip.getEntry("word/document.xml");
            return e == null ? "" : new String(zip.getInputStream(e).readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void ordinarySpaceNumberedItemsFormuallyAnOrderedList() throws IOException {
        Path pdf = pdf();

        Path md = dir.resolve("numbered-list.md");
        OfficeConvert.convert(pdf, md);
        String markdown = Files.readString(md, StandardCharsets.UTF_8);
        assertTrue(markdown.contains("1. Numbered alpha item\n2. Numbered beta item\n3. Numbered gamma item"),
                "ordered list in Markdown:\n" + markdown);
        assertTrue(markdown.contains("2021\\. A year in review"), "year paragraph stays literal prose:\n" + markdown);

        Path html = dir.resolve("numbered-list.html");
        OfficeConvert.convert(pdf, html);
        String htmlText = Files.readString(html, StandardCharsets.UTF_8);
        assertTrue(htmlText.contains("<ol"), "ordered list in HTML:\n" + htmlText);
        assertEquals(3, htmlText.split("<li", -1).length - 1, "three list items in HTML:\n" + htmlText);

        String text = OfficeConvert.text(pdf);
        assertTrue(text.contains("1. Numbered alpha item"), text);
        assertTrue(text.indexOf("Numbered alpha") < text.indexOf("Numbered beta")
                && text.indexOf("Numbered beta") < text.indexOf("Numbered gamma"), "reading order:\n" + text);
    }

    /** A wrapped prose paragraph whose second line happens to start with a number must stay one
     *  paragraph: LineTraits keeps the wide-gap/median guard for splitting, so the lowered
     *  ParagraphFactory threshold never sees that line as a paragraph start. "3.14" is not a
     *  marker at all (Marker requires a single trailing suffix). */
    @Test
    void wrappedNumberedProseLineStaysProse() throws IOException {
        String first = fill("The committee reviewed the annual budget and the discussion continued through",
                "the long morning session without any break", 11, 455);
        for (String second : List.of(
                "3.14 is approximately the ratio used by engineers in every small calculation here.",
                "3. Funding for the next phase was discussed at length by everyone present here today.")) {
            Path pdf = pdf("wrapped", List.of(new L(first, 11, false), new L(second, 11, false)));
            Path md = dir.resolve("wrapped.md");
            OfficeConvert.convert(pdf, md);
            String markdown = Files.readString(md, StandardCharsets.UTF_8);
            assertTrue(markdown.contains(second), "wrapped line stays literal prose:\n" + markdown);
            assertFalse(markdown.contains("\n\n3"), "no paragraph break before the numbered-looking line:\n" + markdown);
            Path html = dir.resolve("wrapped.html");
            OfficeConvert.convert(pdf, html);
            assertFalse(Files.readString(html, StandardCharsets.UTF_8).contains("<ol"),
                    "wrapped prose forms no list:\n" + markdown);
        }
    }

    /** The lowered ordinary-space threshold applies only at body size. Numbered lines at
     *  heading size or caption size are prose (a numbered heading, a figure note), not list
     *  items: before this gate every text size listified them and DOCX dropped the marker. */
    @Test
    void nonBodySizedNumberedProseStaysProse() throws IOException {
        Path pdf = pdf("nonbody", List.of(
                new L(fill("The main report text begins here and continues for a while",
                        "in ordinary sized letters for every reader", 11, 455), 11, false),
                new L("here today as the final item of business for the whole committee.", 11, false),
                new L("1. Introduction and background overview", 20, true),
                new L("Some body text follows the heading in ordinary prose style here.", 11, false),
                new L("1. Figure note describing the chart data in detail for readers", 8, false),
                new L("of this report to follow along easily today and always.", 8, false)));

        Path md = dir.resolve("nonbody.md");
        OfficeConvert.convert(pdf, md);
        String markdown = Files.readString(md, StandardCharsets.UTF_8);
        assertTrue(markdown.contains("Introduction and background overview"), markdown);
        assertTrue(markdown.contains("Figure note describing the chart data"), markdown);

        Path html = dir.resolve("nonbody.html");
        OfficeConvert.convert(pdf, html);
        assertFalse(Files.readString(html, StandardCharsets.UTF_8).contains("<ol"),
                "non-body numbered prose forms no HTML list:\n" + markdown);

        Path docx = dir.resolve("nonbody.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        assertFalse(docxXml(docx).contains("<w:numPr"),
                "non-body numbered prose carries no DOCX numbering:\n" + markdown);
    }

    /** Long items that wrap across lines still form one list at ordinary-space gaps. */
    @Test
    void longWrappedItemsFormAnOrderedList() throws IOException {
        java.util.List<L> lines = new java.util.ArrayList<>();
        for (int n = 1; n <= 3; n++) {
            lines.add(new L(fill(n + ". Item number " + n + " was discussed at length by the whole committee and then",
                    "in great detail today", 11, 455), 11, false));
            lines.add(new L("continued here as the second wrapped line of this same item text.", 11, false));
        }
        Path pdf = pdf("longlist", lines);
        Path md = dir.resolve("longlist.md");
        OfficeConvert.convert(pdf, md);
        String markdown = Files.readString(md, StandardCharsets.UTF_8);
        assertTrue(markdown.contains("1. Item number 1"), markdown);
        assertTrue(markdown.contains("2. Item number 2"), markdown);
        assertTrue(markdown.contains("3. Item number 3"), markdown);
        Path html = dir.resolve("longlist.html");
        OfficeConvert.convert(pdf, html);
        String htmlText = Files.readString(html, StandardCharsets.UTF_8);
        assertEquals(3, htmlText.split("<li", -1).length - 1, "three list items in HTML:\n" + htmlText);
    }

    /** The writer-side scenario (exp-writer-numbered-space-gap): punctuated items at 10pt after
     *  an 11pt intro line carry DOCX numbering and form HTML/Markdown lists. */
    @Test
    void writerScenarioNumberedItemsFormLists() throws Exception {
        Path pdf = pdf("writer", List.of(
                new L("Steps for the numbered list test are listed below for reading.", 11, false),
                new L("1. DotStep one text", 10, false),
                new L("2. DotStep two text", 10, false),
                new L("3. DotStep three text", 10, false)));
        Path docx = dir.resolve("writer.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        String xml = docxXml(docx);
        assertTrue(xml.contains("<w:numPr"), "numbered items carry list numbering: " + xml);
        assertTrue(xml.contains("DotStep one text"), "item text kept");
        Path html = dir.resolve("writer.html");
        OfficeConvert.convert(pdf, html);
        assertTrue(Files.readString(html, StandardCharsets.UTF_8).contains("<ol"), "numbered items become an ordered list in HTML");
        Path md = dir.resolve("writer.md");
        PdfToMarkdown.convert(pdf, md, PdfToDocx.Options.defaults());
        String markdown = Files.readString(md, StandardCharsets.UTF_8);
        assertTrue(markdown.contains("1. DotStep one text"), "markdown keeps a numbered list: " + markdown);
        assertTrue(markdown.contains("2. DotStep two text"), "markdown keeps second item: " + markdown);
    }
}
