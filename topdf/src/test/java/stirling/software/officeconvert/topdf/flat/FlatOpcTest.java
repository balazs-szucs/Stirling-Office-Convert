package stirling.software.officeconvert.topdf.flat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Random;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.io.OfficeZip;
import stirling.software.officeconvert.topdf.testing.Allocation;
import stirling.software.officeconvert.topdf.testing.Fixtures;

class FlatOpcTest {

    @TempDir
    Path dir;

    private static String flat(byte[] zip, String contentType) throws IOException {
        StringBuilder b = new StringBuilder("<?xml version=\"1.0\" standalone=\"yes\"?><?mso-application"
                + " progid=\"Word.Document\"?><pkg:package xmlns:pkg=\"http://schemas.microsoft.com/office/2006/xmlPackage\">");
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null;) {
                byte[] data = in.readAllBytes();
                String name = "/" + e.getName();
                if (name.equals("/[Content_Types].xml")) {
                    continue;
                }
                String type = name.endsWith(".rels") ? "application/vnd.openxmlformats-package.relationships+xml"
                        : name.equals("/word/document.xml") ? contentType : "application/xml";
                b.append("<pkg:part pkg:name=\"").append(name).append("\" pkg:contentType=\"").append(type).append("\">");
                if (name.endsWith(".xml") || name.endsWith(".rels")) {
                    String xml = new String(data, StandardCharsets.UTF_8).replaceFirst("^<\\?xml[^>]*\\?>", "");
                    b.append("<pkg:xmlData>").append(xml).append("</pkg:xmlData>");
                } else {
                    b.append("<pkg:binaryData>").append(Base64.getEncoder().encodeToString(data))
                            .append("</pkg:binaryData>");
                }
                b.append("</pkg:part>");
            }
        }
        return b.append("</pkg:package>").toString();
    }

    @Test
    void aWordXmlDocumentIsUnpackedAndConverted() throws IOException {
        String xml = flat(Fixtures.docx("Flat package text"),
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml");
        Path in = Files.writeString(dir.resolve("report.xml"), xml);
        Path pdf = dir.resolve("report.pdf");
        OfficeToPdf.convert(in, pdf);
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            String t = new PDFTextStripper().getText(d);
            assertTrue(t.contains("Flat package text"), t);
        }
    }

    private static String deflatedZeros(int megabytes) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (DeflaterOutputStream out = new DeflaterOutputStream(raw, new Deflater(Deflater.BEST_COMPRESSION, true))) {
            byte[] chunk = new byte[1 << 20];
            for (int i = 0; i < megabytes; i++) {
                out.write(chunk);
            }
        }
        return Base64.getEncoder().encodeToString(raw.toByteArray());
    }

    @Test
    void compressedPartsShareOneInflateBudget() throws IOException {
        String zeros = deflatedZeros(5);
        StringBuilder b = new StringBuilder("<?xml version=\"1.0\"?><pkg:package"
                + " xmlns:pkg=\"http://schemas.microsoft.com/office/2006/xmlPackage\">");
        for (int i = 0; i < 8; i++) {
            b.append("<pkg:part pkg:name=\"/word/media/zeros").append(i).append(".bin\" pkg:compression=")
                    .append("\"DeflateCompression\"><pkg:binaryData>").append(zeros).append("</pkg:binaryData></pkg:part>");
        }
        Path in = Files.writeString(dir.resolve("bomb.xml"), b.append("</pkg:package>"));
        Allocation.Measured m = Allocation.measure(() -> FlatOpc.unpack(in, OutputStream.nullOutputStream(),
                16L << 20));
        assertInstanceOf(OfficeZip.Oversized.class, m.failure());
        assertTrue(m.bytes() < 8L << 20, "allocated " + m.megabytes() + " MB");
    }

    @Test
    void uncompressedJpegPartsAreStoredNotReflated() throws IOException {
        byte[] jpeg = new byte[1 << 14];
        new Random(11).nextBytes(jpeg);
        jpeg[0] = (byte) 0xff;
        jpeg[1] = (byte) 0xd8;
        String b64 = Base64.getEncoder().encodeToString(jpeg);
        String xml = "<?xml version=\"1.0\"?><pkg:package"
                + " xmlns:pkg=\"http://schemas.microsoft.com/office/2006/xmlPackage\">"
                + "<pkg:part pkg:name=\"/word/media/image1.jpeg\" pkg:contentType=\"image/jpeg\">"
                + "<pkg:binaryData>" + b64 + "</pkg:binaryData></pkg:part>"
                + "<pkg:part pkg:name=\"/word/document.xml\" pkg:contentType=\"application/xml\">"
                + "<pkg:xmlData><w:document xmlns:w=\"urn:x\"/></pkg:xmlData></pkg:part></pkg:package>";
        Path in = Files.writeString(dir.resolve("pic.xml"), xml);
        Path zipped = dir.resolve("pic.zip");
        try (OutputStream out = Files.newOutputStream(zipped)) {
            FlatOpc.unpack(in, out);
        }
        try (ZipFile zip = new ZipFile(zipped.toFile())) {
            ZipEntry image = zip.getEntry("word/media/image1.jpeg");
            assertEquals(ZipEntry.STORED, image.getMethod());
            try (var stream = zip.getInputStream(image)) {
                assertArrayEquals(jpeg, stream.readAllBytes());
            }
            assertEquals(ZipEntry.DEFLATED, zip.getEntry("word/document.xml").getMethod());
        }
    }
}
