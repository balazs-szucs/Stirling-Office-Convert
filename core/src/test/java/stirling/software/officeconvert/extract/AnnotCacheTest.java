package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationFreeText;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationHighlight;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationPopup;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationSquare;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationText;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToSvg;
import stirling.software.officeconvert.PdfToText;

/**
 * Annotation enumeration, normal-appearance resolution and missing-appearance generation are
 * shared per document: the glyph, graphics, widget, link and SVG passes over one document must
 * enumerate each page once, resolve each normal appearance once, and generate each missing
 * appearance once. Counts are asserted on the cache counters in {@link Annotations}; outputs
 * must be identical on every pass.
 */
class AnnotCacheTest {

    private static final int PAGES = 3;
    private static final int TEXT = 100;
    private static final int SQUARE = 60;
    private static final int FREE = 50;
    private static final int LINK = 30;
    private static final int POPUP = 10;
    private static final int WIDGET = 10;
    private static final int HIGHLIGHT = 10;
    private static final int PER_PAGE = TEXT + SQUARE + FREE + LINK + POPUP + WIDGET + HIGHLIGHT;
    private static final String[] BODY = {"alpha", "bravo", "charlie"};

    private static void reset() {
        Annotations.ENUMERATIONS.set(0);
        Annotations.APPEARANCE_RESOLUTIONS.set(0);
        Annotations.GENERATIONS.set(0);
    }

    private static long count(AtomicLong counter) {
        return counter.get();
    }

