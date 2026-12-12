package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;

class StreamGuardImageFilterTest {

    @Test
    void jbig2ContentStreamIsEmptiedByTheCheck() throws IOException {
        try (PDDocument doc = Loader.loadPDF(bomb(false))) {
            COSStream content = content(doc);
            assertEquals(1, StreamGuard.check(doc));
            assertNull(content.getFilters(), "the JBIG2Decode content stream must be left out whole");
        }
    }

    @Test
    void jbig2ContentStreamIsEmptiedBeforeAnyPageIsRead() throws IOException {
        try (PDDocument doc = Loader.loadPDF(bomb(false))) {
            new PageReader(doc);
            assertNull(content(doc).getFilters(), "PageReader must run the stream check up front");
        }
    }

    @Test
    void jbig2ImageStreamIsLeftToTheImageBudget() throws IOException {
        try (PDDocument doc = Loader.loadPDF(bomb(true))) {
            assertEquals(0, StreamGuard.check(doc),
                    "an image's JBIG2 stream is budgeted by declared dimensions, not emptied here");
        }
    }

    private static COSStream content(PDDocument doc) {
        return (COSStream) doc.getPage(0).getCOSObject().getDictionaryObject(COSName.CONTENTS);
    }

    private static byte[] bomb(boolean asImage) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            COSStream stream = doc.getDocument().createCOSStream();
            stream.setItem(COSName.FILTER, COSName.JBIG2_DECODE);
            try (var out = stream.createRawOutputStream()) {
                out.write(new byte[] {0, 0, 0, 1, 0x30, 0, 0, 0, 0});
            }
            if (asImage) {
                stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
                stream.setItem(COSName.WIDTH, org.apache.pdfbox.cos.COSInteger.get(10));
                stream.setItem(COSName.HEIGHT, org.apache.pdfbox.cos.COSInteger.get(10));
                COSDictionary xobjects = new COSDictionary();
                xobjects.setItem(COSName.getPDFName("Im1"), stream);
                page.setResources(new org.apache.pdfbox.pdmodel.PDResources());
                page.getResources().getCOSObject().setItem(COSName.XOBJECT, xobjects);
            } else {
                org.apache.pdfbox.pdmodel.common.PDStream content =
                        new org.apache.pdfbox.pdmodel.common.PDStream(doc);
                content.getCOSObject().setItem(COSName.FILTER, COSName.JBIG2_DECODE);
                try (var out = content.getCOSObject().createRawOutputStream()) {
                    out.write(new byte[] {0, 0, 0, 1, 0x30, 0, 0, 0, 0});
                }
                page.setContents(content);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }
}
