package stirling.software.officeconvert.topdf.xlsx;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import stirling.software.officeconvert.topdf.RenderJob;
import stirling.software.officeconvert.topdf.io.ActiveContent;
import stirling.software.officeconvert.topdf.io.Dom;
import stirling.software.officeconvert.topdf.io.Relationship;

// Cell comments (legacy notes) and threaded comments of one worksheet, as they are printed: Excel's red
// corner triangle on the page, and the note text in a closed PDF text annotation on the same corner (see
// BlockPainter). The floating comment boxes Excel can display on screen are not painted: they cover cells
// and are not part of the printed sheet under Excel's default print settings. A threaded comment marked
// done (resolved) is left out, as Excel hides it. Data validations are an editing aid (input prompts, drop
// lists, error alerts): the printed sheet shows the resulting cell values only, so they are not read at all.
final class CellNotes {

    record Entry(String author, String text) {}

    record Note(int row, int col, String title, String contents) {}

    private static final int MAX_NOTES = 10_000;

    private static final int MAX_TEXT = 4_000;

    private CellNotes() {}

    static NavigableMap<Long, Note> read(Book book, String sheetPart, String sheetName) throws InterruptedIOException {
        RenderJob job = book.job();
        Map<Long, List<Entry>> legacy = new LinkedHashMap<>();
        Map<Long, List<Entry>> threaded = new LinkedHashMap<>();
        Map<Long, List<Entry>> resolved = new LinkedHashMap<>();
        try {
            var zip = job.zip();
            var rels = zip.relationships(sheetPart);
            try {
                for (Relationship r : rels.ofType("comments")) {
                    if (ActiveContent.mayFollow(r)) {
                        legacyComments(zip.xml(r), legacy);
                    }
                }
            } catch (InterruptedIOException e) {
                throw e;
            } catch (IOException | RuntimeException e) {
                job.warn("The cell comments on sheet " + sheetName + " could not be read");
            }
            try {
                for (Relationship r : rels.ofType("threadedComment")) {
                    if (ActiveContent.mayFollow(r)) {
                        threadedComments(book, r.part(), threaded, resolved);
                    }
                }
            } catch (InterruptedIOException e) {
                throw e;
            } catch (IOException | RuntimeException e) {
                job.warn("The threaded comments on sheet " + sheetName + " could not be read");
            }
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            job.warn("The cell comments on sheet " + sheetName + " could not be read");
        }
        return notes(legacy, threaded, resolved);
    }

