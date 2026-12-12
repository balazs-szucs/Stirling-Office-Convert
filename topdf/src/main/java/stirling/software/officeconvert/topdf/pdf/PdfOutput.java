package stirling.software.officeconvert.topdf.pdf;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentCatalog;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PageMode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.util.DateConverter;

import stirling.software.officeconvert.topdf.font.ColorEmoji;
import stirling.software.officeconvert.topdf.font.FontLibrary;
import stirling.software.officeconvert.topdf.font.PdfFonts;
import stirling.software.officeconvert.topdf.io.DecodedPicture;
import stirling.software.officeconvert.topdf.io.PictureDecoder;

public final class PdfOutput implements Closeable {

    public static final String CREATOR = "Stirling Office Convert";

    public static final long MEMORY_BYTES = 64L << 20;

    static final long MIN_MEMORY_BYTES = 4L << 20;

    private static final int MAX_EMOJI = 1_000;

    private record Target(int page, float x, float yTop) {}

    private record Link(PDPage page, PDRectangle rect, Target target, String destination, StructNode node) {}

    private record Objr(StructNode node, int page, COSDictionary annotation) {}

    private record Entry(String title, int level, Target target, String destination) {}

    private final PDDocument document;

    private final PdfFonts fonts;

    private final List<PdfCanvas> open = new ArrayList<>();

    private final Map<String, Target> destinations = new HashMap<>();

    private final List<Link> links = new ArrayList<>();

    private final List<Entry> outline = new ArrayList<>();

    private final Map<Long, PDExtendedGraphicsState> alphas = new HashMap<>();

    private final AcroForms forms = new AcroForms();

    private final Map<Integer, Optional<DecodedPicture>> emoji = new HashMap<>();

    private final List<StructNode> structRoots = new ArrayList<>();

    private final Map<Integer, Integer> mcidNext = new HashMap<>();

    private final List<Objr> objrs = new ArrayList<>();

    private boolean structuring;

    private DocumentInfo info = DocumentInfo.EMPTY;

    private ZonedDateTime stamped;

    private byte[] idSeed;

    private boolean finished;

    private boolean closed;

    public PdfOutput(FontLibrary library) {
        this(library, 0);
    }

    public PdfOutput(FontLibrary library, long maxScratchBytes) {
        Objects.requireNonNull(library, "library");
        if (maxScratchBytes < 0) {
            throw new IllegalArgumentException("maxScratchBytes must be 0 (no limit) or more, was " + maxScratchBytes);
        }
        long inMemory = memoryBytes(Runtime.getRuntime().maxMemory());
        MemoryUsageSetting memory = maxScratchBytes == 0 ? MemoryUsageSetting.setupMixed(inMemory)
                : MemoryUsageSetting.setupMixed(Math.min(inMemory, maxScratchBytes), maxScratchBytes);
        this.document = new PDDocument(memory.streamCache);
        this.fonts = new PdfFonts(document, library);
    }

    static long memoryBytes(long maxHeap) {
        return Math.max(MIN_MEMORY_BYTES, Math.min(MEMORY_BYTES, maxHeap / 32));
    }

    public PDDocument document() {
        return document;
    }

    public PdfFonts fonts() {
        return fonts;
    }

    public DecodedPicture emoji(ColorEmoji.Bitmap bitmap) {
        Objects.requireNonNull(bitmap, "bitmap");
        Optional<DecodedPicture> known = emoji.get(bitmap.glyph());
        if (known == null) {
            if (emoji.size() >= MAX_EMOJI) {
                return null;
            }
            DecodedPicture made;
            try {
                made = PictureDecoder.decode(document, bitmap.png());
            } catch (IOException | RuntimeException e) {
                made = null;
            }
            known = Optional.ofNullable(made != null && !made.vector() ? made : null);
            emoji.put(bitmap.glyph(), known);
        }
        return known.orElse(null);
    }

    public PdfCanvas newPage(PageSize size) throws IOException {
        Objects.requireNonNull(size, "size");
        return newPage(size.width(), size.height());
    }

