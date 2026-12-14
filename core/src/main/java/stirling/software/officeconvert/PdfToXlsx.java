package stirling.software.officeconvert;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDTerminalField;

import stirling.software.officeconvert.csv.CsvWriter;
import stirling.software.officeconvert.extract.PageData;
import stirling.software.officeconvert.extract.PageReader;
import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.extract.PdfFootprint;
import stirling.software.officeconvert.extract.StreamGuard;
import stirling.software.officeconvert.extract.Warnings;
import stirling.software.officeconvert.jpx.JpxImageIO;
import stirling.software.officeconvert.layout.DocStats;
import stirling.software.officeconvert.layout.Line;
import stirling.software.officeconvert.layout.LineBuilder;
import stirling.software.officeconvert.layout.OcrText;
import stirling.software.officeconvert.layout.PageAnalyzer;
import stirling.software.officeconvert.layout.PageLayout;
import stirling.software.officeconvert.layout.Word;
import stirling.software.officeconvert.memory.Admission;
import stirling.software.officeconvert.ods.OdsWriter;
import stirling.software.officeconvert.sheet.ConventionEvidence;
import stirling.software.officeconvert.sheet.DataTables;
import stirling.software.officeconvert.sheet.MirroredSheets;
import stirling.software.officeconvert.sheet.SheetBuilder;
import stirling.software.officeconvert.sheet.WorkbookSink;
import stirling.software.officeconvert.xlsx.XlsxWriter;

public final class PdfToXlsx {

    private static final Log LOG = LogFactory.getLog(PdfToXlsx.class);

    private static final int CACHE_BUDGET = 60_000;

    public enum Format {
        XLSX,
        ODS,
        CSV;

        public static Format of(Path file) {
            String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
            return name.endsWith(".ods") ? ODS : name.endsWith(".csv") ? CSV : XLSX;
        }
    }

    public enum Sheets {
        PAGE,
        TABLE,
        SINGLE
    }

    /**
     * How sure a grid must look before a sheet per table ({@link Sheets#TABLE}, and every CSV) keeps
     * it. STRICT drops the most page furniture and the odd small table; LENIENT keeps nearly every
     * table and more furniture. The other layouts write every line of a page whatever is a table, so
     * this changes nothing there.
     */
    public enum TableFilter {
        STRICT,
        BALANCED,
        LENIENT
    }

    /** How CSV output holds its tables; XLSX and ODS ignore it. */
    public enum CsvFiles {
        /** One CSV, a blank line between tables. */
        SINGLE,
        /** A zip holding {@code table-1.csv}, {@code table-2.csv}... in reading order, and no entry when there is no table. */
        PER_TABLE
    }

