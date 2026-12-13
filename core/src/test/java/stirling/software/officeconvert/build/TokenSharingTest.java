package stirling.software.officeconvert.build;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.awt.geom.AffineTransform;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.extract.PageReader;
import stirling.software.officeconvert.layout.Box;

class TokenSharingTest {

    // The text, paper and text-free figures of one page all draw from the tokens parsed for that page once.
    @Test
    void mediaRenderersShareTheParsedPageTokens() throws Exception {
        try (PDDocument doc = doc()) {
            PDPage page = doc.getPage(0);
            AffineTransform toDisplay = PageReader.displayTransform(page.getCropBox(), 0);
            Box box = new Box(0, 0, 612, 792);

            MediaEncoder encoder = new MediaEncoder(doc, 72f, Pictures.LOSSLESS);
            MediaEncoder.Encoded text = encoder.figure(page, 0, toDisplay, box, true);
            MediaEncoder.Encoded paper = encoder.paper(page, 0, toDisplay, box);
            MediaEncoder.Encoded textFree = encoder.figure(page, 0, toDisplay, box, false);
            assertNotNull(text);
            assertNotNull(paper);
            assertNotNull(textFree);

            assertSame(encoder.tokens, ((FigureRenderer) encoder.renderer).tokens);
            assertSame(encoder.tokens, encoder.paperRenderer.tokens);
            assertSame(encoder.tokens, ((FigureRenderer) encoder.textFreeRenderer).tokens);

            // A fresh encoder parses again and still encodes the same figure bytes.
            MediaEncoder fresh = new MediaEncoder(doc, 72f, Pictures.LOSSLESS);
            assertArrayEquals(text.bytes(), fresh.figure(page, 0, toDisplay, box, true).bytes());
        }
    }

    private static PDDocument doc() throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(PDRectangle.LETTER);
        PDResources res = new PDResources();
        res.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        page.setResources(res);
        COSStream stream = doc.getDocument().createCOSStream();
        try (OutputStream out = stream.createOutputStream()) {
            out.write(("1 0 0 rg 50 50 100 100 re f BT /F1 18 Tf 72 700 Td (Shared) Tj ET")
                    .getBytes(StandardCharsets.ISO_8859_1));
        }
        page.getCOSObject().setItem(COSName.CONTENTS, stream);
        doc.addPage(page);
        return doc;
    }
}
