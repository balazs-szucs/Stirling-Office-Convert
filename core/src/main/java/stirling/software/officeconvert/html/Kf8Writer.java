package stirling.software.officeconvert.html;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.sink.Timestamps;

final class Kf8Writer {

    static final int RECORD = 4096;

    static final int CHUNK = 8192;

    static final int MAX_RECORDS = 65_000;

    private static final String POS = "kindle:pos:fid:&&&&:off:&&&&&&&&&&";

    private static final byte[] POS_BYTES = POS.getBytes(StandardCharsets.US_ASCII);

    private static final Pattern DOCTYPE = Pattern.compile("<!DOCTYPE html>\\s*");

    private static final Pattern EPUB_TYPE = Pattern.compile(" epub:type=\"[^\"]*\"");

    private static final Pattern LINK_CSS =
            Pattern.compile("<link rel=\"stylesheet\" type=\"text/css\" href=\"[^\"]*\"/>");

    private static final Pattern SCHEME = Pattern.compile("(?i)^[a-z][a-z0-9+.-]*:.*");

    private static final Pattern AID = Pattern.compile("aid=\"([^\"]+)\"");

    private static final Pattern ITEM = Pattern.compile("<item id=\"([^\"]+)\" href=\"([^\"]+)\" media-type=\"([^\"]+)\"");

    private static final Pattern ITEMREF = Pattern.compile("<itemref idref=\"([^\"]+)\"");

    private static final Pattern NAV_POINT = Pattern.compile(
            "<navPoint\\b|</navPoint>|<navLabel><text>(.*?)</text></navLabel><content src=\"([^\"]*)\"", Pattern.DOTALL);

    private static final Pattern COVER = Pattern.compile(
            "<item id=\"[^\"]+\" href=\"([^\"]+)\" media-type=\"image/jpeg\" properties=\"cover-image\"");

    private static final Pattern BODY_MATTER = Pattern.compile("epub:type=\"bodymatter\" href=\"([^\"]*)\"");

    private static final Pattern TITLE = Pattern.compile("<dc:title>(.*?)</dc:title>", Pattern.DOTALL);

    private static final Pattern LANGUAGE = Pattern.compile("<dc:language>([A-Za-z0-9-]{1,64})</dc:language>");

    private static final Pattern CREATOR = Pattern.compile("<dc:creator>(.*?)</dc:creator>", Pattern.DOTALL);

    private record Chapter(String path, String html) {}

    private record Fragment(int file, long insert, long within, long layout, byte[] bytes) {}

    private record Target(String path, String id) {}

    private record TocEntry(String title, Target target, int depth, int parent) {}

    private final List<Chapter> chapters = new ArrayList<>();
    private final List<TocEntry> toc = new ArrayList<>();
    private final Map<String, Integer> resources = new HashMap<>();
    private final List<ZipEntry> resourceEntries = new ArrayList<>();
    private final List<byte[]> flows = new ArrayList<>();
    private final Map<String, Integer> svgFlows = new HashMap<>();
    private final List<Target> links = new ArrayList<>();
    private String currentChapter = "";
    private final List<Tbs.Node> tocSpans = new ArrayList<>();
    private String title = "Document";
    private Target start;
    private long startOffset = -1;
    private int cover = -1;
    private String language = "und";
    private boolean rightToLeft;
    private String author;
    private int aid;

    private Kf8Writer() {}

    static void write(Path epub, OutputStream out) throws IOException {
        Kf8Writer w = new Kf8Writer();
        try (ZipFile zip = new ZipFile(epub.toFile(), StandardCharsets.UTF_8)) {
            w.read(zip);
            w.write(zip, out);
        }
    }

