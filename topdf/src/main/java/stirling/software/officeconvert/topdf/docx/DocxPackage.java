package stirling.software.officeconvert.topdf.docx;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import stirling.software.officeconvert.topdf.RenderJob;
import stirling.software.officeconvert.topdf.io.ActiveContent;
import stirling.software.officeconvert.topdf.io.OfficeZip;
import stirling.software.officeconvert.topdf.io.Relationship;
import stirling.software.officeconvert.topdf.io.Relationships;
import stirling.software.officeconvert.topdf.io.XmlElements;

final class DocxPackage {

    record Note(int id, String type, List<Block> blocks) {}

    // A comment ready to show: its author and its text with any replies folded in; resolved and reply-only
    // comments never reach this map, so a range naming one makes no annotation of its own
    record Comment(String author, String contents) {}

    final OfficeZip zip;

    final RenderJob job;

    final String main;

    Theme theme = Theme.DEFAULT;

    Settings settings = new Settings(null);

    Styles styles;

    Numbering numbering;

    Map<String, String> altFonts = Map.of();

    // The page colour, painted under every page when the document shows its background
    java.awt.Color pageColor;

    final List<Section> sections = new ArrayList<>();

    final Map<Integer, Note> footnotes = new HashMap<>();

    final Map<Integer, Note> endnotes = new HashMap<>();

    final Map<Integer, Comment> comments = new HashMap<>();

    private final Map<String, List<Block>> headerFooterCache = new HashMap<>();

    // A chart part is read once however many drawings show it; the empty list marks one that could not be read
    final Map<String, List<Chart>> charts = new HashMap<>();

    private int missingParts;

    private int headings;

    private FieldValues fieldValues;

    DocxPackage(OfficeZip zip, RenderJob job) throws IOException {
        this.zip = zip;
        this.job = job;
        this.main = zip.mainPart();
    }

    Para.Heading heading(String part, Integer outlineLvl) {
        if (outlineLvl == null || outlineLvl < 0 || outlineLvl > 8 || !main.equals(part)) {
            return null;
        }
        return new Para.Heading(outlineLvl + 1, headings++);
    }

    FieldValues fieldValues() {
        if (fieldValues == null) {
            try {
                fieldValues = FieldValues.read(zip, job == null ? null : job.options().displayName());
            } catch (java.io.InterruptedIOException e) {
                Thread.currentThread().interrupt();
                fieldValues = FieldValues.NONE;
            } catch (IOException | RuntimeException e) {
                fieldValues = FieldValues.NONE;
            }
        }
        return fieldValues;
    }

    // Content a bound refused to read: say so and mark the PDF partial
    void leftOut(String warning) {
        if (job != null) {
            job.warn(warning);
            job.losePart();
        }
    }

    void load() throws IOException {
        XEl themeXml = partXml(first(main, "theme"));
        theme = new Theme(themeXml);
        XEl settingsXml = partXml(first(main, "settings"));
        settings = new Settings(settingsXml);
        theme.mapping(settings.colorMapping);
        styles = new Styles(partXml(first(main, "styles")), theme);
        numbering = new Numbering(partXml(first(main, "numbering")), styles, theme);
        EmbeddedFonts.load(this);
        altFonts = AltFonts.read(this);
        readBody();
        notes(first(main, "footnotes"), footnotes, "w:footnote");
        notes(first(main, "endnotes"), endnotes, "w:endnote");
        readComments();
    }

    private static final Set<String> REVISIONS = Set.of("w:del", "w:moveFrom", "w:pPrChange", "w:rPrChange",
            "w:sectPrChange", "w:tblPrChange", "w:trPrChange", "w:tcPrChange", "w:txbxContent");