    public PdfCanvas newPage(float width, float height) throws IOException {
        checkWritable();
        PageSize size = new PageSize(width, height);
        PDPage page = new PDPage(new PDRectangle(size.width(), size.height()));
        document.addPage(page);
        PdfCanvas canvas = new PdfCanvas(this, page, document.getNumberOfPages() - 1);
        open.add(canvas);
        return canvas;
    }

    /** A canvas of the given size whose drawing becomes a form XObject, to draw once and place many times; the
     * margin around it is kept too, so nothing drawn a little outside the size is cut off. */
    public PdfCanvas newForm(float width, float height, float margin) throws IOException {
        checkWritable();
        if (!(width > 0 && height > 0 && margin >= 0)) {
            throw new IllegalArgumentException("A form needs a positive size, was " + width + "x" + height);
        }
        return new PdfCanvas(this, width, height, margin);
    }

    public PdfCanvas newFieldLook(float width, float height) throws IOException {
        checkWritable();
        if (!(width > 0 && height > 0)) {
            throw new IllegalArgumentException("A field needs a positive size, was " + width + "x" + height);
        }
        return new PdfCanvas(this, width, height, 0, "Tx");
    }

    public int pageCount() {
        return document.getNumberOfPages();
    }

    public PDPage page(int index) {
        return document.getPage(index);
    }

    public void destination(String name, int pageIndex, float x, float yTop) {
        Objects.requireNonNull(name, "name");
        checkWritable();
        destinations.putIfAbsent(name, new Target(pageIndex, x, yTop));
    }

    public int destinationPage(String name) {
        Target t = destinations.get(name);
        return t == null ? -1 : t.page();
    }

    public void outline(String title, int level, int pageIndex, float yTop) {
        Objects.requireNonNull(title, "title");
        checkWritable();
        outline.add(new Entry(title, Math.max(1, level), new Target(pageIndex, 0, yTop), null));
    }

    public void outline(String title, int level, String destination) {
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(destination, "destination");
        checkWritable();
        outline.add(new Entry(title, Math.max(1, level), null, destination));
    }

    public void info(DocumentInfo value) {
        info = Objects.requireNonNull(value, "info");
    }

    /** The creation time to stamp, instead of the host clock; a non-null {@code idSeed}, a digest of the source,
     * also derives the /ID from it, the time and the document info, so the same input and time give the same bytes
     * and different inputs different IDs. */
    public void timestamp(ZonedDateTime when, byte[] idSeed) {
        this.stamped = Objects.requireNonNull(when, "when");
        this.idSeed = idSeed == null ? null : idSeed.clone();
    }

    public DocumentInfo info() {
        return info;
    }

    /** Sets whether pages carry a structure tree. Off by default. */
    public void structuring(boolean on) {
        structuring = on;
    }

    public boolean structuring() {
        return structuring;
    }

    /** Registers a top-level structure element. */
    public StructNode newStruct(String type, String alt) {
        Objects.requireNonNull(type, "type");
        checkWritable();
        StructNode node = new StructNode(type, alt);
        structRoots.add(node);
        return node;
    }

    public StructNode newStructChild(StructNode parent, String type, String alt) {
        Objects.requireNonNull(parent, "parent");
        Objects.requireNonNull(type, "type");
        checkWritable();
        StructNode node = new StructNode(type, alt);
        parent.addChild(node);
        return node;
    }

    int nextMcid(int pageIndex) {
        int mcid = mcidNext.getOrDefault(pageIndex, 0);
        mcidNext.put(pageIndex, mcid + 1);
        return mcid;
    }

    /** Records an annotation reference on a node. */
    public void structObjr(StructNode node, int page, COSDictionary annotation) {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(annotation, "annotation");
        node.addObjr(page, annotation);
        objrs.add(new Objr(node, page, annotation));
    }

