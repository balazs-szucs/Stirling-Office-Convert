package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.Picture;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;

class EpubWriterTest {

    private static final RunStyle TEXT = new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false);

    private static Paragraph para(String text) {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text(text, TEXT, null, -1));
        return p;
    }

    private static byte[] png(Color color) throws IOException {
        BufferedImage img = new BufferedImage(4, 2, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, color.getRGB());
        img.setRGB(3, 1, color.getRGB());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static Section section() {
        Section s = new Section();
        s.pageWidth = 595;
        s.pageHeight = 842;
        s.marginLeft = 60;
        s.marginRight = 60;
        s.marginTop = 72;
        s.marginBottom = 72;
        s.columns.add(new float[] {475f, 15});
        return s;
    }

    /** A picture that only occurs in a footnote is first written to the ZIP while {@code writeNotes} renders the note. */
    @Test
    void pictureOnlyInAFootnoteIsWrittenToThePackage() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Map<String, byte[]> parts = new LinkedHashMap<>();
        try (EpubWriter w = new EpubWriter(out, Pictures.COMPACT)) {
            StyleSheet styles = new StyleSheet(TEXT);
            w.begin(styles, null);
            Paragraph body = para("Body text with a note");
            body.inlines.add(new Inline.FootnoteRef(1, "1", false, TEXT));
            w.block(body);

            Paragraph note = para("The note shows ");
            Picture.MediaRef ref = w.media(png(Color.GREEN), "png", 4, 2, "note-picture");
            note.inlines.add(new Inline.Image(new Picture(ref, 20, 10)));
            note.inlines.add(new Inline.Text(" a green mark.", TEXT, null, -1));
            w.footnote(1, List.of(note));

            w.finish(section(), null, new Numbering(), styles, "Notes book", "Tester");
        }

        try (var zip = new java.util.zip.ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (java.util.zip.ZipEntry e; (e = zip.getNextEntry()) != null;) {
                parts.put(e.getName(), zip.readAllBytes());
            }
        }

        assertEquals("mimetype", parts.keySet().iterator().next(), parts.keySet().toString());
        byte[] notes = parts.get("OEBPS/text/notes.xhtml");
        assertNotNull(notes, parts.keySet().toString());
        String notesText = new String(notes, StandardCharsets.UTF_8);
        assertTrue(notesText.contains("The note shows"), notesText);
        assertTrue(notesText.contains("a green mark."), notesText);

        List<String> images = parts.keySet().stream().filter(n -> n.startsWith("OEBPS/images/p")).toList();
        assertEquals(1, images.size(), parts.keySet().toString());
        String file = images.get(0).substring("OEBPS/".length());
        assertTrue(notesText.contains("src=\"../" + file + "\""), notesText);
        String opf = new String(parts.get("OEBPS/content.opf"), StandardCharsets.UTF_8);
        assertTrue(opf.contains("href=\"" + file + "\""), opf);
        assertTrue(opf.contains("href=\"text/notes.xhtml\""), opf);
    }
}
