package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;

/** A subset-tagged font, an undefined style and a defined-but-unused style must not leak into the book. */
class EpubStyleCleanupTest {

    private static final RunStyle NORMAL =
            new RunStyle("Georgia", 14, false, false, false, false, 0x333333, -1, 0, false);

    private static Map<String, String> book() throws Exception {
        StyleSheet styles = new StyleSheet(NORMAL);
        styles.use("Heading1", new RunStyle("Georgia", 24, true, false, false, false, 0, -1, 0, false));
        styles.use("UnusedMessy",
                new RunStyle("Comic Sans MS", 36, false, false, false, false, 0x0000FF, -1, 0, false));
        Paragraph spaced = para("Normal", "BodyAlpha messy spacing marker.",
                new RunStyle("ABCDEF+Georgia", 18, false, false, false, false, 0x0000FF, -1, 0, false));
        spaced.spaceBefore = 36;
        spaced.spaceAfter = 36;
        spaced.indentLeft = 72;
        spaced.indentFirst = 36;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (EpubWriter w = new EpubWriter(out, Pictures.COMPACT)) {
            w.begin(styles, null);
            w.block(para("Heading1", "Messy Heading Alpha", styles.get("Heading1").run()));
            w.block(spaced);
            w.block(para("GhostStyle", "BodyGamma ghost style marker.", NORMAL));
            w.finish(new Section(), null, new Numbering(), styles, "Messy", "FD382");
        }
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                parts.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parts;
    }

    private static Paragraph para(String style, String text, RunStyle run) {
        Paragraph p = new Paragraph();
        p.style = style;
        p.inlines.add(new Inline.Text(text, run, null, -1));
        return p;
    }

    @Test
    void subsetTaggedFontNamesAreStrippedToTheFamily() throws Exception {
        Map<String, String> parts = book();
        String chapter = parts.get("OEBPS/text/ch1.xhtml");
        String css = parts.get("OEBPS/styles/book.css");
        assertFalse(chapter.contains("ABCDEF+"), chapter);
        assertFalse(css.contains("ABCDEF+"), css);
        assertTrue(chapter.contains("font-family:'Georgia', serif"), chapter);
    }

    @Test
    void paragraphsInUndefinedStylesGetNoDanglingClass() throws Exception {
        Map<String, String> parts = book();
        String chapter = parts.get("OEBPS/text/ch1.xhtml");
        assertFalse(chapter.contains("GhostStyle"), chapter);
        assertFalse(chapter.contains("s-GhostStyle"), chapter);
        assertTrue(chapter.contains("BodyGamma ghost style marker."), chapter);
        assertTrue(chapter.contains("<p>BodyGamma"), chapter);
    }

    @Test
    void unusedStylesAreOmittedButUsedOnesAndSourceSpacingStay() throws Exception {
        Map<String, String> parts = book();
        String chapter = parts.get("OEBPS/text/ch1.xhtml");
        String css = parts.get("OEBPS/styles/book.css");
        assertFalse(css.contains("s-UnusedMessy"), css);
        assertFalse(css.contains("Comic Sans MS"), css);
        assertTrue(css.contains(".s-Heading1{"), css);
        assertTrue(chapter.contains("class=\"s-Heading1\""), chapter);
        // Source paragraph spacing is layout, not a style to strip: it stays inline.
        assertTrue(chapter.contains("margin-top:36pt"), chapter);
        assertTrue(chapter.contains("margin-left:72pt"), chapter);
        assertTrue(chapter.contains("text-indent:36pt"), chapter);
    }
}
