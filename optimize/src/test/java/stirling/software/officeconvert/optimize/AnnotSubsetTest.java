package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDFontFactory;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Font subsetting must account for glyphs shown only inside annotation
 * appearances: a fully embedded font used solely by an appearance stream (its
 * own /Resources, the page resources an appearance inherits, or the AcroForm
 * defaults a widget appearance inherits) is subset to exactly that usage,
 * while a font the AcroForm defaults also name stays whole because a viewer
 * may regenerate the widget appearance with arbitrary field text.
 */
class AnnotSubsetTest {

    @TempDir
    Path dir;

    // ---- cases ----

    @Test
    void appearanceOnlyFontIsSubsetToItsOwnGlyphs() throws Exception {
        Path in = dir.resolve("freetext.pdf");
        try (PDDocument d = new PDDocument()) {
            PDPage page = pageWithHelvetica(d);
            PDFont annot = fullFont(d);
            COSDictionary a = annot(new PDRectangle(72, 600, 272, 640), "FreeText");
            a.setItem(COSName.AP, appearance(stream(d,
                    "BT /FAnnot 12 Tf 4 4 Td <" + hex(annot, "Zebra") + "> Tj ET",
                    resourcesWith("FAnnot", annot))));
            annots(page, a);
            d.save(in.toFile());
        }
        Path out = optimized(in);
        assertTrue(Files.size(out) * 2 < Files.size(in), Files.size(out) + " vs " + Files.size(in));
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            PDFont font = appearanceFont(d, "FAnnot");
            assertNotNull(font, "appearance font missing after optimize");
            for (char c : "Zebra".toCharArray()) {
                assertTrue(outlined(font, c), "appearance glyph " + c + " was dropped");
            }
            assertFalse(outlined(font, 'Q'), "unused glyph survived subsetting");
            assertFalse(outlined(font, 'H'), "page-only glyph leaked into the appearance font");
        }
    }

    @Test
    void widgetAppearanceWithoutResourcesDoesNotBlockOtherSubsetting() throws Exception {
        Path in = dir.resolve("widget-dr.pdf");
        try (PDDocument d = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            d.addPage(page);
            PDFont pageFont = fullFont(d);
            showPageText(d, page, pageFont, "Hello");
            PDFont drFont = simpleFont(d);
            COSDictionary field = field("Tx", "w1");
            COSDictionary widget = annot(new PDRectangle(72, 540, 272, 580), "Widget");
            widget.setItem(COSName.PARENT, field);
            widget.setItem(COSName.AP, appearance(stream(d,
                    "BT /FWidget 12 Tf 4 4 Td (Zebra) Tj ET", null)));
            kids(field, widget);
            annots(page, widget);
            acroForm(d, field, resourcesWith("FWidget", drFont));
            d.save(in.toFile());
        }
        Path out = optimized(in);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            PDFont pageFont = onlyPageFont(d);
            assertNotNull(pageFont);
            assertTrue(outlined(pageFont, 'H'), "page glyph dropped");
            assertFalse(outlined(pageFont, 'Q'),
                    "page font stayed whole: the resourceless widget appearance blocked subsetting");
            PDFont drFont = drFont(d, "FWidget");
            assertNotNull(drFont, "DR font missing after optimize");
            assertTrue(outlined(drFont, 'Z'), "appearance glyph dropped from the DR font");
            assertTrue(outlined(drFont, 'Q'),
                    "a font the form defaults name must stay whole (viewer-regenerated appearances)");
        }
    }

    @Test
    void sharedPageFontKeepsAppearanceGlyphsWhenSubset() throws Exception {
        Path in = dir.resolve("shared.pdf");
        try (PDDocument d = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            d.addPage(page);
            PDFont shared = fullFont(d);
            showPageText(d, page, shared, "Hello");
            COSDictionary a = annot(new PDRectangle(72, 600, 272, 640), "FreeText");
            a.setItem(COSName.AP, appearance(stream(d,
                    "BT /FPage 12 Tf 4 4 Td <" + hex(shared, "Zebra") + "> Tj ET", null)));
            annots(page, a);
            d.save(in.toFile());
        }
        Path out = optimized(in);
        assertTrue(Files.size(out) * 2 < Files.size(in), Files.size(out) + " vs " + Files.size(in));
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            PDFont font = onlyPageFont(d);
            assertTrue(outlined(font, 'H'), "page glyph dropped");
            assertTrue(outlined(font, 'Z'),
                    "appearance-only glyph dropped: the appearance inherited the page font");
            assertFalse(outlined(font, 'Q'), "unused glyph survived subsetting");
        }
    }

    @Test
    void orphanWidgetAppearanceFontIsSubset() throws Exception {
        Path in = dir.resolve("orphan.pdf");
        try (PDDocument d = new PDDocument()) {
            PDPage page = pageWithHelvetica(d);
            PDFont annot = fullFont(d);
            COSDictionary field = field("Tx", "o1");
            COSDictionary widget = annot(new PDRectangle(72, 480, 272, 520), "Widget");
            widget.setItem(COSName.PARENT, field);
            widget.setItem(COSName.AP, appearance(stream(d,
                    "BT /FOrphan 12 Tf 4 4 Td <" + hex(annot, "Javelin") + "> Tj ET",
                    resourcesWith("FOrphan", annot))));
            kids(field, widget);
            acroForm(d, field, null);
            d.save(in.toFile());
        }
        Path out = optimized(in);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            PDFont font = appearanceFont(d, "FOrphan");
            assertNotNull(font, "orphan widget appearance font missing after optimize");
            assertTrue(outlined(font, 'J'), "appearance glyph dropped");
            assertFalse(outlined(font, 'Q'), "unused glyph survived subsetting");
            assertFalse(outlined(font, 'Z'), "glyph from another appearance leaked in");
        }
    }

    @Test
    void widgetFontAlsoNamedInDefaultResourcesStaysWhole() throws Exception {
        Path in = dir.resolve("widget-own-dr.pdf");
        try (PDDocument d = new PDDocument()) {
            PDPage page = pageWithHelvetica(d);
            PDFont annot = fullFont(d);
            COSDictionary field = field("Tx", "w1");
            field.setString(COSName.DA, "/FWidget 12 Tf 0 g");
            COSDictionary widget = annot(new PDRectangle(72, 540, 272, 580), "Widget");
            widget.setItem(COSName.PARENT, field);
            widget.setItem(COSName.AP, appearance(stream(d,
                    "BT /FWidget 12 Tf 4 4 Td <" + hex(annot, "Zebra") + "> Tj ET",
                    resourcesWith("FWidget", annot))));
            kids(field, widget);
            annots(page, widget);
            acroForm(d, field, resourcesWith("FWidget", annot));
            d.save(in.toFile());
        }
        Path out = optimized(in);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            PDFont font = appearanceFont(d, "FWidget");
            assertNotNull(font, "widget appearance font missing after optimize");
            assertTrue(outlined(font, 'Z'), "appearance glyph dropped");
            assertTrue(outlined(font, 'Q'),
                    "a font the form defaults also name must stay whole");
        }
    }

    // ---- synth trio ----

    @Test
    void synthAnnotSubsetTrio() throws Exception {
        Path in = resource("input.pdf");
        try (PDDocument d = Loader.loadPDF(in.toFile())) {
            assertTrue(outlined(appearanceFont(d, "FAnnot"), 'Q'),
                    "synth input must start with whole annotation fonts");
            assertTrue(outlined(drFont(d, "FWidget"), 'Q'),
                    "synth input must start with a whole DR font");
        }
        Path fresh = dir.resolve("trio-fresh.pdf");
        PdfOptimizer.optimize(in, fresh, PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertTrio(fresh);
        assertTrio(resource("optimized.pdf"));
    }

    @Test
    void regenerateTrio() throws Exception {
        if (!Boolean.getBoolean("fd620.regen") && !"1".equals(System.getenv("FD620_REGEN"))) {
            return;
        }
        Path dir = Path.of("src/test/resources/synth/annot-subset");
        Files.createDirectories(dir);
        Path in = buildInput(dir.resolve("input.pdf"));
        PdfOptimizer.optimize(in, dir.resolve("optimized.pdf"),
                PdfOptimizer.Options.defaults().alwaysRewrite(true));
    }

    private static void assertTrio(Path pdf) throws Exception {
        assertTrue(Files.size(pdf) < 300_000, "trio output unexpectedly large: " + Files.size(pdf));
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            PDFont freeText = appearanceFont(d, "FAnnot");
            assertNotNull(freeText, "FreeText appearance font missing in " + pdf);
            assertTrue(outlined(freeText, 'Z'), "FreeText-only glyph dropped in " + pdf);
            assertFalse(outlined(freeText, 'Q'), "FreeText font not subset in " + pdf);
            PDFont widget = drFont(d, "FWidget");
            assertNotNull(widget, "widget DR font missing in " + pdf);
            assertTrue(outlined(widget, 'Z'), "widget appearance glyph dropped in " + pdf);
            assertTrue(outlined(widget, 'Q'), "DR font must stay whole in " + pdf);
            PDFont orphan = appearanceFont(d, "FOrphan");
            assertNotNull(orphan, "orphan widget appearance font missing in " + pdf);
            assertTrue(outlined(orphan, 'J'), "orphan-only glyph dropped in " + pdf);
            assertFalse(outlined(orphan, 'Q'), "orphan font not subset in " + pdf);
            assertFalse(outlined(orphan, 'Z'), "FreeText glyph leaked into the orphan font in " + pdf);
        }
    }

    static Path buildInput(Path in) throws Exception {
        if (in.getParent() != null) {
            Files.createDirectories(in.getParent());
        }
        try (PDDocument d = new PDDocument()) {
            PDPage page = pageWithHelvetica(d);
            COSArray annotList = new COSArray();

            PDFont freeTextFont = fullFont(d);
            COSDictionary freeText = annot(new PDRectangle(72, 600, 272, 640), "FreeText");
            freeText.setString(COSName.CONTENTS, "Zebra");
            freeText.setItem(COSName.AP, appearance(stream(d,
                    "BT /FAnnot 12 Tf 4 4 Td <" + hex(freeTextFont, "Zebra") + "> Tj ET",
                    resourcesWith("FAnnot", freeTextFont))));
            annotList.add(freeText);

            PDFont widgetFont = simpleFont(d);
            COSDictionary field = field("Tx", "widget1");
            COSDictionary widget = annot(new PDRectangle(72, 540, 272, 580), "Widget");
            widget.setItem(COSName.PARENT, field);
            widget.setItem(COSName.AP, appearance(stream(d,
                    "BT /FWidget 12 Tf 4 4 Td (Zebra) Tj ET", null)));
            kids(field, widget);
            annotList.add(widget);

            PDFont orphanFont = fullFont(d);
            COSDictionary orphanField = field("Tx", "orphan1");
            COSDictionary orphan = annot(new PDRectangle(72, 480, 272, 520), "Widget");
            orphan.setItem(COSName.PARENT, orphanField);
            orphan.setItem(COSName.AP, appearance(stream(d,
                    "BT /FOrphan 12 Tf 4 4 Td <" + hex(orphanFont, "Javelin") + "> Tj ET",
                    resourcesWith("FOrphan", orphanFont))));
            kids(orphanField, orphan);

            page.getCOSObject().setItem(COSName.ANNOTS, annotList);
            COSDictionary acro = new COSDictionary();
            acro.setItem(COSName.DR, resourcesWith("FWidget", widgetFont));
            COSArray fields = new COSArray();
            fields.add(field);
            fields.add(orphanField);
            acro.setItem(COSName.FIELDS, fields);
            d.getDocumentCatalog().getCOSObject().setItem(COSName.ACRO_FORM, acro);
            d.save(in.toFile());
        }
        return in;
    }

    // ---- builders ----

    private static byte[] liberation() throws Exception {
        try (InputStream in = PDTrueTypeFont.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            return in.readAllBytes();
        }
    }

    private static PDType0Font fullFont(PDDocument d) throws Exception {
        return PDType0Font.load(d, new ByteArrayInputStream(liberation()), false);
    }

    private static PDTrueTypeFont simpleFont(PDDocument d) throws Exception {
        return PDTrueTypeFont.load(d, new ByteArrayInputStream(liberation()),
                WinAnsiEncoding.INSTANCE);
    }

    private static String hex(PDFont font, String text) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (byte b : font.encode(text)) {
            sb.append(String.format("%02X", b & 0xFF));
        }
        return sb.toString();
    }

    private static PDPage pageWithHelvetica(PDDocument d) throws Exception {
        PDPage page = new PDPage(PDRectangle.LETTER);
        d.addPage(page);
        PDFont font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        PDResources res = new PDResources();
        res.put(COSName.getPDFName("FPage"), font);
        page.setResources(res);
        try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
            cs.beginText();
            cs.setFont(font, 12);
            cs.newLineAtOffset(72, 700);
            cs.showText("PageText");
            cs.endText();
        }
        return page;
    }

    private static void showPageText(PDDocument d, PDPage page, PDFont font, String text)
            throws Exception {
        PDResources res = new PDResources();
        res.put(COSName.getPDFName("FPage"), font);
        page.setResources(res);
        try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
            cs.beginText();
            cs.setFont(font, 12);
            cs.newLineAtOffset(72, 700);
            cs.showText(text);
            cs.endText();
        }
    }

    private static COSDictionary annot(PDRectangle rect, String subtype) {
        COSDictionary a = new COSDictionary();
        a.setItem(COSName.TYPE, COSName.ANNOT);
        a.setName(COSName.SUBTYPE, subtype);
        a.setItem(COSName.RECT, rect.getCOSArray());
        a.setInt(COSName.F, 4);
        return a;
    }

    private static COSDictionary field(String type, String name) {
        COSDictionary f = new COSDictionary();
        f.setName(COSName.FT, type);
        f.setString(COSName.T, name);
        return f;
    }

    private static void kids(COSDictionary field, COSDictionary kid) {
        COSArray kids = new COSArray();
        kids.add(kid);
        field.setItem(COSName.KIDS, kids);
    }

    private static void annots(PDPage page, COSDictionary annot) {
        COSArray annots = new COSArray();
        annots.add(annot);
        page.getCOSObject().setItem(COSName.ANNOTS, annots);
    }

    private static void acroForm(PDDocument d, COSDictionary field, COSDictionary dr)
            throws Exception {
        COSDictionary acro = new COSDictionary();
        if (dr != null) {
            acro.setItem(COSName.DR, dr);
        }
        COSArray fields = new COSArray();
        fields.add(field);
        acro.setItem(COSName.FIELDS, fields);
        d.getDocumentCatalog().getCOSObject().setItem(COSName.ACRO_FORM, acro);
    }

    private static COSDictionary appearance(COSStream normal) {
        COSDictionary ap = new COSDictionary();
        ap.setItem(COSName.N, normal);
        return ap;
    }

    private static COSStream stream(PDDocument d, String content, COSDictionary resources)
            throws Exception {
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

    private static COSDictionary resourcesWith(String name, PDFont font) {
        COSDictionary res = new COSDictionary();
        COSDictionary fonts = new COSDictionary();
        fonts.setItem(COSName.getPDFName(name), font.getCOSObject());
        res.setItem(COSName.FONT, fonts);
        return res;
    }

    private Path optimized(Path in) throws Exception {
        Path out = dir.resolve("out-" + in.getFileName());
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().alwaysRewrite(true));
        return out;
    }

    private Path resource(String name) throws Exception {
        Path copy = dir.resolve("trio-" + name);
        try (InputStream streamIn = getClass().getResourceAsStream("/synth/annot-subset/" + name)) {
            assertNotNull(streamIn, "missing test resource synth/annot-subset/" + name);
            Files.copy(streamIn, copy);
        }
        return copy;
    }

    // ---- font/program inspection ----

    private static PDFont onlyPageFont(PDDocument d) throws Exception {
        PDResources res = d.getPage(0).getResources();
        return res.getFont(res.getFontNames().iterator().next());
    }

    private static COSDictionary dictOf(COSDictionary dict, COSName key) {
        return dict.getDictionaryObject(key) instanceof COSDictionary d ? d : null;
    }

    private static PDFont drFont(PDDocument d, String name) throws Exception {
        COSDictionary acro = dictOf(d.getDocumentCatalog().getCOSObject(), COSName.ACRO_FORM);
        return fontNamed(acro == null ? null : dictOf(acro, COSName.DR), name);
    }

    private static PDFont fontNamed(COSDictionary resources, String name) throws Exception {
        if (resources == null) {
            return null;
        }
        COSDictionary fonts = dictOf(resources, COSName.FONT);
        if (fonts == null) {
            return null;
        }
        COSBase font = fonts.getDictionaryObject(COSName.getPDFName(name));
        return font instanceof COSDictionary dict ? PDFontFactory.createFont(dict) : null;
    }

    private static PDFont appearanceFont(PDDocument d, String name) throws Exception {
        for (COSStream stream : appearanceStreams(d)) {
            COSDictionary res = dictOf(stream, COSName.RESOURCES);
            PDFont font = fontNamed(res, name);
            if (font != null) {
                return font;
            }
        }
        return null;
    }

    private static List<COSStream> appearanceStreams(PDDocument d) {
        List<COSStream> out = new ArrayList<>();
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (PDPage page : d.getPages()) {
            COSArray annots = (COSArray) page.getCOSObject().getDictionaryObject(COSName.ANNOTS);
            if (annots != null) {
                for (int i = 0; i < annots.size(); i++) {
                    if (annots.getObject(i) instanceof COSDictionary annot) {
                        addAppearances(annot, out, seen);
                    }
                }
            }
        }
        COSDictionary acro = dictOf(d.getDocumentCatalog().getCOSObject(), COSName.ACRO_FORM);
        COSArray fields = acro == null ? null
                : (COSArray) acro.getDictionaryObject(COSName.FIELDS);
        if (fields != null) {
            for (int i = 0; i < fields.size(); i++) {
                addFieldAppearances(fields.getObject(i), out, seen, 0);
            }
        }
        return out;
    }

    private static void addFieldAppearances(COSBase field, List<COSStream> out,
            Set<Object> seen, int depth) {
        if (!(field instanceof COSDictionary dict) || depth > 16 || !seen.add(dict)) {
            return;
        }
        addAppearances(dict, out, seen);
        if (dict.getDictionaryObject(COSName.KIDS) instanceof COSArray kids) {
            for (int i = 0; i < kids.size(); i++) {
                addFieldAppearances(kids.getObject(i), out, seen, depth + 1);
            }
        }
    }

    private static void addAppearances(COSDictionary annot, List<COSStream> out,
            Set<Object> seen) {
        COSDictionary ap = dictOf(annot, COSName.AP);
        if (ap == null) {
            return;
        }
        for (COSName key : List.of(COSName.N, COSName.R, COSName.D)) {
            COSBase v = ap.getDictionaryObject(key);
            if (v instanceof COSStream s && seen.add(s)) {
                out.add(s);
            } else if (v instanceof COSDictionary states) {
                for (COSBase state : states.getValues()) {
                    if (state instanceof COSDictionary dict && dict instanceof COSStream s
                            && seen.add(s)) {
                        out.add(s);
                    }
                }
            }
        }
    }

    private static boolean outlined(PDFont font, char c) throws Exception {
        byte[] data;
        PDFontDescriptor fd = font instanceof PDType0Font t0
                ? t0.getDescendantFont().getFontDescriptor()
                : font.getFontDescriptor();
        assertNotNull(fd, "font has no descriptor");
        assertNotNull(fd.getFontFile2(), "test font must be a fully embedded TrueType program");
        try (InputStream in = fd.getFontFile2().createInputStream()) {
            data = in.readAllBytes();
        }
        int gid;
        try (TrueTypeFont whole = new TTFParser().parse(new RandomAccessReadBuffer(liberation()))) {
            gid = whole.getUnicodeCmapLookup().getGlyphId(c);
        }
        try (TrueTypeFont kept = new TTFParser(true).parse(new RandomAccessReadBuffer(data))) {
            GlyphData glyph = kept.getGlyph().getGlyph(gid);
            return glyph != null && glyph.getNumberOfContours() != 0;
        }
    }
}
