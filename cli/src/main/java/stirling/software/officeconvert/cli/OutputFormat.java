package stirling.software.officeconvert.cli;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.Predicate;

import stirling.software.officeconvert.EbookOptions;
import stirling.software.officeconvert.PdfToAzw3;
import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToEpub;
import stirling.software.officeconvert.PdfToHtml;
import stirling.software.officeconvert.PdfToJson;
import stirling.software.officeconvert.PdfToMarkdown;
import stirling.software.officeconvert.PdfToOdp;
import stirling.software.officeconvert.PdfToOdt;
import stirling.software.officeconvert.PdfToPptx;
import stirling.software.officeconvert.PdfToRtf;
import stirling.software.officeconvert.PdfToSvg;
import stirling.software.officeconvert.PdfToText;
import stirling.software.officeconvert.PdfToXlsx;
import stirling.software.officeconvert.legacy.PdfToPpt;
import stirling.software.officeconvert.pdfa.WebFonts;

enum OutputFormat {
    DOCX((pdf, target, s) -> PdfToDocx.convert(pdf, target, s.document())),
    ODT((pdf, target, s) -> PdfToOdt.convert(pdf, target, s.document())),
    FODT((pdf, target, s) -> PdfToOdt.convertFlat(pdf, target, s.document())),
    XML((pdf, target, s) -> PdfToOdt.convertFlat(pdf, target, s.document())),
    RTF((pdf, target, s) -> PdfToRtf.convert(pdf, target, s.document())),
    TXT((pdf, target, s) -> PdfToText.convert(pdf, target, s.document())),
    HTML((pdf, target, s) -> PdfToHtml.convert(pdf, target, s.document())),
    JSON((pdf, target, s) -> PdfToJson.convert(pdf, target, s.document())),
    MD((pdf, target, s) -> PdfToMarkdown.convert(pdf, target, s.document())),
    EPUB((pdf, target, s) -> PdfToEpub.convert(pdf, target, s.document(), s.ebook())),
    AZW3((pdf, target, s) -> PdfToAzw3.convert(pdf, target, s.document(), s.ebook())),
    PPTX((pdf, target, s) -> PdfToPptx.convert(pdf, target, s.slides())),
    ODP((pdf, target, s) -> PdfToOdp.convert(pdf, target, s.slides())),
    PPT((pdf, target, s) -> PdfToPpt.convert(pdf, target, s.slides())),
    XLSX((pdf, target, s) -> PdfToXlsx.convert(pdf, target, s.books())),
    ODS((pdf, target, s) -> PdfToXlsx.convert(pdf, target, s.books())),
    CSV((pdf, target, s) -> PdfToXlsx.convert(pdf, target, s.books())),
    SVG((pdf, target, s) -> PdfToSvg.convert(pdf, target, new PdfToSvg.Options(s.document().firstPage(),
            s.document().lastPage(), s.document().password(), WebFonts::toTrueType, s.writable())));

    static final String PDF = "pdf";

    record Settings(PdfToDocx.Options document, PdfToPptx.Options slides, PdfToXlsx.Options books, EbookOptions ebook,
            Predicate<Path> writable) {

        Settings(PdfToDocx.Options document, PdfToPptx.Options slides, PdfToXlsx.Options books, EbookOptions ebook) {
            this(document, slides, books, ebook, null);
        }

        Settings writable(Predicate<Path> check) {
            return new Settings(document, slides, books, ebook, check);
        }
    }

    @FunctionalInterface
    interface Converter {
        void convert(Path pdf, Path target, Settings settings) throws IOException;
    }

    private final Converter converter;

    OutputFormat(Converter converter) {
        this.converter = converter;
    }

    String extension() {
        return name().toLowerCase(Locale.ROOT);
    }

    void convert(Path pdf, Path target, Settings settings) throws IOException {
        converter.convert(pdf, target, settings);
    }

    static OutputFormat of(String extension) {
        String ext = canonical(extension);
        for (OutputFormat f : values()) {
            if (f.extension().equals(ext)) {
                return f;
            }
        }
        return null;
    }

    // The long and short spellings of the two formats whose names differ from their file extensions
    static String canonical(String extension) {
        return switch (extension) {
            case "markdown" -> "md";
            case "htm" -> "html";
            default -> extension;
        };
    }

    static String known(String format) throws Usage {
        String canonical = canonical(format);
        if ("doc".equals(canonical)) {
            throw new Usage("Word 97-2003 .doc output is not supported: use docx, or rtf for a file Word 97 opens");
        }
        if (!PDF.equals(canonical) && of(canonical) == null) {
            throw new Usage("unknown output format '" + format + "': use " + choices() + " (pdf for Office input)");
        }
        return canonical;
    }

    static String choices() {
        OutputFormat[] all = values();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < all.length; i++) {
            b.append(i == 0 ? "" : i == all.length - 1 ? " or " : ", ").append(all[i].extension());
        }
        return b.toString();
    }
}
