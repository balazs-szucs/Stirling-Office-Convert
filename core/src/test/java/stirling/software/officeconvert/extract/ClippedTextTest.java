package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.junit.jupiter.api.Test;

class ClippedTextTest {

    @Test
    void textOutsideTheClipIsNotRead() throws IOException {
        assertEquals("Shown", text(true, false));
    }

    @Test
    void textIsReadWithoutAClip() throws IOException {
        assertEquals("HiddenShown", text(false, false));
    }

    @Test
    void invisibleTextIsReadOutsideTheClip() throws IOException {
        assertEquals("HiddenShown", text(true, true));
    }

    @Test
    void clipWithoutAPathKeepsTheText() throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            page.setResources(resources);
            document.addPage(page);
            String content = "BT /F1 18 Tf 72 600 Td (Before) Tj ET\nW n\n0.9 g 72 500 20 20 re f 0 g\nBT /F1 18 Tf 72 400 Td (After) Tj ET\n";
            PDStream stream = new PDStream(document);
            try (OutputStream out = stream.createOutputStream()) {
                out.write(content.getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            assertEquals("BeforeAfter", read(document));
        }
    }

    @Test
    void curveFromTheCurrentPointShapesTheClip() throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            page.setResources(resources);
            document.addPage(page);
            String content = "100 100 m 100 500 500 500 v 500 100 l h W n\n"
                    + "BT /F1 10 Tf 126 337 Td (Q) Tj ET\nBT /F1 10 Tf 300 200 Td (Shown) Tj ET\n";
            PDStream stream = new PDStream(document);
            try (OutputStream out = stream.createOutputStream()) {
                out.write(content.getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            assertEquals("Shown", read(document));
        }
    }

    @Test
    void evenOddClipExcludesTheOverlap() throws IOException {
        String content = "100 400 300 200 re 200 450 100 100 re W* n\n"
                + "BT /F1 18 Tf 220 480 Td (Hole) Tj ET\nBT /F1 18 Tf 110 420 Td (Ring) Tj ET\n";
        String text = raw(content);
        assertFalse(text.contains("Hole"), text);
        assertTrue(text.contains("Ring"), text);
    }

    @Test
    void fillClipTextHidesLaterTextOutsideTheGlyphs() throws IOException {
        String content = "BT /F1 120 Tf 4 Tr 100 500 Td (O) Tj ET\n"
                + "BT /F1 12 Tf 0 Tr 125 538 Td (Hole) Tj ET\n"
                + "BT /F1 12 Tf 0 Tr 105 538 Td (I) Tj ET\n"
                + "BT /F1 12 Tf 0 Tr 300 500 Td (Far) Tj ET\n";
        String text = raw(content);
        assertTrue(text.contains("O"), text);
        assertTrue(text.contains("I"), text);
        assertFalse(text.contains("Hole"), text);
        assertFalse(text.contains("Far"), text);
    }

    @Test
    void strokeClipTextHidesLaterTextOutsideTheGlyphs() throws IOException {
        for (int mode : new int[] {5, 6}) {
            String content = "BT /F1 120 Tf " + mode + " Tr 100 500 Td (O) Tj ET\n"
                    + "BT /F1 12 Tf 0 Tr 125 538 Td (Hole) Tj ET\n"
                    + "BT /F1 12 Tf 0 Tr 300 500 Td (Far) Tj ET\n";
            String text = raw(content);
            assertFalse(text.contains("Hole"), mode + " Tr: " + text);
            assertFalse(text.contains("Far"), mode + " Tr: " + text);
        }
    }

    @Test
    void neitherClipTextHidesLaterTextOutsideTheGlyphs() throws IOException {
        String content = "BT /F1 120 Tf 7 Tr 100 500 Td (O) Tj ET\n"
                + "BT /F1 12 Tf 0 Tr 125 538 Td (Hole) Tj ET\n"
                + "BT /F1 12 Tf 0 Tr 300 500 Td (Far) Tj ET\n";
        String text = raw(content);
        assertFalse(text.contains("Hole"), text);
        assertFalse(text.contains("Far"), text);
    }

    @Test
    void textClipEndsWithItsGraphicsState() throws IOException {
        String content = "q BT /F1 120 Tf 4 Tr 100 500 Td (O) Tj ET\n"
                + "BT /F1 12 Tf 0 Tr 125 538 Td (Hole) Tj ET Q\n"
                + "BT /F1 12 Tf 0 Tr 300 500 Td (Far) Tj ET\n";
        String text = raw(content);
        assertFalse(text.contains("Hole"), text);
        assertTrue(text.contains("Far"), text);
    }

    private static String raw(String content) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            page.setResources(resources);
            document.addPage(page);
            PDStream stream = new PDStream(document);
            try (OutputStream out = stream.createOutputStream()) {
                out.write(content.getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            return read(document);
        }
    }

    private static String text(boolean clipped, boolean invisible) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.saveGraphicsState();
                if (clipped) {
                    content.addRect(50, 380, 300, 60);
                    content.clip();
                }
                write(content, 72, 600, "Hidden", invisible);
                write(content, 72, 400, "Shown", invisible);
                content.restoreGraphicsState();
            }
            return read(document);
        }
    }

    private static String read(PDDocument document) throws IOException {
        List<PageData> pages = new ArrayList<>();
        new PageReader(document).read(0, 0, false, pages::add);
        PageData page = pages.getFirst();
        return Stream.concat(page.glyphs().stream(), page.hidden().stream())
                .sorted((a, b) -> Float.compare(a.baseline, b.baseline))
                .map(g -> g.text)
                .collect(Collectors.joining());
    }

    private static void write(PDPageContentStream content, float x, float y, String text, boolean invisible)
            throws IOException {
        content.beginText();
        content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 18);
        if (invisible) {
            content.setRenderingMode(RenderingMode.NEITHER);
        }
        content.newLineAtOffset(x, y);
        content.showText(text);
        content.endText();
    }
}