    @Test
    void extractPassesShareOneEnumerationAndAppearanceResolutionPerPage() throws Exception {
        byte[] pdf = bytes(synth());
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            reset();
            List<PageData> first = read(doc);
            assertEquals(PAGES, count(Annotations.ENUMERATIONS),
                    "one enumeration per page across glyph, graphics, widget and link passes");
            // Widgets resolve the normal appearance of drawn candidates only:
            // Text, Square, FreeText and Highlight annots (Link, Popup and Widget excluded earlier).
            assertEquals((long) PAGES * (TEXT + SQUARE + FREE + HIGHLIGHT),
                    count(Annotations.APPEARANCE_RESOLUTIONS));
            assertEquals(0, count(Annotations.GENERATIONS), "extract never generates appearances");
            // A second reader over the same document is a different consumer pass
            // (new layers, new collectors) sharing the same per-document cache.
            List<PageData> second = read(doc);
            assertEquals(PAGES, count(Annotations.ENUMERATIONS), "second pass enumerates nothing new");
            assertEquals((long) PAGES * (TEXT + SQUARE + FREE + HIGHLIGHT),
                    count(Annotations.APPEARANCE_RESOLUTIONS), "second pass resolves nothing new");
            assertEquals(summaries(first), summaries(second), "both passes produce identical page data");
            String text = PdfToText.text(doc, PdfToDocx.Options.defaults());
            for (String word : BODY) {
                assertTrue(text.contains(word + " page body text"), text);
            }
            assertEquals(PAGES, count(Annotations.ENUMERATIONS),
                    "the text consumer over the same document enumerates nothing new");
        }
    }

    private static List<PageData> read(PDDocument doc) throws IOException {
        List<PageData> pages = new ArrayList<>();
        new PageReader(doc).read(0, PAGES - 1, true, pages::add);
        return pages;
    }

    private static List<String> summaries(List<PageData> pages) {
        List<String> out = new ArrayList<>();
        for (PageData page : pages) {
            StringBuilder sb = new StringBuilder(page.index() + ":");
            for (Glyph g : page.glyphs()) {
                sb.append(g.text);
            }
            sb.append('|').append(page.links()).append('|').append(page.widgets());
            out.add(sb.toString());
        }
        return out;
    }

    @Test
    void widgetsAndLinksKeepLinkPopupExclusions() throws Exception {
        try (PDDocument doc = synth()) {
            PageReader reader = new PageReader(doc);
            List<PageData> pages = new ArrayList<>();
            reader.read(0, PAGES - 1, true, pages::add);
            for (PageData page : pages) {
                assertEquals(LINK, page.links().size(), "every link annot is an extracted link");
                // Widgets: the widget annots, plus notes for annots drawn with an appearance
                // (the highlights). AP-less Text, Square and FreeText annots draw nothing.
                long notes = page.widgets().stream().filter(PageData.Widget::note).count();
                long fields = page.widgets().stream().filter(w -> !w.note()).count();
                assertEquals(HIGHLIGHT, notes);
                assertEquals(WIDGET, fields);
            }
        }
    }

    @Test
    void svgGeneratesEachMissingAppearanceOncePerDocument() throws Exception {
        byte[] pdf = bytes(synth());
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            reset();
            String first = svg(doc);
            assertEquals(PAGES, count(Annotations.ENUMERATIONS));
            assertEquals((long) PAGES * (TEXT + SQUARE), count(Annotations.GENERATIONS),
                    "only Text and Square are generated by SVG; FreeText is the AP-less control");
            assertTrue(first.contains("https://example.com/0"), "link annots keep their target");
            assertFalse(first.contains("free 0-0"), "AP-less FreeText stays undrawn on main");
            String second = svg(doc);
            assertEquals(first, second, "second SVG pass over the same document is identical");
            assertEquals(PAGES, count(Annotations.ENUMERATIONS), "second pass enumerates nothing new");
            assertEquals((long) PAGES * (TEXT + SQUARE), count(Annotations.GENERATIONS),
                    "second pass generates nothing new");
        }
    }

    @Test
    void annotsAddedBetweenPassesAreEnumeratedAgain() throws Exception {
        try (PDDocument doc = Loader.loadPDF(bytes(synth()))) {
            reset();
            String first = svg(doc);
            assertFalse(first.contains("added.example.com"));
            long before = count(Annotations.ENUMERATIONS);
            PDAnnotationLink added = new PDAnnotationLink();
            added.setRectangle(new PDRectangle(500, 700, 540, 720));
            PDActionURI uri = new PDActionURI();
            uri.setURI("https://added.example.com/");
            added.setAction(uri);
            doc.getPage(0).getAnnotations().add(added);
            String second = svg(doc);
            assertTrue(second.contains("added.example.com/"), "the added annot is picked up again");
            assertEquals(before + 1, count(Annotations.ENUMERATIONS),
                    "only the changed page is re-enumerated");
        }
    }

    @Test
    void fixtureOutputMatchesGoldenText() throws Exception {
        byte[] pdf;
        try (InputStream in = getClass().getResourceAsStream("/synth/annot-cache/input.pdf")) {
            assertTrue(in != null, "synth fixture input.pdf");
            pdf = in.readAllBytes();
        }
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/annot-cache/output.txt")) {
            assertTrue(in != null, "synth fixture output.txt");
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            reset();
            String text = PdfToText.text(doc, PdfToDocx.Options.defaults());
            assertEquals(expected, text);
            assertEquals(doc.getNumberOfPages(), count(Annotations.ENUMERATIONS));
        }
    }

    private static String svg(PDDocument doc) throws IOException {
        StringBuilder all = new StringBuilder();
        for (int p = 0; p < doc.getNumberOfPages(); p++) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToSvg.writePage(doc, p, out, PdfToSvg.Options.defaults());
            all.append(out.toString(StandardCharsets.UTF_8));
        }
        return all.toString();
    }

    private static byte[] bytes(PDDocument doc) throws IOException {
        try (doc) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }

    static PDDocument synth() throws IOException {
        PDDocument doc = new PDDocument();
        for (int p = 0; p < PAGES; p++) {
            PDPage page = new PDPage(new PDRectangle(612, 792));
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(72, 720);
                cs.showText(BODY[p] + " page body text");
                cs.endText();
            }
            List<PDAnnotation> annots = new ArrayList<>(PER_PAGE);
            int i = 0;
            for (int k = 0; k < TEXT; k++, i++) {
                PDAnnotationText a = new PDAnnotationText();
                a.setRectangle(rect(i));
                a.setContents("note " + p + "-" + k);
                annots.add(a);
            }
            for (int k = 0; k < SQUARE; k++, i++) {
                PDAnnotationSquare a = new PDAnnotationSquare();
                a.setRectangle(rect(i));
                a.setColor(new PDColor(new float[] {1, 0, 0}, PDDeviceRGB.INSTANCE));
                a.setContents("square " + k);
                annots.add(a);
            }
            for (int k = 0; k < FREE; k++, i++) {
                PDAnnotationFreeText a = new PDAnnotationFreeText();
                a.setRectangle(rect(i));
                a.setContents("free " + p + "-" + k);
                annots.add(a);
            }
            for (int k = 0; k < LINK; k++, i++) {
                PDAnnotationLink a = new PDAnnotationLink();
                a.setRectangle(rect(i));
                PDActionURI uri = new PDActionURI();
                uri.setURI("https://example.com/" + k);
                a.setAction(uri);
                annots.add(a);
            }
            for (int k = 0; k < POPUP; k++, i++) {
                PDAnnotationPopup a = new PDAnnotationPopup();
                a.setRectangle(rect(i));
                a.setContents("popup " + k);
                annots.add(a);
            }
            for (int k = 0; k < WIDGET; k++, i++) {
                PDAnnotationWidget a = new PDAnnotationWidget();
                a.setRectangle(rect(i));
                a.getCOSObject().setItem(COSName.FT, COSName.TX);
                annots.add(a);
            }
            PDAppearanceStream sharedAp = highlightAp(doc, page);
            for (int k = 0; k < HIGHLIGHT; k++, i++) {
                PDAnnotationHighlight a = new PDAnnotationHighlight();
                a.setRectangle(rect(i));
                a.setColor(new PDColor(new float[] {1, 1, 0}, PDDeviceRGB.INSTANCE));
                a.setQuadPoints(new float[] {
                    rect(i).getLowerLeftX(), rect(i).getUpperRightY(),
                    rect(i).getUpperRightX(), rect(i).getUpperRightY(),
                    rect(i).getLowerLeftX(), rect(i).getLowerLeftY(),
                    rect(i).getUpperRightX(), rect(i).getLowerLeftY()});
                PDAppearanceDictionary ap = new PDAppearanceDictionary();
                ap.setNormalAppearance(sharedAp);
                a.setAppearance(ap);
                annots.add(a);
            }
            COSArray array = new COSArray();
            for (PDAnnotation a : annots) {
                array.add(a.getCOSObject());
            }
            page.getCOSObject().setItem(COSName.ANNOTS, array);
        }
        return doc;
    }

    private static PDRectangle rect(int i) {
        float x = 10 + (i % 50) * 11f;
        float y = 10 + (i / 50) * 11f;
        return new PDRectangle(x, y, x + 8, y + 8);
    }

    private static PDAppearanceStream highlightAp(PDDocument doc, PDPage page) throws IOException {
        PDStream stream = new PDStream(doc);
        try (var out = stream.createOutputStream()) {
            out.write("1 1 0 rg 0 0 8 8 re f".getBytes(StandardCharsets.UTF_8));
        }
        PDAppearanceStream ap = new PDAppearanceStream(stream.getCOSObject());
        ap.setBBox(new PDRectangle(0, 0, 8, 8));
        ap.setResources(page.getResources());
        return ap;
    }
}
