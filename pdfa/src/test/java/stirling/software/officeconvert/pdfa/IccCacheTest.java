package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.IccSpaces;

class IccCacheTest {

    @TempDir
    Path dir;

    private static byte[] cmyk() throws Exception {
        try (InputStream in = PDDocument.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/icc/CGATS001Compat-v2-micro.icc")) {
            return in.readAllBytes();
        }
    }

    private static byte[] srgb() {
        return ICC_Profile.getInstance(ColorSpace.CS_sRGB).getData();
    }

    private static byte[] junk() {
        return "not a profile at all, just some bytes".repeat(10).getBytes(StandardCharsets.US_ASCII);
    }

    private static COSArray iccBased(PDDocument doc, byte[] profile, int n) throws Exception {
        COSStream stream = doc.getDocument().createCOSStream();
        stream.setInt(COSName.N, n);
        stream.setItem(COSName.ALTERNATE, n == 4 ? COSName.DEVICECMYK : COSName.DEVICERGB);
        try (OutputStream out = stream.createOutputStream(COSName.FLATE_DECODE)) {
            out.write(profile);
        }
        COSArray array = new COSArray();
        array.add(COSName.ICCBASED);
        array.add(stream);
        return array;
    }

    private static PDImageXObject image(PDDocument doc, COSArray space, int components, int seed) throws Exception {
        int side = 48;
        COSStream stream = doc.getDocument().createCOSStream();
        try (OutputStream out = stream.createOutputStream(COSName.FLATE_DECODE)) {
            byte[] row = new byte[side * components];
            for (int y = 0; y < side; y++) {
                for (int x = 0; x < side; x++) {
                    for (int c = 0; c < components; c++) {
                        row[x * components + c] = (byte) ((x * 5 + y * 3 + c * 41 + seed * 17) & 0xFF);
                    }
                }
                out.write(row);
            }
        }
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, side);
        stream.setInt(COSName.HEIGHT, side);
        stream.setInt(COSName.BITS_PER_COMPONENT, 8);
        stream.setItem(COSName.COLORSPACE, space);
        return new PDImageXObject(new PDStream(stream), null);
    }

    private static List<COSStream> images(PDDocument doc) throws Exception {
        List<COSStream> out = new ArrayList<>();
        for (PDPage page : doc.getPages()) {
            PDResources resources = page.getResources();
            for (COSName name : resources.getXObjectNames()) {
                if (resources.getXObject(name) instanceof PDImageXObject image) {
                    out.add(image.getCOSObject());
                }
            }
        }
        return out;
    }

    private static int[] rgb(BufferedImage image) {
        int[] out = new int[image.getWidth() * image.getHeight()];
        for (int y = 0; y < image.getHeight(); y++) {
            image.getRGB(0, y, image.getWidth(), 1, out, y * image.getWidth(), image.getWidth());
        }
        return out;
    }

    private static BufferedImage decodePlain(COSStream stream) throws Exception {
        return new PDImageXObject(new PDStream(stream), null).getImage();
    }

    private Path pdf() throws Exception {
        Path in = dir.resolve("in.pdf");
        try (PDDocument doc = new PDDocument()) {
            for (int i = 0; i < 3; i++) {
                draw(doc, image(doc, iccBased(doc, cmyk(), 4), 4, i));
            }
            draw(doc, image(doc, iccBased(doc, srgb(), 3), 3, 7));
            doc.save(in.toFile());
        }
        return in;
    }

    private static void draw(PDDocument doc, PDImageXObject image) throws Exception {
        PDPage page = new PDPage(PDRectangle.A4);
        doc.addPage(page);
        try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
            content.drawImage(image, 50, 50, 144, 144);
        }
    }

    @Test
    void imagesSharingAProfileDecodeThroughOneParsedSpace() throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf().toFile())) {
            List<COSStream> images = images(doc);
            assertEquals(4, images.size());
            PDColorSpace shared = null;
            for (int i = 0; i < 3; i++) {
                COSStream stream = images.get(i);
                IccSpaces.prepare(doc, stream.getDictionaryObject(COSName.COLORSPACE));
                PDImageXObject image = new PDImageXObject(new PDStream(stream), IccSpaces.resources(doc));
                PDColorSpace space = image.getColorSpace();
                if (shared == null) {
                    shared = space;
                } else {
                    assertSame(shared, space, "CMYK copy " + i + " parsed its profile again");
                }
                assertArrayEquals(rgb(decodePlain(stream)), rgb(image.getImage()),
                        "image " + i + " changed pixels");
            }
            COSStream srgbImage = images.get(3);
            IccSpaces.prepare(doc, srgbImage.getDictionaryObject(COSName.COLORSPACE));
            PDColorSpace srgbSpace = new PDImageXObject(new PDStream(srgbImage), IccSpaces.resources(doc))
                    .getColorSpace();
            assertNotSame(shared, srgbSpace);
            assertArrayEquals(rgb(decodePlain(srgbImage)), rgb(decodeShared(doc, srgbImage)));
        }
    }

    private static BufferedImage decodeShared(PDDocument doc, COSStream stream) throws Exception {
        IccSpaces.prepare(doc, stream.getDictionaryObject(COSName.COLORSPACE));
        return new PDImageXObject(new PDStream(stream), IccSpaces.resources(doc)).getImage();
    }

    @Test
    void sharedProfileImagesConvertedToPdfaKeepTheirPixels() throws Exception {
        Path in = pdf();
        List<int[]> before = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(in.toFile())) {
            for (COSStream stream : images(doc)) {
                before.add(rgb(decodePlain(stream)));
            }
        }
        Path out = dir.resolve("out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            List<COSStream> images = images(doc);
            assertEquals(before.size(), images.size());
            for (int i = 0; i < images.size(); i++) {
                assertArrayEquals(before.get(i), rgb(decodePlain(images.get(i))), "image " + i + " changed");
            }
        }
        assertEquals("GTS_PDFA1",
                new String(Files.readAllBytes(out), StandardCharsets.ISO_8859_1).contains("GTS_PDFA1") ? "GTS_PDFA1" : "");
    }

    @Test
    void imagesUnderATransferAreBakedThroughTheSharedProfile() throws Exception {
        // Three copies of one CMYK profile, drawn under an inverting transfer function.
        Path in = dir.resolve("transfer.pdf");
        byte[] firstPixel;
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(600, 200));
            doc.addPage(page);
            PDResources resources = new PDResources();
            COSDictionary gs = new COSDictionary();
            gs.setInt(COSName.FUNCTION_TYPE, 2);
            COSArray domain = new COSArray();
            domain.setFloatArray(new float[] {0, 1});
            gs.setItem(COSName.DOMAIN, domain);
            COSArray c0 = new COSArray();
            c0.add(new COSFloat(1));
            COSArray c1 = new COSArray();
            c1.add(new COSFloat(0));
            gs.setItem(COSName.C0, c0);
            gs.setItem(COSName.C1, c1);
            gs.setInt(COSName.N, 1);
            COSDictionary state = new COSDictionary();
            state.setItem(COSName.TR, gs);
            COSDictionary states = new COSDictionary();
            states.setItem(COSName.getPDFName("GT"), state);
            resources.getCOSObject().setItem(COSName.EXT_G_STATE, states);
            COSStream content = doc.getDocument().createCOSStream();
            StringBuilder ops = new StringBuilder("/GT gs ");
            for (int i = 0; i < 3; i++) {
                PDImageXObject image = image(doc, iccBased(doc, cmyk(), 4), 4, 0);
                COSName name = resources.add(image);
                ops.append("q 100 0 0 100 ").append(i * 200).append(" 50 cm /").append(name.getName())
                        .append(" Do Q ");
            }
            try (OutputStream out = content.createOutputStream()) {
                out.write(ops.toString().getBytes(StandardCharsets.US_ASCII));
            }
            page.setResources(resources);
            page.getCOSObject().setItem(COSName.CONTENTS, content);
            // Decode a seed-0 image's centre pixel the plain way, for the expectation below.
            COSStream stream = image(doc, iccBased(doc, cmyk(), 4), 4, 0).getCOSObject();
            BufferedImage decoded = decodePlain(stream);
            int p = decoded.getRGB(24, 24) & 0xFFFFFF;
            firstPixel = new byte[] {(byte) (p >> 16), (byte) (p >> 8), (byte) p};
            doc.save(in.toFile());
        }
        Path out = dir.resolve("transfer-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            BufferedImage rendered = new PDFRenderer(doc).renderImage(0, 1);
            int got = rendered.getRGB(50, 100) & 0xFFFFFF;
            for (int c = 0; c < 3; c++) {
                assertEquals(255 - (firstPixel[c] & 0xFF), (got >> (16 - 8 * c)) & 0xFF, 3,
                        "channel " + c + " under the inverting transfer");
            }
            // The other two copies render too, through the same parsed profile.
            for (int s = 1; s < 3; s++) {
                int other = rendered.getRGB(50 + s * 200, 100) & 0xFFFFFF;
                assertEquals(255 - (firstPixel[0] & 0xFF), (other >> 16) & 0xFF, 16,
                        "copy " + s + " did not render");
            }
        }
    }

    @Test
    void corruptProfileControlStaysOnItsAlternate() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            COSArray space = iccBased(doc, junk(), 4);
            IccSpaces.prepare(doc, space);
            PDColorSpace created = PDColorSpace.create(space, IccSpaces.resources(doc));
            assertEquals(4, created.getNumberOfComponents());
            float[] rgb = created.toRGB(new float[] {0.2f, 0.4f, 0.6f, 0.1f});
            float[] alternate = org.apache.pdfbox.pdmodel.graphics.color.PDDeviceCMYK.INSTANCE
                    .toRGB(new float[] {0.2f, 0.4f, 0.6f, 0.1f});
            assertArrayEquals(alternate, rgb, 1e-4f);
        }
    }
}
