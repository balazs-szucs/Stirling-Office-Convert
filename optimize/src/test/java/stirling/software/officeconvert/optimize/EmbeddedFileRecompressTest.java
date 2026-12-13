package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EmbeddedFileRecompressTest {

    private record Attachment(byte[] payload, COSName filter, long length, int declaredSize, byte[] checkSum) {}

    @TempDir
    Path dir;

    @Test
    void storedEmbeddedFileIsRecompressedToFlateAndStaysByteIdentical() throws Exception {
        Path in = copyResource("input.pdf");
        Attachment stored = attachment(in);
        assertEquals(100_000, stored.payload().length);
        assertNull(stored.filter(), "input EF stream must start stored uncompressed");
        assertEquals(stored.payload().length, stored.length());
        assertArrayEquals(MessageDigest.getInstance("MD5").digest(stored.payload()), stored.checkSum());

        Path out = dir.resolve("output.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out);
        assertTrue(result.rewritten());
        assertEquals(Files.size(out), result.outputBytes());
        assertTrue(result.outputBytes() < result.inputBytes() / 10,
                "output " + result.outputBytes() + " should be far smaller than input " + result.inputBytes());

        Attachment recompressed = attachment(out);
        assertEquals(COSName.FLATE_DECODE, recompressed.filter());
        assertTrue(recompressed.length() < recompressed.payload().length / 10L,
                "EF stream /Length " + recompressed.length() + " should collapse from "
                        + recompressed.payload().length);
        assertArrayEquals(stored.payload(), recompressed.payload(),
                "decoded attachment must be byte-identical");
        assertEquals(stored.payload().length, recompressed.declaredSize());
        assertArrayEquals(stored.checkSum(), recompressed.checkSum());
    }

    @Test
    void storedGoldenOutputCarriesTheSameFlateEncodedAttachment() throws Exception {
        Attachment input = attachment(copyResource("input.pdf"));
        Attachment golden = attachment(copyResource("output.pdf"));
        assertEquals(COSName.FLATE_DECODE, golden.filter());
        assertArrayEquals(input.payload(), golden.payload());
        assertEquals(input.checkSum().length, golden.checkSum().length);
        assertArrayEquals(input.checkSum(), golden.checkSum());
    }

    private Path copyResource(String name) throws Exception {
        Path target = dir.resolve(name);
        try (InputStream in = getClass().getResourceAsStream("/synth/ef-recompress/" + name)) {
            assertNotNull(in, "missing synth resource " + name);
            Files.copy(in, target);
        }
        return target;
    }

    private static Attachment attachment(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
            COSDictionary names = dict(catalog, COSName.NAMES);
            assertNotNull(names, "catalog has no /Names");
            COSDictionary embeddedFiles = dict(names, COSName.EMBEDDED_FILES);
            assertNotNull(embeddedFiles, "no /EmbeddedFiles name tree");
            COSArray entries = embeddedFiles.getDictionaryObject(COSName.NAMES) instanceof COSBase b
                    ? array(b) : null;
            assertNotNull(entries, "EmbeddedFiles name tree has no /Names");
            COSDictionary spec = dict(entries.get(1));
            assertNotNull(spec, "EmbeddedFiles first value is not a filespec");
            COSDictionary ef = dict(spec, COSName.EF);
            assertNotNull(ef, "filespec has no /EF");
            COSStream stream = stream(ef, COSName.UF);
            if (stream == null) {
                stream = stream(ef, COSName.F);
            }
            assertNotNull(stream, "filespec /EF has no embedded stream");
            assertNotNull(stream.getCOSName(COSName.TYPE), "EF stream has no /Type");
            assertEquals("EmbeddedFile", stream.getCOSName(COSName.TYPE).getName());
            COSDictionary params = dict(stream, COSName.getPDFName("Params"));
            assertNotNull(params, "EF stream has no /Params");
            COSBase sum = params.getItem(COSName.getPDFName("CheckSum"));
            assertTrue(sum instanceof COSString, "/Params/CheckSum is not a string");
            byte[] payload;
            try (InputStream data = stream.createInputStream()) {
                payload = data.readAllBytes();
            }
            COSBase filter = stream.getDictionaryObject(COSName.FILTER);
            return new Attachment(payload, filter instanceof COSName n ? n : null, stream.getLength(),
                    params.getInt(COSName.SIZE, -1), ((COSString) sum).getBytes());
        }
    }

    private static COSDictionary dict(COSBase base) {
        base = base instanceof org.apache.pdfbox.cos.COSObject o ? o.getObject() : base;
        return base instanceof COSDictionary d ? d : null;
    }

    private static COSDictionary dict(COSDictionary owner, COSName key) {
        return dict(owner.getDictionaryObject(key));
    }

    private static COSArray array(COSBase base) {
        base = base instanceof org.apache.pdfbox.cos.COSObject o ? o.getObject() : base;
        return base instanceof COSArray a ? a : null;
    }

    private static COSStream stream(COSDictionary owner, COSName key) {
        COSBase base = owner.getDictionaryObject(key);
        base = base instanceof org.apache.pdfbox.cos.COSObject o ? o.getObject() : base;
        return base instanceof COSStream s ? s : null;
    }
}