    private void read(ZipFile zip) throws IOException {
        String opf = text(zip, "OEBPS/content.opf");
        Matcher t = TITLE.matcher(opf);
        if (t.find()) {
            title = unescape(t.group(1)).strip();
        }
        Matcher lang = LANGUAGE.matcher(opf);
        if (lang.find()) {
            language = lang.group(1);
        }
        rightToLeft = opf.contains("page-progression-direction=\"rtl\"");
        Matcher c = CREATOR.matcher(opf);
        if (c.find()) {
            author = unescape(c.group(1)).strip();
        }
        Map<String, String> hrefs = new HashMap<>();
        Matcher items = ITEM.matcher(opf);
        while (items.find()) {
            hrefs.put(items.group(1), items.group(2));
        }
        flows.add(null);
        flows.add(read(zip, "OEBPS/styles/book.css"));
        Matcher refs = ITEMREF.matcher(opf);
        while (refs.find()) {
            String href = hrefs.get(refs.group(1));
            if (href != null) {
                PdfFiles.stopIfInterrupted();
                chapters.add(new Chapter(href, text(zip, "OEBPS/" + href)));
            }
        }
        ZipEntry ncx = zip.getEntry("OEBPS/toc.ncx");
        if (ncx != null) {
            Matcher m = NAV_POINT.matcher(text(zip, "OEBPS/toc.ncx"));
            List<Integer> open = new ArrayList<>();
            while (m.find()) {
                if (m.group().startsWith("<navPoint")) {
                    open.add(open.isEmpty() ? -1 : open.get(open.size() - 1));
                } else if (m.group().startsWith("</navPoint")) {
                    if (!open.isEmpty()) {
                        open.remove(open.size() - 1);
                    }
                } else {
                    int depth = Math.max(0, open.size() - 1);
                    int parent = open.size() < 2 ? -1 : open.get(open.size() - 2);
                    toc.add(new TocEntry(unescape(m.group(1)).strip(), target("", m.group(2)), depth, parent));
                    if (!open.isEmpty()) {
                        open.set(open.size() - 1, toc.size() - 1);
                    }
                }
            }
        }
        byte[] nav = read(zip, "OEBPS/nav.xhtml");
        Matcher body = BODY_MATTER.matcher(nav == null ? "" : new String(nav, StandardCharsets.UTF_8));
        if (body.find()) {
            start = target("nav.xhtml", body.group(1));
        } else if (!chapters.isEmpty()) {
            start = new Target(chapters.get(0).path(), null);
        }
        for (int i = 0; i < chapters.size(); i++) {
            Chapter ch = chapters.get(i);
            chapters.set(i, new Chapter(ch.path(), rewrite(zip, ch)));
        }
        Matcher coverItem = COVER.matcher(opf);
        if (coverItem.find()) {
            String path = resolve("", unescape(coverItem.group(1)));
            Integer known = resources.get(path);
            ZipEntry bytes = known == null ? resource(zip, "OEBPS/" + path) : null;
            if (bytes != null) {
                resourceEntries.add(bytes);
                resources.put(path, resourceEntries.size());
                known = resourceEntries.size();
            }
            cover = known == null ? -1 : known - 1;
        }
    }

    private String rewrite(ZipFile zip, Chapter ch) throws IOException {
        currentChapter = ch.path();
        String s = DOCTYPE.matcher(ch.html()).replaceFirst("")
                .replace(" xmlns:epub=\"http://www.idpf.org/2007/ops\"", "");
        if (s.contains(" epub:type=\"")) {
            s = EPUB_TYPE.matcher(s).replaceAll("");
        }
        s = s.replace("<meta charset=\"utf-8\"/>",
                "<meta http-equiv=\"Content-Type\" content=\"text/html; charset=utf-8\"/>");
        s = LINK_CSS.matcher(s).replaceAll(
                "<link rel=\"stylesheet\" type=\"text/css\" href=\"kindle:flow:0001?mime=text/css\"/>");
        StringBuilder out = new StringBuilder(s.length() + s.length() / 4);
        int bodyAt = s.indexOf("<body");
        int last = 0;
        int pos = 0;
        // Manual equivalent of the START_TAG find loop: a match is '<' + letter-led name, then
        // either nothing, a lone '/', or whitespace-led attrs (no '<' before the first '>')
        // with a '/' immediately before '>' taken as the self-closing marker. A '<' that
        // cannot start such a match is skipped one char at a time, as find() does.
        while (true) {
            int lt = s.indexOf('<', pos);
            if (lt < 0) {
                break;
            }
            int gt = s.indexOf('>', lt);
            if (gt < 0) {
                break;
            }
            if (lt + 1 >= gt || !isLetter(s.charAt(lt + 1))) {
                pos = lt + 1;
                continue;
            }
            int nameEnd = lt + 2;
            while (nameEnd < gt && isNameChar(s.charAt(nameEnd))) {
                nameEnd++;
            }
            int inner = s.indexOf('<', lt + 1);
            if (inner >= 0 && inner < gt) {
                pos = lt + 1;
                continue;
            }
            int attrsStart = nameEnd;
            int attrsEnd = gt;
            boolean slash = false;
            if (attrsEnd > attrsStart) {
                char first = s.charAt(attrsStart);
                if (first == '/' && attrsEnd == attrsStart + 1) {
                    attrsStart = gt;
                    slash = true;
                } else if (regexSpace(first)) {
                    if (s.charAt(gt - 1) == '/') {
                        attrsEnd = gt - 1;
                        slash = true;
                    }
                } else {
                    pos = lt + 1;
                    continue;
                }
            }
            out.append(s, last, lt);
            String attrs = s.substring(attrsStart, attrsEnd);
            boolean inBody = bodyAt >= 0 && lt >= bodyAt;
            if (inBody) {
                attrs = links(attrs);
                attrs = pictures(zip, ch.path(), attrs, s.substring(lt + 1, nameEnd));
            }
            out.append('<').append(s, lt + 1, nameEnd).append(attrs);
            if (inBody) {
                out.append(" aid=\"").append(base32(aid++, 1)).append('"');
            }
            if (slash) {
                out.append('/');
            }
            out.append('>');
            last = gt + 1;
            pos = gt + 1;
        }
        out.append(s, last, s.length());
        return out.toString();
    }

