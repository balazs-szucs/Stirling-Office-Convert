package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.optionalcontent.PDOptionalContentGroup;
import org.apache.pdfbox.pdmodel.graphics.optionalcontent.PDOptionalContentProperties;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.extract.GuardedRenderer;
import stirling.software.officeconvert.extract.PageData;
import stirling.software.officeconvert.extract.PageReader;
import stirling.software.officeconvert.layout.OcrText;

class Tr3TextTest {

    private static final String VISIBLE = "VISIBLEPRINTEDHEAD visible line.";
    private static final String OCR2 = "SECONDOCRPARA end of invisible text.";

    @TempDir Path dir;

    @Test
    void synthTrioExtractsTr3TextToTxtDocxAndEpub() throws Exception {
        Path pdf = dir.resolve("input.pdf");
        try (var in = Tr3TextTest.class.getResourceAsStream("/synth/tr3-text/input.pdf")) {
            Files.write(pdf, in.readAllBytes());
        }
        String expected = new String(Tr3TextTest.class.getResourceAsStream("/synth/tr3-text/output.txt").readAllBytes(),
                StandardCharsets.UTF_8);

        Path txt = dir.resolve("out.txt");
        PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
        String text = Files.readString(txt, StandardCharsets.UTF_8);
        assertEquals(normalised(expected), normalised(text), text);
        assertFalse(text.contains("CLIPONLYMARK"), text);

        Path docx = dir.resolve("out.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        String docxWords = words(part(Files.readAllBytes(docx), "word/document.xml"));
        assertTrue(docxWords.contains("OCRINVISIBLEMARK"), docxWords);
        assertTrue(docxWords.contains("SECONDOCRPARA"), docxWords);
        assertTrue(docxWords.contains("VISIBLEPRINTEDHEAD"), docxWords);
        assertFalse(docxWords.contains("CLIPONLYMARK"), docxWords);

        Path epub = dir.resolve("out.epub");
        PdfToEpub.convert(pdf, epub, PdfToDocx.Options.defaults());
        String epubWords = words(textParts(Files.readAllBytes(epub)));
        assertTrue(epubWords.contains("OCRINVISIBLEMARK"), epubWords);
        assertTrue(epubWords.contains("SECONDOCRPARA"), epubWords);
        assertFalse(epubWords.contains("CLIPONLYMARK"), epubWords);
    }

    @Test
    void tr3BodyMatchesTheTr0Control() throws Exception {
        String tr3 = text(body(3));
        String tr0 = text(body(0));
        for (String expected : new String[] {"VISIBLEPRINTEDHEAD", "OCRINVISIBLEMARK", "SECONDOCRPARA"}) {
            assertTrue(tr3.contains(expected), tr3);
            assertTrue(tr0.contains(expected), tr0);
        }
    }

    @Test
    void textModelKeepsTr3InvisibleAndTr7ClipOnlyApart() throws Exception {
        try (PDDocument doc = page("/OC /L1 BDC BT /F1 12 Tf 3 Tr 72 720 Td (LayerOffMark) Tj ET EMC "
                + "BT /F1 12 Tf 3 Tr 72 700 Td (TrThreeMark) Tj ET "
                + "BT /F1 12 Tf 7 Tr 72 660 Td (TrSevenMark) Tj ET "
                + "BT /F1 12 Tf 0 Tr 72 620 Td (ShownMark) Tj ET", true)) {
            List<PageData> pages = new ArrayList<>();
            new PageReader(doc).read(0, 0, false, pages::add);
            PageData page = pages.getFirst();
            String all = page.glyphs().stream().map(g -> g.text).collect(java.util.stream.Collectors.joining())
                    + page.hidden().stream().map(g -> g.text).collect(java.util.stream.Collectors.joining());
            assertFalse(all.contains("LayerOffMark"), all);
            Glyph tr3 = page.hidden().stream().filter(g -> g.text.equals("T")).findFirst().orElseThrow();
            assertTrue(tr3.invisible);
            assertFalse(tr3.clipOnly);
            assertTrue(page.hidden().stream().anyMatch(g -> g.clipOnly && g.text.equals("T")));
            String extracted = OcrText.pageGlyphs(page).stream().map(g -> g.text)
                    .collect(java.util.stream.Collectors.joining());
            assertTrue(extracted.contains("TrThreeMark"), extracted);
            assertTrue(extracted.contains("ShownMark"), extracted);
            assertFalse(extracted.contains("TrSevenMark"), extracted);
            assertFalse(extracted.contains("LayerOffMark"), extracted);
        }
    }

    @Test
    void aTr3CopyOfVisibleGlyphsIsNotReadTwice() throws Exception {
        String text = text("BT /F1 12 Tf 0 Tr 72 700 Td (DuplicatedMark same words here) Tj ET "
                + "BT /F1 12 Tf 3 Tr 72 700 Td (DuplicatedMark same words here) Tj ET");
        assertEquals(1, text.split("DuplicatedMark", -1).length - 1, text);
    }

    @Test
    void renderingPathsDoNotPaintTr3() throws Exception {
        String content = "BT /F1 18 Tf 3 Tr 72 700 Td (OCRINVISIBLEMARK hidden words) Tj ET "
                + "BT /F1 12 Tf 0 Tr 72 600 Td (VisibleBody) Tj ET";
        try (PDDocument doc = page(content, false)) {
            ByteArrayOutputStream svgOut = new ByteArrayOutputStream();
            PdfToSvg.writePage(doc, 0, svgOut, PdfToSvg.Options.defaults());
            String svg = svgOut.toString(StandardCharsets.UTF_8);
            assertTrue(svg.contains("VisibleBody"), svg);
            assertTrue(svg.contains("<tspan fill-opacity=\"0\" stroke=\"none\">OCRINVISIBLEMARK hidden words</tspan>"), svg);
            assertFalse(svg.contains(">OCRINVISIBLEMARK hidden words</text>"), svg);
        }
        try (PDDocument doc = page(content, false)) {
            BufferedImage image = new GuardedRenderer(doc, "test").draw(0, 1f, ImageType.RGB);
            assertFalse(dark(image, 70, 60, 320, 110), "Tr 3 glyphs must not be painted");
            assertTrue(dark(image, 70, 175, 220, 210), "the Tr 0 control line is painted");
        }
    }

    private static boolean dark(BufferedImage image, int x0, int y0, int x1, int y1) {
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int rgb = image.getRGB(x, y);
                if (((rgb >> 16) & 0xFF) < 128 && ((rgb >> 8) & 0xFF) < 128 && (rgb & 0xFF) < 128) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String body(int mode) {
        return "BT /F1 10 Tf 0 Tr 50 740 Td (" + VISIBLE + ") Tj ET "
                + "BT /F1 14 Tf " + mode + " Tr 50 700 Td (OCRINVISIBLEMARK first part of the) Tj ET "
                + "BT /F1 14 Tf " + mode + " Tr 50 680 Td (scanned paragraph continues here.) Tj ET "
                + "BT /F1 14 Tf " + mode + " Tr 50 660 Td (" + OCR2 + ") Tj ET";
    }

    private static String text(String content) throws IOException {
        try (PDDocument doc = page(content, false)) {
            return PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
    }

    private static PDDocument page(String content, boolean layered) throws IOException {
        PDDocument document = new PDDocument();
        PDPage page = new PDPage(PDRectangle.LETTER);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        page.setResources(resources);
        document.addPage(page);
        if (layered) {
            PDOptionalContentProperties layers = new PDOptionalContentProperties();
            PDOptionalContentGroup group = new PDOptionalContentGroup("Layer");
            layers.addGroup(group);
            layers.setGroupEnabled(group, false);
            document.getDocumentCatalog().setOCProperties(layers);
            org.apache.pdfbox.cos.COSDictionary named = new org.apache.pdfbox.cos.COSDictionary();
            named.setItem(COSName.getPDFName("L1"), group);
            resources.getCOSObject().setItem(COSName.PROPERTIES, named);
        }
        PDStream stream = new PDStream(document);
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(stream);
        return document;
    }

    private static String normalised(String s) {
        return s.replaceAll("\\s+", " ").trim();
    }

    private static String words(String xml) {
        return xml.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
    }

    private static String part(byte[] zip, String name) throws IOException {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                byte[] b = in.readAllBytes();
                if (e.getName().equals(name)) {
                    return new String(b, StandardCharsets.UTF_8);
                }
            }
        }
        return "";
    }

    private static String textParts(byte[] zip) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                byte[] b = in.readAllBytes();
                if (e.getName().endsWith(".xhtml") || e.getName().endsWith(".html")) {
                    sb.append(new String(b, StandardCharsets.UTF_8));
                }
            }
        }
        return sb.toString();
    }
}
