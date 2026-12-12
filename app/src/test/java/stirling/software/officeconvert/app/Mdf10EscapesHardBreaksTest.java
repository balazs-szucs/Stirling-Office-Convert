package stirling.software.officeconvert.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.OfficeConvert;
import stirling.software.officeconvert.topdf.OfficeToPdf;

class Mdf10EscapesHardBreaksTest {

    @TempDir
    Path dir;

    private static final OfficeToPdf.Options OPTIONS = OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2));

    private record Out(String pdfText, String docx, String rels, String html) {}

    private Out convert(String name, String markdown) throws IOException {
        Path in = dir.resolve(name + ".md");
        Files.writeString(in, markdown, StandardCharsets.UTF_8);
        Path pdf = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, pdf, OPTIONS);
        String pdfText;
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            pdfText = new PDFTextStripper().getText(doc);
        }
        Path docxFile = dir.resolve(name + ".docx");
        OfficeConvert.convert(pdf, docxFile, OfficeConvert.Format.DOCX, OfficeConvert.Settings.defaults());
        String docx = "";
        String rels = "";
        try (ZipFile zip = new ZipFile(docxFile.toFile())) {
            var entry = zip.getEntry("word/document.xml");
            if (entry != null) {
                docx = new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
            }
            var rel = zip.getEntry("word/_rels/document.xml.rels");
            if (rel != null) {
                rels = new String(zip.getInputStream(rel).readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        Path htmlFile = dir.resolve(name + ".html");
        OfficeConvert.convert(pdf, htmlFile, OfficeConvert.Format.HTML, OfficeConvert.Settings.defaults());
        return new Out(pdfText, docx, rels, Files.readString(htmlFile, StandardCharsets.UTF_8));
    }

    private static String text(String docxXml) {
        Matcher m = Pattern.compile("<w:t[^>]*>(.*?)</w:t>").matcher(docxXml);
        StringBuilder b = new StringBuilder();
        while (m.find()) {
            b.append(m.group(1));
        }
        return b.toString().replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
    }

    private static int breaks(String docxXml) {
        return docxXml.split("<w:br/>", -1).length - 1;
    }

    private static String paragraphWith(String docxXml, String needle) {
        Matcher m = Pattern.compile("<w:p(?: [^>]*)?>.*?</w:p>").matcher(docxXml);
        while (m.find()) {
            if (text(m.group()).contains(needle)) {
                return m.group();
            }
        }
        return "";
    }

    @Test
    void twoSpaceAndBackslashHardBreaksBecomeBreaksNotSplitsOrSpaces() throws IOException {
        Out out = convert("hard", "Lead paragraph words here.\n\nfoo  \nbaz\n\nalpha\\\nbeta\n\nTail paragraph.\n");
        assertTrue(out.pdfText().contains("foo\n"), out.pdfText());
        assertTrue(out.pdfText().contains("baz"), out.pdfText());
        assertEquals(2, breaks(out.docx()), out.docx());
        assertTrue(breaks(paragraphWith(out.docx(), "foo")) > 0, out.docx());
        assertTrue(text(paragraphWith(out.docx(), "foo")).contains("baz"), out.docx());
        assertTrue(paragraphWith(out.docx(), "alpha").contains("<w:br/>"), out.docx());
        assertTrue(out.html().contains("<br>"), out.html());
    }

    @Test
    void softLineBreakStaysASpace() throws IOException {
        Out out = convert("soft", "Lead paragraph words here.\n\nfoo\nbaz\n\nTail paragraph.\n");
        assertEquals(0, breaks(out.docx()), out.docx());
        assertTrue(text(paragraphWith(out.docx(), "foo")).contains("baz"), out.docx());
        assertFalse(out.html().contains("<br>"), out.html());
    }

    @Test
    void hardBreaksInListsQuotesAndEmphasis() throws IOException {
        String md = "Lead paragraph words here.\n\n- item one\\\n  item continued\n\n> quoted words  \n> span here\n\n"
                + "*emph foo\\\nbar*\n\nTail paragraph.\n";
        Out out = convert("containers", md);
        assertTrue(out.pdfText().contains("item one"), out.pdfText());
        assertEquals(3, breaks(out.docx()), out.docx());
        assertTrue(paragraphWith(out.docx(), "item one").contains("<w:br/>"), out.docx());
        assertTrue(paragraphWith(out.docx(), "quoted").contains("<w:br/>"), out.docx());
        assertTrue(paragraphWith(out.docx(), "emph foo").contains("<w:br/>"), out.docx());
    }

    @Test
    void backslashEscapesOfPunctuationSurviveEveryTarget() throws IOException {
        String md = "\\*not emph* and \\[not a link](/foo) 1\\. not a list \\# not a heading \\&ouml; \\a \\3\n\n"
                + "Second paragraph here.\n";
        Out out = convert("escapes", md);
        for (String literal : new String[] {"*not emph*", "[not a link](/foo)", "1. not a list", "# not a heading",
                "&ouml;", "\\a \\3"}) {
            assertTrue(out.pdfText().contains(literal), literal + " in pdf: " + out.pdfText());
            assertTrue(text(out.docx()).contains(literal), literal + " in docx: " + text(out.docx()));
        }
    }

    @Test
    void escapesDoNotWorkInCodeSpansOrFencesButWorkInLinkDestinations() throws IOException {
        String md = "`` \\[\\` `` and `code\\\nspan`\n\n[foo](https://example.com/bar\\* \"ti\\*tle\") "
                + "<https://example.com?find=\\*>\n\n```\n\\[\\]\nfoo\\\nbar\n```\n";
        Out out = convert("code", md);
        assertTrue(text(out.docx()).contains("\\[\\`"), text(out.docx()));
        assertTrue(text(out.docx()).contains("code\\ span"), text(out.docx()));
        assertTrue(text(out.docx()).contains("\\[\\]"), text(out.docx()));
        assertTrue(text(out.docx()).contains("foo\\"), text(out.docx()));
        assertEquals(0, breaks(paragraphWith(out.docx(), "code")), out.docx());
        assertTrue(out.rels().contains("https://example.com/bar*"), out.rels());
        assertTrue(out.rels().contains("https://example.com?find=%5C*"), out.rels());
        assertTrue(out.html().contains("href=\"https://example.com/bar*\""), out.html());
    }

    @Test
    void backslashAtParagraphEndStaysLiteralAndTwoSpacesAddNoBreak() throws IOException {
        Out out = convert("eop", "Lead paragraph words here.\n\nfoo\\\n\nbar  \n\nTail paragraph.\n");
        assertTrue(text(out.docx()).contains("foo\\"), text(out.docx()));
        assertEquals(0, breaks(out.docx()), out.docx());
    }
}
