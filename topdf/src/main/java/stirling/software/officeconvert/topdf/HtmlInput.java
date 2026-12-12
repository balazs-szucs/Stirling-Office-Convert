package stirling.software.officeconvert.topdf;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import stirling.software.officeconvert.UnsupportedFormatException;
import stirling.software.officeconvert.memory.Admission;
import stirling.software.officeconvert.topdf.OfficeToPdf.Format;
import stirling.software.officeconvert.topdf.OfficeToPdf.Options;
import stirling.software.officeconvert.topdf.OfficeToPdf.Result;
import stirling.software.officeconvert.topdf.font.FontSet;
import stirling.software.officeconvert.topdf.html.HtmlDocument;
import stirling.software.officeconvert.topdf.pdf.DocumentInfo;
import stirling.software.officeconvert.topdf.pdf.PdfOutput;
import stirling.software.officeconvert.topdf.markdown.MarkdownPage;
import stirling.software.officeconvert.topdf.text.Converted;

/** HTML is laid out as a Word package and drawn by the Word renderer. */
final class HtmlInput {

    static final long MAX_BYTES = 64L << 20;

    static final long MAX_MARKDOWN_BYTES = 16L << 20;

    private static final long MARKDOWN_FACTOR = 96;

    static final String PACKAGES_REFUSED = "The ZIP file is a package of separate files, which converts only when"
            + " packages are allowed (Options.allowPackages, --allow-packages)";

    private HtmlInput() {}

    static boolean is(Path source, Format requested) throws IOException {
        if (requested != null && !html(requested) && requested != Format.DOCX) {
            return false;
        }
        byte[] head = head(source);
        if (zip(head) || ole2(head)) {
            return false;
        }
        return html(requested) || named(source) || sniff(head);
    }

    static boolean packaged(Path source, Format requested) throws IOException {
        if (!html(requested) && requested != Format.EPUB && !zipNamed(source)) {
            return false;
        }
        return zip(head(source));
    }

    private static byte[] head(Path source) throws IOException {
        try (InputStream in = Files.newInputStream(source)) {
            return in.readNBytes(512);
        }
    }

    private static boolean zip(byte[] head) {
        return head.length >= 4 && head[0] == 'P' && head[1] == 'K' && head[2] == 3 && head[3] == 4;
    }

    private static boolean ole2(byte[] head) {
        return head.length >= 4 && (head[0] & 0xFF) == 0xD0 && (head[1] & 0xFF) == 0xCF;
    }

