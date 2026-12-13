package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Fonts used only inside annotation appearances must be embedded like page fonts. Page
 * annotations (FreeText, Stamp, widget) already were, through {@code ContentGraph}; two widget
 * shapes were not: an appearance stream without its own Resources that resolves its font through
 * the AcroForm default resources (DR) lost its text as "undefined", and a widget reached only
 * through the AcroForm field tree (not listed in a page Annots) kept its unembedded font. The
 * synth trio in {@code synth/pdfa-annotfonts} is {@code input.pdf}, its conversion {@code
 * pdfa.pdf} and {@code README.txt}; regenerate it with {@code FD454_REGEN=1}.
 */
final class PdfaAnnotFontsTest {

    @TempDir Path tmp;

    @Test
    void annotationOnlyFontsAreEmbeddedAndTheirTextSurvives() throws Exception {
        Path in = resource("input.pdf");
        assertTrue(appearanceFonts(in).stream().noneMatch(EmbeddedFont::embedded),
                "synth input must start with unembedded annotation fonts: " + appearanceFonts(in));

        Path out = tmp.resolve("pdfa2b.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertEquals(PdfALevel.A2B, r.achievedLevel(), r.toString());
        assertTrue(r.warnings().stream().noneMatch(w -> w.contains("Removed content operators")),
                "no annotation text may be dropped as undefined: " + r.warnings());
        assertAnnotFontsEmbedded(out);
        assertAppearanceText(out, "FreeTextOnly");
        assertAppearanceText(out, "WidgetDRText");
        assertAppearanceText(out, "OrphanText");

        Map<String, Integer> failed = new TreeMap<>();
        assertTrue(Conformance.compliant(out, PdfALevel.A2B, failed), "veraPDF failed: " + failed);
    }

    @Test
    void trioPdfaPdfIsCompliant() throws Exception {
        Path trio = resource("pdfa.pdf");
        assertAnnotFontsEmbedded(trio);
        assertAppearanceText(trio, "FreeTextOnly");
        assertAppearanceText(trio, "WidgetDRText");
        assertAppearanceText(trio, "OrphanText");
        Map<String, Integer> failed = new TreeMap<>();
        assertTrue(Conformance.compliant(trio, PdfALevel.A2B, failed), "veraPDF failed: " + failed);
    }

    @Test
    void widgetWithoutResourcesStillResolvesThroughThePageWhenThereIsNoDR() throws Exception {
        Path in = tmp.resolve("page-font-widget.pdf");
        buildPageFontWidget(in);
        Path out = tmp.resolve("page-font-widget-pdfa.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertEquals(PdfALevel.A2B, r.achievedLevel(), r.toString());
        assertAppearanceText(out, "PageFontWidget");
        assertTrue(appearanceFonts(out).stream()
                .anyMatch(f -> f.baseFont().endsWith("+Times-Roman") && f.embedded()),
                "page-resource widget font must be embedded: " + appearanceFonts(out));
        Map<String, Integer> failed = new TreeMap<>();
        assertTrue(Conformance.compliant(out, PdfALevel.A2B, failed), "veraPDF failed: " + failed);
    }

    @Test
    void regenerateTrio() throws Exception {
        if (!Boolean.getBoolean("fd454.regen") && !"1".equals(System.getenv("FD454_REGEN"))) {
            return;
        }
        Path dir = Path.of("src/test/resources/synth/pdfa-annotfonts");
        Files.createDirectories(dir);
        Path in = buildInput(dir.resolve("input.pdf"));
        PdfToPdfA.convert(in, dir.resolve("pdfa.pdf"), PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
    }

    // ---- assertions over every appearance stream: page Annots plus the AcroForm field tree ----

    private record EmbeddedFont(String baseFont, boolean embedded) {}

    private static void assertAnnotFontsEmbedded(Path pdf) throws Exception {
        List<EmbeddedFont> fonts = appearanceFonts(pdf);
        assertTrue(!fonts.isEmpty(), "no annotation appearance fonts found in " + pdf);
        for (EmbeddedFont f : fonts) {
            assertTrue(f.embedded(), "annotation font stayed unembedded: " + f.baseFont() + " in " + fonts);
        }
        for (String suffix : List.of("+Times-Roman", "+Courier-Bold", "+Times-Bold")) {
            assertTrue(fonts.stream().anyMatch(f -> f.baseFont().endsWith(suffix)),
                    "missing embedded annotation font *" + suffix + " in " + fonts);
        }
    }

    private static List<EmbeddedFont> appearanceFonts(Path pdf) throws Exception {
        List<EmbeddedFont> out = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            for (COSStream ap : appearanceStreams(d)) {
                COSDictionary res = ContentGraph.dict(ap.getDictionaryObject(COSName.RESOURCES));
                COSDictionary fonts = res == null ? null : ContentGraph.dict(res.getDictionaryObject(COSName.FONT));
                if (fonts == null) {
                    continue;
                }
                for (COSName name : fonts.keySet()) {
                    COSDictionary font = ContentGraph.dict(fonts.getDictionaryObject(name));
                    if (font != null) {
                        out.add(new EmbeddedFont(String.valueOf(font.getNameAsString(COSName.BASE_FONT)),
                                embedded(font)));
                    }
                }
            }
        }
        return out;
    }

    private static boolean embedded(COSDictionary font) {
        List<COSDictionary> descriptors = new ArrayList<>();
        COSArray descendants = ContentGraph.array(font.getDictionaryObject(COSName.DESCENDANT_FONTS));
        if (descendants != null && descendants.size() > 0) {
            COSDictionary cid = ContentGraph.dict(descendants.getObject(0));
            if (cid != null) {
                descriptors.add(ContentGraph.dict(cid.getDictionaryObject(COSName.FONT_DESC)));
            }
        } else {
            descriptors.add(ContentGraph.dict(font.getDictionaryObject(COSName.FONT_DESC)));
        }
        for (COSDictionary fd : descriptors) {
            if (fd != null && (fd.getDictionaryObject(COSName.FONT_FILE) != null
                    || fd.getDictionaryObject(COSName.FONT_FILE2) != null
                    || fd.getDictionaryObject(COSName.FONT_FILE3) != null)) {
                return true;
            }
        }
        return false;
    }

    private static void assertAppearanceText(Path pdf, String text) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            for (COSStream ap : appearanceStreams(d)) {
                String decoded = new String(Decoded.bytes(ap, 1L << 20, "appearance"),
                        StandardCharsets.ISO_8859_1);
                if (decoded.contains("(" + text + ")")) {
                    return;
                }
            }
        }
        throw new AssertionError("appearance text not found: " + text);
    }

