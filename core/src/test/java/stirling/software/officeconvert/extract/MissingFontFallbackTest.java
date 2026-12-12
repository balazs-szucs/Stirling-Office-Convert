package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipFile;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToHtml;
import stirling.software.officeconvert.PdfToSvg;
import stirling.software.officeconvert.html.FixedHtml;
import stirling.software.officeconvert.model.Scripts;

class MissingFontFallbackTest {

    @TempDir Path dir;

    private static FontInfo resolve(String name) throws IOException {
        return resolve(name, null);
    }

    private static FontInfo resolve(String name, Integer weight) throws IOException {
        COSDictionary dict = new COSDictionary();
        dict.setItem(COSName.TYPE, COSName.FONT);
        dict.setItem(COSName.SUBTYPE, COSName.TYPE1);
        dict.setName(COSName.BASE_FONT, name);
        COSDictionary fd = new COSDictionary();
        fd.setItem(COSName.TYPE, COSName.FONT_DESC);
        fd.setName(COSName.FONT_NAME, name);
        fd.setInt(COSName.FLAGS, 32);
        if (weight != null) {
            fd.setInt(COSName.FONT_WEIGHT, weight);
        }
        COSArray bbox = new COSArray();
        for (int v : new int[] {-40, -250, 1000, 750}) {
            bbox.add(COSInteger.get(v));
        }
        fd.setItem(COSName.FONT_BBOX, bbox);
        fd.setInt(COSName.ITALIC_ANGLE, 0);
        fd.setInt(COSName.ASCENT, 750);
        fd.setInt(COSName.DESCENT, -250);
        fd.setInt(COSName.CAP_HEIGHT, 680);
        fd.setInt(COSName.STEM_V, 80);
        dict.setItem(COSName.FONT_DESC, fd);
        return new FontResolver().resolve(new PDType1Font(dict));
    }

    @Test
    void aHeavyWeightJoinedToTheFamilyNameIsBoldLikeTheDashedForm() throws IOException {
        assertTrue(resolve("FooSansHeavy").bold(), "camel Heavy");
        assertTrue(resolve("FooSans-Heavy").bold(), "dashed Heavy control");
        FontInfo both = resolve("FooSansHeavyItalic");
        assertTrue(both.bold() && both.italic(), "camel HeavyItalic");
        assertFalse(resolve("FooSansLight").bold(), "Light stays non-bold");
    }

    @Test
    void knownSerifFacesWithoutASerifFlagCollapseToTheSerifStandIn() throws IOException {
        assertEquals("Times New Roman", resolve("PlayfairDisplay-Regular").family());
        assertTrue(resolve("PlayfairDisplay-Regular").serif());
        assertEquals("Times New Roman", resolve("PlayfairDisplay-Bold").family());
        assertTrue(resolve("PlayfairDisplay-Bold").bold());
        assertEquals("Times New Roman", resolve("Merriweather").family());
        assertEquals("Times New Roman", resolve("Lora-Regular").family());
        assertEquals("Times New Roman", resolve("CrimsonPro-Regular").family());
    }

    @Test
    void knownMonoFacesWithoutAFixedPitchFlagCollapseToTheMonoStandIn() throws IOException {
        assertEquals("Courier New", resolve("Menlo-Regular").family());
        assertTrue(resolve("Menlo-Regular").mono());
        assertEquals("Courier New", resolve("Hack-Regular").family());
        assertEquals("Courier New", resolve("Monaco").family());
    }

    @Test
    void metricCompatibleControlsKeepTheirStandIns() throws IOException {
        assertEquals("Arial", resolve("Helvetica-Bold").family());
        assertTrue(resolve("Helvetica-Bold").bold());
        assertEquals("Times New Roman", resolve("Times-Roman").family());
        assertEquals("Courier New", resolve("Courier").family());
        assertEquals("Calibri", resolve("Carlito-Regular").family());
        assertEquals("Arial", resolve("LiberationSans").family());
    }

    @Test
    void cjkTextFromAMissingCjkFontRoutesToACjkEastAsiaFont() {
        String han = "\u4e2d\u6587\u529e\u516c\u5b57\u4f53";
        assertEquals("Microsoft YaHei", Scripts.fonts("Arial", han, null).eastAsian());
        assertEquals("SimSun", Scripts.fonts("Times New Roman", han, null).eastAsian());
        assertEquals("Malgun Gothic", Scripts.fonts("Arial", "\uD55C\uAD6D\uC5B4", null).eastAsian());
    }

