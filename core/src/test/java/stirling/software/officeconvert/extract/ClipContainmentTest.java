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
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.junit.jupiter.api.Test;

// Clip containment, following pdf.js: the W flag is dropped by Q, a form
// starts with an empty path and leaves the caller's path untouched, and a
// new page starts with an empty path. Text clips (rendering mode 7) apply
// at ET and then live in the graphics state until Q or the form boundary.
class ClipContainmentTest {

    @Test
    void appliedClipEndsAtRestore() throws IOException {
        String content = "q 50 380 300 60 re W n "
                + "BT /F1 18 Tf 72 600 Td (Hidden) Tj ET Q "
                + "BT /F1 18 Tf 72 600 Td (Shown) Tj ET";
        assertEquals("Shown", read(page(content, null)));
    }

    @Test
    void pendingClipIsDroppedAtRestore() throws IOException {
        String content = "q 50 380 300 60 re W Q n "
                + "BT /F1 18 Tf 72 600 Td (Shown) Tj ET";
        assertEquals("Shown", read(page(content, null)));
    }

    @Test
    void pendingClipAppliesAfterSave() throws IOException {
        String content = "50 380 300 60 re W q n "
                + "BT /F1 18 Tf 72 600 Td (Hidden) Tj ET "
                + "BT /F1 18 Tf 72 400 Td (Shown) Tj ET";
        assertEquals("Shown", read(page(content, null)));
    }

    @Test
    void formPathDoesNotLeakIntoTheCaller() throws IOException {
        String shown = read(page("/Fm Do n BT /F1 18 Tf 72 600 Td (Shown) Tj ET", "50 380 300 60 re W"));
        assertEquals("Shown", shown);
    }

    @Test
    void formDoesNotConsumeTheCallersPath() throws IOException {
        String content = "50 380 300 60 re W /Fm Do n "
                + "BT /F1 18 Tf 72 600 Td (Hidden) Tj ET "
                + "BT /F1 18 Tf 72 400 Td (Shown) Tj ET";
        assertEquals("Shown", read(page(content, "100 600 m 200 600 l f")));
    }

    @Test
    void clipPathDoesNotLeakAcrossPages() throws IOException {
        try (PDDocument document = new PDDocument()) {
            document.addPage(pageIn(document, "50 380 300 60 re W"));
            document.addPage(pageIn(document, "n BT /F1 18 Tf 72 600 Td (Shown) Tj ET"));
            List<PageData> pages = read(document, 0, 1);
            assertEquals(2, pages.size());
            assertEquals("", joined(pages.get(0)));
            assertEquals("Shown", joined(pages.get(1)));
        }
    }

    @Test
    void textClipPaintedAfterItsTextObjectShows() throws IOException {
        String content = "q BT /F1 18 Tf 7 Tr 72 700 Td (ClipWord) Tj ET "
                + "1 0 0 rg 60 690 400 30 re f Q "
                + "BT /F1 12 Tf 0 Tr 72 600 Td (Body) Tj ET";
        String shown = visible(page(content, null));
        assertTrue(shown.contains("ClipWord"), shown);
        assertTrue(shown.contains("Body"), shown);
    }

    @Test
    void textClipEndsAtRestore() throws IOException {
        String content = "q BT /F1 18 Tf 7 Tr 72 700 Td (RestoredAway) Tj ET Q "
                + "1 0 0 rg 60 690 400 30 re f "
                + "BT /F1 12 Tf 0 Tr 72 600 Td (Body) Tj ET";
        String shown = visible(page(content, null));
        assertFalse(shown.contains("RestoredAway"), shown);
        assertTrue(shown.contains("Body"), shown);
    }

    @Test
    void textClipInsideAFormIsNotPaintedByTheCaller() throws IOException {
        String content = "/Fm Do 1 0 0 rg 60 690 400 30 re f "
                + "BT /F1 12 Tf 0 Tr 72 600 Td (Body) Tj ET";
        String shown = visible(page(content, "BT /F1 18 Tf 7 Tr 72 700 Td (FormSecret) Tj ET"));
        assertFalse(shown.contains("FormSecret"), shown);
        assertTrue(shown.contains("Body"), shown);
    }

    @Test
    void textClipIsPaintedThroughInsideAForm() throws IOException {
        String content = "BT /F1 18 Tf 7 Tr 72 700 Td (ParentClip) Tj ET /Fm Do "
                + "BT /F1 12 Tf 0 Tr 72 600 Td (Body) Tj ET";
        String shown = visible(page(content, "1 0 0 rg 60 690 400 30 re f"));
        assertTrue(shown.contains("ParentClip"), shown);
        assertTrue(shown.contains("Body"), shown);
    }

    private static PDDocument page(String content, String formContent) throws IOException {
        PDDocument document = new PDDocument();
        PDPage page = pageIn(document, content);
        if (formContent != null) {
            PDFormXObject form = new PDFormXObject(document);
            form.setBBox(new PDRectangle(0, 0, 612, 792));
            form.setResources(resources());
            try (OutputStream out = form.getCOSObject().createOutputStream()) {
                out.write(formContent.getBytes(StandardCharsets.US_ASCII));
            }
            page.getResources().put(COSName.getPDFName("Fm"), form);
        }
        document.addPage(page);
        return document;
    }

    private static PDPage pageIn(PDDocument document, String content) throws IOException {
        PDPage page = new PDPage(PDRectangle.LETTER);
        page.setResources(resources());
        PDStream stream = new PDStream(document);
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(stream);
        return page;
    }

    private static PDResources resources() {
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        return resources;
    }

    private static List<PageData> read(PDDocument document, int first, int last) throws IOException {
        List<PageData> pages = new ArrayList<>();
        new PageReader(document).read(first, last, false, pages::add);
        return pages;
    }

    private static String read(PDDocument document) throws IOException {
        return joined(read(document, 0, 0).getFirst());
    }

    private static String visible(PDDocument document) throws IOException {
        return read(document, 0, 0).getFirst().glyphs().stream()
                .sorted((a, b) -> Float.compare(a.baseline, b.baseline))
                .map(g -> g.text)
                .collect(Collectors.joining());
    }

    private static String joined(PageData page) {
        return Stream.concat(page.glyphs().stream(), page.hidden().stream())
                .sorted((a, b) -> Float.compare(a.baseline, b.baseline))
                .map(g -> g.text)
                .collect(Collectors.joining());
    }
}
