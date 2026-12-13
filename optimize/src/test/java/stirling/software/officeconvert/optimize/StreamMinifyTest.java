package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StreamMinifyTest {

    @TempDir
    Path dir;

    private static final PdfOptimizer.Options REWRITE = PdfOptimizer.Options.defaults().alwaysRewrite(true);

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] concat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) {
            n += p.length;
        }
        byte[] out = new byte[n];
        int at = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, at, p.length);
            at += p.length;
        }
        return out;
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= haystack.length; i++) {
            for (int k = 0; k < needle.length; k++) {
                if (haystack[i + k] != needle[k]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static int occurrences(byte[] haystack, byte[] needle) {
        int count = 0;
        int at = 0;
        while (true) {
            int found = indexOf(Arrays.copyOfRange(haystack, at, haystack.length), needle);
            if (found < 0) {
                return count;
            }
            count++;
            at += found + 1;
        }
    }

    // Decoded token sequence: numbers by value, strings by decoded bytes, inline data by payload bytes.
    private static List<String> tokens(byte[] in) throws Exception {
        List<String> out = new ArrayList<>();
        ContentLexer lex = new ContentLexer(in);
        while (lex.next()) {
            switch (lex.kind()) {
                case NUMBER -> out.add("n:" + Lexical.number(lex.text()));
                case NAME -> out.add("name:" + new String(lex.nameBytes(), StandardCharsets.ISO_8859_1));
                case STRING -> out.add("s:" + HexFormat.of().formatHex(lex.stringBytes()));
                case KEYWORD -> out.add("kw:" + lex.text());
                case OPERATOR -> {
                    if (lex.operator("BI")) {
                        assertTrue(InlineImage.skip(lex, null), "inline image must be skippable");
                        out.add("BI");
                        out.add("data:" + HexFormat.of().formatHex(Arrays.copyOfRange(in,
                                lex.inlineDataStart(), lex.inlineDataEnd())));
                        out.add("EI");
                    } else {
                        out.add("op:" + lex.text());
                    }
                }
                default -> out.add(lex.kind().name());
            }
        }
        return out;
    }

    @Test
    void bloatedStreamKeepsStringsAndTokensButNotSpace() throws Exception {
        String in = "\n  q   1.0000 0.00 0.0 1.0000 00072.5000 0.25 cm   % a comment to drop\n"
                + "  BT  /F1  0012.00 Tf  (hello   wide\tworld) Tj  "
                + "[ (a)  -00020.00  (b   c)  <48656C6C6F>  000120.00 ]  TJ  ET  Q  \n";
        byte[] minified = Content.minify(bytes(in));
        assertNotNull(minified);
        assertEquals("\nq\n1 0 0 1 72.5 .25 cm\nBT\n/F1 12 Tf\n(hello   wide\tworld)Tj\n"
                + "[(a)-20(b   c)(Hello)120]TJ\nET\nQ\n",
                new String(minified, StandardCharsets.ISO_8859_1));
        assertEquals(tokens(bytes(in)), tokens(minified));
        assertTrue(indexOf(minified, bytes("(hello   wide\tworld)")) >= 0);
        assertTrue(minified.length < in.length());
    }

    @Test
    void inlineImagePayloadIsCopiedByteExact() throws Exception {
        byte[] payload = {' ', '\n', 'E', 'I', ' ', 0, 1, 2, '\r', '\n', 'E', 'I'};
        byte[] raw = concat(bytes("  q   1.0000 0 0 1 00010.00 10 cm   % before the image\n"
                + "BI   /W 0006  /H 002  /CS  /G  /BPC 0008  ID "), payload, bytes("  \n  EI   Q  \n"));
        byte[] minified = Content.minify(raw);
        assertNotNull(minified);
        byte[] expected = concat(bytes("\nq\n1 0 0 1 10 10 cm\nBI\n/W 6/H 2/CS/G/BPC 8 ID "),
                payload, bytes("  \n  EI\nQ\n"));
        assertArrayEquals(expected, minified);
        assertEquals(1, occurrences(minified, payload));
        assertEquals(tokens(raw), tokens(minified));
        assertArrayEquals(minified, Content.minify(minified));
    }

    @Test
    void inlineImageWithDeclaredLengthKeepsItsPayload() throws Exception {
        byte[] payload = bytes("x EI ");
        byte[] raw = concat(bytes("  BI   /L 0005   ID "), payload, bytes(" EI"));
        byte[] minified = Content.minify(raw);
        assertNotNull(minified);
        assertEquals(1, occurrences(minified, payload));
        assertTrue(indexOf(minified, bytes("/L 5")) >= 0);
        assertEquals(tokens(raw), tokens(minified));
    }

    @Test
    void ascii85InlineImageKeepsItsEndMarker() throws Exception {
        byte[] raw = bytes("  BI   /W 1  /H 1  /CS /G  /BPC 8  /F /A85  ID s8Vn~>   EI  ");
        byte[] minified = Content.minify(raw);
        assertNotNull(minified);
        assertTrue(indexOf(minified, bytes("s8Vn~>")) >= 0);
        assertEquals(tokens(raw), tokens(minified));
    }

    @Test
    void inlineImagesWithNoKnownEndAreLeftAlone() {
        assertNull(Content.minify(bytes("BI /W 2 /H 1 /CS /G /BPC 8 /F /Fl ID \u0000\u00ff EI")));
        assertNull(Content.minify(bytes("BI /W 4 /H 4 /CS /G /BPC 8 ID xx EI")));
        assertNull(Content.minify(bytes("BI /W 2 /H 2 /CS /G /BPC 8 ID \u0000\u0001")));
        assertNull(Content.minify(bytes("BI /W 2 /H 2 /CS /G /BPC 8 ID \u0000\u0001\u0002\u0003")));
    }

    @Test
    void bloatedPageWithInlineImageShrinksAndRendersSame() throws Exception {
        String unit = "  q   1.00000 0.00 0 1.0000 00010.00 00020.00 cm  % padding comment here\n"
                + "BT  /F1  0012.000 Tf  (hello   wide world) Tj  ET  Q  \n";
        String content = unit.repeat(12)
                + "  q  00010.00 0 0 00010.00 00050.00 00050.00 cm  BI  /W 0002  /H 2  /CS /G  /BPC 8  ID "
                + "\u0000\u00ff\u00ff\u0000" + "  EI  Q  \n" + unit.repeat(12);
        Path in = RawPdf.page("/Font<<" + RawPdf.helvetica("F1") + ">>", content).write(dir, "bloated");
        Path out = dir.resolve("bloated-out.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out, REWRITE);
        assertTrue(result.outputBytes() < result.inputBytes(), result.toString());
        assertTrue(Files.size(out) < Files.size(in));
        Pages.assertSameRendering(in, out);
        assertEquals(text(in), text(out));
        byte[] payload = {0, (byte) 0xFF, (byte) 0xFF, 0};
        assertTrue(indexOf(decodedContents(out), payload) >= 0);
        assertTrue(indexOf(decodedContents(in), payload) >= 0);
    }

    @Test
    void bloatedFormStreamShrinksAndRendersSame() throws Exception {
        String unit = "  BT  /F1  0012.00 Tf  00010.00 00080.00 Td  (a   b) Tj  ET  % form padding\n";
        byte[] formContent = bytes(unit.repeat(20));
        RawPdf r = RawPdf.page("/Font<<" + RawPdf.helvetica("F1")
                + ">>/XObject<</Fm 5 0 R>>", "q /Fm Do Q");
        r.add(RawPdf.stream("/Type/XObject/Subtype/Form/BBox[0 0 100 100]/Resources<</Font<<"
                + RawPdf.helvetica("F1") + ">>>>", formContent));
        Path in = r.write(dir, "form");
        Path out = dir.resolve("form-out.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        Pages.assertSameRendering(in, out);
        assertEquals(text(in), text(out));
        boolean shrunk = false;
        for (byte[] data : decodedStreams(out)) {
            if (indexOf(data, bytes("(a   b)")) >= 0 && data.length < formContent.length) {
                shrunk = true;
            }
        }
        assertTrue(shrunk, "form stream should be minified");
    }

    @Test
    void bloatedType3GlyphStreamShrinksAndRendersSame() throws Exception {
        RawPdf r = RawPdf.page("/XObject<</Im 5 0 R>>/Font<</T3<</Type/Font/Subtype/Type3/FontBBox[0 0 1000 1000]"
                + "/FontMatrix[.001 0 0 .001 0 0]/CharProcs<</a 6 0 R>>/Encoding<</Differences[97/a]>>/FirstChar 97"
                + "/LastChar 97/Widths[1000]>>>>", "BT /T3 50 Tf 20 20 Td (a) Tj ET");
        r.add(RawPdf.stream("/Type/XObject/Subtype/Image/Width 2/Height 2/ColorSpace/DeviceGray/BitsPerComponent 8",
                "\u0000\u00ff\u00ff\u0000"));
        String glyph = "  1000   0 000 0.0  1000.00  1000  d1   % glyph padding comment\n"
                + "  q   1000 0 0 1000 000 0  cm   /Im  Do   Q  \n";
        r.add(RawPdf.stream("", glyph));
        Path in = r.write(dir, "type3-bloated");
        Path out = dir.resolve("type3-out.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        Pages.assertSameRendering(in, out);
        boolean tightened = false;
        for (byte[] data : decodedStreams(out)) {
            if (indexOf(data, bytes("1000 0 0 0 1000 1000 d1")) >= 0
                    && indexOf(data, bytes("glyph padding")) < 0) {
                tightened = true;
            }
        }
        assertTrue(tightened, "glyph stream should be minified");
    }

    @Test
    void synthStreamMinifyTrioRendersSameAndShrinks() throws Exception {
        byte[] inBytes = resource("/synth/stream-minify/input.pdf");
        byte[] outBytes = resource("/synth/stream-minify/output.pdf");
        assertNotNull(resource("/synth/stream-minify/README.txt"));
        assertTrue(outBytes.length < inBytes.length,
                inBytes.length + " -> " + outBytes.length);
        Path in = dir.resolve("trio-input.pdf");
        Path out = dir.resolve("trio-output.pdf");
        Files.write(in, inBytes);
        Files.write(out, outBytes);
        Pages.assertSameRendering(in, out);
        assertEquals(text(in), text(out));
        byte[] payload = new byte[256];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) i;
        }
        assertTrue(indexOf(decodedContents(in), payload) >= 0);
        assertTrue(indexOf(decodedContents(out), payload) >= 0);
    }

    private static String text(Path pdf) throws IOException {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            return new PDFTextStripper().getText(d);
        }
    }

    private static byte[] decodedContents(Path pdf) throws IOException {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            try (InputStream in = d.getPage(0).getContents()) {
                return in.readAllBytes();
            }
        }
    }

    private static List<byte[]> decodedStreams(Path pdf) throws IOException {
        List<byte[]> streams = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            for (org.apache.pdfbox.cos.COSObject o : d.getDocument().getXrefTable().keySet().stream()
                    .map(k -> d.getDocument().getObjectFromPool(k)).toList()) {
                if (o.getObject() instanceof org.apache.pdfbox.cos.COSStream s) {
                    try (InputStream in = s.createInputStream()) {
                        streams.add(in.readAllBytes());
                    } catch (IOException ignored) {
                        // a stream the reader cannot decode is not a minify candidate
                    }
                }
            }
        }
        return streams;
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = StreamMinifyTest.class.getResourceAsStream(name)) {
            return in == null ? null : in.readAllBytes();
        }
    }

}
