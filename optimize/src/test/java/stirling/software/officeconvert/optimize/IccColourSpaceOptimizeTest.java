package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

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
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingIntent;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

class IccColourSpaceOptimizeTest {

    private static final PdfOptimizer.Options AT_150_DPI = PdfOptimizer.Options.defaults()
            .images(new PdfOptimizer.Images(150, 0.7f));

    private static final int SIDE = 100;

    @TempDir
    Path dir;

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void aLabImageWithAD65WhitePointIsLeftAlone() throws Exception {
        Path out = optimize(pdf(doc -> draw(doc,
                solid(doc, labArray("0.9505 1 1.089"), new byte[] {(byte) 128, (byte) 138, (byte) 118}))));

        COSStream image = onlyImage(out);
        assertEquals(SIDE, image.getInt(COSName.WIDTH));
        assertEquals(COSName.LAB, ((COSArray) image.getDictionaryObject(COSName.COLORSPACE)).getObject(0));
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void aLabImageWithoutAWhitePointIsLeftAlone() throws Exception {
        COSArray lab = new COSArray();
        lab.add(COSName.LAB);
        org.apache.pdfbox.cos.COSDictionary dict = new org.apache.pdfbox.cos.COSDictionary();
        COSArray range = new COSArray();
        range.setFloatArray(new float[] {-128, 127, -128, 127});
        dict.setItem(COSName.RANGE, range);
        lab.add(dict);
        Path out = optimize(pdf(doc -> draw(doc, solid(doc, lab, new byte[] {(byte) 128, (byte) 138, (byte) 118}))));

        assertEquals(SIDE, onlyImage(out).getInt(COSName.WIDTH));
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void aCalRgbImageIsLeftAlone() throws Exception {
        org.apache.pdfbox.cos.COSDictionary dict = cieDict("0.9505 1 1.089");
        COSArray gamma = new COSArray();
        gamma.setFloatArray(new float[] {1, 1, 1});
        dict.setItem(COSName.GAMMA, gamma);
        COSArray matrix = new COSArray();
        matrix.setFloatArray(new float[] {0.4124f, 0.3576f, 0.1805f, 0.2126f, 0.7152f, 0.0722f, 0.0193f, 0.1192f,
                0.9505f});
        dict.setItem(COSName.MATRIX, matrix);
        COSArray cal = new COSArray();
        cal.add(COSName.CALRGB);
        cal.add(dict);

        Path out = optimize(pdf(doc -> draw(doc, solid(doc, cal, new byte[] {(byte) 128, 64, 32}))));

        COSStream image = onlyImage(out);
        assertEquals(SIDE, image.getInt(COSName.WIDTH));
        assertEquals(COSName.CALRGB, ((COSArray) image.getDictionaryObject(COSName.COLORSPACE)).getObject(0));
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void aCalGrayImageIsLeftAlone() throws Exception {
        org.apache.pdfbox.cos.COSDictionary dict = cieDict("0.9505 1 1.089");
        dict.setFloat(COSName.GAMMA, 1);
        COSArray cal = new COSArray();
        cal.add(COSName.CALGRAY);
        cal.add(dict);

        Path out = optimize(pdf(doc -> draw(doc, solid(doc, cal, new byte[] {(byte) 128}))));

        assertEquals(SIDE, onlyImage(out).getInt(COSName.WIDTH));
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void anIccImageWhoseProfileDisagreesWithItsNIsLeftAlone() throws Exception {
        // RawPdf so the profile is a proper indirect stream, as in real files.
        RawPdf pdf = RawPdf.page("/XObject<</Im1 5 0 R>>", "q 24 0 0 24 28 28 cm /Im1 Do Q");
        byte[] samples = new byte[SIDE * SIDE * 3];
        for (int i = 0; i < samples.length; i += 3) {
            samples[i] = 51;
            samples[i + 1] = 102;
            samples[i + 2] = (byte) 204;
        }
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Image/Width " + SIDE + "/Height " + SIDE
                + "/BitsPerComponent 8/ColorSpace 6 0 R", samples));
        pdf.add("[/ICCBased 7 0 R]");
        pdf.add(RawPdf.stream("/N 3/Alternate/DeviceRGB", iccResource()));
        Path out = optimize(pdf.write(dir, "icc-n-lie"));

        COSStream image = onlyImage(out);
        assertEquals(SIDE, image.getInt(COSName.WIDTH));
        COSArray space = (COSArray) image.getDictionaryObject(COSName.COLORSPACE);
        assertEquals(COSName.ICCBASED, space.getObject(0));
        assertEquals(2, space.size());
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void aLabImageWithTheD50WhitePointIsStillResampled() throws Exception {
        Path out = optimize(pdf(doc -> draw(doc,
                solid(doc, labArray("0.9642 1 0.8249"), new byte[] {(byte) 128, (byte) 148, (byte) 108}))));

        assertEquals(SIDE / 2, onlyImage(out).getInt(COSName.WIDTH));
        assertClose(decodedOnlyImage(out), 140, 108, 154, 4);
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void aLinearRgbIccImageIsConvertedAndItsIntentKept() throws Exception {
        byte[] linear = ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB).getData();
        Path in = pdf(doc -> {
            PDImageXObject image = iccImage(doc, linear, 3, COSName.DEVICERGB, new byte[] {(byte) 128, 64, 32});
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            page.setResources(new PDResources());
            PDExtendedGraphicsState state = new PDExtendedGraphicsState();
            state.setRenderingIntent(RenderingIntent.PERCEPTUAL.stringValue());
            COSName stateName = page.getResources().add(state);
            try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                content.saveGraphicsState();
                content.setGraphicsStateParameters(state);
                content.drawImage(image, 50, 50, 24, 24);
                content.restoreGraphicsState();
            }
        });

        Path out = optimize(in);
        assertEquals(SIDE / 2, onlyImage(out).getInt(COSName.WIDTH));
        assertClose(decodedOnlyImage(out), 188, 137, 99, 4);
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDResources resources = doc.getPage(0).getResources();
            boolean intentKept = false;
            for (COSName name : resources.getExtGStateNames()) {
                PDExtendedGraphicsState state = resources.getExtGState(name);
                intentKept |= RenderingIntent.PERCEPTUAL.equals(state.getRenderingIntent());
            }
            assertTrue(intentKept, "rendering intent lost");
        }
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void aLinearGrayIccImageIsConvertedToDeviceGray() throws Exception {
        byte[] gray = ICC_Profile.getInstance(ColorSpace.CS_GRAY).getData();
        Path out = optimize(pdf(doc -> draw(doc, iccImage(doc, gray, 1, COSName.DEVICEGRAY,
                new byte[] {(byte) 128}))));

        COSStream image = onlyImage(out);
        assertEquals(SIDE / 2, image.getInt(COSName.WIDTH));
        assertEquals(COSName.DEVICEGRAY, image.getDictionaryObject(COSName.COLORSPACE));
        assertClose(decodedOnlyImage(out), 188, 188, 188, 4);
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void aCmykIccImageIsConvertedToRgb() throws Exception {
        Path out = optimize(pdf(doc -> draw(doc, iccImage(doc, iccResource(), 4, COSName.DEVICECMYK,
                new byte[] {51, 102, (byte) 153, 0}))));

        assertEquals(SIDE / 2, onlyImage(out).getInt(COSName.WIDTH));
    }

    private interface Builder {
        void build(PDDocument doc) throws Exception;
    }

    private Path pdf(Builder builder) throws Exception {
        Path in = dir.resolve("in.pdf");
        try (PDDocument doc = new PDDocument()) {
            builder.build(doc);
            doc.save(in.toFile());
        }
        return in;
    }

    private Path optimize(Path in) throws Exception {
        Path out = dir.resolve("out.pdf");
        PdfOptimizer.optimize(in, out, AT_150_DPI);
        return out;
    }

    private static COSArray labArray(String whitePoint) {
        COSArray lab = new COSArray();
        lab.add(COSName.LAB);
        org.apache.pdfbox.cos.COSDictionary dict = cieDict(whitePoint);
        COSArray range = new COSArray();
        range.setFloatArray(new float[] {-128, 127, -128, 127});
        dict.setItem(COSName.RANGE, range);
        lab.add(dict);
        return lab;
    }

    private static org.apache.pdfbox.cos.COSDictionary cieDict(String whitePoint) {
        org.apache.pdfbox.cos.COSDictionary dict = new org.apache.pdfbox.cos.COSDictionary();
        COSArray wp = new COSArray();
        for (String part : whitePoint.split(" ")) {
            wp.add(new org.apache.pdfbox.cos.COSFloat(Float.parseFloat(part)));
        }
        dict.setItem(COSName.WHITE_POINT, wp);
        return dict;
    }

    private static PDImageXObject solid(PDDocument doc, COSArray colourSpace, byte[] sample) throws Exception {
        COSStream stream = doc.getDocument().createCOSStream();
        try (OutputStream out = stream.createRawOutputStream()) {
            for (int i = 0; i < SIDE * SIDE; i++) {
                out.write(sample);
            }
        }
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, SIDE);
        stream.setInt(COSName.HEIGHT, SIDE);
        stream.setInt(COSName.BITS_PER_COMPONENT, 8);
        stream.setItem(COSName.COLORSPACE, colourSpace);
        return new PDImageXObject(new PDStream(stream), null);
    }

    private static PDImageXObject iccImage(PDDocument doc, byte[] profile, int n, COSName alternate,
            byte[] sample) throws Exception {
        COSStream profileStream = doc.getDocument().createCOSStream();
        try (OutputStream out = profileStream.createOutputStream(COSName.FLATE_DECODE)) {
            out.write(profile);
        }
        profileStream.setInt(COSName.N, n);
        profileStream.setItem(COSName.ALTERNATE, alternate);
        COSArray space = new COSArray();
        space.add(COSName.ICCBASED);
        space.add(profileStream);
        return solid(doc, space, sample);
    }

    private static byte[] iccResource() throws Exception {
        try (InputStream in = IccColourSpaceOptimizeTest.class
                .getResourceAsStream("/org/apache/pdfbox/resources/icc/CGATS001Compat-v2-micro.icc")) {
            return in.readAllBytes();
        }
    }

    private static void draw(PDDocument doc, PDImageXObject image) throws Exception {
        PDPage page = new PDPage(PDRectangle.A4);
        doc.addPage(page);
        try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
            content.drawImage(image, 50, 50, 24, 24);
        }
    }

    private static COSStream onlyImage(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDPage page = doc.getPage(0);
            for (COSName name : page.getResources().getXObjectNames()) {
                if (page.getResources().getXObject(name) instanceof PDImageXObject image) {
                    return image.getCOSObject();
                }
            }
        }
        throw new AssertionError("no image on the first page");
    }

    private static BufferedImage decodedOnlyImage(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDResources resources = doc.getPage(0).getResources();
            return ((PDImageXObject) resources.getXObject(resources.getXObjectNames().iterator().next()))
                    .getImage();
        }
    }

    private static void assertClose(BufferedImage image, int r, int g, int b, int tolerance) {
        int pixel = image.getRGB(image.getWidth() / 2, image.getHeight() / 2);
        Color colour = new Color(pixel, true);
        assertTrue(Math.abs(colour.getRed() - r) <= tolerance
                && Math.abs(colour.getGreen() - g) <= tolerance
                && Math.abs(colour.getBlue() - b) <= tolerance,
                colour + " vs " + r + "," + g + "," + b);
    }
}
