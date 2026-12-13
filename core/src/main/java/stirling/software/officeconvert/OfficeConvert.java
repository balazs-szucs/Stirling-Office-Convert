package stirling.software.officeconvert;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.pdfbox.pdmodel.PDDocument;

import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.extract.PdfFootprint;
import stirling.software.officeconvert.extract.Warnings;
import stirling.software.officeconvert.memory.Admission;
import stirling.software.officeconvert.memory.ConversionTimedOut;

public final class OfficeConvert {

    public enum Format {
        DOCX,
        ODT,
        FODT,
        XML,
        RTF,
        TXT,
        HTML,
        JSON,
        MARKDOWN,
        EPUB,
        AZW3,
        PPTX,
        ODP,
        XLSX,
        ODS,
        CSV;

        // Formats users reach for from other ebook tools, each with the supported
        // alternative that replaces it; anything not listed keeps the generic list below.
        // The CLI has its own copy of this map (cli OutputFormat), in its bare-extension style.
        private static final Map<String, String> HINTS = Map.ofEntries(
                Map.entry("mobi", "Kindle retired MOBI for Send-to-Kindle in 2022; use .azw3 instead (.epub also works)"),
                Map.entry("fb2", "use .epub instead"),
                Map.entry("kepub", "KEPUB is Kobo's enhanced EPUB; use .epub instead"),
                Map.entry("txtz", "use .txt instead"),
                Map.entry("htmlz", "use .html instead (one file, pictures inline), or .epub"),
                Map.entry("pdb", "a legacy PalmOS book format with no writer here; use .epub for a book or .txt for plain text"),
                Map.entry("pmlz", "a legacy Palm PenBook format with no writer here; use .epub instead"),
                Map.entry("snb", "a legacy binary book format with no writer here; use .epub instead"),
                Map.entry("tcr", "a legacy compressed-text book format with no writer here; use .txt for plain text or .epub for a book"),
                Map.entry("lrf", "a legacy Sony BBeB format with no writer here; use .epub instead"),
                Map.entry("lit", "a legacy Microsoft Reader format (discontinued in 2012) with no writer here; use .epub instead"),
                Map.entry("rb", "a legacy Gemstar Rocket eBook format with no writer here; use .epub instead"),
                Map.entry("oeb", "a legacy intermediate folder format, not a single file; use .epub instead"),
                Map.entry("zip", "zip is an input package here, not an output document; use .html (one file) or .epub instead"));

        public static Format of(Path file) {
            Format format = lookup(file);
            if (format != null) {
                return format;
            }
            String ext = extension(file);
            if (ext.equals("doc")) {
                throw new IllegalArgumentException("No output format for " + file.getFileName()
                        + ": Word 97-2003 .doc output is not supported; use .docx or .rtf");
            }
            String hint = HINTS.get(ext);
            if (hint != null) {
                throw new IllegalArgumentException("No output format for " + file.getFileName() + ": " + hint);
            }
            throw new IllegalArgumentException("No output format for " + file.getFileName()
                    + ": use .docx, .odt, .fodt, .xml, .rtf, .txt, .html, .htm, .json, .md, .epub, .azw3, .pptx, .odp, .xlsx, .ods or .csv");
        }

        public static boolean supports(Path file) {
            return lookup(file) != null;
        }

        private static Format lookup(Path file) {
            Objects.requireNonNull(file, "file");
            return switch (extension(file)) {
                case "docx" -> DOCX;
                case "odt" -> ODT;
                case "fodt" -> FODT;
                case "xml" -> XML;
                case "rtf" -> RTF;
                case "txt" -> TXT;
                case "html", "htm" -> HTML;
                case "json" -> JSON;
                case "md", "markdown" -> MARKDOWN;
                case "epub" -> EPUB;
                case "azw3" -> AZW3;
                case "pptx" -> PPTX;
                case "odp" -> ODP;
                case "xlsx" -> XLSX;
                case "ods" -> ODS;
                case "csv" -> CSV;
                default -> null;
            };
        }

        private static String extension(Path file) {
            Path name = file.getFileName();
            String n = name == null ? "" : name.toString().toLowerCase(Locale.ROOT);
            return n.substring(n.lastIndexOf('.') + 1);
        }
    }

