package stirling.software.officeconvert.cli;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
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

    // Formats users reach for from other ebook tools, each with the supported
    // alternative that replaces it; anything not listed keeps the generic choices list
    private static final Map<String, String> HINTS = Map.ofEntries(
            Map.entry("mobi", "Kindle retired MOBI for Send-to-Kindle in 2022; use azw3 instead (epub also works)"),
            Map.entry("fb2", "use epub instead"),
            Map.entry("kepub", "KEPUB is Kobo's enhanced epub; use epub instead"),
            Map.entry("txtz", "use txt instead"),
            Map.entry("htmlz", "use html instead (one file, pictures inline), or epub"),
            Map.entry("pdb", "a legacy PalmOS book format with no writer here; use epub for a book or txt for plain text"),
            Map.entry("pmlz", "a legacy Palm PenBook format with no writer here; use epub instead"),
            Map.entry("snb", "a legacy binary book format with no writer here; use epub instead"),
            Map.entry("tcr", "a legacy compressed-text book format with no writer here; use txt for plain text or epub for a book"),
            Map.entry("lrf", "a legacy Sony BBeB format with no writer here; use epub instead"),
            Map.entry("lit", "a legacy Microsoft Reader format (discontinued in 2012) with no writer here; use epub instead"),
            Map.entry("rb", "a legacy Gemstar Rocket eBook format with no writer here; use epub instead"),
            Map.entry("oeb", "a legacy intermediate folder format, not a single file; use epub instead"),
            Map.entry("zip", "zip is an input package here (--allow-packages), not an output document; use html (one file) or epub instead"));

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
        for (OutputFormat f : values()) {
            if (f.extension().equals(extension)) {
                return f;
            }
        }
        return null;
    }

    static String known(String format) throws Usage {
        if ("doc".equals(format)) {
            throw new Usage("Word 97-2003 .doc output is not supported: use docx, or rtf for a file Word 97 opens");
        }
        if (!PDF.equals(format) && of(format) == null) {
            throw new Usage(refusal(format));
        }
        return format;
    }

    // The one refusal text for an unknown format, shared by the fail-fast check in
    // known() and by Main.pdfToOffice, so a format that slips past the check still
    // carries its hint (or the choices) instead of a bare "unknown output format"
    static String refusal(String format) {
        String hint = HINTS.get(format);
        if (hint != null) {
            return "unknown output format '" + format + "': " + hint;
        }
        return "unknown output format '" + format + "': use " + choices() + " (pdf for Office input)";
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
