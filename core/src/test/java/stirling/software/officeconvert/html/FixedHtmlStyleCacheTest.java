package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToHtml;

class FixedHtmlStyleCacheTest {

    @TempDir Path dir;

    private record Counts(long family, long style, long unicode, long num) {
        static Counts now() {
            return new Counts(FixedHtml.FAMILY_COMPUTATIONS.get(), FixedHtml.STYLE_COMPUTATIONS.get(),
                    FixedHtml.UNICODE_COMPUTATIONS.get(), FixedHtml.NUM_COMPUTATIONS.get());
        }

        Counts minus(Counts before) {
            return new Counts(family - before.family, style - before.style, unicode - before.unicode,
                    num - before.num);
        }
    }

    private static String convert(PDDocument doc, FixedHtml.Options options) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfToHtml.convertFixed(doc, out, options);
        return out.toString(StandardCharsets.UTF_8);
    }

    private static int spans(String html) {
        int n = 0;
        for (int i = html.indexOf("<text "); i >= 0; i = html.indexOf("<text ", i + 1)) {
            n++;
        }
        return n;
    }

    @Test
    void denseRepeatedRunsResolveStyleAndFaceOncePerFont() throws IOException {
        PDType1Font[] fonts = {new PDType1Font(Standard14Fonts.FontName.HELVETICA),
                new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN),
                new PDType1Font(Standard14Fonts.FontName.COURIER_BOLD)};
        String line = "Repeated runs share one style resolution per font 0123456789";
        try (PDDocument doc = new PDDocument()) {
            for (int p = 0; p < 3; p++) {
                PDPage page = new PDPage(PDRectangle.A4);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    for (int i = 0; i < 40; i++) {
                        if (i % 3 == 0) {
                            cs.setNonStrokingColor(0f, 0f, 0f);
                        } else if (i % 3 == 1) {
                            cs.setNonStrokingColor(0.05f, 0.15f, 0.55f);
                        } else {
                            cs.setNonStrokingColor(0.6f, 0.05f, 0.05f);
                        }
                        cs.beginText();
                        cs.setFont(fonts[(p + i) % fonts.length], i % 2 == 0 ? 9 : 11);
                        cs.newLineAtOffset(36, 800 - i * 18);
                        cs.showText(line);
                        cs.endText();
                    }
                }
            }
            Counts before = Counts.now();
            String html = convert(doc, FixedHtml.Options.defaults());
            Counts delta = Counts.now().minus(before);
            int spans = spans(html);
            assertTrue(spans >= 120, "spans=" + spans);
            // Three font names, however many dictionaries the pages carry.
            assertEquals(3, delta.family);
            assertTrue(delta.style <= 9, "style computations=" + delta.style + " spans=" + spans);
            assertTrue(delta.style < spans / 10, "style computations=" + delta.style + " spans=" + spans);
            // Distinct (font, code) pairs only, far below the glyph count.
            assertTrue(delta.unicode < spans * line.length() / 10,
                    "unicode computations=" + delta.unicode + " spans=" + spans);
            assertTrue(delta.num < spans, "num computations=" + delta.num + " spans=" + spans);
            assertTrue(html.contains("font-family:'Helvetica',sans-serif"), html.substring(0, 2000));
            assertTrue(html.contains("font-family:'Times',serif"), html.substring(0, 2000));
            assertTrue(html.contains(";font-weight:bold"), html.substring(0, 2000));
            assertTrue(html.contains(";fill:#0d268c") || html.contains(";fill:#990d0d"), html.substring(0, 2000));

            byte[] ttf;
            try (var in = PDDocument.class.getResourceAsStream(
                    "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
                ttf = in.readAllBytes();
            }
            int[] calls = {0};
            Counts beforeFonts = Counts.now();
            String withFonts = convert(doc, FixedHtml.Options.defaults().fonts(font -> {
                calls[0]++;
                return ttf;
            }));
            Counts fontDelta = Counts.now().minus(beforeFonts);
            assertEquals(fontDelta.style, calls[0]);
            assertTrue(calls[0] < spans / 10, "web font calls=" + calls[0] + " spans=" + spans);
            assertEquals(spans, spans(withFonts));
        }
    }

    @Test
    void mixedFontsKeepTheirOwnFamilyBoldItalicAndColour() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.setNonStrokingColor(0f, 0f, 0f);
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 14);
                cs.newLineAtOffset(72, 700);
                cs.showText("Plain");
                cs.endText();
                cs.setNonStrokingColor(1f, 0f, 0f);
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.TIMES_BOLD), 14);
                cs.newLineAtOffset(72, 660);
                cs.showText("BoldRed");
                cs.endText();
                cs.setNonStrokingColor(0f, 0f, 0f);
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.COURIER_OBLIQUE), 14);
                cs.newLineAtOffset(72, 620);
                cs.showText("Slanted");
                cs.endText();
            }
            String html = convert(doc, FixedHtml.Options.defaults());
            assertTrue(html.contains("font-family:'Helvetica',sans-serif\">Plain</text>"), html);
            assertTrue(html.contains("font-family:'Times',serif;fill:#ff0000;font-weight:bold\">BoldRed</text>"),
                    html);
            assertTrue(html.contains("font-family:'Courier',monospace;font-style:italic\">Slanted</text>"), html);
        }
    }

    @Test
    void missingFontFallsBackToItsNameAndDescriptorFlags() throws IOException {
        Path pdf = dir.resolve("missing.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            COSDictionary byName = new COSDictionary();
            byName.setItem(COSName.getPDFName("F1"), rawFont("FooSans-Bold", false));
            byName.setItem(COSName.getPDFName("F2"), rawFont("BarPlain", true));
            PDResources resources = new PDResources();
            resources.getCOSObject().setItem(COSName.FONT, byName);
            page.setResources(resources);
            String content = "BT /F1 16 Tf 72 700 Td (Fallback) Tj ET\n"
                    + "BT /F2 16 Tf 72 660 Td (Forced) Tj ET";
            page.setContents(new PDStream(doc,
                    new ByteArrayInputStream(content.getBytes(StandardCharsets.US_ASCII))));
            doc.save(pdf.toFile());
        }
        int[] calls = {0};
        Path out = dir.resolve("missing.html");
        long familyBefore = FixedHtml.FAMILY_COMPUTATIONS.get();
        PdfToHtml.convertFixed(pdf, out, FixedHtml.Options.defaults().fonts(font -> {
            calls[0]++;
            return null;
        }));
        String html = Files.readString(out, StandardCharsets.UTF_8);
        assertEquals(2, calls[0]);
        assertEquals(2, FixedHtml.FAMILY_COMPUTATIONS.get() - familyBefore);
        assertFalse(html.contains("@font-face"), html);
        assertTrue(html.contains("font-family:'Foo Sans',sans-serif;font-weight:bold\">Fallback</text>"), html);
        assertTrue(html.contains("font-family:'Bar Plain',sans-serif;font-weight:bold\">Forced</text>"), html);
    }

    private static COSDictionary rawFont(String baseName, boolean forceBold) {
        COSDictionary font = new COSDictionary();
        font.setItem(COSName.TYPE, COSName.FONT);
        font.setItem(COSName.SUBTYPE, COSName.TYPE1);
        font.setName(COSName.BASE_FONT, baseName);
        font.setItem(COSName.ENCODING, COSName.WIN_ANSI_ENCODING);
        if (forceBold) {
            COSDictionary descriptor = new COSDictionary();
            descriptor.setItem(COSName.TYPE, COSName.getPDFName("FontDescriptor"));
            descriptor.setName(COSName.FONT_NAME, baseName);
            // PDFontDescriptor.isForceBold reads the Flags bit 262144.
            descriptor.setInt(COSName.FLAGS, 262144);
            font.setItem(COSName.getPDFName("FontDescriptor"), descriptor);
        }
        return font;
    }

    @Test
    void trioFixtureConvertsByteIdentically() throws IOException, java.net.URISyntaxException {
        Path input = Path.of(getClass().getResource("/synth/fixedhtml-styles/input.pdf").toURI());
        String expected = Files.readString(
                Path.of(getClass().getResource("/synth/fixedhtml-styles/output.html").toURI()),
                StandardCharsets.UTF_8);
        Counts before = Counts.now();
        String html;
        try (PDDocument doc = Loader.loadPDF(input.toFile())) {
            html = convert(doc, FixedHtml.Options.defaults());
        }
        Counts delta = Counts.now().minus(before);
        assertEquals(expected, html);
        assertEquals(3, delta.family);
        assertTrue(delta.style <= 6, "style computations=" + delta.style);
        assertTrue(spans(html) >= 40, "spans=" + spans(html));
    }
}