    public record Settings(int firstPage, int lastPage, String password, boolean tables, boolean pictureFallback,
            float figureDpi, PdfToXlsx.Sheets sheets, Duration timeout, Pictures pictures, EbookOptions ebook,
            PdfToXlsx.CsvFiles csvFiles, PdfToXlsx.TableFilter tableFilter) {

        public Settings(int firstPage, int lastPage, String password, boolean tables, boolean pictureFallback,
                float figureDpi, PdfToXlsx.Sheets sheets, Duration timeout) {
            this(firstPage, lastPage, password, tables, pictureFallback, figureDpi, sheets, timeout, Pictures.COMPACT);
        }

        public Settings(int firstPage, int lastPage, String password, boolean tables, boolean pictureFallback,
                float figureDpi, PdfToXlsx.Sheets sheets, Duration timeout, Pictures pictures) {
            this(firstPage, lastPage, password, tables, pictureFallback, figureDpi, sheets, timeout, pictures,
                    EbookOptions.defaults());
        }

        public Settings(int firstPage, int lastPage, String password, boolean tables, boolean pictureFallback,
                float figureDpi, PdfToXlsx.Sheets sheets, Duration timeout, Pictures pictures, EbookOptions ebook) {
            this(firstPage, lastPage, password, tables, pictureFallback, figureDpi, sheets, timeout, pictures, ebook,
                    PdfToXlsx.CsvFiles.SINGLE);
        }

        public Settings(int firstPage, int lastPage, String password, boolean tables, boolean pictureFallback,
                float figureDpi, PdfToXlsx.Sheets sheets, Duration timeout, Pictures pictures, EbookOptions ebook,
                PdfToXlsx.CsvFiles csvFiles) {
            this(firstPage, lastPage, password, tables, pictureFallback, figureDpi, sheets, timeout, pictures, ebook,
                    csvFiles, PdfToXlsx.TableFilter.BALANCED);
        }

        public Settings {
            Objects.requireNonNull(sheets, "sheets");
            Objects.requireNonNull(timeout, "timeout");
            Objects.requireNonNull(pictures, "pictures");
            Objects.requireNonNull(ebook, "ebook");
            Objects.requireNonNull(csvFiles, "csvFiles");
            Objects.requireNonNull(tableFilter, "tableFilter");
            if (firstPage < 0 || lastPage < 0) {
                throw new IllegalArgumentException("Page numbers are 1-based, or 0 for the first or last page");
            }
            if (firstPage > 0 && lastPage > 0 && lastPage < firstPage) {
                throw new IllegalArgumentException("The page range ends before it starts: " + firstPage + "-" + lastPage);
            }
            if (!(figureDpi >= 36 && figureDpi <= 600)) {
                throw new IllegalArgumentException("figureDpi must be between 36 and 600, was " + figureDpi);
            }
            if (timeout.isNegative()) {
                throw new IllegalArgumentException("The timeout must be zero (none) or more, was " + timeout);
            }
        }

        public static Settings defaults() {
            return new Settings(0, 0, null, true, false, 150f, PdfToXlsx.Sheets.PAGE, DEFAULT_TIMEOUT, Pictures.COMPACT,
                    EbookOptions.defaults(), PdfToXlsx.CsvFiles.SINGLE, PdfToXlsx.TableFilter.BALANCED);
        }

        public Settings pages(int first, int last) {
            return new Settings(first, last, password, tables, pictureFallback, figureDpi, sheets, timeout, pictures,
                    ebook, csvFiles, tableFilter);
        }

        public Settings password(String password) {
            return new Settings(firstPage, lastPage, password, tables, pictureFallback, figureDpi, sheets, timeout,
                    pictures, ebook, csvFiles, tableFilter);
        }

        public Settings tables(boolean detect) {
            return new Settings(firstPage, lastPage, password, detect, pictureFallback, figureDpi, sheets, timeout,
                    pictures, ebook, csvFiles, tableFilter);
        }

        public Settings pictureFallback(boolean on) {
            return new Settings(firstPage, lastPage, password, tables, on, figureDpi, sheets, timeout, pictures, ebook,
                    csvFiles, tableFilter);
        }

        public Settings figureDpi(float dpi) {
            return new Settings(firstPage, lastPage, password, tables, pictureFallback, dpi, sheets, timeout, pictures,
                    ebook, csvFiles, tableFilter);
        }

        public Settings sheets(PdfToXlsx.Sheets how) {
            return new Settings(firstPage, lastPage, password, tables, pictureFallback, figureDpi, how, timeout, pictures,
                    ebook, csvFiles, tableFilter);
        }

        public Settings timeout(Duration limit) {
            return new Settings(firstPage, lastPage, password, tables, pictureFallback, figureDpi, sheets, limit, pictures,
                    ebook, csvFiles, tableFilter);
        }

        public Settings pictures(Pictures how) {
            return new Settings(firstPage, lastPage, password, tables, pictureFallback, figureDpi, sheets, timeout, how,
                    ebook, csvFiles, tableFilter);
        }

        public Settings ebook(EbookOptions how) {
            return new Settings(firstPage, lastPage, password, tables, pictureFallback, figureDpi, sheets, timeout,
                    pictures, how, csvFiles, tableFilter);
        }

        /** Only CSV output reads it: {@code PER_TABLE} makes the CSV a zip with one file per table. */
        public Settings csvFiles(PdfToXlsx.CsvFiles how) {
            return new Settings(firstPage, lastPage, password, tables, pictureFallback, figureDpi, sheets, timeout,
                    pictures, ebook, how, tableFilter);
        }

        public Settings tableFilter(PdfToXlsx.TableFilter how) {
            return new Settings(firstPage, lastPage, password, tables, pictureFallback, figureDpi, sheets, timeout,
                    pictures, ebook, csvFiles, how);
        }

        @Override
        public String toString() {
            return "Settings[pages=" + firstPage + "-" + lastPage + ", password=" + (password == null ? "none" : "***")
                    + ", tables=" + tables + ", pictureFallback=" + pictureFallback + ", figureDpi=" + figureDpi
                    + ", sheets=" + sheets + ", timeout=" + timeout + ", pictures=" + pictures + ", ebook=" + ebook
                    + ", csvFiles=" + csvFiles + ", tableFilter=" + tableFilter + "]";
        }

        PdfToDocx.Options document() {
            return new PdfToDocx.Options(firstPage, lastPage, tables, figureDpi, password, pictureFallback, pictures);
        }

        PdfToPptx.Options slides() {
            return new PdfToPptx.Options(firstPage, lastPage, tables, figureDpi, password, pictureFallback, pictures);
        }

        PdfToXlsx.Options workbook(Format format) {
            return PdfToXlsx.Options.defaults().withPages(firstPage, lastPage).withTables(tables).withPassword(password)
                    .withSheets(sheets).withTableFilter(tableFilter).withTextFallback(pictureFallback)
                    .withCsvFiles(csvFiles)
                    .withFormat(format == Format.ODS ? PdfToXlsx.Format.ODS : format == Format.CSV ? PdfToXlsx.Format.CSV
                            : PdfToXlsx.Format.XLSX);
        }
    }

