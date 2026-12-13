package stirling.software.officeconvert;

import java.io.Closeable;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;

import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.build.DocumentBuilder;
import stirling.software.officeconvert.docx.DocxWriter;
import stirling.software.officeconvert.html.PdfWebFonts;
import stirling.software.officeconvert.extract.PageData;
import stirling.software.officeconvert.extract.PageReader;
import stirling.software.officeconvert.extract.PageSamples;
import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.extract.PdfFootprint;
import stirling.software.officeconvert.extract.StreamGuard;
import stirling.software.officeconvert.extract.Warnings;
import stirling.software.officeconvert.jpx.JpxImageIO;
import stirling.software.officeconvert.layout.DocStats;
import stirling.software.officeconvert.layout.FallbackPage;
import stirling.software.officeconvert.layout.LayoutDump;
import stirling.software.officeconvert.layout.LineBuilder;
import stirling.software.officeconvert.layout.OcrText;
import stirling.software.officeconvert.layout.PageAnalyzer;
import stirling.software.officeconvert.layout.PageLayout;
import stirling.software.officeconvert.memory.Admission;

public final class PdfToDocx {

    private static final Log LOG = LogFactory.getLog(PdfToDocx.class);

    private static final int CACHE_BUDGET = 60_000;

    // Page-walk probes for tests: pages read from the PDF (both passes), pages the statistics pass
    // read, pages kept from that pass, and pages of the second pass served from the kept pages.
    static final AtomicLong PAGES_READ = new AtomicLong();

    static final AtomicLong SAMPLED_READ = new AtomicLong();

    static final AtomicLong SAMPLED_CACHED = new AtomicLong();

    static final AtomicLong CACHED_REUSED = new AtomicLong();

    public record Options(int firstPage, int lastPage, boolean tables, float figureDpi, String password,
            boolean pictureFallback, Pictures pictures) {

        public Options(int firstPage, int lastPage, boolean tables, float figureDpi, String password) {
            this(firstPage, lastPage, tables, figureDpi, password, false);
        }

        public Options(int firstPage, int lastPage, boolean tables, float figureDpi, String password,
                boolean pictureFallback) {
            this(firstPage, lastPage, tables, figureDpi, password, pictureFallback, Pictures.COMPACT);
        }

        public static Options defaults() {
            return new Options(0, 0, true, 150f, null, false, Pictures.COMPACT);
        }

        public Options {
            Objects.requireNonNull(pictures, "pictures");
            if (firstPage < 0 || lastPage < 0) {
                throw new IllegalArgumentException("Page numbers are 1-based, or 0 for the first or last page");
            }
            if (firstPage > 0 && lastPage > 0 && lastPage < firstPage) {
                throw new IllegalArgumentException("The page range ends before it starts: " + firstPage + "-" + lastPage);
            }
            if (!(figureDpi >= 36 && figureDpi <= 600)) {
                throw new IllegalArgumentException("figureDpi must be between 36 and 600, was " + figureDpi);
            }
        }

        public Options withPictureFallback(boolean on) {
            return new Options(firstPage, lastPage, tables, figureDpi, password, on, pictures);
        }

        public Options withPictures(Pictures how) {
            return new Options(firstPage, lastPage, tables, figureDpi, password, pictureFallback, how);
        }

        @Override
        public String toString() {
            return "Options[pages=" + firstPage + "-" + lastPage + ", tables=" + tables + ", figureDpi=" + figureDpi
                    + ", password=" + (password == null ? "none" : "***") + ", pictureFallback=" + pictureFallback
                    + ", pictures=" + pictures + "]";
        }
    }

    private PdfToDocx() {}

    @FunctionalInterface
    interface WriterFactory<W extends DocSink & Closeable> {
        W open(OutputStream out) throws IOException;

        default boolean keepsSlantedText() {
            return false;
        }
    }

    static <W extends DocSink & Closeable> WriterFactory<W> textOnly(WriterFactory<W> format) {
        return new WriterFactory<>() {
            @Override
            public W open(OutputStream out) throws IOException {
                return format.open(out);
            }

            @Override
            public boolean keepsSlantedText() {
                return true;
            }
        };
    }