    private String links(String attrs) {
        // Same first match as HREF: the first href=" with a closing quote; no closing quote
        // anywhere after it means the pattern cannot match later either.
        int at = attrs.indexOf("href=\"");
        if (at < 0) {
            return attrs;
        }
        int value = at + 6;
        int end = attrs.indexOf('"', value);
        if (end < 0) {
            return attrs;
        }
        String href = attrs.substring(value, end);
        if (href.isEmpty() || SCHEME.matcher(href).matches()) {
            return attrs;
        }
        links.add(target(currentChapter, href));
        return attrs.substring(0, at) + "href=\"" + POS + "\"" + attrs.substring(end + 1);
    }

    private Target target(String from, String href) {
        int hash = href.indexOf('#');
        String file = unescape(hash < 0 ? href : href.substring(0, hash));
        String id = hash < 0 ? null : href.substring(hash + 1);
        String path = file.isEmpty() ? from : resolve(from, file);
        return new Target(path, id);
    }

    private String pictures(ZipFile zip, String chapter, String attrs, String tag) throws IOException {
        if (!tag.equalsIgnoreCase("img")) {
            return attrs;
        }
        int at = attrs.indexOf("src=\"");
        if (at < 0) {
            return attrs;
        }
        int value = at + 5;
        int end = attrs.indexOf('"', value);
        if (end < 0) {
            return attrs;
        }
        String path = resolve(chapter, unescape(attrs.substring(value, end)));
        int start = at;
        int matchEnd = end + 1;
        String lower = path.toLowerCase(Locale.ROOT);
        String replacement;
        if (lower.endsWith(".svg")) {
            Integer flow = svgFlows.get(path);
            if (flow == null) {
                byte[] svg = read(zip, "OEBPS/" + path);
                if (svg == null) {
                    return attrs;
                }
                flows.add(svg);
                flow = flows.size() - 1;
                svgFlows.put(path, flow);
            }
            replacement = "kindle:flow:" + base32(flow, 4) + "?mime=image/svg+xml";
        } else {
            Integer index = resources.get(path);
            if (index == null) {
                ZipEntry bytes = resource(zip, "OEBPS/" + path);
                if (bytes == null) {
                    return attrs;
                }
                resourceEntries.add(bytes);
                index = resourceEntries.size();
                resources.put(path, index);
            }
            String mime = lower.endsWith(".png") ? "image/png" : lower.endsWith(".gif") ? "image/gif" : "image/jpeg";
            replacement = "kindle:embed:" + base32(index, 4) + "?mime=" + mime;
        }
        return attrs.substring(0, start) + "src=\"" + replacement + "\"" + attrs.substring(matchEnd);
    }

    private static ZipEntry resource(ZipFile zip, String name) {
        ZipEntry e = zip.getEntry(name);
        return e == null || e.getSize() < 0 || e.getSize() > Integer.MAX_VALUE - 16 ? null : e;
    }