    public static final class TimedOut extends ConversionTimedOut {
        TimedOut(Duration limit) {
            super("The conversion took longer than " + limit.toMillis() + " ms and was stopped");
        }
    }

    public static final Duration DEFAULT_TIMEOUT = Duration.ofMinutes(5);

    public static final String TOO_DEEP = "The document nests too deeply to convert";

    static volatile long stopMillis = 5_000;

    private static final long STACK_BYTES = 8L << 20;

    private OfficeConvert() {}

    public static void convert(Path pdf, Path out) throws IOException {
        convert(pdf, out, Settings.defaults());
    }

    public static void convert(Path pdf, Path out, Settings settings) throws IOException {
        Format format;
        try {
            format = Format.of(out);
        } catch (IllegalArgumentException e) {
            throw new UnsupportedFormatException(e.getMessage(), e);
        }
        convert(pdf, out, format, settings);
    }

    public static void convert(Path pdf, Path out, Format format, Settings settings) throws IOException {
        Objects.requireNonNull(pdf, "pdf");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(format, "format");
        Objects.requireNonNull(settings, "settings");
        Admission.readmitting(() -> {
            convertOnce(pdf, out, format, settings);
            return null;
        });
    }

    private static void convertOnce(Path pdf, Path out, Format format, Settings settings) throws IOException {
        run(settings.timeout(), () -> {
            switch (format) {
                case DOCX -> PdfToDocx.convert(pdf, out, settings.document());
                case ODT -> PdfToOdt.convert(pdf, out, settings.document());
                case FODT, XML -> PdfToOdt.convertFlat(pdf, out, settings.document());
                case RTF -> PdfToRtf.convert(pdf, out, settings.document());
                case TXT -> PdfToText.convert(pdf, out, settings.document());
                case HTML -> PdfToHtml.convert(pdf, out, settings.document());
                case JSON -> PdfToJson.convert(pdf, out, settings.document());
                case MARKDOWN -> PdfToMarkdown.convert(pdf, out, settings.document());
                case EPUB -> PdfToEpub.convert(pdf, out, settings.document(), settings.ebook());
                case AZW3 -> PdfToAzw3.convert(pdf, out, settings.document(), settings.ebook());
                case PPTX -> PdfToPptx.convert(pdf, out, settings.slides());
                case ODP -> PdfToOdp.convert(pdf, out, settings.slides());
                case XLSX, ODS, CSV -> PdfToXlsx.convertAs(pdf, out, settings.workbook(format));
            }
            return null;
        });
    }

