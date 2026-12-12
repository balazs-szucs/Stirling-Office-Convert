package stirling.software.officeconvert.topdf;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

/** A comic archive (.cbz, a ZIP of page pictures) read as a book: one picture per page, in name order. */
final class CbxBook {

    private static final Set<String> IMAGES = Set.of("png", "jpg", "jpeg", "gif", "webp", "bmp", "tif", "tiff");

    private CbxBook() {}

    static boolean named(Path source) {
        Path name = source.getFileName();
        String n = name == null ? "" : name.toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".cbz");
    }

    static boolean is(HtmlPackage pkg) {
        return !pages(pkg).isEmpty();
    }

    static List<String> pages(HtmlPackage pkg) {
        List<String> pages = new ArrayList<>();
        for (String name : pkg.names()) {
            if (name.startsWith("__MACOSX/") || name.startsWith(".") || name.contains("/.")
                    || !IMAGES.contains(extension(name)) || !HtmlAssets.packagePath(name)) {
                continue;
            }
            pages.add(name);
        }
        pages.sort(NATURAL);
        return pages;
    }

    private static String extension(String name) {
        String file = name.substring(name.lastIndexOf('/') + 1);
        int dot = file.lastIndexOf('.');
        return dot < 0 ? "" : file.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    static Ebook read(HtmlPackage pkg) throws IOException {
        List<String> pages = pages(pkg);
        if (pages.isEmpty()) {
            throw new IOException("The comic archive holds no page pictures");
        }
        if (pages.size() > EpubBook.MAX_CHAPTERS) {
            throw new IOException("The comic archive has more than " + EpubBook.MAX_CHAPTERS + " pages");
        }
        String[] titleAuthor = comicInfo(pkg);
        StringBuilder html = new StringBuilder(4096);
        html.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\">");
        if (titleAuthor[0] != null) {
            html.append("<title>").append(MobiBook.escape(titleAuthor[0])).append("</title>");
        }
        html.append("</head><body>");
        for (int i = 0; i < pages.size(); i++) {
            OfficeToPdf.stopIfInterrupted();
            if (i > 0) {
                html.append("<div style=\"page-break-before:always\">");
            } else {
                html.append("<div>");
            }
            html.append("<img src=\"").append(MobiBook.escape(pages.get(i)))
                    .append("\" alt=\"\" style=\"max-width:100%\"/></div>");
        }
        html.append("</body></html>");
        byte[] page = html.toString().getBytes(StandardCharsets.UTF_8);
        HtmlAssets assets = Ebook.assets(reference -> {
            if (reference == null) {
                return null;
            }
            if (reference.equals(Ebook.PAGE)) {
                return page;
            }
            return pkg.read(reference.startsWith("/") ? reference.substring(1) : reference);
        });
        return new Ebook(
                EpubBook.assemble(assets, List.of(Ebook.PAGE), titleAuthor[0], titleAuthor[1], pages.get(0)),
                assets);
    }

    private static String[] comicInfo(HtmlPackage pkg) throws IOException {
        String found = null;
        for (String name : pkg.names()) {
            String file = name.substring(name.lastIndexOf('/') + 1);
            if (file.equalsIgnoreCase("ComicInfo.xml")) {
                found = name;
                break;
            }
        }
        if (found == null) {
            return new String[] {null, null};
        }
        byte[] bytes = pkg.read(found);
        if (bytes == null) {
            return new String[] {null, null};
        }
        Document doc = Jsoup.parse(EpubBook.markup(bytes), "", Parser.xmlParser());
        String title = text(doc, "Title");
        if (title == null) {
            title = text(doc, "Series");
        }
        return new String[] {title, text(doc, "Writer")};
    }

    private static String text(Document doc, String tag) {
        Element e = doc.selectFirst(tag);
        if (e == null) {
            return null;
        }
        String t = e.text().strip();
        return t.isEmpty() ? null : t;
    }

    static final Comparator<String> NATURAL = (a, b) -> {
        String[] as = a.split("/", -1);
        String[] bs = b.split("/", -1);
        for (int i = 0; i < Math.min(as.length, bs.length); i++) {
            int c = natural(as[i], bs[i]);
            if (c != 0) {
                return c;
            }
        }
        int c = Integer.compare(as.length, bs.length);
        return c != 0 ? c : a.compareTo(b);
    };

    private static int natural(String a, String b) {
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            if (Character.isDigit(a.charAt(i)) && Character.isDigit(b.charAt(j))) {
                int i0 = i;
                int j0 = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) {
                    i++;
                }
                while (j < b.length() && Character.isDigit(b.charAt(j))) {
                    j++;
                }
                String na = stripZeros(a.substring(i0, i));
                String nb = stripZeros(b.substring(j0, j));
                int c = Integer.compare(na.length(), nb.length());
                if (c == 0) {
                    c = na.compareTo(nb);
                }
                if (c != 0) {
                    return c;
                }
                continue;
            }
            int c = Character.compare(Character.toLowerCase(a.charAt(i)), Character.toLowerCase(b.charAt(j)));
            if (c != 0) {
                return c;
            }
            i++;
            j++;
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }

    private static String stripZeros(String digits) {
        int at = 0;
        while (at < digits.length() - 1 && digits.charAt(at) == '0') {
            at++;
        }
        return digits.substring(at);
    }
}
