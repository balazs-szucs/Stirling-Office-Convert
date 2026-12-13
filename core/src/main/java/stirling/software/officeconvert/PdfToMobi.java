package stirling.software.officeconvert;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.Objects;

import org.apache.pdfbox.pdmodel.PDDocument;

import stirling.software.officeconvert.html.Mobi6Writer;

/** PDF to a true MOBI6 book (BOOKMOBI PalmDOC, version 6), the classic Mobipocket format a pre-KF8 reader reads.
 * It is not the KF8/AZW3 book under a {@code .mobi} name that {@link PdfToAzw3} writes: no KF8 flows, indexes or
 * HuffCDIC, just PalmDOC-compressed HTML text records, image records and EXTH metadata. */
public final class PdfToMobi {

    private PdfToMobi() {}

    public static void convert(Path pdf, Path mobi, PdfToDocx.Options options) throws IOException {
        convert(pdf, mobi, options, EbookOptions.defaults());
    }

    public static void convert(Path pdf, Path mobi, PdfToDocx.Options options, EbookOptions book)
            throws IOException {
        Objects.requireNonNull(book, "book");
        PdfToDocx.convertWithDocument(pdf, mobi, options,
                doc -> out -> new Mobi6Writer(out, options.pictures(), PdfBook.of(doc, options, book, false)));
    }

    public static void convert(PDDocument doc, OutputStream out, PdfToDocx.Options options) throws IOException {
        convert(doc, out, options, EbookOptions.defaults());
    }

    public static void convert(PDDocument doc, OutputStream out, PdfToDocx.Options options, EbookOptions book)
            throws IOException {
        Objects.requireNonNull(book, "book");
        PdfToDocx.convert(doc, out, options,
                o -> new Mobi6Writer(o, options.pictures(), PdfBook.of(doc, options, book, false)));
    }
}
