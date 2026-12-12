package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import stirling.software.officeconvert.PdfToSvg;

public class ResourceRepairRenderTest {

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aMissingPatternLeavesTheRestOfThePageDrawn() throws IOException {
        try (PDDocument doc = page("/Pattern cs /P9 scn 50 150 200 100 re f 0 0 1 rg 50 50 200 50 re f")) {
            BufferedImage image = new GuardedRenderer(doc, "a test").draw(0, 1f, ImageType.RGB);
            assertEquals(0xFFFFFF, image.getRGB(150, 300 - 200) & 0xFFFFFF, "the missing-pattern fill paints nothing");
            assertEquals(0x0000FF, image.getRGB(150, 300 - 75) & 0xFFFFFF, "the fill after it is drawn");
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aMissingPatternLeavesTheRestOfTheSvgDrawn() throws IOException {
        try (PDDocument doc = page("/Pattern cs /P9 scn 50 150 200 100 re f 0 0 1 rg 50 50 200 50 re f")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
            String svg = out.toString(StandardCharsets.UTF_8);
            assertTrue(svg.contains("#0000ff"), svg);
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aSoftMaskWithABogusSubtypeMasksAsAlpha() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(300, 300));
            doc.addPage(page);
            PDResources resources = new PDResources();
            page.setResources(resources);
            PDFormXObject group = new PDFormXObject(doc);
            group.setBBox(new PDRectangle(300, 300));
            group.setResources(new PDResources());
            COSDictionary attributes = new COSDictionary();
            attributes.setItem(COSName.S, COSName.TRANSPARENCY);
            attributes.setItem(COSName.CS, COSName.DEVICERGB);
            group.getCOSObject().setItem(COSName.GROUP, attributes);
            write(group.getCOSObject(), "0 0 1 rg 0 0 300 300 re f");
            COSDictionary mask = new COSDictionary();
            mask.setItem(COSName.TYPE, COSName.MASK);
            mask.setItem(COSName.S, COSName.getPDFName("Bogus"));
            mask.setItem(COSName.G, group.getCOSObject());
            PDExtendedGraphicsState state = new PDExtendedGraphicsState();
            state.getCOSObject().setItem(COSName.SMASK, mask);
            resources.put(COSName.getPDFName("GS"), state);
            PDStream stream = new PDStream(doc);
            write(stream.getCOSObject(),
                    "1 0 0 rg 0 0 300 300 re f q /GS gs 0 0 1 rg 50 50 200 200 re f Q 0 1 0 rg 0 250 300 50 re f");
            page.setContents(stream);
            BufferedImage image = new GuardedRenderer(doc, "a test").draw(0, 1f, ImageType.RGB);
            assertEquals(0x0000FF, image.getRGB(150, 300 - 150) & 0xFFFFFF,
                    "the opaque mask group lets the masked fill through");
            assertEquals(0x00FF00, image.getRGB(150, 300 - 275) & 0xFFFFFF, "the fill after the group is drawn");
        }
    }

    private static PDDocument page(String content) throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(300, 300));
        PDStream stream = new PDStream(doc);
        write(stream.getCOSObject(), content);
        page.setContents(stream);
        page.setResources(new PDResources());
        doc.addPage(page);
        return doc;
    }

    private static void write(COSStream stream, String text) throws IOException {
        try (OutputStream out = stream.createOutputStream()) {
            out.write(text.getBytes(StandardCharsets.ISO_8859_1));
        }
    }
}
