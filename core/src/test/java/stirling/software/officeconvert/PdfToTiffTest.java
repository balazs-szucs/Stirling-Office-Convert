package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

class PdfToTiffTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
    private static final float DPI = 144f; // scale 2, so Letter renders at exactly 1224x1584

    @TempDir static Path dir;
    static Path pdf;

    @BeforeAll
    static void makePdf() throws IOException {
        pdf = dir.resolve("imaging.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage first = new PDPage(PDRectangle.LETTER);
            doc.addPage(first);
            BufferedImage photo = new BufferedImage(120, 80, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < photo.getHeight(); y++) {
                for (int x = 0; x < photo.getWidth(); x++) {
                    photo.setRGB(x, y, (x * 2) << 16 | (y * 3) << 8 | 128);
                }
            }
            try (PDPageContentStream cs = new PDPageContentStream(doc, first)) {
                cs.setNonStrokingColor(Color.BLACK);
                cs.addRect(72, 600, 144, 72);
                cs.fill();
                cs.setNonStrokingColor(Color.RED);
                cs.addRect(300, 600, 144, 72);
                cs.fill();
                cs.setNonStrokingColor(Color.GRAY);
                cs.addRect(468, 600, 72, 72);
                cs.fill();
                text(cs, 72, 500, "TIFF imaging 144");
                cs.drawImage(LosslessFactory.createFromImage(doc, photo), 72, 200, 240, 160);
            }
            PDPage second = new PDPage(new PDRectangle(306, 396));
            doc.addPage(second);
            try (PDPageContentStream cs = new PDPageContentStream(doc, second)) {
                cs.setNonStrokingColor(Color.BLACK);
                cs.addRect(36, 300, 72, 36);
                cs.fill();
                text(cs, 36, 250, "half page");
            }
            doc.addPage(new PDPage(PDRectangle.LETTER));
            doc.save(pdf.toFile());
        }
    }

    private static void text(PDPageContentStream cs, float x, float y, String s) throws IOException {
        cs.beginText();
        cs.setFont(REGULAR, 24);
        cs.setNonStrokingColor(Color.BLACK);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    @Test
    void colourLzwMultipageTagsEveryFrameAtRequestedDpi() throws Exception {
        Path tiff = dir.resolve("colour-lzw.tiff");
        PdfToTiff.Result result = PdfToTiff.convert(pdf, tiff,
                new PdfToTiff.Options(0, 0, null, DPI, PdfToTiff.Mode.COLOUR_LZW));
        assertEquals(3, result.pages());
        try (ImageInputStream in = ImageIO.createImageInputStream(tiff.toFile());
                var frames = tiffReader(in)) {
            assertEquals(3, frames.count());
            // Letter then a half-size page then Letter again: frames keep their own size.
            assertEquals("1224x1584", size(frames, 0));
            assertEquals("612x792", size(frames, 1));
            assertEquals("1224x1584", size(frames, 2));
            for (int f = 0; f < 3; f++) {
                assertEquals(List.of("5"), tag(frames, f, "259"), "LZW compression, frame " + f);
                assertEquals(List.of("3"), tag(frames, f, "277"), "colour samples, frame " + f);
                assertEquals(List.of("8", "8", "8"), tag(frames, f, "258"), "8-bit bands, frame " + f);
                assertEquals(List.of("144/1"), tag(frames, f, "282"), "XResolution, frame " + f);
                assertEquals(List.of("144/1"), tag(frames, f, "283"), "YResolution, frame " + f);
                assertEquals(List.of("2"), tag(frames, f, "296"), "ResolutionUnit inch, frame " + f);
            }
            BufferedImage page = frames.read(0);
            int black = page.getRGB(288, 312); // centre of the black rectangle at scale 2
            assertTrue((black & 0xFF) < 32 && ((black >> 8) & 0xFF) < 32 && ((black >> 16) & 0xFF) < 32,
                    "black rectangle renders black");
            int red = page.getRGB(744, 312); // centre of the red rectangle
            assertTrue(((red >> 16) & 0xFF) > 180 && ((red >> 8) & 0xFF) < 100, "red rectangle renders red");
            int corner = page.getRGB(4, 4);
            assertTrue(((corner >> 16) & 0xFF) > 240, "paper renders white");
        }
    }

    @Test
    void bitonalG4() throws Exception {
        Path tiff = dir.resolve("bitonal.tiff");
        PdfToTiff.convert(pdf, tiff, new PdfToTiff.Options(1, 1, null, DPI, PdfToTiff.Mode.BITONAL_G4));
        try (ImageInputStream in = ImageIO.createImageInputStream(tiff.toFile());
                var frames = tiffReader(in)) {
            assertEquals(1, frames.count());
            assertEquals(List.of("4"), tag(frames, 0, "259"), "CCITT Group 4 (T.6) compression");
            assertEquals(List.of("1"), tag(frames, 0, "277"), "one sample");
            assertEquals(List.of("144/1"), tag(frames, 0, "282"));
            BufferedImage page = frames.read(0);
            assertTrue((page.getRGB(288, 312) & 0xFF) < 128, "black rectangle stays black after G4");
            assertTrue((page.getRGB(4, 4) & 0xFF) > 128, "paper stays white after G4");
            boolean dark = false;
            boolean light = false;
            for (int y = 864; y < 1184 && !(dark && light); y += 8) { // the photo block
                for (int x = 144; x < 624; x += 8) {
                    int v = page.getRGB(x, y) & 0xFF;
                    dark |= v < 128;
                    light |= v >= 128;
                }
            }
            assertTrue(dark && light, "the gradient photo binarises to both ink and paper");
        }
    }

    @Test
    void grayscaleAndColourJpegModes() throws Exception {
        Path gray = dir.resolve("gray.tiff");
        PdfToTiff.convert(pdf, gray, new PdfToTiff.Options(1, 1, null, DPI, PdfToTiff.Mode.GRAYSCALE));
        try (ImageInputStream in = ImageIO.createImageInputStream(gray.toFile());
                var frames = tiffReader(in)) {
            assertEquals(List.of("5"), tag(frames, 0, "259"), "grayscale is lossless LZW");
            assertEquals(List.of("1"), tag(frames, 0, "277"));
            assertEquals(List.of("8"), tag(frames, 0, "258"));
            BufferedImage page = frames.read(0);
            assertTrue((page.getRGB(288, 312) & 0xFF) < 32, "black rectangle");
            int mid = page.getRGB(1008, 312) & 0xFF; // grey rectangle centre
            // PDFBox's GRAY rendering gamma-expands the 128 paint to ~188; LZW is lossless,
            // so the TIFF holds the rendered level. It must stay a mid grey, not ink or paper.
            assertTrue(mid > 120 && mid < 210, "grey rectangle stays mid grey, was " + mid);
        }

        Path jpeg = dir.resolve("colour-jpeg.tiff");
        PdfToTiff.convert(pdf, jpeg, new PdfToTiff.Options(1, 1, null, DPI, PdfToTiff.Mode.COLOUR_JPEG));
        try (ImageInputStream in = ImageIO.createImageInputStream(jpeg.toFile());
                var frames = tiffReader(in)) {
            assertEquals(List.of("7"), tag(frames, 0, "259"), "JPEG compression");
            assertEquals(List.of("3"), tag(frames, 0, "277"));
            int red = frames.read(0).getRGB(744, 312);
            assertTrue(((red >> 16) & 0xFF) > 150 && ((red >> 8) & 0xFF) < 120,
                    "red rectangle survives JPEG-in-TIFF");
        }
    }

    @Test
    void pageSubsetAndFractionalDpiTag() throws Exception {
        Path tiff = dir.resolve("subset.tiff");
        PdfToTiff.Result result = PdfToTiff.convert(pdf, tiff,
                new PdfToTiff.Options(0, 0, null, 190.5f, PdfToTiff.Mode.GRAYSCALE).pages(2, 2));
        assertEquals(1, result.pages());
        try (ImageInputStream in = ImageIO.createImageInputStream(tiff.toFile());
                var frames = tiffReader(in)) {
            assertEquals(1, frames.count());
            assertEquals(List.of("381/2"), tag(frames, 0, "282"), "190.5 dpi as a rational");
            assertEquals(List.of("2"), tag(frames, 0, "296"));
        }
    }

    @Test
    void officeConvertRoutesTiffAndTifExtensions() throws Exception {
        assertEquals(OfficeConvert.Format.TIFF, OfficeConvert.Format.of(dir.resolve("out.tiff")));
        assertEquals(OfficeConvert.Format.TIFF, OfficeConvert.Format.of(dir.resolve("out.tif")));
        Path tiff = dir.resolve("via-office-convert.tif");
        OfficeConvert.convert(pdf, tiff, OfficeConvert.Settings.defaults().figureDpi(DPI));
        try (ImageInputStream in = ImageIO.createImageInputStream(tiff.toFile());
                var frames = tiffReader(in)) {
            assertEquals(3, frames.count());
            assertEquals(List.of("5"), tag(frames, 0, "259"), "lossless colour LZW by default");
            assertEquals(List.of("144/1"), tag(frames, 0, "282"), "tagged at the settings dpi");
        }
    }

    @Test
    void dimensionsRoundToNearestPixelAt150dpi() throws Exception {
        // 792 * 150/72 is exactly 1650, but in float math PDFBox floors it to 1649;
        // the TIFF frame must still be the round size its dpi tag promises.
        Path tiff = dir.resolve("dims150.tiff");
        PdfToTiff.convert(pdf, tiff, new PdfToTiff.Options(1, 2, null, 150f, PdfToTiff.Mode.GRAYSCALE));
        try (ImageInputStream in = ImageIO.createImageInputStream(tiff.toFile());
                var frames = tiffReader(in)) {
            assertEquals(2, frames.count());
            assertEquals("1275x1650", size(frames, 0), "Letter at 150 dpi");
            assertEquals("638x825", size(frames, 1), "half page (306x396pt) at 150 dpi");
        }
    }

    @Test
    void rejectsImpossibleOptions() {
        assertThrows(IllegalArgumentException.class,
                () -> new PdfToTiff.Options(0, 0, null, 0, PdfToTiff.Mode.COLOUR_LZW));
        assertThrows(IllegalArgumentException.class,
                () -> new PdfToTiff.Options(0, 0, null, 601, PdfToTiff.Mode.COLOUR_LZW));
        assertThrows(IllegalArgumentException.class,
                () -> new PdfToTiff.Options(0, 0, null, 144, PdfToTiff.Mode.COLOUR_JPEG, 1.1f));
        assertThrows(NullPointerException.class,
                () -> new PdfToTiff.Options(0, 0, null, 144, null));
    }

    private static String size(Frames frames, int frame) throws IOException {
        return frames.reader().getWidth(frame) + "x" + frames.reader().getHeight(frame);
    }

    private static List<String> tag(Frames frames, int frame, String number) throws Exception {
        Node ifd = frames.reader().getImageMetadata(frame).getAsTree("javax_imageio_tiff_image_1.0").getFirstChild();
        NodeList fields = ifd.getChildNodes();
        for (int i = 0; i < fields.getLength(); i++) {
            Node field = fields.item(i);
            Node attr = field.getAttributes().getNamedItem("number");
            if (attr != null && number.equals(attr.getNodeValue())) {
                List<String> values = new ArrayList<>();
                NodeList subs = field.getFirstChild().getChildNodes();
                for (int j = 0; j < subs.getLength(); j++) {
                    Node value = subs.item(j).getAttributes().getNamedItem("value");
                    values.add(value == null ? null : value.getNodeValue());
                }
                return values;
            }
        }
        return List.of();
    }

    /** A reader over the file that also closes the reader itself. */
    private record Frames(ImageReader reader) implements AutoCloseable {
        int count() throws IOException {
            return reader.getNumImages(true);
        }

        BufferedImage read(int frame) throws IOException {
            BufferedImage image = reader.read(frame);
            assertNotNull(image, "frame " + frame + " decodes");
            return image;
        }

        @Override
        public void close() {
            reader.dispose();
        }
    }

    private static Frames tiffReader(ImageInputStream in) {
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("tiff");
        assertTrue(readers.hasNext(), "a TIFF reader is available");
        ImageReader reader = readers.next();
        reader.setInput(in);
        return new Frames(reader);
    }
}