    // Legacy entries that repeat a threaded text are the compatibility mirror Excel keeps for the same
    // comment, resolved threads included; only the threaded copy (with its replies) is carried over.
    private static NavigableMap<Long, Note> notes(Map<Long, List<Entry>> legacy, Map<Long, List<Entry>> threaded,
            Map<Long, List<Entry>> resolved) {
        Map<Long, List<Entry>> all = new TreeMap<>();
        for (Map.Entry<Long, List<Entry>> e : legacy.entrySet()) {
            List<Entry> kept = new ArrayList<>(e.getValue());
            kept.removeIf(entry -> repeats(entry, threaded.get(e.getKey()))
                    || repeats(entry, resolved.get(e.getKey())));
            if (!kept.isEmpty()) {
                all.put(e.getKey(), kept);
            }
        }
        for (Map.Entry<Long, List<Entry>> e : threaded.entrySet()) {
            all.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).addAll(e.getValue());
        }
        NavigableMap<Long, Note> out = new TreeMap<>();
        for (Map.Entry<Long, List<Entry>> e : all.entrySet()) {
            if (e.getValue().isEmpty() || out.size() >= MAX_NOTES) {
                continue;
            }
            long key = e.getKey();
            out.put(key, new Note((int) (key >> 16), (int) (key & 0xFFFF), title(e.getValue()),
                    contents(e.getValue())));
        }
        return out;
    }

    private static boolean repeats(Entry entry, List<Entry> entries) {
        if (entries == null) {
            return false;
        }
        String text = squash(entry.text());
        return !text.isEmpty() && entries.stream().anyMatch(o -> squash(o.text()).equals(text));
    }

    private static String squash(String s) {
        return s == null ? "" : s.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static String title(List<Entry> entries) {
        for (Entry e : entries) {
            if (e.author() != null && !e.author().isBlank()) {
                return e.author().strip();
            }
        }
        return "Comment";
    }

    private static String contents(List<Entry> entries) {
        StringBuilder out = new StringBuilder();
        for (Entry e : entries) {
            if (out.length() > 0) {
                out.append('\n');
            }
            if (e.author() != null && !e.author().isBlank()) {
                out.append(e.author().strip()).append(": ");
            }
            out.append(e.text());
            if (out.length() > MAX_TEXT * 4) {
                break;
            }
        }
        return out.toString().strip();
    }

    private static void legacyComments(Document doc, Map<Long, List<Entry>> out) {
        Element root = doc.getDocumentElement();
        List<String> authors = new ArrayList<>();
        for (Element a : Dom.kids(Dom.kid(root, "authors"), "author")) {
            authors.add(a.getTextContent() == null ? "" : a.getTextContent());
        }
        for (Element c : Dom.kids(Dom.kid(root, "commentList"), "comment")) {
            if (out.size() >= MAX_NOTES) {
                return;
            }
            long key = ref(c.getAttribute("ref"));
            if (key < 0) {
                continue;
            }
            String author = "";
            try {
                int id = Integer.parseInt(c.getAttribute("authorId").strip());
                author = id >= 0 && id < authors.size() ? authors.get(id) : author;
            } catch (RuntimeException ignored) {
                author = "";
            }
            String text = richText(Dom.kid(c, "text"));
            if (!text.isBlank()) {
                out.computeIfAbsent(key, k -> new ArrayList<>()).add(new Entry(author, text.strip()));
            }
        }
    }

    // The text of a rich-text element: every <t> inside it, in order
    private static String richText(Element text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        collect(text, out, 0);
        return out.length() > MAX_TEXT ? out.substring(0, MAX_TEXT) : out.toString();
    }

    private static void collect(Node node, StringBuilder out, int depth) {
        if (depth > 32 || out.length() >= MAX_TEXT) {
            return;
        }
        for (Node n = node.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) {
                if ("t".equals(e.getLocalName())) {
                    out.append(e.getTextContent() == null ? "" : e.getTextContent());
                } else {
                    collect(e, out, depth + 1);
                }
            }
        }
    }

    private static void threadedComments(Book book, String part, Map<Long, List<Entry>> out,
            Map<Long, List<Entry>> resolved) throws IOException, InterruptedIOException {
        RenderJob job = book.job();
        var zip = job.zip();
        Document doc = zip.xml(part);
        Map<String, String> persons = persons(book, part);
        List<Element> all = new ArrayList<>();
        collectItems(doc.getDocumentElement(), all, 0);
        Map<String, Element> byId = new HashMap<>();
        for (Element e : all) {
            String id = e.getAttribute("id").strip();
            if (!id.isEmpty()) {
                byId.putIfAbsent(id, e);
            }
        }
        Map<String, List<Entry>> threads = new LinkedHashMap<>();
        Map<String, Long> rootRefs = new HashMap<>();
        for (Element e : all) {
            if (threads.size() >= MAX_NOTES) {
                break;
            }
            String text = richText(Dom.kid(e, "text"));
            if (text.isBlank()) {
                text = e.getTextContent() == null ? "" : e.getTextContent().strip();
            }
            if (text.isBlank()) {
                continue;
            }
            Element root = rootOf(e, byId);
            String rootId = root == e ? e.getAttribute("id").strip() : root.getAttribute("id").strip();
            String author = persons.getOrDefault(e.getAttribute("personId").strip(), "");
            threads.computeIfAbsent(rootId.isEmpty() ? "\0" + threads.size() : rootId, k -> new ArrayList<>())
                    .add(new Entry(author, clip(text.strip())));
            if (root == e) {
                long key = ref(e.getAttribute("ref"));
                if (key >= 0) {
                    rootRefs.put(rootId, key);
                }
            }
        }
        for (Map.Entry<String, List<Entry>> thread : threads.entrySet()) {
            Long key = rootRefs.get(thread.getKey());
            Element root = byId.get(thread.getKey());
            if (key == null || root == null || thread.getValue().isEmpty()) {
                continue;
            }
            (flag(root.getAttribute("done")) ? resolved : out).computeIfAbsent(key, k -> new ArrayList<>())
                    .addAll(thread.getValue());
        }
    }

    private static String clip(String text) {
        return text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text;
    }

    private static void collectItems(Node node, List<Element> out, int depth) {
        if (depth > 32 || out.size() >= MAX_NOTES) {
            return;
        }
        if (node instanceof Element e && "threadedComment".equals(e.getLocalName())) {
            out.add(e);
        }
        for (Node n = node.getFirstChild(); n != null; n = n.getNextSibling()) {
            collectItems(n, out, depth + 1);
        }
    }

    private static Element rootOf(Element e, Map<String, Element> byId) {
        Element cur = e;
        for (int i = 0; i < 64; i++) {
            String parent = cur.getAttribute("parentId").strip();
            if (parent.isEmpty()) {
                return cur;
            }
            Element next = byId.get(parent);
            if (next == null || next == cur) {
                return cur;
            }
            cur = next;
        }
        return cur;
    }

    private static boolean flag(String v) {
        return v != null && (v.equals("1") || v.equalsIgnoreCase("true"));
    }

    // The persons part: linked from the workbook (Excel) or from the threaded comments part, under its
    // usual workbook-relative name when neither link is present
    private static Map<String, String> persons(Book book, String threadedPart) throws IOException {
        RenderJob job = book.job();
        var zip = job.zip();
        Map<String, String> out = new HashMap<>();
        List<String> parts = new ArrayList<>();
        try {
            for (Relationship r : zip.relationships(threadedPart).ofType("person")) {
                if (ActiveContent.mayFollow(r)) {
                    parts.add(r.part());
                }
            }
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException ignored) {
            // fall through to the workbook link and the usual name
        }
        try {
            String main = zip.mainPart();
            for (Relationship r : zip.relationships(main).ofType("person")) {
                if (ActiveContent.mayFollow(r)) {
                    parts.add(r.part());
                }
            }
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException ignored) {
            // fall through to the usual name
        }
        for (String name : zip.partNames()) {
            if (name.toLowerCase(Locale.ROOT).endsWith("/persons/person.xml")) {
                parts.add(name);
            }
        }
        for (String part : parts) {
            if (part == null || !zip.exists(part)) {
                continue;
            }
            try {
                Document doc = zip.xml(part);
                for (Element p : Dom.kids(doc.getDocumentElement(), "person")) {
                    String id = p.getAttribute("id").strip();
                    String name = p.getAttribute("displayName").strip();
                    if (name.isEmpty()) {
                        name = Dom.text(Dom.kid(p, "displayName")).strip();
                    }
                    if (!id.isEmpty() && !name.isEmpty()) {
                        out.putIfAbsent(id, name);
                    }
                    if (out.size() >= MAX_NOTES) {
                        break;
                    }
                }
            } catch (InterruptedIOException e) {
                throw e;
            } catch (IOException | RuntimeException ignored) {
                continue;
            }
        }
        return out;
    }

    // "B12" (or the first cell of a range) as Grid's row/col key, or -1
    private static long ref(String ref) {
        if (ref == null) {
            return -1;
        }
        String s = ref.strip().replace("$", "");
        int bang = s.lastIndexOf('!');
        if (bang >= 0) {
            s = s.substring(bang + 1);
        }
        int colon = s.indexOf(':');
        if (colon >= 0) {
            s = s.substring(0, colon);
        }
        int col = WorksheetReader.column(s, -1);
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (Character.isDigit(s.charAt(i))) {
                digits.append(s.charAt(i));
            }
        }
        if (col < 0 || col >= Columns.MAX || digits.isEmpty()) {
            return -1;
        }
        int row;
        try {
            row = Integer.parseInt(digits.toString()) - 1;
        } catch (RuntimeException e) {
            return -1;
        }
        if (row < 0 || row >= Grid.MAX_ROWS) {
            return -1;
        }
        return (long) row << 16 | col;
    }
}
