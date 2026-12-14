package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.zip.Deflater;
import java.util.zip.InflaterInputStream;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.filter.Filter;
import org.apache.pdfbox.filter.FilterFactory;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.BrotliBudget;

class FilterAliasTest {

    @TempDir
    Path dir;

    private static final PdfOptimizer.Options REWRITE = PdfOptimizer.Options.defaults().alwaysRewrite(true);

    private static final String CONTENT = "BT /F1 12 Tf 72 720 Td (Filter alias fixture) Tj ET\n".repeat(24);

    private Path resource(String name) throws Exception {
        Path copy = dir.resolve(name);
        try (InputStream in = getClass().getResourceAsStream("/synth/filter-alias/" + name)) {
            assertNotNull(in, name);
            Files.copy(in, copy);
        }
        return copy;
    }

    private static COSStream contents(PDDocument doc) {
        return (COSStream) doc.getPage(0).getCOSObject().getDictionaryObject(COSName.CONTENTS);
    }

    private static Recoder.Plan plan(byte[] raw, String filter) throws Exception {
        return plan(raw, COSName.getPDFName(filter), null, -1);
    }

    private static Recoder.Plan plan(byte[] raw, COSName filter, COSDictionary parms, int height)
            throws Exception {
        try (COSStream s = new COSStream()) {
            s.setItem(COSName.FILTER, filter);
            if (parms != null) {
                s.setItem(COSName.DECODE_PARMS, parms);
            }
            if (height > 0) {
                s.setInt(COSName.WIDTH, 8);
                s.setInt(COSName.HEIGHT, height);
                s.setInt(COSName.BITS_PER_COMPONENT, 1);
                s.setItem(COSName.COLORSPACE, COSName.getPDFName("DeviceGray"));
            }
            try (OutputStream out = s.createRawOutputStream()) {
                out.write(raw);
            }
            Recoder.Job job = Recoder.prepare(s, Recoder.Kind.OTHER, null, BrotliBudget.create());
            return Recoder.plan(job, PdfOptimizer.Effort.DEFAULT);
        }
    }

    private static List<COSName> writtenFilters(Recoder.Plan p) {
        List<COSName> names = new ArrayList<>();
        Object written = p.replace().get(COSName.FILTER);
        if (written instanceof COSArray a) {
            for (int i = 0; i < a.size(); i++) {
                names.add((COSName) a.get(i));
            }
        } else if (written instanceof COSName n) {
            names.add(n);
        }
        return names;
    }

    @Test
    void misspelledFlateFixtureIsCanonicalizedAndDecodable() throws Exception {
        Path in = resource("input.pdf");
        try (PDDocument d = Loader.loadPDF(in.toFile())) {
            assertEquals(COSName.getPDFName("Flatedecode"), contents(d).getFilters());
        }
        Path out = dir.resolve("out.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        try (PDDocument d = Loader.loadPDF(out.toFile());
                InputStream decoded = contents(d).createInputStream()) {
            assertEquals(COSName.FLATE_DECODE, contents(d).getFilters());
            assertArrayEquals(CONTENT.getBytes(StandardCharsets.ISO_8859_1), decoded.readAllBytes());
        }
        String text = new String(Files.readAllBytes(out), StandardCharsets.ISO_8859_1);
        assertFalse(text.contains("/Flatedecode"), "the misspelled filter name is still written");
    }

    @Test
    void referenceOutputFixtureIsCanonicalAndDecodable() throws Exception {
        Path reference = resource("output.pdf");
        try (PDDocument d = Loader.loadPDF(reference.toFile());
                InputStream decoded = contents(d).createInputStream()) {
            assertEquals(COSName.FLATE_DECODE, contents(d).getFilters());
            assertArrayEquals(CONTENT.getBytes(StandardCharsets.ISO_8859_1), decoded.readAllBytes());
        }
    }

