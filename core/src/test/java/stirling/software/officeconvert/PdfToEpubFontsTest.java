package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.html.EpubWriter;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;

class PdfToEpubFontsTest {

    private static final String TEXT = "Quarterly revenue grew in every region";

    private static byte[] liberation() throws IOException {
        try (InputStream in = PDDocument.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            return in.readAllBytes();
        }
    }

    private static byte[] pdf(boolean embedded) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            var font = embedded ? PDType0Font.load(doc, new ByteArrayInputStream(liberation()), false)
                    : new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            if (embedded) {
                font.getFontDescriptor().setFontFamily("Arial");
            }
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 12);
                cs.newLineAtOffset(72, 700);
                cs.showText(TEXT);
                cs.endText();
                cs.beginText();
                cs.setFont(font, 12);
                cs.newLineAtOffset(72, 684);
                cs.showText("Office flowers offer waffles and Stuffing flows.");
                cs.endText();
            }
            doc.save(bytes);
        }
        return bytes.toByteArray();
    }

    private static Map<String, byte[]> epub(byte[] pdf, EbookOptions book) throws IOException {
        Map<String, byte[]> parts = new LinkedHashMap<>();
        try (PDDocument doc = Loader.loadPDF(pdf);
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfToEpub.convert(doc, out, new PdfToDocx.Options(1, 0, true, 150, null), book);
            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
                for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                    parts.put(e.getName(), zip.readAllBytes());
                }
            }
        }
        return parts;
    }

    private static String text(Map<String, byte[]> parts, String name) {
        byte[] b = parts.get(name);
        return b == null ? null : new String(b, StandardCharsets.UTF_8);
    }

    @Test
    void embeddedPdfFontsAreSubsetIntoTheEpub() throws IOException {
        for (EbookOptions.Device device : EbookOptions.Device.values()) {
            Map<String, byte[]> parts = epub(pdf(true), EbookOptions.defaults().device(device));
            byte[] font = parts.get("OEBPS/fonts/font1.ttf");
            assertNotNull(font, device + ": " + parts.keySet());
            assertTrue(font.length < liberation().length / 10,
                    device + ": subset font is " + font.length + " of " + liberation().length);
            String css = text(parts, "OEBPS/styles/book.css");
            assertTrue(css.startsWith("@font-face{font-family:'Arial';font-weight:normal;font-style:normal;"
                    + "src:url(../fonts/font1.ttf) format('truetype')}\n"), device + ": " + css);
            String opf = text(parts, "OEBPS/content.opf");
            assertTrue(opf.contains("<item id=\"font1\" href=\"fonts/font1.ttf\" media-type=\"font/ttf\"/>"),
                    device + ": " + opf);
            try (TrueTypeFont ttf = new TTFParser().parse(new RandomAccessReadBuffer(font))) {
                assertTrue(ttf.getUnicodeCmapLookup().getGlyphId('Q') > 0);
                assertEquals(0, ttf.getUnicodeCmapLookup().getGlyphId('Z'), "unused letters stay out");
                assertTrue(ttf.getNumberOfGlyphs() < liberation().length / 1000 + 100);
            }
        }
    }

    @Test
    void fontsThatAreNotEmbeddedAddNoFontFiles() throws IOException {
        Map<String, byte[]> parts = epub(pdf(false), EbookOptions.defaults());
        assertTrue(parts.keySet().stream().noneMatch(n -> n.startsWith("OEBPS/fonts/")), parts.keySet().toString());
        assertFalse(text(parts, "OEBPS/styles/book.css").contains("@font-face"));
        assertTrue(text(parts, "OEBPS/text/ch1.xhtml").contains("Quarterly revenue"));
    }

    @Test
    void trioInputEmbedsItsFontWithTheMixedParagraphPitch() throws IOException {
        byte[] input;
        try (InputStream in = getClass().getResourceAsStream("/synth/calibre-fonts/input.pdf")) {
            assertNotNull(in, "synth trio input.pdf");
            input = in.readAllBytes();
        }
        Map<String, byte[]> parts = epub(input, EbookOptions.defaults());
        assertNotNull(parts.get("OEBPS/fonts/font1.ttf"), parts.keySet().toString());
        String chapter = text(parts, "OEBPS/text/ch1.xhtml");
        assertTrue(chapter.contains("line-height:26pt;"), chapter);
        assertFalse(chapter.contains("min-height"), chapter);
    }

    private static final RunStyle BODY = new RunStyle("Arial", 12, false, false, false, false, 0, -1, 0, false);

    private static Map<String, byte[]> modelBook(EbookOptions book) throws IOException {
        Paragraph p = new Paragraph();
        p.lineRule = Paragraph.LineRule.AT_LEAST;
        p.lineHeight = 26;
        p.inlines.add(new Inline.Text("Mixed sizes then ", BODY, null, -1));
        p.inlines.add(new Inline.Text("Tallword", BODY.withSize(20), null, -1));
        p.inlines.add(new Inline.Text(" resumes", BODY, null, -1));
        StyleSheet styles = new StyleSheet(BODY);
        Map<String, byte[]> parts = new LinkedHashMap<>();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (EpubWriter w = new EpubWriter(out, Pictures.COMPACT,
                new EpubWriter.Book(null, "en", book, null))) {
            w.begin(styles, null);
            w.block(p);
            w.finish(new Section(), null, null, styles, "Spacing", "FD345");
        }
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                parts.put(e.getName(), zip.readAllBytes());
            }
        }
        return parts;
    }

    @Test
    void atLeastPitchBecomesTheLineHeightInBothDevices() throws IOException {
        String tablet = text(modelBook(EbookOptions.defaults()), "OEBPS/text/ch1.xhtml");
        assertTrue(tablet.contains("line-height:26pt;"), tablet);
        assertFalse(tablet.contains("min-height"), tablet);
        String kindle = text(modelBook(EbookOptions.defaults().device(EbookOptions.Device.KINDLE)),
                "OEBPS/text/ch1.xhtml");
        assertTrue(kindle.contains("line-height:2;"), kindle);
        assertFalse(kindle.contains("min-height"), kindle);
    }
}
