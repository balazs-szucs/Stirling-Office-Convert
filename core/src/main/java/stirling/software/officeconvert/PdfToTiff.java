package stirling.software.officeconvert;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Objects;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.ImageOutputStream;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import stirling.software.officeconvert.extract.GuardedRenderer;
import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.memory.Admission;

/**
 * Renders pages to a multi-page TIFF at an exact resolution.
 *
 * <p>Every frame carries its render resolution in the TIFF XResolution,
 * YResolution and ResolutionUnit (inch) tags, so readers size the page as the
 * PDF page size instead of assuming 72 dpi. Page sizes may differ inside one
 * file; each frame is written as its page is drawn.
 */
public final class PdfToTiff {

    /** Archival imaging modes: colour depth and compression are fixed per mode. */
    public enum Mode {
        /** 1-bit black and white, CCITT Group 4 (T.6) compression. */
        BITONAL_G4(ImageType.BINARY, "CCITT T.6"),
        /** 8-bit grey, lossless LZW compression. */
        GRAYSCALE(ImageType.GRAY, "LZW"),
        /** 8-bit colour, lossless LZW compression. */
        COLOUR_LZW(ImageType.RGB, "LZW"),
        /** 8-bit colour, JPEG compression at the configured quality. */
        COLOUR_JPEG(ImageType.RGB, "JPEG");

        final ImageType imageType;
        final String compression;

        Mode(ImageType imageType, String compression) {
            this.imageType = imageType;
            this.compression = compression;
        }
    }

    public record Options(int firstPage, int lastPage, String password, float dpi, Mode mode,
            float jpegQuality) {

        public Options {
            Objects.requireNonNull(mode, "mode");
            if (!(dpi >= 36 && dpi <= 600)) {
                throw new IllegalArgumentException("dpi must be between 36 and 600, was " + dpi);
            }
            if (!(jpegQuality >= 0 && jpegQuality <= 1)) {
                throw new IllegalArgumentException("jpegQuality must be between 0 and 1, was " + jpegQuality);
            }
            if (firstPage < 0 || lastPage < 0) {
                throw new IllegalArgumentException("Page numbers are 1-based, or 0 for the first or last page");
            }
            if (firstPage > 0 && lastPage > 0 && lastPage < firstPage) {
                throw new IllegalArgumentException("The page range ends before it starts: " + firstPage + "-" + lastPage);
            }
        }

        public Options(int firstPage, int lastPage, String password, float dpi, Mode mode) {
            this(firstPage, lastPage, password, dpi, mode, 0.9f);
        }

        /** Archival defaults: 300 dpi, lossless colour LZW. */
        public static Options defaults() {
            return new Options(0, 0, null, 300f, Mode.COLOUR_LZW, 0.9f);
        }

        public Options pages(int first, int last) {
            return new Options(first, last, password, dpi, mode, jpegQuality);
        }

        public Options password(String secret) {
            return new Options(firstPage, lastPage, secret, dpi, mode, jpegQuality);
        }

        public Options dpi(float resolution) {
            return new Options(firstPage, lastPage, password, resolution, mode, jpegQuality);
        }

        public Options mode(Mode imaging) {
            return new Options(firstPage, lastPage, password, dpi, imaging, jpegQuality);
        }

        public Options jpegQuality(float quality) {
            return new Options(firstPage, lastPage, password, dpi, mode, quality);
        }
    }

    /** Pages written into the TIFF. */
    public record Result(int pages) {}

    private PdfToTiff() {}

    public static Result convert(Path pdf, Path tiff, Options options) throws IOException {
        Objects.requireNonNull(options, "options");
        PdfFiles.checkSize(pdf);
        PdfFiles.outputFolder(tiff);
        try (PDDocument doc = PdfFiles.open(pdf, options.password())) {
            return PdfFiles.writeThenMove(tiff, ".office-convert-", part -> {
                try (OutputStream os = java.nio.file.Files.newOutputStream(part)) {
                    return convert(doc, os, options);
                }
            });
        }
    }