    private void write(ZipFile zip, OutputStream out) throws IOException {
        ByteArrayOutputStream flow0 = new ByteArrayOutputStream();
        List<Fragment> fragments = new ArrayList<>();
        Kf8Index skeletons = new Kf8Index(List.of(List.of(new Kf8Index.Tag(1, 1, 3), new Kf8Index.Tag(6, 2, 12))));
        Kf8Index chunks = new Kf8Index(List.of(List.of(new Kf8Index.Tag(2, 1, 1), new Kf8Index.Tag(3, 1, 2),
                new Kf8Index.Tag(4, 1, 4), new Kf8Index.Tag(6, 2, 8))));
        List<Integer> firstFragment = new ArrayList<>();
        for (int f = 0; f < chapters.size(); f++) {
            PdfFiles.stopIfInterrupted();
            String html = chapters.get(f).html();
            int open = html.indexOf("<body");
            int openEnd = open < 0 ? -1 : html.indexOf('>', open) + 1;
            int close = html.lastIndexOf("</body>");
            if (open < 0 || close < openEnd) {
                throw new IOException("A chapter of the book has no body");
            }
            byte[] skeleton = (html.substring(0, openEnd) + html.substring(close)).getBytes(StandardCharsets.UTF_8);
            long start = flow0.size();
            long insert = start + html.substring(0, openEnd).getBytes(StandardCharsets.UTF_8).length;
            String bodyAid = aidOf(html.substring(open, openEnd));
            flow0.writeBytes(skeleton);
            firstFragment.add(fragments.size());
            long within = 0;
            int count = 0;
            long chunkAid = -1;
            for (String piece : split(html.substring(openEnd, close))) {
                if (chunkAid < 0) {
                    chunkAid = chunks.text("P-//*[@aid='" + bodyAid + "']");
                }
                byte[] bytes = piece.getBytes(StandardCharsets.UTF_8);
                Fragment fr = new Fragment(f, insert + within, within, flow0.size(), bytes);
                chunks.add(String.format(Locale.ROOT, "%010d", fr.insert()), Map.of(
                        2, new long[] {chunkAid},
                        3, new long[] {f},
                        4, new long[] {fragments.size()},
                        6, new long[] {within, bytes.length}));
                fragments.add(fr);
                flow0.writeBytes(bytes);
                within += bytes.length;
                count++;
            }
            skeletons.add(String.format(Locale.ROOT, "SKEL%010d", f), Map.of(
                    1, new long[] {count, count},
                    6, new long[] {start, skeleton.length, start, skeleton.length}));
        }
        byte[] text0 = flow0.toByteArray();
        Indexing indexing = indexFragments(fragments);
        Map<String, Place> places = indexing.places();
        Map<String, Integer> chapterStarts = new HashMap<>();
        for (int f = 0; f < chapters.size(); f++) {
            if (firstFragment.get(f) < fragments.size()) {
                chapterStarts.putIfAbsent(chapters.get(f).path(), firstFragment.get(f));
            }
        }
        resolveLinks(text0, fragments, indexing.markers(), places, chapterStarts);
        Kf8Index ncx = ncx(fragments, places, chapterStarts, text0.length);
        Kf8Index guide = guide(fragments, places, chapterStarts);
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        text.writeBytes(text0);
        List<long[]> flowTable = new ArrayList<>();
        flowTable.add(new long[] {0, text0.length});
        for (int i = 1; i < flows.size(); i++) {
            long from = text.size();
            text.writeBytes(flows.get(i) == null ? new byte[0] : flows.get(i));
            flowTable.add(new long[] {from, text.size()});
        }
        byte[] all = text.toByteArray();
        List<byte[]> records = new ArrayList<>();
        records.add(null);
        List<byte[]> trailing = Tbs.sequences(tocSpans, all.length, RECORD);
        for (int i = 0, r = 0; i < all.length; i += RECORD, r++) {
            PdfFiles.stopIfInterrupted();
            ByteArrayOutputStream record = new ByteArrayOutputStream();
            record.writeBytes(textRecord(all, i));
            record.writeBytes(Tbs.trailingEntry(trailing.get(r)));
            records.add(record.toByteArray());
        }
        int textRecords = records.size() - 1;
        records.add(new byte[] {0});
        int firstNonBook = records.size() - 1;
        int chunkIndex = records.size();
        records.addAll(chunks.records());
        int skeletonIndex = records.size();
        records.addAll(skeletons.records());
        int ncxIndex = -1;
        if (!ncx.isEmpty()) {
            ncxIndex = records.size();
            records.addAll(ncx.records());
        }
        int guideIndex = -1;
        if (!guide.isEmpty()) {
            guideIndex = records.size();
            records.addAll(guide.records());
        }
        int firstResource = records.size();
        for (int i = 0; i < resourceEntries.size(); i++) {
            records.add(null);
        }
        int fdst = records.size();
        records.add(fdst(flowTable));
        int flis = records.size();
        records.add(FLIS.clone());
        int fcis = records.size();
        records.add(fcis(all.length));
        records.add(new byte[] {(byte) 0xE9, (byte) 0x8E, 0x0D, 0x0A});
        if (records.size() > MAX_RECORDS) {
            throw new IOException("The book is too large for the AZW3 format");
        }
        records.set(0, recordZero(all.length, textRecords, firstNonBook, firstResource, fdst, flowTable.size(), fcis,
                flis, ncxIndex, chunkIndex, skeletonIndex, guideIndex));
        pdb(records, zip, firstResource, out);
    }