    /** Converts a loaded PDF into the caller's stream, which receives the output only once the conversion succeeded and
     * stays open. On {@link TimedOut} a stopped worker may still read {@code pdf} for a while: do not close or change it
     * then (load a private copy per conversion if the document is shared or reused). */
    public static void convert(PDDocument pdf, OutputStream out, Format format, Settings settings) throws IOException {
        Objects.requireNonNull(pdf, "pdf");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(format, "format");
        Objects.requireNonNull(settings, "settings");
        // The worker writes a private file, so one that outlives the timeout never touches the caller's stream
        Path part = Files.createTempFile("office-convert-", ".part");
        try {
            run(settings.timeout(), () -> {
                try (OutputStream os = new BufferedOutputStream(Files.newOutputStream(part), 1 << 16)) {
                    write(pdf, os, format, settings);
                } finally {
                    if (Thread.currentThread().isInterrupted()) {
                        deleteQuietly(part);
                    }
                }
                return null;
            });
            try {
                Files.copy(part, out);
                out.flush();
            } catch (InterruptedIOException e) {
                // the caller's own stream may have swallowed the interrupt that stopped it; not a socket timeout
                if (e.getClass() == InterruptedIOException.class) {
                    Thread.currentThread().interrupt();
                }
                throw e;
            }
        } finally {
            deleteQuietly(part);
        }
    }

