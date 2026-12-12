package stirling.software.officeconvert.topdf;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

/**
 * A comic archive (CBZ): page images in a ZIP, optionally with a ComicInfo.xml.
 * Pages become one chapter each (one picture per PDF page) in natural filename
 * order; landscape spreads get a landscape page. Title (else Series and
 * Number) and Writer survive as metadata. Pages in formats the picture
 * pipeline cannot draw, and pages that do not decode at all, refuse the whole
 * archive with the entry named instead of vanishing or blanking silently.
 */
final class CbzBook {

    static final int MAX_PAGES = 5_000;

    private static final Set<String> IMAGE_EXTENSIONS =
            Set.of("png", "jpg", "jpeg", "gif", "webp", "bmp");

    // formats the picture pipeline does not draw (TIFF included: it leaves the picture out)
    private static final Set<String> UNDRAWN_EXTENSIONS =
            Set.of("avif", "jxl", "heic", "heif", "jp2", "j2k", "svg", "tif", "tiff");

    private CbzBook() {}

    static boolean is(HtmlPackage pkg) {
        return pkg.page() == null && (!pages(pkg.names()).isEmpty() || !undrawn(pkg.names()).isEmpty());
    }

    static EpubBook.Book read(HtmlPackage pkg) throws IOException {
        List<String> undrawn = undrawn(pkg.names());
        if (!undrawn.isEmpty()) {
            String shown = String.join(", ", undrawn.subList(0, Math.min(3, undrawn.size())));
            throw new IOException("The comic archive holds page pictures in a format that is not drawn ("
                    + shown + (undrawn.size() > 3 ? ", and " + (undrawn.size() - 3) + " more" : "")
                    + "); convert those pages to PNG or JPEG first");
        }
        List<String> pages = pages(pkg.names());
        if (pages.isEmpty()) {
            throw new IOException("The comic archive (CBZ) holds no page images");
        }
        if (pages.size() > MAX_PAGES) {
            throw new IOException("The comic archive (CBZ) has more than " + MAX_PAGES + " pages");
        }
        pages.sort(CbzBook::natural);
        List<int[]> sizes = new ArrayList<>(pages.size());
        for (String page : pages) {
            sizes.add(sizeOf(pkg, page));
        }
        String title = null;
        String author = null;
        String info = comicInfo(pkg);
        if (info != null) {
            Document doc = Jsoup.parse(info, "", Parser.xmlParser());
            Element root = doc.selectFirst("ComicInfo");
            if (root != null) {
                String series = field(root, "Series");
                String number = field(root, "Number");
                title = field(root, "Title");
                if (title == null && series != null) {
                    title = series + (number != null ? " #" + number : "");
                }
                author = field(root, "Writer");
            }
        }
        boolean spreads = sizes.stream().anyMatch(s -> s[0] > s[1]);
        StringBuilder html = new StringBuilder(512 + pages.size() * 96);
        html.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\">");
        if (spreads) {
            html.append("<style>@page cbz-wide{size:A4 landscape;margin:28pt}</style>");
        }
        if (title != null) {
            html.append("<title>").append(escape(title)).append("</title>");
        }
        if (author != null) {
            html.append("<meta name=\"author\" content=\"").append(escape(author)).append("\">");
        }
        html.append("</head><body>");
        for (int i = 0; i < pages.size(); i++) {
            OfficeToPdf.stopIfInterrupted();
            StringBuilder style = new StringBuilder();
            if (i > 0) {
                style.append("page-break-before:always;");
            }
            if (sizes.get(i)[0] > sizes.get(i)[1]) {
                style.append("page:cbz-wide;");
            } else {
                // a named page otherwise stays in force for the rest of the book
                style.append("page:auto;");
            }
            html.append("<section id=\"cbz-p").append(i).append('"');
            if (!style.isEmpty()) {
                html.append(" style=\"").append(style).append('"');
            }
            html.append("><img src=\"/").append(url(pages.get(i)))
                    .append("\" alt=\"\" style=\"width:100%;display:block\"></section>\n");
        }
        html.append("</body></html>");
        return new EpubBook.Book(html.toString(), title, author);
    }

    /** Picture dimensions from the header alone; a page no reader claims (or whose header is unreadable) refuses. */
    private static int[] sizeOf(HtmlPackage pkg, String page) throws IOException {
        byte[] bytes = pkg.read(page);
        if (bytes == null || bytes.length == 0) {
            throw new IOException("The comic page " + page + " could not be read from the archive");
        }
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (in == null) {
                throw unreadable(page);
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                throw unreadable(page);
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in);
                return new int[] {reader.getWidth(0), reader.getHeight(0)};
            } catch (IOException | RuntimeException e) {
                throw unreadable(page);
            } finally {
                reader.dispose();
            }
        }
    }

    private static IOException unreadable(String page) {
        return new IOException("The comic page " + page
                + " is not a readable picture (PNG, JPEG, GIF, BMP or WebP); re-save that page");
    }

    private static List<String> pages(List<String> names) {
        return select(names, IMAGE_EXTENSIONS);
    }

    private static List<String> undrawn(List<String> names) {
        return select(names, UNDRAWN_EXTENSIONS);
    }

    private static List<String> select(List<String> names, Set<String> extensions) {
        List<String> found = new ArrayList<>();
        for (String name : names) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.startsWith("__macosx/") || lower.startsWith(".")
                    || lower.contains("/__macosx/") || lower.contains("/.")) {
                continue;
            }
            int dot = lower.lastIndexOf('.');
            if (dot > lower.lastIndexOf('/') && extensions.contains(lower.substring(dot + 1))) {
                found.add(name);
            }
        }
        return found;
    }

    private static String comicInfo(HtmlPackage pkg) throws IOException {
        String best = null;
        for (String name : pkg.names()) {
            String file = name.substring(name.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
            boolean canonical = file.equals("comicinfo.xml");
            boolean generic = file.equals("metadata.xml") && !name.contains("/");
            if ((canonical || generic) && (best == null || name.length() < best.length()
                    || (name.length() == best.length() && canonical && !best.toLowerCase(Locale.ROOT)
                            .endsWith("comicinfo.xml")))) {
                best = name;
            }
        }
        if (best == null) {
            return null;
        }
        byte[] bytes = pkg.read(best);
        return bytes == null ? null : new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static String field(Element root, String name) {
        Element e = root.selectFirst(name);
        if (e == null) {
            return null;
        }
        String text = e.text().strip();
        return text.isEmpty() ? null : text;
    }

    /** Page order: digit runs compare numerically (p2 before p10, 001 before 010), text case-insensitively. */
    static int natural(String a, String b) {
        int ai = 0;
        int bi = 0;
        while (ai < a.length() && bi < b.length()) {
            char ca = a.charAt(ai);
            char cb = b.charAt(bi);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int aEnd = ai;
                while (aEnd < a.length() && Character.isDigit(a.charAt(aEnd))) {
                    aEnd++;
                }
                int bEnd = bi;
                while (bEnd < b.length() && Character.isDigit(b.charAt(bEnd))) {
                    bEnd++;
                }
                String na = a.substring(ai, aEnd).replaceFirst("^0+(?!$)", "");
                String nb = b.substring(bi, bEnd).replaceFirst("^0+(?!$)", "");
                int cmp = na.length() != nb.length() ? Integer.compare(na.length(), nb.length())
                        : na.compareTo(nb);
                if (cmp != 0) {
                    return cmp;
                }
                ai = aEnd;
                bi = bEnd;
            } else {
                int cmp = Character.compare(Character.toLowerCase(ca), Character.toLowerCase(cb));
                if (cmp != 0) {
                    return cmp;
                }
                ai++;
                bi++;
            }
        }
        int cmp = Integer.compare(a.length() - ai, b.length() - bi);
        return cmp != 0 ? cmp : a.compareTo(b);
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String url(String path) {
        return escape(path.replace("%", "%25").replace("#", "%23").replace("?", "%3F"));
    }
}
