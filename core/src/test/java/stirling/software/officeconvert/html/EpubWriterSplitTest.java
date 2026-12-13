package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.StyleSheet;

/**
 * Chapter splitting in {@link EpubWriter}: the 150 KB cap is measured in
 * UTF-8 bytes (as readers and Calibre's flow-size limit measure files), so
 * CJK chapters split far sooner than their character count suggests, while
 * ASCII boundaries are unchanged. Title-only chapters (a heading with no
 * body before the next heading or the end) keep their own file, matching
 * Calibre's default EPUB output.
 */
class EpubWriterSplitTest {

    static final RunStyle TEXT = new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false);
    static final String WORDS = "the quick brown fox jumps over the lazy dog near the river bank "
            + "while the morning light turns the quiet hills a pale gold colour ";
    static final Pattern MARKER = Pattern.compile("MK\\d{4}");

    static String filler(int n) {
        StringBuilder sb = new StringBuilder(n + WORDS.length());
        while (sb.length() < n) {
            sb.append(WORDS);
        }
        return sb.substring(0, n);
    }

    static Paragraph para(String text, String style) {
        Paragraph p = new Paragraph();
        p.style = style;
        p.inlines.add(new Inline.Text(text, TEXT, null, -1));
        return p;
    }

    static Paragraph body(String marker, int n) {
        return para(marker + " " + filler(n), "Normal");
    }

    static void block(DocSink w, Paragraph p) {
        try {
            w.block(p);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Ordered chapter parts (ch1, ch2, ...) plus nav/opf, as raw XHTML text. */
    static Map<String, String> epub(Consumer<DocSink> body) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (EpubWriter w = new EpubWriter(out, Pictures.COMPACT)) {
            StyleSheet styles = new StyleSheet(TEXT);
            w.begin(styles, null);
            body.accept(w);
            w.finish(null, null, null, styles, "Split Probe", null);
        }
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) {
                parts.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parts;
    }

    static List<String> chapters(Map<String, String> parts) {
        return parts.keySet().stream().filter(n -> n.matches("OEBPS/text/ch\\d+\\.xhtml")).toList();
    }

    static String visible(String xhtml) {
        String t = xhtml.replaceAll("(?s)<head.*?</head>", "");
        t = t.replaceAll("(?s)<[^>]+>", " ");
        return t.replaceAll("\\s+", " ").strip();
    }

    static List<String> markers(String xhtml) {
        Matcher m = MARKER.matcher(visible(xhtml));
        List<String> out = new ArrayList<>();
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    /** Every marker 1..count appears exactly once, in order, across the parts. */
    static void assertAllMarkersOnceInOrder(Map<String, String> parts, int count) {
        List<String> all = new ArrayList<>();
        for (String ch : chapters(parts)) {
            all.addAll(markers(parts.get(ch)));
        }
        List<String> expected = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            expected.add(String.format("MK%04d", i));
        }
        assertEquals(expected, all);
    }

    @Test
    void cjkChapterSplitsOnUtf8BytesNotCharacters() throws IOException {
        // 400 paragraphs of 1,200 CJK chars: ~484k characters but ~1.45 MB
        // of UTF-8. Counting characters put ~124 paragraphs (~449 KB) in
        // each file, over Calibre's 260 KB flow-size cap; counting bytes
        // keeps every file near the 150 KB cap.
        String cjk = "机器学习模型在自然语言处理任务中取得了显著的进展研究人员通过大规模语料训练".repeat(40)
                .substring(0, 1200);
        Map<String, String> parts = epub(w -> {
            block(w, para("CJK Chapter", "Heading1"));
            for (int i = 1; i <= 400; i++) {
                block(w, para(String.format("MK%04d", i) + " " + cjk, "Normal"));
            }
        });
        List<String> ch = chapters(parts);
        assertTrue(ch.size() >= 9, "expected at least 9 byte-capped parts, got " + ch.size());
        for (String name : ch) {
            int bytes = parts.get(name).getBytes(StandardCharsets.UTF_8).length;
            assertTrue(bytes <= 160_000, name + " is " + bytes + " bytes");
        }
        assertAllMarkersOnceInOrder(parts, 400);
    }

    @Test
    void asciiChapterBoundaryIsUnchanged() throws IOException {
        // Pure-ASCII paragraphs measure the same in chars and bytes, so the
        // split still lands after the 115th paragraph (~151 KB of markup).
        Map<String, String> parts = epub(w -> {
            block(w, para("Just Over", "Heading1"));
            for (int i = 1; i <= 200; i++) {
                block(w, body(String.format("MK%04d", i), 1300));
            }
        });
        List<String> ch = chapters(parts);
        assertEquals(2, ch.size(), ch.toString());
        assertTrue(markers(parts.get(ch.get(0))).contains("MK0115"));
        assertFalse(markers(parts.get(ch.get(0))).contains("MK0116"));
        assertTrue(markers(parts.get(ch.get(1))).contains("MK0116"));
        assertAllMarkersOnceInOrder(parts, 200);
    }

    @Test
    void titleOnlyHeadingsKeepTheirOwnChapterFile() throws IOException {
        // Consecutive H1s and a trailing lone H1 produce heading-only
        // chapter files, as in Calibre's default EPUB output; the H2 that
        // follows the second divider stays in the divider's file (SOC files
        // split at H1 only).
        Map<String, String> parts = epub(w -> {
            block(w, para("Part One Divider", "Heading1"));
            block(w, para("Chapter 1 Opens", "Heading1"));
            for (int i = 1; i <= 5; i++) {
                block(w, body(String.format("MK%04d", i), 400));
            }
            block(w, para("Part Two Divider", "Heading1"));
            block(w, para("Chapter 2 Sub", "Heading2"));
            for (int i = 6; i <= 10; i++) {
                block(w, body(String.format("MK%04d", i), 400));
            }
            block(w, para("Trailing Lone Appendix", "Heading1"));
        });
        List<String> ch = chapters(parts);
        assertEquals(4, ch.size(), ch.toString());
        assertEquals("Part One Divider", visible(parts.get(ch.get(0))));
        assertEquals("Trailing Lone Appendix", visible(parts.get(ch.get(3))));
        assertTrue(visible(parts.get(ch.get(2))).contains("Part Two Divider Chapter 2 Sub"));
        assertTrue(parts.get("OEBPS/nav.xhtml").contains("href=\"text/ch1.xhtml#"), parts.get("OEBPS/nav.xhtml"));
        assertAllMarkersOnceInOrder(parts, 10);
    }
}
