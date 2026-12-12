package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Picture;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.StyleSheet;
import stirling.software.officeconvert.sink.SampleDocument;

class EpubWriterNotesPictureTest {

    private static final RunStyle BODY = SampleDocument.BODY;

    @Test
    void footnotePictureDoesNotCloseTheNotesEntry() throws IOException {
        byte[] png = png();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (EpubWriter writer = new EpubWriter(out, Pictures.COMPACT)) {
            StyleSheet styles = new StyleSheet(BODY);
            writer.begin(styles, new DocSink.HeaderFooterSet(List.of(), List.of(), List.of(), List.of(), false));
            var body = SampleDocument.paragraph("Body text with a note.");
            body.inlines.add(new Inline.FootnoteRef(1, "1", false, BODY));
            writer.block(body);
            Picture.MediaRef ref = writer.media(png, "png", 4, 2, "footnote-logo");
            var note = SampleDocument.paragraph("The note text.");
            note.inlines.add(new Inline.Image(new Picture(ref, 20, 10)));
            writer.footnote(1, List.of(note));
            writer.finish(SampleDocument.section(1), null, null, styles, "Title", "Author");
        }
        Map<String, byte[]> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                parts.put(e.getName(), zip.readAllBytes());
            }
        }
        byte[] notes = parts.get("OEBPS/text/notes.xhtml");
        assertNotNull(notes, parts.keySet().toString());
        String notesText = new String(notes, StandardCharsets.UTF_8);
        assertTrue(notesText.contains("id=\"fn-1\""), notesText);
        assertTrue(notesText.contains("src=\"../images/p1.png\""), notesText);
        byte[] picture = parts.get("OEBPS/images/p1.png");
        assertNotNull(picture, parts.keySet().toString());
        assertEquals(png.length, picture.length);
        String opf = new String(parts.get("OEBPS/content.opf"), StandardCharsets.UTF_8);
        assertTrue(opf.contains("text/notes.xhtml"), opf);
    }

    private static byte[] png() throws IOException {
        BufferedImage img = new BufferedImage(4, 2, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, 0xFF0000);
        img.setRGB(3, 1, 0x0000FF);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }
}
