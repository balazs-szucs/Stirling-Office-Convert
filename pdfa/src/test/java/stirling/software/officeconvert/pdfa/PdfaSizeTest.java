package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A large lossless image written without a predictor dominates a PDF/A conversion (99.6%
 * of the synth file, passed through byte for byte). The conversion now recodes such images with a
 * PNG predictor plus deflate, which is lossless. The XMP metadata stream is left uncompressed at
 * every level. The synth trio in {@code synth/pdfa-size} is {@code input.pdf}, its conversion
 * {@code pdfa.pdf} and {@code README.txt}; regenerate it with {@code -Dfd240.regen=true}.
 */
final class PdfaSizeTest {

    static final int W = 1200;

    static final int H = 900;

    @TempDir
    Path tmp;

    @Test
    void largeLosslessImageIsRecompressedLosslesslyAndStaysCompliant() throws Exception {
        Path in = resource("input.pdf");
        Path out = tmp.resolve("pdfa2b.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertEquals(PdfALevel.A2B, r.achievedLevel(), r.toString());

        long inSize = Files.size(in);
        long outSize = Files.size(out);
        assertTrue(outSize < inSize / 4,
                "expected the predicted recode to at least quarter the file: in=" + inSize + " out=" + outSize);

        List<COSStream> before = images(in);
        List<COSStream> after = images(out);
        assertEquals(1, before.size());
        assertEquals(1, after.size());
        assertArrayEquals(pixels(before.get(0)), pixels(after.get(0)), "image pixels must be unchanged");
        COSDictionary parms = dict(after.get(0).getDictionaryObject(COSName.DECODE_PARMS));
        assertNotNull(parms, "the recoded image should carry PNG predictor parameters");
        int predictor = parms.getInt(COSName.getPDFName("Predictor"), 1);
        assertTrue(predictor >= 10 && predictor <= 15, "unexpected predictor " + predictor);
        assertEquals(COSName.FLATE_DECODE, after.get(0).getDictionaryObject(COSName.FILTER));

        assertTrue(Converted.text(out).contains("PDF/A size probe"), "text must survive");

        COSStream meta = metadata(out);
        assertNull(meta.getDictionaryObject(COSName.FILTER),
                "metadata stays uncompressed at level 2 as well");

        Map<String, Integer> failed = new TreeMap<>();
        assertTrue(Conformance.compliant(out, PdfALevel.A2B, failed), "veraPDF failed: " + failed);
    }

    @Test
    void pdfa1RecodesImageButLeavesMetadataUncompressed() throws Exception {
        Path in = resource("input.pdf");
        Path out = tmp.resolve("pdfa1b.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        assertEquals(PdfALevel.A1B, r.achievedLevel(), r.toString());
        assertTrue(Files.size(out) < Files.size(in) / 4, "size=" + Files.size(out));
        assertArrayEquals(pixels(images(in).get(0)), pixels(images(out).get(0)));
        assertNull(metadata(out).getDictionaryObject(COSName.FILTER),
                "PDF/A-1 metadata stays uncompressed");
        Map<String, Integer> failed = new TreeMap<>();
        assertTrue(Conformance.compliant(out, PdfALevel.A1B, failed), "veraPDF failed: " + failed);
    }

    @Test
    void trioPdfaPdfIsCompliantSmallAndLossless() throws Exception {
        Path in = resource("input.pdf");
        Path trio = resource("pdfa.pdf");
        assertTrue(Files.size(trio) < Files.size(in) / 4,
                "trio pdfa.pdf stale or too big: " + Files.size(trio) + " vs input " + Files.size(in));
        assertArrayEquals(pixels(images(in).get(0)), pixels(images(trio).get(0)));
        Map<String, Integer> failed = new TreeMap<>();
        assertTrue(Conformance.compliant(trio, PdfALevel.A2B, failed), "veraPDF failed: " + failed);
    }

    @Test
    void smallLosslessImageKeepsItsPixels() throws Exception {
        Path in = tmp.resolve("small.pdf");
        byte[] expected;
        try (PDDocument d = new PDDocument()) {
            PDPage page = new PDPage();
            d.addPage(page);
            PDImageXObject img = LosslessFactory.createFromImage(d, Samples.picture(false));
            expected = pixels(img.getCOSObject());
            PDResources res = new PDResources();
            res.put(COSName.getPDFName("Im1"), img);
            page.setResources(res);
            try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 780);
                cs.showText("small image");
                cs.endText();
                cs.drawImage(img, 50, 500, 240, 160);
            }
            try (OutputStream o = Files.newOutputStream(in)) {
                d.save(o);
            }
        }
        Path out = tmp.resolve("small-pdfa.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertEquals(1, images(out).size());
        assertArrayEquals(expected, pixels(images(out).get(0)));
        Map<String, Integer> failed = new TreeMap<>();
        assertTrue(Conformance.compliant(out, PdfALevel.A2B, failed), "veraPDF failed: " + failed);
    }

    @Test
    void regenerateTrio() throws Exception {
        if (!Boolean.getBoolean("fd240.regen") && !"1".equals(System.getenv("FD240_REGEN"))) {
            return;
        }
        Path dir = Path.of("src/test/resources/synth/pdfa-size");
        Files.createDirectories(dir);
        Path in = buildInput(dir.resolve("input.pdf"));
        PdfToPdfA.convert(in, dir.resolve("pdfa.pdf"), PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
    }

    // ---- synth input: one text page, one large naive FlateDecode RGB image, custom-topic XMP ----

    static byte[] rgbPixels() {
        byte[] px = new byte[W * H * 3];
        int i = 0;
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                px[i++] = (byte) ((x * 255 / W + (int) (40 * Math.sin(y * 0.02)) + ((x ^ y) & 7)) & 0xFF);
                px[i++] = (byte) ((y * 255 / H + (int) (40 * Math.cos(x * 0.015)) + ((x + y) & 3)) & 0xFF);
                px[i++] = (byte) (((x + y) * 255 / (W + H) + (int) (30 * Math.sin((x + y) * 0.01))) & 0xFF);
            }
        }
        return px;
    }