    static int pageBreaks(XEl e) {
        int n = 0;
        Deque<XEl> todo = new ArrayDeque<>();
        Deque<Boolean> inTable = new ArrayDeque<>();
        todo.push(e);
        inTable.push(false);
        while (!todo.isEmpty()) {
            XEl k = todo.pop();
            boolean table = inTable.pop() || k.is("w:tbl");
            if (k.is("w:br") && "page".equals(k.attr("type"))
                    || k.is("w:pageBreakBefore") && !table && Ooxml.on(k)
                    || k.is("w:sectPr") && !continuous(k)) {
                n++;
            }
            if (!REVISIONS.contains(k.name)) {
                for (XEl kid : k.kids) {
                    todo.push(kid);
                    inTable.push(table);
                }
            }
        }
        return n;
    }

    static boolean pastPageLimit(int breaks, int maxPages) {
        return maxPages > 0 && breaks >= 2L * maxPages + 16;
    }

    static XEl sectionMark(XEl e) {
        Deque<XEl> todo = new ArrayDeque<>();
        todo.push(e);
        while (!todo.isEmpty()) {
            XEl k = todo.pop();
            if (k.is("w:p")) {
                XEl pPr = k.child("w:pPr");
                XEl sectPr = pPr == null ? null : pPr.child("w:sectPr");
                XEl markPr = pPr == null ? null : pPr.child("w:rPr");
                if (sectPr != null && (markPr == null || markPr.child("w:del") == null
                        && markPr.child("w:moveFrom") == null)) {
                    return sectPr;
                }
            } else if (!k.is("w:tbl") && !REVISIONS.contains(k.name)) {
                for (int i = k.kids.size() - 1; i >= 0; i--) {
                    todo.push(k.kids.get(i));
                }
            }
        }
        return null;
    }

    private static boolean continuous(XEl sectPr) {
        XEl type = sectPr.child("w:type");
        return type != null && "continuous".equals(type.attr("val"));
    }

    private void readBody() throws IOException {
        ContentReader reader = new ContentReader(this, main);
        List<Block> pending = new ArrayList<>();
        int[] breaks = new int[1];
        long most = XTree.bodyElements();
        long[] left = {most};
        try (InputStream in = zip.open(main)) {
            XEl outside = XTree.streamBody(in, left, e -> {
                job.checkpoint();
                if (e.is("w:sectPr")) {
                    sections.add(new Section(SectionProps.parse(e), ContentReader.joinMarks(pending)));
                    pending.clear();
                    return;
                }
                if (pastPageLimit(breaks[0], job.maxPages())) {
                    job.truncate();
                    XEl mark = pending.isEmpty() ? null : sectionMark(e);
                    if (mark != null) {
                        sections.add(new Section(SectionProps.parse(mark), ContentReader.joinMarks(pending)));
                        pending.clear();
                    }
                    return;
                }
                breaks[0] += pageBreaks(e);
                List<Block> added = new ArrayList<>();
                reader.block(e, added, null);
                for (Block b : added) {
                    pending.add(b);
                    if (b instanceof Para p && p.section != null) {
                        sections.add(new Section(p.section, ContentReader.joinMarks(pending)));
                        pending.clear();
                    }
                }
            });
            if (left[0] < 0) {
                job.warn("The document is too long: only its first " + most + " XML elements were converted");
                job.losePart();
            }
            XEl bg = outside.child("w:background");
            if (bg != null && settings.displayBackgroundShape && !"auto".equals(bg.attr("color"))) {
                pageColor = Colors.attribute(bg, theme);
            }
        }
        if (sections.isEmpty()) {
            sections.add(new Section(new SectionProps(), ContentReader.joinMarks(pending)));
        } else if (!pending.isEmpty()) {
            sections.add(new Section(copyLayout(sections.get(sections.size() - 1).props()),
                    ContentReader.joinMarks(pending)));
        }
        inheritHeaders();
        Para[] last = new Para[1];
        for (Section s : sections) {
            link(s.blocks(), last);
        }
    }

    private static void link(List<Block> blocks, Para[] last) {
        for (Block b : blocks) {
            if (b instanceof Para p) {
                p.docPrev = last[0];
                if (last[0] != null) {
                    last[0].docNext = p;
                }
                last[0] = p;
            } else if (b instanceof TableBlock t) {
                for (TableBlock.Row row : t.rows) {
                    for (TableBlock.Cell c : row.cells) {
                        link(c.blocks, last);
                    }
                }
            }
        }
    }