    public static Result convert(PDDocument doc, OutputStream out, Options options) throws IOException {
        Objects.requireNonNull(doc, "doc");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(options, "options");
        PdfFiles.checkOpen(doc);
        int[] range = PdfFiles.pageRange(doc.getNumberOfPages(), options.firstPage(), options.lastPage());
        GuardedRenderer renderer = new GuardedRenderer(doc, "drawing TIFF pages");
        // Archival frames must be drawn at the requested resolution, never
        // subsampled down to a smaller embedded picture size.
        renderer.setSubsamplingAllowed(false);
        ImageWriter writer = selectWriter(options);
        ImageWriteParam param = compressionParam(writer, options);
        int pages = 0;
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(ios);
            writer.prepareWriteSequence(null);
            for (int i = range[0]; i <= range[1]; i++) {
                PdfFiles.stopIfInterrupted();
                PDPage page = doc.getPage(i);
                PDRectangle box = page.getCropBox();
                float scale = scaleFor(box, options.dpi());
                long pixels = (long) Math.ceil(box.getWidth() * scale)
                        * (long) Math.ceil(box.getHeight() * scale);
                long bytes = pixels > (Long.MAX_VALUE / 8) ? Long.MAX_VALUE : pixels * 8L;
                try (Admission.Ticket _ = Admission.jvm().enter(bytes)) {
                    BufferedImage image = renderer.draw(i, scale, options.mode().imageType);
                    IIOMetadata metadata = resolutionMetadata(writer, param, image, options.dpi());
                    writer.writeToSequence(new IIOImage(image, null, metadata), param);
                }
                pages++;
            }
            writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
        return new Result(pages);
    }

    /**
     * The scale to draw at so the frame is {@code round(points * dpi / 72)} pixels.
     * PDFBox sizes its canvas with {@code floor(points * scale)} in float math, and
     * {@code 792 * (150f / 72f)} is 1649.9999…, which truncates a Letter page to
     * 1649px at a tagged 150 dpi. Nudging the scale to the binding dimension's
     * exact ratio (plus a few float ulps, verified against the same float
     * product PDFBox computes) makes the floored size the rounded size.
     */
    private static float scaleFor(PDRectangle box, float dpi) {
        double exact = dpi / 72.0;
        float w = box.getWidth();
        float h = box.getHeight();
        long targetW = Math.max(1, Math.round(w * exact));
        long targetH = Math.max(1, Math.round(h * exact));
        double needed = Math.max(targetW / (double) w, targetH / (double) h);
        float scale = (float) (needed * (1.0 + 1e-6));
        for (int i = 0; i < 16 && ((long) Math.floor(w * scale) < targetW
                || (long) Math.floor(h * scale) < targetH); i++) {
            scale = Math.nextUp(scale);
        }
        return scale;
    }