    static byte[] flate(byte[] data) throws Exception {
        Deflater d = new Deflater(Deflater.DEFAULT_COMPRESSION);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (DeflaterOutputStream z = new DeflaterOutputStream(b, d, 1 << 16)) {
            z.write(data);
        } finally {
            d.end();
        }
        return b.toByteArray();
    }

    static Path buildInput(Path in) throws Exception {
        if (in.getParent() != null) {
            Files.createDirectories(in.getParent());
        }
        try (PDDocument d = new PDDocument()) {
            PDPage page = new PDPage();
            d.addPage(page);
            PDResources res = new PDResources();
            res.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            byte[] enc = flate(rgbPixels());
            PDImageXObject img = new PDImageXObject(d, new ByteArrayInputStream(enc), COSName.FLATE_DECODE, W, H, 8,
                    PDDeviceRGB.INSTANCE);
            res.put(COSName.getPDFName("Im1"), img);
            page.setResources(res);
            try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 14);
                cs.newLineAtOffset(50, 780);
                cs.showText("PDF/A size probe FD240");
                cs.newLineAtOffset(0, -20);
                cs.showText("A large lossless photograph-like image follows.");
                cs.endText();
            }
            try (PDPageContentStream cs = new PDPageContentStream(d, page, PDPageContentStream.AppendMode.APPEND,
                    true)) {
                cs.drawImage(img, 50, 100, 500, 375);
            }

            Calendar fixed = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            fixed.clear();
            fixed.set(2026, Calendar.JANUARY, 1, 0, 0, 0);
            d.getDocumentInformation().setTitle("FD240 size probe");
            d.getDocumentInformation().setAuthor("FD240");
            d.getDocumentInformation().setCreationDate(fixed);
            d.getDocumentInformation().setModificationDate(fixed);

