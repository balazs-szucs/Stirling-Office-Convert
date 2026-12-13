package stirling.software.officeconvert.topdf.text;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.zip.Deflater;
import java.util.zip.ZipOutputStream;

import stirling.software.officeconvert.memory.Admission;
import stirling.software.officeconvert.topdf.font.FontLibrary;
import stirling.software.officeconvert.topdf.pdf.PageSize;

public final class CsvPackage {

    static final int MAX_ROWS = 1_048_576;

    static final int ROWS_PER_PAGE = 53;

    private CsvPackage() {}

    private record Scan(int rows, boolean more, boolean clipped, ColumnWidths widths) {}

    public static long estimate(long bytes) {
        long v = Admission.BASE_BYTES + Math.max(0, bytes) * 2;
        return v < 0 ? Long.MAX_VALUE : v;
    }

    public static Converted write(Path source, OutputStream out, char separator, String sheetName, int maxPages,
            FontLibrary fonts) throws IOException {
        return write(source, out, separator, sheetName, maxPages, fonts, null, null);
    }

    /** As {@link #write(Path, OutputStream, char, String, int, FontLibrary)}, printing on the caller's page and
     * margin where given, so columns and the page-limit estimate follow the page it lands on. */
    public static Converted write(Path source, OutputStream out, char separator, String sheetName, int maxPages,
            FontLibrary fonts, PageSize paper, Float marginPt) throws IOException {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(fonts, "fonts");
        TextEncoding encoding = TextEncoding.detect(source);
        Scan scan = scan(source, encoding, separator, new ColumnWidths(fonts, printableWidth(paper, marginPt)));
        int bands = SheetXml.bands(scan.widths());
        int rows = scan.rows();
        boolean cutAtPages = false;
        if (maxPages > 0) {
            long cap = (Math.ceilDiv((long) maxPages, bands) + 1) * rowsPerPage(paper, marginPt);
            if (cap < rows) {
                rows = (int) cap;
                cutAtPages = true;
            }
        }
        ZipOutputStream zip = new ZipOutputStream(Parts.keepOpen(out));
        zip.setLevel(Deflater.BEST_SPEED);
        SheetXml.packageParts(zip, sheetName == null || sheetName.isBlank() ? "Sheet1" : sheetName);
        try (Reader in = encoding.open(source)) {
            Writer w = Parts.open(zip, "xl/worksheets/sheet1.xml");
            SheetXml sheet = new SheetXml(w, scan.widths(), paper, marginPt);
            sheet.start();
            CsvReader csv = new CsvReader(in, separator);
            List<String> row = new ArrayList<>();
            for (int r = 0; r < rows && csv.next(row); r++) {
                if ((r & 0xFFF) == 0 && Thread.currentThread().isInterrupted()) {
                    throw new InterruptedIOException("Interrupted while reading the table");
                }
                sheet.row(r, row);
            }
            sheet.end();
            w.flush();
        }
        zip.closeEntry();
        zip.finish();
        zip.flush();
        List<String> warnings = new ArrayList<>();
        if (cutAtPages) {
            warnings.add("Only the first " + rows + " rows were converted: the rest is past the page limit of "
                    + maxPages + " pages");
        } else if (scan.more()) {
            warnings.add("Only the first " + MAX_ROWS + " rows were converted, the most a sheet holds");
        }
        if (scan.clipped()) {
            warnings.add("Some cells or columns were cut short: a cell holds at most " + CsvReader.MAX_CELL_CHARS
                    + " characters and a row " + CsvReader.MAX_COLUMNS + " columns");
        }
        return new Converted(warnings, cutAtPages || scan.more() || scan.clipped());
    }

    // The printable width of the default page (A4 less its 56.69pt sides), or of the caller's page and margin
    static double printableWidth(PageSize paper, Float marginPt) {
        if (paper == null && marginPt == null) {
            return ColumnWidths.PRINTABLE_WIDTH;
        }
        double w = paper == null ? PageSize.A4.width() : paper.width();
        double side = marginPt == null ? 56.69 : marginPt;
        return Math.max(36, w - 2 * side);
    }

    // Rows a page holds for the page-limit estimate: 53 on the default page, else the printed height at the row pitch
    static int rowsPerPage(PageSize paper, Float marginPt) {
        if (paper == null && marginPt == null) {
            return ROWS_PER_PAGE;
        }
        double h = paper == null ? PageSize.A4.height() : paper.height();
        double top = marginPt == null ? 56.69 : marginPt;
        double bottom = marginPt == null ? 77.95 : marginPt;
        return Math.max(1, (int) Math.floor((h - top - bottom) / SheetXml.ROW_PITCH));
    }

    private static Scan scan(Path source, TextEncoding encoding, char separator, ColumnWidths widths)
            throws IOException {
        int rows = 0;
        boolean more = false;
        boolean clipped;
        try (Reader in = encoding.open(source)) {
            CsvReader csv = new CsvReader(in, separator);
            List<String> row = new ArrayList<>();
            while (csv.next(row)) {
                if (rows == MAX_ROWS) {
                    more = true;
                    break;
                }
                if ((rows & 0xFFF) == 0 && Thread.currentThread().isInterrupted()) {
                    throw new InterruptedIOException("Interrupted while reading the table");
                }
                for (int c = 0; c < row.size(); c++) {
                    widths.add(c, CellValue.of(row.get(c)).text());
                }
                rows++;
            }
            clipped = csv.clipped();
        }
        return new Scan(rows, more, clipped, widths);
    }
}
