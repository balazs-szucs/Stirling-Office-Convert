package stirling.software.officeconvert;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.plugins.jpeg.JPEGImageWriteParam;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationPopup;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.rendering.ImageType;

import stirling.software.officeconvert.build.RgbPixels;
import stirling.software.officeconvert.extract.GuardedRenderer;
import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.html.EpubWriter;
import stirling.software.officeconvert.memory.Admission;

final class PdfBook {

    private static final Log LOG = LogFactory.getLog(PdfBook.class);

    static final int COVER_SIDE = 800;

    private static final int MAX_OUTLINE_ENTRIES = 1000;

    private static final int MAX_OUTLINE_DEPTH = 32;

    private static final int MAX_ANNOTATION_NOTES = 500;

    private static final int MAX_ANNOTATION_CHARS = 4000;

    private PdfBook() {}

    static EpubWriter.Book of(PDDocument doc, PdfToDocx.Options options, EbookOptions book, boolean paletteCover)
            throws IOException {
        String language = null;
        try {
            language = doc.getDocumentCatalog().getLanguage();
        } catch (RuntimeException e) {
            LOG.debug("No language for the book", e);
        }
        return new EpubWriter.Book(cover(doc, options, paletteCover), language, book,
                outline(doc, options), annotations(doc, options));
    }

    private static List<EpubWriter.Outline> outline(PDDocument doc, PdfToDocx.Options options)
            throws IOException {
        try {
            PDDocumentOutline root = doc.getDocumentCatalog().getDocumentOutline();
            if (root == null) {
                return List.of();
            }
            int[] range = PdfFiles.pageRange(doc.getNumberOfPages(), options.firstPage(), options.lastPage());
            Map<COSDictionary, Integer> pageIndex = new HashMap<>();
            int i = 0;
            for (PDPage p : doc.getPages()) {
                pageIndex.putIfAbsent(p.getCOSObject(), i++);
            }
            List<EpubWriter.Outline> out = new ArrayList<>();
            walkOutline(root.getFirstChild(), 1, doc, pageIndex, range, out);
            return out;
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            LOG.debug("No outline for the book", e);
            return List.of();
        }
    }

    private static void walkOutline(PDOutlineItem item, int level, PDDocument doc,
            Map<COSDictionary, Integer> pageIndex, int[] range, List<EpubWriter.Outline> out) {
        for (PDOutlineItem at = item; at != null && out.size() < MAX_OUTLINE_ENTRIES; at = at.getNextSibling()) {
            try {
                String title = at.getTitle();
                int page = destinationPage(at, doc, pageIndex);
                if (title != null && !title.isBlank() && page >= range[0] && page <= range[1]) {
                    out.add(new EpubWriter.Outline(title.strip(), level, page));
                }
            } catch (IOException | RuntimeException e) {
                LOG.debug("A bookmark was left out of the book", e);
            }
            if (level < MAX_OUTLINE_DEPTH) {
                walkOutline(at.getFirstChild(), level + 1, doc, pageIndex, range, out);
            }
        }
    }

    private static int destinationPage(PDOutlineItem item, PDDocument doc,
            Map<COSDictionary, Integer> pageIndex) throws IOException {
        PDDestination dest = item.getDestination();
        if (dest == null && item.getAction() instanceof PDActionGoTo goTo) {
            dest = goTo.getDestination();
        }
        if (dest instanceof PDNamedDestination named) {
            var dests = doc.getDocumentCatalog().getDests();
            dest = dests == null ? null : dests.getDestination(named.getNamedDestination());
        }
        if (dest instanceof PDPageDestination pd) {
            PDPage target = pd.getPage();
            if (target == null) {
                return pd.getPageNumber();
            }
            Integer n = pageIndex.get(target.getCOSObject());
            return n == null ? -1 : n;
        }
        return -1;
    }

    private static List<EpubWriter.AnnotationNote> annotations(PDDocument doc, PdfToDocx.Options options)
            throws IOException {
        try {
            int[] range = PdfFiles.pageRange(doc.getNumberOfPages(), options.firstPage(), options.lastPage());
            List<EpubWriter.AnnotationNote> out = new ArrayList<>();
            for (int pi = range[0]; pi <= range[1] && out.size() < MAX_ANNOTATION_NOTES; pi++) {
                if ((pi & 1023) == 0) {
                    PdfFiles.stopIfInterrupted();
                }
                PDPage page = doc.getPage(pi);
                List<PDAnnotation> annots;
                try {
                    annots = page.getAnnotations();
                } catch (IOException | RuntimeException e) {
                    continue;
                }
                for (PDAnnotation a : annots) {
                    if (out.size() >= MAX_ANNOTATION_NOTES) {
                        break;
                    }
                    note(out, a, pi);
                }
            }
            return out;
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            LOG.debug("No annotation notes for the book", e);
            return List.of();
        }
    }

    private static void note(List<EpubWriter.AnnotationNote> out, PDAnnotation a, int page) {
        try {
            if (a instanceof PDAnnotationLink || a instanceof PDAnnotationPopup || a instanceof PDAnnotationWidget
                    || a.isHidden() || a.isNoView() || a.isInvisible()) {
                return;
            }
            String contents = a.getContents();
            if (contents == null || contents.isBlank()) {
                return;
            }
            String subtype = a.getSubtype() == null ? "" : a.getSubtype();
            // A free-text annotation's words already stand on the page as its appearance.
            if ("FreeText".equals(subtype)) {
                return;
            }
            contents = contents.strip();
            if (contents.length() > MAX_ANNOTATION_CHARS) {
                contents = contents.substring(0, MAX_ANNOTATION_CHARS).strip() + "\u2026";
            }
            String author = a.getCOSObject().getString(COSName.T);
            author = author == null ? "" : author.strip();
            out.add(new EpubWriter.AnnotationNote(subtype.isBlank() ? "Annotation" : subtype, author, page,
                    contents));
        } catch (RuntimeException e) {
            LOG.debug("An annotation comment was left out of the book", e);
        }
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