            StringBuilder pad = new StringBuilder();
            for (int i = 0; i < 200; i++) {
                pad.append("repeated-padding-text-for-carryover ");
            }
            String xmp = "<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>"
                    + "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">"
                    + "<rdf:Description rdf:about=\"\" xmlns:my=\"http://example.com/my/\" my:blob=\"" + pad + "\"/>"
                    + "<rdf:Description rdf:about=\"\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title><rdf:Alt><rdf:li xml:lang=\"x-default\">FD240 size probe</rdf:li></rdf:Alt></dc:title></rdf:Description>"
                    + "</rdf:RDF></x:xmpmeta><?xpacket end=\"w\"?>";
            COSStream m = d.getDocument().createCOSStream();
            m.setItem(COSName.TYPE, COSName.METADATA);
            m.setItem(COSName.SUBTYPE, COSName.getPDFName("XML"));
            try (OutputStream o = m.createOutputStream()) {
                o.write(xmp.getBytes(StandardCharsets.UTF_8));
            }
            d.getDocumentCatalog().getCOSObject().setItem(COSName.METADATA, m);
            try (OutputStream o = Files.newOutputStream(in)) {
                d.save(o);
            }
        }
        return in;
    }

    // ---- helpers ----

    private Path resource(String name) throws Exception {
        Path copy = tmp.resolve(name);
        try (var streamIn = getClass().getResourceAsStream("/synth/pdfa-size/" + name)) {
            assertNotNull(streamIn, "missing test resource synth/pdfa-size/" + name);
            Files.copy(streamIn, copy);
        }
        return copy;
    }

    private static List<COSStream> images(Path pdf) throws Exception {
        List<COSStream> out = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            CosWalk.walk(d, b -> {
                if (b instanceof COSStream s && COSName.IMAGE.equals(s.getCOSName(COSName.SUBTYPE))) {
                    out.add(s);
                }
            });
            // detach decoded copies: the document closes with this scope
            List<COSStream> detached = new ArrayList<>();
            for (COSStream s : out) {
                COSStream copy = new COSStream();
                copy.setItem(COSName.WIDTH, s.getDictionaryObject(COSName.WIDTH));
                copy.setItem(COSName.HEIGHT, s.getDictionaryObject(COSName.HEIGHT));
                copy.setItem(COSName.BITS_PER_COMPONENT, s.getDictionaryObject(COSName.BITS_PER_COMPONENT));
                if (s.getDictionaryObject(COSName.COLORSPACE) != null) {
                    copy.setItem(COSName.COLORSPACE, s.getDictionaryObject(COSName.COLORSPACE));
                }
                if (s.getDictionaryObject(COSName.FILTER) != null) {
                    copy.setItem(COSName.FILTER, s.getDictionaryObject(COSName.FILTER));
                }
                if (s.getDictionaryObject(COSName.DECODE_PARMS) != null) {
                    copy.setItem(COSName.DECODE_PARMS, s.getDictionaryObject(COSName.DECODE_PARMS));
                }
                byte[] raw = null;
                try (var rawIn = s.createRawInputStream()) {
                    raw = rawIn.readAllBytes();
                }
                try (OutputStream o = copy.createRawOutputStream()) {
                    o.write(raw);
                }
                detached.add(copy);
            }
            return detached;
        }
    }

    private static byte[] pixels(COSStream s) throws Exception {
        return Decoded.bytes(s, 64L << 20, "image");
    }

    private static COSStream metadata(Path pdf) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            COSStream m = (COSStream) d.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.METADATA);
            assertNotNull(m);
            COSStream copy = new COSStream();
            if (m.getDictionaryObject(COSName.FILTER) != null) {
                copy.setItem(COSName.FILTER, m.getDictionaryObject(COSName.FILTER));
            }
            byte[] raw;
            try (var rawIn = m.createRawInputStream()) {
                raw = rawIn.readAllBytes();
            }
            try (OutputStream o = copy.createRawOutputStream()) {
                o.write(raw);
            }
            copy.setItem(COSName.TYPE, COSName.METADATA);
            return copy;
        }
    }

    private static COSDictionary dict(Object o) {
        return o instanceof COSDictionary d ? d : null;
    }
}
