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
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;

/** Embedded files (EF) built in code: F/UF forms, lying params, AF relationships, annot-only and AF-only sources. */
class EmbeddedFilesTest {

    private static final String TEXT = "Quarterly revenue grew";

    private static PDType0Font font(PDDocument doc) throws IOException {
        byte[] ttf;
        try (InputStream in = PDDocument.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            ttf = in.readAllBytes();
        }
        return PDType0Font.load(doc, new ByteArrayInputStream(ttf), false);
    }

    private static COSStream ef(PDDocument doc, byte[] data, Integer declaredSize, String paramsName)
            throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        stream.setName(COSName.TYPE, "EmbeddedFile");
        try (OutputStream out = stream.createOutputStream(COSName.FLATE_DECODE)) {
            out.write(data);
        }
        if (declaredSize != null || paramsName != null) {
            COSDictionary params = new COSDictionary();
            if (declaredSize != null) {
                params.setInt(COSName.SIZE, declaredSize);
            }
            if (paramsName != null) {
                params.setString(COSName.NAME, paramsName);
            }
            stream.setItem(COSName.PARAMS, params);
        }
        return stream;
    }

    private static COSDictionary filespec(PDDocument doc, String f, String uf, COSStream efF, COSStream efUF,
            String relationship) {
        COSDictionary spec = new COSDictionary();
        spec.setName(COSName.TYPE, "Filespec");
        if (f != null) {
            spec.setString(COSName.F, f);
        }
        if (uf != null) {
            spec.setString(COSName.UF, uf);
        }
        if (relationship != null) {
            spec.setName(COSName.AF_RELATIONSHIP, relationship);
        }
        COSDictionary embedded = new COSDictionary();
        if (efF != null) {
            embedded.setItem(COSName.F, efF);
        }
        if (efUF != null) {
            embedded.setItem(COSName.UF, efUF);
        }
        spec.setItem(COSName.EF, embedded);
        return spec;
    }

    private static Map<String, byte[]> parts(byte[] zip) throws IOException {
        Map<String, byte[]> out = new HashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                out.put(e.getName(), in.readAllBytes());
            }
        }
        return out;
    }

    private static String text(Map<String, byte[]> parts, String name) {
        return new String(parts.get(name), StandardCharsets.UTF_8);
    }

    private static byte[] docx(PDDocument doc) throws IOException {
        return docx(doc, true);
    }

    private static byte[] docx(PDDocument doc, boolean carry) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (doc) {
            PdfToDocx.convert(doc, out, PdfToDocx.Options.defaults().withEmbeddedFiles(carry));
        }
        return out.toByteArray();
    }

    private static String convert(PDDocument doc, OfficeConvert.Format format) throws IOException {
        return convert(doc, format, true);
    }

    private static String convert(PDDocument doc, OfficeConvert.Format format, boolean carry) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (doc) {
            OfficeConvert.convert(doc, out, format,
                    OfficeConvert.Settings.defaults().carryEmbeddedFiles(carry));
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    @Test
    void ufWinsOverFAndParamsSizeLieIsIgnored() throws IOException {
        byte[] ufData = "UF-STREAM-CONTENT-UNICODE".getBytes(StandardCharsets.UTF_8);
        Map<String, byte[]> p = parts(docx(portfolioDoc()));
        assertArrayEquals(ufData, p.get("word/embeddings/ünïcode-näme.txt"), p.keySet().toString());
        String docXml = text(p, "word/document.xml");
        assertTrue(docXml.contains("ünïcode-näme.txt"), docXml);
        assertTrue(docXml.contains(ufData.length + " bytes"), docXml);
        assertTrue(docXml.contains("Source"), docXml);
        assertFalse(docXml.contains("9999 bytes"), docXml);
        assertFalse(docXml.contains("params-name.bin"), docXml);
        assertFalse(docXml.contains("DOSNAME"), docXml);
        assertTrue(text(p, "word/_rels/document.xml.rels").contains("oleObject"), text(p, "word/_rels/document.xml.rels"));
        assertTrue(text(p, "[Content_Types].xml").contains("text/plain"), text(p, "[Content_Types].xml"));
    }

    private static PDDocument portfolioDoc() throws IOException {
        PDDocument doc = new PDDocument();
        COSStream uni = ef(doc, "UF-STREAM-CONTENT-UNICODE".getBytes(StandardCharsets.UTF_8), 9999, "params-name.bin");
        COSDictionary unicode = filespec(doc, "DOSNAME.TXT", "ünïcode-näme.txt", uni, uni, "Source");
        COSStream fOnly = ef(doc, "ONLY-F-CONTENT-1234".getBytes(StandardCharsets.UTF_8), null, null);
        COSDictionary fSpec = filespec(doc, "only-f.txt", null,
                fOnly, null, null);
        COSStream pdfMagic = ef(doc, "%PDF-1.4 fake".getBytes(StandardCharsets.UTF_8), null, null);
        COSDictionary binSpec = filespec(doc, "payload.bin", "payload.bin", pdfMagic, pdfMagic, null);
        COSStream broken = null;
        COSDictionary brokenSpec = filespec(doc, "broken.txt", "broken.txt", broken, broken, null);
        COSStream empty = ef(doc, new byte[0], null, null);
        COSDictionary emptySpec = filespec(doc, "empty.txt", "empty.txt", empty, empty, null);
        COSStream annotData = ef(doc, "ANNOT-ONLY-DATA".getBytes(StandardCharsets.UTF_8), null, null);
        COSDictionary annotSpec = filespec(doc, "annot-only.txt", "annot-only.txt", annotData, annotData, null);
        COSStream afData = ef(doc, "AF-ONLY-DATA".getBytes(StandardCharsets.UTF_8), null, null);
        COSDictionary afSpec = filespec(doc, "afonly.dat", "afonly.dat", afData, afData, "Data");

        Map<String, COSDictionary> tree = new java.util.LinkedHashMap<>();
        tree.put("ünïcode-näme.txt", unicode);
        tree.put("only-f.txt", fSpec);
        tree.put("payload.bin", binSpec);
        tree.put("broken.txt", brokenSpec);
        tree.put("empty.txt", emptySpec);
        COSArray af = new COSArray();
        af.add(unicode); // same filespec as the name tree: listed once, with its relationship
        af.add(afSpec);
        COSArray annots = new COSArray();
        annots.add(annotSpec);
        return documentWith(doc, tree, af, annots);
    }

    private static PDDocument documentWith(PDDocument doc, Map<String, COSDictionary> nameTree, COSArray catalogAf,
            COSArray annotSpecs) throws IOException {
        PDPage page = new PDPage(PDRectangle.A4);
        doc.addPage(page);
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            cs.beginText();
            cs.setFont(font(doc), 11);
            cs.newLineAtOffset(72, 700);
            cs.showText(TEXT);
            cs.endText();
        }
        COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
        COSArray names = new COSArray();
        nameTree.forEach((key, spec) -> {
            names.add(new org.apache.pdfbox.cos.COSString(key));
            names.add(spec);
        });
        COSDictionary embeddedFiles = new COSDictionary();
        embeddedFiles.setItem(COSName.NAMES, names);
        COSDictionary namesDict = new COSDictionary();
        namesDict.setItem(COSName.EMBEDDED_FILES, embeddedFiles);
        catalog.setItem(COSName.NAMES, namesDict);
        catalog.setItem(COSName.AF, catalogAf);
        COSArray annots = new COSArray();
        for (int i = 0; i < annotSpecs.size(); i++) {
            COSDictionary annot = new COSDictionary();
            annot.setName(COSName.TYPE, "Annot");
            annot.setName(COSName.SUBTYPE, "FileAttachment");
            annot.setItem(COSName.RECT, new PDRectangle(100, 700, 120, 720).getCOSArray());
            annot.setItem(COSName.FS, annotSpecs.getObject(i));
            annot.setString(COSName.CONTENTS, "annot file");
            annots.add(annot);
        }
        page.getCOSObject().setItem(COSName.ANNOTS, annots);
        return doc;
    }

    @Test
    void portfolioPayloadsTravelIntoDocxHtmlJsonAndText() throws IOException {
        Map<String, byte[]> p = parts(docx(portfolioDoc()));
        assertArrayEquals("ONLY-F-CONTENT-1234".getBytes(StandardCharsets.UTF_8),
                p.get("word/embeddings/only-f.txt"), p.keySet().toString());
        assertArrayEquals("ANNOT-ONLY-DATA".getBytes(StandardCharsets.UTF_8),
                p.get("word/embeddings/annot-only.txt"), p.keySet().toString());
        assertArrayEquals("AF-ONLY-DATA".getBytes(StandardCharsets.UTF_8),
                p.get("word/embeddings/afonly.dat"), p.keySet().toString());
        assertNotNull(p.get("word/embeddings/empty.txt"), p.keySet().toString());
        assertEquals(0, p.get("word/embeddings/empty.txt").length);
        assertFalse(p.containsKey("word/embeddings/broken.txt"), p.keySet().toString());
        String docXml = text(p, "word/document.xml");
        assertTrue(docXml.contains("broken.txt (text/plain, no data)"), docXml);
        assertTrue(docXml.contains("afonly.dat (application/octet-stream, 12 bytes, Data)"), docXml);
        assertEquals(1, docXml.split("ünïcode-näme\\.txt", -1).length - 1, docXml);

        String html = convert(portfolioDoc(), OfficeConvert.Format.HTML);
        assertTrue(html.contains("download=\"annot-only.txt\""), html);
        assertTrue(html.contains("data:application/pdf;base64,"
                + Base64.getEncoder().encodeToString("%PDF-1.4 fake".getBytes(StandardCharsets.UTF_8))), html);
        assertTrue(html.contains("broken.txt (text/plain, no data)"), html);

        String json = convert(portfolioDoc(), OfficeConvert.Format.JSON);
        assertTrue(json.contains("\"name\":\"payload.bin\",\"contentType\":\"application/pdf\""), json);
        assertFalse(json.contains("params-name.bin"), json);
        assertTrue(json.contains(Base64.getEncoder()
                .encodeToString("AF-ONLY-DATA".getBytes(StandardCharsets.UTF_8))), json);
        assertTrue(json.contains("\"relationship\":\"Data\""), json);
        assertTrue(json.contains("\"name\":\"broken.txt\",\"contentType\":\"text/plain\",\"size\":-1"), json);

        String txt = convert(portfolioDoc(), OfficeConvert.Format.TXT);
        assertTrue(txt.contains("Attached files:"), txt);
        assertTrue(txt.contains("only-f.txt (text/plain, 19 bytes)"), txt);
    }

    @Test
    void payloadsStayBehindUnlessCarryingIsOptedIn() throws IOException {
        // Default is opt-in off: files are still listed (name, type, real size), but no bytes travel.
        Map<String, byte[]> p = parts(docx(portfolioDoc(), false));
        assertFalse(p.keySet().stream().anyMatch(k -> k.startsWith("word/embeddings/")), p.keySet().toString());
        assertFalse(text(p, "[Content_Types].xml").contains("embeddings"), text(p, "[Content_Types].xml"));
        String docXml = text(p, "word/document.xml");
        assertTrue(docXml.contains("only-f.txt (text/plain, 19 bytes, not carried)"), docXml);
        assertTrue(docXml.contains("broken.txt (text/plain, no data)"), docXml);

        String html = convert(portfolioDoc(), OfficeConvert.Format.HTML, false);
        assertFalse(html.contains("data:application/pdf;base64,"), html);
        assertFalse(html.contains("download=\"annot-only.txt\""), html);
        assertTrue(html.contains("annot-only.txt"), html);

        String json = convert(portfolioDoc(), OfficeConvert.Format.JSON, false);
        assertTrue(json.contains("\"name\":\"only-f.txt\",\"contentType\":\"text/plain\",\"size\":19"), json);
        assertTrue(json.contains("\"carried\":false"), json);
        assertTrue(json.contains("\"data\":null"), json);
        assertFalse(json.contains(Base64.getEncoder()
                .encodeToString("AF-ONLY-DATA".getBytes(StandardCharsets.UTF_8))), json);

        // The extract-level default (no carry argument) also withholds, keeping the listing size.
        try (PDDocument doc = portfolioDoc()) {
            var files = stirling.software.officeconvert.extract.EmbeddedFiles.of(doc, 0, 0);
            assertTrue(files.stream().allMatch(f -> f.data() == null && !f.carried()), files.toString());
            assertTrue(files.stream().anyMatch(f -> f.name().equals("only-f.txt") && f.size() == 19 && f.withheld()),
                    files.toString());
            assertTrue(files.stream().anyMatch(f -> f.name().equals("broken.txt") && f.missing()),
                    files.toString());
        }
    }

    @Test
    void carriedTotalIsCappedAt64Mb() throws IOException {
        PDDocument doc = new PDDocument();
        byte[] chunk = new byte[22 * 1024 * 1024];
        java.util.Arrays.fill(chunk, (byte) 'x');
        Map<String, COSDictionary> tree = new java.util.LinkedHashMap<>();
        for (String name : new String[] {"one.txt", "two.txt", "three.txt"}) {
            tree.put(name, filespec(doc, name, name, ef(doc, chunk, null, null), null, null));
        }
        try (PDDocument d = documentWith(doc, tree, new COSArray(), new COSArray())) {
            var files = stirling.software.officeconvert.extract.EmbeddedFiles.of(d, 0, 0, true);
            assertEquals(3, files.size(), files.toString());
            assertTrue(files.get(0).carried() && files.get(1).carried(), files.toString());
            assertFalse(files.get(2).carried(), files.toString());
            assertTrue(files.get(2).withheld() && files.get(2).size() == chunk.length, files.toString());
            assertTrue(files.get(2).detail().contains("not carried"), files.get(2).detail());
        }
    }

    @Test
    void noAttachmentsNoSection() throws IOException {
        PDDocument doc = documentWith(new PDDocument(), Map.of(), new COSArray(), new COSArray());
        String txt = convert(doc, OfficeConvert.Format.TXT);
        assertFalse(txt.contains("Attached files:"), txt);
        Map<String, byte[]> p = parts(docx(documentWith(new PDDocument(), Map.of(), new COSArray(), new COSArray())));
        assertFalse(text(p, "word/document.xml").contains("Attached files:"), text(p, "word/document.xml"));
        assertFalse(text(p, "[Content_Types].xml").contains("embeddings"), text(p, "[Content_Types].xml"));
    }
}