    private static List<COSStream> appearanceStreams(PDDocument doc) throws Exception {
        List<COSStream> out = new ArrayList<>();
        for (PDPage page : doc.getPages()) {
            COSArray annots = ContentGraph.array(page.getCOSObject().getDictionaryObject(COSName.ANNOTS));
            if (annots == null) {
                continue;
            }
            for (int i = 0; i < annots.size(); i++) {
                COSDictionary a = ContentGraph.dict(annots.getObject(i));
                if (a != null) {
                    collectAppearances(a, out);
                }
            }
        }
        COSDictionary acro = ContentGraph.dict(
                doc.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.ACRO_FORM));
        if (acro != null) {
            Deque<COSDictionary> todo = new ArrayDeque<>();
            push(ContentGraph.array(acro.getDictionaryObject(COSName.FIELDS)), todo);
            Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            while (!todo.isEmpty()) {
                COSDictionary field = todo.pop();
                if (!seen.add(field)) {
                    continue;
                }
                collectAppearances(field, out);
                push(ContentGraph.array(field.getDictionaryObject(COSName.KIDS)), todo);
            }
        }
        return out;
    }

    private static void push(COSArray array, Deque<COSDictionary> todo) {
        if (array == null) {
            return;
        }
        for (int i = 0; i < array.size(); i++) {
            COSDictionary d = ContentGraph.dict(array.getObject(i));
            if (d != null) {
                todo.push(d);
            }
        }
    }

    private static void collectAppearances(COSDictionary annot, List<COSStream> out) {
        COSDictionary ap = ContentGraph.dict(annot.getDictionaryObject(COSName.AP));
        if (ap == null) {
            return;
        }
        for (COSName key : List.of(COSName.N, COSName.R, COSName.D)) {
            COSBase v = ap.getDictionaryObject(key);
            if (v instanceof COSStream s && !out.contains(s)) {
                out.add(s);
            } else if (v instanceof COSDictionary states) {
                for (COSName state : states.keySet()) {
                    if (states.getDictionaryObject(state) instanceof COSStream s && !out.contains(s)) {
                        out.add(s);
                    }
                }
            }
        }
    }

    // ---- synth input: page text plus three annotation-only fonts, none embedded ----

    static Path buildInput(Path in) throws Exception {
        if (in.getParent() != null) {
            Files.createDirectories(in.getParent());
        }
        try (PDDocument d = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            d.addPage(page);
            PDResources pageRes = new PDResources();
            pageRes.put(COSName.getPDFName("FPage"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            page.setResources(pageRes);
            try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(72, 700);
                cs.showText("PageText");
                cs.endText();
            }

            COSArray annots = new COSArray();

            // FreeText whose appearance stream carries its own unembedded Times-Roman.
            COSDictionary freeText = annot(new PDRectangle(72, 600, 272, 640));
            freeText.setName(COSName.SUBTYPE, "FreeText");
            freeText.setString(COSName.CONTENTS, "FreeTextOnly");
            freeText.setItem(COSName.AP, appearance(d, stream(d,
                    "BT /FAnnot 12 Tf 4 4 Td (FreeTextOnly) Tj ET",
                    resourcesWithFont("FAnnot", Standard14Fonts.FontName.TIMES_ROMAN))));
            annots.add(freeText);

            // Text widget (kid in Annots) whose appearance has no Resources; its Courier-Bold
            // is the AcroForm DR entry /FWidget.
            COSDictionary widgetField = new COSDictionary();
            widgetField.setName(COSName.FT, "Tx");
            widgetField.setString(COSName.T, "widget1");
            widgetField.setString(COSName.V, "WidgetDRText");
            widgetField.setString(COSName.DA, "/FWidget 12 Tf 0 g");
            COSDictionary widget = annot(new PDRectangle(72, 540, 272, 580));
            widget.setName(COSName.SUBTYPE, "Widget");
            widget.setItem(COSName.PARENT, widgetField);
            widget.setItem(COSName.AP, appearance(d, stream(d,
                    "BT /FWidget 12 Tf 4 4 Td (WidgetDRText) Tj ET", null)));
            COSArray widgetKids = new COSArray();
            widgetKids.add(widget);
            widgetField.setItem(COSName.KIDS, widgetKids);
            annots.add(widget);

            // Orphan widget: a field kid with its own Times-Bold appearance, deliberately not
            // listed in the page Annots, so only the field tree reaches it.
            COSDictionary orphanField = new COSDictionary();
            orphanField.setName(COSName.FT, "Tx");
            orphanField.setString(COSName.T, "orphan1");
            orphanField.setString(COSName.V, "OrphanText");
            COSDictionary orphan = annot(new PDRectangle(72, 480, 272, 520));
            orphan.setName(COSName.SUBTYPE, "Widget");
            orphan.setItem(COSName.PARENT, orphanField);
            orphan.setItem(COSName.AP, appearance(d, stream(d,
                    "BT /FOrphan 12 Tf 4 4 Td (OrphanText) Tj ET",
                    resourcesWithFont("FOrphan", Standard14Fonts.FontName.TIMES_BOLD))));
            COSArray orphanKids = new COSArray();
            orphanKids.add(orphan);
            orphanField.setItem(COSName.KIDS, orphanKids);

            page.getCOSObject().setItem(COSName.ANNOTS, annots);

            COSDictionary acro = new COSDictionary();
            acro.setItem(COSName.DR, resourcesWithFont("FWidget", Standard14Fonts.FontName.COURIER_BOLD));
            COSArray fields = new COSArray();
            fields.add(widgetField);
            fields.add(orphanField);
            acro.setItem(COSName.FIELDS, fields);
            d.getDocumentCatalog().getCOSObject().setItem(COSName.ACRO_FORM, acro);

            try (OutputStream o = Files.newOutputStream(in)) {
                d.save(o);
            }
        }
        return in;
    }

    private static void buildPageFontWidget(Path in) throws Exception {
        try (PDDocument d = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            d.addPage(page);
            PDResources pageRes = new PDResources();
            pageRes.put(COSName.getPDFName("FPage"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            pageRes.put(COSName.getPDFName("FAnnot"), new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN));
            page.setResources(pageRes);
            try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(72, 700);
                cs.showText("PageText");
                cs.endText();
            }
            COSDictionary widget = annot(new PDRectangle(72, 600, 272, 640));
            widget.setName(COSName.SUBTYPE, "Widget");
            widget.setName(COSName.FT, "Tx");
            widget.setString(COSName.T, "field1");
            widget.setString(COSName.V, "PageFontWidget");
            widget.setItem(COSName.AP, appearance(d, stream(d,
                    "BT /FAnnot 12 Tf 4 4 Td (PageFontWidget) Tj ET", null)));
            COSArray annots = new COSArray();
            annots.add(widget);
            page.getCOSObject().setItem(COSName.ANNOTS, annots);
            COSDictionary acro = new COSDictionary();
            COSArray fields = new COSArray();
            fields.add(widget);
            acro.setItem(COSName.FIELDS, fields);
            d.getDocumentCatalog().getCOSObject().setItem(COSName.ACRO_FORM, acro);
            try (OutputStream o = Files.newOutputStream(in)) {
                d.save(o);
            }
        }
    }

    private static COSDictionary annot(PDRectangle rect) {
        COSDictionary a = new COSDictionary();
        a.setItem(COSName.TYPE, COSName.ANNOT);
        a.setItem(COSName.RECT, rect.getCOSArray());
        a.setInt(COSName.F, 4);
        return a;
    }

    private static COSDictionary appearance(PDDocument d, COSStream normal) {
        COSDictionary ap = new COSDictionary();
        ap.setItem(COSName.N, normal);
        return ap;
    }

    private static COSStream stream(PDDocument d, String content, COSDictionary resources) throws Exception {
        COSStream s = d.getDocument().createCOSStream();
        s.setItem(COSName.TYPE, COSName.XOBJECT);
        s.setItem(COSName.SUBTYPE, COSName.FORM);
        s.setItem(COSName.BBOX, new PDRectangle(0, 0, 200, 40).getCOSArray());
        if (resources != null) {
            s.setItem(COSName.RESOURCES, resources);
        }
        try (OutputStream o = s.createOutputStream()) {
            o.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        return s;
    }

    private static COSDictionary resourcesWithFont(String name, Standard14Fonts.FontName fontName) {
        COSDictionary res = new COSDictionary();
        COSDictionary fonts = new COSDictionary();
        fonts.setItem(COSName.getPDFName(name), new PDType1Font(fontName).getCOSObject());
        res.setItem(COSName.FONT, fonts);
        return res;
    }

    private Path resource(String name) throws Exception {
        Path copy = tmp.resolve(name);
        try (var streamIn = getClass().getResourceAsStream("/synth/pdfa-annotfonts/" + name)) {
            assertNotNull(streamIn, "missing test resource synth/pdfa-annotfonts/" + name);
            Files.copy(streamIn, copy);
        }
        return copy;
    }
}