    private static SectionProps copyLayout(SectionProps s) {
        SectionProps c = new SectionProps();
        c.pageW = s.pageW;
        c.pageH = s.pageH;
        c.top = s.top;
        c.bottom = s.bottom;
        c.left = s.left;
        c.right = s.right;
        c.header = s.header;
        c.footer = s.footer;
        c.type = "continuous";
        return c;
    }

    private void inheritHeaders() {
        Map<String, String> headers = new HashMap<>();
        Map<String, String> footers = new HashMap<>();
        for (Section s : sections) {
            for (String t : new String[] {"default", "first", "even"}) {
                if (s.props().headers.containsKey(t)) {
                    headers.put(t, s.props().headers.get(t));
                } else if (headers.containsKey(t)) {
                    s.props().headers.put(t, headers.get(t));
                }
                if (s.props().footers.containsKey(t)) {
                    footers.put(t, s.props().footers.get(t));
                } else if (footers.containsKey(t)) {
                    s.props().footers.put(t, footers.get(t));
                }
            }
        }
    }

    private void notes(Relationship r, Map<Integer, Note> into, String element) throws IOException {
        XEl root = partXml(r);
        if (root == null) {
            return;
        }
        ContentReader reader = new ContentReader(this, r.part());
        for (XEl n : root.children(element)) {
            Integer id = Ooxml.integer(n.attr("id"));
            if (id == null) {
                continue;
            }
            job.checkpoint();
            into.put(id, new Note(id, n.attr("type", "normal"), reader.blocks(n, null)));
        }
    }

    Comment comment(int id) {
        return comments.get(id);
    }

    private record RawComment(int id, String author, String text, String paraId, String parentParaId,
            boolean done) {}

    private record CommentLink(String parentParaId, boolean done) {}

    // A threaded comment's replies are folded into its annotation, and a resolved one (done, in the extended
    // part Word writes beside comments.xml) is no longer active and makes none
    private void readComments() throws IOException {
        Relationship rel = first(main, "comments");
        XEl root = partXml(rel);
        if (root == null) {
            return;
        }
        Map<String, CommentLink> extended = extendedComments();
        ContentReader reader = new ContentReader(this, rel.part());
        List<RawComment> raw = new ArrayList<>();
        Map<String, RawComment> byParaId = new HashMap<>();
        for (XEl n : root.children("w:comment")) {
            Integer id = Ooxml.integer(n.attr("id"));
            if (id == null) {
                continue;
            }
            job.checkpoint();
            String paraId = null;
            for (XEl p : n.kids) {
                if (p.is("w:p")) {
                    paraId = either(p.attr("w14:paraId"), p.attr("paraId"));
                    break;
                }
            }
            CommentLink link = paraId == null ? null : extended.get(paraId);
            RawComment comment = new RawComment(id, n.attr("author"),
                    commentText(reader.blocks(n, null)), paraId,
                    link == null ? null : link.parentParaId(), link != null && link.done());
            raw.add(comment);
            if (paraId != null) {
                byParaId.putIfAbsent(paraId, comment);
            }
        }
        for (RawComment comment : raw) {
            if (comment.done()) {
                continue;
            }
            boolean reply = comment.parentParaId() != null && byParaId.containsKey(comment.parentParaId());
            if (reply) {
                continue;
            }
            StringBuilder text = new StringBuilder(comment.text());
            appendReplies(comment, raw, text, new HashSet<>());
            String contents = text.toString().strip();
            if (!contents.isEmpty()) {
                comments.putIfAbsent(comment.id(), new Comment(comment.author(), contents));
            }
        }
    }

    private static void appendReplies(RawComment parent, List<RawComment> raw, StringBuilder text,
            Set<String> seen) {
        if (parent.paraId() == null || !seen.add(parent.paraId())) {
            return;
        }
        for (RawComment reply : raw) {
            if (reply.done() || !parent.paraId().equals(reply.parentParaId()) || reply.text().isEmpty()) {
                continue;
            }
            if (text.length() > 0) {
                text.append("\n\n");
            }
            if (reply.author() != null && !reply.author().isBlank()) {
                text.append(reply.author().strip()).append(": ");
            }
            text.append(reply.text());
            appendReplies(reply, raw, text, seen);
        }
    }

