package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationFileAttachment;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.Warnings;

/**
 * A page FileAttachment annotation carries its file through /FS -> /EF. Converting to DOCX or EPUB must surface that
 * file as a package part; a sink with no place for it must name it as left out. See
 * {@code synth/fileannots/README.txt}.
 */
class FileAttachmentAnnotTest {

    private static final byte[] PAYLOAD = "FD527 attachment payload\nsecond line\n".getBytes(StandardCharsets.UTF_8);

    @Test
    void synthDocxCarriesTheAttachmentAsAnEmbeddingPart() throws Exception {
        byte[] converted;
        try (Warnings.Sink sink = Warnings.open()) {
            try (PDDocument doc = synthInput()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                PdfToDocx.convert(doc, out, PdfToDocx.Options.defaults());
                converted = out.toByteArray();
            }
            assertFalse(sink.messages().toString().contains("notes.txt"), sink.messages().toString());
        }
        assertArrayEquals(PAYLOAD, part(converted, "word/embeddings/notes.txt"));
        String types = new String(part(converted, "[Content_Types].xml"), StandardCharsets.UTF_8);
        assertTrue(types.contains("/word/embeddings/notes.txt"), types);
        assertTrue(types.contains("text/plain"), types);
        String rels = new String(part(converted, "word/_rels/document.xml.rels"), StandardCharsets.UTF_8);
        assertTrue(rels.contains("embeddings/notes.txt"), rels);
        assertTrue(rels.contains("oleObject"), rels);
        String body = new String(part(converted, "word/document.xml"), StandardCharsets.UTF_8);
        assertTrue(body.contains("File attachment demo"), body);
    }

    @Test
    void synthFixtureDocxCarriesTheSameAttachment() throws Exception {
        byte[] fixture = resource("/synth/fileannots/output.docx");
        assertArrayEquals(PAYLOAD, part(fixture, "word/embeddings/notes.txt"));
    }

    @Test
    void synthEpubCarriesTheAttachmentAsAManifestPart() throws Exception {
        byte[] converted;
        try (Warnings.Sink sink = Warnings.open()) {
            try (PDDocument doc = synthInput()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                PdfToEpub.convert(doc, out, PdfToDocx.Options.defaults());
                converted = out.toByteArray();
            }
            assertFalse(sink.messages().toString().contains("notes.txt"), sink.messages().toString());
        }
        assertArrayEquals(PAYLOAD, part(converted, "OEBPS/attachments/notes.txt"));
        String opf = new String(part(converted, "OEBPS/content.opf"), StandardCharsets.UTF_8);
        assertTrue(opf.contains("attachments/notes.txt"), opf);
        assertTrue(opf.contains("text/plain"), opf);
    }

    @Test
    void htmlNamesTheAttachmentAsLeftOutInsteadOfDroppingItSilently() throws Exception {
        try (Warnings.Sink sink = Warnings.open()) {
            try (PDDocument doc = build("notes.txt", PAYLOAD, true)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                PdfToHtml.convert(doc, out, PdfToDocx.Options.defaults());
            }
            assertTrue(sink.partial(), sink.messages().toString());
            assertTrue(sink.messages().stream().anyMatch(m -> m.contains("File attachment 'notes.txt'")),
                    sink.messages().toString());
        }
    }

    @Test
    void attachmentWithoutAnEmbeddedFileIsNamedAsLeftOut() throws Exception {
        try (Warnings.Sink sink = Warnings.open()) {
            try (PDDocument doc = build("ghost.txt", null, false)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                PdfToDocx.convert(doc, out, PdfToDocx.Options.defaults());
                assertEquals(null, partOrNull(out.toByteArray(), "word/embeddings/ghost.txt"));
            }
            assertTrue(sink.messages().stream().anyMatch(m -> m.contains("ghost.txt")
                    && m.contains("carries no embedded file")), sink.messages().toString());
        }
    }

    @Test
    void attachmentNamesCannotEscapeThePackage() throws Exception {
        try (PDDocument doc = build("../../evil.txt", PAYLOAD, true)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToDocx.convert(doc, out, PdfToDocx.Options.defaults());
            assertArrayEquals(PAYLOAD, part(out.toByteArray(), "word/embeddings/evil.txt"));
            assertEquals(null, partOrNull(out.toByteArray(), "word/embeddings/../../evil.txt"));
        }
    }

    private static PDDocument synthInput() throws IOException {
        return Loader.loadPDF(resource("/synth/fileannots/input.pdf"));
    }

    private static byte[] resource(String path) throws IOException {
        try (InputStream in = FileAttachmentAnnotTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path);
            return in.readAllBytes();
        }
    }

    private static byte[] part(byte[] zipped, String name) throws IOException {
        byte[] found = partOrNull(zipped, name);
        assertNotNull(found, name);
        return found;
    }

    private static byte[] partOrNull(byte[] zipped, String name) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipped))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                if (e.getName().equals(name)) {
                    return zip.readAllBytes();
                }
            }
        }
        return null;
    }

    private static PDDocument build(String fileName, byte[] payload, boolean withEmbeddedFile) throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(PDRectangle.LETTER);
        PDResources res = new PDResources();
        res.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        page.setResources(res);
        doc.addPage(page);
        PDStream content = new PDStream(doc);
        try (OutputStream o = content.createOutputStream()) {
            o.write("BT /F1 18 Tf 72 720 Td (File attachment demo) Tj ET BT /F1 12 Tf 72 690 Td (See attached notes.) Tj ET"
                    .getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(content);

        PDComplexFileSpecification fs = new PDComplexFileSpecification();
        fs.setFile(fileName);
        if (withEmbeddedFile) {
            PDEmbeddedFile ef = new PDEmbeddedFile(doc, new ByteArrayInputStream(payload));
            ef.getCOSObject().setItem(COSName.SUBTYPE, COSName.getPDFName("text/plain"));
            fs.setEmbeddedFile(ef);
            fs.setEmbeddedFileUnicode(ef);
        }
        fs.getCOSObject().setItem(COSName.UF, new org.apache.pdfbox.cos.COSString(fileName));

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
