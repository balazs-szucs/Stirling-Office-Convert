package stirling.software.officeconvert.optimize;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.zip.Deflater;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.Salvage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Lx01TextModeSalvageTest {

    @TempDir
    Path dir;

    private static byte[] flate(byte[] raw) {
        Deflater def = new Deflater();
        def.setInput(raw);
        def.finish();
        byte[] buf = new byte[raw.length + 4096];
        int n = def.deflate(buf);
        def.end();
        return java.util.Arrays.copyOf(buf, n);
    }

    private static byte[] goodPdf(byte[] flateData) {
        RawPdf r = new RawPdf();
        r.add("<</Type/Catalog/Pages 2 0 R>>");
        r.add("<</Type/Pages/Kids[3 0 R]/Count 1>>");
        r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Resources<</Font<</F1 5 0 R>>>>/Contents 4 0 R>>");
        r.add(RawPdf.stream("/Filter/FlateDecode", flateData));
        r.add("<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>");
        return r.bytes();
    }

    private static byte[] content() {
        return ("BT /F1 24 Tf 40 100 Td (LX01TOKEN) Tj ET\n"
                + "% padding padding padding padding padding\n").getBytes(StandardCharsets.ISO_8859_1);
    }

    private static String textOf(Path p) throws Exception {
        try (PDDocument doc = Loader.loadPDF(p.toFile())) {
            assertEquals(1, doc.getNumberOfPages());
            return new PDFTextStripper().getText(doc);
        }
    }

    private static byte[] expandEverything(byte[] good) {
        String s = new String(good, StandardCharsets.ISO_8859_1);
        return s.replace("\n", "\r\n").getBytes(StandardCharsets.ISO_8859_1);
    }

    /** CRLF for structural lines only; stream bytes kept intact (a correct CRLF writer). */
    private static byte[] expandOutsideStreams(byte[] good) {
        String s = new String(good, StandardCharsets.ISO_8859_1);
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (true) {
            int stream = s.indexOf("stream\n", i);
            int end = stream < 0 ? -1 : s.indexOf("\nendstream", stream);
            if (stream < 0 || end < 0) {
                out.append(s.substring(i).replace("\n", "\r\n"));
                break;
            }
            out.append(s.substring(i, stream).replace("\n", "\r\n"));
            out.append(s, stream, end + 1);
            i = end + 1;
        }
        return out.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    @Test
    void salvageDeexpandsTextModeExpandedFile() throws Exception {
        Path input = dir.resolve("expanded.pdf");
        Files.write(input, expandEverything(goodPdf(flate(content()))));
        Path output = dir.resolve("salvaged.pdf");
        var rebuilt = Salvage.rebuild(input, output);
        assertNotNull(rebuilt);
        assertTrue(rebuilt.deexpanded());
        assertEquals(1, rebuilt.pages());
        assertTrue(textOf(output).contains("LX01TOKEN"), textOf(output));
    }

    @Test
    void optimizerRecoversTextModeExpandedFile() throws Exception {
        Path input = dir.resolve("expanded-opt.pdf");
        Files.write(input, expandEverything(goodPdf(flate(content()))));
        Path output = dir.resolve("optimized.pdf");
        var result = PdfOptimizer.optimize(input, output, PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertTrue(result.rewritten());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("text mode") || w.contains("line endings")),
                result.warnings().toString());
        assertTrue(textOf(output).contains("LX01TOKEN"), textOf(output));
    }

    @Test
    void optimizerRecoversMixedLineEndingFileThroughSalvage() throws Exception {
        // One bare LF (the header line) defeats the uniform-CRLF gate of the
        // length-driven restore that runs first, so recovery has to come from
        // the undecodable-content salvage routing instead.
        String s = new String(expandEverything(goodPdf(flate(content()))), StandardCharsets.ISO_8859_1);
        s = s.replaceFirst("\r\n", "\n");
        Path input = dir.resolve("mixed-opt.pdf");
        Files.write(input, s.getBytes(StandardCharsets.ISO_8859_1));
        Path output = dir.resolve("mixed-optimized.pdf");
        var result = PdfOptimizer.optimize(input, output, PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertTrue(result.rewritten());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("text mode")), result.warnings().toString());
        assertTrue(textOf(output).contains("LX01TOKEN"), textOf(output));
    }

    @Test
    void crlfCorrectFileIsNotDeexpanded() throws Exception {
        // Find content whose compressed bytes legitimately contain a CRLF pair:
        // de-expanding such a file would corrupt the stream, so salvage must decline.
        byte[] comp = null;
        Random random = new Random(42);
        for (int attempt = 0; attempt < 500 && comp == null; attempt++) {
            StringBuilder sb = new StringBuilder("BT /F1 24 Tf 40 100 Td (LX01TOKEN) Tj ET\n");
            for (int line = 0; line < 400; line++) {
                sb.append("% ").append(Integer.toHexString(random.nextInt()))
                        .append(Integer.toHexString(random.nextInt())).append('\n');
            }
            byte[] candidate = flate(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
            for (int i = 0; i + 1 < candidate.length; i++) {
                if (candidate[i] == '\r' && candidate[i + 1] == '\n') {
                    comp = candidate;
                    break;
                }
            }
        }
        assertNotNull(comp, "no compressed stream with a CRLF pair found");
        Path input = dir.resolve("crlf-correct.pdf");
        Files.write(input, expandOutsideStreams(goodPdf(comp)));
        Path output = dir.resolve("crlf-salvaged.pdf");
        var rebuilt = Salvage.rebuild(input, output);
        assertNotNull(rebuilt);
        assertFalse(rebuilt.deexpanded());
        assertTrue(textOf(output).contains("LX01TOKEN"), textOf(output));
    }

    @Test
    void anUndecodableButNotTextModeStreamKeepsThePlainRewrite() throws Exception {
        // Rewrite reports this stream as failed, so the text-mode salvage attempt runs once;
        // de-expansion does not make the garbage inflate, salvage declines, and the plain
        // rewrite result stands with no text-mode claim in its warnings.
        byte[] garbage = "not-a-zlib-stream-at-all-not-a-zlib-stream".getBytes(StandardCharsets.ISO_8859_1);
        Path input = dir.resolve("garbage-content.pdf");
        Files.write(input, goodPdf(garbage));
        Path output = dir.resolve("garbage-optimized.pdf");
        var result = PdfOptimizer.optimize(input, output, PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertTrue(result.warnings().stream().noneMatch(w -> w.contains("text mode")), result.warnings().toString());
        assertTrue(Files.exists(output));
    }

    @Test
    void plainFileIsNotDeexpanded() throws Exception {
        Path input = dir.resolve("plain.pdf");
        Files.write(input, goodPdf(flate(content())));
        Path output = dir.resolve("plain-salvaged.pdf");
        var rebuilt = Salvage.rebuild(input, output);
        assertNotNull(rebuilt);
        assertFalse(rebuilt.deexpanded());
        assertTrue(textOf(output).contains("LX01TOKEN"), textOf(output));
    }
}
