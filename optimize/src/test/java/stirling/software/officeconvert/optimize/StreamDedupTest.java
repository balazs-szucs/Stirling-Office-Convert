package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StreamDedupTest {

    @TempDir
    Path dir;

    private static final PdfOptimizer.Options REWRITE = PdfOptimizer.Options.defaults().alwaysRewrite(true);

    private static Path synth(String name) throws Exception {
        URL url = StreamDedupTest.class.getResource("/synth/stream-dedup/" + name);
        assertTrue(url != null, "missing synth resource " + name);
        return Path.of(url.toURI());
    }

    /** Stream objects that are neither object streams nor the cross-reference stream. */
    private static int contentStreams(Path pdf) throws Exception {
        int n = 0;
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            for (COSObject o : d.getDocument().getXrefTable().keySet().stream()
                    .map(k -> d.getDocument().getObjectFromPool(k)).toList()) {
                if (o.getObject() instanceof COSStream s
                        && !COSName.OBJ_STM.equals(s.getCOSName(COSName.TYPE))
                        && !COSName.XREF.equals(s.getCOSName(COSName.TYPE))) {
                    n++;
                }
            }
        }
        return n;
    }

    private static List<Long> contentsNumbers(Path pdf) throws Exception {
        List<Long> numbers = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            for (int p = 0; p < d.getNumberOfPages(); p++) {
                Object c = d.getPage(p).getCOSObject().getItem(COSName.CONTENTS);
                if (c instanceof COSObject o) {
                    numbers.add(o.getKey().getNumber());
                } else if (c instanceof COSArray a) {
                    for (int i = 0; i < a.size(); i++) {
                        numbers.add(((COSObject) a.get(i)).getKey().getNumber());
                    }
                } else {
                    numbers.add(-1L);
                }
            }
        }
        return numbers;
    }

    private static byte[] deflate(byte[] data, int level) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (DeflaterOutputStream z = new DeflaterOutputStream(b, new Deflater(level))) {
            z.write(data);
        }
        return b.toByteArray();
    }

    @Test
    void duplicateContentStreamsBecomeOneSharedStream() throws Exception {
        Path input = synth("input.pdf");
        try (PDDocument d = Loader.loadPDF(input.toFile())) {
            assertEquals(4, d.getNumberOfPages());
            List<Long> inNumbers = contentsNumbers(input);
            assertEquals(4, inNumbers.stream().distinct().count(), "synth has separate content objects: " + inNumbers);
        }
        Path out = dir.resolve("out.pdf");
        PdfOptimizer.Result r = PdfOptimizer.optimize(input, out, REWRITE);
        assertTrue(r.rewritten());
        Pages.assertSameRendering(input, out);
        List<Long> numbers = contentsNumbers(out);
        assertEquals(numbers.get(0), numbers.get(1), "pages 1 and 2 share: " + numbers);
        assertEquals(numbers.get(0), numbers.get(2), "pages 1 and 3 share: " + numbers);
        assertNotEquals(numbers.get(0), numbers.get(3), "the different page keeps its own stream: " + numbers);
        assertEquals(2, contentStreams(out), "one shared stream plus the distinct page's stream");
        assertTrue(Files.size(out) < Files.size(input) / 2,
                Files.size(out) + " should be under half of " + Files.size(input));
        // The checked-in expected output renders the same and is deduped the same way
        Path expected = synth("output.pdf");
        Pages.assertSameRendering(input, expected);
        List<Long> expectedNumbers = contentsNumbers(expected);
        assertEquals(expectedNumbers.get(0), expectedNumbers.get(1));
        assertEquals(expectedNumbers.get(0), expectedNumbers.get(2));
        assertNotEquals(expectedNumbers.get(0), expectedNumbers.get(3));
        assertEquals(2, contentStreams(expected));
    }

    @Test
    void sameDecodedBytesUnderDifferentFiltersAreShared() throws Exception {
        String body = "0 0 1 rg 10 10 50 50 re f\nBT /F1 12 Tf 20 100 Td (Mixed filters) Tj ET\n".repeat(30);
        byte[] raw = body.getBytes(StandardCharsets.ISO_8859_1);
        RawPdf r = new RawPdf();
        r.add("<</Type/Catalog/Pages 2 0 R>>");
        r.add("<</Type/Pages/Kids[3 0 R 4 0 R 5 0 R]/Count 3>>");
        for (int p = 0; p < 3; p++) {
            r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Resources<</Font<</F1<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>>>>>/Contents "
                    + (6 + p) + " 0 R>>");
        }
        r.add(RawPdf.stream("", raw));
        r.add(RawPdf.stream("/Filter/FlateDecode", deflate(raw, 9)));
        r.add(RawPdf.stream("/Filter/FlateDecode", deflate(raw, 1)));
        Path in = r.write(dir, "mixed");
        Path out = dir.resolve("out.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        List<Long> numbers = contentsNumbers(out);
        assertEquals(numbers.get(0), numbers.get(1), numbers.toString());
        assertEquals(numbers.get(0), numbers.get(2), numbers.toString());
        Pages.assertSameRendering(in, out);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSStream shared = (COSStream) ((COSObject) d.getPage(0).getCOSObject().getItem(COSName.CONTENTS))
                    .getObject();
            byte[] decoded;
            try (InputStream s = shared.createInputStream()) {
                decoded = s.readAllBytes();
            }
            assertTrue(decoded.length > 0);
            // Length is recomputed for the shared encoded form
            byte[] encoded;
            try (InputStream s = shared.createRawInputStream()) {
                encoded = s.readAllBytes();
            }
            assertEquals(shared.getLength(), encoded.length);
        }
    }

    @Test
    void incompatibleDictionariesAreNotShared() throws Exception {
        String body = "0 0 1 rg 10 10 50 50 re f\n".repeat(50);
        RawPdf r = new RawPdf();
        r.add("<</Type/Catalog/Pages 2 0 R>>");
        r.add("<</Type/Pages/Kids[3 0 R 4 0 R]/Count 2>>");
        r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Contents 5 0 R>>");
        r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Contents 6 0 R>>");
        r.add(RawPdf.stream("", body));
        r.add(RawPdf.stream("/Custom 123", body));
        Path in = r.write(dir, "incompatible");
        Path out = dir.resolve("out.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        List<Long> numbers = contentsNumbers(out);
        assertNotEquals(numbers.get(0), numbers.get(1), "extra dict entry keeps streams apart: " + numbers);
        Pages.assertSameRendering(in, out);
    }

    @Test
    void secondContentsArrayElementIsNotSharedWithTheFirst() throws Exception {
        String body = "0 Tc 0 Tw 100 Tz 0 TL 0 Tr 0 Ts 0 g 0 G " + "0 0 1 rg 10 10 50 50 re f\n".repeat(50);
        RawPdf r = RawPdf.page("/Font<</F1<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>>>", "");
        r.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Resources<</Font<</F1<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>>>>>/Contents[4 0 R 5 0 R]>>");
        r.set(4, RawPdf.stream("", body));
        r.add(RawPdf.stream("", body));
        Path in = r.write(dir, "array");
        Path out = dir.resolve("out.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        List<Long> numbers = contentsNumbers(out);
        assertEquals(2, numbers.size());
        assertNotEquals(numbers.get(0), numbers.get(1),
                "page-start rewriting differs from a later contents element: " + numbers);
        Pages.assertSameRendering(in, out);
    }

    @Test
    void differentContentIsNotShared() throws Exception {
        RawPdf r = new RawPdf();
        r.add("<</Type/Catalog/Pages 2 0 R>>");
        r.add("<</Type/Pages/Kids[3 0 R 4 0 R]/Count 2>>");
        r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Contents 5 0 R>>");
        r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Contents 6 0 R>>");
        r.add(RawPdf.stream("", "0 0 1 rg 10 10 50 50 re f"));
        r.add(RawPdf.stream("", "1 0 0 rg 10 10 50 50 re f"));
        Path in = r.write(dir, "different");
        Path out = dir.resolve("out.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        List<Long> numbers = contentsNumbers(out);
        assertNotEquals(numbers.get(0), numbers.get(1));
        Pages.assertSameRendering(in, out);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            for (int p = 0; p < 2; p++) {
                COSBase c = d.getPage(p).getCOSObject().getItem(COSName.CONTENTS);
                COSStream s = (COSStream) ((COSObject) c).getObject();
                byte[] decoded;
                try (InputStream inStream = s.createInputStream()) {
                    decoded = inStream.readAllBytes();
                }
                assertArrayEquals(p == 0
                        ? "0 0 1 rg 10 10 50 50 re f".getBytes(StandardCharsets.ISO_8859_1)
                        : "1 0 0 rg 10 10 50 50 re f".getBytes(StandardCharsets.ISO_8859_1), decoded);
            }
        }
    }
}
