package stirling.software.officeconvert;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;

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
import org.apache.pdfbox.rendering.ImageType;

import stirling.software.officeconvert.build.RgbPixels;
import stirling.software.officeconvert.extract.GuardedRenderer;
import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.html.EpubWriter;
import stirling.software.officeconvert.memory.Admission;

final class PdfBook {

    private static final Log LOG = LogFactory.getLog(PdfBook.class);

    static final int COVER_SIDE = 800;

    // Render at twice the cover size and area-average down: PDFBox samples scaled images
    // without an area filter, so fine patterns (halftone screens, 1px checkerboards in
    // scanned covers) alias into moire at cover size instead of averaging out.
    private static final int SUPERSAMPLE = 2;

    private static final float JPEG_QUALITY = 0.9f;

    private PdfBook() {}

    static EpubWriter.Book of(PDDocument doc, PdfToDocx.Options options, EbookOptions book, boolean paletteCover)
            throws IOException {
        String language = null;
        try {
            language = doc.getDocumentCatalog().getLanguage();
        } catch (RuntimeException e) {
            LOG.debug("No language for the book", e);
        }
        return new EpubWriter.Book(cover(doc, options, paletteCover), language, book);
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
        int targetWidth = Math.max(1, Math.round(width * scale));
        int targetHeight = Math.max(1, Math.round(height * scale));
        long pixels = (long) targetWidth * targetHeight * SUPERSAMPLE * SUPERSAMPLE;
        Admission.Ticket ticket = Admission.jvm().enter(pixels * 4L * 3L);
        try {
            GuardedRenderer renderer = new GuardedRenderer(doc, "drawing the book cover");
            renderer.setSubsamplingAllowed(true);
            BufferedImage hi = renderer.draw(index, scale * SUPERSAMPLE, ImageType.RGB);
            BufferedImage image = downscale(hi, targetWidth, targetHeight);
            return blank(image) ? null : palette ? CoverPicture.encode(image) : jpeg(image);
        } finally {
            ticket.close();
        }
    }

    /** Area-weighted box downscale to the exact cover size (long side is COVER_SIDE). */
    private static BufferedImage downscale(BufferedImage src, int targetW, int targetH) {
        int sw = src.getWidth();
        int sh = src.getHeight();
        if (sw == targetW && sh == targetH) {
            return src;
        }
        int[] rgb = src.getRGB(0, 0, sw, sh, null, 0, sw);
        int[] out = new int[targetW * targetH];
        for (int ty = 0; ty < targetH; ty++) {
            double y0 = (double) ty * sh / targetH;
            double y1 = (double) (ty + 1) * sh / targetH;
            for (int tx = 0; tx < targetW; tx++) {
                double x0 = (double) tx * sw / targetW;
                double x1 = (double) (tx + 1) * sw / targetW;
                double sumR = 0;
                double sumG = 0;
                double sumB = 0;
                double weight = 0;
                for (int sy = (int) y0; sy < (int) Math.ceil(y1); sy++) {
                    double wy = Math.min(y1, sy + 1.0) - Math.max(y0, sy);
                    if (wy <= 0) {
                        continue;
                    }
                    for (int sx = (int) x0; sx < (int) Math.ceil(x1); sx++) {
                        double wx = Math.min(x1, sx + 1.0) - Math.max(x0, sx);
                        if (wx <= 0) {
                            continue;
                        }
                        double w = wx * wy;
                        int p = rgb[sy * sw + sx];
                        sumR += w * (p >> 16 & 0xff);
                        sumG += w * (p >> 8 & 0xff);
                        sumB += w * (p & 0xff);
                        weight += w;
                    }
                }
                int r = (int) Math.round(sumR / weight);
                int g = (int) Math.round(sumG / weight);
                int b = (int) Math.round(sumB / weight);
                out[ty * targetW + tx] = 0xff000000 | r << 16 | g << 8 | b;
            }
        }
        BufferedImage image = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, targetW, targetH, out, 0, targetW);
        return image;
    }

    private static boolean blank(BufferedImage image) {
        int first = image.getRGB(0, 0);
        int[] rgb = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
        for (int p : rgb) {
            if (p != first) {
                return false;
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
            param.setCompressionQuality(JPEG_QUALITY);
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
