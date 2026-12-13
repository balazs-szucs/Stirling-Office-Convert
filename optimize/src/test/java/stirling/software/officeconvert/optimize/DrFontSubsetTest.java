package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.apache.fontbox.ttf.GlyphData;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * AcroForm default-resource (DR) fonts and field widget fonts in the optimizer. A font
 * the DR merely names (no widget appearance shows its glyphs) stays whole for text a user has
 * yet to enter; a DR font whose glyphs a widget appearance actually shows is subset to exactly
 * those glyphs, whether the appearance carries its own Resources or resolves font names through
 * the DR, and an orphan widget reached only through the field tree is treated the same. The
 * synth trio in {@code synth/dr-subset} is {@code input.pdf}, its optimized {@code output.pdf}
 * and {@code README.txt}; regenerate it with {@code FD629_REGEN=1}.
 */
final class DrFontSubsetTest {

    @TempDir
    Path tmp;

    @Test
    void drAndWidgetFontsAreSubsetToTheGlyphsTheirWidgetsShow() throws Exception {
        Path in = resource("input.pdf");
        assertWhole(in);
        Path out = tmp.resolve("optimized.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertSubset(out);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertEquals("PageText", new PDFTextStripper().getText(d).strip());
        }
    }

    @Test
    void trioOutputPdfHasTheSubsetDrAndWidgetFonts() throws Exception {
        assertSubset(resource("output.pdf"));
    }

    @Test
    void aDrFontNoAppearanceShowsStaysWhole() throws Exception {
        Path in = tmp.resolve("dr-no-appearance.pdf");
        buildDrOnlyWithoutAppearance(in);
        Path out = tmp.resolve("dr-no-appearance-out.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().alwaysRewrite(true));
        List<TrueTypeFont> fonts = type0Programs(out);
        assertEquals(1, fonts.size());
        try (TrueTypeFont kept = fonts.get(0)) {
            assertTrue(outlined(kept, 'Z'), "a DR font that shows no glyphs must stay whole");
            assertTrue(outlined(kept, 'W'));
        }
    }

    @Test
    void regenerateTrio() throws Exception {
        if (!Boolean.getBoolean("fd629.regen") && !"1".equals(System.getenv("FD629_REGEN"))) {
            return;
        }
        Path dir = Path.of("src/test/resources/synth/dr-subset");
        Files.createDirectories(dir);
        Path in = buildInput(dir.resolve("input.pdf"));
        PdfOptimizer.optimize(in, dir.resolve("output.pdf"),
                PdfOptimizer.Options.defaults().alwaysRewrite(true));
    }

    // ---- assertions by glyph signature over every Type0 program in the file ----

    private void assertWhole(Path pdf) throws Exception {
        List<TrueTypeFont> fonts = type0Programs(pdf);
        assertEquals(3, fonts.size(), "expected one program per embedded font in " + pdf);
        for (TrueTypeFont kept : fonts) {
            try (kept) {
                assertTrue(outlined(kept, 'Z'), "synth input fonts must start whole in " + pdf);
            }
        }
    }

    private void assertSubset(Path pdf) throws Exception {
        List<TrueTypeFont> fonts = type0Programs(pdf);
        assertEquals(3, fonts.size(), "expected one program per embedded font in " + pdf);
        boolean page = false;
        boolean widget = false;
        boolean gadget = false;
        for (TrueTypeFont kept : fonts) {
            try (kept) {
                assertFalse(outlined(kept, 'Z'), "unused glyph kept in " + pdf);
                assertFalse(outlined(kept, 'Q'), "unused glyph kept in " + pdf);
                if (outlined(kept, 'P')) {
                    page = true;
                    assertTrue(outlined(kept, 'a') && outlined(kept, 'e') && outlined(kept, 'T')
                            && outlined(kept, 'x'), "page font lost a shown glyph");
                    assertFalse(outlined(kept, 'W'), "page font kept widget glyphs");
                    assertFalse(outlined(kept, 'G'), "page font kept gadget glyphs");
                } else if (outlined(kept, 'W')) {
                    widget = true;
                    assertTrue(outlined(kept, 'i') && outlined(kept, 'd') && outlined(kept, 'g')
                            && outlined(kept, 't'), "DR widget font lost a shown glyph");
                    assertFalse(outlined(kept, 'G'), "DR widget font kept gadget glyphs");
                } else {
                    gadget = true;
                    assertTrue(outlined(kept, 'G') && outlined(kept, 'a') && outlined(kept, 'd')
                            && outlined(kept, 't'), "orphan widget font lost a shown glyph");
                    assertFalse(outlined(kept, 'W'), "orphan widget font kept widget glyphs");
                }
            }
        }
        assertTrue(page && widget && gadget,
                "missing a font role (page=" + page + ", widget=" + widget + ", gadget=" + gadget + ")");
    }

    private static List<TrueTypeFont> type0Programs(Path pdf) throws Exception {
        List<TrueTypeFont> out = new ArrayList<>();
        List<byte[]> programs = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            // The optimizer inlines single-reference font dictionaries, so walk the whole
            // object graph instead of only the indirect Type0 objects.
            ArrayDeque<COSBase> stack = new java.util.ArrayDeque<>();
            Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
            for (COSObject object : d.getDocument().getXrefTable().keySet().stream()
                    .map(k -> d.getDocument().getObjectFromPool(k)).toList()) {
                stack.push(object.getObject());
            }
            while (!stack.isEmpty()) {
                COSBase base = stack.pop();
                if (base instanceof COSObject ref) {
                    base = ref.getObject();
                }
                if (base == null || !visited.add(base)) {
                    continue;
                }
                if (base instanceof COSDictionary font) {
                    if (COSName.TYPE0.equals(font.getCOSName(COSName.SUBTYPE))) {
                        PDType0Font type0 = new PDType0Font(font);
                        byte[] data;
                        try (InputStream in = type0.getDescendantFont().getFontDescriptor()
                                .getFontFile2().createInputStream()) {
                            data = in.readAllBytes();
                        }
                        programs.add(data);
                    }
                    for (COSBase value : font.getValues()) {
                        stack.push(value);
                    }
                } else if (base instanceof org.apache.pdfbox.cos.COSArray array) {
                    for (COSBase value : array) {
                        stack.push(value);
                    }
                }
            }
        }
        for (byte[] data : programs) {
            out.add(new TTFParser(true).parse(new RandomAccessReadBuffer(data)));
        }
        return out;
    }