    @Test
    void misspelledFlateWithGarbageDataIsRefusedWithoutOutput() throws Exception {
        RawPdf r = RawPdf.page("", "");
        r.objects.set(3, RawPdf.stream("/Filter/Flatedecode",
                "this is not zlib data at all, just text".getBytes(StandardCharsets.ISO_8859_1)));
        Path in = r.write(dir, "alias-garbage");
        Path out = dir.resolve("alias-garbage-out.pdf");
        PdfOptimizer.InvalidFilter refused = assertThrows(PdfOptimizer.InvalidFilter.class,
                () -> PdfOptimizer.optimize(in, out, REWRITE));
        assertEquals("Flatedecode", refused.filter());
        assertEquals("FlateDecode", refused.canonicalFilter());
        assertTrue(refused.getMessage().contains("/Flatedecode"), refused.getMessage());
        assertFalse(Files.exists(out), "no output may be written for a refused optimize");
    }

    @Test
    void unknownFilterIsStillCopiedVerbatim() throws Exception {
        RawPdf r = RawPdf.page("", "0 0 1 rg 10 10 50 50 re f");
        r.set(1, "<</Type/Catalog/Pages 2 0 R/Payload 5 0 R>>");
        byte[] payload = "not encoded by any known filter".getBytes(StandardCharsets.ISO_8859_1);
        r.add(RawPdf.stream("/Filter/FooDecode", payload));
        Path in = r.write(dir, "unknown-filter");
        Path out = dir.resolve("unknown-filter-out.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSStream kept = (COSStream) d.getDocumentCatalog().getCOSObject()
                    .getDictionaryObject(COSName.getPDFName("Payload"));
            assertEquals(COSName.getPDFName("FooDecode"), kept.getFilters());
            try (InputStream raw = kept.createRawInputStream()) {
                assertArrayEquals(payload, raw.readAllBytes());
            }
        }
    }

    @Test
    void aMisspelledFlateStreamKeptAsStoredGetsTheCanonicalName() throws Exception {
        byte[] content = ("BT /F1 12 Tf (kept) Tj ET\n".repeat(200)).getBytes(StandardCharsets.ISO_8859_1);
        byte[] raw = Deflate.best(content, PdfOptimizer.Effort.DEFAULT);
        Recoder.Plan p = plan(raw, "Flatedecode");
        assertArrayEquals(raw, p.data());
        assertFalse(p.recoded());
        assertEquals(COSName.FLATE_DECODE, p.replace().get(COSName.FILTER));
    }

    @Test
    void aMisspelledFlateStreamDecodesUnderTheCanonicalName() throws Exception {
        byte[] content = ("BT /F1 12 Tf (decoded) Tj ET\n".repeat(200)).getBytes(StandardCharsets.ISO_8859_1);
        byte[] raw = Deflate.zlib(content, 1, Deflater.DEFAULT_STRATEGY);
        Recoder.Plan p = plan(raw, "flatedecode");
        assertEquals(COSName.FLATE_DECODE, p.replace().get(COSName.FILTER));
        try (InputStream in = new InflaterInputStream(new ByteArrayInputStream(p.data()))) {
            assertArrayEquals(content, in.readAllBytes());
        }
    }

    @Test
    void aMisspelledFlateStreamWithGarbageDataIsRefused() {
        byte[] raw = "not zlib data".getBytes(StandardCharsets.ISO_8859_1);
        PdfOptimizer.InvalidFilter refused = assertThrows(PdfOptimizer.InvalidFilter.class,
                () -> plan(raw, "Flatedecode"));
        assertEquals("Flatedecode", refused.filter());
        assertEquals("FlateDecode", refused.canonicalFilter());
    }

    @Test
    void anUnknownFilterStreamIsKeptVerbatimByTheRecoder() throws Exception {
        byte[] raw = "hello unknown".getBytes(StandardCharsets.ISO_8859_1);
        Recoder.Plan p = plan(raw, "FooDecode");
        assertArrayEquals(raw, p.data());
        assertFalse(p.replace().containsKey(COSName.FILTER));
    }

