package stirling.software.officeconvert.topdf;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

/**
 * A comic archive (CBZ): page images in a ZIP, optionally with a ComicInfo.xml.
 * Pages become one chapter each (one image per PDF page) in natural filename
 * order; only Series/Number (title) and Writer (author) survive as metadata.
 */
final class CbzBook {

    static final int MAX_PAGES = 5_000;

    private static final Set<String> IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg", "gif", "webp", "bmp");

    private CbzBook() {}

    static boolean is(HtmlPackage pkg) {
        return pkg.page() == null && !pages(pkg.names()).isEmpty();
    }

    static EpubBook.Book read(HtmlPackage pkg) throws IOException {
        List<String> pages = pages(pkg.names());
        if (pages.isEmpty()) {
            throw new IOException("The comic archive (CBZ) holds no page images");
        }
        if (pages.size() > MAX_PAGES) {
            throw new IOException("The comic archive (CBZ) has more than " + MAX_PAGES + " pages");
        }
        pages.sort(CbzBook::natural);
        String title = null;
        String author = null;
        String info = comicInfo(pkg);
        if (info != null) {
            Document doc = Jsoup.parse(info, "", Parser.xmlParser());
            Element root = doc.selectFirst("ComicInfo");
            if (root != null) {
                String series = field(root, "Series");
                String number = field(root, "Number");
                title = series != null ? series + (number != null ? " #" + number : "")
                        : field(root, "Title");
                author = field(root, "Writer");
            }
        }
        StringBuilder html = new StringBuilder(512 + pages.size() * 96);
        html.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\">");
        if (title != null) {
            html.append("<title>").append(escape(title)).append("</title>");
        }
        if (author != null) {
            html.append("<meta name=\"author\" content=\"").append(escape(author)).append("\">");
        }
        html.append("</head><body>");
        for (int i = 0; i < pages.size(); i++) {
            OfficeToPdf.stopIfInterrupted();
            html.append("<section id=\"cbz-p").append(i).append('"');
            if (i > 0) {
                html.append(" style=\"page-break-before:always;\"");
            }
            html.append("><img src=\"/").append(url(pages.get(i)))
                    .append("\" alt=\"\" style=\"width:100%;display:block\"></section>\n");
        }
        html.append("</body></html>");
        return new EpubBook.Book(html.toString(), title, author);
    }

    private static List<String> pages(List<String> names) {
        List<String> found = new ArrayList<>();
        for (String name : names) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.startsWith("__macosx/") || lower.startsWith(".")
                    || lower.contains("/__macosx/") || lower.contains("/.")) {
                continue;
            }
            int dot = lower.lastIndexOf('.');
            if (dot > lower.lastIndexOf('/') && IMAGE_EXTENSIONS.contains(lower.substring(dot + 1))) {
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
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    private static String field(Element root, String name) {
        Element e = root.selectFirst(name);
        if (e == null) {
            return null;
        }
        String text = e.text().strip();
        return text.isEmpty() ? null : text;
    }

    /** Page order: digit runs compare numerically (p2 before p10), text case-insensitively. */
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