    public void finish() throws IOException {
        if (finished) {
            return;
        }
        checkWritable();
        for (PdfCanvas c : new ArrayList<>(open)) {
            c.close();
        }
        fonts.finish();
        for (Link l : links) {
            PDPageXYZDestination dest = resolve(l.target(), l.destination());
            if (dest == null) {
                continue;
            }
            PDAnnotationLink link = new PDAnnotationLink();
            link.setRectangle(l.rect());
            link.setBorderStyle(noBorder());
            link.setDestination(dest);
            link.setPrinted(true);
            CanvasLinks.addAnnotation(l.page(), link);
            if (l.node() != null) {
                int page = document.getPages().indexOf(l.page());
                structObjr(l.node(), page, link.getCOSObject());
            }
        }
        forms.write(document);
        writeStructTree();
        writeOutline();
        writeInfo();
        finished = true;
    }

    public void save(OutputStream target) throws IOException {
        Objects.requireNonNull(target, "target");
        finish();
        OutputStream kept = new FilterOutputStream(target) {
            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                target.write(b, off, len);
            }

            @Override
            public void close() throws IOException {
                flush();
            }
        };
        BufferedOutputStream buffered = new BufferedOutputStream(kept, 1 << 16);
        document.save(buffered);
        buffered.flush();
    }

    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        try {
            document.close();
        } finally {
            fonts.close();
        }
    }

    void closed(PdfCanvas canvas) {
        open.remove(canvas);
    }

    void link(PDPage page, PDRectangle rect, int pageIndex, float x, float yTop) {
        links.add(new Link(page, rect, new Target(pageIndex, x, yTop), null, null));
    }

    void link(PDPage page, PDRectangle rect, String destination) {
        links.add(new Link(page, rect, null, destination, null));
    }

    void link(PDPage page, PDRectangle rect, String destination, StructNode node) {
        links.add(new Link(page, rect, null, destination, node));
    }

    void field(AcroForms.Widget widget) {
        checkWritable();
        forms.add(widget);
    }

    PDExtendedGraphicsState alpha(float fill, float stroke) {
        long key = (long) Float.floatToIntBits(fill) << 32 | (Float.floatToIntBits(stroke) & 0xFFFFFFFFL);
        return alphas.computeIfAbsent(key, k -> {
            PDExtendedGraphicsState gs = new PDExtendedGraphicsState();
            gs.setNonStrokingAlphaConstant(fill);
            gs.setStrokingAlphaConstant(stroke);
            return gs;
        });
    }

    static PDBorderStyleDictionary noBorder() {
        PDBorderStyleDictionary border = new PDBorderStyleDictionary();
        border.setWidth(0);
        return border;
    }

    private void checkWritable() {
        if (closed || finished) {
            throw new IllegalStateException(closed ? "The PDF was closed" : "The PDF was finished");
        }
    }

    private PDPageXYZDestination resolve(Target target, String name) {
        Target t = target != null ? target : destinations.get(name);
        if (t == null || t.page() < 0 || t.page() >= document.getNumberOfPages()) {
            return null;
        }
        PDPage page = document.getPage(t.page());
        PDPageXYZDestination dest = new PDPageXYZDestination();
        dest.setPage(page);
        dest.setLeft(Math.round(Math.max(0, t.x())));
        dest.setTop(Math.round(page.getMediaBox().getHeight() - Math.max(0, t.yTop())));
        dest.setZoom(0);
        return dest;
    }

    private void writeStructTree() {
        if (!structuring) {
            return;
        }
        List<StructNode> roots = new ArrayList<>();
        for (StructNode root : structRoots) {
            if (root.usable()) {
                roots.add(root);
            }
        }
        if (roots.isEmpty()) {
            return;
        }
        int pages = document.getNumberOfPages();
        Map<Integer, Map<Integer, StructNode>> owners = new HashMap<>();
        collectOwners(roots, owners);
        COSObject rootRef = new COSObject(new COSDictionary());
        Map<StructNode, COSObject> elems = new IdentityHashMap<>();
        COSArray nums = new COSArray();
        for (int page = 0; page < pages; page++) {
            Map<Integer, StructNode> onPage = owners.get(page);
            if (onPage == null || onPage.isEmpty()) {
                continue;
            }
            COSArray byMcid = new COSArray();
            for (int mcid = 0; mcid <= maxMcid(onPage); mcid++) {
                StructNode owner = onPage.get(mcid);
                byMcid.add(owner == null ? org.apache.pdfbox.cos.COSNull.NULL : elem(owner, rootRef, elems));
            }
            nums.add(COSInteger.get(page));
            nums.add(byMcid);
            COSDictionary pageDict = document.getPage(page).getCOSObject();
            pageDict.setInt(COSName.getPDFName("StructParents"), page);
            pageDict.setName(COSName.getPDFName("Tabs"), "S");
        }
        int nextKey = pages;
        for (Objr objr : objrs) {
            if (!objr.node().usable()) {
                continue;
            }
            objr.annotation().setInt(COSName.getPDFName("StructParent"), nextKey);
            nums.add(COSInteger.get(nextKey));
            nums.add(elem(objr.node(), rootRef, elems));
            nextKey++;
        }
        COSDictionary root = (COSDictionary) rootRef.getObject();
        root.setItem(COSName.TYPE, COSName.getPDFName("StructTreeRoot"));
        root.setItem(COSName.K, kidsOf(roots, rootRef, elems));
        COSDictionary parentTree = new COSDictionary();
        parentTree.setItem(COSName.getPDFName("Nums"), nums);
        root.setItem(COSName.getPDFName("ParentTree"), parentTree);
        root.setInt(COSName.getPDFName("ParentTreeNextKey"), nextKey);
        root.setItem(COSName.getPDFName("RoleMap"), new COSDictionary());
        for (StructNode node : roots) {
            elem(node, rootRef, elems);
        }
        COSDictionary catalog = document.getDocumentCatalog().getCOSObject();
        catalog.setItem(COSName.getPDFName("StructTreeRoot"), rootRef);
        COSDictionary markInfo = new COSDictionary();
        markInfo.setItem(COSName.getPDFName("Marked"), COSBoolean.TRUE);
        catalog.setItem(COSName.getPDFName("MarkInfo"), markInfo);
    }

    private static int maxMcid(Map<Integer, StructNode> onPage) {
        int max = -1;
        for (int mcid : onPage.keySet()) {
            max = Math.max(max, mcid);
        }
        return max;
    }

    private static void collectOwners(List<StructNode> roots, Map<Integer, Map<Integer, StructNode>> owners) {
        for (StructNode root : roots) {
            collectOwners(root, owners);
        }
    }

    private static void collectOwners(StructNode node, Map<Integer, Map<Integer, StructNode>> owners) {
        for (Object kid : node.kids()) {
            if (kid instanceof StructNode.Mcr mcr) {
                owners.computeIfAbsent(mcr.page(), p -> new HashMap<>()).put(mcr.mcid(), node);
            } else if (kid instanceof StructNode child && child.usable()) {
                collectOwners(child, owners);
            }
        }
    }

    private org.apache.pdfbox.cos.COSBase kidsOf(List<StructNode> nodes, COSObject rootRef,
            Map<StructNode, COSObject> elems) {
        if (nodes.size() == 1) {
            return elem(nodes.get(0), rootRef, elems);
        }
        COSArray all = new COSArray();
        for (StructNode node : nodes) {
            all.add(elem(node, rootRef, elems));
        }
        return all;
    }

    private COSObject elem(StructNode node, COSObject parentRef, Map<StructNode, COSObject> elems) {
        COSObject known = elems.get(node);
        if (known != null) {
            return known;
        }
        COSDictionary dict = new COSDictionary();
        COSObject ref = new COSObject(dict);
        elems.put(node, ref);
        dict.setItem(COSName.TYPE, COSName.getPDFName("StructElem"));
        dict.setItem(COSName.S, COSName.getPDFName(node.type()));
        dict.setItem(COSName.P, parentRef);
        if (node.alt() != null && !node.alt().isBlank()) {
            dict.setString(COSName.getPDFName("Alt"), node.alt());
        }
        List<Object> kids = new ArrayList<>();
        for (Object kid : node.kids()) {
            if (kid instanceof StructNode child) {
                if (child.usable()) {
                    kids.add(child);
                }
            } else {
                kids.add(kid);
            }
        }
        if (kids.size() == 1) {
            dict.setItem(COSName.K, kid(kids.get(0), ref, elems));
        } else if (!kids.isEmpty()) {
            COSArray all = new COSArray();
            for (Object kid : kids) {
                all.add(kid(kid, ref, elems));
            }
            dict.setItem(COSName.K, all);
        }
        return ref;
    }

    private org.apache.pdfbox.cos.COSBase kid(Object kid, COSObject parentRef, Map<StructNode, COSObject> elems) {
        if (kid instanceof StructNode child) {
            return elem(child, parentRef, elems);
        }
        if (kid instanceof StructNode.Mcr mcr) {
            COSDictionary dict = new COSDictionary();
            dict.setItem(COSName.TYPE, COSName.getPDFName("MCR"));
            dict.setItem(COSName.PG, document.getPage(mcr.page()).getCOSObject());
            dict.setInt(COSName.getPDFName("MCID"), mcr.mcid());
            return dict;
        }
        StructNode.Objr objr = (StructNode.Objr) kid;
        COSDictionary dict = new COSDictionary();
        dict.setItem(COSName.TYPE, COSName.getPDFName("OBJR"));
        dict.setItem(COSName.PG, document.getPage(objr.page()).getCOSObject());
        dict.setItem(COSName.getPDFName("Obj"), objr.annotation());
        return dict;
    }

    private void writeOutline() {
        if (outline.isEmpty()) {
            return;
        }
        PDDocumentOutline root = new PDDocumentOutline();
        Deque<PDOutlineItem> parents = new ArrayDeque<>();
        Deque<Integer> levels = new ArrayDeque<>();
        boolean any = false;
        for (Entry e : outline) {
            PDPageXYZDestination dest = resolve(e.target(), e.destination());
            if (dest == null) {
                continue;
            }
            PDOutlineItem item = new PDOutlineItem();
            item.setTitle(DocumentInfo.clean(e.title()) == null ? " " : DocumentInfo.clean(e.title()));
            item.setDestination(dest);
            while (!levels.isEmpty() && levels.peek() >= e.level()) {
                levels.pop();
                parents.pop();
            }
            if (parents.isEmpty()) {
                root.addLast(item);
            } else {
                parents.peek().addLast(item);
            }
            parents.push(item);
            levels.push(e.level());
            any = true;
        }
        if (any) {
            PDDocumentCatalog catalog = document.getDocumentCatalog();
            catalog.setDocumentOutline(root);
            catalog.setPageMode(PageMode.USE_OUTLINES);
        }
    }

    // PDFBox seeds a missing /ID from the wall clock, so a pinned clock pins the ID too
    private void fixId(String now) {
        MessageDigest md5;
        try {
            md5 = MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            return;
        }
        for (String s : new String[] {now, info.title(), info.author(), info.subject(), info.keywords()}) {
            md5.update(String.valueOf(s).getBytes(StandardCharsets.UTF_8));
            md5.update((byte) 0);
        }
        md5.update(Integer.toString(document.getNumberOfPages()).getBytes(StandardCharsets.US_ASCII));
        md5.update(idSeed);
        COSString id = new COSString(md5.digest());
        COSArray pair = new COSArray();
        pair.add(id);
        pair.add(id);
        document.getDocument().getTrailer().setItem(COSName.ID, pair);
    }

    private void writeInfo() {
        PDDocumentInformation pdi = document.getDocumentInformation();
        pdi.setTitle(info.title());
        pdi.setAuthor(info.author());
        pdi.setSubject(info.subject());
        pdi.setKeywords(info.keywords());
        pdi.setCreator(CREATOR);
        pdi.setProducer(CREATOR);
        String now = DateConverter.toString(stamped == null ? Calendar.getInstance() : GregorianCalendar.from(stamped));
        pdi.getCOSObject().setString(COSName.CREATION_DATE, now);
        pdi.getCOSObject().setString(COSName.MOD_DATE, now);
        if (idSeed != null) {
            fixId(now);
        }
        if (info.language() != null) {
            document.getDocumentCatalog().setLanguage(info.language());
        }
    }
}
