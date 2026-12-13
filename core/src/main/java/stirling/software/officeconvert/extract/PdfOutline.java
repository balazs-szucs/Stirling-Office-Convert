package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.action.PDAction;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;

/**
 * The PDF outline (bookmarks) as a flat list of entries with their destination page and
 * nesting level (1-based). Reading is best-effort: a malformed outline yields what could
 * be read so far (or nothing) instead of failing the conversion.
 */
public final class PdfOutline {

    private static final Log LOG = LogFactory.getLog(PdfOutline.class);

    private static final int MAX_ENTRIES = 10_000;
    private static final int MAX_DEPTH = 32;
    private static final Pattern NUMBERING = Pattern.compile(
            "^(?:chapter|part|appendix|book|lecture|unit)\\s+\\d+\\s*[:\\-\\u2013\\u2014.]?\\s+"
                    + "|\\d+(?:\\.\\d+)*\\.?\\s+");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    public record Entry(String title, String normalized, int page, int level) {}

    private final PDDocument document;
    private final Map<COSDictionary, Integer> pages;
    private final Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<Entry> entries = new ArrayList<>();
    private NamedDestinations named;

    private PdfOutline(PDDocument document, Map<COSDictionary, Integer> pages) {
        this.document = document;
        this.pages = pages;
    }

    public static List<Entry> read(PDDocument doc) {
        PdfOutline parser = null;
        try {
            PDDocumentOutline outline = doc.getDocumentCatalog().getDocumentOutline();
            if (outline == null) {
                return List.of();
            }
            Map<COSDictionary, Integer> pages = new HashMap<>();
            int index = 0;
            for (PDPage page : doc.getPages()) {
                pages.putIfAbsent(page.getCOSObject(), index++);
            }
            parser = new PdfOutline(doc, pages);
            parser.walk(outline.getFirstChild(), 1);
            return List.copyOf(parser.entries);
        } catch (IOException | RuntimeException | StackOverflowError e) {
            LOG.debug("The PDF outline could not be read", e);
            return parser == null ? List.of() : List.copyOf(parser.entries);
        }
    }

    private void walk(PDOutlineItem first, int depth) throws IOException {
        for (PDOutlineItem item = first; item != null && entries.size() < MAX_ENTRIES; item = item.getNextSibling()) {
            if (!seen.add(item.getCOSObject())) {
                return;
            }
            String title = item.getTitle();
            int page = pageOf(item);
            String normalized = title == null ? "" : normalize(title);
            if (!normalized.isEmpty() && normalized.length() <= 1000 && page >= 0) {
                entries.add(new Entry(title, normalized, page, Math.min(depth, 6)));
            }
            PDOutlineItem child = depth < MAX_DEPTH ? item.getFirstChild() : null;
            if (child != null) {
                walk(child, depth + 1);
            }
        }
    }

    private int pageOf(PDOutlineItem item) throws IOException {
        PDDestination dest = item.getDestination();
        if (dest == null) {
            PDAction action = item.getAction();
            if (action instanceof PDActionGoTo goTo) {
                dest = goTo.getDestination();
            }
        }
        if (dest instanceof PDNamedDestination namedDest) {
            String name = namedDest.getNamedDestination();
            if (name == null) {
                return -1;
            }
            if (named == null) {
                named = new NamedDestinations(document);
            }
            dest = named.find(name);
        }
        if (dest instanceof PDPageDestination pageDest) {
            PDPage target = pageDest.getPage();
            if (target != null) {
                Integer at = pages.get(target.getCOSObject());
                return at == null ? -1 : at;
            }
            int number = pageDest.getPageNumber();
            return number >= 0 && number < pages.size() ? number : -1;
        }
        return -1;
    }

    /** Lower-cased, whitespace-collapsed text for matching outline titles against page text. */
    public static String normalize(CharSequence text) {
        if (text == null) {
            return "";
        }
        String s = text.toString()
                .replace("\uFB00", "ff").replace("\uFB01", "fi").replace("\uFB02", "fl")
                .replace("\uFB03", "ffi").replace("\uFB04", "ffl").replace("\uFB05", "st")
                .replace("\uFB06", "st").replace("\u2018", "'").replace("\u2019", "'")
                .replace("\u201C", "\"").replace("\u201D", "\"")
                .replace("\u2013", "-").replace("\u2014", "-")
                .replace("\u00A0", " ").replace("\u200B", "").replace("\uFEFF", "");
        s = WHITESPACE.matcher(s.toLowerCase(Locale.ROOT)).replaceAll(" ").strip();
        while (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1).stripTrailing();
        }
        return s;
    }

    /** The normalized text without a leading numbering such as {@code 1.2} or {@code Chapter 3:}. */
    public static String withoutNumbering(String normalized) {
        if (normalized == null || normalized.isEmpty()) {
            return "";
        }
        return NUMBERING.matcher(normalized).replaceFirst("").strip();
    }

    public static String key(int page, String normalized) {
        return page + "\u0000" + normalized;
    }

    /** Index keys for an entry: its title as written, plus the numbering-stripped variant. */
    public static List<String> keys(Entry entry) {
        String stripped = withoutNumbering(entry.normalized());
        if (stripped.isEmpty() || stripped.equals(entry.normalized())) {
            return List.of(key(entry.page(), entry.normalized()));
        }
        return List.of(key(entry.page(), entry.normalized()), key(entry.page(), stripped));
    }

    /** Query keys for page text: as written first, then numbering-stripped. */
    public static List<String> queryKeys(int page, CharSequence text) {
        String normalized = normalize(text);
        String stripped = withoutNumbering(normalized);
        if (stripped.isEmpty() || stripped.equals(normalized)) {
            return List.of(key(page, normalized));
        }
        return List.of(key(page, normalized), key(page, stripped));
    }
}
