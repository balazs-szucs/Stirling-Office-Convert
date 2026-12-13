package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.documentinterchange.markedcontent.PDPropertyList;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationText;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Assumptions;

class AltHarvest2Test {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

    private static final COSName ALT = COSName.getPDFName("Alt");

    private static final String XOBJECT_ALT = "XObject alt FD507X";

    private static final String MARKED_INLINE_ALT = "Marked inline alt FD507M";

    private static final String ANNOT_ALT = "Annotation contents FD507A";

    private static final String MARKED_NAMED_ALT = "Marked named alt FD507N";

    @TempDir Path dir;

    @Test
    void everyUntaggedSourceReachesPictureDescription() throws Exception {
        Path pdf = dir.resolve("sources.pdf");
        sources(pdf);
        List<String> descr = descriptions(convert(pdf, "sources.docx"));
        assertEquals(List.of(XOBJECT_ALT, MARKED_INLINE_ALT, ANNOT_ALT, "", MARKED_NAMED_ALT), descr,
                "xobject, marked-inline, annotation and marked-named alts, with the plain control blank");
    }

    @Test
    void markedAltOutranksXObjectAlt() throws Exception {
        Path pdf = dir.resolve("marked-first.pdf");
        single(pdf, true, false, false);
        List<String> descr = descriptions(convert(pdf, "marked-first.docx"));
        assertTrue(descr.contains(MARKED_INLINE_ALT), descr.toString());
        assertEquals(-1, descr.indexOf(XOBJECT_ALT), descr.toString());
    }

    @Test
    void annotationOutranksXObjectAlt() throws Exception {
        Path pdf = dir.resolve("annot-first.pdf");
        single(pdf, false, true, true);
        List<String> descr = descriptions(convert(pdf, "annot-first.docx"));
        assertTrue(descr.contains(ANNOT_ALT), descr.toString());
        assertEquals(-1, descr.indexOf(XOBJECT_ALT), descr.toString());
    }

    @Test
    void plainImageKeepsEmptyDescription() throws Exception {
        Path pdf = dir.resolve("plain.pdf");
        single(pdf, false, false, false);
        List<String> descr = descriptions(convert(pdf, "plain.docx"));
        assertEquals(List.of(""), descr);
    }

    @Test
    void synthTrioMatchesDescriptions() throws Exception {
        byte[] pdf;
        byte[] docx;
        try (InputStream in = getClass().getResourceAsStream("/synth/alt-harvest2/input.pdf")) {
            assertNotNull(in, "synth input.pdf is committed with this test");
            pdf = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/alt-harvest2/output.docx")) {
            assertNotNull(in, "synth output.docx is committed with this test");
            docx = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/alt-harvest2/README.txt")) {
            assertNotNull(in, "synth README.txt is committed with this test");
        }
        Path inPdf = dir.resolve("trio-input.pdf");
        Files.write(inPdf, pdf);
        assertEquals(descriptionsOf(docx), descriptions(convert(inPdf, "trio-output.docx")),
                "reconverting the committed synth input reproduces the committed output descriptions");
        assertEquals(List.of(XOBJECT_ALT, MARKED_INLINE_ALT, ANNOT_ALT, "", MARKED_NAMED_ALT),
                descriptionsOf(docx));
    }

    // Regenerates the committed synth trio (core/src/test/resources/synth/alt-harvest2) when FD441_REGEN=1.
    @Test
    void regenerateSynthFixture() throws Exception {
        Assumptions.assumeTrue("1".equals(System.getenv("FD441_REGEN")));
        Path out = Path.of("src/test/resources/synth/alt-harvest2");
        Files.createDirectories(out);
        Path input = out.resolve("input.pdf");
        sources(input);
        PdfToDocx.convert(input, out.resolve("output.docx"), PdfToDocx.Options.defaults());
    }