    private static boolean outlined(TrueTypeFont kept, char c) throws Exception {
        try (TrueTypeFont whole = new TTFParser()
                .parse(new RandomAccessReadBuffer(liberation()))) {
            GlyphData glyph = kept.getGlyph()
                    .getGlyph(whole.getUnicodeCmapLookup().getGlyphId(c));
            return glyph != null && glyph.getNumberOfContours() != 0;
        }
    }

    private static byte[] liberation() throws Exception {
        try (InputStream in = PDTrueTypeFont.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            return in.readAllBytes();
        }
    }

    // ---- synth input: one page font, one DR widget font without appearance Resources,
    // ---- and one orphan widget font that is in the DR but shows through its own Resources

    static Path buildInput(Path in) throws Exception {
        if (in.getParent() != null) {
            Files.createDirectories(in.getParent());
        }
        try (PDDocument d = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            d.addPage(page);
            PDType0Font pageFont = PDType0Font.load(d, new ByteArrayInputStream(liberation()), false);
            PDType0Font widgetFont = PDType0Font.load(d, new ByteArrayInputStream(liberation()), false);
            PDType0Font gadgetFont = PDType0Font.load(d, new ByteArrayInputStream(liberation()), false);
            PDResources pageRes = new PDResources();
            pageRes.put(COSName.getPDFName("FA"), pageFont);
            page.setResources(pageRes);
            try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                cs.beginText();
                cs.setFont(pageFont, 12);
                cs.newLineAtOffset(72, 700);
                cs.showText("PageText");
                cs.endText();
            }

            // Widget whose appearance has no Resources: /FB resolves through the DR.
            COSDictionary widgetField = field("widget1", "WidgetText", "/FB 12 Tf 0 g");
            COSDictionary widget = widget(widgetField);
            widget.setItem(COSName.AP, appearance(d, stream(d, widgetFont, "FB", "WidgetText", null)));
            addKid(widgetField, widget);
            page.getCOSObject().setItem(COSName.ANNOTS, arrayOf(widget));

            // Orphan widget: field kid deliberately not listed in the page Annots. Its
            // appearance carries its own Resources, and the same font is also a DR entry.
            COSDictionary gadgetField = field("gadget1", "GadgetText", "/FC 12 Tf 0 g");
            COSDictionary gadget = widget(gadgetField);
            PDResources gadgetRes = new PDResources();
            gadgetRes.put(COSName.getPDFName("FC2"), gadgetFont);
            gadget.setItem(COSName.AP,
                    appearance(d, stream(d, gadgetFont, "FC2", "GadgetText", gadgetRes)));
            addKid(gadgetField, gadget);

            PDResources dr = new PDResources();
            dr.put(COSName.getPDFName("FB"), widgetFont);
            dr.put(COSName.getPDFName("FC"), gadgetFont);
            COSDictionary acro = new COSDictionary();
            acro.setItem(COSName.DR, dr.getCOSObject());
            acro.setString(COSName.DA, "/FB 12 Tf 0 g");
            acro.setItem(COSName.FIELDS, arrayOf(widgetField, gadgetField));
            d.getDocumentCatalog().getCOSObject().setItem(COSName.ACRO_FORM, acro);

            try (OutputStream o = Files.newOutputStream(in)) {
                d.save(o);
            }
        }
        return in;
    }

    private static void buildDrOnlyWithoutAppearance(Path in) throws Exception {
        try (PDDocument d = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            d.addPage(page);
            PDType0Font font = PDType0Font.load(d, new ByteArrayInputStream(liberation()), false);
            PDResources dr = new PDResources();
            dr.put(COSName.getPDFName("F9"), font);
            COSDictionary acro = new COSDictionary();
            acro.setItem(COSName.DR, dr.getCOSObject());
            acro.setString(COSName.DA, "/F9 12 Tf 0 g");
            COSDictionary field = field("name", "World", "/F9 12 Tf 0 g");
            acro.setItem(COSName.FIELDS, arrayOf(field));
            d.getDocumentCatalog().getCOSObject().setItem(COSName.ACRO_FORM, acro);
            try (OutputStream o = Files.newOutputStream(in)) {
                d.save(o);
            }
        }
    }

    private static COSDictionary field(String name, String value, String da) {
        COSDictionary field = new COSDictionary();
        field.setName(COSName.FT, "Tx");
        field.setString(COSName.T, name);
        field.setString(COSName.V, value);
        field.setString(COSName.DA, da);
        return field;
    }

    private static COSDictionary widget(COSDictionary field) {
        COSDictionary widget = new COSDictionary();
        widget.setItem(COSName.TYPE, COSName.ANNOT);
        widget.setName(COSName.SUBTYPE, "Widget");
        widget.setInt(COSName.F, 4);
        widget.setItem(COSName.RECT, new PDRectangle(72, 600, 272, 640).getCOSArray());
        widget.setItem(COSName.PARENT, field);
        return widget;
    }

    private static void addKid(COSDictionary field, COSDictionary kid) {
        field.setItem(COSName.KIDS, arrayOf(kid));
    }

    private static COSArray arrayOf(COSDictionary... dicts) {
        COSArray array = new COSArray();
        for (COSDictionary dict : dicts) {
            array.add(dict);
        }
        return array;
    }

    private static COSDictionary appearance(PDDocument d, COSStream normal) {
        COSDictionary ap = new COSDictionary();
        ap.setItem(COSName.N, normal);
        return ap;
    }

    private static COSStream stream(PDDocument d, PDFont font, String name, String text,
            PDResources resources) throws Exception {
        COSStream stream = d.getDocument().createCOSStream();
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.FORM);
        stream.setItem(COSName.BBOX, new PDRectangle(0, 0, 200, 40).getCOSArray());
        if (resources != null) {
            stream.setItem(COSName.RESOURCES, resources.getCOSObject());
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : font.encode(text)) {
            hex.append(String.format("%02X", b & 0xFF));
        }
        try (OutputStream o = stream.createOutputStream()) {
            o.write(("BT /" + name + " 12 Tf 4 4 Td <" + hex + "> Tj ET")
                    .getBytes(StandardCharsets.US_ASCII));
        }
        return stream;
    }

    private Path resource(String name) throws Exception {
        Path copy = tmp.resolve(name);
        try (InputStream in = getClass().getResourceAsStream("/synth/dr-subset/" + name)) {
            assertNotNull(in, "missing test resource synth/dr-subset/" + name);
            Files.copy(in, copy);
        }
        return copy;
    }
}
