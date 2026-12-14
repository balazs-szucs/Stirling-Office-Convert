package stirling.software.officeconvert.topdf.markdown;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;

import org.commonmark.node.Node;

import stirling.software.officeconvert.sink.FixedTimeZip;
import stirling.software.officeconvert.sink.Timestamps;
import stirling.software.officeconvert.sink.ZipParts;

/** Writes Markdown directly as an EPUB 3 book, keeping the heading, table, list and picture semantics the
 *  Markdown renderer already produced instead of flattening them through a printed page first. */
public final class MarkdownEpub {

    private static final long MAX_MARKDOWN_BYTES = 16L << 20;

    private static final long MAX_IMAGE_BYTES = 16L << 20;

    private static final long MAX_PACKAGED_BYTES = 64L << 20;

    private static final Set<String> RTL_LANGUAGES = Set.of("ar", "arc", "ckb", "dv", "fa", "he", "iw", "ks", "ku",
            "ps", "sd", "syr", "ug", "ur", "yi");

    private static final Set<String> NESTED = Set.of("blockquote", "ul", "ol", "li", "table", "section", "dl");

    private static final Pattern TAG = Pattern.compile("<(/?)([A-Za-z][A-Za-z0-9]*)((?:\\s[^<>]*?)?)(/?)>");

    private static final Pattern ATTR = Pattern.compile(
            "([A-Za-z_:][A-Za-z0-9_:.-]*)\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s\"'=<>`]+)");

    private static final Pattern IMG = Pattern.compile("<img\\b[^<>]*?/?>", Pattern.CASE_INSENSITIVE);

    private static final Pattern THEAD = Pattern.compile("<thead>(.*?)</thead>", Pattern.DOTALL);

    private static final Pattern TH = Pattern.compile("<th(?=[\\s>])((?:\\s[^<>]*?)?)>");

    private static final Pattern VOID = Pattern.compile("<(br|hr|input|col|wbr|source)((?:\\s[^<>]*?)?)\\s*>");

    private static final Pattern ID = Pattern.compile("\\sid=\"([^\"]+)\"");

    private static final Pattern LOCAL_LINK = Pattern.compile("href=\"#([^\"]+)\"");

    private static final Pattern LANGUAGE_TAG = Pattern.compile("[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8}){0,7}");

    private record Heading(int level, String title, int chapter, String id) {}

    private record Media(String file, String type) {}

    private MarkdownEpub() {}

    public static void convert(Path markdown, Path epub) throws IOException {
        long bytes = Files.size(markdown);
        if (bytes > MAX_MARKDOWN_BYTES) {
            throw new IOException("The Markdown file is larger than " + (MAX_MARKDOWN_BYTES >> 20) + " MB");
        }
        Path base = markdown.toAbsolutePath().getParent();
        try (OutputStream out = Files.newOutputStream(epub)) {
            write(Files.readAllBytes(markdown), base, out);
        }
    }

