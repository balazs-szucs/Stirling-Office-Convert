package stirling.software.officeconvert.html;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.sink.Timestamps;

/** Writes a true MOBI6 book (BOOKMOBI Palm database, PalmDOC text, version 6) from the EPUB the book sink wrote, as
 * {@code Kf8Writer} writes a KF8 one. No KF8 records and no HuffCDIC: text is PalmDOC only. */
final class Mobi6Book {

    private static final int RECORD_SIZE = 4096;

    private static final int HEADER_LENGTH = 264;

    private static final int MAX_RECORDS = 65_000;

    // ten '#' can never be a real filepos here, and keep the width the replacement needs
    private static final String PLACEHOLDER = "##########";

    private static final Pattern TITLE = Pattern.compile("<dc:title>(.*?)</dc:title>", Pattern.DOTALL);

    private static final Pattern CREATOR = Pattern.compile("<dc:creator>(.*?)</dc:creator>", Pattern.DOTALL);

    private static final Pattern IDENTIFIER = Pattern.compile("<dc:identifier[^>]*>(.*?)</dc:identifier>", Pattern.DOTALL);

    private static final Pattern ITEM = Pattern.compile("<item id=\"([^\"]+)\" href=\"([^\"]+)\" media-type=\"([^\"]+)\"");

    private static final Pattern ITEMREF = Pattern.compile("<itemref idref=\"([^\"]+)\"");

    private static final Pattern NAV_POINT = Pattern.compile(
            "<navPoint\\b|</navPoint>|<navLabel><text>(.*?)</text></navLabel><content src=\"([^\"]*)\"", Pattern.DOTALL);

    private static final Pattern COVER = Pattern.compile(
            "<item id=\"[^\"]+\" href=\"([^\"]+)\" media-type=\"image/(?:jpeg|png)\" properties=\"cover-image\"");

    private static final Pattern IMG = Pattern.compile("<img\\b[^<>]*>", Pattern.CASE_INSENSITIVE);

    private static final Pattern LINK = Pattern.compile("<a\\b[^<>]*>", Pattern.CASE_INSENSITIVE);

    private static final Pattern SRC = Pattern.compile("src=\"([^\"]*)\"");

    private static final Pattern ALT = Pattern.compile("alt=\"([^\"]*)\"");

    private static final Pattern HREF = Pattern.compile("href=\"([^\"]*)\"");

    private static final Pattern ID = Pattern.compile("\\sid=\"([^\"]+)\"");

    private record Target(String path, String id) {}

    private record TocEntry(String title, Target target) {}

    private record Chapter(String path, String body, Map<String, Integer> anchors) {}

    private String title = "Document";

    private String author;

    private String identifier;

    private String coverPath;

    private final List<TocEntry> toc = new ArrayList<>();

    private final List<String> spine = new ArrayList<>();

    private final List<Chapter> chapters = new ArrayList<>();

    private final List<Target> links = new ArrayList<>();

    private final Map<String, Integer> imageIndex = new HashMap<>();

    private final List<ZipEntry> imageEntries = new ArrayList<>();

    private int cover = -1;

    private Mobi6Book() {}

    static void write(Path epub, OutputStream out) throws IOException {
        Mobi6Book book = new Mobi6Book();
        try (ZipFile zip = new ZipFile(epub.toFile(), StandardCharsets.UTF_8)) {
            book.read(zip);
            book.write(zip, out);
        }
    }

