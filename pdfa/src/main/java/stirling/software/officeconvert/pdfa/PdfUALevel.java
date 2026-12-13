package stirling.software.officeconvert.pdfa;

import java.util.Locale;

/** A PDF/UA identification to stamp on a PDF/A-4 file. Stamping the identification schema is not a check of the
 * PDF/UA rules themselves: namespaces, structure destinations, annotation, list and note requirements are not
 * verified, so a stamped file still needs a PDF/UA validator before its claim can be relied on. */
public enum PdfUALevel {
    UA2(2, 2024);

    private final int part;

    private final int rev;

    PdfUALevel(int part, int rev) {
        this.part = part;
        this.rev = rev;
    }

    public int part() {
        return part;
    }

    public int rev() {
        return rev;
    }

    public String label() {
        return "PDF/UA-" + part;
    }

    public static PdfUALevel parse(String text) {
        String s = text == null ? "" : text.strip().toLowerCase(Locale.ROOT).replace("pdf/ua-", "")
                .replace("pdfua-", "").replace("pdfua", "").replace("ua-", "").replace("ua", "").replace("-", "");
        return switch (s) {
            case "2" -> UA2;
            default -> throw new IllegalArgumentException(
                    "Unknown PDF/UA level '" + text + "': use 2 (PDF/UA-2, stamped only with PDF/A-4)");
        };
    }
}
