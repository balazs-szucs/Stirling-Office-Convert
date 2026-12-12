package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.Salvage;

class SaveAsRepairTest {

    @TempDir
    Path dir;

    private static final PdfOptimizer.Options REWRITE = PdfOptimizer.Options.defaults().alwaysRewrite(true);

    private static final String CONTENT = "BT /F1 12 Tf 40 100 Td (MarkerText) Tj ET";

    private Path textPage(String name) throws Exception {
        return RawPdf.page("/Font<<" + RawPdf.helvetica("F1") + ">>", CONTENT).write(dir, name);
    }

    private static COSDictionary pagesOf(PDDocument doc) {
        return (COSDictionary) doc.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.PAGES);
    }

    @Test
    void salvageXrefStaysBoundedForHugePhantomObjectNumbers() throws Exception {
        String damaged = "%PDF-1.4\n1 0 obj <</Type/Catalog/Pages 2 0 R>> endobj\n"
                + "2 0 obj <</Type/Pages/Kids[3 0 R]/Count 1>> endobj\n"
                + "3 0 obj <</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]>> endobj\n"
                + "4 0 obj " + RawPdf.stream("", "7999999 0 obj phantom") + " endobj\n";
        Path input = dir.resolve("huge-phantom.pdf");
        Files.writeString(input, damaged, StandardCharsets.ISO_8859_1);
        Path output = dir.resolve("huge-phantom-rebuilt.pdf");
        assertEquals(1, Salvage.rebuild(input, output).pages());
        assertTrue(Files.size(output) < 8192, "rebuilt file is " + Files.size(output) + " bytes");
        try (PDDocument document = Loader.loadPDF(output.toFile())) {
            assertEquals(1, document.getNumberOfPages());
        }
    }

    @Test
    void danglingKidIsReplacedByBlankPage() throws Exception {
        // The rewrite's page-tree repair replaces a dangling kid with a blank
        // page (keeping one slot per declared entry) and corrects the count.
        RawPdf raw = RawPdf.page("/Font<<" + RawPdf.helvetica("F1") + ">>", CONTENT);
        raw.set(2, "<</Type/Pages/Kids[3 0 R 99 0 R]/Count 99/MediaBox[0 0 200 200]>>");
        Path input = raw.write(dir, "dangling-kid");
        Path output = dir.resolve("dangling-kid-fixed.pdf");
        var result = PdfOptimizer.optimize(input, output, REWRITE);
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("blank page")), result.warnings().toString());
        try (PDDocument document = Loader.loadPDF(output.toFile())) {
            assertEquals(2, document.getNumberOfPages());
            COSDictionary pages = pagesOf(document);
            assertEquals(COSName.PAGES, pages.getCOSName(COSName.TYPE));
            assertEquals(2, ((COSInteger) pages.getItem(COSName.COUNT)).intValue());
            COSArray kids = (COSArray) pages.getDictionaryObject(COSName.KIDS);
            assertEquals(2, kids.size());
            assertTrue(new PDFTextStripper().getText(document).contains("MarkerText"));
        }
    }

    @Test
    void stringCountIsRepaired() throws Exception {
        RawPdf raw = RawPdf.page("/Font<<" + RawPdf.helvetica("F1") + ">>", CONTENT);
        raw.set(2, "<</Type/Pages/Kids[3 0 R]/Count(1)>>");
        Path input = raw.write(dir, "string-count");
        Path output = dir.resolve("string-count-fixed.pdf");
        PdfOptimizer.optimize(input, output, REWRITE);
        try (PDDocument document = Loader.loadPDF(output.toFile())) {
            assertEquals(1, document.getNumberOfPages());
            COSDictionary pages = pagesOf(document);
            assertEquals(1, ((COSInteger) pages.getItem(COSName.COUNT)).intValue());
        }
    }

    @Test
    void missingPagesTypeIsRepaired() throws Exception {
        RawPdf raw = RawPdf.page("/Font<<" + RawPdf.helvetica("F1") + ">>", CONTENT);
        raw.set(2, "<</Kids[3 0 R]/Count 1>>");
        Path input = raw.write(dir, "pages-no-type");
        Path output = dir.resolve("pages-no-type-fixed.pdf");
        PdfOptimizer.optimize(input, output, REWRITE);
        try (PDDocument document = Loader.loadPDF(output.toFile())) {
            assertEquals(1, document.getNumberOfPages());
            assertEquals(COSName.PAGES, pagesOf(document).getCOSName(COSName.TYPE));
        }
    }

    @Test
    void soundPageTreeIsLeftAlone() throws Exception {
        Path input = textPage("sound");
        Path output = dir.resolve("sound-optimized.pdf");
        var result = PdfOptimizer.optimize(input, output, REWRITE);
        assertTrue(result.warnings().stream().noneMatch(w -> w.contains("page tree")), result.warnings().toString());
        try (PDDocument document = Loader.loadPDF(output.toFile())) {
            assertEquals(1, document.getNumberOfPages());
            assertTrue(new PDFTextStripper().getText(document).contains("MarkerText"));
        }
    }

    @Test
    void widgetUnreachableFromAcroFormFieldsIsListed() throws Exception {
        RawPdf raw = RawPdf.page("/Font<<" + RawPdf.helvetica("F1") + ">>", CONTENT);
        raw.set(1, "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[]>>>>");
        raw.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Annots[5 0 R]"
                + "/Resources<</Font<<" + RawPdf.helvetica("F1") + ">>>>/Contents 4 0 R>>");
        raw.add("<</Type/Annot/Subtype/Widget/Rect[10 10 100 30]/FT/Tx/T(field1)/V(x)/Parent 6 0 R/P 3 0 R>>");
        raw.add("<</FT/Tx/T(field1)/V(x)/Kids[5 0 R]>>");
        Path input = raw.write(dir, "widget-fields");
        Path output = dir.resolve("widget-fields-fixed.pdf");
        PdfOptimizer.optimize(input, output, REWRITE);
        try (PDDocument document = Loader.loadPDF(output.toFile())) {
            COSDictionary form = (COSDictionary) document.getDocumentCatalog().getCOSObject()
                    .getDictionaryObject(COSName.ACRO_FORM);
            COSArray fields = (COSArray) form.getDictionaryObject(COSName.FIELDS);
            assertEquals(1, fields.size());
            COSDictionary field = (COSDictionary) fields.getObject(0);
            assertEquals("field1", field.getString(COSName.getPDFName("T")));
        }
    }

    @Test
    void flateStreamWithBadAdlerIsReencoded() throws Exception {
        Deflater deflater = new Deflater();
        deflater.setInput(CONTENT.getBytes(StandardCharsets.ISO_8859_1));
        deflater.finish();
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        byte[] buffer = new byte[256];
        while (!deflater.finished()) {
            compressed.write(buffer, 0, deflater.deflate(buffer));
        }
        deflater.end();
        byte[] bad = compressed.toByteArray();
        // Corrupt only the Adler-32 trailer; the deflate payload stays complete.
        bad[bad.length - 1] ^= (byte) 0xFF;
        bad[bad.length - 2] ^= (byte) 0xFF;
        bad[bad.length - 3] ^= (byte) 0xFF;
        bad[bad.length - 4] ^= (byte) 0xFF;
        RawPdf raw = RawPdf.page("/Font<<" + RawPdf.helvetica("F1") + ">>", "");
        raw.set(4, new String(RawPdf.stream("/Filter/FlateDecode", bad), StandardCharsets.ISO_8859_1));
        Path input = raw.write(dir, "bad-adler");
        Path output = dir.resolve("bad-adler-fixed.pdf");
        PdfOptimizer.optimize(input, output, REWRITE);
        try (PDDocument document = Loader.loadPDF(output.toFile())) {
            assertEquals(1, document.getNumberOfPages());
            assertTrue(new PDFTextStripper().getText(document).contains("MarkerText"));
            Object contentsItem = document.getPage(0).getCOSObject().getItem(COSName.CONTENTS);
            COSStream stream = contentsItem instanceof org.apache.pdfbox.cos.COSObject ref
                    ? (COSStream) ref.getObject() : (COSStream) contentsItem;
            byte[] rawBytes;
            try (var in = stream.createRawInputStream()) {
                rawBytes = in.readAllBytes();
            }
            if (stream.containsKey(COSName.FILTER)) {
                Inflater inflater = new Inflater();
                try {
                    inflater.setInput(rawBytes);
                    byte[] decoded = new byte[4096];
                    int decodedLength = inflater.inflate(decoded);
                    assertTrue(new String(decoded, 0, decodedLength, StandardCharsets.ISO_8859_1)
                            .contains("MarkerText"));
                    assertTrue(inflater.finished());
                } catch (java.util.zip.DataFormatException e) {
                    throw new AssertionError("output stream does not strict-inflate", e);
                } finally {
                    inflater.end();
                }
            } else {
                assertTrue(new String(rawBytes, StandardCharsets.ISO_8859_1).contains("MarkerText"));
            }
        }
    }
}
