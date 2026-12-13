package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class FontClearanceTest {

    @TempDir
    Path dir;

    // veraPDF only checks fonts that draw glyphs, so these also walk every font dictionary in the output:
    // PDF/X-1a needs each one embedded, used or not.

    @ParameterizedTest
    @EnumSource(value = PdfALevel.class, names = {"A1B", "A2B"})
    void unusedResourceFontIsEmbedded(PdfALevel level) throws Exception {
        Path out = convert("unused", d -> FontSamples.page(d,
                "BT /A 14 Tf 50 780 Td (Used) Tj ET", FontSamples.trueType(d),
                new PDType1Font(Standard14Fonts.FontName.HELVETICA)), level);
        assertAllEmbedded(out, "Helvetica");
        VeraPdf.assertCompliant(out, level);
    }

    @Test
    void fontSelectedButShowingNothingIsEmbedded() throws Exception {
        Path out = convert("selected", d -> FontSamples.page(d,
                "BT /A 14 Tf 50 780 Td (Used) Tj ET BT /B 14 Tf 50 740 Td ET", FontSamples.trueType(d),
                new PDType1Font(Standard14Fonts.FontName.HELVETICA)), PdfALevel.A1B);
        assertAllEmbedded(out, "Helvetica");
        VeraPdf.assertCompliant(out, PdfALevel.A1B);
        assertTrue(Converted.text(out).contains("Used"));
    }

    @Test
    void acroFormDefaultAppearanceFontIsEmbedded() throws Exception {
        Path out = convert("acroform", FontClearanceTest::addEmptyField, PdfALevel.A1B);
        assertAllEmbedded(out, "Helvetica");
        VeraPdf.assertCompliant(out, PdfALevel.A1B);
    }

    @Test
    void graphicsStateFontWithNoTextIsEmbedded() throws Exception {
        Path out = convert("gsfont", d -> {
            PDPage p = FontSamples.page(d, "BT /A 14 Tf 50 780 Td (Used) Tj ET q /GS1 gs 50 700 100 20 re f Q",
                    FontSamples.trueType(d));
            PDFont std = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            COSDictionary gs = new COSDictionary();
            COSArray f = new COSArray();
            f.add(std.getCOSObject());
            f.add(org.apache.pdfbox.cos.COSInteger.get(14));
            gs.setItem(COSName.FONT, f);
            COSDictionary states = new COSDictionary();
            states.setItem(COSName.getPDFName("GS1"), gs);
            p.getResources().getCOSObject().setItem(COSName.EXT_G_STATE, states);
        }, PdfALevel.A1B);
        assertAllEmbedded(out, "Helvetica");
        VeraPdf.assertCompliant(out, PdfALevel.A1B);
    }

    @Test
    void trioInputConvertsWithEveryFontEmbedded() throws Exception {
        Path in = resource("input.pdf");
        Path out = dir.resolve("trio-out.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        assertAllEmbedded(out, "Helvetica", "Times-Roman");
        VeraPdf.assertCompliant(out, PdfALevel.A1B);
        assertTrue(Converted.text(out).contains("Used"), Converted.text(out));
        assertTrue(r.substitutedFonts().stream().anyMatch(s -> s.startsWith("Helvetica as ")),
                r.substitutedFonts().toString());
    }

    @Test
    void trioOutputIsCompliantWithEveryFontEmbedded() throws Exception {
        Path pdfa = resource("pdfa.pdf");
        assertAllEmbedded(pdfa, "Helvetica", "Times-Roman");
        VeraPdf.assertCompliant(pdfa, PdfALevel.A1B);
        assertTrue(Converted.text(pdfa).contains("Used"), Converted.text(pdfa));
    }

    // --- synth PDF/X-1a-shaped input (also the trio generator's document) ---

    static void x1aInput(PDDocument d) throws Exception {
        PDPage p = FontSamples.page(d,
                "BT /A 14 Tf 50 780 Td (Used) Tj ET BT /C 14 Tf 50 740 Td ET",
                FontSamples.trueType(d), new PDType1Font(Standard14Fonts.FontName.HELVETICA),
                new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN));
        addEmptyField(d, p);
        pdfxIntent(d);
    }

    private static void addEmptyField(PDDocument d) throws Exception {
        addEmptyField(d, FontSamples.page(d, "BT /A 14 Tf 50 780 Td (Used) Tj ET", FontSamples.trueType(d)));
    }

    private static void addEmptyField(PDDocument d, PDPage p) throws Exception {
        org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm acro = new org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm(d);
        d.getDocumentCatalog().setAcroForm(acro);
        PDResources dr = new PDResources();
        dr.put(COSName.getPDFName("DAF1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        acro.getCOSObject().setItem(COSName.DR, dr.getCOSObject());
        org.apache.pdfbox.pdmodel.interactive.form.PDTextField field = new org.apache.pdfbox.pdmodel.interactive.form.PDTextField(acro);
        field.setPartialName("F1");
        field.setDefaultAppearance("/DAF1 12 Tf 0 g");
        field.setValue("");
        acro.getFields().add(field);
        p.getAnnotations().add(field.getWidgets().get(0));
    }

    static void pdfxIntent(PDDocument d) throws Exception {
        byte[] printer = IccProfiles.cmyk().clone();
        System.arraycopy("prtr".getBytes(StandardCharsets.US_ASCII), 0, printer, 12, 4);
        COSStream s = d.getDocument().createCOSStream();
        try (OutputStream o = s.createOutputStream(COSName.FLATE_DECODE)) {
            o.write(printer);
        }
        s.setInt(COSName.N, 4);
        COSDictionary oi = new COSDictionary();
        oi.setItem(COSName.TYPE, COSName.getPDFName("OutputIntent"));
        oi.setItem(COSName.S, COSName.getPDFName("GTS_PDFX"));
        oi.setString(COSName.getPDFName("OutputConditionIdentifier"), "CGATS TR 001 (SWOP)");
        oi.setString(COSName.INFO, "CGATS TR 001 (SWOP)");
        oi.setString(COSName.getPDFName("RegistryName"), "http://www.color.org");
        oi.setItem(COSName.getPDFName("DestOutputProfile"), s);
        COSArray intents = new COSArray();
        intents.add(oi);
        d.getDocumentCatalog().getCOSObject().setItem(COSName.OUTPUT_INTENTS, intents);
        d.getDocumentInformation().setTrapped("True");
    }

    // --- helpers ---

    interface Body {
        void make(PDDocument d) throws Exception;
    }

    private Path convert(String name, Body b, PdfALevel level) throws Exception {
        Path in = dir.resolve(name + ".pdf");
        try (PDDocument d = new PDDocument()) {
            b.make(d);
            pdfxIntent(d);
            d.save(in.toFile());
        }
        Path out = dir.resolve(name + "-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(level));
        return out;
    }

    private Path resource(String name) throws Exception {
        String path = "/synth/font-clearance/" + name;
        try (InputStream in = getClass().getResourceAsStream(path)) {
            assertTrue(in != null, "missing trio resource " + path);
            Path p = dir.resolve(name);
            Files.copy(in, p);
            return p;
        }
    }

    private static void assertAllEmbedded(Path pdf, String... expectedSubstitutes) throws Exception {
        List<String> names = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            walk(d.getDocument().getTrailer().getDictionaryObject(COSName.ROOT), names, new IdentityHashMap<>());
        }
        assertTrue(!names.isEmpty(), "no fonts found in " + pdf);
        for (String n : expectedSubstitutes) {
            assertTrue(names.stream().anyMatch(s -> s.contains(n)), names + " lacks " + n);
        }
        for (String entry : names) {
            assertTrue(entry.contains("emb=true"), "font left unembedded: " + entry + " in " + names);
        }
    }

    private static void walk(COSBase b, List<String> out, IdentityHashMap<COSBase, Boolean> seen) {
        if (b == null) {
            return;
        }
        COSBase r = b instanceof COSObject o ? o.getObject() : b;
        if (r == null || seen.put(r, Boolean.TRUE) != null) {
            return;
        }
        if (r instanceof COSDictionary dict) {
            if (COSName.FONT.equals(dict.getCOSName(COSName.TYPE))) {
                String sub = dict.getNameAsString(COSName.SUBTYPE);
                if (sub != null && !COSName.TYPE3.equals(dict.getCOSName(COSName.SUBTYPE))) {
                    COSDictionary owner = dict;
                    if (COSName.TYPE0.equals(dict.getCOSName(COSName.SUBTYPE))) {
                        COSArray kids = ContentGraph.array(dict.getDictionaryObject(COSName.DESCENDANT_FONTS));
                        owner = kids == null || kids.size() == 0 ? null : ContentGraph.dict(kids.getObject(0));
                    }
                    boolean emb = false;
                    if (owner != null) {
                        COSDictionary fd = ContentGraph.dict(owner.getDictionaryObject(COSName.FONT_DESC));
                        emb = fd != null && (fd.getDictionaryObject(COSName.FONT_FILE) != null
                                || fd.getDictionaryObject(COSName.FONT_FILE2) != null
                                || fd.getDictionaryObject(COSName.FONT_FILE3) != null);
                    }
                    String base = dict.getNameAsString(COSName.BASE_FONT);
                    out.add(sub + "/" + base + "/emb=" + emb);
                }
            }
            for (COSName k : dict.keySet()) {
                walk(dict.getDictionaryObject(k), out, seen);
            }
        } else if (r instanceof COSArray a) {
            for (int i = 0; i < a.size(); i++) {
                walk(a.getObject(i), out, seen);
            }
        }
    }
}
