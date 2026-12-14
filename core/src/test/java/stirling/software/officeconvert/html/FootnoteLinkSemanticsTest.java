package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;

/** EPUB footnote references need epub:type="noteref" and notes need backlinks (pandoc #9851/#3149). */
class FootnoteLinkSemanticsTest {

    private static final RunStyle TEXT = new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false);

    private static Paragraph noted(String text, int id) {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text(text, TEXT, null, -1));
        p.inlines.add(new Inline.FootnoteRef(id, Integer.toString(id), false, TEXT));
        p.inlines.add(new Inline.Text(" continues.", TEXT, null, -1));
        p.sourceTop = 100;
        return p;
    }

    private static Paragraph note(String text) {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text(text, TEXT, null, -1));
        p.sourceTop = 100;
        return p;
    }

    private static Map<String, String> epub() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        EpubWriter w = new EpubWriter(out, Pictures.COMPACT);
        write(w);
        w.close();
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                parts.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parts;
    }

    private static void write(DocSink sink) throws IOException {
        StyleSheet styles = new StyleSheet(TEXT);
        sink.begin(styles, null);
        sink.block(noted("Body text GHNOTEONE", 1));
        sink.footnote(1, java.util.List.of(note("GHNOTETEXT alpha note.")));
        sink.finish(new Section(), null, new Numbering(), styles, "t", null);
    }

    @Test
    void epubFootnoteRefCarriesNoterefTypeAndNoteLinksBack() throws IOException {
        Map<String, String> parts = epub();
        String chapter = parts.values().stream().filter(s -> s.contains("GHNOTEONE")).findFirst().orElseThrow();
        String notes = parts.get("OEBPS/text/notes.xhtml");
        assertTrue(chapter.contains("epub:type=\"noteref\""), chapter);
        assertTrue(chapter.contains("href=\"notes.xhtml#fn-1\""), chapter);
        assertTrue(chapter.contains("id=\"fnref-1\""), chapter);
        assertTrue(notes.contains("epub:type=\"footnote\""), notes);
        assertTrue(notes.contains("GHNOTETEXT alpha note."), notes);
        assertTrue(notes.contains("epub:type=\"backlink\""), notes);
        assertTrue(notes.contains("href=\"ch1.xhtml#fnref-1\""), notes);
    }

    @Test
    void epubOrphanNoteWithoutAReferenceGetsNoDeadBacklink() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Map<String, String> parts = new LinkedHashMap<>();
        try (EpubWriter w = new EpubWriter(out, Pictures.COMPACT)) {
            StyleSheet styles = new StyleSheet(TEXT);
            w.begin(styles, null);
            w.block(noted("Body text GHNOTEONE", 1));
            w.footnote(1, java.util.List.of(note("GHNOTETEXT alpha note.")));
            w.footnote(9, java.util.List.of(note("GHNOTEORPHAN note without a reference.")));
            w.finish(new Section(), null, new Numbering(), styles, "t", null);
        }
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                parts.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        String notes = parts.get("OEBPS/text/notes.xhtml");
        assertTrue(notes.contains("GHNOTEORPHAN note without a reference."), notes);
        assertTrue(notes.contains("href=\"ch1.xhtml#fnref-1\""), notes);
        assertFalse(notes.contains("fnref-9"), notes);
    }

    @Test
    void htmlFootnoteNoteLinksBackWithoutEpubTypes() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (HtmlWriter w = new HtmlWriter(out, Pictures.COMPACT)) {
            StyleSheet styles = new StyleSheet(TEXT);
            w.begin(styles, null);
            w.block(noted("Body text GHNOTEONE", 1));
            w.footnote(1, java.util.List.of(note("GHNOTETEXT alpha note.")));
            Section s = new Section();
            s.pageWidth = 595;
            s.pageHeight = 842;
            s.marginLeft = 60;
            s.marginBottom = 72;
            s.marginTop = 72;
            s.marginRight = 60;
            s.columns.add(new float[] {475f, 15});
            w.finish(s, null, new Numbering(), styles, "t", null);
        }
        String html = out.toString(StandardCharsets.UTF_8);
        assertTrue(html.contains("href=\"#fn-1\""), html);
        assertTrue(html.contains("GHNOTETEXT alpha note."), html);
        assertTrue(html.contains("href=\"#fnref-1\""), html);
        assertFalse(html.contains("epub:type"), html);
    }
}
