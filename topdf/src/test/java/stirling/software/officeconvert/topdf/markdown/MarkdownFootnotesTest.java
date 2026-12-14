package stirling.software.officeconvert.topdf.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.docx.DocxWriter;
import stirling.software.officeconvert.html.EpubWriter;
import stirling.software.officeconvert.html.HtmlWriter;
import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.html.HtmlDocument;

/** GFM footnotes end to end: definitions leave the flow, calls stay as superscript markers, and each target
 * carries the notes its own way (page foot, footnote part, noteref/aside, section). Numbering follows the
 * first reference, an undefined reference stays literal, and an unused definition is dropped. */
class MarkdownFootnotesTest {

    @TempDir
    Path dir;

    private static final String MD = """
            # Title

            Alpha[^b] beta[^a] again[^b] missing[^nope].

            | cell[^t] |
            | --- |
            | v |

            - item[^l]

            [^a]: Apple note.

                Second para of a.

            [^b]: Bee note with **bold**.

            [^t]: Table note.

            [^l]: List note.

            [^unused]: Should vanish.
            """;

    private Path page() throws IOException {
        Path in = dir.resolve("doc.md");
        Files.writeString(in, MD, StandardCharsets.UTF_8);
        Path page = dir.resolve("doc.html");
        Files.writeString(page, MarkdownPage.html(Files.readAllBytes(in)), StandardCharsets.UTF_8);
        return page;
    }