    private void read(ZipFile zip) throws IOException {
        String opf = text(zip, "OEBPS/content.opf");
        Matcher t = TITLE.matcher(opf);
        if (t.find()) {
            String value = unescape(t.group(1)).strip();
            if (!value.isEmpty()) {
                title = value;
            }
        }
        Matcher c = CREATOR.matcher(opf);
        if (c.find()) {
            String value = unescape(c.group(1)).strip();
            author = value.isEmpty() ? null : value;
        }
        Matcher id = IDENTIFIER.matcher(opf);
        if (id.find()) {
            String value = unescape(id.group(1)).strip();
            identifier = value.isEmpty() ? null : value;
        }
        if (identifier == null) {
            identifier = "urn:uuid:" + UUID.nameUUIDFromBytes(
                    (title + "\n" + (author == null ? "" : author)).getBytes(StandardCharsets.UTF_8));
        }
        Matcher refs = ITEMREF.matcher(opf);
        while (refs.find()) {
            spine.add(refs.group(1));
        }
        Map<String, String> hrefs = new HashMap<>();
        Matcher items = ITEM.matcher(opf);
        while (items.find()) {
            hrefs.put(items.group(1), items.group(2));
        }
        Matcher coverItem = COVER.matcher(opf);
        if (coverItem.find()) {
            coverPath = resolve("", unescape(coverItem.group(1)));
            Integer coverIndex = image(zip, coverPath);
            if (coverIndex != null) {
                cover = coverIndex - 1;
            }
        }
        ZipEntry ncx = zip.getEntry("OEBPS/toc.ncx");
        if (ncx != null) {
            Matcher m = NAV_POINT.matcher(text(zip, "OEBPS/toc.ncx"));
            while (m.find()) {
                if (m.group().startsWith("<navLabel>")) {
                    toc.add(new TocEntry(unescape(m.group(1)).strip(), target("", m.group(2))));
                }
            }
        }
        for (String itemId : spine) {
            String href = hrefs.get(itemId);
            if (href == null) {
                continue;
            }
            PdfFiles.stopIfInterrupted();
            String path = resolve("", unescape(href));
            String html = text(zip, "OEBPS/" + path);
            int open = html.indexOf("<body");
            int openEnd = open < 0 ? -1 : html.indexOf('>', open) + 1;
            int close = html.lastIndexOf("</body>");
            if (open < 0 || openEnd <= 0 || close < openEnd) {
                throw new IOException("A chapter of the book has no body");
            }
            String body = html.substring(openEnd, close);
            String rewritten = rewrite(zip, path, body);
            Map<String, Integer> anchors = new LinkedHashMap<>();
            Matcher ids = ID.matcher(rewritten);
            while (ids.find()) {
                int at = rewritten.lastIndexOf('<', ids.start());
                if (at >= 0) {
                    anchors.putIfAbsent(ids.group(1), at);
                }
            }
            chapters.add(new Chapter(path, rewritten, anchors));
        }
        if (chapters.isEmpty()) {
            throw new IOException("The book has no chapters");
        }
    }

    private String rewrite(ZipFile zip, String path, String body) {
        String s = body.replaceAll("<link\\b[^<>]*>", "")
                .replaceAll("\\s+epub:type=\"[^\"]*\"", "");
        s = pictures(zip, path, s);
        return anchors(path, s);
    }

