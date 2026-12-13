package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.Picture;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.StyleSheet;

class EpubWriterTest {

    private static final RunStyle TEXT =
            new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false);

    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8Xw8AAwMCAO+ip1sAAAAASUVORK5CYII=");

    private static Paragraph para(String style, String text) {
        Paragraph p = new Paragraph();
        p.style = style;
        p.inlines.add(new Inline.Text(text, TEXT, null, -1));
        return p;
    }

    private static Paragraph blank() {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Break());
        return p;
    }

    private static Map<String, String> epub(Consumer<DocSink> body) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        StyleSheet styles = new StyleSheet(TEXT);
        try (EpubWriter w = new EpubWriter(out, Pictures.COMPACT)) {
            w.begin(styles, null);
            body.accept(w);
            w.finish(null, null, null, styles, "Probe Book", null);
        }
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) {
                if (e.getName().endsWith(".xhtml") || e.getName().endsWith(".opf")) {
                    parts.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        return parts;
    }

    private static void block(DocSink w, Paragraph p) {
        try {
            w.block(p);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> chapters(Map<String, String> parts) {
        return parts.keySet().stream().filter(n -> n.startsWith("OEBPS/text/")).sorted().toList();
    }

    private static String tocNav(Map<String, String> parts) {
        String nav = parts.get("OEBPS/nav.xhtml");
        return nav.substring(0, nav.indexOf("landmarks"));
    }

    @Test
    void aBlankOpeningParagraphStaysWithTheFirstChapter() throws IOException {
        Map<String, String> parts = epub(w -> {
            block(w, blank());
            block(w, para("Heading1", "Chapter One"));
            block(w, para("Normal", "Body of chapter one."));
            block(w, para("Heading1", "Chapter Two"));
            block(w, para("Normal", "Body of chapter two."));
        });
        assertEquals(List.of("OEBPS/text/ch1.xhtml", "OEBPS/text/ch2.xhtml"), chapters(parts));
        assertTrue(parts.get("OEBPS/text/ch1.xhtml").contains("<title>Chapter One</title>"),
                parts.get("OEBPS/text/ch1.xhtml"));
        assertTrue(parts.get("OEBPS/text/ch1.xhtml").contains("Body of chapter one."));
        assertFalse(tocNav(parts).contains(">Start</a>"), tocNav(parts));
    }

    @Test
    void anIntroParagraphStillOpensItsOwnChapter() throws IOException {
        Map<String, String> parts = epub(w -> {
            block(w, para("Normal", "A short introduction."));
            block(w, para("Heading1", "Chapter One"));
            block(w, para("Normal", "Body of chapter one."));
        });
        assertEquals(List.of("OEBPS/text/ch1.xhtml", "OEBPS/text/ch2.xhtml"), chapters(parts));
        assertTrue(parts.get("OEBPS/text/ch1.xhtml").contains("A short introduction."));
        assertTrue(parts.get("OEBPS/text/ch2.xhtml").contains("Body of chapter one."));
    }

    @Test
    void aPictureOnlyOpeningStillOpensItsOwnChapter() throws IOException {
        Map<String, String> parts = epub(w -> {
            try {
                Picture.MediaRef ref = w.media(PNG, "png", 1, 1, "opening-picture");
                Paragraph p = new Paragraph();
                p.inlines.add(new Inline.Image(new Picture(ref, 12, 12)));
                w.block(p);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            block(w, para("Heading1", "Chapter One"));
            block(w, para("Normal", "Body of chapter one."));
        });
        assertEquals(List.of("OEBPS/text/ch1.xhtml", "OEBPS/text/ch2.xhtml"), chapters(parts));
        assertTrue(parts.get("OEBPS/text/ch1.xhtml").contains("<img"));
        assertTrue(parts.get("OEBPS/text/ch2.xhtml").contains("Body of chapter one."));
    }

    @Test
    void backToBackHeadingsStillSplit() throws IOException {
        Map<String, String> parts = epub(w -> {
            block(w, para("Heading1", "Chapter One"));
            block(w, para("Heading1", "Chapter Two"));
            block(w, para("Normal", "Body of chapter two."));
        });
        assertEquals(List.of("OEBPS/text/ch1.xhtml", "OEBPS/text/ch2.xhtml"), chapters(parts));
        assertTrue(parts.get("OEBPS/text/ch1.xhtml").contains("Chapter One"));
        assertTrue(parts.get("OEBPS/text/ch2.xhtml").contains("Body of chapter two."));
    }
}