    private List<String> descriptions(Path docx) throws Exception {
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            ZipEntry entry = zip.getEntry("word/document.xml");
            return descriptions(new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static List<String> descriptionsOf(byte[] docx) throws Exception {
        Path tmp = Files.createTempFile("fd507-trio", ".docx");
        try {
            Files.write(tmp, docx);
            try (ZipFile zip = new ZipFile(tmp.toFile())) {
                ZipEntry entry = zip.getEntry("word/document.xml");
                return descriptions(new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8));
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static List<String> descriptions(String xml) {
        List<String> out = new ArrayList<>();
        int at = 0;
        while (true) {
            int start = xml.indexOf("descr=\"", at);
            if (start < 0) {
                return out;
            }
            start += "descr=\"".length();
            int end = xml.indexOf('"', start);
            out.add(xml.substring(start, end));
            at = end;
        }
    }

    private Path convert(Path pdf, String name) throws Exception {
        Path docx = dir.resolve(name);
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        return docx;
    }

    // Five images down one page: XObject /Alt, marked-content inline /Alt,
    // annotation /Contents, a plain control, and marked content naming a
    // /Properties entry. B-E share one plain XObject, so a per-occurrence
    // text reaching only its own picture proves the join is positional.
    private static void sources(Path pdf) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            PDImageXObject altImage = picture(doc, 0xB80000);
            altImage.getCOSObject().setString(ALT, XOBJECT_ALT);
            PDImageXObject plain = picture(doc, 0x00A800);
            PDResources resources = new PDResources();
            COSDictionary named = new COSDictionary();
            named.setItem(ALT, new COSString(MARKED_NAMED_ALT));
            resources.put(COSName.getPDFName("P1"), PDPropertyList.create(named));
            page.setResources(resources);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, 72, 756, "FD507 alt harvest probe page.");
                cs.drawImage(altImage, 72, 620, 120, 60);
                COSDictionary inline = new COSDictionary();
                inline.setString(ALT, MARKED_INLINE_ALT);
                cs.beginMarkedContent(COSName.getPDFName("Figure"), PDPropertyList.create(inline));
                cs.drawImage(plain, 72, 500, 120, 60);
                cs.endMarkedContent();
                cs.drawImage(plain, 72, 380, 120, 60);
                cs.drawImage(plain, 72, 260, 120, 60);
                namedMarked(cs);
                cs.drawImage(plain, 72, 140, 120, 60);
                cs.endMarkedContent();
                text(cs, 72, 100, "FD507 probe closing paragraph.");
            }
            PDAnnotationText note = new PDAnnotationText();
            note.setRectangle(new PDRectangle(72, 380, 120, 60));
            note.setContents(ANNOT_ALT);
            page.getAnnotations().add(note);
            doc.save(pdf.toFile());
        }
    }

    private static void single(Path pdf, boolean marked, boolean annot, boolean xobjectAlt) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            PDImageXObject image = picture(doc, 0x0000C8);
            if (xobjectAlt) {
                image.getCOSObject().setString(ALT, XOBJECT_ALT);
            }
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, 72, 756, "FD507 alt precedence probe page.");
                COSDictionary inline = new COSDictionary();
                inline.setString(ALT, MARKED_INLINE_ALT);
                if (marked) {
                    cs.beginMarkedContent(COSName.getPDFName("Figure"), PDPropertyList.create(inline));
                }
                cs.drawImage(image, 72, 620, 120, 60);
                if (marked) {
                    cs.endMarkedContent();
                }
                text(cs, 72, 556, "FD507 precedence closing paragraph.");
            }
            if (annot) {
                PDAnnotationText note = new PDAnnotationText();
                note.setRectangle(new PDRectangle(72, 620, 120, 60));
                note.setContents(ANNOT_ALT);
                page.getAnnotations().add(note);
            }
            doc.save(pdf.toFile());
        }
    }

    // PDFBox has no named-property BDC writer; the raw operator is the point of this probe.
    @SuppressWarnings("deprecation")
    private static void namedMarked(PDPageContentStream cs) throws IOException {
        cs.appendRawCommands("/Span /P1 BDC\n");
    }

    private static PDImageXObject picture(PDDocument doc, int rgb) throws IOException {
        BufferedImage image = new BufferedImage(4, 3, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 4; x++) {
            for (int y = 0; y < 3; y++) {
                image.setRGB(x, y, x == 0 ? rgb : x == 1 ? 0xF0F0F0 : x == 2 ? 0x303030 : 0xC0C0C0);
            }
        }
        return LosslessFactory.createFromImage(doc, image);
    }

    private static void text(PDPageContentStream cs, float x, float y, String s) throws IOException {
        cs.beginText();
        cs.setFont(REGULAR, 11);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }
}
