package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToText;

class PostBiTextTest {

    @TempDir
    Path dir;

    @Test
    void textAfterABrokenInlineImageIsExtracted() throws IOException {
        byte[] pdf;
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/post-bi-text/input.pdf")) {
            pdf = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/post-bi-text/output.txt")) {
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String text;
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            text = PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
        for (String line : List.of("Inline Image", "Marked content", "Inside marked content",
                "Compatibility section", "Inside BX/EX, after unknown operator")) {
            assertTrue(text.contains(line), "missing <" + line + "> in <" + text + ">");
        }
        assertEquals(nonWhitespace(expected), nonWhitespace(text), text);
        Path copy = dir.resolve("input.pdf");
        Files.write(copy, pdf);
        Path txt = dir.resolve("out.txt");
        PdfToText.convert(copy, txt, PdfToDocx.Options.defaults());
        assertEquals(nonWhitespace(expected), nonWhitespace(Files.readString(txt)), text);
    }

    @Test
    void tokensContinueAfterAnInlineImageWhoseDictionaryCannotBeRead() throws IOException {
        String content = "BT (Before) Tj ET BI /Width 2 /Height 1 /BPC 8 /CS /DeviceRGB "
                + "/ACME_Private << /SomeDict << /Type /FooBar /Self 1 0 R >> >> "
                + "/Filter [/ASCIIHexDecode] /Length 999 ID FF0000FFFF00> EI "
                + "BT (After) Tj ET";
        List<Object> tokens = ContentTokens.parse(content.getBytes(StandardCharsets.ISO_8859_1));
        assertTrue(strings(tokens).contains("Before"), strings(tokens).toString());
        assertTrue(strings(tokens).contains("After"), strings(tokens).toString());
        assertTrue(tokens.stream().anyMatch(t -> t instanceof Operator op && "BI".equals(op.getName())
                && op.getImageData() == null), "the broken BI is kept for later passes to drop");
    }

    @Test
    void aDeclaredLengthSkipsAEiInsideImageData() throws IOException {
        String data = "xx\nEI\n(Fake) Tj\nyy";
        String content = "BT (Before) Tj ET BI /W 1 /H 1 /BPC 8 /CS /G "
                + "/Bad << /Self 1 0 R >> /L " + data.getBytes(StandardCharsets.ISO_8859_1).length
                + " ID " + data + "\nEI\nBT (After) Tj ET";
        List<Object> tokens = ContentTokens.parse(content.getBytes(StandardCharsets.ISO_8859_1));
        assertTrue(strings(tokens).contains("Before"), strings(tokens).toString());
        assertTrue(strings(tokens).contains("After"), strings(tokens).toString());
        assertFalse(strings(tokens).contains("Fake"),
                "data past a fake EI is image data, not text: " + strings(tokens));
    }

    @Test
    void aDictionaryWithAnIndirectReferenceDoesNotEndTheStream() throws IOException {
        String content = "/Span << /Lang (en-AU) /Self 1 0 R >> BDC (Inside) Tj EMC (After) Tj";
        List<Object> tokens = ContentTokens.parse(content.getBytes(StandardCharsets.ISO_8859_1));
        assertTrue(strings(tokens).contains("Inside"), strings(tokens).toString());
        assertTrue(strings(tokens).contains("After"), strings(tokens).toString());
        assertTrue(tokens.stream().anyMatch(t -> t instanceof Operator op && "BDC".equals(op.getName())));
    }

    @Test
    void aNestedInlineImageStartDoesNotEndTheStream() throws IOException {
        String content = "BI BI /W 1 /H 1 /BPC 8 /CS /G ID \u0001 EI BT (After) Tj ET";
        List<Object> tokens = ContentTokens.parse(content.getBytes(StandardCharsets.ISO_8859_1));
        assertTrue(strings(tokens).contains("After"), strings(tokens).toString());
    }

    @Test
    void strayDelimitersInABrokenInlineImageDictionaryDoNotHangTheResync() throws IOException {
        String content = "BI /W 1 ) > /H 1 /Bad << /Self 1 0 R >> ID \u0001 EI BT (After) Tj ET";
        List<Object> tokens = ContentTokens.parse(content.getBytes(StandardCharsets.ISO_8859_1));
        assertTrue(strings(tokens).contains("After"), strings(tokens).toString());
    }

    private static List<String> strings(List<Object> tokens) {
        List<String> out = new ArrayList<>();
        for (Object token : tokens) {
            if (token instanceof COSString s) {
                out.add(new String(s.getBytes(), StandardCharsets.ISO_8859_1));
            }
        }
        return out;
    }

    private static int nonWhitespace(String text) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (!Character.isWhitespace(text.charAt(i))) {
                count++;
            }
        }
        return count;
    }
}
