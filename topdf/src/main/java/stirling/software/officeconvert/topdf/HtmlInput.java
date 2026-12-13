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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

import stirling.software.officeconvert.UnsupportedFormatException;
import stirling.software.officeconvert.memory.Admission;
import stirling.software.officeconvert.topdf.OfficeToPdf.Format;
import stirling.software.officeconvert.topdf.OfficeToPdf.Options;
import stirling.software.officeconvert.topdf.OfficeToPdf.Result;
import stirling.software.officeconvert.topdf.font.FontSet;
import stirling.software.officeconvert.topdf.html.HtmlDocument;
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
            if (pkg.pageSize() == 0) {
                throw new IOException("The HTML page in the ZIP file is empty");
            }
            if (htmlBook(source)) {
                Result assembled = renderHtmlzBook(pkg, sink, options, renderer);
                if (assembled != null) {
                    return assembled;
                }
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

    /** How far an HTMLZ book's local page links are followed, counting the starting page as level 0. */
    private static final int MAX_LINK_DEPTH = 5;

    private record OpfMeta(String title, String author, String cover) {
        boolean empty() {
            return title == null && author == null && cover == null;
        }
    }

    /**
     * An HTMLZ is a book: pages its starting page links to (inside the archive) follow in link
     * order, and a top-level OPF, when present, supplies the title, author and cover. Returns
     * null for a single unlinked page with no OPF, which renders as one web page instead.
     */
    private static Result renderHtmlzBook(HtmlPackage pkg, OutputStream sink, Options options,
            OfficeToPdf.Renderer renderer) throws IOException {
        CachingAssets files = new CachingAssets(pkg);
        List<String> chapters = new ArrayList<>();
        visit(files, pkg.page(), 0, new HashSet<>(), chapters);
        OpfMeta opf = opfMeta(pkg, files);
        if (chapters.size() == 1 && opf.empty()) {
            return null;
        }
        String title = opf.title() != null ? opf.title() : pageTitle(files, chapters.get(0));
        EpubBook.Book book = EpubBook.assemble(files, chapters, title, opf.author(), opf.cover());
        pkg.page(Ebook.PAGE);
        return renderBook(new Ebook(book, pkg), sink, options, renderer);
    }

    private static void visit(HtmlAssets files, String path, int depth, Set<String> seen, List<String> ordered)
            throws IOException {
        if (ordered.size() >= EpubBook.MAX_CHAPTERS || !seen.add(path)) {
            return;
        }
        ordered.add(path);
        if (depth >= MAX_LINK_DEPTH) {
            return;
        }
        byte[] bytes = files.read(path);
        if (bytes == null) {
            return;
        }
        Document doc = Jsoup.parse(EpubBook.xhtmlAsHtml(EpubBook.markup(bytes)), "");
        for (Element a : doc.select("a[href]")) {
            OfficeToPdf.stopIfInterrupted();
            String target = EpubBook.resolve(path, a.attr("href"));
            if (target == null || seen.contains(target)) {
                continue;
            }
            String lower = target.toLowerCase(Locale.ROOT);
            String file = lower.substring(lower.lastIndexOf('/') + 1);
            if (lower.startsWith("__macosx/") || file.startsWith("._")) {
                continue;
            }
            byte[] targetBytes = files.read(target);
            boolean pageExt = lower.endsWith(".html") || lower.endsWith(".htm") || lower.endsWith(".xhtml");
            if (targetBytes != null && (pageExt || looksLikeHtml(targetBytes))) {
                visit(files, target, depth + 1, seen, ordered);
            }
        }
    }

    private static final Pattern LOOKS_HTML = Pattern.compile("<\\s*html", Pattern.CASE_INSENSITIVE);

    /** A linked page with no recognised extension still counts when its head looks like HTML. */
    private static boolean looksLikeHtml(byte[] bytes) {
        String head = new String(bytes, 0, Math.min(bytes.length, 4096), StandardCharsets.ISO_8859_1);
        return LOOKS_HTML.matcher(head).find();
    }

    private static String pageTitle(HtmlAssets files, String path) throws IOException {
        byte[] bytes = files.read(path);
        if (bytes == null) {
            return null;
        }
        String title = Jsoup.parse(EpubBook.xhtmlAsHtml(EpubBook.markup(bytes)), "").title().strip();
        return title.isEmpty() ? null : title;
    }

    /** The first top-level OPF in sorted order, as HTMLZ readers look for package metadata there. */
    private static OpfMeta opfMeta(HtmlPackage pkg, HtmlAssets files) throws IOException {
        String opfName = null;
        for (String name : pkg.names()) {
            if (!name.contains("/") && name.toLowerCase(Locale.ROOT).endsWith(".opf")
                    && (opfName == null || name.compareTo(opfName) < 0)) {
                opfName = name;
            }
        }
        if (opfName == null) {
            return new OpfMeta(null, null, null);
        }
        byte[] bytes = files.read(opfName);
        if (bytes == null) {
            return new OpfMeta(null, null, null);
        }
        Document opf = Jsoup.parse(EpubBook.markup(bytes), "", Parser.xmlParser());
        Map<String, Element> manifest = new HashMap<>();
        for (Element item : opf.select("item[href]")) {
            if (!item.attr("id").isEmpty()) {
                manifest.put(item.attr("id"), item);
            }
        }
        String cover = null;
        for (Element item : manifest.values()) {
            if (item.attr("properties").toLowerCase(Locale.ROOT).contains("cover-image")) {
                cover = EpubBook.resolve("", item.attr("href"));
                break;
            }
        }
        if (cover == null) {
            Element meta = opf.selectFirst("meta[name=cover][content]");
            Element item = meta == null ? null : manifest.get(meta.attr("content"));
            if (item != null && item.attr("media-type").toLowerCase(Locale.ROOT).startsWith("image/")) {
                cover = EpubBook.resolve("", item.attr("href"));
            }
        }
        if (cover == null) {
            Element ref = opf.selectFirst("reference[type=cover][href]");
            if (ref != null) {
                cover = EpubBook.resolve("", ref.attr("href"));
            }
        }
        if (cover != null && files.read(cover) == null) {
            cover = null;
        }
        return new OpfMeta(text(opf.selectFirst("dc|title, title")), text(opf.selectFirst("dc|creator, creator")),
                cover);
    }

    private static String text(Element e) {
        if (e == null) {
            return null;
        }
        String t = e.text().strip();
        return t.isEmpty() ? null : t;
    }

    /** Reads each archive entry once, so link discovery and book assembly share the bytes. */
    private static final class CachingAssets implements HtmlAssets {

        private final HtmlAssets delegate;
        private final Map<String, byte[]> cache = new HashMap<>();

        CachingAssets(HtmlAssets delegate) {
            this.delegate = delegate;
        }

        @Override
        public String base() {
            return delegate.base();
        }

        @Override
        public byte[] read(String reference) throws IOException {
            if (!cache.containsKey(reference)) {
                cache.put(reference, delegate.read(reference));
            }
            return cache.get(reference);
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
                    ebook.assets(), 1f);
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
                        job -> { });
            }
            Path wide = Files.createTempFile("office-to-pdf-", ".pdf");
            try {
                Result r;
                try (OutputStream os = new BufferedOutputStream(Files.newOutputStream(wide), 1 << 16)) {
                    r = Rewritten.render(pkg, source, laid.converted(), os, options, renderer, strings(laid),
                            job -> { });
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
