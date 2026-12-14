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
import java.util.Comparator;
import java.util.GregorianCalendar;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentCatalog;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDPageLabelRange;
import org.apache.pdfbox.pdmodel.common.PDPageLabels;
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

    private record Link(PDPage page, PDRectangle rect, Target target, String destination) {}

    private record Entry(String title, int level, Target target, String destination) {}

    private record Label(String text, String destination) {}

    private record Numbered(int page, String text, String style, int value) {}

    private final PDDocument document;

    private final PdfFonts fonts;

    private final List<PdfCanvas> open = new ArrayList<>();

    private final Map<String, Target> destinations = new HashMap<>();

    private final List<Link> links = new ArrayList<>();

    private final List<Entry> outline = new ArrayList<>();

    private final List<Label> pageLabels = new ArrayList<>();

    private boolean rightToLeft;

    private final Map<Long, PDExtendedGraphicsState> alphas = new HashMap<>();

    private final AcroForms forms = new AcroForms();

    private final Map<Integer, Optional<DecodedPicture>> emoji = new HashMap<>();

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

    public void clearOutline() {
        checkWritable();
        outline.clear();
    }

    /** Names the printed page a destination falls on, for the catalog's page labels. The labels are
     * written when the document finishes, once every destination's page is known. */
    public void pageLabel(String text, String destination) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(destination, "destination");
        checkWritable();
        pageLabels.add(new Label(text, destination));
    }

    /** Pages progress right to left, as {@code /ViewerPreferences /Direction /R2L}. */
    public void rightToLeftPages(boolean rtl) {
        checkWritable();
        rightToLeft = rtl;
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
        }
        forms.write(document);
        writeOutline();
        writePageLabels();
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
        links.add(new Link(page, rect, new Target(pageIndex, x, yTop), null));
    }

    void link(PDPage page, PDRectangle rect, String destination) {
        links.add(new Link(page, rect, null, destination));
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

    // Page labels name printed pages, which a reflowed book places on PDF pages of its own: a printed
    // page may overflow onto several PDF pages, and PDF pages before the first printed one (a cover)
    // have no printed name. A numbered range is therefore written only where consecutive printed
    // pages land on consecutive PDF pages in sequence, so no label is ever invented for a page in
    // between; every other named page carries its label literally, and the PDF pages it overflows
    // onto repeat it. Pages before the first named page are numbered decimally from 1, as printed
    // books number their covers. Several names on one PDF page keep the first.
    private void writePageLabels() {
        if (rightToLeft) {
            COSDictionary catalog = document.getDocumentCatalog().getCOSObject();
            COSDictionary prefs = catalog.getCOSDictionary(COSName.VIEWER_PREFERENCES);
            if (prefs == null) {
                prefs = new COSDictionary();
                catalog.setItem(COSName.VIEWER_PREFERENCES, prefs);
            }
            prefs.setName(COSName.getPDFName("Direction"), "R2L");
        }
        if (pageLabels.isEmpty()) {
            return;
        }
        int pages = document.getNumberOfPages();
        Map<Integer, String> byPage = new LinkedHashMap<>();
        for (Label label : pageLabels) {
            Target target = destinations.get(label.destination());
            if (target != null && target.page() >= 0 && target.page() < pages) {
                byPage.putIfAbsent(target.page(), label.text());
            }
        }
        if (byPage.isEmpty()) {
            return;
        }
        List<Numbered> numbered = new ArrayList<>();
        for (Map.Entry<Integer, String> e : byPage.entrySet()) {
            numbered.add(parseLabel(e.getKey(), e.getValue()));
        }
        numbered.sort(Comparator.comparingInt(Numbered::page));
        PDPageLabels labels = new PDPageLabels(document);
        if (numbered.get(0).page() > 0) {
            labels.setLabelItem(0, range(PDPageLabelRange.STYLE_DECIMAL, 1, null));
        }
        int at = 0;
        while (at < numbered.size()) {
            Numbered first = numbered.get(at);
            int end = at;
            if (first.style() != null) {
                while (end + 1 < numbered.size() && continues(numbered.get(end), numbered.get(end + 1))) {
                    end++;
                }
            }
            if (end > at) {
                labels.setLabelItem(first.page(), range(first.style(), first.value(), null));
                int after = numbered.get(end).page() + 1;
                int next = end + 1 < numbered.size() ? numbered.get(end + 1).page() : pages;
                if (after < next) {
                    labels.setLabelItem(after, range(null, 0, numbered.get(end).text()));
                }
            } else {
                labels.setLabelItem(first.page(), range(null, 0, first.text()));
            }
            at = end + 1;
        }
        document.getDocumentCatalog().setPageLabels(labels);
    }

    private static PDPageLabelRange range(String style, int start, String prefix) {
        PDPageLabelRange range = new PDPageLabelRange();
        if (style != null) {
            range.setStyle(style);
            range.setStart(start);
        }
        if (prefix != null) {
            range.setPrefix(prefix);
        }
        return range;
    }

    private static boolean continues(Numbered prev, Numbered next) {
        return next.style() != null && next.style().equals(prev.style()) && next.page() == prev.page() + 1
                && next.value() == prev.value() + 1;
    }

    /** The numbering a label reads as, or a null style when it is kept literally: plain decimal
     * without leading zeros, canonical roman, or one letter repeated ("A", "AA"). A label that is
     * both roman and letters ("c") reads as roman, the front-matter convention. */
    private static Numbered parseLabel(int page, String text) {
        String decimal = PDPageLabelRange.STYLE_DECIMAL;
        if (text.matches("[1-9][0-9]*")) {
            try {
                return new Numbered(page, text, decimal, Integer.parseInt(text));
            } catch (NumberFormatException overflow) {
                return new Numbered(page, text, null, 0);
            }
        }
        boolean lower = text.matches("[ivxlcdm]+");
        boolean upper = text.matches("[IVXLCDM]+");
        if (lower || upper) {
            int value = romanValue(text);
            if (value > 0 && romanText(value, lower).equals(text)) {
                return new Numbered(page, text, lower ? PDPageLabelRange.STYLE_ROMAN_LOWER
                        : PDPageLabelRange.STYLE_ROMAN_UPPER, value);
            }
            return new Numbered(page, text, null, 0);
        }
        if (text.matches("([A-Za-z])\\1*")) {
            boolean up = Character.isUpperCase(text.charAt(0));
            return new Numbered(page, text, up ? PDPageLabelRange.STYLE_LETTERS_UPPER
                    : PDPageLabelRange.STYLE_LETTERS_LOWER, text.length());
        }
        return new Numbered(page, text, null, 0);
    }

    private static int romanValue(String text) {
        String upper = text.toUpperCase(Locale.ROOT);
        int value = 0;
        int prev = 0;
        for (int i = upper.length() - 1; i >= 0; i--) {
            int digit = switch (upper.charAt(i)) {
                case 'I' -> 1;
                case 'V' -> 5;
                case 'X' -> 10;
                case 'L' -> 50;
                case 'C' -> 100;
                case 'D' -> 500;
                case 'M' -> 1_000;
                default -> 0;
            };
            value += digit < prev ? -digit : digit;
            prev = Math.max(prev, digit);
        }
        return value;
    }

    private static String romanText(int value, boolean lower) {
        int[] amounts = {1_000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] glyphs = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < amounts.length; i++) {
            while (value >= amounts[i]) {
                out.append(glyphs[i]);
                value -= amounts[i];
            }
        }
        String text = out.toString();
        return lower ? text.toLowerCase(Locale.ROOT) : text;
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
