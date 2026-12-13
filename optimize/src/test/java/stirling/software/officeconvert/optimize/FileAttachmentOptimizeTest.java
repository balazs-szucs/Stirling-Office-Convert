package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationFileAttachment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileAttachmentOptimizeTest {

    private static final byte[] PAYLOAD = "FD527 attachment payload\nsecond line\n".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path dir;

    @Test
    void optimizeKeepsFileAttachmentAnnotationAndItsEmbeddedFile() throws Exception {
        Path in = dir.resolve("in.pdf");
        try (PDDocument doc = build()) {
            doc.save(in.toFile());
        }
        Path out = dir.resolve("out.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults());
        assertTrue(result.rewritten(), result.warnings().toString());

        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(1, doc.getNumberOfPages());
            List<org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation> annots =
                    doc.getPage(0).getAnnotations();
            assertEquals(1, annots.size());
            var annot = annots.get(0);
            assertTrue(annot instanceof PDAnnotationFileAttachment, annot.getClass().toString());
            var spec = ((PDAnnotationFileAttachment) annot).getFile();
            assertNotNull(spec);
            assertTrue(spec instanceof PDComplexFileSpecification);
            var complex = (PDComplexFileSpecification) spec;
            assertEquals("notes.txt", complex.getFile());
            assertNotNull(complex.getEmbeddedFileUnicode());
            assertArrayEquals(PAYLOAD, complex.getEmbeddedFileUnicode().toByteArray());
            assertNotNull(complex.getEmbeddedFile());
            assertArrayEquals(PAYLOAD, complex.getEmbeddedFile().toByteArray());
            // The annotation still points at its file through /FS -> /EF at the COS level.
            COSDictionary a = annot.getCOSObject();
            assertEquals("FileAttachment", a.getCOSName(COSName.SUBTYPE).getName());
            assertTrue(a.getDictionaryObject(COSName.FS) instanceof COSDictionary);
            COSDictionary fs = (COSDictionary) a.getDictionaryObject(COSName.FS);
            assertNotNull(fs);
            assertTrue(fs.getDictionaryObject(COSName.EF) instanceof COSDictionary);
            COSDictionary ef = (COSDictionary) fs.getDictionaryObject(COSName.EF);
            assertNotNull(ef);
            assertNotNull(ef.getDictionaryObject(COSName.F));
            assertEquals("text/plain", ((org.apache.pdfbox.cos.COSStream) ef.getDictionaryObject(COSName.UF))
                    .getCOSName(COSName.SUBTYPE).getName());
        }
    }

    private static PDDocument build() throws Exception {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(PDRectangle.LETTER);
        PDResources res = new PDResources();
        res.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        page.setResources(res);
        doc.addPage(page);
        PDStream content = new PDStream(doc);
        try (OutputStream o = content.createOutputStream()) {
            o.write("BT /F1 18 Tf 72 720 Td (File attachment demo) Tj ET".getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(content);

        PDEmbeddedFile ef = new PDEmbeddedFile(doc, new ByteArrayInputStream(PAYLOAD));
        ef.getCOSObject().setItem(COSName.SUBTYPE, COSName.getPDFName("text/plain"));
        PDComplexFileSpecification fs = new PDComplexFileSpecification();
        fs.setFile("notes.txt");
        fs.setEmbeddedFile(ef);
        fs.setEmbeddedFileUnicode(ef);
        fs.getCOSObject().setItem(COSName.UF, new org.apache.pdfbox.cos.COSString("notes.txt"));

        PDAnnotationFileAttachment annot = new PDAnnotationFileAttachment();
        annot.setRectangle(new PDRectangle(72, 640, 100, 30));
        annot.setFile(fs);
        annot.setAttachmentName(PDAnnotationFileAttachment.ATTACHMENT_NAME_PAPERCLIP);
        annot.setContents("Attached notes");
        COSArray annots = new COSArray();
        annots.add(annot);
        page.getCOSObject().setItem(COSName.ANNOTS, annots);
        return doc;
    }
}
