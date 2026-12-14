package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.junit.jupiter.api.Test;

class LinkUrisTest {

    private static PDActionURI action(byte[] rawUriBytes) {
        PDActionURI action = new PDActionURI();
        action.getCOSObject().setItem(COSName.URI, new COSString(rawUriBytes));
        return action;
    }

    @Test
    void asciiUriIsUnchanged() {
        assertEquals("https://example.org/plain", LinkUris.uri(action("https://example.org/plain".getBytes(StandardCharsets.US_ASCII))));
    }

    @Test
    void utf8UriBytesDecodeAsUtf8() {
        byte[] bytes = "https://example.org/café-π?q=ü".getBytes(StandardCharsets.UTF_8);
        assertEquals("https://example.org/café-π?q=ü", LinkUris.uri(action(bytes)));
    }

    @Test
    void percentEncodedUriBytesAreUnchanged() {
        byte[] bytes = "https://example.org/caf%C3%A9".getBytes(StandardCharsets.US_ASCII);
        assertEquals("https://example.org/caf%C3%A9", LinkUris.uri(action(bytes)));
    }

    @Test
    void pdfDocEncodingByteDoesNotBecomeReplacementCharacter() {
        // 0xE9 is an e-acute in PDFDocEncoding; PDFBox getURI() UTF-8-decodes with
        // replacement and returns a U+FFFD here.
        byte[] bytes = "https://example.org/caf".getBytes(StandardCharsets.US_ASCII);
        byte[] raw = java.util.Arrays.copyOf(bytes, bytes.length + 1);
        raw[bytes.length] = (byte) 0xE9;
        assertEquals("https://example.org/café", LinkUris.uri(action(raw)));
    }

    @Test
    void utf16BeUriBytesDecodeAsUtf16() {
        String uri = "https://example.org/café";
        byte[] body = uri.getBytes(StandardCharsets.UTF_16BE);
        byte[] raw = new byte[body.length + 2];
        raw[0] = (byte) 0xFE;
        raw[1] = (byte) 0xFF;
        System.arraycopy(body, 0, raw, 2, body.length);
        assertEquals(uri, LinkUris.uri(action(raw)));
    }
}
