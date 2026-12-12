package stirling.software.officeconvert.app;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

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
import stirling.software.officeconvert.PdfToText;
import stirling.software.officeconvert.PdfToXlsx;
import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.legacy.PdfToPpt;
import stirling.software.officeconvert.memory.Admission;
import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.crypt.Passwords;

final class ConvertHandler implements HttpHandler, AutoCloseable {

    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    @FunctionalInterface
    private interface Converter {
        void convert(Path pdf, Path out, Choices choices) throws IOException;
    }

    private record Choices(PdfToDocx.Options options, PdfToXlsx.Sheets sheets) {}

    private record Target(String type, Converter converter) {}

    private record Done(String note, int pages, List<String> warnings) {}

    @FunctionalInterface
    private interface Work {
        Done run() throws Exception;
    }

    private enum Input { PDF, OFFICE, TEXT }

    private static final String PDF = "application/pdf";

    private static final int MAX_WARNINGS = 20;

    private static final String FORMATS = "docx, odt, fodt, xml, rtf, txt, html, json, md, epub, azw3, pptx, odp, ppt,"
            + " xlsx or ods";

    private static final Map<String, Target> TARGETS = Map.ofEntries(
            Map.entry("docx", new Target(DOCX, (pdf, out, c) -> PdfToDocx.convert(pdf, out, c.options()))),
            Map.entry("odt", new Target("application/vnd.oasis.opendocument.text",
                    (pdf, out, c) -> PdfToOdt.convert(pdf, out, c.options()))),
            Map.entry("fodt", new Target("application/vnd.oasis.opendocument.text-flat-xml",
                    (pdf, out, c) -> PdfToOdt.convertFlat(pdf, out, c.options()))),
            Map.entry("xml", new Target("application/xml", (pdf, out, c) -> PdfToOdt.convertFlat(pdf, out, c.options()))),
            Map.entry("rtf", new Target("application/rtf", (pdf, out, c) -> PdfToRtf.convert(pdf, out, c.options()))),
            Map.entry("txt", new Target("text/plain; charset=utf-8", (pdf, out, c) -> PdfToText.convert(pdf, out, c.options()))),
            Map.entry("html", new Target("text/html; charset=utf-8", (pdf, out, c) -> PdfToHtml.convert(pdf, out, c.options()))),
            Map.entry("json", new Target("application/json", (pdf, out, c) -> PdfToJson.convert(pdf, out, c.options()))),
            Map.entry("md", new Target("text/markdown; charset=utf-8",
                    (pdf, out, c) -> PdfToMarkdown.convert(pdf, out, c.options()))),
            Map.entry("epub", new Target("application/epub+zip",
                    (pdf, out, c) -> PdfToEpub.convert(pdf, out, c.options(), EbookOptions.defaults()))),
            Map.entry("azw3", new Target("application/vnd.amazon.ebook",
                    (pdf, out, c) -> PdfToAzw3.convert(pdf, out, c.options(), EbookOptions.defaults()))),
            Map.entry("pptx", new Target("application/vnd.openxmlformats-officedocument.presentationml.presentation",
                    (pdf, out, c) -> PdfToPptx.convert(pdf, out, slides(c.options())))),
            Map.entry("odp", new Target("application/vnd.oasis.opendocument.presentation",
                    (pdf, out, c) -> PdfToOdp.convert(pdf, out, slides(c.options())))),
            Map.entry("ppt", new Target("application/vnd.ms-powerpoint",
                    (pdf, out, c) -> PdfToPpt.convert(pdf, out, slides(c.options())))),
            Map.entry("xlsx", new Target("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    (pdf, out, c) -> PdfToXlsx.convert(pdf, out, sheets(c)))),
            Map.entry("ods", new Target("application/vnd.oasis.opendocument.spreadsheet",
                    (pdf, out, c) -> PdfToXlsx.convert(pdf, out, sheets(c).withFormat(PdfToXlsx.Format.ODS)))),
            Map.entry("csv", new Target("text/csv; charset=utf-8",
                    (pdf, out, c) -> PdfToXlsx.convert(pdf, out, sheets(c).withFormat(PdfToXlsx.Format.CSV)))));

    private static PdfToPptx.Options slides(PdfToDocx.Options o) {
        return new PdfToPptx.Options(o.firstPage(), o.lastPage(), o.tables(), o.figureDpi(), o.password(), o.pictureFallback(),
                o.pictures());
    }

    private static PdfToXlsx.Options sheets(Choices c) {
        PdfToDocx.Options o = c.options();
        return PdfToXlsx.Options.defaults().withPages(o.firstPage(), o.lastPage()).withTables(o.tables())
                .withPassword(o.password()).withSheets(c.sheets()).withTextFallback(o.pictureFallback());
    }

    private static final long STOP_WAIT_MILLIS = 5_000;

    private static final String BUSY = "The converter is busy right now. Please try again in a minute.";

    private static final Refusal CLIENT_STUCK = new Refusal(429, "busy",
            "A file you sent earlier is still being stopped. Please try again later.");

    private static final Refusal REFUSED = new Refusal(422, "refused",
            "This file could not be stopped when it ran out of time before, so it is refused.");

    private final Limits limits;
    private final Semaphore slots;
    private final LibreOffice libreOffice;
    private final Semaphore officeSlots;
    private final AtomicInteger admitted = new AtomicInteger();
    private final StuckJobs stuck = new StuckJobs();
    private final WorkDir work;
    private final AtomicLong stored = new AtomicLong();
    private final AtomicInteger jobs = new AtomicInteger();
    private final Map<String, Integer> clients = new ConcurrentHashMap<>();
    private final ExecutorService workers = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "convert");
        t.setDaemon(true);
        return t;
    });

    ConvertHandler(Limits limits, LibreOffice libreOffice) throws IOException {
        this(limits, libreOffice, WorkDir.open());
    }

    ConvertHandler(Limits limits, LibreOffice libreOffice, WorkDir work) {
        this.limits = limits;
        this.work = work;
        this.slots = new Semaphore(limits.concurrent(), true);
        this.libreOffice = libreOffice;
        this.officeSlots = new Semaphore(libreOffice == null ? 0 : libreOffice.slots(), true);
    }

    private int capacity() {
        return limits.concurrent() + limits.queue() + (libreOffice == null ? 0 : libreOffice.slots());
    }

    static final class Refusal extends Exception {
        final int status;
        final String code;

        Refusal(int status, String code, String message) {
            super(message, null, false, false);
            this.status = status;
            this.code = code;
        }
    }

    private final class Job {
        final Path dir;
        final Path upload;
        Path input;
        String name;
        private final String client;
        private String digest;
        private long bytes;
        private boolean converting;
        private boolean requestDone;
        private boolean markedStuck;

        Job(Path dir, String client) {
            this.dir = dir;
            this.upload = dir.resolve("upload");
            this.client = client;
            jobs.incrementAndGet();
        }

        synchronized void stored(long n) {
            bytes += n;
        }

        synchronized long size() {
            return bytes;
        }

        synchronized void started() {
            converting = true;
        }

        synchronized boolean markStuck() {
            if (!converting) {
                return false;
            }
            markedStuck = true;
            stuck.stuck(client, digest);
            return true;
        }

        synchronized void conversionEnded() {
            converting = false;
            if (markedStuck) {
                stuck.ended(client, digest);
                markedStuck = false;
            }
            if (requestDone) {
                clean();
            }
        }

        synchronized void requestEnded() {
            requestDone = true;
            if (!converting) {
                clean();
            }
        }

        private void clean() {
            stored.addAndGet(-bytes);
            bytes = 0;
            WorkDir.delete(dir);
            leave(client);
            jobs.decrementAndGet();
        }
    }

    boolean healthy() {
        return stuck.count() < limits.concurrent();
    }

    @Override
    public void close() {
        close(Duration.ZERO);
    }

    void close(Duration grace) {
        workers.shutdown();
        long until = System.nanoTime() + grace.toNanos();
        while (jobs.get() > 0 && System.nanoTime() < until) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (jobs.get() == 0) {
            work.close();
        } else {
            System.out.println(jobs.get() + " conversion(s) still running at shutdown; their uploads are deleted on the next start");
        }
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try (ex) {
            if (!"POST".equals(ex.getRequestMethod())) {
                ex.getResponseHeaders().set("Allow", "POST");
                ex.sendResponseHeaders(405, -1);
                return;
            }
            long start = System.nanoTime();
            String client = client(ex);
            if (stuck.holds(client)) {
                fail(ex, CLIENT_STUCK.status, CLIENT_STUCK.code, CLIENT_STUCK.getMessage());
                log(start, 0, "client-stuck");
                return;
            }
            if (!enter(client)) {
                fail(ex, 429, "busy", "Several of your conversions are running already. Please wait for one to finish.");
                log(start, 0, "client-limit");
                return;
            }
            Job job = null;
            String outcome = "ok";
            try {
                Map<String, String> q = query(ex);
                String format = format(q.get("format"));
                if (format != null && !"pdf".equals(format) && !TARGETS.containsKey(format)) {
                    throw new Refusal(422, "format", "This demo converts a PDF to " + FORMATS
                            + ", and a Word, PowerPoint or Excel document to pdf.");
                }
                boolean office = office(q.getOrDefault("engine", "ours"));
                declaredSize(ex.getRequestHeaders());
                if (admitted.get() >= capacity()) {
                    throw new Refusal(503, "busy", BUSY);
                }
                Job current = new Job(work.newJob(), client);
                job = current;
                current.name = uploadName(q.get("name"));
                Input input = receive(ex.getRequestBody(), current);
                if (stuck.refused(current.digest)) {
                    throw REFUSED;
                }
                if (input == Input.PDF) {
                    String target = format == null ? "docx" : format;
                    if ("pdf".equals(target)) {
                        throw new Refusal(422, "format", "This file is a PDF already. Pick " + FORMATS + ".");
                    }
                    supported(office, target);
                    current.input = Files.move(current.upload, current.dir.resolve("in.pdf"));
                    Path out = current.dir.resolve("out." + target);
                    String password = ex.getRequestHeaders().getFirst("X-Pdf-Password");
                    Done done = convert(current, office, true, () -> fromPdf(current, out, target, office, q, password));
                    ex.getResponseHeaders().set("X-Engine", office ? "libreoffice" : "ours");
                    send(ex, out, TARGETS.get(target).type(), target, done, start);
                } else {
                    if (format != null && !"pdf".equals(format)) {
                        throw new Refusal(422, "format", "Word, PowerPoint and Excel documents convert to pdf here.");
                    }
                    String ext = input == Input.TEXT ? OfficeFiles.textExtension(current.name)
                            : officeType(current.upload, current.name);
                    current.input = Files.move(current.upload, current.dir.resolve("in." + ext));
                    Path out = current.dir.resolve("out.pdf");
                    String password = ex.getRequestHeaders().getFirst("X-Pdf-Password");
                    Done done = convert(current, office, false, () -> toPdf(current, out, office, password));
                    ex.getResponseHeaders().set("X-Engine", office ? "libreoffice" : "ours");
                    ex.getResponseHeaders().set("X-Input", ext);
                    send(ex, out, PDF, "pdf", done, start);
                }
            } catch (Refusal r) {
                outcome = r.code;
                fail(ex, r.status, r.code, r.getMessage());
            } catch (IOException e) {
                outcome = "aborted";
                throw e;
            } catch (RuntimeException e) {
                outcome = "error";
                System.out.println("Request failed: " + e);
                if (ex.getResponseCode() == -1) {
                    fail(ex, 500, "error", "The converter failed on this request.");
                }
            } finally {
                long size = job == null ? 0 : job.size();
                if (job == null) {
                    leave(client);
                } else {
                    job.requestEnded();
                }
                log(start, size, outcome);
            }
        }
    }

    private static String format(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT).replaceFirst("^\\.", "");
    }

    private static String uploadName(String name) throws Refusal {
        if (name != null && name.chars().anyMatch(c -> c < 0x20 || c == 0x7f)) {
            throw new Refusal(400, "name", "The file name could not be read.");
        }
        return name;
    }

        private static void log(long start, long size, String outcome) {
        System.out.printf("%s convert %.1f MB in %d ms: %s%n", LocalTime.now().truncatedTo(ChronoUnit.SECONDS),
                size / 1048576.0, (System.nanoTime() - start) / 1_000_000, outcome);
    }

    private String client(HttpExchange ex) {
        if (limits.clientIpHeader() != null) {
            String v = ex.getRequestHeaders().getFirst(limits.clientIpHeader());
            if (v != null && !v.isBlank()) {
                String last = v.substring(v.lastIndexOf(',') + 1).strip();
                return last.length() > 64 ? last.substring(0, 64) : last;
            }
        }
        return ex.getRemoteAddress().getAddress().getHostAddress();
    }

    private boolean enter(String client) {
        if (limits.clientLimit() <= 0) {
            return true;
        }
        boolean[] ok = {false};
        clients.compute(client, (k, n) -> {
            int now = n == null ? 0 : n;
            if (now >= limits.clientLimit()) {
                return n;
            }
            ok[0] = true;
            return now + 1;
        });
        return ok[0];
    }

    private void leave(String client) {
        if (limits.clientLimit() > 0) {
            clients.computeIfPresent(client, (k, n) -> n <= 1 ? null : n - 1);
        }
    }

    private void declaredSize(Headers h) throws Refusal {
        String length = h.getFirst("Content-Length");
        if (length == null) {
            return;
        }
        try {
            if (Long.parseLong(length.strip()) > limits.maxUploadBytes()) {
                throw tooLarge();
            }
        } catch (NumberFormatException e) {
            throw new Refusal(400, "length", "The upload's length is not a number.");
        }
    }

    private Refusal tooLarge() {
        return new Refusal(413, "size", "The file is larger than the " + limits.maxUploadMb() + " MB this demo accepts.");
    }

    private boolean office(String engine) throws Refusal {
        switch (engine) {
            case "ours" -> {
                return false;
            }
            case "libreoffice", "lo" -> {
                if (libreOffice == null) {
                    throw new Refusal(422, "engine", "LibreOffice is not installed on this server.");
                }
                return true;
            }
            default -> throw new Refusal(422, "engine", "The engine is ours or libreoffice.");
        }
    }

    private static void supported(boolean office, String format) throws Refusal {
        if (office && !LibreOffice.converts(format)) {
            throw new Refusal(422, "engine", "LibreOffice cannot convert a PDF to " + format + ".");
        }
    }

    private static String officeType(Path upload, String name) throws Refusal {
        try {
            return OfficeFiles.extension(upload, name);
        } catch (OfficeFiles.Unsupported e) {
            throw new Refusal(415, "type", e.getMessage());
        } catch (IOException e) {
            throw new Refusal(422, e.getMessage().startsWith("This document is damaged") ? "damaged" : "type", e.getMessage());
        }
    }

    private Done fromPdf(Job job, Path out, String format, boolean office, Map<String, String> q, String password)
            throws IOException, Refusal {
        String[] note = new String[1];
        PdfToDocx.Options options = options(job.input, q, password, note);
        PdfToXlsx.Sheets sheets = sheets(q.getOrDefault("sheets", "page"));
        if (office) {
            convertWithLibreOffice(job, out, format, options);
        } else {
            TARGETS.get(format).converter().convert(job.input, out, new Choices(options, sheets));
        }
        return new Done(note[0], 0, List.of());
    }

    private Done toPdf(Job job, Path out, boolean office, String password) throws IOException, Refusal {
        int cap = limits.maxPages() > 0 ? limits.maxPages() : OfficeToPdf.Options.DEFAULT_MAX_PAGES;
        String capped = "this demo converts up to " + cap + " pages at a time";
        if (office) {
            libreOffice.toPdf(job.input, out, cap, job.dir);
            int pages = PdfFiles.pageCount(out, null);
            return new Done(pages >= cap ? "The PDF may stop at page " + cap + ": " + capped + "." : null, pages, List.of());
        }
        OfficeToPdf.Options options = OfficeToPdf.Options.defaults().maxPages(cap)
                .timeout(Duration.ofSeconds(limits.timeoutSeconds()))
                .displayName(job.name).password(password == null || password.isEmpty() ? null : password);
        try {
            OfficeToPdf.Result r = OfficeToPdf.convert(job.input, out, options);
            String note = r.pageLimitReached() ? "Converted the first " + cap + " pages: " + capped + "."
                    : r.truncated() ? "A damaged part of the document was left out." : null;
            return new Done(note, r.pages(), r.warnings());
        } catch (InterruptedIOException e) {
            throw e;
        } catch (OfficeToPdf.TimedOut e) {
            throw timedOut(false);
        } catch (Passwords.Refused e) {
            throw new Refusal(422, "password", Passwords.PROTECTED.equals(e.getMessage())
                    ? "This document is password protected. Enter its password under Options and try again."
                    : e.getMessage());
        } catch (IOException e) {
            throw new Refusal(422, "convert", plain(e.getMessage()));
        }
    }

    static String plain(String message) {
        String m = message == null || message.isBlank() ? "This document could not be converted." : message.strip();
        m = m.replaceAll("(?:[a-z]\\w*\\.)+[A-Z]\\w*(?:\\$\\w+)*: ", "");
        int line = m.indexOf('\n');
        m = line < 0 ? m : m.substring(0, line);
        return m.length() > 400 ? m.substring(0, 400) + "..." : m;
    }

    private Done convert(Job job, boolean office, boolean pdf, Work task) throws Refusal {
        if (admitted.incrementAndGet() > capacity()) {
            admitted.decrementAndGet();
            throw new Refusal(503, "busy", BUSY);
        }
        Semaphore gate = office ? officeSlots : slots;
        boolean slot = false;
        try {
            slot = gate.tryAcquire(limits.queueWaitSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (!slot) {
                admitted.decrementAndGet();
            }
        }
        if (!slot) {
            throw new Refusal(503, "busy", BUSY);
        }
        if (stuck.holds(job.client) || stuck.refused(job.digest)) {
            gate.release();
            admitted.decrementAndGet();
            throw stuck.holds(job.client) ? CLIENT_STUCK : REFUSED;
        }
        job.started();
        Worker<Done> work = new Worker<>(task::run, () -> {
            gate.release();
            admitted.decrementAndGet();
            job.conversionEnded();
        });
        try {
            work.start(workers);
        } catch (RejectedExecutionException e) {
            work.stop(0, TimeUnit.SECONDS);
            throw new Refusal(503, "busy", BUSY);
        }
        try {
            return work.await(limits.timeoutSeconds(), TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            if (!work.stop(STOP_WAIT_MILLIS, TimeUnit.MILLISECONDS) && !office && job.markStuck()) {
                stuckConversion();
            }
            throw timedOut(pdf);
        } catch (InterruptedException e) {
            work.stop(0, TimeUnit.SECONDS);
            Thread.currentThread().interrupt();
            throw new Refusal(503, "busy", "The server is shutting down.");
        } catch (ExecutionException e) {
            throw e.getCause() instanceof OfficeToPdf.TimedOut ? timedOut(pdf) : refusal(e.getCause());
        }
    }

    private Refusal timedOut(boolean pdf) {
        return new Refusal(504, "timeout", pdf ? "This PDF took longer than the " + limits.timeoutSeconds()
                + " seconds this demo allows. Try a page range under Options."
                : "This document took longer than the " + limits.timeoutSeconds() + " seconds this demo allows.");
    }

    private void stuckConversion() {
        System.out.println("A conversion did not stop after its timeout; " + stuck.count() + " of " + limits.concurrent()
                + " slots are held by stuck conversions");
        if (!healthy() && limits.exitWhenStuck()) {
            System.out.println("Every conversion slot is stuck: exiting so the service can be restarted");
            Thread.ofPlatform().daemon().start(() -> {
                try {
                    Thread.sleep(1_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                System.exit(3);
            });
        }
    }

    private PdfToDocx.Options options(Path pdf, Map<String, String> q, String password, String[] note) throws Refusal {
        int first = 0;
        int last = 0;
        String pages = q.getOrDefault("pages", "").strip();
        if (!pages.isEmpty()) {
            if (!pages.matches("\\d{0,9}\\s*(-\\s*\\d{0,9})?")) {
                throw new Refusal(422, "pages", "Pages should be a range like 2-5, or a single page like 3.");
            }
            String[] ab = pages.split("-", -1);
            first = ab[0].isBlank() ? 0 : Integer.parseInt(ab[0].strip());
            last = ab.length < 2 ? first : ab[1].isBlank() ? 0 : Integer.parseInt(ab[1].strip());
            if (last != 0 && first > last) {
                throw new Refusal(422, "pages", "The page range ends before it starts.");
            }
        }
        if (limits.maxPages() > 0) {
            int total = PdfFiles.pageCount(pdf, password);
            int from = Math.max(1, first);
            int to = last == 0 ? total : last;
            if (to > 0 && to - from + 1 > limits.maxPages()) {
                last = from + limits.maxPages() - 1;
                first = from;
                note[0] = "Converted pages " + first + "-" + last + (total > 0 ? " of " + total : "")
                        + ": this demo converts up to " + limits.maxPages() + " pages at a time.";
            }
        }
        boolean blank = password == null || password.isEmpty();
        return new PdfToDocx.Options(first, last, !"0".equals(q.get("tables")), 150f, blank ? null : password,
                "1".equals(q.get("fallback")), pictures(q.getOrDefault("pictures", "compact")));
    }

    private static Pictures pictures(String value) throws Refusal {
        try {
            return Pictures.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Refusal(422, "pictures", "Pictures are compact or lossless.");
        }
    }

    private static PdfToXlsx.Sheets sheets(String value) throws Refusal {
        try {
            return PdfToXlsx.Sheets.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Refusal(422, "sheets", "Sheets are page, table or single.");
        }
    }

    private void convertWithLibreOffice(Job job, Path out, String format, PdfToDocx.Options options) throws IOException {
        try {
            libreOffice.convert(forLibreOffice(job.input, options, job.dir), out, format, job.dir);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException e) {
            PdfFiles.open(job.input, options.password()).close();
            throw e;
        }
    }

    private static Path forLibreOffice(Path pdf, PdfToDocx.Options o, Path dir) throws IOException {
        if (o.firstPage() == 0 && o.lastPage() == 0 && o.password() == null) {
            return pdf;
        }
        Path trimmed = dir.resolve("pages.pdf");
        try (PDDocument doc = PdfFiles.open(pdf, o.password()); PDDocument part = new PDDocument()) {
            int[] range = PdfFiles.pageRange(doc.getNumberOfPages(), o.firstPage(), o.lastPage());
            for (int i = range[0]; i <= range[1]; i++) {
                part.importPage(doc.getPage(i));
            }
            part.save(trimmed.toFile());
        }
        return trimmed;
    }

    static Refusal refusal(Throwable e) {
        if (e instanceof Refusal r) {
            return r;
        }
        if (e instanceof Admission.Busy) {
            return new Refusal(503, "busy", BUSY);
        }
        if (e instanceof Admission.TooLarge) {
            return new Refusal(413, "memory", "This file needs more memory to convert than this server allows.");
        }
        if (e instanceof Admission.NeedsMemory) {
            return new Refusal(503, "memory", "The server is short of memory right now. Please try again in a minute.");
        }
        if (e instanceof InvalidPasswordException) {
            return new Refusal(422, "password", "This PDF is password protected. Enter its password under Options and try again.");
        }
        if (e instanceof OutOfMemoryError) {
            return new Refusal(422, "memory", "This PDF needs more memory than this demo has. Try a page range under Options.");
        }
        String message = e instanceof IOException ? e.getMessage() : null;
        if (message != null && message.startsWith("The PDF could not be opened")) {
            return new Refusal(422, "damaged", "This PDF is damaged or incomplete, so it could not be opened.");
        }
        if (message != null && (message.matches("Page \\d+ could not be (converted|read)")
                || message.matches("Page \\d+ is past the end of this \\d+-page PDF") || message.equals("The PDF has no pages")
                || message.startsWith("This PDF is encrypted with a certificate") || message.startsWith("LibreOffice could not"))) {
            return new Refusal(422, "convert", message);
        }
        System.out.println("Conversion failed: " + e);
        return new Refusal(500, "error", "Something went wrong converting this file.");
    }

    private Input receive(InputStream body, Job job) throws IOException, Refusal {
        MessageDigest sha = sha256();
        try (InputStream in = body; OutputStream out = Files.newOutputStream(job.upload)) {
            byte[] head = in.readNBytes(1024);
            if (head.length == 0) {
                throw new Refusal(400, "empty", "The file is empty.");
            }
            Input input = kind(head, job.name);
            keep(job, head.length);
            out.write(head);
            sha.update(head);
            long total = head.length;
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) {
                total += n;
                if (total > limits.maxUploadBytes()) {
                    throw tooLarge();
                }
                keep(job, n);
                out.write(buf, 0, n);
                sha.update(buf, 0, n);
            }
            job.digest = HexFormat.of().formatHex(sha.digest());
            return input;
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Input kind(byte[] head, String name) throws Refusal {
        if (starts(head, 0x50, 0x4b, 0x03, 0x04) || starts(head, 0xd0, 0xcf, 0x11, 0xe0)) {
            // A package whose first 1024 bytes also carry a PDF header is a polyglot: it must not enter
            // either conversion route (ours or LibreOffice's) as an innocent office document.
            if (pdfHeader(head)) {
                throw new Refusal(422, "type", "The file is both a PDF and a ZIP or legacy Office package"
                        + " (a polyglot), so it is not converted as either one alone.");
            }
            return Input.OFFICE;
        }
        if (new String(head, StandardCharsets.ISO_8859_1).contains("%PDF-")) {
            return Input.PDF;
        }
        if (OfficeFiles.textExtension(name) != null) {
            return Input.TEXT;
        }
        if (name != null && OfficeToPdf.Format.recognises(Path.of("x" + name.substring(Math.max(0, name.lastIndexOf('.')))))) {
            return Input.OFFICE;
        }
        throw new Refusal(415, "type", OfficeFiles.NOT_OFFICE);
    }

    /** A {@code %PDF-<digit>} header in the head, the window PDF readers search for the version marker. */
    private static boolean pdfHeader(byte[] head) {
        for (int i = 0; i + 5 < head.length; i++) {
            if (head[i] == '%' && head[i + 1] == 'P' && head[i + 2] == 'D' && head[i + 3] == 'F' && head[i + 4] == '-'
                    && head[i + 5] >= '0' && head[i + 5] <= '9') {
                return true;
            }
        }
        return false;
    }

    private static boolean starts(byte[] head, int... magic) {
        if (head.length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if ((head[i] & 0xff) != magic[i]) {
                return false;
            }
        }
        return true;
    }

    private void keep(Job job, long n) throws Refusal {
        job.stored(n);
        if (stored.addAndGet(n) > limits.diskBudget()) {
            throw new Refusal(503, "busy", BUSY);
        }
    }

    private static void send(HttpExchange ex, Path doc, String type, String format, Done done, long start) throws IOException {
        Headers h = ex.getResponseHeaders();
        guard(h);
        h.set("Content-Type", type);
        h.set("Content-Disposition", "attachment; filename=\"converted." + format + "\"");
        h.set("X-Convert-Ms", Long.toString((System.nanoTime() - start) / 1_000_000));
        if (done.note() != null) {
            h.set("X-Note", done.note());
        }
        if (done.pages() > 0) {
            h.set("X-Pages", Integer.toString(done.pages()));
        }
        if (!done.warnings().isEmpty()) {
            List<String> shown = done.warnings().stream().limit(MAX_WARNINGS).map(ConvertHandler::plain).toList();
            String all = String.join("\n", shown);
            h.set("X-Warnings", URLEncoder.encode(all.length() > 4000 ? all.substring(0, 4000) : all, StandardCharsets.UTF_8));
        }
        ex.sendResponseHeaders(200, Files.size(doc));
        try (OutputStream out = ex.getResponseBody()) {
            Files.copy(doc, out);
        }
    }

    private static void guard(Headers h) {
        h.set("Cache-Control", "no-store");
        h.set("X-Content-Type-Options", "nosniff");
        h.set("Content-Security-Policy", "default-src 'none'; sandbox; frame-ancestors 'none'");
        h.set("Referrer-Policy", "no-referrer");
        h.set("Cross-Origin-Resource-Policy", "same-origin");
    }

    private static Map<String, String> query(HttpExchange ex) throws Refusal {
        Map<String, String> out = new HashMap<>();
        String raw = ex.getRequestURI().getRawQuery();
        if (raw == null) {
            return out;
        }
        try {
            for (String pair : raw.split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    out.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                            URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
                }
            }
        } catch (IllegalArgumentException e) {
            throw new Refusal(400, "query", "The request's options could not be read.");
        }
        return out;
    }

    private static void fail(HttpExchange ex, int status, String code, String message) throws IOException {
        byte[] body = message.getBytes(StandardCharsets.UTF_8);
        Headers h = ex.getResponseHeaders();
        guard(h);
        h.set("Content-Type", "text/plain; charset=utf-8");
        h.set("X-Error", code);
        if (status == 429 || status == 503) {
            h.set("Retry-After", "30");
        }
        ex.sendResponseHeaders(status, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }
}