    public static void convert(Path pdf, Path docx, Options options) throws IOException {
        Admission.readmitting(() -> {
            convertOnce(pdf, docx, options);
            return null;
        });
    }

    private static void convertOnce(Path pdf, Path docx, Options options) throws IOException {
        convertWithDocument(pdf, docx, options, doc -> out -> new DocxWriter(out, PdfWebFonts.of(doc, options.firstPage(),
                options.lastPage())));
    }

    static <W extends DocSink & Closeable> void convert(Path pdf, Path target, Options options, WriterFactory<W> format)
            throws IOException {
        convertWithDocument(pdf, target, options, doc -> format);
    }

    static <W extends DocSink & Closeable> void convertWithDocument(Path pdf, Path target, Options options,
            Function<PDDocument, WriterFactory<W>> format) throws IOException {
        Objects.requireNonNull(pdf, "pdf");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(options, "options");
        PdfFiles.stopIfInterrupted();
        PdfFiles.writeThenMove(target, ".office-convert-", part -> {
            try (PDDocument doc = PdfFiles.open(pdf, options.password());
                    OutputStream out = Files.newOutputStream(part)) {
                convert(doc, out, options, format.apply(doc));
            }
            return null;
        });
    }

    public static void convert(PDDocument doc, OutputStream out, Options options) throws IOException {
        convert(doc, out, options, o -> new DocxWriter(o, PdfWebFonts.of(doc, options.firstPage(), options.lastPage())));
    }

    static <W extends DocSink & Closeable> void convert(PDDocument doc, OutputStream out, Options options,
            WriterFactory<W> format) throws IOException {
        Objects.requireNonNull(doc, "doc");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(options, "options");
        PdfFiles.checkOpen(doc);
        JpxImageIO.install();
        PdfFiles.stopIfInterrupted();
        Admission.Ticket ticket = Admission.jvm().enter(
                PdfFootprint.estimate(doc, options.firstPage(), options.lastPage(), options.figureDpi()));
        try {
            write(doc, out, options, format);
        } catch (RuntimeException e) {
            throw new IOException("Conversion failed: " + e.getMessage(), e);
        } finally {
            ticket.close();
        }
    }

    private static <W extends DocSink & Closeable> void write(PDDocument doc, OutputStream out, Options options,
            WriterFactory<W> format) throws IOException {
        StreamGuard.check(doc);
        int[] range = PdfFiles.pageRange(doc.getNumberOfPages(), options.firstPage(), options.lastPage());
        int first = range[0];
        int last = range[1];
        PageReader reader = new PageReader(doc);
        if (format.keepsSlantedText()) {
            reader.keepSlantedText();
        }

        DocStats stats = new DocStats();
        // Sampled pages are kept (within a bounded weight) and serve the second pass, so a page the
        // statistics pass already read is not read, parsed and built a second time. A short
        // document sampled every page; a long one samples a bounded set, kept under the same budget.
        Map<Integer, PageData> cache = new HashMap<>();
        int count = last - first + 1;
        int[] cacheWeight = {0};
        boolean fallback = options.pictureFallback();
        for (int[] run : sampleRuns(first, last)) {
            readPages(reader, run[0], run[1], page -> {
                PAGES_READ.incrementAndGet();
                SAMPLED_READ.incrementAndGet();
                stopIfInterrupted();
                try {
                    stats.add(page, LineBuilder.build(OcrText.pageGlyphs(page)));
                } catch (RuntimeException | StackOverflowError e) {
                    if (!fallback) {
                        throw new IOException("Page " + (page.index() + 1) + " could not be converted", e);
                    }
                    Warnings.note(LOG, "Page " + (page.index() + 1) + " left out of the document statistics", e);
                }
                if (cacheWeight[0] + weight(page) <= CACHE_BUDGET) {
                    cache.put(page.index(), page);
                    cacheWeight[0] += weight(page);
                    SAMPLED_CACHED.incrementAndGet();
                }
            }, fallback ? page -> { } : null);
        }
        stats.finish(count);

        try (W writer = format.open(out)) {
            boolean hyphenated = autoHyphenated(doc) || stats.autoHyphenated();
            DocumentBuilder builder =
                    new DocumentBuilder(doc, stats, writer, options.figureDpi(), hyphenated, options.pictures());
            PageAnalyzer analyzer = new PageAnalyzer(stats, options.tables(), true, true);
            PageReader.PageConsumer consume = page -> {
                stopIfInterrupted();
                var toDisplay = PageReader.displayTransform(reader.cropBox(page.index()), page.direction());
                PageLayout layout;
                try {
                    layout = analyzer.analyze(page);
                } catch (RuntimeException | StackOverflowError e) {
                    layout = pictureOf(page, e, fallback);
                }
                if (LOG.isDebugEnabled()) {
                    LOG.debug(LayoutDump.dump(layout));
                }
                try {
                    builder.page(layout, toDisplay);
                } catch (RuntimeException | StackOverflowError e) {
                    builder.page(pictureOf(page, e, fallback), toDisplay);
                }
            };
            PageReader.PageConsumer unreadable =
                    fallback ? page -> builder.page(FallbackPage.of(page), PageReader.displayTransform(
                            reader.cropBox(page.index()), 0)) : null;
            PageReader.PageConsumer read = page -> {
                PAGES_READ.incrementAndGet();
                consume.accept(page);
            };
            int pageAt = first;
            while (pageAt <= last) {
                PageData cached = cache.remove(pageAt);
                if (cached != null) {
                    CACHED_REUSED.incrementAndGet();
                    consume.accept(cached);
                    pageAt++;
                } else {
                    int runEnd = pageAt;
                    while (runEnd < last && !cache.containsKey(runEnd + 1)) {
                        runEnd++;
                    }
                    readPages(reader, pageAt, runEnd, read, unreadable);
                    pageAt = runEnd + 1;
                }
            }
            PDDocumentInformation info = doc.getDocumentInformation();
            builder.finish(info == null ? null : PdfFiles.property(info.getTitle()), info == null ? null : PdfFiles.property(info.getAuthor()));
        }
    }