    public record Options(
            int firstPage,
            int lastPage,
            boolean tables,
            String password,
            Sheets sheets,
            boolean splitLargeTables,
            boolean typedValues,
            Format format,
            boolean textFallback,
            CsvFiles csvFiles,
            TableFilter tableFilter) {

        public static Options defaults() {
            return new Options(0, 0, true, null, Sheets.PAGE, true, true, Format.XLSX, false, CsvFiles.SINGLE,
                    TableFilter.BALANCED);
        }

        public Options(int firstPage, int lastPage, boolean tables, String password, Sheets sheets,
                boolean splitLargeTables, boolean typedValues, Format format, boolean textFallback) {
            this(firstPage, lastPage, tables, password, sheets, splitLargeTables, typedValues, format, textFallback,
                    CsvFiles.SINGLE);
        }

        public Options(int firstPage, int lastPage, boolean tables, String password, Sheets sheets,
                boolean splitLargeTables, boolean typedValues, Format format, boolean textFallback, CsvFiles csvFiles) {
            this(firstPage, lastPage, tables, password, sheets, splitLargeTables, typedValues, format, textFallback,
                    csvFiles, TableFilter.BALANCED);
        }

        public Options {
            if (firstPage < 0 || lastPage < 0) {
                throw new IllegalArgumentException("Page numbers are 1-based, or 0 for the first or last page");
            }
            if (firstPage > 0 && lastPage > 0 && lastPage < firstPage) {
                throw new IllegalArgumentException("The page range ends before it starts: " + firstPage + "-" + lastPage);
            }
            sheets = sheets == null ? Sheets.PAGE : sheets;
            format = format == null ? Format.XLSX : format;
            csvFiles = csvFiles == null ? CsvFiles.SINGLE : csvFiles;
            tableFilter = tableFilter == null ? TableFilter.BALANCED : tableFilter;
        }

        public Options withPages(int first, int last) {
            return new Options(first, last, tables, password, sheets, splitLargeTables, typedValues, format, textFallback, csvFiles, tableFilter);
        }

        public Options withPassword(String pw) {
            return new Options(firstPage, lastPage, tables, pw, sheets, splitLargeTables, typedValues, format, textFallback, csvFiles, tableFilter);
        }

        public Options withSheets(Sheets s) {
            return new Options(firstPage, lastPage, tables, password, s, splitLargeTables, typedValues, format, textFallback, csvFiles, tableFilter);
        }

        public Options withFormat(Format f) {
            return new Options(firstPage, lastPage, tables, password, sheets, splitLargeTables, typedValues, f, textFallback, csvFiles, tableFilter);
        }

        public Options withTextFallback(boolean on) {
            return new Options(firstPage, lastPage, tables, password, sheets, splitLargeTables, typedValues, format, on, csvFiles, tableFilter);
        }

        public Options withTables(boolean on) {
            return new Options(firstPage, lastPage, on, password, sheets, splitLargeTables, typedValues, format, textFallback, csvFiles, tableFilter);
        }

        public Options withTypedValues(boolean on) {
            return new Options(firstPage, lastPage, tables, password, sheets, splitLargeTables, on, format, textFallback, csvFiles, tableFilter);
        }

        public Options withSplitLargeTables(boolean on) {
            return new Options(firstPage, lastPage, tables, password, sheets, on, typedValues, format, textFallback, csvFiles, tableFilter);
        }

        public Options withCsvFiles(CsvFiles how) {
            return new Options(firstPage, lastPage, tables, password, sheets, splitLargeTables, typedValues, format, textFallback, how, tableFilter);
        }

        public Options withTableFilter(TableFilter f) {
            return new Options(firstPage, lastPage, tables, password, sheets, splitLargeTables, typedValues, format,
                    textFallback, csvFiles, f);
        }

        @Override
        public String toString() {
            return "Options[pages=" + firstPage + "-" + lastPage + ", tables=" + tables + ", password="
                    + (password == null ? "none" : "***") + ", sheets=" + sheets + ", splitLargeTables=" + splitLargeTables
                    + ", typedValues=" + typedValues + ", format=" + format + ", textFallback=" + textFallback
                    + ", csvFiles=" + csvFiles + ", tableFilter=" + tableFilter + "]";
        }
    }

    private PdfToXlsx() {}

    public static void convert(Path pdf, Path out, Options options) throws IOException {
        Admission.readmitting(() -> {
            convertOnce(pdf, out, options);
            return null;
        });
    }

    private static void convertOnce(Path pdf, Path out, Options options) throws IOException {
        Objects.requireNonNull(pdf, "pdf");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(options, "options");
        String name = out.getFileName().toString().toLowerCase(Locale.ROOT);
        convertAs(pdf, out, name.endsWith(".xlsx") || name.endsWith(".ods") || name.endsWith(".csv") ? options.withFormat(Format.of(out)) : options);
    }

    static void convertAs(Path pdf, Path out, Options opts) throws IOException {
        Objects.requireNonNull(pdf, "pdf");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(opts, "options");
        PdfFiles.stopIfInterrupted();
        PdfFiles.writeThenMove(out, ".office-convert-", part -> {
            try (PDDocument doc = PdfFiles.open(pdf, opts.password());
                    OutputStream stream = Files.newOutputStream(part)) {
                convert(doc, stream, opts);
            }
            return null;
        });
    }

