package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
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

    private static COSArray iccBased(PDDocument doc, byte[] profile, int n, COSName alternate) throws Exception {
        COSStream stream = doc.getDocument().createCOSStream();
        stream.setInt(COSName.N, n);
        if (alternate != null) {
            stream.setItem(COSName.ALTERNATE, alternate);
        }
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

    private Path pdf() throws Exception {
        Path in = dir.resolve("in.pdf");
        try (PDDocument doc = new PDDocument()) {
            // Three CMYK images, each with its own copy of the profile stream.
            for (int i = 0; i < 3; i++) {
                draw(doc, image(doc, iccBased(doc, cmyk(), 4, COSName.DEVICECMYK), 4, i));
            }
            // One sRGB image between them, then two corrupt-profile images.
            draw(doc, image(doc, iccBased(doc, srgb(), 3, COSName.DEVICERGB), 3, 7));
            draw(doc, image(doc, iccBased(doc, junk(), 4, COSName.DEVICECMYK), 4, 11));
            draw(doc, image(doc, iccBased(doc, junk(), 4, COSName.DEVICECMYK), 4, 12));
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

    private static BufferedImage decodeShared(PDDocument doc, COSStream stream) throws Exception {
        IccSpaces.prepare(doc, stream.getDictionaryObject(COSName.COLORSPACE));
        return new PDImageXObject(new PDStream(stream), IccSpaces.resources(doc)).getImage();
    }

    @Test
    void imagesSharingAProfileDecodeThroughOneParsedSpace() throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf().toFile())) {
            List<COSStream> images = images(doc);
            assertEquals(6, images.size());
            List<PDColorSpace> spaces = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                COSStream stream = images.get(i);
                IccSpaces.prepare(doc, stream.getDictionaryObject(COSName.COLORSPACE));
                PDImageXObject shared = new PDImageXObject(new PDStream(stream), IccSpaces.resources(doc));
                spaces.add(shared.getColorSpace());
                assertArrayEquals(rgb(decodePlain(stream)), rgb(shared.getImage()),
                        "image " + i + " changed pixels");
            }
            assertSame(spaces.get(0), spaces.get(1), "second CMYK copy parsed its profile again");
            assertSame(spaces.get(0), spaces.get(2), "third CMYK copy parsed its profile again");

            COSStream srgbImage = images.get(3);
            IccSpaces.prepare(doc, srgbImage.getDictionaryObject(COSName.COLORSPACE));
            PDColorSpace srgbSpace = new PDImageXObject(new PDStream(srgbImage), IccSpaces.resources(doc))
                    .getColorSpace();
            assertNotSame(spaces.get(0), srgbSpace);
            assertEquals(3, srgbSpace.getNumberOfComponents());
            assertArrayEquals(rgb(decodePlain(srgbImage)), rgb(decodeShared(doc, srgbImage)));

            // Corrupt profiles fall back the same way, through one shared space.
            PDColorSpace corrupt = null;
            for (int i = 4; i < 6; i++) {
                COSStream stream = images.get(i);
                IccSpaces.prepare(doc, stream.getDictionaryObject(COSName.COLORSPACE));
                PDColorSpace space = new PDImageXObject(new PDStream(stream), IccSpaces.resources(doc))
                        .getColorSpace();
                if (corrupt == null) {
                    corrupt = space;
                } else {
                    assertSame(corrupt, space, "corrupt copies did not share their fallback space");
                }
                assertArrayEquals(rgb(decodePlain(stream)), rgb(decodeShared(doc, stream)),
                        "corrupt image " + i + " changed pixels");
            }
        }
    }

    @Test
    void optimisingSharedProfileImagesKeepsThemDecodable() throws Exception {
        Path in = pdf();
        Path out = dir.resolve("out.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults()
                .images(new PdfOptimizer.Images(150, 0.7f)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            List<COSStream> images = images(doc);
            assertEquals(6, images.size());
            for (COSStream stream : images) {
                assertNotNull(decodePlain(stream));
            }
        }
    }

    @Test
    void synthFixtureLoadsAndOptimises() throws Exception {
        Path in = dir.resolve("fixture-in.pdf");
        try (InputStream resource = getClass().getResourceAsStream("/synth/icc-cache/input.pdf")) {
            assertNotNull(resource, "synth fixture input.pdf");
            java.nio.file.Files.copy(resource, in);
        }
        List<int[]> before;
        try (PDDocument doc = Loader.loadPDF(in.toFile())) {
            before = new ArrayList<>();
            for (COSStream stream : images(doc)) {
                before.add(rgb(decodeShared(doc, stream)));
            }
            assertTrue(before.size() >= 3, "fixture images " + before.size());
        }
        Path out = dir.resolve("fixture-out.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults()
                .images(new PdfOptimizer.Images(150, 0.7f)));
        assertTrue(java.nio.file.Files.size(out) > 0);
    }
}