    private static PageLayout pictureOf(PageData page, Throwable e, boolean fallback) throws IOException {
        if (!fallback) {
            throw new IOException("Page " + (page.index() + 1) + " could not be converted", e);
        }
        Warnings.note(LOG, "Page " + (page.index() + 1) + " could not be converted; kept as a picture", e);
        return FallbackPage.of(page);
    }

    private static void stopIfInterrupted() throws InterruptedIOException {
        PdfFiles.stopIfInterrupted();
    }

    private static int weight(PageData page) {
        var g = page.graphics();
        return page.glyphs().size() + page.hidden().size() + page.rotated().size()
                + g.rules().size() + g.fills().size() + g.images().size() + g.marks().size();
    }

    private static void readPages(PageReader reader, int first, int last, PageReader.PageConsumer consumer,
            PageReader.PageConsumer onUnreadable) throws IOException {
        int from = first;
        while (from <= last) {
            int[] reading = {from};
            boolean[] consuming = {false};
            try {
                reader.read(from, last, true, page -> {
                    consuming[0] = true;
                    consumer.accept(page);
                    consuming[0] = false;
                    reading[0] = page.index() + 1;
                });
                return;
            } catch (IOException | RuntimeException | StackOverflowError e) {
                if (consuming[0] || e instanceof InterruptedIOException) {
                    throw e;
                }
                if (onUnreadable == null) {
                    throw new IOException("Page " + (reading[0] + 1) + " could not be read", e);
                }
                Warnings.note(LOG, "Page " + (reading[0] + 1) + " could not be read; kept as a picture", e);
                onUnreadable.accept(reader.unreadable(reading[0]));
                from = reading[0] + 1;
            }
        }
    }

    static List<int[]> sampleRuns(int first, int last) {
        return PageSamples.runs(first, last);
    }

    private static boolean autoHyphenated(PDDocument doc) {
        PDDocumentInformation info = doc.getDocumentInformation();
        if (info == null) {
            return false;
        }
        String s = ((info.getProducer() == null ? "" : info.getProducer()) + " "
                        + (info.getCreator() == null ? "" : info.getCreator()))
                .toLowerCase(Locale.ROOT);
        for (String k : new String[] {"tex", "indesign", "quark", "framemaker", "scribus", "arbortext", "dvipdf", "xsl"}) {
            if (s.contains(k)) {
                return true;
            }
        }
        return false;
    }
}
