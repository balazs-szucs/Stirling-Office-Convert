package stirling.software.officeconvert;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.plugins.jpeg.JPEGImageWriteParam;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDMetadata;
import org.apache.pdfbox.rendering.ImageType;

import stirling.software.officeconvert.build.RgbPixels;
import stirling.software.officeconvert.extract.GuardedRenderer;
import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.html.EpubWriter;
import stirling.software.officeconvert.memory.Admission;

final class PdfBook {

    private static final Log LOG = LogFactory.getLog(PdfBook.class);

    static final int COVER_SIDE = 800;

    private static final long MAX_XMP_BYTES = 16L << 20;

    private static final String CALIBRE_XMP = "http://calibre-ebook.com/xmp-namespace";

    private static final Pattern SERIES = Pattern.compile(
            "<(?:[A-Za-z_][\\w.-]*:)?series(?:\\s[^>]*)?>(.*?)</(?:[A-Za-z_][\\w.-]*:)?series>", Pattern.DOTALL);

    private static final Pattern SERIES_VALUE = Pattern.compile(
            "<(?:[A-Za-z_][\\w.-]*:)?value(?:\\s[^>]*)?>(.*?)</(?:[A-Za-z_][\\w.-]*:)?value>", Pattern.DOTALL);

    private static final Pattern SERIES_INDEX = Pattern.compile(
            "<(?:[A-Za-z_][\\w.-]*:)?series_index(?:\\s[^>]*)?>(.*?)</(?:[A-Za-z_][\\w.-]*:)?series_index>",
            Pattern.DOTALL);

    private static final Pattern ENTITY = Pattern.compile("&(#x[0-9A-Fa-f]+|#[0-9]+|lt|gt|quot|apos|amp);");

    private record Series(String name, double index) {}

    private PdfBook() {}

    static EpubWriter.Book of(PDDocument doc, PdfToDocx.Options options, EbookOptions book, boolean paletteCover)
            throws IOException {
        String language = null;
        try {
            language = doc.getDocumentCatalog().getLanguage();
        } catch (RuntimeException e) {
            LOG.debug("No language for the book", e);
        }
        Series series = series(doc);
        return new EpubWriter.Book(cover(doc, options, paletteCover), language, book,
                series == null ? null : series.name(), series == null ? Double.NaN : series.index());
    }

    // The calibre XMP resource form: <calibre:series rdf:parseType="Resource"><rdf:value>name</rdf:value>
    // plus a sibling series_index element. Attribute forms and Info-dict keys carry no series for the
    // readers that honour this carrier, so they are not read here.
    private static Series series(PDDocument doc) {
        try {
            PDMetadata metadata = doc.getDocumentCatalog().getMetadata();
            if (metadata == null) {
                return null;
            }
            byte[] bytes = metadata.toByteArray();
            if (bytes.length > MAX_XMP_BYTES) {
                return null;
            }
            String xmp = new String(bytes, StandardCharsets.UTF_8);
            if (!xmp.contains(CALIBRE_XMP)) {
                return null;
            }
            Matcher series = SERIES.matcher(xmp);
            if (!series.find()) {
                return null;
            }
            Matcher value = SERIES_VALUE.matcher(series.group(1));
            if (!value.find()) {
                return null;
            }
            String name = PdfFiles.property(xml(value.group(1)));
            if (name == null) {
                return null;
            }
            double index = Double.NaN;
            Matcher at = SERIES_INDEX.matcher(series.group(1));
            if (at.find()) {
                try {
                    double parsed = Double.parseDouble(xml(at.group(1)).strip());
                    if (Double.isFinite(parsed)) {
                        index = parsed;
                    }
                } catch (NumberFormatException e) {
                    LOG.debug("No series index for the book", e);
                }
            }
            return new Series(name, index);
        } catch (IOException | RuntimeException e) {
            LOG.debug("No series for the book", e);
            return null;
        }
    }

    private static String xml(String s) {
        StringBuilder out = new StringBuilder(s.length());
        Matcher m = ENTITY.matcher(s);
        int last = 0;
        while (m.find()) {
            out.append(s, last, m.start());
            String entity = m.group(1);
            switch (entity) {
                case "lt" -> out.append('<');
                case "gt" -> out.append('>');
                case "quot" -> out.append('"');
                case "apos" -> out.append('\'');
                case "amp" -> out.append('&');
                default -> {
                    try {
                        int cp = entity.startsWith("#x") ? Integer.parseInt(entity.substring(2), 16)
                                : Integer.parseInt(entity.substring(1));
                        if (cp >= 0x20 && cp != 0x7F && cp < 0xD800 || cp > 0xDFFF && cp != 0xFFFE && cp != 0xFFFF) {
                            out.appendCodePoint(cp);
                        }
                    } catch (RuntimeException ignored) {
                        // leave a malformed reference out
                    }
                }
            }
            last = m.end();
        }
        out.append(s, last, s.length());
        return out.toString();
    }

    static byte[] cover(PDDocument doc, PdfToDocx.Options options, boolean palette) throws IOException {
        try {
            int page = PdfFiles.pageRange(doc.getNumberOfPages(), options.firstPage(), options.lastPage())[0];
            return render(doc, page, palette);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException e) {
            LOG.debug("No cover picture for the book", e);
            return null;
        } catch (RuntimeException e) {
            LOG.debug("No cover picture for the book", e);
            return null;
        }
    }

    private static byte[] render(PDDocument doc, int index, boolean palette) throws IOException {
        PdfFiles.stopIfInterrupted();
        PDPage page = doc.getPage(index);
        PDRectangle box = page.getCropBox();
        int rotation = ((page.getRotation() % 360) + 360) % 360;
        float width = rotation == 90 || rotation == 270 ? box.getHeight() : box.getWidth();
        float height = rotation == 90 || rotation == 270 ? box.getWidth() : box.getHeight();
        if (!(width >= 1 && height >= 1)) {
            return null;
        }
        float scale = COVER_SIDE / Math.max(width, height);
        long pixels = (long) Math.ceil(width * scale) * (long) Math.ceil(height * scale);
        Admission.Ticket ticket = Admission.jvm().enter(pixels * 4L * 3L);
        try {
            GuardedRenderer renderer = new GuardedRenderer(doc, "drawing the book cover");
            renderer.setSubsamplingAllowed(true);
            BufferedImage image = renderer.draw(index, scale, ImageType.RGB);
            return blank(image) ? null : palette ? CoverPicture.encode(image) : jpeg(image);
        } finally {
            ticket.close();
        }
    }

    private static boolean blank(BufferedImage image) {
        int first = image.getRGB(0, 0);
        for (int y = 0; y < image.getHeight(); y += 4) {
            for (int x = 0; x < image.getWidth(); x += 4) {
                if (image.getRGB(x, y) != first) {
                    return false;
                }
            }
        }
        return true;
    }

    static byte[] jpeg(BufferedImage image) throws IOException {
        var writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            return null;
        }
        ImageWriter writer = writers.next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream ios = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(ios);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(0.75f);
            if (param instanceof JPEGImageWriteParam jpeg) {
                jpeg.setOptimizeHuffmanTables(true);
            }
            writer.write(null, new IIOImage(RgbPixels.forJpeg(image), null, null), param);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }
}
