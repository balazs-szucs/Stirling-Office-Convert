package stirling.software.officeconvert.extract;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;

/**
 * Decodes a URI action's string from its raw bytes. PDFBox's {@code getURI()}
 * decodes the bytes as UTF-8 with replacement, so a URI string in PDFDocEncoding
 * (for example a single 0xE9 byte for an e-acute, as some producers emit) comes
 * back with a replacement character. Producers such as hyperref instead write
 * raw UTF-8 bytes. Try strict UTF-8 first, then fall back to the PDFDocEncoding
 * reading that {@link COSString#getString()} provides.
 */
public final class LinkUris {

    private LinkUris() {}

    public static String uri(PDActionURI action) {
        COSBase item = action.getCOSObject().getItem(COSName.URI);
        if (!(item instanceof COSString string)) {
            return action.getURI();
        }
        byte[] bytes = string.getBytes();
        String utf8 = decodeUtf8(bytes);
        return utf8 != null ? utf8 : string.getString();
    }

    private static String decodeUtf8(byte[] bytes) {
        try {
            String decoded = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            return decoded.startsWith("\uFEFF") ? decoded.substring(1) : decoded;
        } catch (CharacterCodingException e) {
            return null;
        }
    }
}