    private List<String> split(String body) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        int start = 0;
        int bytes = 0;
        int i = 0;
        while (i < body.length()) {
            int lt = body.indexOf('<', i);
            if (lt < 0) {
                break;
            }
            int gt = body.indexOf('>', lt);
            if (gt < 0) {
                break;
            }
            bytes += utf8Length(body, i, gt + 1);
            boolean closing = body.charAt(lt + 1) == '/';
            boolean selfClosing = body.charAt(gt - 1) == '/';
            if (closing) {
                depth--;
            } else if (!selfClosing && body.charAt(lt + 1) != '!' && body.charAt(lt + 1) != '?') {
                depth++;
            }
            i = gt + 1;
            if (depth <= 0 && bytes >= CHUNK) {
                out.add(body.substring(start, i));
                start = i;
                bytes = 0;
                depth = 0;
            }
        }
        if (start < body.length()) {
            out.add(body.substring(start));
        }
        return out;
    }

    private static int utf8Length(String s, int from, int to) {
        int n = 0;
        for (int i = from; i < to; i++) {
            char c = s.charAt(i);
            n += c < 0x80 ? 1 : c < 0x800 ? 2 : Character.isSurrogate(c) ? 2 : 3;
        }
        return n;
    }

    private record Place(int fragment, long offset) {}

    private record Indexing(Map<String, Place> places, List<int[]> markers) {}

    /**
     * One byte pass per fragment collecting both anchor places and link markers. The two
     * searches stay independent exactly as the former regex scan and marker scan were: the id
     * search resumes after a match (its cursor), the marker search considers every offset.
     * Id groups are the raw bytes decoded as UTF-8, as the ISO-8859-1 round trip produced.
     */
    private Indexing indexFragments(List<Fragment> fragments) {
        Map<String, Place> out = new HashMap<>();
        List<int[]> markers = new ArrayList<>(fragments.size());
        for (int k = 0; k < fragments.size(); k++) {
            Fragment fr = fragments.get(k);
            byte[] b = fr.bytes();
            String path = chapters.get(fr.file()).path();
            int[] found = null;
            int foundCount = 0;
            int idResume = 0;
            for (int i = 0; i < b.length; i++) {
                byte c = b[i];
                if (c == 'k' && i + POS_BYTES.length <= b.length && matchesAt(b, i, POS_BYTES)) {
                    if (found == null) {
                        found = new int[4];
                    } else if (foundCount == found.length) {
                        found = Arrays.copyOf(found, found.length * 2);
                    }
                    found[foundCount++] = i;
                } else if (i >= idResume && regexSpace(c) && i + 4 < b.length && b[i + 1] == 'i'
                        && b[i + 2] == 'd' && b[i + 3] == '=' && b[i + 4] == '"') {
                    int value = i + 5;
                    int end = value;
                    while (end < b.length && b[end] != '"') {
                        end++;
                    }
                    if (end < b.length && end > value) {
                        String id = new String(b, value, end - value, StandardCharsets.UTF_8);
                        int lt = -1;
                        for (int j = i; j >= 0; j--) {
                            if (b[j] == '<') {
                                lt = j;
                                break;
                            }
                        }
                        out.putIfAbsent(path + "#" + id, new Place(k, Math.max(0, lt)));
                        idResume = end + 1;
                    }
                }
            }
            markers.add(found == null ? null : Arrays.copyOf(found, foundCount));
        }
        return new Indexing(out, markers);
    }

    private static boolean regexSpace(int c) {
        return c == ' ' || c == '\t' || c == '\n' || c == 0x0B || c == '\f' || c == '\r';
    }

    private static boolean isLetter(char c) {
        return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z';
    }

    private static boolean isNameChar(char c) {
        return isLetter(c) || c >= '0' && c <= '9' || c == '-' || c == ':';
    }

    private static boolean matchesAt(byte[] b, int at, byte[] needle) {
        for (int j = 0; j < needle.length; j++) {
            if (b[at + j] != needle[j]) {
                return false;
            }
        }
        return true;
    }

    private static Place locate(Target t, Map<String, Place> places, Map<String, Integer> chapterStarts) {
        if (t.id() != null) {
            Place p = places.get(t.path() + "#" + t.id());
            if (p != null) {
                return p;
            }
        }
        Integer start = chapterStarts.get(t.path());
        return new Place(start == null ? 0 : start, 0);
    }

    private void resolveLinks(byte[] text, List<Fragment> fragments, List<int[]> markers,
            Map<String, Place> places, Map<String, Integer> chapterStarts) {
        int k = 0;
        for (int f = 0; f < fragments.size() && k < links.size(); f++) {
            int[] found = markers.get(f);
            if (found == null) {
                continue;
            }
            Fragment fr = fragments.get(f);
            byte[] b = fr.bytes();
            for (int at : found) {
                if (k >= links.size()) {
                    return;
                }
                Place p = locate(links.get(k++), places, chapterStarts);
                byte[] value = ("kindle:pos:fid:" + base32(p.fragment(), 4) + ":off:" + base32(p.offset(), 10))
                        .getBytes(StandardCharsets.US_ASCII);
                System.arraycopy(value, 0, b, at, value.length);
                System.arraycopy(value, 0, text, (int) (fr.layout() + at), value.length);
            }
        }
    }

    private Kf8Index ncx(List<Fragment> fragments, Map<String, Place> places, Map<String, Integer> chapterStarts,
            long length) {
        Kf8Index index = new Kf8Index(List.of(
                List.of(new Kf8Index.Tag(1, 1, 1), new Kf8Index.Tag(2, 1, 2), new Kf8Index.Tag(3, 1, 4),
                        new Kf8Index.Tag(4, 1, 8), new Kf8Index.Tag(21, 1, 16), new Kf8Index.Tag(22, 1, 32),
                        new Kf8Index.Tag(23, 1, 64), new Kf8Index.Tag(6, 2, 128)),
                List.of(new Kf8Index.Tag(69, 1, 1), new Kf8Index.Tag(70, 1, 4), new Kf8Index.Tag(71, 1, 8),
                        new Kf8Index.Tag(72, 1, 16), new Kf8Index.Tag(73, 1, 32))));
        if (fragments.isEmpty()) {
            return index;
        }
        int n = toc.size();
        Place[] at = new Place[n];
        long[] offset = new long[n];
        for (int i = 0; i < n; i++) {
            at[i] = locate(toc.get(i).target(), places, chapterStarts);
            offset[i] = fragments.get(at[i].fragment()).insert() + at[i].offset();
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            order.add(i);
        }
        order.sort(Comparator.<Integer>comparingInt(i -> toc.get(i).depth()).thenComparingLong(i -> offset[i]));
        int[] position = new int[n];
        for (int k = 0; k < n; k++) {
            position[order.get(k)] = k;
        }
        List<List<Integer>> children = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            children.add(new ArrayList<>());
        }
        for (int i = 0; i < n; i++) {
            if (toc.get(i).parent() >= 0) {
                children.get(toc.get(i).parent()).add(i);
            }
        }
        TreeMap<Integer, TreeSet<Long>> starts = new TreeMap<>();
        for (int i = 0; i < n; i++) {
            starts.computeIfAbsent(toc.get(i).depth(), d -> new TreeSet<>()).add(offset[i]);
        }
        String key = "%0" + Math.max(2, Integer.toHexString(Math.max(0, n - 1)).length()) + "X";
        for (int k = 0; k < n; k++) {
            int i = order.get(k);
            TocEntry e = toc.get(i);
            long next = length;
            for (TreeSet<Long> level : starts.headMap(e.depth(), true).values()) {
                Long higher = level.higher(offset[i]);
                if (higher != null) {
                    next = Math.min(next, higher);
                }
            }
            long span = Math.max(0, next - offset[i]);
            Integer parent = e.parent() < 0 ? null : position[e.parent()];
            tocSpans.add(new Tbs.Node(k, offset[i], span, e.depth(), parent));
            Map<Integer, long[]> tags = new HashMap<>();
            tags.put(1, new long[] {offset[i]});
            tags.put(2, new long[] {span});
            tags.put(3, new long[] {index.text(e.title())});
            tags.put(4, new long[] {e.depth()});
            if (parent != null) {
                tags.put(21, new long[] {parent});
            }
            if (!children.get(i).isEmpty()) {
                tags.put(22, new long[] {position[children.get(i).get(0)]});
                tags.put(23, new long[] {position[children.get(i).get(children.get(i).size() - 1)]});
            }
            tags.put(6, new long[] {at[i].fragment(), at[i].offset()});
            index.add(String.format(Locale.ROOT, key, k), tags);
        }
        return index;
    }

    private Kf8Index guide(List<Fragment> fragments, Map<String, Place> places, Map<String, Integer> chapterStarts) {
        Kf8Index index = new Kf8Index(List.of(List.of(new Kf8Index.Tag(1, 1, 1), new Kf8Index.Tag(6, 2, 2))));
        if (fragments.isEmpty() || start == null) {
            return index;
        }
        Place p = locate(start, places, chapterStarts);
        startOffset = fragments.get(p.fragment()).insert() + p.offset();
        index.add("text", Map.of(1, new long[] {index.text("Start")}, 6, new long[] {p.fragment(), p.offset()}));
        return index;
    }

    private static byte[] u32(long v) {
        byte[] b = new byte[4];
        put32(b, 0, v);
        return b;
    }

    private byte[] textRecord(byte[] all, int from) {
        int to = Math.min(all.length, from + RECORD);
        byte[] compressed = PalmDoc.compress(all, from, to);
        int extra = 0;
        while (to + extra < all.length && (all[to + extra] & 0xC0) == 0x80 && extra < 3) {
            extra++;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(compressed.length + extra + 1);
        out.writeBytes(compressed);
        out.write(all, to, extra);
        out.write(extra);
        return out.toByteArray();
    }

    private static final byte[] FLIS = {'F', 'L', 'I', 'S', 0, 0, 0, 8, 0, 0x41, 0, 0, 0, 0, 0, 0, (byte) 0xFF,
        (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0, 1, 0, 3, 0, 0, 0, 3, 0, 0, 0, 1, (byte) 0xFF, (byte) 0xFF,
        (byte) 0xFF, (byte) 0xFF};

    private static byte[] fcis(long textLength) {
        byte[] r = new byte[44];
        byte[] head = {'F', 'C', 'I', 'S', 0, 0, 0, 0x14, 0, 0, 0, 0x10, 0, 0, 0, 2, 0, 0, 0, 0};
        System.arraycopy(head, 0, r, 0, head.length);
        put32(r, 20, textLength);
        byte[] tail = {0, 0, 0, 0, 0, 0, 0, 0x28, 0, 0, 0, 0, 0, 0, 0, 0x28, 0, 0, 0, 8, 0, 1, 0, 1, 0, 0, 0, 0};
        byte[] out = new byte[24 + tail.length];
        System.arraycopy(r, 0, out, 0, 24);
        System.arraycopy(tail, 0, out, 24, tail.length);
        return out;
    }

    private static byte[] fdst(List<long[]> table) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes("FDST".getBytes(StandardCharsets.US_ASCII));
        Kf8Index.u32(out, 12);
        Kf8Index.u32(out, table.size());
        for (long[] t : table) {
            Kf8Index.u32(out, t[0]);
            Kf8Index.u32(out, t[1]);
        }
        return out.toByteArray();
    }

    private byte[] recordZero(long textLength, int textRecords, int firstNonBook, int firstResource, int fdst,
            int fdstCount, int fcis, int flis, int ncx, int chunks, int skeletons, int guide) {
        byte[] h = new byte[16 + 264];
        put16(h, 0, 2);
        put32(h, 4, textLength);
        put16(h, 8, textRecords);
        put16(h, 10, RECORD);
        h[16] = 'M';
        h[17] = 'O';
        h[18] = 'B';
        h[19] = 'I';
        put32(h, 20, 264);
        put32(h, 24, 2);
        put32(h, 28, 65001);
        put32(h, 32, title.hashCode() & 0xFFFFFFFFL);
        put32(h, 36, 8);
        for (int off = 40; off <= 76; off += 4) {
            put32(h, off, 0xFFFFFFFFL);
        }
        put32(h, 80, firstNonBook);
        put32(h, 104, 8);
        put32(h, 108, firstResource);
        put32(h, 128, 0x50);
        put32(h, 164, 0xFFFFFFFFL);
        put32(h, 168, 0xFFFFFFFFL);
        put32(h, 192, fdst);
        put32(h, 196, fdstCount);
        put32(h, 200, fcis);
        put32(h, 204, 1);
        put32(h, 208, flis);
        put32(h, 212, 1);
        put32(h, 224, 0xFFFFFFFFL);
        put32(h, 232, 0xFFFFFFFFL);
        put32(h, 236, 0xFFFFFFFFL);
        put32(h, 240, 3);
        put32(h, 244, ncx < 0 ? 0xFFFFFFFFL : ncx);
        put32(h, 248, chunks);
        put32(h, 252, skeletons);
        put32(h, 256, 0xFFFFFFFFL);
        put32(h, 260, guide < 0 ? 0xFFFFFFFFL : guide);
        byte[] exth = exth();
        byte[] name = title.getBytes(StandardCharsets.UTF_8);
        put32(h, 84, h.length + exth.length);
        put32(h, 88, name.length);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(h);
        out.writeBytes(exth);
        out.writeBytes(name);
        out.writeBytes(new byte[2]);
        while (out.size() % 4 != 0) {
            out.write(0);
        }
        out.writeBytes(new byte[CHUNK]);
        return out.toByteArray();
    }

    private byte[] exth() {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        int count = 0;
        if (author != null && !author.isEmpty()) {
            count += exth(body, 100, author.getBytes(StandardCharsets.UTF_8));
        }
        count += exth(body, 503, title.getBytes(StandardCharsets.UTF_8));
        if (startOffset >= 0) {
            count += exth(body, 116, u32(startOffset));
        }
        if (cover >= 0) {
            count += exth(body, 201, u32(cover));
            count += exth(body, 203, u32(0));
        }
        count += exth(body, 524, language.getBytes(StandardCharsets.US_ASCII));
        if (rightToLeft) {
            count += exth(body, 527, "rtl".getBytes(StandardCharsets.US_ASCII));
        }
        count += exth(body, 501, "EBOK".getBytes(StandardCharsets.US_ASCII));
        count += exth(body, 125, new byte[] {0, 0, (byte) (resourceEntries.size() >>> 8), (byte) resourceEntries.size()});
        count += exth(body, 131, new byte[4]);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes("EXTH".getBytes(StandardCharsets.US_ASCII));
        Kf8Index.u32(out, 12 + body.size());
        Kf8Index.u32(out, count);
        out.writeBytes(body.toByteArray());
        while (out.size() % 4 != 0) {
            out.write(0);
        }
        return out.toByteArray();
    }

    private static int exth(ByteArrayOutputStream out, int type, byte[] value) {
        Kf8Index.u32(out, type);
        Kf8Index.u32(out, value.length + 8L);
        out.writeBytes(value);
        return 1;
    }

    private void pdb(List<byte[]> records, ZipFile zip, int firstResource, OutputStream out) throws IOException {
        ByteArrayOutputStream h = new ByteArrayOutputStream();
        byte[] name = new byte[32];
        byte[] ascii = title.replaceAll("[^A-Za-z0-9]+", "_").getBytes(StandardCharsets.US_ASCII);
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
        Kf8Index.u32(h, 2L * records.size() - 1);
        Kf8Index.u32(h, 0);
        Kf8Index.u16(h, records.size());
        long offset = 78 + 8L * records.size() + 2;
        for (int i = 0; i < records.size(); i++) {
            Kf8Index.u32(h, offset);
            Kf8Index.u32(h, 2L * i);
            offset += records.get(i) != null ? records.get(i).length : resourceEntries.get(i - firstResource).getSize();
        }
        h.writeBytes(new byte[2]);
        out.write(h.toByteArray());
        for (int i = 0; i < records.size(); i++) {
            if (records.get(i) != null) {
                out.write(records.get(i));
                continue;
            }
            PdfFiles.stopIfInterrupted();
            ZipEntry e = resourceEntries.get(i - firstResource);
            try (InputStream in = zip.getInputStream(e)) {
                if (in.transferTo(out) != e.getSize()) {
                    throw new IOException("A picture of the book changed size while it was written");
                }
            }
        }
    }

    private static String aidOf(String tag) {
        Matcher m = AID.matcher(tag);
        return m.find() ? m.group(1) : "0";
    }

    static String base32(long v, int width) {
        String digits = Long.toString(v, 32).toUpperCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        for (int i = digits.length(); i < width; i++) {
            sb.append('0');
        }
        return sb.append(digits).toString();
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

    private static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&amp;", "&");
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

    private static String text(ZipFile zip, String name) throws IOException {
        byte[] b = read(zip, name);
        if (b == null) {
            throw new IOException("The book is missing " + name);
        }
        return new String(b, StandardCharsets.UTF_8);
    }

    static void put16(byte[] b, int at, int v) {
        b[at] = (byte) (v >>> 8);
        b[at + 1] = (byte) v;
    }

    static void put32(byte[] b, int at, long v) {
        b[at] = (byte) (v >>> 24);
        b[at + 1] = (byte) (v >>> 16);
        b[at + 2] = (byte) (v >>> 8);
        b[at + 3] = (byte) v;
    }
}
