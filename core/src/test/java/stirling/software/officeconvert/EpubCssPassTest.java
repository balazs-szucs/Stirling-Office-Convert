package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.html.EpubWriter;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.StyleSheet;

/**
 * A book built from dozens of chapters that share the same styles must still carry one rule per
 * style in its single style sheet, and chapters whose styles are unique must keep their own rules.
 * List marker spans must resolve to their labels in every chapter.
 */
class EpubCssPassTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN);
    private static final PDType1Font HELVETICA = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    private static final RunStyle NORMAL = new RunStyle("Times New Roman", 11, false, false, false, false, 0, -1, 0, false);
    private static final Pattern STYLE_RULE = Pattern.compile("(?m)^\\.(s-[A-Za-z0-9_-]+)\\{");
    private static final Pattern STYLE_REF = Pattern.compile("class=\"(s-[A-Za-z0-9_-]+)\"");
    private static final Pattern SPAN_STYLE = Pattern.compile("<span style=\"([^\"]+)\"");
    private static final Pattern CHAPTER_FILE = Pattern.compile("OEBPS/text/ch\\d+\\.xhtml");
    private static final Pattern MODIFIED = Pattern.compile("<meta property=\"dcterms:modified\">[^<]*</meta>");

    @TempDir Path dir;

    private static final String[] HEADING_WORDS = {
            "Alpha", "Bravo", "Charlie", "Delta", "Echo", "Foxtrot", "Golf", "Hotel", "India", "Juliett",
            "Kilo", "Lima", "Mike", "November", "Oscar", "Papa", "Quebec", "Romeo", "Sierra", "Tango",
            "Uniform", "Victor", "Whiskey", "Xray", "Yankee", "Zulu", "Amber", "Bronze", "Copper", "Denim"};

    static String headingTitle(int c) {
        int n = c - 1;
        return HEADING_WORDS[n % HEADING_WORDS.length] + " "
                + HEADING_WORDS[(n / HEADING_WORDS.length) % HEADING_WORDS.length] + " Guide";
    }

    // PDF whose every page is a chapter with the same heading and body looks, mixed runs and list-shaped lines.
    // Heading words differ per page so the lines are not mistaken for a running header.
    static void synthPdf(Path pdf, int chapters) throws IOException {
        Calendar fixed = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        fixed.clear();
        fixed.set(2024, Calendar.JANUARY, 2, 3, 4, 5);
        try (PDDocument doc = new PDDocument()) {
            PDDocumentInformation info = doc.getDocumentInformation();
            info.setTitle("Shared Styles Manual");
            info.setAuthor("Ops Team");
            info.setCreationDate(fixed);
            info.setModificationDate(fixed);
            for (int c = 1; c <= chapters; c++) {
                PDPage page = new PDPage(PDRectangle.LETTER);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    text(cs, BOLD, 24, 72, 700, headingTitle(c));
                    float y = 660;
                    for (int line = 1; line <= 12; line++, y -= 16) {
                        if (line % 3 == 0) {
                            String first = "Chapter " + c + " line " + line + " in another face ";
                            text(cs, HELVETICA, 12, 72, y, first);
                            text(cs, REGULAR, 12, 72 + HELVETICA.getStringWidth(first) / 1000 * 12, y,
                                    "closes the line.");
                        } else {
                            text(cs, REGULAR, 12, 72, y,
                                    "Chapter " + c + " body line " + line + " explains the steps & checks in order.");
                        }
                    }
                    for (int item = 1; item <= 3; item++, y -= 16) {
                        text(cs, REGULAR, 12, 72, y, "\u2022 Shared list item " + item + " in chapter " + c);
                    }
                }
            }
            doc.save(pdf.toFile());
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

    @Test
    void sharedStylesAcrossManyChaptersEmitOneRulePerStyle() throws IOException {
        Path pdf = dir.resolve("shared.pdf");
        synthPdf(pdf, 60);
        Path epub = dir.resolve("shared.epub");
        OfficeConvert.convert(pdf, epub);
        Map<String, byte[]> parts = unzip(Files.readAllBytes(epub));

        List<String> chapters = parts.keySet().stream().filter(n -> CHAPTER_FILE.matcher(n).matches()).sorted().toList();
        assertEquals(60, chapters.size(), parts.keySet().toString());
        for (int c = 1; c <= 60; c++) {
            String chapter = text(parts.get("OEBPS/text/ch" + c + ".xhtml"));
            assertTrue(chapter.contains(headingTitle(c)), "chapter " + c);
            assertTrue(chapter.contains("class=\"s-Heading1\""), "chapter " + c + ": " + chapter);
        }

        String css = text(parts.get("OEBPS/styles/book.css"));
        List<String> rules = new ArrayList<>();
        Matcher m = STYLE_RULE.matcher(css);
        while (m.find()) {
            rules.add(m.group(1));
        }
        assertEquals(rules.size(), new LinkedHashSet<>(rules).size(), "duplicate style rules in: " + css);
        assertTrue(rules.contains("s-Heading1"), css);

        Set<String> referenced = new LinkedHashSet<>();
        for (String name : chapters) {
            Matcher r = STYLE_REF.matcher(text(parts.get(name)));
            while (r.find()) {
                referenced.add(r.group(1));
            }
        }
        assertFalse(referenced.isEmpty());
        for (String cls : referenced) {
            assertTrue(rules.contains(cls), "no rule for referenced class " + cls + " in: " + css);
        }
    }

    @Test
    void uniqueStylesPerChapterStillEmitTheirOwnRules() throws IOException {
        Map<String, byte[]> parts = directBook(6, true, null);
        String css = text(parts.get("OEBPS/styles/book.css"));
        for (int c = 1; c <= 6; c++) {
            assertEquals(1, count(css, ".s-ChapterNote" + c + "{"), "chapter note " + c + " in: " + css);
            String chapter = text(parts.get("OEBPS/text/ch" + c + ".xhtml"));
            assertTrue(chapter.contains("class=\"s-ChapterNote" + c + "\""), "chapter " + c);
        }
        // the first chapter's note style reused in the last chapter stays a single rule
        assertEquals(1, count(css, ".s-Heading1{"));
        assertTrue(text(parts.get("OEBPS/text/ch6.xhtml")).contains("class=\"s-ChapterNote1\""));

        // run spans: six distinct chapter looks plus the one shared emph look, none merged together
        Set<String> spans = new LinkedHashSet<>();
        String shared = null;
        for (int c = 1; c <= 6; c++) {
            Matcher s = SPAN_STYLE.matcher(text(parts.get("OEBPS/text/ch" + c + ".xhtml")));
            List<String> inChapter = new ArrayList<>();
            while (s.find()) {
                spans.add(s.group(1));
                inChapter.add(s.group(1));
            }
            if (c == 1) {
                shared = inChapter.get(inChapter.size() - 1);
            } else {
                assertTrue(inChapter.contains(shared), "shared run style missing in chapter " + c);
            }
        }
        assertEquals(7, spans.size(), spans.toString());
    }

    @Test
    void listMarkupKeepsResolvedLabelsAcrossChapters() throws IOException {
        Numbering numbering = new Numbering();
        for (int c = 0; c < 3; c++) {
            Numbering.Instance decimal = numbering.create();
            decimal.definition.levels[0] = new Numbering.Level("decimal", "%1.", NORMAL, 0, 0);
            Numbering.Instance bullet = numbering.create();
            bullet.definition.levels[0] = new Numbering.Level("bullet", "\u2022", NORMAL, 0, 0);
        }
        Map<String, byte[]> parts = directBook(3, false, numbering);
        for (int c = 1; c <= 3; c++) {
            String chapter = text(parts.get("OEBPS/text/ch" + c + ".xhtml"));
            for (String label : List.of("1.", "2.", "3.")) {
                assertTrue(chapter.contains("<span class=\"marker\">" + label + " </span>"),
                        "chapter " + c + " label " + label + ": " + chapter);
            }
            assertEquals(2, count(chapter, "<span class=\"marker\">\u2022 </span>"), "chapter " + c);
            assertFalse(chapter.contains("\u0000"), "unresolved marker in chapter " + c);
        }
        assertEquals(1, count(text(parts.get("OEBPS/styles/book.css")), ".marker{"));
    }

    @Test
    void fixtureTrioMatchesConversion() throws IOException {
        byte[] input = resource("/synth/epub-css-pass/input.pdf");
        byte[] expected = resource("/synth/epub-css-pass/output.epub");
        Path pdf = dir.resolve("input.pdf");
        Files.write(pdf, input);
        Path epub = dir.resolve("converted.epub");
        OfficeConvert.convert(pdf, epub);

        Map<String, byte[]> want = unzip(expected);
        Map<String, byte[]> got = unzip(Files.readAllBytes(epub));
        assertEquals(want.keySet(), got.keySet());
        long chapters = want.keySet().stream().filter(n -> CHAPTER_FILE.matcher(n).matches()).count();
        assertTrue(chapters >= 50, "fixture chapters " + chapters);

        for (Map.Entry<String, byte[]> e : want.entrySet()) {
            String name = e.getKey();
            if (name.endsWith(".png") || name.endsWith(".jpg")) {
                continue;
            }
            String a = MODIFIED.matcher(text(e.getValue())).replaceAll("<meta property=\"dcterms:modified\">T</meta>");
            String b = MODIFIED.matcher(text(got.get(name))).replaceAll("<meta property=\"dcterms:modified\">T</meta>");
            assertEquals(a, b, name);
        }

        String css = text(want.get("OEBPS/styles/book.css"));
        List<String> rules = new ArrayList<>();
        Matcher m = STYLE_RULE.matcher(css);
        while (m.find()) {
            rules.add(m.group(1));
        }
        assertEquals(rules.size(), new LinkedHashSet<>(rules).size(), "duplicate rules in fixture css");
    }

    // Six chapters for the unique-styles control; three list chapters when numbered is supplied.
    private static Map<String, byte[]> directBook(int chapters, boolean uniqueStyles, Numbering numbering)
            throws IOException {
        RunStyle heading = new RunStyle("Arial", 24, true, false, false, false, 0, -1, 0, false);
        RunStyle emph = new RunStyle("Helvetica", 11, false, true, false, false, 0x802020, -1, 0, false);
        String[] fonts = {"Arial", "Helvetica", "Georgia", "Courier New", "Times New Roman", "Verdana"};
        StyleSheet styles = new StyleSheet(NORMAL);
        styles.use("Heading1", heading);
        if (uniqueStyles) {
            for (int c = 1; c <= chapters; c++) {
                RunStyle look = new RunStyle(fonts[c - 1], 11 + c, c % 2 == 0, c % 3 == 0, false, false,
                        0x101010 * c, -1, 0, false, 0.5f * c, 100, c % 2 != 0);
                styles.use("Chapter Note " + c + "!", look);
            }
        }
        if (numbering != null) {
            styles.use("ListParagraph", NORMAL);
        }
        List<Paragraph> blocks = new ArrayList<>();
        RunStyle firstNoteRun = null;
        for (int c = 1; c <= chapters; c++) {
            Paragraph h = para("Heading1", heading, "Chapter " + c + " Heading");
            blocks.add(h);
            if (uniqueStyles) {
                RunStyle noteRun = new RunStyle("Times New Roman", 9 + c, false, false, false, false,
                        0x111111 * c, -1, 0, false);
                if (c == 1) {
                    firstNoteRun = noteRun;
                }
                blocks.add(para("Chapter Note " + c + "!", noteRun, "Note text for chapter " + c + "."));
                Paragraph shared = para("Normal", NORMAL, "Plain run. ");
                shared.inlines.add(new Inline.Text("Shared emph run.", emph, null, 0));
                blocks.add(shared);
                if (c == chapters) {
                    blocks.add(para("Chapter Note 1!", firstNoteRun, "First chapter note reused here."));
                }
            } else {
                for (int i = 1; i <= 3; i++) {
                    Paragraph item = para("ListParagraph", NORMAL, "Decimal item " + i + " in chapter " + c);
                    item.list = new Paragraph.ListRef(2 * (c - 1) + 1, 0);
                    blocks.add(item);
                }
                for (int i = 1; i <= 2; i++) {
                    Paragraph item = para("ListParagraph", NORMAL, "Bullet item " + i + " in chapter " + c);
                    item.list = new Paragraph.ListRef(2 * (c - 1) + 2, 0);
                    blocks.add(item);
                }
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (EpubWriter writer = new EpubWriter(out, Pictures.COMPACT)) {
            writer.begin(styles, null);
            for (Paragraph block : blocks) {
                writer.block(block);
            }
            writer.finish(null, null, numbering, styles, "Direct Book", "Tester");
        }
        return unzip(out.toByteArray());
    }

    private static Paragraph para(String style, RunStyle run, String text) {
        Paragraph p = new Paragraph();
        p.style = style;
        p.inlines.add(new Inline.Text(text, run, null, 0));
        return p;
    }

    private static Map<String, byte[]> unzip(byte[] epub) throws IOException {
        Map<String, byte[]> parts = new LinkedHashMap<>();
        try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(new ByteArrayInputStream(epub))) {
            for (java.util.zip.ZipEntry e; (e = zip.getNextEntry()) != null;) {
                parts.put(e.getName(), zip.readAllBytes());
            }
        }
        return parts;
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = EpubCssPassTest.class.getResourceAsStream(name)) {
            assertTrue(in != null, "missing test resource " + name);
            return in.readAllBytes();
        }
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static int count(String haystack, String needle) {
        int found = 0;
        int at = 0;
        while ((at = haystack.indexOf(needle, at)) >= 0) {
            found++;
            at += needle.length();
        }
        return found;
    }
}