    public static void convert(PDDocument doc, OutputStream out, Options options) throws IOException {
        Objects.requireNonNull(doc, "doc");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(options, "options");
        PdfFiles.checkOpen(doc);
        JpxImageIO.install();
        PdfFiles.stopIfInterrupted();
        Admission.Ticket ticket = Admission.jvm().enter(
                PdfFootprint.estimate(doc, options.firstPage(), options.lastPage(), 72f));
        try {
            write(doc, out, options);
        } catch (RuntimeException e) {
            throw new IOException("Conversion failed: " + e.getMessage(), e);
        } finally {
            ticket.close();
        }
    }

    private static void write(PDDocument doc, OutputStream out, Options options) throws IOException {
        StreamGuard.check(doc);
        int total = doc.getNumberOfPages();
        int[] range = PdfFiles.pageRange(total, options.firstPage(), options.lastPage());
        int first = range[0];
        int last = range[1];
        drawFieldValues(doc);
        PageReader reader = new PageReader(doc).keepSlantedText();
        DocStats stats = new DocStats();
        ConventionEvidence evidence = new ConventionEvidence();
        Map<Integer, PageData> cache = new HashMap<>();
        int count = last - first + 1;
        boolean cacheAll = count <= PageStream.SAMPLE_ALL_BELOW;
        int[] cacheWeight = {0};
        boolean fallback = options.textFallback();
        for (int[] run : PageStream.sampleRuns(first, last)) {
            PageStream.readPages(reader, run[0], run[1], page -> {
                PageStream.stopIfInterrupted();
                try {
                    List<Line> lines = LineBuilder.build(OcrText.pageGlyphs(page));
                    stats.add(page, lines);
                    for (Line l : lines) {
                        for (Word w : l.words) {
                            evidence.add(w.text);
                        }
                    }
                } catch (RuntimeException | StackOverflowError e) {
                    if (!fallback) {
                        throw new IOException("Page " + (page.index() + 1) + " could not be converted", e);
                    }
                    Warnings.note(LOG, "Page " + (page.index() + 1) + " left out of the document statistics", e);
                }
                if (cacheAll && cacheWeight[0] + PageStream.weight(page) <= CACHE_BUDGET) {
                    cache.put(page.index(), page);
                    cacheWeight[0] += PageStream.weight(page);
                }
            }, fallback ? page -> { } : null);
        }
        stats.finish(count);

        Sheets sheets = options.format() == Format.CSV ? Sheets.TABLE : options.sheets();
        boolean tablesOnly = sheets == Sheets.TABLE;
        SheetBuilder.Settings settings = new SheetBuilder.Settings(split(sheets), options.splitLargeTables(),
                options.typedValues(), PageStream.autoHyphenated(doc) || stats.autoHyphenated(), filter(options.tableFilter()));
        try (WorkbookSink sink = sink(options, out)) {
            SheetBuilder builder = new SheetBuilder(new MirroredSheets(sink, stats.scripts.rightToLeft()), stats, evidence.conventions(), settings, total);
            PageAnalyzer analyzer = new PageAnalyzer(stats, options.tables());
            PageReader.PageConsumer consume = page -> {
                PageStream.stopIfInterrupted();
                PageLayout layout;
                try {
                    layout = analyzer.analyze(page);
                } catch (RuntimeException | StackOverflowError e) {
                    plainPage(builder, page, e, fallback, tablesOnly);
                    return;
                }
                try {
                    builder.page(layout);
                } catch (RuntimeException | StackOverflowError e) {
                    throw new IOException("Page " + (page.index() + 1) + " could not be converted", e);
                }
            };
            PageReader.PageConsumer unreadable = fallback ? page -> builder.plainPage(page, List.of()) : null;
            if (cacheAll) {
                for (int i = first; i <= last; i++) {
                    PageData cached = cache.remove(i);
                    if (cached != null) {
                        consume.accept(cached);
                    } else {
                        PageStream.readPages(reader, i, i, consume, unreadable);
                    }
                }
            } else {
                PageStream.readPages(reader, first, last, consume, unreadable);
            }
            PDDocumentInformation info = doc.getDocumentInformation();
            builder.finish(info == null ? null : PdfFiles.property(info.getTitle()),
                    info == null ? null : PdfFiles.property(info.getAuthor()));
        }
    }

