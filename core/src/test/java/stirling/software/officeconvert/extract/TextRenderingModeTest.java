package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

class TextRenderingModeTest {

    @Test
    void plainModesAreVisibleExceptNeither() throws IOException {
        assertEquals("Zero", text(bt(0, "Zero")));
        assertEquals("One", text("1 0 0 RG\n" + bt(1, "One")));
        assertEquals("Two", text(bt(2, "Two")));
        assertEquals("Four", text(bt(4, "Four")));
        assertEquals("Five", text("0 0 1 RG\n" + bt(5, "Five")));
        assertEquals("Six", text(bt(6, "Six")));
        PageData neither = page(bt(3, "Three"));
        assertEquals("", text(neither.glyphs().stream()));
        assertEquals("Three", text(neither.hidden().stream()));
    }

    @Test
    void strokeOnlyTextUsesTheStrokingColour() throws IOException {
        PageData page = page("1 0 0 RG\n" + bt(1, "One"));
        assertTrue(page.glyphs().stream().allMatch(g -> g.rgb == 0xFF0000));
    }

    @Test
    void neitherClipAloneStaysHidden() throws IOException {
        PageData page = page(bt(7, "Seven"));
        assertEquals("", text(page.glyphs().stream()));
        assertEquals("Seven", text(page.hidden().stream()));
    }

    @Test
    void neitherClipTakesTheColourOfTheFillThroughIt() throws IOException {
        PageData page = page(bt(7, "Clip") + "0 0 1 rg 90 380 300 120 re f\n");
        assertEquals("Clip", text(page.glyphs().stream()));
        assertTrue(page.glyphs().stream().allMatch(g -> g.rgb == 0x0000FF));
        assertEquals(0, page.graphics().fills().size());
    }

    @Test
    void fillClipTakesTheColourOfTheFillThroughIt() throws IOException {
        PageData page = page(bt(4, "Four") + "1 0 0 rg 90 380 300 120 re f\n");
        assertEquals("Four", text(page.glyphs().stream()));
        assertTrue(page.glyphs().stream().allMatch(g -> g.rgb == 0xFF0000),
                "fill through a fill-clip recolours the glyphs");
        assertEquals(0, page.graphics().fills().size(), "the fill is clipped to the glyphs, not a rectangle");
    }

    @Test
    void clipRestoredBeforeAnyFillStaysHidden() throws IOException {
        PageData page = page("q\n" + bt(7, "Gone") + "Q\n0 0 1 rg 90 380 300 120 re f\n" + bt(0, "After"));
        assertEquals("After", text(page.glyphs().stream()));
        assertEquals("Gone", text(page.hidden().stream()));
    }

    private static String bt(int mode, String word) {
        return "BT /F1 72 Tf 100 400 Td " + mode + " Tr (" + word + ") Tj ET\n";
    }

    private static String text(String content) throws IOException {
        return text(page(content).glyphs().stream());
    }

    private static String text(java.util.stream.Stream<Glyph> glyphs) {
        return glyphs.map(g -> g.text).collect(Collectors.joining());
    }

    private static PageData page(String content) throws IOException {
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
            List<PageData> pages = new ArrayList<>();
            new PageReader(document).read(0, 0, true, pages::add);
            return pages.getFirst();
        }
    }
}