    @Test
    void theHtmlGenericFallbackMatchesTheClassOfAKnownMissingFace() {
        assertTrue(FixedHtml.family("PlayfairDisplay-Regular").endsWith(",serif"),
                FixedHtml.family("PlayfairDisplay-Regular"));
        assertTrue(FixedHtml.family("Menlo-Regular").endsWith(",monospace"),
                FixedHtml.family("Menlo-Regular"));
        assertTrue(FixedHtml.family("Helvetica").endsWith(",sans-serif"));
    }

    @Test
    void aDescriptorWeightMakesMissingFontTextBoldInHtmlAndSvgToo() throws Exception {
        Path pdf = writeWeighted("weighted.pdf", "FooSans", "<48656c6c6f>");
        Path html = dir.resolve("weighted.html");
        PdfToHtml.convertFixed(pdf, html, FixedHtml.Options.defaults());
        String page = Files.readString(html, StandardCharsets.UTF_8);
        assertTrue(page.contains("font-weight:bold"), page);
        Path svg = dir.resolve("weighted.svg");
        PdfToSvg.convert(pdf, svg, PdfToSvg.Options.defaults());
        String drawing = Files.readString(svg, StandardCharsets.UTF_8);
        assertTrue(drawing.contains("font-weight=\"bold\""), drawing);
    }