    private static boolean zipNamed(Path source) {
        Path name = source.getFileName();
        String n = name == null ? "" : name.toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".zip") || n.endsWith(".epub") || n.endsWith(".fbz") || n.endsWith(".htmlz");
    }

    static boolean named(Path source) {
        Path name = source.getFileName();
        String n = name == null ? "" : name.toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".html") || n.endsWith(".htm") || n.endsWith(".xhtml");
    }

    static Long estimate(Path source, Format requested) throws IOException {
        if (markdown(source, requested)) {
            return HtmlDocument.estimate(2 * Files.size(source)) + MARKDOWN_FACTOR * Files.size(source)
                    + 2 * Admission.BASE_BYTES;
        }
        if (MobiBook.is(source)) {
            return HtmlDocument.estimate(MAX_BYTES) + 3 * Files.size(source) + 2 * Admission.BASE_BYTES;
        }
        if (Fb2Book.is(source)) {
            return HtmlDocument.estimate(Files.size(source)) + 4 * Files.size(source) + 2 * Admission.BASE_BYTES;
        }
        if (packaged(source, requested)) {
            return HtmlDocument.estimate(MAX_BYTES) + 2 * Admission.BASE_BYTES;
        }
        return is(source, requested) ? HtmlDocument.estimate(Files.size(source)) + 2 * Admission.BASE_BYTES : null;
    }

    static Result render(Path source, Format requested, OutputStream sink, Options options,
            OfficeToPdf.Renderer renderer) throws IOException {
        if (markdown(source, requested)) {
            return renderMarkdown(source, sink, options, renderer);
        }
        if (requested == null || html(requested)) {
            if (MobiBook.is(source)) {
                return renderBook(read(source, 3, MobiBook::read), sink, options, renderer);
            }
            if (Fb2Book.is(source)) {
                return renderBook(read(source, 4, Fb2Book::read), sink, options, renderer);
            }
            if (Fb2Book.named(source)) {
                throw new UnsupportedFormatException("The file is not a FictionBook (FB2) book");
            }
            if (MobiBook.named(source)) {
                throw new UnsupportedFormatException(MobiBook.unsupported(head(source)));
            }
        }
        if (packaged(source, requested)) {
            return renderPackage(source, requested, sink, options, renderer);
        }
        if (!is(source, requested)) {
            return null;
        }
        return render(source, sink, options, renderer, options.htmlAssets().session(), options.zoom());
    }

    private static boolean html(Format requested) {
        return requested == Format.HTML || requested == Format.MARKDOWN;
    }

    private static boolean markdown(Path source, Format requested) throws IOException {
        boolean named = (requested == null || requested == Format.HTML) && MarkdownPage.named(source);
        if (requested != Format.MARKDOWN && !named) {
            return false;
        }
        byte[] head = head(source);
        return !zip(head) && !ole2(head);
    }

    private static Result renderMarkdown(Path source, OutputStream sink, Options options,
            OfficeToPdf.Renderer renderer) throws IOException {
        long bytes = Files.size(source);
        if (bytes > MAX_MARKDOWN_BYTES) {
            throw new IOException("The Markdown file is larger than " + (MAX_MARKDOWN_BYTES >> 20) + " MB");
        }
        String html;
        OfficeToPdf.stopIfInterrupted();
        Admission.Ticket ticket = Admission.jvm().enter(MARKDOWN_FACTOR * bytes + Admission.BASE_BYTES);
        try {
            html = MarkdownPage.html(Files.readAllBytes(source));
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        } finally {
            ticket.close();
        }
        OfficeToPdf.stopIfInterrupted();
        if (html.length() > MAX_BYTES) {
            throw new IOException("The Markdown file makes a page larger than " + (MAX_BYTES >> 20) + " MB");
        }
        Path page = Files.createTempFile("office-to-pdf-", ".html");
        try {
            Files.writeString(page, html, StandardCharsets.UTF_8);
            return render(page, sink, options, renderer, besidePage(options.htmlAssets().session()), options.zoom());
        } finally {
            OfficeToPdf.deleteQuietly(page);
        }
    }

    private static HtmlAssets besidePage(HtmlAssets assets) {
        return new HtmlAssets() {
            @Override
            public String base() {
                return assets.base();
            }

            @Override
            public byte[] read(String reference) throws IOException {
                return HtmlAssets.packagePath(reference) ? assets.read(reference) : null;
            }
        };
    }

    private static Result renderPackage(Path source, Format requested, OutputStream sink, Options options,
            OfficeToPdf.Renderer renderer) throws IOException {
        try (HtmlPackage pkg = HtmlPackage.open(source)) {
            boolean book = EpubBook.is(pkg);
            if (requested == Format.EPUB && !book) {
                throw new UnsupportedFormatException("The file is not an EPUB book: it has no META-INF/container.xml");
            }
            if (book && (requested == Format.EPUB || options.allowPackages())) {
                return renderBook(pkg, sink, options, renderer);
            }
            String fb2 = pkg.page() == null && (options.allowPackages() || compressedFictionBook(source))
                    ? fictionBook(pkg) : null;
            if (fb2 != null) {
                byte[] xml = pkg.read(fb2);
                if (xml == null) {
                    throw new IOException("The FictionBook in the ZIP file is larger than "
                            + (HtmlAssets.MAX_ASSET_BYTES >> 20) + " MB");
                }
                return renderBook(Fb2Book.read(xml), sink, options, renderer);
            }
            if (!options.allowPackages() && !htmlBook(source)) {
                throw new IOException(PACKAGES_REFUSED);
            }
            if (pkg.page() == null) {
                throw new IOException("The ZIP file holds no HTML page");
            }
            if (pkg.pageSize() > MAX_BYTES) {
                throw new IOException("The HTML file is larger than " + (MAX_BYTES >> 20) + " MB");
            }
            Path page = Files.createTempFile("office-to-pdf-", ".html");
            try {
                pkg.extractPage(page);
                return render(page, sink, options, renderer, pkg, options.zoom());
            } finally {
                OfficeToPdf.deleteQuietly(page);
            }
        }
    }

    private static Result renderBook(HtmlPackage pkg, OutputStream sink, Options options,
            OfficeToPdf.Renderer renderer) throws IOException {
        EpubBook.Book book = EpubBook.read(pkg);
        pkg.page(Ebook.PAGE);
        return renderBook(new Ebook(book, EpubBook.fonts(pkg)), sink, options, renderer);
    }

    private static Result renderBook(Ebook ebook, OutputStream sink, Options options, OfficeToPdf.Renderer renderer)
            throws IOException {
        Path page = Files.createTempFile("office-to-pdf-", ".html");
        try {
            Files.writeString(page, ebook.book().html(), StandardCharsets.UTF_8);
            return render(page, sink, BookFonts.with(options, ebook.book().fonts(), ebook.assets()), renderer,
                    ebook.assets(), 1f, ebook.book());
        } finally {
            OfficeToPdf.deleteQuietly(page);
        }
    }

    static Result renderPage(String html, OutputStream sink, Options options, OfficeToPdf.Renderer renderer)
            throws IOException {
        return renderPage(html, sink, options, renderer, HtmlAssets.NONE);
    }

    static Result renderPage(String html, OutputStream sink, Options options, OfficeToPdf.Renderer renderer,
            HtmlAssets assets) throws IOException {
        Path page = Files.createTempFile("office-to-pdf-", ".html");
        try {
            Files.writeString(page, html, StandardCharsets.UTF_8);
            return render(page, sink, options, renderer, assets, assets == HtmlAssets.NONE ? 1f : options.zoom());
        } finally {
            OfficeToPdf.deleteQuietly(page);
        }
    }

    private interface BookReader {
        Ebook read(Path source) throws IOException;
    }

    private static Ebook read(Path source, int factor, BookReader reader) throws IOException {
        Admission.Ticket ticket = Admission.jvm().enter(factor * Files.size(source) + Admission.BASE_BYTES);
        try {
            return reader.read(source);
        } finally {
            ticket.close();
        }
    }

    private static boolean htmlBook(Path source) {
        Path name = source.getFileName();
        return name != null && name.toString().toLowerCase(Locale.ROOT).endsWith(".htmlz");
    }

    private static boolean compressedFictionBook(Path source) {
        Path name = source.getFileName();
        String n = name == null ? "" : name.toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".fbz") || n.endsWith(".fb2.zip");
    }

    private static String fictionBook(HtmlPackage pkg) {
        String found = null;
        for (String name : pkg.names()) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".fb2") && !lower.startsWith("__macosx/") && HtmlAssets.packagePath(name)) {
                if (found != null) {
                    return null;
                }
                found = name;
            }
        }
        return found;
    }

    private static Result render(Path source, OutputStream sink, Options options, OfficeToPdf.Renderer renderer,
            HtmlAssets assets, float scale) throws IOException {
        return render(source, sink, options, renderer, assets, scale, null);
    }

    private static Result render(Path source, OutputStream sink, Options options, OfficeToPdf.Renderer renderer,
            HtmlAssets assets, float scale, EpubBook.Book book) throws IOException {
        long bytes = Files.size(source);
        if (bytes > MAX_BYTES) {
            throw new IOException("The HTML file is larger than " + (MAX_BYTES >> 20) + " MB");
        }
        HtmlAssets once = HtmlDocument.readOnce(assets);
        Path pkg = Files.createTempFile("office-to-pdf-", ".docx");
        try {
            HtmlDocument.Laid laid = lay(source, pkg, options, bytes, 1f, scale, once, Map.of());
            float zoom = 1f;
            if (laid.fit() < 0.99f) {
                // content wider than the page: laid out again on larger paper, then shrunk to fit as browsers print
                zoom = laid.fit();
                laid = lay(source, pkg, options, bytes, zoom, scale, once, Map.of());
            }
            OfficeToPdf.stopIfInterrupted();
            options = withFonts(options, laid.fonts());
            if (!laid.targets().isEmpty()) {
                Map<String, Integer> pages = new HashMap<>();
                Map<String, String> targets = laid.targets();
                Map<String, String[]> strings = laid.runningStrings();
                boolean fragmentText = !laid.converted().warnings().contains(HtmlDocument.FIXED_LAYER_LIMIT_WARNING);
                Rewritten.render(pkg, source, laid.converted(), OutputStream.nullOutputStream(), options, renderer,
                        job -> {
                            job.memo(HtmlDocument.class, fragmentText);
                            job.runningStrings(strings);
                        }, job -> targets.forEach((id, bookmark) -> {
                            int page = job.output().destinationPage("bm:" + bookmark);
                            if (page >= 0) {
                                pages.put(id, page + 1);
                            }
                        }));
                OfficeToPdf.stopIfInterrupted();
                laid = lay(source, pkg, options, bytes, zoom, scale, once, pages);
            }
            float printed = laid.fit() * laid.scale();
            if (laid.fit() >= 0.99f && laid.scale() == 1f) {
                return Rewritten.render(pkg, source, laid.converted(), sink, options, renderer, strings(laid),
                        job -> bookFrontMatter(job, book));
            }
            Path wide = Files.createTempFile("office-to-pdf-", ".pdf");
            try {
                Result r;
                try (OutputStream os = new BufferedOutputStream(Files.newOutputStream(wide), 1 << 16)) {
                    r = Rewritten.render(pkg, source, laid.converted(), os, options, renderer, strings(laid),
                            job -> bookFrontMatter(job, book));
                }
                PageScale.shrink(wide, laid.fit() >= 0.99f ? laid.scale() : printed, sink);
                return r;
            } finally {
                OfficeToPdf.deleteQuietly(wide);
            }
        } finally {
            OfficeToPdf.deleteQuietly(pkg);
        }
    }

    // Everything an EPUB book itself says about its own arrangement, applied once the pages exist:
    // its collections (series) into the document info and as the outline's grouping root, its page
    // list as the printed pagination, and an rtl spine as right-to-left page progression.
    private static void bookFrontMatter(RenderJob job, EpubBook.Book book) {
        if (book == null) {
            return;
        }
        seriesMetadata(job, book);
        if (book.rtl()) {
            job.output().rightToLeftPages(true);
        }
        pageLabels(job, book);
        navOutline(job, book);
    }

    // belongs-to-collection refinements have no info-dict field of their own: the subject carries each
    // collection with its group-position ("Series — Book 2"), the keywords every collection name.
    private static void seriesMetadata(RenderJob job, EpubBook.Book book) {
        if (book.collections().isEmpty()) {
            return;
        }
        StringBuilder subject = new StringBuilder();
        StringBuilder keywords = new StringBuilder();
        for (EpubBook.Collection collection : book.collections()) {
            if (subject.length() > 0) {
                subject.append("; ");
            }
            subject.append(collection.name());
            if (collection.position() != null) {
                subject.append(" — Book ").append(collection.position());
            }
            if (keywords.length() > 0) {
                keywords.append(", ");
            }
            keywords.append(collection.name());
        }
        DocumentInfo info = job.output().info();
        String nextSubject = info.subject() == null ? subject.toString() : info.subject() + "; " + subject;
        String nextKeywords = info.keywords() == null ? keywords.toString() : info.keywords() + ", " + keywords;
        job.output().info(new DocumentInfo(info.title(), info.author(), nextSubject, nextKeywords, info.language()));
    }

    // The navigation page list is the printed pagination: each label lands on the PDF page its target
    // reflowed to. Consecutive labels in one numbering style whose numbers advance one per PDF page
    // share a /PageLabels range; a style change, a jump, or an unclassifiable label starts a new one.
    // Pages before the first label are unnumbered, and two labels reflowed onto one page cannot both
    // be shown, so the later one stands.
    private static void pageLabels(RenderJob job, EpubBook.Book book) {
        if (book.pageList().isEmpty()) {
            return;
        }
        List<PdfOutput.PageLabelRange> ranges = new ArrayList<>();
        for (EpubBook.PageListEntry entry : book.pageList()) {
            int page = job.output().destinationPage(entry.destination());
            if (page < 0) {
                continue;
            }
            PrintedLabel label = classify(entry.label());
            if (ranges.isEmpty()) {
                if (page > 0) {
                    ranges.add(new PdfOutput.PageLabelRange(0, null, 1, ""));
                }
            } else {
                PdfOutput.PageLabelRange last = ranges.get(ranges.size() - 1);
                if (page < last.startPage()) {
                    continue;
                }
                if (page == last.startPage()) {
                    ranges.set(ranges.size() - 1,
                            new PdfOutput.PageLabelRange(page, label.style(), label.number(), label.prefix()));
                    continue;
                }
                if (label.style() != null && label.style().equals(last.style())
                        && label.number() == last.start() + (page - last.startPage())) {
                    continue;
                }
            }
            ranges.add(new PdfOutput.PageLabelRange(page, label.style(), label.number(), label.prefix()));
        }
        if (!ranges.isEmpty()) {
            job.output().pageLabels(ranges);
        }
    }

    private record PrintedLabel(String style, int number, String prefix) {}

    // A printed label becomes a PDF numbering style when it is one: arabic digits, a canonical roman
    // numeral (lower case in front matter, upper in back matter), or a single letter. Anything else
    // (A-1, cover, Arabic-Indic digits) stays a literal prefix at its own page.
    private static PrintedLabel classify(String raw) {
        String label = raw.strip();
        if (label.matches("[0-9]+")) {
            try {
                long value = Long.parseLong(label);
                if (value >= 1 && value <= 999_999_999) {
                    return new PrintedLabel("D", (int) value, null);
                }
            } catch (NumberFormatException e) {
                // falls through to a literal prefix
            }
        }
        String upper = label.toUpperCase(Locale.ROOT);
        if (upper.matches("[IVXLCDM]+")) {
            int value = romanValue(upper);
            if (value > 0 && value <= 3999 && roman(value).equals(upper)) {
                if (label.equals(upper.toLowerCase(Locale.ROOT))) {
                    return new PrintedLabel("r", value, null);
                }
                if (label.equals(upper)) {
                    return new PrintedLabel("R", value, null);
                }
            }
        }
        if (label.matches("[A-Za-z]")) {
            boolean capital = Character.isUpperCase(label.charAt(0));
            return new PrintedLabel(capital ? "A" : "a", Character.toUpperCase(label.charAt(0)) - 'A' + 1, null);
        }
        return new PrintedLabel(null, 1, label.length() > 200 ? label.substring(0, 200) : label);
    }

    private static int romanValue(String roman) {
        int total = 0;
        int previous = 0;
        for (int i = roman.length() - 1; i >= 0; i--) {
            int value = switch (roman.charAt(i)) {
                case 'I' -> 1;
                case 'V' -> 5;
                case 'X' -> 10;
                case 'L' -> 50;
                case 'C' -> 100;
                case 'D' -> 500;
                default -> 1000;
            };
            total += value < previous ? -value : value;
            previous = Math.max(previous, value);
        }
        return total;
    }

    private static String roman(int value) {
        StringBuilder out = new StringBuilder();
        int[] amounts = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] symbols = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        for (int i = 0; i < amounts.length; i++) {
            while (value >= amounts[i]) {
                out.append(symbols[i]);
                value -= amounts[i];
            }
        }
        return out.toString();
    }

    // An EPUB book's navigation document outranks its headings: the entries it names replace the outline
    // the headings produced, keeping only those whose targets were drawn; when none resolves, the
    // headings stand. The first collection, when the book belongs to one, groups them all under it.
    private static void navOutline(RenderJob job, EpubBook.Book book) {
        List<EpubBook.NavEntry> entries = book.outline();
        String first = null;
        for (EpubBook.NavEntry entry : entries) {
            if (entry.destination() != null) {
                first = entry.destination();
                break;
            }
        }
        if (first == null) {
            return;
        }
        job.output().clearOutline();
        int shift = 0;
        if (!book.collections().isEmpty()) {
            EpubBook.Collection series = book.collections().get(0);
            String title = series.position() != null ? series.name() + " — Book " + series.position() : series.name();
            job.output().outline(title, 1, first);
            shift = 1;
        }
        for (EpubBook.NavEntry entry : entries) {
            if (entry.destination() != null) {
                job.output().outline(entry.title(), entry.level() + shift, entry.destination());
            }
        }
    }

    private static Consumer<RenderJob> strings(HtmlDocument.Laid laid) {
        Map<String, String[]> strings = laid.runningStrings();
        return job -> {
            job.memo(HtmlDocument.class, !laid.converted().warnings().contains(HtmlDocument.FIXED_LAYER_LIMIT_WARNING));
            job.runningStrings(strings);
        };
    }

    private static Options withFonts(Options options, List<byte[]> fonts) {
        if (fonts.isEmpty()) {
            return options;
        }
        FontSet.Builder set = options.fonts().toBuilder();
        try {
            for (byte[] font : fonts) {
                set.font(font);
            }
        } catch (IllegalArgumentException e) {
            return options;
        }
        return options.fonts(set.build());
    }

    private static HtmlDocument.Laid lay(Path source, Path pkg, Options options, long bytes, float zoom, float scale,
            HtmlAssets assets, Map<String, Integer> targetPages) throws IOException {
        Admission.Ticket ticket = Admission.jvm().enter(HtmlDocument.estimate(bytes));
        try (OutputStream os = new BufferedOutputStream(Files.newOutputStream(pkg), 1 << 16)) {
            return HtmlDocument.lay(source, os, options.fontLibrary(), zoom, scale, assets, targetPages);
        } finally {
            ticket.close();
        }
    }

    static boolean sniff(byte[] head) {
        String s = new String(head, StandardCharsets.ISO_8859_1).stripLeading().toLowerCase(Locale.ROOT);
        return s.startsWith("<!doctype html") || s.startsWith("<html");
    }
}