    /**
     * Picks the first TIFF writer that both offers the mode's compression and
     * exposes the standard {@code javax_imageio_tiff_image_1.0} metadata tree
     * (other bundled writers use their own tree names, which cannot carry the
     * resolution tags this converter exists to write).
     */
    private static ImageWriter selectWriter(Options options) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("tiff");
        StringBuilder failures = new StringBuilder();
        int probeType = switch (options.mode().imageType) {
            case BINARY -> BufferedImage.TYPE_BYTE_BINARY;
            case GRAY -> BufferedImage.TYPE_BYTE_GRAY;
            default -> BufferedImage.TYPE_INT_RGB;
        };
        BufferedImage probe = new BufferedImage(1, 1, probeType);
        while (writers.hasNext()) {
            ImageWriter candidate = writers.next();
            try {
                compressionParam(candidate, options);
                IIOMetadata metadata = candidate.getDefaultImageMetadata(
                        new javax.imageio.ImageTypeSpecifier(probe), candidate.getDefaultWriteParam());
                boolean standard = false;
                if (metadata != null) {
                    for (String format : metadata.getMetadataFormatNames()) {
                        if ("javax_imageio_tiff_image_1.0".equals(format)) {
                            standard = true;
                            break;
                        }
                    }
                }
                if (standard) {
                    return candidate;
                }
                failures.append(candidate.getClass().getSimpleName())
                        .append(" has no standard TIFF metadata; ");
            } catch (IOException | RuntimeException e) {
                failures.append(candidate.getClass().getSimpleName()).append(": ")
                        .append(e.getMessage()).append("; ");
            }
        }
        throw new IOException("No usable TIFF writer for " + options.mode().compression
                + " with resolution tags is available on this runtime"
                + (failures.length() == 0 ? "" : " (" + failures + ")"));
    }

    private static ImageWriteParam compressionParam(ImageWriter writer, Options options) throws IOException {
        ImageWriteParam param = writer.getDefaultWriteParam();
        String wanted = options.mode().compression;
        if (!param.canWriteCompressed()) {
            throw new IOException("The TIFF writer (" + writer.getClass().getName() + ") cannot compress; "
                    + wanted + " needs a compressing TIFF writer");
        }
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        String[] types = param.getCompressionTypes();
        String chosen = null;
        if (types != null) {
            for (String type : types) {
                if (type.equalsIgnoreCase(wanted)) {
                    chosen = type;
                    break;
                }
            }
        }
        if (chosen == null) {
            throw new IOException("The TIFF writer cannot write " + wanted + " compression"
                    + (types == null ? "" : "; it offers " + Arrays.toString(types)));
        }
        param.setCompressionType(chosen);
        if (options.mode() == Mode.COLOUR_JPEG) {
            try {
                param.setCompressionQuality(options.jpegQuality());
            } catch (UnsupportedOperationException ignored) {
                // The writer keeps its own JPEG quality; the mode stays JPEG.
            }
        }
        return param;
    }

    /**
     * Per-frame metadata holding the render resolution: XResolution and
     * YResolution as a rational number of pixels per inch, ResolutionUnit 2
     * (inch). The JDK writer seeds these tags at 1/1 with unit "none"; leaving
     * them would make every reader size the page at 1 dpi.
     */
    private static IIOMetadata resolutionMetadata(ImageWriter writer, ImageWriteParam param,
            BufferedImage image, float dpi) throws IOException {
        IIOMetadata metadata = writer.getDefaultImageMetadata(
                new javax.imageio.ImageTypeSpecifier(image), param);
        Node tree;
        try {
            tree = metadata.getAsTree("javax_imageio_tiff_image_1.0");
        } catch (Exception e) {
            throw new IOException("The TIFF writer cannot carry resolution tags, so the page size"
                    + " would be wrong; refusing to write an untagged TIFF", e);
        }
        Node ifd = tree.getFirstChild();
        String rational = rational(dpi);
        setTag(ifd, "282", rational); // XResolution
        setTag(ifd, "283", rational); // YResolution
        setTag(ifd, "296", "2"); // ResolutionUnit: inch
        metadata.mergeTree("javax_imageio_tiff_image_1.0", tree);
        return metadata;
    }

    private static void setTag(Node ifd, String number, String value) throws IOException {
        NodeList fields = ifd.getChildNodes();
        for (int i = 0; i < fields.getLength(); i++) {
            Node field = fields.item(i);
            Node numberAttr = field.getAttributes() == null ? null : field.getAttributes().getNamedItem("number");
            if (numberAttr != null && number.equals(numberAttr.getNodeValue())) {
                Node values = field.getFirstChild();
                Node first = values == null ? null : values.getFirstChild();
                if (first instanceof Element element) {
                    element.setAttribute("value", value);
                    return;
                }
            }
        }
        throw new IOException("The TIFF writer does not expose tag " + number
                + ", so the resolution cannot be recorded");
    }

    /** Renders a dpi value as a reduced TIFFRational string such as {@code 300/1} or {@code 381/2}. */
    private static String rational(float dpi) {
        long scaled = Math.round(dpi * 100.0);
        long divisor = 100;
        if (scaled % 100 == 0) {
            return (scaled / 100) + "/1";
        }
        long gcd = gcd(scaled, divisor);
        return (scaled / gcd) + "/" + (divisor / gcd);
    }

    private static long gcd(long a, long b) {
        while (b != 0) {
            long r = a % b;
            a = b;
            b = r;
        }
        return a;
    }
}