    @Test
    void aMisspelledDctStreamWithJpegDataGetsTheCanonicalName() throws Exception {
        BufferedImage image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, "jpg", jpeg));
        byte[] raw = jpeg.toByteArray();
        Recoder.Plan p = plan(raw, "dctdecode");
        Object written = p.replace().get(COSName.FILTER);
        if (written instanceof COSArray filters) {
            // Kept streams are corrected in place; a stream worth recompressing keeps its
            // DCT stage behind the new Flate pass, still under the canonical name.
            assertEquals(COSName.FLATE_DECODE, filters.get(0));
            assertEquals(COSName.DCT_DECODE, filters.get(1));
            try (InputStream in = new InflaterInputStream(new ByteArrayInputStream(p.data()))) {
                assertArrayEquals(raw, in.readAllBytes());
            }
        } else {
            assertEquals(COSName.DCT_DECODE, written);
            assertArrayEquals(raw, p.data());
        }
    }

    @Test
    void aMisspelledDctStreamWithGarbageDataIsRefused() {
        byte[] raw = "garbage not jpeg".getBytes(StandardCharsets.ISO_8859_1);
        PdfOptimizer.InvalidFilter refused = assertThrows(PdfOptimizer.InvalidFilter.class, () -> plan(raw, "dctdecode"));
        assertEquals("dctdecode", refused.filter());
        assertEquals("DCTDecode", refused.canonicalFilter());
    }

    @Test
    void caseVariantsOfKnownFiltersMapToTheCanonicalName() {
        assertEquals(COSName.FLATE_DECODE, Filters.alias(COSName.getPDFName("Flatedecode")));
        assertEquals(COSName.FLATE_DECODE, Filters.alias(COSName.getPDFName("flatedecode")));
        assertEquals(COSName.FLATE_DECODE, Filters.alias(COSName.getPDFName("FLATEDECODE")));
        assertEquals(COSName.LZW_DECODE, Filters.alias(COSName.getPDFName("lzwdecode")));
        assertEquals(COSName.ASCII85_DECODE, Filters.alias(COSName.getPDFName("ASCII85DECODE")));
        assertEquals(COSName.RUN_LENGTH_DECODE, Filters.alias(COSName.getPDFName("runlengthdecode")));
        assertEquals(COSName.ASCII_HEX_DECODE, Filters.alias(COSName.getPDFName("ASCIIHexdecode")));
        assertEquals(COSName.DCT_DECODE, Filters.alias(COSName.getPDFName("dctdecode")));
        assertEquals(COSName.JPX_DECODE, Filters.alias(COSName.getPDFName("JpxDecode")));
        assertEquals(COSName.CCITTFAX_DECODE, Filters.alias(COSName.getPDFName("ccittfaxdecode")));
        assertEquals(COSName.JBIG2_DECODE, Filters.alias(COSName.getPDFName("jbig2decode")));
        assertEquals(COSName.FLATE_DECODE, Filters.alias(COSName.getPDFName("fl")));
        assertNull(Filters.alias(COSName.FLATE_DECODE));
        assertNull(Filters.alias(COSName.FLATE_DECODE_ABBREVIATION));
        assertNull(Filters.alias(COSName.getPDFName("FooDecode")));
    }

    @Test
    void caseVariantsOfGeneralizedFiltersDecode() throws Exception {
        byte[] data = new byte[20_000];
        Random r = new Random(3);
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (r.nextInt(6) + 'a');
        }
        COSName[] canonical = {COSName.FLATE_DECODE, COSName.LZW_DECODE, COSName.ASCII85_DECODE,
                COSName.ASCII_HEX_DECODE, COSName.RUN_LENGTH_DECODE};
        String[] variants = {"Flatedecode", "lzwdecode", "ascii85decode", "asciihexdecode", "runlengthdecode"};
        for (int i = 0; i < canonical.length; i++) {
            Filter filter = FilterFactory.INSTANCE.getFilter(canonical[i]);
            ByteArrayOutputStream encoded = new ByteArrayOutputStream();
            filter.encode(new ByteArrayInputStream(data), encoded, new COSDictionary(), 0);
            COSName variant = COSName.getPDFName(variants[i]);
            assertTrue(Filters.generalized(variant), variants[i]);
            assertArrayEquals(data, Filters.decode(variant, null, encoded.toByteArray(), 1 << 20,
                    BrotliBudget.create()), variants[i]);
        }
    }

    @Test
    void aMisspelledCcittStreamWithFaxDataGetsTheCanonicalName() throws Exception {
        byte[] pixels = new byte[8];
        java.util.Arrays.fill(pixels, (byte) 0xAA);
        COSDictionary parms = new COSDictionary();
        parms.setInt(COSName.COLUMNS, 8);
        parms.setInt(COSName.ROWS, 8);
        parms.setInt(COSName.K, -1);
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        FilterFactory.INSTANCE.getFilter(COSName.CCITTFAX_DECODE)
                .encode(new ByteArrayInputStream(pixels), encoded, parms, 0);
        Recoder.Plan p = plan(encoded.toByteArray(), COSName.getPDFName("ccittfaxdecode"), parms, 8);
        List<COSName> written = writtenFilters(p);
        assertFalse(written.isEmpty());
        assertEquals(COSName.CCITTFAX_DECODE, written.getLast());
    }

    @Test
    void aMisspelledJpxStreamWithACodestreamGetsTheCanonicalName() throws Exception {
        byte[] raw = {(byte) 0xFF, 0x4F, (byte) 0xFF, 0x51, 0, 0x2C, 0, 0, 0, 0, 0, 8, 0, 8, 0, 1, 1, 1};
        Recoder.Plan p = plan(raw, "jpxdecode");
        assertEquals(List.of(COSName.JPX_DECODE), writtenFilters(p));
        assertArrayEquals(raw, p.data());
    }

    @Test
    void aMisspelledJpxStreamWithGarbageDataIsRefused() {
        byte[] raw = "garbage not jpeg2000".getBytes(StandardCharsets.ISO_8859_1);
        PdfOptimizer.InvalidFilter refused = assertThrows(PdfOptimizer.InvalidFilter.class,
                () -> plan(raw, "jpxdecode"));
        assertEquals("jpxdecode", refused.filter());
        assertEquals("JPXDecode", refused.canonicalFilter());
    }

    @Test
    void aMisspelledJbig2StreamWithASegmentHeaderGetsTheCanonicalName() throws Exception {
        byte[] raw = new byte[30];
        raw[4] = 48;
        raw[6] = 1;
        raw[10] = 19;
        Recoder.Plan p = plan(raw, "jbig2decode");
        assertEquals(List.of(COSName.JBIG2_DECODE), writtenFilters(p));
        assertArrayEquals(raw, p.data());
    }

    @Test
    void aMisspelledJbig2StreamWithGarbageDataIsRefused() {
        byte[] raw = "garbage not jbig2 data".getBytes(StandardCharsets.ISO_8859_1);
        PdfOptimizer.InvalidFilter refused = assertThrows(PdfOptimizer.InvalidFilter.class,
                () -> plan(raw, "jbig2decode"));
        assertEquals("jbig2decode", refused.filter());
        assertEquals("JBIG2Decode", refused.canonicalFilter());
    }

    @Test
    void canonicalChainsStayCanonical() throws Exception {
        byte[] content = ("BT /F1 12 Tf (plain) Tj ET\n".repeat(200)).getBytes(StandardCharsets.ISO_8859_1);
        byte[] raw = Deflate.best(content, PdfOptimizer.Effort.DEFAULT);
        Recoder.Plan p = plan(raw, "FlateDecode");
        assertArrayEquals(raw, p.data());
        assertFalse(p.recoded());
        // Already canonical: the stored name is left alone, so no replacement is written.
        assertFalse(p.replace().containsKey(COSName.FILTER));
    }
}