    private String pictures(ZipFile zip, String path, String s) {
        Matcher m = IMG.matcher(s);
        StringBuilder out = new StringBuilder(s.length());
        while (m.find()) {
            String tag = m.group();
            Matcher src = SRC.matcher(tag);
            String replacement = tag;
            if (src.find()) {
                String resolved = resolve(path, unescape(src.group(1)));
                Integer recindex = image(zip, resolved);
                if (recindex == null) {
                    Matcher alt = ALT.matcher(tag);
                    replacement = alt.find() ? alt.group(1) : "";
                } else {
                    String index = String.format(Locale.ROOT, "%05d", recindex);
                    replacement = tag.substring(0, src.start()) + "recindex=\"" + index + "\""
                            + tag.substring(src.end());
                }
            }
            m.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(out);
        return out.toString();
    }

    private Integer image(ZipFile zip, String resolved) {
        if (resolved.toLowerCase(Locale.ROOT).endsWith(".svg")) {
            return null;
        }
        Integer known = imageIndex.get(resolved);
        if (known != null) {
            return known;
        }
        ZipEntry entry = zip.getEntry("OEBPS/" + resolved);
        if (entry == null || entry.getSize() < 0 || entry.getSize() > Integer.MAX_VALUE - 16
                || !picture(zip, entry)) {
            return null;
        }
        imageEntries.add(entry);
        int recindex = imageEntries.size();
        imageIndex.put(resolved, recindex);
        return recindex;
    }

    private static boolean picture(ZipFile zip, ZipEntry entry) {
        try (InputStream in = zip.getInputStream(entry)) {
            byte[] head = in.readNBytes(4);
            if (head.length < 2) {
                return false;
            }
            return (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8
                    || head.length >= 4 && (head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N'
                    || head[0] == 'G' && head[1] == 'I' && head[2] == 'F' && head[3] == '8'
                    || head[0] == 'B' && head[1] == 'M';
        } catch (IOException e) {
            return false;
        }
    }

    private String anchors(String path, String s) {
        Matcher m = LINK.matcher(s);
        StringBuilder out = new StringBuilder(s.length());
        while (m.find()) {
            String tag = m.group();
            Matcher href = HREF.matcher(tag);
            String replacement = tag;
            if (href.find()) {
                String value = unescape(href.group(1));
                if (!value.isEmpty() && !value.matches("(?i)^[a-z][a-z0-9+.-]*:.*")) {
                    int hash = value.indexOf('#');
                    String file = hash < 0 ? value : value.substring(0, hash);
                    String fragment = hash < 0 || hash == value.length() - 1 ? null : value.substring(hash + 1);
                    String targetPath = file.isEmpty() ? path : resolve(path, file);
                    links.add(new Target(targetPath, fragment));
                    replacement = tag.substring(0, href.start()) + "filepos=\"" + PLACEHOLDER + "\""
                            + tag.substring(href.end());
                }
            }
            m.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(out);
        return out.toString();
    }

    private void write(ZipFile zip, OutputStream out) throws IOException {
        // the cover was registered first in read(), so it is recindex 1 and EXTH 201 names offset 0;
        // inline pictures follow it in the order the chapters mention them
        byte[] text = assemble();
        List<byte[]> records = new ArrayList<>();
        records.add(null);
        for (int from = 0; from < text.length;) {
            PdfFiles.stopIfInterrupted();
            int to = Math.min(text.length, from + RECORD_SIZE);
            while (to < text.length && to > from && (text[to] & 0xC0) == 0x80) {
                to--;
            }
            if (to == from) {
                to = Math.min(text.length, from + RECORD_SIZE);
            }
            records.add(PalmDoc.compress(text, from, to));
            from = to;
        }
        if (records.size() - 1 < 1) {
            records.add(PalmDoc.compress(text, 0, 0));
        }
        int textRecords = records.size() - 1;
        int firstImage = imageEntries.isEmpty() ? -1 : records.size();
        for (int i = 0; i < imageEntries.size(); i++) {
            records.add(null);
        }
        if (records.size() > MAX_RECORDS) {
            throw new IOException("The book is too large for the MOBI format");
        }
        records.set(0, recordZero(text.length, textRecords, firstImage));
        pdb(records, zip, firstImage, out);
    }

    private byte[] assemble() {
        List<Target> queue = new ArrayList<>();
        StringBuilder html = new StringBuilder();
        html.append("<html><head><title>").append(escape(title)).append("</title><guide>");
        Target textStart = new Target("", null);
        if (toc.isEmpty()) {
            queue.add(new Target(chapters.get(0).path(), null));
        } else {
            queue.add(toc.get(0).target());
        }
        html.append("<reference type=\"toc\" title=\"Table of Contents\" filepos=\"").append(PLACEHOLDER)
                .append("\"/>");
        queue.add(textStart);
        html.append("<reference type=\"text\" title=\"").append(escape(title)).append("\" filepos=\"")
                .append(PLACEHOLDER).append("\"/></guide></head><body>");
        int textStartChar = html.length();
        if (cover >= 0) {
            html.append("<p><img recindex=\"")
                    .append(String.format(Locale.ROOT, "%05d", cover + 1)).append("\"/></p>");
        }
        Map<String, Integer> anchorChars = new HashMap<>();
        Map<String, Integer> chapterChars = new HashMap<>();
        for (int i = 0; i < chapters.size(); i++) {
            Chapter chapter = chapters.get(i);
            if (i > 0) {
                html.append("<mbp:pagebreak/>");
            }
            int start = html.length();
            chapterChars.putIfAbsent(chapter.path(), start);
            chapter.anchors().forEach((id, at) -> anchorChars.putIfAbsent(chapter.path() + "#" + id, start + at));
            html.append(chapter.body());
        }
        queue.addAll(links);
        html.append("</body></html>");
        String full = html.toString();
        byte[] bytes = full.getBytes(StandardCharsets.UTF_8);
        Map<Integer, Integer> byteAt = byteOffsets(full, queue, chapterChars, anchorChars, textStartChar);
        int cursor = 0;
        for (Target target : queue) {
            int at = indexOf(bytes, PLACEHOLDER.getBytes(StandardCharsets.US_ASCII), cursor);
            if (at < 0) {
                break;
            }
            String value = String.format(Locale.ROOT, "%010d", byteAt.getOrDefault(charAt(target, chapterChars,
                    anchorChars, textStartChar), 0));
            byte[] replacement = value.getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(replacement, 0, bytes, at, replacement.length);
            cursor = at + replacement.length;
        }
        return bytes;
    }

    private static int charAt(Target target, Map<String, Integer> chapterChars, Map<String, Integer> anchorChars,
            int textStartChar) {
        if (target.path() == null || target.path().isEmpty()) {
            return textStartChar;
        }
        if (target.id() != null) {
            Integer at = anchorChars.get(target.path() + "#" + target.id());
            if (at != null) {
                return at;
            }
        }
        return chapterChars.getOrDefault(target.path(), textStartChar);
    }

    private static Map<Integer, Integer> byteOffsets(String full, List<Target> queue,
            Map<String, Integer> chapterChars, Map<String, Integer> anchorChars, int textStartChar) {
        TreeMap<Integer, Integer> needed = new TreeMap<>();
        for (Target target : queue) {
            needed.put(charAt(target, chapterChars, anchorChars, textStartChar), 0);
        }
        Map<Integer, Integer> offsets = new HashMap<>();
        int bytes = 0;
        int i = 0;
        while (i < full.length()) {
            while (!needed.isEmpty() && needed.firstKey() == i) {
                offsets.put(i, bytes);
                needed.pollFirstEntry();
            }
            if (!needed.isEmpty() && needed.firstKey() < i) {
                break;
            }
            int cp = full.codePointAt(i);
            bytes += cp < 0x80 ? 1 : cp < 0x800 ? 2 : cp < 0x10000 ? 3 : 4;
            i += Character.charCount(cp);
        }
        while (!needed.isEmpty()) {
            offsets.put(needed.pollFirstEntry().getKey(), bytes);
        }
        return offsets;
    }

    private byte[] recordZero(long textLength, int textRecords, int firstImage) {
        byte[] h = new byte[16 + HEADER_LENGTH];
        Kf8Writer.put16(h, 0, 2);
        Kf8Writer.put32(h, 4, textLength);
        Kf8Writer.put16(h, 8, textRecords);
        Kf8Writer.put16(h, 10, RECORD_SIZE);
        Kf8Writer.put16(h, 12, 0);
        h[16] = 'M';
        h[17] = 'O';
        h[18] = 'B';
        h[19] = 'I';
        Kf8Writer.put32(h, 20, HEADER_LENGTH);
        Kf8Writer.put32(h, 24, 2);
        Kf8Writer.put32(h, 28, 65001);
        Kf8Writer.put32(h, 32, title.hashCode() & 0xFFFFFFFFL);
        Kf8Writer.put32(h, 36, 6);
        for (int off = 40; off <= 76; off += 4) {
            Kf8Writer.put32(h, off, 0xFFFFFFFFL);
        }
        Kf8Writer.put32(h, 80, 1L + textRecords);
        Kf8Writer.put32(h, 104, 0);
        Kf8Writer.put32(h, 108, firstImage < 0 ? 0xFFFFFFFFL : firstImage);
        Kf8Writer.put32(h, 112, 0xFFFFFFFFL);
        Kf8Writer.put32(h, 116, 0);
        Kf8Writer.put32(h, 128, 0x40);
        Kf8Writer.put32(h, 164, 0xFFFFFFFFL);
        Kf8Writer.put32(h, 168, 0xFFFFFFFFL);
        Kf8Writer.put32(h, 192, 0xFFFFFFFFL);
        Kf8Writer.put32(h, 200, 0xFFFFFFFFL);
        Kf8Writer.put32(h, 208, 0xFFFFFFFFL);
        Kf8Writer.put32(h, 240, 0);
        Kf8Writer.put32(h, 244, 0xFFFFFFFFL);
        Kf8Writer.put32(h, 248, 0xFFFFFFFFL);
        Kf8Writer.put32(h, 252, 0xFFFFFFFFL);
        Kf8Writer.put32(h, 256, 0xFFFFFFFFL);
        Kf8Writer.put32(h, 260, 0xFFFFFFFFL);
        byte[] exth = exth();
        byte[] name = title.getBytes(StandardCharsets.UTF_8);
        Kf8Writer.put32(h, 84, h.length + exth.length);
        Kf8Writer.put32(h, 88, name.length);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(h);
        out.writeBytes(exth);
        out.writeBytes(name);
        out.writeBytes(new byte[2]);
        while (out.size() % 4 != 0) {
            out.write(0);
        }
        return out.toByteArray();
    }

    private byte[] exth() {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        int count = 0;
        if (author != null && !author.isEmpty()) {
            count += entry(body, 100, author.getBytes(StandardCharsets.UTF_8));
        }
        count += entry(body, 501, "EBOK".getBytes(StandardCharsets.US_ASCII));
        count += entry(body, 503, title.getBytes(StandardCharsets.UTF_8));
        count += entry(body, 113, identifier.getBytes(StandardCharsets.UTF_8));
        if (cover >= 0) {
            count += entry(body, 201, u32(cover));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes("EXTH".getBytes(StandardCharsets.US_ASCII));
        Kf8Index.u32(out, 12L + body.size());
        Kf8Index.u32(out, count);
        out.writeBytes(body.toByteArray());
        while (out.size() % 4 != 0) {
            out.write(0);
        }
        return out.toByteArray();
    }

    private static int entry(ByteArrayOutputStream out, int type, byte[] value) {
        Kf8Index.u32(out, type);
        Kf8Index.u32(out, value.length + 8L);
        out.writeBytes(value);
        return 1;
    }

    private static byte[] u32(long v) {
        byte[] b = new byte[4];
        Kf8Writer.put32(b, 0, v);
        return b;
    }

    private void pdb(List<byte[]> records, ZipFile zip, int firstImage, OutputStream out) throws IOException {
        ByteArrayOutputStream h = new ByteArrayOutputStream();
        byte[] name = new byte[32];
        byte[] ascii = title.replaceAll("[^A-Za-z0-9]+", "_").getBytes(StandardCharsets.US_ASCII);
        if (ascii.length == 0) {
            ascii = new byte[] {'_'};
        }
        System.arraycopy(ascii, 0, name, 0, Math.min(31, ascii.length));
        h.writeBytes(name);
        Kf8Index.u16(h, 0);
        Kf8Index.u16(h, 0);
        long now = Timestamps.now().getEpochSecond();
        Kf8Index.u32(h, now);
        Kf8Index.u32(h, now);
        Kf8Index.u32(h, 0);
        Kf8Index.u32(h, 0);
        Kf8Index.u32(h, 0);
        Kf8Index.u32(h, 0);
        h.writeBytes("BOOKMOBI".getBytes(StandardCharsets.US_ASCII));
        Kf8Index.u32(h, 0);
        Kf8Index.u32(h, 0);
        Kf8Index.u16(h, records.size());
        long offset = 78 + 8L * records.size() + 2;
        for (int i = 0; i < records.size(); i++) {
            Kf8Index.u32(h, offset);
            Kf8Index.u32(h, 2L * i);
            offset += records.get(i) != null ? records.get(i).length
                    : imageEntries.get(i - firstImage).getSize();
        }
        h.writeBytes(new byte[2]);
        out.write(h.toByteArray());
        for (int i = 0; i < records.size(); i++) {
            if (records.get(i) != null) {
                out.write(records.get(i));
                continue;
            }
            PdfFiles.stopIfInterrupted();
            ZipEntry entry = imageEntries.get(i - firstImage);
            try (InputStream in = zip.getInputStream(entry)) {
                if (in.transferTo(out) != entry.getSize()) {
                    throw new IOException("A picture of the book changed size while it was written");
                }
            }
        }
    }

    private static Target target(String from, String href) {
        int hash = href.indexOf('#');
        String file = unescape(hash < 0 ? href : href.substring(0, hash));
        String id = hash < 0 || hash == href.length() - 1 ? null : href.substring(hash + 1);
        String path = file.isEmpty() ? from : resolve(from, file);
        return new Target(path, id);
    }

    private static String resolve(String from, String ref) {
        String dir = from.contains("/") ? from.substring(0, from.lastIndexOf('/') + 1) : "";
        List<String> steps = new ArrayList<>();
        for (String s : (dir + ref).split("/")) {
            if (s.equals("..")) {
                if (!steps.isEmpty()) {
                    steps.remove(steps.size() - 1);
                }
            } else if (!s.isEmpty() && !s.equals(".")) {
                steps.add(s);
            }
        }
        return String.join("/", steps);
    }

    private static int indexOf(byte[] b, byte[] needle, int from) {
        outer: for (int i = Math.max(0, from); i + needle.length <= b.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (b[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&amp;", "&");
    }

    private static String text(ZipFile zip, String name) throws IOException {
        byte[] b = read(zip, name);
        if (b == null) {
            throw new IOException("The book is missing " + name);
        }
        return new String(b, StandardCharsets.UTF_8);
    }

    private static byte[] read(ZipFile zip, String name) throws IOException {
        ZipEntry e = zip.getEntry(name);
        if (e == null) {
            return null;
        }
        try (InputStream in = zip.getInputStream(e)) {
            return in.readAllBytes();
        }
    }
}