    private Map<String, CommentLink> extendedComments() throws IOException {
        Map<String, CommentLink> out = new HashMap<>();
        XEl root = partXml(first(main, "commentsExtended"));
        if (root == null) {
            return out;
        }
        for (XEl n : root.kids) {
            if (!n.name.endsWith(":commentEx") && !n.name.equals("commentEx")) {
                continue;
            }
            String paraId = either(n.attr("w15:paraId"), n.attr("paraId"));
            if (paraId == null) {
                continue;
            }
            String done = either(n.attr("w15:done"), n.attr("done"));
            out.put(paraId, new CommentLink(either(n.attr("w15:paraIdParent"), n.attr("paraIdParent")),
                    Ooxml.flag(done, false)));
        }
        return out;
    }

    private static String either(String a, String b) {
        return a != null && !a.isEmpty() ? a : b;
    }

    private static String commentText(List<Block> blocks) {
        List<String> paras = new ArrayList<>();
        collectText(blocks, paras);
        StringBuilder text = new StringBuilder();
        for (String para : paras) {
            String trimmed = para.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (text.length() > 0) {
                text.append('\n');
            }
            text.append(trimmed);
        }
        return text.toString();
    }

    private static void collectText(List<Block> blocks, List<String> paras) {
        for (Block block : blocks) {
            if (block instanceof Para para) {
                StringBuilder text = new StringBuilder();
                for (Inline in : para.items) {
                    switch (in) {
                        case Inline.Text t -> {
                            if (!t.rp().hidden()) {
                                text.append(t.text());
                            }
                        }
                        case Inline.Field f -> {
                            if (!f.rp().hidden() && f.cached() != null) {
                                text.append(f.cached());
                            }
                        }
                        case Inline.Tab t -> text.append(' ');
                        case Inline.Break b -> text.append('\n');
                        default -> {
                        }
                    }
                }
                paras.add(text.toString());
            } else if (block instanceof TableBlock table) {
                for (TableBlock.Row row : table.rows) {
                    for (TableBlock.Cell cell : row.cells) {
                        collectText(cell.blocks, paras);
                    }
                }
            }
        }
    }

    List<Block> headerFooter(String relId) {
        if (relId == null) {
            return null;
        }
        Relationship r = relationship(main, relId);
        if (r == null || !ActiveContent.mayFollow(r)) {
            return null;
        }
        return headerFooterCache.computeIfAbsent(r.part(), p -> {
            try {
                XEl root = partXml(r);
                if (root == null) {
                    return List.of();
                }
                return new ContentReader(this, p).blocks(root, null);
            } catch (IOException e) {
                job.warn("A header or footer could not be read: " + e.getMessage());
                return List.of();
            }
        });
    }

    Relationship relationship(String sourcePart, String id) {
        if (id == null) {
            return null;
        }
        try {
            Relationships rels = zip.relationships(sourcePart);
            return rels.get(id);
        } catch (IOException e) {
            return null;
        }
    }

    Relationship first(String sourcePart, String typeName) {
        try {
            Relationship r = zip.relationships(sourcePart).first(typeName);
            return r != null && ActiveContent.mayFollow(r) ? r : null;
        } catch (IOException e) {
            return null;
        }
    }

    XEl partXml(Relationship r) throws IOException {
        if (r == null || !ActiveContent.mayFollow(r) || !zip.exists(r.part())) {
            if (r != null && missingParts++ < 3) {
                job.warn("A part the document refers to is missing or refused"
                        + (r.part() == null ? "" : ": " + r.part()));
            }
            return null;
        }
        try (InputStream in = XmlElements.limit(zip.open(r), r.part(), XmlElements.MAX_PART)) {
            return XTree.parse(in);
        }
    }
}