    @Test
    void cjkTextInADocxFromAMissingCjkFontCarriesACjkEastAsiaFont() throws Exception {
        Path pdf = writeCjk("cjk.pdf", "NotoSansCJKsc-Regular");
        Path docx = dir.resolve("cjk.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            String xml = new String(zip.getInputStream(zip.getEntry("word/document.xml")).readAllBytes(),
                    StandardCharsets.UTF_8);
            assertTrue(xml.contains("\u4e2d\u6587"), xml);
            assertTrue(xml.contains("Microsoft YaHei"), xml);
        }
        Path serifPdf = writeCjk("cjk-serif.pdf", "NotoSerifCJKsc-Regular");
        Path serifDocx = dir.resolve("cjk-serif.docx");
        PdfToDocx.convert(serifPdf, serifDocx, PdfToDocx.Options.defaults());
        try (ZipFile zip = new ZipFile(serifDocx.toFile())) {
            String xml = new String(zip.getInputStream(zip.getEntry("word/document.xml")).readAllBytes(),
                    StandardCharsets.UTF_8);
            assertTrue(xml.contains("SimSun"), xml);
        }
    }

    private Path writeWeighted(String name, String baseFont, String hex) throws Exception {
        COSDictionary font = new COSDictionary();
        font.setItem(COSName.TYPE, COSName.FONT);
        font.setItem(COSName.SUBTYPE, COSName.TRUE_TYPE);
        font.setName(COSName.BASE_FONT, baseFont);
        font.setItem(COSName.ENCODING, COSName.WIN_ANSI_ENCODING);
        font.setInt(COSName.FIRST_CHAR, 0);
        font.setInt(COSName.LAST_CHAR, 255);
        COSArray widths = new COSArray();
        for (int i = 0; i < 256; i++) {
            widths.add(COSInteger.get(600));
        }
        font.setItem(COSName.WIDTHS, widths);
        COSDictionary fd = new COSDictionary();
        fd.setItem(COSName.TYPE, COSName.FONT_DESC);
        fd.setName(COSName.FONT_NAME, baseFont);
        fd.setInt(COSName.FLAGS, 32);
        fd.setInt(COSName.FONT_WEIGHT, 700);
        COSArray bbox = new COSArray();
        for (int v : new int[] {-40, -250, 1000, 750}) {
            bbox.add(COSInteger.get(v));
        }
        fd.setItem(COSName.FONT_BBOX, bbox);
        fd.setInt(COSName.ITALIC_ANGLE, 0);
        fd.setInt(COSName.ASCENT, 750);
        fd.setInt(COSName.DESCENT, -250);
        fd.setInt(COSName.CAP_HEIGHT, 680);
        fd.setInt(COSName.STEM_V, 80);
        font.setItem(COSName.FONT_DESC, fd);
        COSDictionary fonts = new COSDictionary();
        fonts.setItem("F1", font);
        return writePdf(name, fonts, "/F1 28 Tf 40 720 Td " + hex + " Tj");
    }

    private Path writeCjk(String name, String baseFont) throws Exception {
        String han = "\u4e2d\u6587\u6d4b\u8bd5";
        COSDictionary cid = new COSDictionary();
        cid.setItem(COSName.TYPE, COSName.FONT);
        cid.setItem(COSName.SUBTYPE, COSName.CID_FONT_TYPE2);
        cid.setName(COSName.BASE_FONT, baseFont);
        COSDictionary info = new COSDictionary();
        info.setItem(COSName.REGISTRY, new COSString("Adobe"));
        info.setItem(COSName.ORDERING, new COSString("Identity"));
        info.setInt(COSName.SUPPLEMENT, 0);
        cid.setItem(COSName.CIDSYSTEMINFO, info);
        COSDictionary fd = new COSDictionary();
        fd.setItem(COSName.TYPE, COSName.FONT_DESC);
        fd.setName(COSName.FONT_NAME, baseFont);
        fd.setInt(COSName.FLAGS, 32);
        COSArray bbox = new COSArray();
        for (int v : new int[] {-40, -250, 1000, 750}) {
            bbox.add(COSInteger.get(v));
        }
        fd.setItem(COSName.FONT_BBOX, bbox);
        fd.setInt(COSName.ITALIC_ANGLE, 0);
        fd.setInt(COSName.ASCENT, 750);
        fd.setInt(COSName.DESCENT, -250);
        fd.setInt(COSName.CAP_HEIGHT, 680);
        fd.setInt(COSName.STEM_V, 80);
        cid.setItem(COSName.FONT_DESC, fd);
        cid.setInt(COSName.DW, 1000);
        COSArray descendants = new COSArray();
        descendants.add(cid);
        COSDictionary font = new COSDictionary();
        font.setItem(COSName.TYPE, COSName.FONT);
        font.setItem(COSName.SUBTYPE, COSName.TYPE0);
        font.setName(COSName.BASE_FONT, baseFont);
        font.setItem(COSName.ENCODING, COSName.getPDFName("Identity-H"));
        font.setItem(COSName.DESCENDANT_FONTS, descendants);
        StringBuilder cmap = new StringBuilder("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n"
                + "1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n4 beginbfchar\n");
        StringBuilder hex = new StringBuilder("<");
        for (int i = 0; i < han.length(); i++) {
            cmap.append(String.format("<%04X> <%04X>%n", i + 1, (int) han.charAt(i)));
            hex.append(String.format("%04X", i + 1));
        }
        cmap.append("endbfchar\nendcmap\nend\nend\n");
        Path pdf = dir.resolve(name);
        try (PDDocument doc = new PDDocument()) {
            COSStream toUnicode = doc.getDocument().createCOSStream();
            try (OutputStream out = toUnicode.createOutputStream()) {
                out.write(cmap.toString().getBytes(StandardCharsets.ISO_8859_1));
            }
            font.setItem(COSName.TO_UNICODE, toUnicode);
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            COSDictionary resources = new COSDictionary();
            COSDictionary fonts = new COSDictionary();
            fonts.setItem("F1", font);
            resources.setItem(COSName.FONT, fonts);
            page.getCOSObject().setItem(COSName.RESOURCES, resources);
            String body = "BT /F1 32 Tf 40 720 Td " + hex + "> Tj ET";
            COSStream stream = doc.getDocument().createCOSStream();
            try (OutputStream out = stream.createOutputStream()) {
                out.write(body.getBytes(StandardCharsets.ISO_8859_1));
            }
            page.getCOSObject().setItem(COSName.CONTENTS, stream);
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private Path writePdf(String name, COSDictionary fonts, String body) throws IOException {
        Path pdf = dir.resolve(name);
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            COSDictionary resources = new COSDictionary();
            resources.setItem(COSName.FONT, fonts);
            page.getCOSObject().setItem(COSName.RESOURCES, resources);
            COSStream stream = doc.getDocument().createCOSStream();
            try (OutputStream out = stream.createOutputStream()) {
                out.write(("BT " + body + " ET").getBytes(StandardCharsets.ISO_8859_1));
            }
            page.getCOSObject().setItem(COSName.CONTENTS, stream);
            doc.save(pdf.toFile());
        }
        return pdf;
    }
}