    // A viewer draws a field's stored value when its widget has no appearance, and redraws every appearance when
    // the AcroForm's NeedAppearances asks for it; reading page text alone would lose or stale-date both cases.
    private static void drawFieldValues(PDDocument doc) throws IOException {
        PDAcroForm acro;
        try {
            acro = doc.getDocumentCatalog().getAcroForm();
        } catch (RuntimeException e) {
            return;
        }
        if (acro == null) {
            return;
        }
        boolean regenerate;
        try {
            regenerate = acro.getNeedAppearances();
        } catch (RuntimeException e) {
            regenerate = false;
        }
        try {
            for (PDField field : acro.getFieldTree()) {
                PageStream.stopIfInterrupted();
                if (!(field instanceof PDTerminalField terminal)) {
                    continue;
                }
                String name = "?";
                try {
                    name = field.getFullyQualifiedName();
                    boolean missing = terminal.getWidgets().stream()
                            .anyMatch(widget -> widget.getNormalAppearanceStream() == null);
                    String value = terminal.getValueAsString();
                    boolean hasValue = value != null && !value.isEmpty() && !"Off".equals(value);
                    if (!regenerate && !(missing && hasValue)) {
                        continue;
                    }
                    acro.refreshAppearances(List.of(field));
                } catch (IOException | RuntimeException e) {
                    Warnings.note(LOG, "Form field " + name + " could not be drawn from its stored value", e);
                }
            }
        } catch (RuntimeException e) {
            Warnings.note(LOG, "Form fields could not be read", e);
        }
    }

    static void plainPage(SheetBuilder builder, PageData page, Throwable e, boolean fallback, boolean tablesOnly)
            throws IOException {
        if (!fallback) {
            throw new IOException("Page " + (page.index() + 1) + " could not be converted", e);
        }
        List<Line> lines;
        try {
            lines = LineBuilder.build(OcrText.pageGlyphs(page));
        } catch (RuntimeException | StackOverflowError again) {
            Warnings.leftOut(LOG, "Page " + (page.index() + 1) + " could not be analysed; its text was left out", e);
            builder.plainPage(page, List.of());
            return;
        }
        if (tablesOnly && !lines.isEmpty()) {
            Warnings.leftOut(LOG, "Page " + (page.index() + 1) + " could not be analysed; left out of this tables-only output", e);
            return;
        }
        Warnings.note(LOG, "Page " + (page.index() + 1) + " could not be analysed; kept as lines of text", e);
        builder.plainPage(page, lines);
    }

    private static WorkbookSink sink(Options options, OutputStream out) throws IOException {
        return switch (options.format()) {
            case ODS -> new OdsWriter(out);
            case CSV -> options.csvFiles() == CsvFiles.PER_TABLE ? CsvWriter.perTable(out) : new CsvWriter(out);
            case XLSX -> new XlsxWriter(out);
        };
    }

    private static DataTables.Filter filter(TableFilter f) {
        return switch (f) {
            case STRICT -> DataTables.Filter.STRICT;
            case BALANCED -> DataTables.Filter.BALANCED;
            case LENIENT -> DataTables.Filter.LENIENT;
        };
    }

    private static SheetBuilder.Split split(Sheets sheets) {
        return switch (sheets) {
            case PAGE -> SheetBuilder.Split.PAGE;
            case TABLE -> SheetBuilder.Split.TABLE;
            case SINGLE -> SheetBuilder.Split.SINGLE;
        };
    }
}
