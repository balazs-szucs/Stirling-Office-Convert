package stirling.software.officeconvert.lineart;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.concurrent.TimeUnit;

import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Twin of HostileInputTest's huge-page case with a JBIG2 file header (ITU-T T.88 Annex D.4)
 * in front of the segments: PDFBox's decoder skips the header, so the pre-decode size check
 * must skip it too instead of reading the magic bytes as a segment.
 */
class Jbig2HeaderSizeTest {

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aHeaderedJbig2ImageDeclaringAHugePageIsLeft() throws IOException {
        ByteArrayOutputStream jbig2 = new ByteArrayOutputStream();
        jbig2.writeBytes(new byte[] {
            (byte) 0x97, 0x4A, 0x42, 0x32, 0x0D, 0x0A, 0x1A, 0x0A, 0x01, 0, 0, 0, 1
        });
        jbig2.writeBytes(new byte[] {0, 0, 0, 0, 0x30, 0, 1, 0, 0, 0, 19});
        jbig2.writeBytes(new byte[] {0, 0, (byte) 0xEA, 0x60, 0, 0, (byte) 0xEA, 0x60});
        jbig2.writeBytes(new byte[11]);
        jbig2.writeBytes(new byte[] {0, 0, 0, 1, 0x31, 0, 1, 0, 0, 0, 0});
        try (PDDocument doc = new PDDocument()) {
            COSStream stream = greyImage(doc, 64, 64);
            stream.setInt(COSName.BITS_PER_COMPONENT, 1);
            try (OutputStream os = stream.createRawOutputStream()) {
                os.write(jbig2.toByteArray());
            }
            stream.setItem(COSName.FILTER, COSName.JBIG2_DECODE);
            LineArt.Result result = LineArt.convert(doc, LineArt.Options.defaults().method(LineArt.Method.FIXED));
            assertEquals(0, result.converted(), result.toString());
            assertEquals(1, result.warnings().size(), result.toString());
            assertTrue(result.warnings().get(0).contains("decodes to far more data"), result.toString());
        }
    }

    private static COSStream greyImage(PDDocument doc, int w, int h) throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, w);
        stream.setInt(COSName.HEIGHT, h);
        stream.setInt(COSName.BITS_PER_COMPONENT, 8);
        stream.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
        byte[] row = new byte[w];
        try (OutputStream os = stream.createOutputStream(COSName.FLATE_DECODE)) {
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    row[x] = (byte) ((x / 13 + y) % 17 == 0 ? 20 : 230);
                }
                os.write(row);
            }
        }
        PDPage page = new PDPage(new PDRectangle(200, 200));
        doc.addPage(page);
        PDResources resources = new PDResources();
        COSDictionary xobjects = new COSDictionary();
        xobjects.setItem(COSName.getPDFName("Im0"), stream);
        resources.getCOSObject().setItem(COSName.XOBJECT, xobjects);
        page.setResources(resources);
        COSStream content = new COSStream();
        try (OutputStream os = content.createOutputStream()) {
            os.write("q 200 0 0 200 0 0 cm /Im0 Do Q".getBytes(StandardCharsets.ISO_8859_1));
        }
        page.getCOSObject().setItem(COSName.CONTENTS, content);
        return stream;
    }
}
