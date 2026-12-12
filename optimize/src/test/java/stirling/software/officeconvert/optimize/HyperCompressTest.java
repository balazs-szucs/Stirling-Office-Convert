package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HyperCompressTest {

    @TempDir
    Path dir;

    // ---- fixtures ----

    private Path textPdf() throws IOException {
        Path in = dir.resolve("text.pdf");
        try (PDDocument doc = new PDDocument()) {
            for (int p = 0; p < 2; p++) {
                PDPage page = new PDPage(PDRectangle.A4);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    cs.newLineAtOffset(72, 720);
                    cs.showText("Hyper compress acceptance text page " + (p + 1));
                    cs.endText();
                }
            }
            doc.getDocumentInformation().setTitle("Hyper fixture");
            doc.save(in.toFile());
        }
        return in;
    }

    private Path imagePdf() throws IOException {
        Path in = dir.resolve("image.pdf");
        BufferedImage image = new BufferedImage(800, 600, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(42);
        for (int y = 0; y < 600; y++) {
            for (int x = 0; x < 800; x++) {
                int rgb = (x * 255 / 800 << 16) | (y * 255 / 600 << 8) | random.nextInt(64);
                image.setRGB(x, y, rgb);
            }
        }
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDImageXObject xobject = PDImageXObject.createFromByteArray(doc, png(image), "scan");
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawImage(xobject, 0, 0, 595, 842);
            }
            doc.save(in.toFile());
        }
        return in;
    }

    private Path fontPdf() throws IOException, Exception {
        Path in = dir.resolve("font.pdf");
        byte[] ttf;
        try (InputStream stream = PDTrueTypeFont.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            ttf = stream.readAllBytes();
        }
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDTrueTypeFont font = PDTrueTypeFont.load(doc, new java.io.ByteArrayInputStream(ttf),
                    org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding.INSTANCE);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 14);
                cs.newLineAtOffset(72, 720);
                cs.showText("Hello subset world");
                cs.endText();
            }
            doc.save(in.toFile());
        }
        return in;
    }

    private Path signedPdf() throws IOException {
        Path in = textPdf();
        Path signed = dir.resolve("signed.pdf");
        try (PDDocument doc = Loader.loadPDF(in.toFile())) {
            COSDictionary sig = new COSDictionary();
            sig.setItem(COSName.TYPE, COSName.SIG);
            sig.setItem(COSName.FILTER, COSName.getPDFName("Adobe.PPKLS"));
            COSArray byteRange = new COSArray();
            byteRange.add(COSInteger.get(0));
            byteRange.add(COSInteger.get(10));
            byteRange.add(COSInteger.get(20));
            byteRange.add(COSInteger.get(30));
            sig.setItem(COSName.getPDFName("ByteRange"), byteRange);
            sig.setItem(COSName.CONTENTS, new COSString("fakesignature"));
            COSDictionary field = new COSDictionary();
            field.setItem(COSName.FT, COSName.SIG);
            field.setItem(COSName.T, new COSString("Signature1"));
            field.setItem(COSName.V, sig);
            COSArray fields = new COSArray();
            fields.add(field);
            PDAcroForm form = new PDAcroForm(doc);
            form.getCOSObject().setItem(COSName.FIELDS, fields);
            doc.getDocumentCatalog().setAcroForm(form);
            COSDictionary perms = new COSDictionary();
            perms.setItem(COSName.getPDFName("DocMDP"), sig);
            doc.getDocumentCatalog().getCOSObject().setItem(COSName.getPDFName("Perms"), perms);
            doc.save(signed.toFile());
        }
        return signed;
    }

    private Path pdfaPdf() throws IOException {
        Path in = textPdf();
        Path out = dir.resolve("pdfa.pdf");
        String xmp = "<?xpacket begin='\uFEFF' id='W5M0MpCehiHzreSzNTczkc9d'?>"
                + "<x:xmpmeta xmlns:x='adobe:ns:meta/'>"
                + "<rdf:RDF xmlns:rdf='http://www.w3.org/1999/02/22-rdf-syntax-ns#'>"
                + "<rdf:Description rdf:about='' xmlns:pdfaid='http://www.aiim.org/pdfa/ns/id/'"
                + " pdfaid:part='2' pdfaid:conformance='B'/></rdf:RDF></x:xmpmeta>"
                + "<?xpacket end='w'?>";
        try (PDDocument doc = Loader.loadPDF(in.toFile())) {
            COSStream metadata = new COSStream();
            metadata.setItem(COSName.TYPE, COSName.METADATA);
            metadata.setItem(COSName.SUBTYPE, COSName.getPDFName("XML"));
            try (OutputStream stream = metadata.createOutputStream(COSName.FLATE_DECODE)) {
                stream.write(xmp.getBytes(StandardCharsets.UTF_8));
            }
            doc.getDocumentCatalog().getCOSObject().setItem(COSName.METADATA, metadata);
            doc.save(out.toFile());
        }
        return out;
    }

    private Path encryptedPdf(String name, String ownerPw, String userPw) throws IOException {
        Path in = dir.resolve(name);
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(72, 720);
                cs.showText("Secret hyper text");
                cs.endText();
            }
            doc.protect(new StandardProtectionPolicy(ownerPw, userPw, new AccessPermission()));
            doc.save(in.toFile());
        }
        return in;
    }

    private Path dupImagePdf() throws IOException {
        Path in = dir.resolve("dup.pdf");
        BufferedImage image = new BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 200; y++) {
            for (int x = 0; x < 200; x++) {
                image.setRGB(x, y, (x << 16) | (y << 8) | 128);
            }
        }
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject xobject = PDImageXObject.createFromByteArray(doc, png(image), "dup");
            for (int p = 0; p < 3; p++) {
                PDPage page = new PDPage(PDRectangle.A4);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.drawImage(xobject, 10, 10, 200, 200);
                }
            }
            doc.save(in.toFile());
        }
        return in;
    }

    private static byte[] png(java.awt.image.BufferedImage image) throws IOException {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", bytes);
        return bytes.toByteArray();
    }

    // ---- helpers ----

    private List<String> tokens(Path pdf, String password) throws IOException {
        PDFTextStripper stripper = new PDFTextStripper();
        try (PDDocument doc = password == null ? Loader.loadPDF(pdf.toFile())
                : Loader.loadPDF(pdf.toFile(), password)) {
            List<String> all = new ArrayList<>();
            for (String token : stripper.getText(doc).split("\\s+")) {
                if (!token.isEmpty()) {
                    all.add(token);
                }
            }
            Collections.sort(all);
            return all;
        }
    }

    private static String sha(Path p) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p)).length + ":"
                + java.util.HexFormat.of().formatHex(
                        MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p)));
    }

    private HyperCompress.Result compress(Path in, Path out, HyperOptions.Preset preset) throws IOException {
        return HyperCompress.compress(in, out, HyperOptions.preset(preset), null, null);
    }

    // ---- G-16 option resolution ----

    @Test
    void g16OptionResolutionClampsAndFallsBack() {
        assertEquals(100, HyperOptions.resolve(HyperOptions.Preset.MEDIUM, Map.of("imageQuality", "500"))
                .imageQuality());
        assertFalse(HyperOptions.resolve(HyperOptions.Preset.MEDIUM, Map.of("subsetFonts", "yes")).subsetFonts());
        assertEquals(80, HyperOptions.resolve(HyperOptions.Preset.MEDIUM, Map.of("imageQuality", "forty"))
                .imageQuality());
        assertEquals(50, HyperOptions.resolve(HyperOptions.Preset.MEDIUM, Map.of("noSuchOption", "1"))
                .imageQuality());
        assertEquals(0, HyperOptions.resolve(HyperOptions.Preset.MEDIUM, Map.of("maxDpi", "-5")).maxDpi());
        assertEquals(8, HyperOptions.resolve(HyperOptions.Preset.MEDIUM, Map.of("contentPrecision", "99"))
                .contentPrecision());
        assertEquals(40, HyperOptions.resolve(HyperOptions.Preset.MEDIUM, Map.of("imageQuality", "40"))
                .imageQuality());
        assertFalse(HyperOptions.resolve(HyperOptions.Preset.MEDIUM, Map.of("reduceColor", "yes")).reduceColor());
        assertEquals(HyperOptions.Annotations.FLATTEN,
                HyperOptions.resolve(HyperOptions.Preset.MEDIUM, Map.of("removeAnnots", "true")).annotations());
        // presets
        assertEquals(80, HyperOptions.preset(HyperOptions.Preset.LOW).imageQuality());
        assertEquals(200, HyperOptions.preset(HyperOptions.Preset.LOW).maxDpi());
        assertEquals(20, HyperOptions.preset(HyperOptions.Preset.HIGH).imageQuality());
        assertTrue(HyperOptions.preset(HyperOptions.Preset.HIGH).removeStandardFonts());
        assertTrue(HyperOptions.preset(HyperOptions.Preset.LOSSLESS).lossless());
        assertEquals(0, HyperOptions.preset(HyperOptions.Preset.LOSSLESS).contentPrecision());
    }

    // ---- G-1 never-bigger ----

    @Test
    void g1NeverBigger() throws Exception {
        List<Path> fixtures = List.of(textPdf(), imagePdf(), signedPdf(), pdfaPdf());
        for (Path in : fixtures) {
            for (HyperOptions.Preset preset : HyperOptions.Preset.values()) {
                Path out = dir.resolve("g1-" + in.getFileName() + "-" + preset + ".pdf");
                HyperCompress.Result result = compress(in, out, preset);
                assertTrue(result.compressedSize() <= result.originalSize(),
                        in + " " + preset + " grew: " + result);
                if (result.originalKept()) {
                    assertEquals(result.originalSize(), result.compressedSize());
                    assertArrayEquals(Files.readAllBytes(in), Files.readAllBytes(out),
                            "equal-size outcome must be the original bytes");
                }
            }
        }
    }

    // ---- G-2 signed untouched ----

    @Test
    void g2SignedUntouched() throws Exception {
        Path in = signedPdf();
        for (HyperOptions.Preset preset : HyperOptions.Preset.values()) {
            Path out = dir.resolve("signed-" + preset + ".pdf");
            HyperCompress.Result result = compress(in, out, preset);
            assertTrue(result.signed(), preset.toString());
            assertFalse(result.signaturesRemoved());
            assertEquals(sha(in), sha(out), "signed input must be byte-identical: " + preset);
        }
        Path out = dir.resolve("signed-target.pdf");
        HyperCompress.Result targeted = HyperCompress.compress(in, out,
                HyperOptions.preset(HyperOptions.Preset.MEDIUM), null, 10L);
        assertEquals(Boolean.FALSE, targeted.metTarget());
        assertTrue(targeted.warnings().stream().anyMatch(w -> w.startsWith(
                "target of 10 bytes not reached: signed documents are returned untouched")), targeted.warnings().toString());
    }

    // ---- G-3 signed removal ----

    @Test
    void g3SignedRemoval() throws Exception {
        Path in = signedPdf();
        Path out = dir.resolve("signed-removed.pdf");
        HyperOptions options = HyperOptions.resolve(HyperOptions.Preset.MEDIUM,
                Map.of("removeSignatures", "true"));
        HyperCompress.Result result = HyperCompress.compress(in, out, options, null, null);
        assertTrue(result.compressedSize() < result.originalSize(), result.toString());
        assertTrue(result.signaturesRemoved(), result.toString());
        assertFalse(result.signed());
        assertTrue(result.warnings().contains("digital signatures removed so the document could be compressed"),
                result.warnings().toString());
    }

    // ---- G-4 PDF/A honesty ----

    @Test
    void g4PdfaWithdrawAndPreserve() throws Exception {
        Path in = pdfaPdf();
        Path withdrawn = dir.resolve("pdfa-withdrawn.pdf");
        HyperCompress.Result result = compress(in, withdrawn, HyperOptions.Preset.MEDIUM);
        assertTrue(result.compressedSize() <= result.originalSize(), result.toString());
        assertFalse(result.pdfaPreserved(), result.toString());
        assertNotNull(result.pdfa());
        assertEquals(2, result.pdfa().part());
        try (PDDocument doc = Loader.loadPDF(withdrawn.toFile())) {
            assertEquals(null, HyperCompress.pdfaClaim(doc), "pdfaid claim must be withdrawn");
        }

        Path preserved = dir.resolve("pdfa-preserved.pdf");
        HyperOptions preserve = HyperOptions.resolve(HyperOptions.Preset.MEDIUM,
                Map.of("preserveConformance", "true"));
        HyperCompress.Result kept = HyperCompress.compress(in, preserved, preserve, null, null);
        assertTrue(kept.pdfaPreserved(), kept.toString());
        try (PDDocument doc = Loader.loadPDF(preserved.toFile())) {
            assertNotNull(HyperCompress.pdfaClaim(doc), "claim must be retained in preserve mode");
        }
        assertEquals(0, Pages.streams(preserved, "ObjStm"), "preserve mode must not add object streams");
        String inHead = head(in);
        String outHead = head(preserved);
        assertEquals(inHead, outHead, "header version kept in preserve mode");
    }

    private static String head(Path p) throws IOException {
        String text = new String(Files.readAllBytes(p), 0, 16, StandardCharsets.ISO_8859_1);
        var m = java.util.regex.Pattern.compile("%PDF-\\d\\.\\d").matcher(text);
        return m.find() ? m.group() : "";
    }

    // ---- G-5 owner-only encryption (Hyper defect regression) ----

    @Test
    void g5OwnerOnlyValid() throws Exception {
        Path in = encryptedPdf("owner.pdf", "ownerpw", "");
        Path out = dir.resolve("owner-out.pdf");
        HyperCompress.Result result = compress(in, out, HyperOptions.Preset.MEDIUM);
        List<String> expected = tokens(in, "");
        assertEquals(expected, tokens(out, ""), "owner-only output must decode and keep text");
        assertTrue(result.encryptionPreserved() || result.encryptionRemoved(), result.toString());
        if (!result.encryptionPreserved()) {
            assertTrue(result.warnings().stream().anyMatch(w -> w.startsWith("encryption removed:")),
                    result.warnings().toString());
        }
        // owner password supplied: valid plaintext
        Path plain = dir.resolve("owner-plain.pdf");
        HyperCompress.Result withPw = HyperCompress.compress(in, plain,
                HyperOptions.preset(HyperOptions.Preset.MEDIUM), "ownerpw", null);
        assertTrue(withPw.encryptionRemoved(), withPw.toString());
        assertEquals(expected, tokens(plain, null));
    }

    // ---- G-6 user password ----

    @Test
    void g6UserPassword() throws Exception {
        Path in = encryptedPdf("user.pdf", "ownerpw", "userpw");
        Path out = dir.resolve("user-out.pdf");
        HyperCompress.HyperException noPw = assertThrows(HyperCompress.HyperException.class,
                () -> HyperCompress.compress(in, out, HyperOptions.preset(HyperOptions.Preset.MEDIUM), null, null));
        assertEquals(HyperCompress.ErrorCode.DECRYPT_FAILED, noPw.code());
        assertEquals("the PDF is encrypted and needs a password", noPw.getMessage());
        assertFalse(Files.exists(out), "no output on decrypt failure");

        HyperCompress.HyperException wrong = assertThrows(HyperCompress.HyperException.class,
                () -> HyperCompress.compress(in, out, HyperOptions.preset(HyperOptions.Preset.MEDIUM), "nope", null));
        assertEquals("decrypt_failed", wrong.getMessage());
        assertFalse(Files.exists(out));

        HyperCompress.Result ok = HyperCompress.compress(in, out,
                HyperOptions.preset(HyperOptions.Preset.MEDIUM), "userpw\nsecond line", null);
        assertTrue(ok.encryptionRemoved(), ok.toString());
        assertEquals(tokens(in, "userpw"), tokens(out, null));

        assertThrows(HyperCompress.HyperException.class,
                () -> HyperCompress.compress(in, out, HyperOptions.preset(HyperOptions.Preset.MEDIUM), "", null));
        assertTrue(HyperCompress.verifyPassword(in, "userpw"));
        assertFalse(HyperCompress.verifyPassword(in, "wrong"));
        assertTrue(HyperCompress.verifyPassword(textPdf(), null));
        assertThrows(HyperCompress.HyperException.class,
                () -> HyperCompress.verifyPassword(dir.resolve("missing.pdf"), null));
    }

    // ---- G-7 target regimes ----

    @Test
    void g7TargetRegimes() throws Exception {
        Path image = imagePdf();
        long target = Files.size(image) / 2;
        Path out = dir.resolve("target-met.pdf");
        HyperCompress.Result met = HyperCompress.compress(image, out,
                HyperOptions.preset(HyperOptions.Preset.MEDIUM), null, target);
        assertEquals(Boolean.TRUE, met.metTarget(), met.toString());
        assertTrue(met.compressedSize() <= target, met.toString());
        assertTrue(met.engineRuns() <= 11, "runs=" + met.engineRuns());

        Path text = textPdf();
        Path textOut = dir.resolve("target-miss.pdf");
        HyperCompress.Result miss = HyperCompress.compress(text, textOut,
                HyperOptions.preset(HyperOptions.Preset.MEDIUM), null, 10L);
        assertEquals(Boolean.FALSE, miss.metTarget(), miss.toString());
        assertTrue(miss.warnings().stream().anyMatch(w -> w.startsWith("target of 10 bytes not reached: ")
                && w.contains("bytes is the smallest this document compresses to at quality 5 and 36 dpi")),
                miss.warnings().toString());
    }

    // ---- G-8 validity gate ----

    @Test
    void g8ValidityGateRejectsSabotage() throws Exception {
        Path in = textPdf();
        Path good = dir.resolve("gate-good.pdf");
        compress(in, good, HyperOptions.Preset.MEDIUM);
        HyperCompress.Facts facts;
        try (PDDocument doc = Loader.loadPDF(in.toFile())) {
            facts = factsOf(doc);
        }
        assertTrue(HyperCompress.validateOrThrow(in, good, null, facts));

        Path truncated = dir.resolve("gate-truncated.pdf");
        byte[] bytes = Files.readAllBytes(good);
        Files.write(truncated, java.util.Arrays.copyOf(bytes, bytes.length / 2));
        assertThrows(IOException.class, () -> HyperCompress.validateOrThrow(in, truncated, null, facts));

        // Still-encrypted bytes labelled plaintext (the Hyper owner-only artefact): identical length edit hides the /Encrypt
        Path encrypted = encryptedPdf("gate-enc.pdf", "ownerpw", "");
        Path sabotaged = dir.resolve("gate-sabotaged.pdf");
        String encText = new String(Files.readAllBytes(encrypted), StandardCharsets.ISO_8859_1);
        assertTrue(encText.contains("/Encrypt"), "fixture must carry an Encrypt entry");
        Files.write(sabotaged, encText.replace("/Encrypt", "/Xncrypt").getBytes(StandardCharsets.ISO_8859_1));
        HyperCompress.Facts encFacts;
        try (PDDocument doc = Loader.loadPDF(encrypted.toFile(), "")) {
            encFacts = factsOf(doc);
        }
        assertThrows(IOException.class, () -> HyperCompress.validateOrThrow(encrypted, sabotaged, null, encFacts));
    }

    private HyperCompress.Facts factsOf(PDDocument doc) throws IOException {
        // Rebuild facts through the same code path compress() uses by round-tripping a no-op validation on a known-good candidate
        return HyperCompress.factsForTest(doc);
    }

    // ---- G-9 font subsetting ----

    @Test
    void g9FontSubsetting() throws Exception {
        Path in = fontPdf();
        long beforeBytes = Files.size(in);
        Path out = dir.resolve("font-out.pdf");
        HyperCompress.Result result = compress(in, out, HyperOptions.Preset.MEDIUM);
        assertTrue(result.compressedSize() < beforeBytes, result.toString());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDFont font = onlyFont(doc);
            String name = font.getName();
            assertNotNull(name);
            assertTrue(name.length() > 7 && name.charAt(6) == '+'
                    && name.substring(0, 6).chars().allMatch(c -> c >= 'A' && c <= 'Z'),
                    "subset tag expected, was " + name);
        }
        assertEquals(tokens(in, null), tokens(out, null));
    }

    private static PDFont onlyFont(PDDocument doc) throws IOException {
        var resources = doc.getPage(0).getResources();
        return resources.getFont(resources.getFontNames().iterator().next());
    }

    // ---- G-10 damaged input ----

    @Test
    void g10DamagedInput() throws Exception {
        Path in = textPdf();
        String text = new String(Files.readAllBytes(in), StandardCharsets.ISO_8859_1);
        String damaged = text.replaceAll("startxref\\s*\\d+", "startxref\n999999999") + "\n%trailing junk";
        Path broken = dir.resolve("damaged.pdf");
        Files.write(broken, damaged.getBytes(StandardCharsets.ISO_8859_1));
        Path out = dir.resolve("damaged-out.pdf");
        HyperCompress.Result result = compress(broken, out, HyperOptions.Preset.MEDIUM);
        assertTrue(result.compressedSize() < Files.size(broken), result.toString());
        assertEquals(tokens(in, null), tokens(out, null));
    }

    // ---- G-11 dedupe ----

    @Test
    void g11DuplicateImagesShareOneObject() throws Exception {
        Path in = dupImagePdf();
        Path out = dir.resolve("dup-out.pdf");
        compress(in, out, HyperOptions.Preset.MEDIUM);
        assertEquals(1, Pages.streams(out, "Image"), "duplicate placements must share one image object");
    }

    // ---- G-12 rasterize guard ----

    @Test
    void g12RasterizeGuard() throws Exception {
        Path in = textPdf();
        Path out = dir.resolve("raster-out.pdf");
        HyperOptions options = HyperOptions.resolve(HyperOptions.Preset.MEDIUM,
                Map.of("rasterizePages", "true"));
        HyperCompress.Result result = HyperCompress.compress(in, out, options, null, null);
        assertTrue(result.warnings().contains("rasterize skipped: document has a text layer"),
                result.warnings().toString());
        assertEquals(tokens(in, null), tokens(out, null));
    }

    // ---- G-13 report ----

    @Test
    void g13Report() throws Exception {
        Path in = imagePdf();
        Path out = dir.resolve("report-out.pdf");
        Path report = dir.resolve("report.json");
        HyperCompress.compress(in, out, HyperOptions.preset(HyperOptions.Preset.MEDIUM), null, null, report);
        String json = Files.readString(report);
        assertTrue(json.contains("\"originalSize\""), json);
        assertTrue(json.contains("\"compressedSize\""), json);
        assertTrue(json.contains("\"fonts\""), json);
        assertTrue(json.contains("\"images\""), json);
        assertTrue(json.contains("\"cleanup\""), json);
        assertTrue(json.contains("\"codec\""), json);
    }

    // ---- G-14 in-place ----

    @Test
    void g14InPlace() throws Exception {
        Path in = Files.copy(textPdf(), dir.resolve("inplace.pdf"));
        List<String> before = tokens(in, null);
        HyperCompress.Result result = compress(in, in, HyperOptions.Preset.MEDIUM);
        assertTrue(result.compressedSize() <= Files.size(in));
        assertEquals(before, tokens(in, null));
    }

    // ---- G-L1 / G-L2 lossless identity ----

    @Test
    void glLosslessSampleIdentity() throws Exception {
        Path in = imagePdf();
        Path out = dir.resolve("lossless-image.pdf");
        HyperCompress.Result result = compress(in, out, HyperOptions.Preset.LOSSLESS);
        assertTrue(result.compressedSize() <= result.originalSize(), result.toString());
        assertArrayEquals(imagePixels(in), imagePixels(out), "lossless decoded samples must be identical");
        Pages.assertSameRendering(in, out);

        Path textIn = textPdf();
        Path textOut = dir.resolve("lossless-text.pdf");
        compress(textIn, textOut, HyperOptions.Preset.LOSSLESS);
        assertEquals(tokens(textIn, null), tokens(textOut, null));
        try (PDDocument a = Loader.loadPDF(textIn.toFile()); PDDocument b = Loader.loadPDF(textOut.toFile())) {
            assertEquals(a.getNumberOfPages(), b.getNumberOfPages());
            for (int i = 0; i < a.getNumberOfPages(); i++) {
                PDRectangle ma = a.getPage(i).getMediaBox();
                PDRectangle mb = b.getPage(i).getMediaBox();
                assertEquals(ma.toString(), mb.toString());
            }
        }
    }

    // ---- review hardening: signed detection, PDF/A claim surface, font unembed guards ----

    private COSDictionary sigDictFixture() {
        COSDictionary sig = new COSDictionary();
        sig.setItem(COSName.TYPE, COSName.SIG);
        sig.setItem(COSName.FILTER, COSName.getPDFName("Adobe.PPKLS"));
        COSArray byteRange = new COSArray();
        byteRange.add(COSInteger.get(0));
        byteRange.add(COSInteger.get(10));
        byteRange.add(COSInteger.get(20));
        byteRange.add(COSInteger.get(30));
        sig.setItem(COSName.getPDFName("ByteRange"), byteRange);
        sig.setItem(COSName.CONTENTS, new COSString("fakesignaturecontents"));
        return sig;
    }

    private static void addXmp(PDDocument doc, String xmp) throws IOException {
        COSStream metadata = new COSStream();
        metadata.setItem(COSName.TYPE, COSName.METADATA);
        metadata.setItem(COSName.SUBTYPE, COSName.getPDFName("XML"));
        try (OutputStream stream = metadata.createOutputStream(COSName.FLATE_DECODE)) {
            stream.write(xmp.getBytes(StandardCharsets.UTF_8));
        }
        doc.getDocumentCatalog().getCOSObject().setItem(COSName.METADATA, metadata);
    }

    private static String plainXmp() {
        return "<?xpacket begin='\uFEFF' id='W5M0MpCehiHzreSzNTczkc9d'?>"
                + "<x:xmpmeta xmlns:x='adobe:ns:meta/'>"
                + "<rdf:RDF xmlns:rdf='http://www.w3.org/1999/02/22-rdf-syntax-ns#'>"
                + "<rdf:Description rdf:about='' xmlns:dc='http://purl.org/dc/elements/1.1/'>"
                + "<dc:title>Probe</dc:title></rdf:Description></rdf:RDF></x:xmpmeta><?xpacket end='w'?>";
    }

    private static String noncanonicalPdfaXmp() {
        return "<?xpacket begin='\uFEFF' id='W5M0MpCehiHzreSzNTczkc9d'?>"
                + "<x:xmpmeta xmlns:x='adobe:ns:meta/'>"
                + "<rdf:RDF xmlns:rdf='http://www.w3.org/1999/02/22-rdf-syntax-ns#'>"
                + "<rdf:Description rdf:about='' xmlns:pdfaid='http://www.aiim.org/pdfa/ns/id/'>"
                + "<pdfaid:part rdf:datatype='http://www.w3.org/2001/XMLSchema#integer'>2</pdfaid:part>"
                + "<pdfaid:conformance>B</pdfaid:conformance></rdf:Description></rdf:RDF></x:xmpmeta>"
                + "<?xpacket end='w'?>";
    }

    /** Sig field whose /FT is inherited from the parent field (legal: FT is inheritable). */
    private Path inheritedSignedPdf() throws IOException {
        Path base = textPdf();
        Path in = dir.resolve("inherited-signed.pdf");
        try (PDDocument doc = Loader.loadPDF(base.toFile())) {
            addXmp(doc, plainXmp());
            COSDictionary leaf = new COSDictionary();
            leaf.setItem(COSName.T, new COSString("Signature1"));
            leaf.setItem(COSName.V, sigDictFixture());
            COSArray kids = new COSArray();
            kids.add(leaf);
            COSDictionary parent = new COSDictionary();
            parent.setItem(COSName.FT, COSName.SIG);
            parent.setItem(COSName.T, new COSString("Parent"));
            parent.setItem(COSName.KIDS, kids);
            COSArray fields = new COSArray();
            fields.add(parent);
            PDAcroForm form = new PDAcroForm(doc);
            form.getCOSObject().setItem(COSName.FIELDS, fields);
            doc.getDocumentCatalog().setAcroForm(form);
            doc.save(in.toFile());
        }
        return in;
    }

    /** Certifying signature referenced only by the AcroForm /DocMDP entry (no signed field). */
    private Path docMdpSignedPdf() throws IOException {
        Path base = textPdf();
        Path in = dir.resolve("docmdp-signed.pdf");
        try (PDDocument doc = Loader.loadPDF(base.toFile())) {
            addXmp(doc, plainXmp());
            COSDictionary text = new COSDictionary();
            text.setItem(COSName.FT, COSName.getPDFName("Tx"));
            text.setItem(COSName.T, new COSString("Field1"));
            text.setItem(COSName.V, new COSString("x"));
            COSArray fields = new COSArray();
            fields.add(text);
            PDAcroForm form = new PDAcroForm(doc);
            form.getCOSObject().setItem(COSName.FIELDS, fields);
            form.getCOSObject().setItem(COSName.getPDFName("DocMDP"), sigDictFixture());
            doc.getDocumentCatalog().setAcroForm(form);
            doc.save(in.toFile());
        }
        return in;
    }

    private byte[] ttfBytes() throws IOException {
        try (InputStream stream = PDTrueTypeFont.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            return stream.readAllBytes();
        }
    }

    /** Helvetica Type1 page font carrying an embedded program; widths all-1000 or true AFM widths. */
    private Path embeddedHelveticaPdf(String name, boolean afmWidths, String xmp) throws Exception {
        Path in = dir.resolve(name);
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 12);
                cs.newLineAtOffset(72, 720);
                cs.showText("Probe embedded font text");
                cs.endText();
            }
            COSDictionary descriptor = new COSDictionary();
            descriptor.setItem(COSName.FONT_NAME, COSName.getPDFName("Helvetica"));
            descriptor.setItem(COSName.FLAGS, COSInteger.get(32));
            COSStream program = new COSStream();
            try (OutputStream stream = program.createOutputStream(COSName.FLATE_DECODE)) {
                stream.write(ttfBytes());
            }
            descriptor.setItem(COSName.FONT_FILE2, program);
            COSDictionary dict = font.getCOSObject();
            dict.setItem(COSName.FONT_DESC, descriptor);
            dict.setItem(COSName.FIRST_CHAR, COSInteger.get(32));
            dict.setItem(COSName.LAST_CHAR, COSInteger.get(126));
            PDType1Font helv = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            COSArray widths = new COSArray();
            for (int code = 32; code <= 126; code++) {
                widths.add(COSInteger.get(afmWidths ? Math.round(helv.getWidthFromFont(code)) : 1000));
            }
            dict.setItem(COSName.WIDTHS, widths);
            if (xmp != null) {
                addXmp(doc, xmp);
            }
            doc.save(in.toFile());
        }
        return in;
    }

    /** Liberation TTF renamed Arial, Helvetica-AFM widths, but a Differences encoding remapping 'A'. */
    private Path aliasedArialDifferencesPdf() throws Exception {
        Path in = dir.resolve("aliased-differences.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDTrueTypeFont font = PDTrueTypeFont.load(doc, new java.io.ByteArrayInputStream(ttfBytes()),
                    org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding.INSTANCE);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 12);
                cs.newLineAtOffset(72, 720);
                cs.showText("Probe aliased font text");
                cs.endText();
            }
            COSDictionary dict = font.getCOSObject();
            dict.setItem(COSName.BASE_FONT, COSName.getPDFName("Arial"));
            PDType1Font helv = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            dict.setItem(COSName.FIRST_CHAR, COSInteger.get(32));
            dict.setItem(COSName.LAST_CHAR, COSInteger.get(126));
            COSArray widths = new COSArray();
            for (int code = 32; code <= 126; code++) {
                widths.add(COSInteger.get(Math.round(helv.getWidthFromFont(code))));
            }
            dict.setItem(COSName.WIDTHS, widths);
            COSDictionary encoding = new COSDictionary();
            encoding.setItem(COSName.TYPE, COSName.getPDFName("Encoding"));
            encoding.setItem(COSName.BASE_ENCODING, COSName.WIN_ANSI_ENCODING);
            COSArray diffs = new COSArray();
            diffs.add(COSInteger.get(65));
            diffs.add(COSName.getPDFName("Omega"));
            encoding.setItem(COSName.DIFFERENCES, diffs);
            dict.setItem(COSName.ENCODING, encoding);
            doc.save(in.toFile());
        }
        return in;
    }

    private static boolean fontHasDescriptor(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return onlyFont(doc).getCOSObject().getItem(COSName.FONT_DESC) != null;
        }
    }

    private static String fontNameOf(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return onlyFont(doc).getName();
        }
    }

    private static String xmpOf(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            Object meta = doc.getDocumentCatalog().getCOSObject().getItem(COSName.METADATA);
            if (meta instanceof org.apache.pdfbox.cos.COSObject obj) {
                meta = obj.getObject();
            }
            if (meta instanceof COSStream stream) {
                try (InputStream s = stream.createInputStream()) {
                    return new String(s.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
            return "";
        }
    }

    @Test
    void signedGateWarnsLoudly() throws Exception {
        Path in = signedPdf();
        Path out = dir.resolve("signed-warns.pdf");
        HyperCompress.Result result = compress(in, out, HyperOptions.Preset.MEDIUM);
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("signed document returned untouched")),
                result.warnings().toString());
        assertEquals(sha(in), sha(out));
    }

    @Test
    void inheritedFtSignedReturnedUntouchedEvenWithEdits() throws Exception {
        Path in = inheritedSignedPdf();
        Path out = dir.resolve("inherited-kept.pdf");
        HyperOptions options = HyperOptions.resolve(HyperOptions.Preset.MEDIUM, Map.of("removeMetadata", "true"));
        HyperCompress.Result result = HyperCompress.compress(in, out, options, null, null);
        assertTrue(result.signed(), result.toString());
        assertTrue(result.originalKept(), result.toString());
        assertEquals(sha(in), sha(out), "inherited-FT signed input must not be rewritten");
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("signed document returned untouched")),
                result.warnings().toString());
    }

    @Test
    void docMdpOnlySignedReturnedUntouched() throws Exception {
        Path in = docMdpSignedPdf();
        Path out = dir.resolve("docmdp-kept.pdf");
        HyperOptions options = HyperOptions.resolve(HyperOptions.Preset.MEDIUM, Map.of("removeMetadata", "true"));
        HyperCompress.Result result = HyperCompress.compress(in, out, options, null, null);
        assertTrue(result.signed(), result.toString());
        assertTrue(result.originalKept(), result.toString());
        assertEquals(sha(in), sha(out), "DocMDP-signed input must not be rewritten");
    }

    @Test
    void inheritedFtSignaturesRemovedWhenExplicitlyRequested() throws Exception {
        Path in = inheritedSignedPdf();
        Path out = dir.resolve("inherited-removed.pdf");
        HyperOptions options = HyperOptions.resolve(HyperOptions.Preset.MEDIUM,
                Map.of("removeSignatures", "true", "removeMetadata", "true"));
        HyperCompress.Result result = HyperCompress.compress(in, out, options, null, null);
        assertTrue(result.signaturesRemoved(), result.toString());
        assertFalse(result.signed(), result.toString());
        assertTrue(result.warnings().contains("digital signatures removed so the document could be compressed"),
                result.warnings().toString());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertFalse(factsOf(doc).signed(), "stripped output must carry no signature dictionary");
        }
    }

    @Test
    void pdfaWithdrawalWarns() throws Exception {
        Path in = pdfaPdf();
        Path out = dir.resolve("pdfa-withdraw-warns.pdf");
        HyperCompress.Result result = compress(in, out, HyperOptions.Preset.MEDIUM);
        assertFalse(result.pdfaPreserved(), result.toString());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("conformance claim withdrawn")),
                result.warnings().toString());
    }

    @Test
    void pdfaNoncanonicalElementClaimPreservedAndFontsKept() throws Exception {
        Path in = embeddedHelveticaPdf("pdfa-noncanon.pdf", true, noncanonicalPdfaXmp());
        Path out = dir.resolve("pdfa-noncanon-preserved.pdf");
        HyperOptions options = HyperOptions.resolve(HyperOptions.Preset.HIGH,
                Map.of("preserveConformance", "true"));
        HyperCompress.Result result = HyperCompress.compress(in, out, options, null, null);
        assertNotNull(result.pdfa(), result.toString());
        assertEquals(2, result.pdfa().part(), result.toString());
        assertTrue(result.pdfaPreserved(), result.toString());
        assertTrue(xmpOf(out).contains("pdfaid:part"), "claim must be retained in preserve mode");
        assertTrue(fontHasDescriptor(out), "preserve mode must not unembed fonts");
        assertEquals(0, Pages.streams(out, "ObjStm"), "preserve mode must not add object streams");
    }

    @Test
    void pdfaNoncanonicalClaimThatCannotBeWithdrawnKeepsOriginal() throws Exception {
        Path in = embeddedHelveticaPdf("pdfa-noncanon2.pdf", true, noncanonicalPdfaXmp());
        Path out = dir.resolve("pdfa-noncanon-kept.pdf");
        HyperCompress.Result result = compress(in, out, HyperOptions.Preset.MEDIUM);
        assertTrue(result.originalKept(), result.toString());
        assertEquals(sha(in), sha(out), "unwithdrawable PDF/A claim must keep the original");
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("claim could not be removed")),
                result.warnings().toString());
    }

    @Test
    void standardFontUnembedRefusedWhenWidthsDifferFromBase14() throws Exception {
        Path in = embeddedHelveticaPdf("helv-custom-widths.pdf", false, null);
        Path out = dir.resolve("helv-custom-widths-out.pdf");
        compress(in, out, HyperOptions.Preset.HIGH);
        assertTrue(fontHasDescriptor(out),
                "embedded program must be kept when Widths do not match the Base14 AFM widths");
    }

    @Test
    void standardFontUnembedStillAppliesWhenWidthsMatchBase14() throws Exception {
        Path in = embeddedHelveticaPdf("helv-afm-widths.pdf", true, null);
        Path out = dir.resolve("helv-afm-widths-out.pdf");
        compress(in, out, HyperOptions.Preset.HIGH);
        assertFalse(fontHasDescriptor(out),
                "metric-compatible Base14 embedding should still be unembedded");
    }

    @Test
    void aliasedFontUnembedRefusedWithDifferencesEncoding() throws Exception {
        Path in = aliasedArialDifferencesPdf();
        Path out = dir.resolve("aliased-differences-out.pdf");
        compress(in, out, HyperOptions.Preset.HIGH);
        String name = fontNameOf(out);
        assertNotNull(name);
        assertTrue(name.contains("Arial"), "aliased font with Differences must not be renamed, was " + name);
        assertTrue(fontHasDescriptor(out), "aliased font with Differences must stay embedded");
    }

    private static int[] imagePixels(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            var resources = doc.getPage(0).getResources();
            for (COSName name : resources.getXObjectNames()) {
                if (resources.getXObject(name) instanceof PDImageXObject image) {
                    BufferedImage decoded = image.getImage();
                    int[] rgb = new int[decoded.getWidth() * decoded.getHeight()];
                    decoded.getRGB(0, 0, decoded.getWidth(), decoded.getHeight(), rgb, 0, decoded.getWidth());
                    return rgb;
                }
            }
            throw new AssertionError("no image found");
        }
    }
}