    private static void write(PDDocument pdf, OutputStream out, Format format, Settings settings) throws IOException {
        switch (format) {
            case DOCX -> PdfToDocx.convert(pdf, out, settings.document());
            case ODT -> PdfToOdt.convert(pdf, out, settings.document());
            case FODT, XML -> PdfToOdt.convertFlat(pdf, out, settings.document());
            case RTF -> PdfToRtf.convert(pdf, out, settings.document());
            case TXT -> PdfToText.convert(pdf, out, settings.document());
            case HTML -> PdfToHtml.convert(pdf, out, settings.document());
            case JSON -> PdfToJson.convert(pdf, out, settings.document());
            case MARKDOWN -> PdfToMarkdown.convert(pdf, out, settings.document());
            case EPUB -> PdfToEpub.convert(pdf, out, settings.document(), settings.ebook());
            case AZW3 -> PdfToAzw3.convert(pdf, out, settings.document(), settings.ebook());
            case PPTX -> PdfToPptx.convert(pdf, out, settings.slides());
            case ODP -> PdfToOdp.convert(pdf, out, settings.slides());
            case XLSX, ODS, CSV -> PdfToXlsx.convert(pdf, out, settings.workbook(format));
        }
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // an abandoned worker may still hold it open; it deletes the file itself when it stops
        }
    }

    public static String text(Path pdf) throws IOException {
        return text(pdf, Settings.defaults());
    }

    public static String text(Path pdf, Settings settings) throws IOException {
        Objects.requireNonNull(pdf, "pdf");
        Objects.requireNonNull(settings, "settings");
        return run(settings.timeout(), () -> {
            PdfFiles.stopIfInterrupted();
            try (PDDocument doc = PdfFiles.open(pdf, settings.password())) {
                return PdfToText.text(doc, settings.document());
            } catch (IOException e) {
                throw PdfFiles.interrupted(e);
            }
        });
    }

    /** The heap a conversion of this loaded PDF is likely to need, as the converter admits it: a host may queue or refuse
     * work with it. Conversions wait for this much of the shared budget ({@link Admission#BUDGET_PROPERTY}). */
    public static long memoryEstimate(PDDocument pdf, Format format, Settings settings) {
        Objects.requireNonNull(pdf, "pdf");
        Objects.requireNonNull(format, "format");
        Objects.requireNonNull(settings, "settings");
        float dpi = format == Format.XLSX || format == Format.ODS || format == Format.CSV ? 72f : settings.figureDpi();
        return PdfFootprint.estimate(pdf, settings.firstPage(), settings.lastPage(), dpi);
    }

    /** What a conversion produced: the pages it converted, its warnings in plain words, and whether content of the
     * PDF was left out of the output (a picture that could not be decoded, a page cut short by a limit). */
    public record Result(int pages, List<String> warnings, boolean partial) {

        public Result {
            Objects.requireNonNull(warnings, "warnings");
            warnings = List.copyOf(warnings);
        }
    }

    /** As {@link #convert(Path, Path)}, reporting what the conversion left out instead of only logging it. */
    public static Result convertWithResult(Path pdf, Path out) throws IOException {
        return convertWithResult(pdf, out, Settings.defaults());
    }

    public static Result convertWithResult(Path pdf, Path out, Settings settings) throws IOException {
        Format format;
        try {
            format = Format.of(out);
        } catch (IllegalArgumentException e) {
            throw new UnsupportedFormatException(e.getMessage(), e);
        }
        return convertWithResult(pdf, out, format, settings);
    }

    public static Result convertWithResult(Path pdf, Path out, Format format, Settings settings) throws IOException {
        Objects.requireNonNull(pdf, "pdf");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(format, "format");
        Objects.requireNonNull(settings, "settings");
        try (Warnings.Sink sink = Warnings.open()) {
            Admission.readmitting(() -> {
                sink.reset();
                convertOnce(pdf, out, format, settings);
                return null;
            });
            return new Result(sink.pages(), sink.messages(), sink.partial());
        }
    }

    /** As {@link #convert(PDDocument, OutputStream, Format, Settings)}, reporting what the conversion left out. */
    public static Result convertWithResult(PDDocument pdf, OutputStream out, Format format, Settings settings)
            throws IOException {
        try (Warnings.Sink sink = Warnings.open()) {
            convert(pdf, out, format, settings);
            return new Result(sink.pages(), sink.messages(), sink.partial());
        }
    }

    @FunctionalInterface
    public interface Work<T> {
        T call() throws IOException;
    }

    public static <T> T run(Duration timeout, Work<T> work) throws IOException {
        Objects.requireNonNull(timeout, "timeout");
        Objects.requireNonNull(work, "work");
        RuntimeModules.check();
        long nanos;
        try {
            nanos = timeout.toNanos();
        } catch (ArithmeticException e) {
            nanos = Long.MAX_VALUE;
        }
        // A worker of a thread that already converts carries its ticket, so nested work never waits for a slot
        Admission.Ticket held = Admission.lend();
        AtomicBoolean returned = new AtomicBoolean();
        Runnable giveBack = () -> {
            if (returned.compareAndSet(false, true)) {
                Admission.giveBack(held);
            }
        };
        FutureTask<T> task = new FutureTask<>(() -> {
            try {
                Admission.carry(held);
                return guarded(work);
            } finally {
                giveBack.run();
            }
        });
        Thread worker;
        try {
            worker = Thread.ofPlatform().name("office-convert").daemon().stackSize(STACK_BYTES).start(() -> {
                try {
                    task.run();
                } finally {
                    giveBack.run();
                }
            });
        } catch (RuntimeException | Error e) {
            giveBack.run();
            throw e;
        }
        try {
            return nanos == 0 ? task.get() : task.get(nanos, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            join(worker);
            throw new TimedOut(timeout);
        } catch (InterruptedException e) {
            task.cancel(true);
            join(worker);
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while converting");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException io) {
                throw io;
            }
            if (cause instanceof RuntimeException r) {
                throw r;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new IOException(cause);
        }
    }

    // A conversion stopped for memory, or out of it, fails with one plain reason and leaves the JVM running
    private static <T> T guarded(Work<T> work) throws IOException {
        try {
            return work.call();
        } catch (IOException e) {
            if (stoppedForMemory(e)) {
                throw Admission.NeedsMemory.causedBy(e);
            }
            throw e;
        } catch (RuntimeException e) {
            if (stoppedForMemory(e)) {
                throw Admission.NeedsMemory.causedBy(e);
            }
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("Conversion interrupted");
            }
            String reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            throw new IOException("The document could not be converted: " + reason, e);
        } catch (OutOfMemoryError e) {
            throw Admission.NeedsMemory.causedBy(e);
        } catch (StackOverflowError e) {
            throw new IOException(TOO_DEEP, e);
        }
    }

    private static boolean stoppedForMemory(Throwable e) {
        int depth = 0;
        for (Throwable t = e; t != null && depth++ < 16; t = t.getCause()) {
            if (t instanceof Admission.Stopped || t instanceof OutOfMemoryError) {
                return true;
            }
        }
        return false;
    }

    private static void join(Thread worker) {
        try {
            worker.join(stopMillis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        Admission.abandoned(worker);
    }
}
