package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class ContentJbig2BombTest {

    private static final String PLAIN = "BT /F1 12 Tf 72 712 Td (kept) Tj ET";

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void jbig2FilteredContentStreamIsSkippedAndPlainStreamIsRead() throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            document.addPage(page);
            COSArray contents = new COSArray();
            contents.add(rawStream(document, PLAIN.getBytes(StandardCharsets.ISO_8859_1)));
            contents.add(jbig2Stream(document));
            page.getCOSObject().setItem(COSName.CONTENTS, contents);

            int operators = countOperators(ContentTokens.open(page));
            assertEquals(5, operators);
        }
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void soleJbig2ContentStreamYieldsNoTokens() throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            document.addPage(page);
            page.getCOSObject().setItem(COSName.CONTENTS, jbig2Stream(document));

            assertEquals(0, countOperators(ContentTokens.open(page)));
        }
    }

    private static int countOperators(StreamRunner.Tokens tokens) throws IOException {
        int operators = 0;
        for (Object token; (token = tokens.next()) != null; ) {
            if (token instanceof Operator) {
                operators++;
            }
        }
        return operators;
    }

    private static COSStream rawStream(PDDocument document, byte[] bytes) throws IOException {
        COSStream stream = document.getDocument().createCOSStream();
        try (OutputStream out = stream.createOutputStream()) {
            out.write(bytes);
        }
        return stream;
    }

    private static COSStream jbig2Stream(PDDocument document) throws IOException {
        byte[] bytes = jbig2Bomb();
        COSStream stream = rawStream(document, bytes);
        stream.setItem(COSName.FILTER, COSName.JBIG2_DECODE);
        stream.setItem(COSName.LENGTH, COSInteger.get(bytes.length));
        return stream;
    }

    private static byte[] jbig2Bomb() {
        ByteBuffer out = ByteBuffer.allocate(1 << 16);
        ByteBuffer pageInfo = ByteBuffer.allocate(19);
        pageInfo.putInt(100_000).putInt(100_000).putInt(0).putInt(0).put((byte) 1).putShort((short) 0);
        segment(out, 0, 48, pageInfo.array());
        ByteBuffer region = ByteBuffer.allocate(17 + 40_705);
        region.putInt(100_000).putInt(100_000).putInt(0).putInt(0).put((byte) 0);
        segment(out, 1, 38, region.array());
        out.flip();
        byte[] bytes = new byte[out.remaining()];
        out.get(bytes);
        return bytes;
    }

    private static void segment(ByteBuffer out, int number, int type, byte[] data) {
        out.putInt(number);
        out.put((byte) type);
        out.put((byte) 0);
        out.put((byte) 1);
        out.putInt(data.length);
        out.put(data);
    }
}
