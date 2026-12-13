package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObjectKey;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// The synth trio in src/test/resources/synth/objstm-thresholds (see its README.txt):
// 30 pages x 10 annots whose /Contents is one shared indirect string object.
// 334 objects are packed. Under the pre policy (256 objects per stream, scalars
// always substituted inline) that meant two object streams and one copy of the
// 2000-byte string inside every annot body; now there is one object stream and the
// string is a packed member referenced 300 times.
class ObjStmThresholdsTest {

    @TempDir
    Path dir;

    private Path resource(String name) throws Exception {
        Path target = dir.resolve(name);
        try (InputStream in = getClass().getResourceAsStream("/synth/objstm-thresholds/" + name)) {
            assertNotNull(in, "missing test resource " + name);
            Files.copy(in, target);
        }
        return target;
    }

    private record ObjStm(int objects, long decodedBytes) {}

    private static List<ObjStm> objectStreams(PDDocument doc) throws Exception {
        List<ObjStm> streams = new ArrayList<>();
        for (Map.Entry<COSObjectKey, Long> e : doc.getDocument().getXrefTable().entrySet()) {
            if (!(doc.getDocument().getObjectFromPool(e.getKey()).getObject() instanceof COSStream s)) {
                continue;
            }
            if (!COSName.OBJ_STM.equals(s.getDictionaryObject(COSName.TYPE))) {
                continue;
            }
            long decoded;
            try (InputStream raw = s.createRawInputStream();
                    InflaterInputStream inflated = new InflaterInputStream(raw, new Inflater());
                    ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                inflated.transferTo(buffer);
                decoded = buffer.size();
            }
            streams.add(new ObjStm(s.getInt(COSName.N), decoded));
        }
        return streams;
    }

    @Test
    void packedGroupingAndSharedScalarStaySmall() throws Exception {
        Path in = resource("input.pdf");
        Path expected = resource("output.pdf");
        Path out = dir.resolve("optimized.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().alwaysRewrite(true));

        // 4692 bytes when recorded (output.pdf); allow slack for zlib differences
        assertTrue(Files.size(out) <= Files.size(expected) + 64,
                "optimized size " + Files.size(out) + " exceeds recorded output.pdf " + Files.size(expected));
        assertTrue(Files.size(out) * 5 < Files.size(in), "output should be far below the input");

        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(30, doc.getNumberOfPages());
            List<ObjStm> streams = objectStreams(doc);
            assertEquals(1, streams.size(), "334 packed objects belong in one object stream, not a 256-object "
                    + "stream plus a tiny tail stream: " + streams);
            ObjStm stream = streams.get(0);
            assertTrue(stream.objects() >= 300, "expected the packed set in one stream: " + stream);
            assertTrue(stream.decodedBytes() <= Rewrite.MAX_OBJECT_STREAM_BYTES + stream.objects() * 16L,
                    "object stream exceeds the raw-size cap: " + stream);

            String shared = null;
            int annots = 0;
            for (PDPage page : doc.getPages()) {
                for (PDAnnotation annotation : page.getAnnotations()) {
                    annots++;
                    String contents = annotation.getCOSObject().getString(COSName.CONTENTS);
                    assertNotNull(contents);
                    if (shared == null) {
                        shared = contents;
                    }
                    assertEquals(shared, contents, "every annot keeps the one shared string object");
                }
            }
            assertEquals(300, annots);
            assertEquals(2000, shared.length());
        }
    }
}