    public static void write(byte[] bytes, Path base, OutputStream out) throws IOException {
        String text = MarkdownPage.decode(bytes);
        if (!text.isEmpty() && text.charAt(0) == '﻿') {
            text = text.substring(1);
        }
        FrontMatter front = FrontMatter.of(text);
        Node document = MarkdownPage.parseDocument(front.body());
        String title = front.title() != null && !front.title().isBlank() ? front.title().strip()
                : MarkdownPage.firstHeadingText(document);
        if (title == null || title.isBlank()) {
            title = "Document";
        } else {
            title = title.strip();
        }
        String language = front.language() != null && LANGUAGE_TAG.matcher(front.language().strip()).matches()
                ? front.language().strip() : "und";
        String body = MarkdownPage.bodyHtml(document);

        List<String> chapters = splitChapters(body);
        Map<String, Integer> idChapter = new HashMap<>();
        for (int i = 0; i < chapters.size(); i++) {
            Matcher ids = ID.matcher(chapters.get(i));
            while (ids.find()) {
                idChapter.putIfAbsent(ids.group(1), i);
            }
        }

        Map<String, Media> byHash = new LinkedHashMap<>();
        Map<String, byte[]> packaged = new LinkedHashMap<>();
        List<Media> media = new ArrayList<>();
        long packagedBytes = 0;
        List<String> rendered = new ArrayList<>();
        List<Heading> headings = new ArrayList<>();
        for (int i = 0; i < chapters.size(); i++) {
            String chapter = tables(chapters.get(i));
            ImageResult images = images(chapter, base, byHash, packaged, media);
            packagedBytes += images.addedBytes();
            if (packagedBytes > MAX_PACKAGED_BYTES) {
                throw new IOException("The Markdown pictures are larger than "
                        + (MAX_PACKAGED_BYTES >> 20) + " MB");
            }
            chapter = voids(images.html());
            chapter = links(chapter, idChapter, i);
            StringBuilder sectioned = new StringBuilder(chapter.length() + 1024);
            section(chapter, i, headings, sectioned);
            rendered.add(sectioned.toString());
        }

        String css = MarkdownPage.markdownCss().replaceFirst("(?s)^\\s*@page\\s*\\{[^}]*\\}", "").strip() + "\n";
        String uid = "urn:uuid:" + UUID.nameUUIDFromBytes((title + "\n" + front.author() + "\n" + language + "\n"
                + front.description() + "\n" + headings).getBytes(StandardCharsets.UTF_8));

        try (FixedTimeZip zip = new FixedTimeZip(out, StandardCharsets.UTF_8)) {
            ZipParts.stored(zip, "mimetype", "application/epub+zip".getBytes(StandardCharsets.US_ASCII));
            for (int i = 0; i < rendered.size(); i++) {
                entry(zip, "OEBPS/" + chapterFile(i), xhtml(chapterTitle(headings, i, title), language,
                        "../styles/book.css", rendered.get(i)).getBytes(StandardCharsets.UTF_8));
            }
            for (Media m : media) {
                ZipParts.picture(zip, "OEBPS/" + m.file(), packaged.get(m.file()));
            }
            entry(zip, "OEBPS/styles/book.css", css.getBytes(StandardCharsets.UTF_8));
            entry(zip, "OEBPS/nav.xhtml",
                    nav(title, language, headings, rendered.size()).getBytes(StandardCharsets.UTF_8));
            entry(zip, "OEBPS/toc.ncx", ncx(title, uid, headings, rendered.size()).getBytes(StandardCharsets.UTF_8));
            entry(zip, "OEBPS/content.opf",
                    opf(title, front, language, uid, media, rendered.size()).getBytes(StandardCharsets.UTF_8));
            entry(zip, "META-INF/container.xml", ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                    + "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">\n"
                    + "<rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>"
                    + "</rootfiles>\n</container>\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    private record ImageResult(String html, long addedBytes) {}

    private static String chapterFile(int chapter) {
        return "text/ch" + (chapter + 1) + ".xhtml";
    }

    private static String chapterTitle(List<Heading> headings, int chapter, String fallback) {
        for (Heading h : headings) {
            if (h.chapter() == chapter) {
                return h.title();
            }
        }
        return fallback;
    }

    private static void entry(FixedTimeZip zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    private static List<String> splitChapters(String body) {
        List<Integer> starts = new ArrayList<>();
        starts.add(0);
        int nested = 0;
        Matcher tags = TAG.matcher(body);
        while (tags.find()) {
            String name = tags.group(2).toLowerCase(Locale.ROOT);
            boolean closing = !tags.group(1).isEmpty();
            boolean selfClosing = !tags.group(4).isEmpty();
            if (NESTED.contains(name)) {
                nested = closing ? Math.max(0, nested - 1) : nested + (selfClosing ? 0 : 1);
            } else if (name.equals("h1") && !closing && !selfClosing && nested == 0) {
                int start = starts.get(starts.size() - 1);
                int at = tags.start();
                if (body.substring(start, at).isBlank()) {
                    starts.set(starts.size() - 1, at);
                } else {
                    starts.add(at);
                }
            }
        }
        List<String> chapters = new ArrayList<>();
        for (int i = 0; i < starts.size(); i++) {
            int end = i + 1 < starts.size() ? starts.get(i + 1) : body.length();
            String chapter = body.substring(starts.get(i), end).strip();
            if (!chapter.isEmpty() || chapters.isEmpty()) {
                chapters.add(chapter);
            }
        }
        return chapters;
    }

    private static String tables(String html) {
        Matcher thead = THEAD.matcher(html);
        StringBuilder out = new StringBuilder(html.length());
        while (thead.find()) {
            String head = TH.matcher(thead.group(1)).replaceAll(m -> {
                String attrs = m.group(1) == null ? "" : m.group(1);
                return Matcher.quoteReplacement(
                        attrs.contains("scope=") ? m.group(0) : "<th" + attrs + " scope=\"col\">");
            });
            thead.appendReplacement(out, Matcher.quoteReplacement("<thead>" + head + "</thead>"));
        }
        thead.appendTail(out);
        return out.toString();
    }

    private static ImageResult images(String html, Path base, Map<String, Media> byHash,
            Map<String, byte[]> packaged, List<Media> media) {
        Matcher imgs = IMG.matcher(html);
        StringBuilder out = new StringBuilder(html.length());
        long added = 0;
        while (imgs.find()) {
            Map<String, String> attrs = new LinkedHashMap<>();
            Matcher attr = ATTR.matcher(imgs.group());
            while (attr.find()) {
                attrs.put(attr.group(1).toLowerCase(Locale.ROOT), unquoted(attr.group(2)));
            }
            String src = attrs.get("src");
            String file = null;
            if (src != null && !src.isBlank() && !src.startsWith("#")) {
                byte[] data = dataUri(src);
                if (data == null && base != null && !scheme(src)) {
                    data = local(src, base);
                }
                if (data != null && data.length <= MAX_IMAGE_BYTES) {
                    String type = mediaType(src, data);
                    if (type != null) {
                        String hash = sha1(data);
                        Media known = byHash.get(hash);
                        if (known == null) {
                            String ext = type.equals("image/jpeg") ? "jpg"
                                    : type.equals("image/svg+xml") ? "svg" : type.equals("image/webp") ? "webp"
                                            : type.substring("image/".length());
                            known = new Media("images/p" + (media.size() + 1) + "." + ext, type);
                            byHash.put(hash, known);
                            packaged.put(known.file(), data);
                            media.add(known);
                        } else if (packaged.containsKey(known.file())) {
                            // a repeat of a picture already packaged adds no bytes
                            data = null;
                        }
                        if (data != null) {
                            added += data.length;
                        }
                        file = known.file();
                    }
                }
            }
            if (file == null) {
                // No packaged picture (remote, missing, or unusable source). An <img> without
                // src is invalid EPUB content, so degrade to the alt text alone.
                String alt = attrs.getOrDefault("alt", "");
                imgs.appendReplacement(out,
                        Matcher.quoteReplacement(alt.isBlank() ? "" : xmlText(alt)));
                continue;
            }
            StringBuilder tag = new StringBuilder("<img");
            for (Map.Entry<String, String> a : attrs.entrySet()) {
                if (a.getKey().equals("src")) {
                    tag.append(" src=\"../").append(file).append('"');
                } else if (!a.getKey().equals("alt")) {
                    tag.append(' ').append(a.getKey()).append("=\"")
                            .append(a.getValue().replace("\"", "&quot;")).append('"');
                }
            }
            tag.append(" alt=\"").append(attrs.getOrDefault("alt", "").replace("\"", "&quot;")).append("\"/>");
            imgs.appendReplacement(out, Matcher.quoteReplacement(tag.toString()));
        }
        imgs.appendTail(out);
        return new ImageResult(out.toString(), added);
    }

    private static boolean scheme(String src) {
        return src.startsWith("//") || Pattern.compile("(?i)^[a-z][a-z0-9+.-]*:").matcher(src).find();
    }

    private static byte[] dataUri(String src) {
        if (!src.toLowerCase(Locale.ROOT).startsWith("data:")) {
            return null;
        }
        int comma = src.indexOf(',');
        if (comma < 0 || !src.substring(0, comma).toLowerCase(Locale.ROOT).endsWith(";base64")) {
            return null;
        }
        try {
            return Base64.getDecoder().decode(src.substring(comma + 1).strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static byte[] local(String src, Path base) {
        String path = src;
        int cut = path.length();
        int query = path.indexOf('?');
        int fragment = path.indexOf('#');
        if (query >= 0) {
            cut = Math.min(cut, query);
        }
        if (fragment >= 0) {
            cut = Math.min(cut, fragment);
        }
        path = path.substring(0, cut);
        if (path.isEmpty()) {
            return null;
        }
        try {
            path = URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
        Path resolved = base.resolve(path).normalize();
        if (!resolved.startsWith(base.normalize()) || !Files.isRegularFile(resolved)) {
            return null;
        }
        try {
            if (Files.size(resolved) > MAX_IMAGE_BYTES) {
                return null;
            }
            return Files.readAllBytes(resolved);
        } catch (IOException e) {
            return null;
        }
    }

    private static String mediaType(String src, byte[] data) {
        String sniffed = sniff(data);
        if (sniffed != null) {
            return sniffed;
        }
        String lower = src.toLowerCase(Locale.ROOT);
        if (lower.startsWith("data:image/png")) {
            return "image/png";
        }
        if (lower.startsWith("data:image/jpeg") || lower.startsWith("data:image/jpg")) {
            return "image/jpeg";
        }
        if (lower.startsWith("data:image/gif")) {
            return "image/gif";
        }
        if (lower.startsWith("data:image/svg+xml")) {
            return "image/svg+xml";
        }
        if (lower.startsWith("data:image/webp")) {
            return "image/webp";
        }
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".gif")) {
            return "image/gif";
        }
        if (lower.endsWith(".svg")) {
            return "image/svg+xml";
        }
        if (lower.endsWith(".webp")) {
            return "image/webp";
        }
        return null;
    }

    private static String sniff(byte[] data) {
        if (data.length >= 4 && (data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') {
            return "image/png";
        }
        if (data.length >= 3 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (data.length >= 4 && data[0] == 'G' && data[1] == 'I' && data[2] == 'F' && data[3] == '8') {
            return "image/gif";
        }
        if (data.length >= 12 && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
            return "image/webp";
        }
        String head = new String(data, 0, Math.min(data.length, 4096), StandardCharsets.UTF_8)
                .toLowerCase(Locale.ROOT);
        String stripped = head.strip();
        if (stripped.startsWith("<") && stripped.contains("<svg")) {
            return "image/svg+xml";
        }
        return null;
    }

    /** Escapes text for XHTML content, leaving existing entities (from the renderer) intact. */
    private static String xmlText(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '<') {
                out.append("&lt;");
            } else if (c == '>') {
                out.append("&gt;");
            } else if (c == '&' && !entityAt(text, i)) {
                out.append("&amp;");
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static boolean entityAt(String text, int at) {
        int semi = text.indexOf(';', at);
        if (semi < 0 || semi - at > 10) {
            return false;
        }
        return text.substring(at + 1, semi).matches("#[0-9]+|#x[0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]*");
    }

    private static String unquoted(String value) {
        if (value.length() >= 2 && (value.charAt(0) == '"' || value.charAt(0) == '\'')
                && value.charAt(value.length() - 1) == value.charAt(0)) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    private static String voids(String html) {
        return VOID.matcher(html).replaceAll(v -> {
            String tag = v.group();
            if (tag.endsWith("/>")) {
                return Matcher.quoteReplacement(tag);
            }
            String attrs = v.group(2) == null ? "" : v.group(2);
            return Matcher.quoteReplacement("<" + v.group(1) + attrs + "/>");
        });
    }

    private static String links(String html, Map<String, Integer> idChapter, int chapter) {
        return LOCAL_LINK.matcher(html).replaceAll(m -> {
            Integer target = idChapter.get(m.group(1));
            String href = target == null || target == chapter ? "#" + m.group(1)
                    : "ch" + (target + 1) + ".xhtml#" + m.group(1);
            return Matcher.quoteReplacement("href=\"" + href + "\"");
        });
    }

    private static void section(String html, int chapter, List<Heading> headings, StringBuilder out) {
        Deque<Integer> open = new ArrayDeque<>();
        int nested = 0;
        int at = 0;
        Matcher tags = TAG.matcher(html);
        while (tags.find()) {
            String name = tags.group(2).toLowerCase(Locale.ROOT);
            boolean closing = !tags.group(1).isEmpty();
            boolean selfClosing = !tags.group(4).isEmpty();
            int level = headingLevel(name);
            if (level > 0 && !closing && !selfClosing && nested == 0) {
                out.append(html, at, tags.start());
                while (!open.isEmpty() && open.peek() >= level) {
                    out.append("</section>");
                    open.pop();
                }
                out.append("<section>");
                at = tags.start();
                int close = html.indexOf("</h" + level + ">", tags.end());
                String title = close < 0 ? "" : plainText(html.substring(tags.end(), close));
                if (!title.isBlank()) {
                    headings.add(new Heading(level, title, chapter, idOf(tags.group(3))));
                }
                open.push(level);
            } else if (NESTED.contains(name)) {
                nested = closing ? Math.max(0, nested - 1) : nested + (selfClosing ? 0 : 1);
            }
        }
        out.append(html, at, html.length());
        while (!open.isEmpty()) {
            out.append("</section>");
            open.pop();
        }
    }

    private static int headingLevel(String name) {
        return name.length() == 2 && name.charAt(0) == 'h' && name.charAt(1) >= '1' && name.charAt(1) <= '6'
                ? name.charAt(1) - '0' : 0;
    }

    private static String idOf(String attrs) {
        if (attrs == null) {
            return null;
        }
        Matcher id = ID.matcher("<x" + attrs + ">");
        return id.find() ? id.group(1) : null;
    }

    private static String plainText(String html) {
        String text = TAG.matcher(html).replaceAll("");
        return unescape(text).replaceAll("\\s+", " ").strip();
    }

    private static String unescape(String s) {
        StringBuilder out = new StringBuilder(s.length());
        Matcher entities = Pattern.compile("&(#x[0-9A-Fa-f]+|#[0-9]+|lt|gt|quot|apos|amp);").matcher(s);
        while (entities.find()) {
            String entity = entities.group(1);
            String replacement;
            try {
                replacement = switch (entity) {
                    case "lt" -> "<";
                    case "gt" -> ">";
                    case "quot" -> "\"";
                    case "apos" -> "'";
                    case "amp" -> "&";
                    default -> {
                        int cp = entity.startsWith("#x") ? Integer.parseInt(entity.substring(2), 16)
                                : Integer.parseInt(entity.substring(1));
                        yield Character.isValidCodePoint(cp) ? new String(Character.toChars(cp)) : "";
                    }
                };
            } catch (RuntimeException e) {
                replacement = "";
            }
            entities.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        entities.appendTail(out);
        return out.toString();
    }

    private static String xhtml(String title, String language, String css, String body) {
        StringBuilder sb = new StringBuilder(body.length() + 512);
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<!DOCTYPE html>\n")
                .append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"");
        if (!"und".equals(language)) {
            sb.append(" lang=\"").append(language).append("\" xml:lang=\"").append(language).append('"');
        }
        sb.append(">\n<head>\n<meta charset=\"utf-8\"/>\n<title>").append(escaped(title))
                .append("</title>\n<link rel=\"stylesheet\" type=\"text/css\" href=\"").append(css)
                .append("\"/>\n</head>\n<body>\n").append(body).append("\n</body>\n</html>\n");
        return sb.toString();
    }

    private static List<Heading> entries(List<Heading> headings, String fallback) {
        List<Heading> entries = new ArrayList<>(headings);
        if (entries.isEmpty()) {
            entries.add(new Heading(1, fallback, 0, null));
        } else if (entries.get(0).chapter() != 0) {
            entries.add(0, new Heading(entries.get(0).level(), "Start", 0, null));
        }
        return entries;
    }

    private static String nav(String title, String language, List<Heading> headings, int chapters) {
        List<Heading> entries = entries(headings, title);
        int base = entries.stream().mapToInt(Heading::level).min().orElse(1);
        StringBuilder sb = new StringBuilder(xhtml(title, language, "styles/book.css", ""));
        sb.setLength(sb.indexOf("<body>\n") + "<body>\n".length());
        sb.append("<nav epub:type=\"toc\" id=\"toc\">\n<h1>Contents</h1>\n");
        int depth = 0;
        for (Heading e : entries) {
            int level = Math.min(e.level() - base + 1, depth + 1);
            if (level > depth) {
                while (depth < level) {
                    sb.append(depth == 0 ? "<ol>\n" : "\n<ol>\n");
                    depth++;
                }
            } else {
                sb.append("</li>\n");
                while (depth > level) {
                    sb.append("</ol>\n</li>\n");
                    depth--;
                }
            }
            sb.append("<li><a href=\"").append(chapterFile(e.chapter()))
                    .append(e.id() == null ? "" : "#" + escapedAttr(e.id())).append("\">")
                    .append(escaped(e.title())).append("</a>");
        }
        if (depth > 0) {
            sb.append("</li>\n");
            while (--depth > 0) {
                sb.append("</ol>\n</li>\n");
            }
            sb.append("</ol>\n");
        }
        sb.append("</nav>\n<nav epub:type=\"landmarks\" id=\"landmarks\" hidden=\"hidden\">\n<h2>Guide</h2>\n<ol>\n")
                .append("<li><a epub:type=\"bodymatter\" href=\"").append(chapterFile(0))
                .append("\">Start</a></li>\n</ol>\n</nav>\n</body>\n</html>\n");
        return sb.toString();
    }

    private static String ncx(String title, String uid, List<Heading> headings, int chapters) {
        List<Heading> entries = entries(headings, title);
        int base = entries.stream().mapToInt(Heading::level).min().orElse(1);
        StringBuilder points = new StringBuilder(2048);
        int depth = 0;
        int deepest = 1;
        int order = 0;
        for (Heading e : entries) {
            int level = Math.min(e.level() - base + 1, depth + 1);
            while (depth >= level) {
                points.append("</navPoint>\n");
                depth--;
            }
            order++;
            depth++;
            deepest = Math.max(deepest, depth);
            points.append("<navPoint id=\"np").append(order).append("\" playOrder=\"").append(order)
                    .append("\"><navLabel><text>").append(escaped(e.title()))
                    .append("</text></navLabel><content src=\"").append(chapterFile(e.chapter()))
                    .append(e.id() == null ? "" : "#" + escapedAttr(e.id())).append("\"/>");
            points.append('\n');
        }
        while (depth-- > 0) {
            points.append("</navPoint>\n");
        }
        StringBuilder sb = new StringBuilder(points.length() + 512);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                .append("<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">\n<head>\n")
                .append("<meta name=\"dtb:uid\" content=\"").append(uid).append("\"/>\n")
                .append("<meta name=\"dtb:depth\" content=\"").append(deepest).append("\"/>\n")
                .append("<meta name=\"dtb:totalPageCount\" content=\"0\"/>\n")
                .append("<meta name=\"dtb:maxPageNumber\" content=\"0\"/>\n</head>\n<docTitle><text>")
                .append(escaped(title)).append("</text></docTitle>\n<navMap>\n").append(points)
                .append("</navMap>\n</ncx>\n");
        return sb.toString();
    }

    private static String opf(String title, FrontMatter front, String language, String uid,
            List<Media> media, int chapters) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                .append("<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"uid\">\n")
                .append("<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n")
                .append("<dc:identifier id=\"uid\">").append(uid).append("</dc:identifier>\n")
                .append("<dc:title>").append(escaped(title)).append("</dc:title>\n")
                .append("<dc:language>").append(escaped(language)).append("</dc:language>\n");
        if (front.author() != null && !front.author().isBlank()) {
            sb.append("<dc:creator>").append(escaped(front.author().strip())).append("</dc:creator>\n");
        }
        if (front.description() != null && !front.description().isBlank()) {
            sb.append("<dc:description>").append(escaped(front.description().strip())).append("</dc:description>\n");
        }
        sb.append("<meta property=\"dcterms:modified\">").append(Timestamps.now()).append("</meta>\n")
                .append("<meta name=\"generator\" content=\"Stirling Office Convert\"/>\n")
                .append("</metadata>\n<manifest>\n")
                .append("<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n")
                .append("<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n")
                .append("<item id=\"css\" href=\"styles/book.css\" media-type=\"text/css\"/>\n");
        for (int i = 0; i < chapters; i++) {
            sb.append("<item id=\"ch").append(i + 1).append("\" href=\"").append(chapterFile(i))
                    .append("\" media-type=\"application/xhtml+xml\"/>\n");
        }
        for (int i = 0; i < media.size(); i++) {
            Media m = media.get(i);
            sb.append("<item id=\"img").append(i + 1).append("\" href=\"").append(m.file())
                    .append("\" media-type=\"").append(m.type()).append("\"/>\n");
        }
        sb.append("</manifest>\n<spine toc=\"ncx\"");
        String primary = language.toLowerCase(Locale.ROOT).split("-")[0];
        sb.append(RTL_LANGUAGES.contains(primary) ? " page-progression-direction=\"rtl\">\n" : ">\n");
        for (int i = 0; i < chapters; i++) {
            sb.append("<itemref idref=\"ch").append(i + 1).append("\"/>\n");
        }
        sb.append("</spine>\n</package>\n");
        return sb.toString();
    }

    private static String escaped(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                default -> {
                    if (c >= 0x20 || c == '\t' || c == '\n' || c == '\r') {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    private static String escapedAttr(String s) {
        return escaped(s).replace("\"", "&quot;");
    }

    private static String sha1(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
