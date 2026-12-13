package stirling.software.officeconvert.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToMarkdown;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;

class MarkdownFootnotesTest {

    private static final RunStyle PLAIN = new RunStyle("Arial", 10, false, false, false, false, 0, -1, 0, false);

    private static Paragraph text(String s) {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text(s, PLAIN, null, -1));
        return p;
    }

    private static Paragraph ref(int id) {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text("Claim " + id + " ", PLAIN, null, -1));
        p.inlines.add(new Inline.FootnoteRef(id, String.valueOf(id), false, PLAIN));
        return p;
    }

    private static String render(List<Paragraph> body, Map<Integer, List<Paragraph>> notes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (MarkdownWriter writer = new MarkdownWriter(out, null, MarkdownWriter.Layout.SINGLE_FILE)) {
            writer.begin(null, null);
            for (Paragraph p : body) {
                writer.block(p);
            }
            for (Map.Entry<Integer, List<Paragraph>> note : notes.entrySet()) {
                writer.footnote(note.getKey(), note.getValue());
            }
            writer.finish(null, null, null, null, null, null);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private static List<String> definitions(String markdown) {
        List<String> lines = new ArrayList<>();
        markdown.lines().filter(line -> line.startsWith("[^")).forEach(lines::add);
        return lines;
    }

    private static int occurrences(String text, String marker) {
        int count = 0;
        for (int i = text.indexOf(marker); i >= 0; i = text.indexOf(marker, i + marker.length())) {
            count++;
        }
        return count;
    }

    @Test
    void manyFootnotesKeepFirstReferenceOrder() throws IOException {
        int n = 600;
        List<Integer> refOrder = new ArrayList<>();
        List<Paragraph> body = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int id = (i * 37) % n + 1;
            refOrder.add(id);
            body.add(ref(id));
        }
        Map<Integer, List<Paragraph>> notes = new LinkedHashMap<>();
        for (int i = 1; i <= n; i++) {
            notes.put(i, List.of(text("Note " + i + ".")));
        }
        String markdown = render(body, notes);
        List<String> expected = new ArrayList<>();
        for (int id : refOrder) {
            expected.add("[^" + id + "]: Note " + id + ".");
        }
        assertEquals(expected, definitions(markdown));
        for (int id : new int[] {1, 2, 599, 600}) {
            assertEquals(2, occurrences(markdown, "[^" + id + "]"), "reference and definition for footnote " + id);
        }
    }

    @Test
    void duplicateFootnoteTextsStaySeparateAndRepeatedRefsCollapse() throws IOException {
        List<Paragraph> body = List.of(ref(2), ref(1), ref(2), ref(1), ref(2));
        Map<Integer, List<Paragraph>> notes = new LinkedHashMap<>();
        notes.put(1, List.of(text("Same text.")));
        notes.put(2, List.of(text("Same text.")));
        notes.put(3, List.of(text("Same text.")));
        String markdown = render(body, notes);
        assertEquals(List.of("[^2]: Same text.", "[^1]: Same text.", "[^3]: Same text."), definitions(markdown));
        assertEquals(4, occurrences(markdown, "[^2]"));
        assertEquals(3, occurrences(markdown, "[^1]"));
        assertEquals(1, occurrences(markdown, "[^3]"));
    }

    @Test
    void missingAndUnreferencedNotesKeepOrder() throws IOException {
        Map<Integer, List<Paragraph>> notes = new LinkedHashMap<>();
        notes.put(6, List.of(text("Six.")));
        notes.put(3, List.of(text("Three.")));
        notes.put(4, List.of(text("Four.")));
        String markdown = render(List.of(ref(5), ref(3)), notes);
        assertTrue(markdown.contains("Claim 5 [^5]"), markdown);
        assertEquals(List.of("[^3]: Three.", "[^4]: Four.", "[^6]: Six."), definitions(markdown));
    }

    @Test
    void referencesInsideNotesDoNotReorderDefinitions() throws IOException {
        Paragraph first = new Paragraph();
        first.inlines.add(new Inline.Text("First points to ", PLAIN, null, -1));
        first.inlines.add(new Inline.FootnoteRef(3, "3", false, PLAIN));
        Map<Integer, List<Paragraph>> notes = new LinkedHashMap<>();
        notes.put(1, List.of(first));
        notes.put(2, List.of(text("Second.")));
        notes.put(3, List.of(text("Third.")));
        String markdown = render(List.of(ref(1)), notes);
        assertEquals(List.of("[^1]: First points to [^3]", "[^2]: Second.", "[^3]: Third."), definitions(markdown));
    }

    @Test
    void documentWithoutFootnotesIsUnchanged() throws IOException {
        String markdown = render(List.of(text("Alpha."), text("Beta.")), Map.of());
        assertEquals("Alpha.\n\nBeta.\n", markdown);
    }

    @Test
    void synthPdfWithManyFootnotesMatchesGolden() throws IOException {
        byte[] pdf;
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/md-footnotes/input.pdf")) {
            pdf = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/md-footnotes/output.md")) {
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String actual;
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToMarkdown.convert(doc, out, PdfToDocx.Options.defaults());
            actual = out.toString(StandardCharsets.UTF_8);
        }
        assertEquals(expected, actual);
        assertEquals(240, definitions(actual).size());
    }
}