    private static String entry(Path zip, String name) throws IOException {
        try (ZipInputStream zin = new ZipInputStream(Files.newInputStream(zip))) {
            for (ZipEntry e = zin.getNextEntry(); e != null; e = zin.getNextEntry()) {
                if (e.getName().equals(name)) {
                    return new String(zin.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError(name + " missing from " + zip);
    }

    private static String allEntries(Path zip) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (ZipInputStream zin = new ZipInputStream(Files.newInputStream(zip))) {
            for (ZipEntry e = zin.getNextEntry(); e != null; e = zin.getNextEntry()) {
                sb.append(new String(zin.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return sb.toString();
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + needle.length())) {
            count++;
        }
        return count;
    }

    @Test
    void pdfNotesSitAtTheFootOfThePageInFirstReferenceOrder() throws IOException {
        Path in = dir.resolve("doc.md");
        Files.writeString(in, MD, StandardCharsets.UTF_8);
        Path out = dir.resolve("doc.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<Word> words = new ArrayList<>();
        String text;
        BufferedImage first;
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String s, List<TextPosition> positions) throws IOException {
                    List<TextPosition> run = new ArrayList<>();
                    for (TextPosition p : positions) {
                        boolean apart = !run.isEmpty() && Math.abs(run.getLast().getXDirAdj()
                                + run.getLast().getWidthDirAdj() - p.getXDirAdj()) > 2;
                        if (p.getUnicode().isBlank() || apart) {
                            add(run);
                            run.clear();
                        }
                        if (!p.getUnicode().isBlank()) {
                            run.add(p);
                        }
                    }
                    add(run);
                    super.writeString(s, positions);
                }

                private void add(List<TextPosition> run) {
                    if (run.isEmpty()) {
                        return;
                    }
                    StringBuilder sb = new StringBuilder();
                    run.forEach(p -> sb.append(p.getUnicode()));
                    words.add(new Word(sb.toString(), run.getFirst().getYDirAdj()));
                }
            };
            text = stripper.getText(doc);
            first = new PDFRenderer(doc).renderImage(0, 1f);
        }
        // calls are numbered by first reference (b, a, t, l), and a repeated call reuses its number
        assertTrue(text.contains("Alpha1 beta2 again1 missing[^nope]."), text);
        assertTrue(text.contains("cell3"), text);
        assertTrue(text.contains("item4"), text);
        assertFalse(text.contains("Should vanish"), text);
        assertFalse(text.contains("\u21a9"), text);
        assertEquals(1, occurrences(text, "Bee note"), text);
        Word body = word(words, "Alpha1");
        Word bee = note(words, "Bee");
        Word apple = note(words, "Apple");
        Word table = note(words, "Table");
        Word list = note(words, "List");
        assertTrue(bee.top() > body.top() + 14, "note is not below the body: " + words);
        assertTrue(bee.top() < apple.top() && apple.top() < table.top() && table.top() < list.top(),
                "notes out of first-reference order: " + words);
        // a separator rule is drawn between the body and the notes
        int widest = 0;
        for (int y = (int) (body.top() + 18); y < bee.top() - 2; y++) {
            int dark = 0;
            for (int x = 0; x < first.getWidth(); x++) {
                int rgb = first.getRGB(x, y) & 0xFFFFFF;
                int lum = (rgb >> 16 & 0xFF) + (rgb >> 8 & 0xFF) + (rgb & 0xFF);
                if (lum < 3 * 200) {
                    dark++;
                }
            }
            widest = Math.max(widest, dark);
        }
        assertTrue(widest > 40, "no separator rule above the notes, widest dark row = " + widest);
    }

    record Word(String text, float top) {}

    private static Word word(List<Word> words, String text) {
        return words.stream().filter(w -> w.text().equals(text)).findFirst()
                .orElseThrow(() -> new AssertionError(text + " not found in " + words));
    }

    /** A note body word: the auto-numbered marker is set straight against the first word. */
    private static Word note(List<Word> words, String prefix) {
        return words.stream().filter(w -> w.text().endsWith(prefix)).findFirst()
                .orElseThrow(() -> new AssertionError(prefix + " not found in " + words));
    }

    @Test
    void docxNotesAreRealFootnotes() throws IOException {
        Path docx = dir.resolve("doc.docx");
        try (OutputStream os = Files.newOutputStream(docx); DocxWriter w = new DocxWriter(os)) {
            HtmlDocument.write(page(), w);
        }
        String notes = entry(docx, "word/footnotes.xml");
        String body = entry(docx, "word/document.xml");
        assertTrue(notes.contains("<w:footnote w:type=\"separator\" w:id=\"-1\">"), notes);
        assertTrue(notes.contains("<w:footnote w:type=\"continuationSeparator\" w:id=\"0\">"), notes);
        for (int id = 1; id <= 4; id++) {
            assertTrue(notes.contains("<w:footnote w:id=\"" + id + "\">"), notes);
        }
        // definitions follow their calls (b, a, t, l), not the order they were written in
        int bee = notes.indexOf("Bee note");
        int apple = notes.indexOf("Apple note");
        int second = notes.indexOf("Second para of a.");
        int table = notes.indexOf("Table note.");
        int list = notes.indexOf("List note.");
        assertTrue(0 < bee && bee < apple && apple < second && second < table && table < list, notes);
        assertTrue(notes.contains("<w:b/>"), "the bold in the note body is lost: " + notes);
        assertEquals(5, occurrences(body, "<w:footnoteReference"), body);
        assertEquals(2, occurrences(body, "<w:footnoteReference w:id=\"1\""), body);
        assertFalse(body.contains("a_fn-"), body);
        assertFalse(allEntries(docx).contains("Should vanish"));
        assertFalse(allEntries(docx).contains("\u21a9"));
        assertTrue(body.contains("missing[^nope]."), body);
    }

    @Test
    void epubNotesLinkAsNoterefsToBacklinkedAsides() throws IOException {
        Path epub = dir.resolve("doc.epub");
        try (OutputStream os = Files.newOutputStream(epub); EpubWriter w = new EpubWriter(os, Pictures.COMPACT)) {
            HtmlDocument.write(page(), w);
        }
        String chapter = entry(epub, "OEBPS/text/ch1.xhtml");
        String notes = entry(epub, "OEBPS/text/notes.xhtml");
        for (int id = 1; id <= 4; id++) {
            assertTrue(chapter.contains("href=\"notes.xhtml#fn-" + id + "\""), chapter);
            assertTrue(chapter.contains("id=\"fnref-" + id + "\" epub:type=\"noteref\""), chapter);
            assertTrue(notes.contains("<aside id=\"fn-" + id + "\" epub:type=\"footnote\">"), notes);
            assertTrue(notes.contains("epub:type=\"backlink\""), notes);
            assertTrue(notes.contains("href=\"ch1.xhtml#fnref-" + id + "\">\u21a9</a>"), notes);
        }
        // the repeated call points at the same note but keeps its own anchor id
        assertEquals(2, occurrences(chapter, "href=\"notes.xhtml#fn-1\""), chapter);
        assertEquals(1, occurrences(chapter, "id=\"fnref-1\""), chapter);
        assertTrue(chapter.contains("id=\"fnref-1-2\""), chapter);
        int bee = notes.indexOf("Bee note");
        int apple = notes.indexOf("Apple note");
        int second = notes.indexOf("Second para of a.");
        int table = notes.indexOf("Table note.");
        int list = notes.indexOf("List note.");
        assertTrue(0 < bee && bee < apple && apple < second && second < table && table < list, notes);
        assertTrue(chapter.contains("[^nope]"), chapter);
        assertFalse(allEntries(epub).contains("Should vanish"));
        assertFalse(notes.contains("<ol>"), notes);
    }

    @Test
    void htmlNotesFormASectionWithBackrefs() throws IOException {
        Path html = dir.resolve("doc.html");
        try (OutputStream os = Files.newOutputStream(html); HtmlWriter w = new HtmlWriter(os, Pictures.COMPACT)) {
            HtmlDocument.write(page(), w);
        }
        String out = Files.readString(html, StandardCharsets.UTF_8);
        assertTrue(out.contains("<section class=\"footnotes\">"), out);
        for (int id = 1; id <= 4; id++) {
            assertTrue(out.contains("<div id=\"fn-" + id + "\">"), out);
            assertTrue(out.contains("<a class=\"footnote-backref\" href=\"#fnref-" + id + "\">\u21a9</a>"), out);
        }
        assertTrue(out.contains("<a class=\"footnote-ref\" href=\"#fn-1\" id=\"fnref-1\">1</a>"), out);
        assertFalse(out.contains("epub:type"), out);
        assertTrue(out.contains("id=\"fnref-1-2\""), out);
        assertTrue(out.indexOf("Bee note") > out.indexOf("class=\"footnotes\""), out);
        int bee = out.indexOf("Bee note");
        int apple = out.indexOf("Apple note");
        int second = out.indexOf("Second para of a.");
        int table = out.indexOf("Table note.");
        int list = out.indexOf("List note.");
        assertTrue(bee < apple && apple < second && second < table && table < list, out);
        assertTrue(out.contains("[^nope]"), out);
        assertFalse(out.contains("Should vanish"), out);
    }
}
